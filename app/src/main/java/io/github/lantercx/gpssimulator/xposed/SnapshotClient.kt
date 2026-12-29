package io.github.lantercx.gpssimulator.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.SystemClock
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import io.github.lantercx.gpssimulator.model.WakeWindowState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Event-driven snapshot client running inside system_server or com.android.phone.
 * - Registers a dynamic BroadcastReceiver protected by signature permission CONTROL_PERMISSION.
 * - On WAKE broadcast, opens a 1500ms wake window and wakes the worker thread.
 * - Only queries SimulationStateProvider (every 250ms) while inside the wake window;
 *   when idle, the worker waits with zero Provider queries and never keeps the App process alive.
 * - Hot-path hooks ONLY read snapshotRef.get() (zero sync IPC, zero I/O, 5s TTL fail-open).
 */
object SnapshotClient {
    private const val INITIAL_BOOT_DELAY_MS = 3_000L
    private const val CONTEXT_RETRY_DELAY_MS = 2_000L
    private const val ACTION_WAKE = "io.github.lantercx.gpssimulator.action.WAKE"
    private const val CONTROL_PERMISSION = "io.github.lantercx.gpssimulator.permission.CONTROL"
    private val CONTENT_URI: Uri = Uri.parse("content://io.github.lantercx.gpssimulator.state/snapshot")

    private val started = AtomicBoolean(false)
    private val snapshotRef = AtomicReference(SimulationSnapshot.INACTIVE)
    private val wakeState = WakeWindowState(WakeWindowState.DEFAULT_WAKE_WINDOW_MS)
    private val wakeLock = Object()

    @Volatile
    private var lastErrorLogMs = 0L

    fun ensureStarted(processTag: String) {
        if (!started.compareAndSet(false, true)) return
        val thread = Thread({
            runEventDrivenLoop(processTag)
        }, "gps-sim-wake-$processTag").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
        thread.start()
    }

    /**
     * Lock-free, I/O-free hot-path accessor with 5s TTL fail-open.
     */
    fun activeSnapshotOrNull(): SimulationSnapshot? {
        val snap = snapshotRef.get()
        if (!snap.active) return null
        val now = SystemClock.elapsedRealtime()
        return if (snap.isValidAt(now)) snap else null
    }

    private fun runEventDrivenLoop(processTag: String) {
        // Boot-safe: wait briefly before resolving systemContext
        runCatching { Thread.sleep(INITIAL_BOOT_DELAY_MS) }

        val context = waitForValidContext() ?: return
        if (!registerWakeReceiver(context, processTag)) {
            XposedBridge.log("${XposedEntry.TAG}[$processTag]: wake receiver unavailable, staying fail-open idle")
            return
        }

        while (true) {
            try {
                val now = SystemClock.elapsedRealtime()
                if (!wakeState.shouldPollAt(now)) {
                    // Expire stale active snapshot in memory without touching ContentProvider
                    val cur = snapshotRef.get()
                    if (cur.active && !cur.isValidAt(now)) {
                        snapshotRef.set(SimulationSnapshot.INACTIVE)
                    }
                    synchronized(wakeLock) {
                        if (!wakeState.shouldPollAt(SystemClock.elapsedRealtime())) {
                            wakeLock.wait()
                        }
                    }
                    continue
                }

                pollOnce(context)

                synchronized(wakeLock) {
                    val remaining = wakeState.remainingWindowMs(SystemClock.elapsedRealtime())
                    if (remaining > 0L) {
                        wakeLock.wait(minOf(WakeWindowState.POLL_INTERVAL_MS, remaining))
                    }
                }
            } catch (_: InterruptedException) {
                break
            } catch (t: Throwable) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastErrorLogMs > 60_000L) {
                    lastErrorLogMs = now
                    XposedBridge.log("${XposedEntry.TAG}[$processTag]: wake poll skipped (${t.javaClass.simpleName})")
                }
                val cur = snapshotRef.get()
                if (cur.active && !cur.isValidAt(now)) {
                    snapshotRef.set(SimulationSnapshot.INACTIVE)
                }
                runCatching { Thread.sleep(WakeWindowState.POLL_INTERVAL_MS) }
            }
        }
    }

    private fun waitForValidContext(): Context? {
        while (true) {
            val ctx = resolveContext()
            if (ctx != null) return ctx
            try {
                Thread.sleep(CONTEXT_RETRY_DELAY_MS)
            } catch (_: InterruptedException) {
                return null
            }
        }
    }

    private fun registerWakeReceiver(context: Context, processTag: String): Boolean {
        return try {
            val filter = IntentFilter(ACTION_WAKE)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    try {
                        if (intent?.action != ACTION_WAKE) return
                        synchronized(wakeLock) {
                            wakeState.onWake(SystemClock.elapsedRealtime())
                            wakeLock.notifyAll()
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(
                    receiver,
                    filter,
                    CONTROL_PERMISSION,
                    null,
                    Context.RECEIVER_EXPORTED
                )
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter, CONTROL_PERMISSION, null)
            }
            XposedBridge.log("${XposedEntry.TAG}[$processTag]: event-driven WAKE receiver registered")
            true
        } catch (t: Throwable) {
            XposedBridge.log("${XposedEntry.TAG}[$processTag]: registerReceiver failed: ${t.javaClass.simpleName}")
            false
        }
    }

    private fun pollOnce(context: Context) {
        val resolver = context.contentResolver ?: return
        val token = Binder.clearCallingIdentity()
        try {
            resolver.query(CONTENT_URI, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val json = cursor.getString(0)
                    val parsed = SimulationSnapshot.fromJson(json)
                    val now = SystemClock.elapsedRealtime()
                    if (parsed.isValidAt(now)) {
                        snapshotRef.set(parsed)
                    } else {
                        snapshotRef.set(SimulationSnapshot.INACTIVE)
                    }
                }
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun resolveContext(): Context? {
        return try {
            val atClass = Class.forName("android.app.ActivityThread")
            val app = XposedHelpers.callStaticMethod(atClass, "currentApplication") as? Context
            if (app != null) return app
            val at = XposedHelpers.callStaticMethod(atClass, "currentActivityThread") ?: return null
            XposedHelpers.callMethod(at, "getSystemContext") as? Context
        } catch (_: Throwable) {
            null
        }
    }
}
