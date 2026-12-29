package io.github.lantercx.gpssimulator.xposed

import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.SystemClock
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Background snapshot poller running inside system_server or com.android.phone.
 * - Polls SimulationStateProvider every 250ms on a low-priority daemon thread.
 * - Hot-path hooks ONLY read snapshotRef.get() (zero sync IPC, zero I/O, zero locks).
 * - Enforces 5s TTL fail-open: if the controller app dies or stops, activeSnapshotOrNull() returns null.
 */
object SnapshotClient {
    private const val POLL_INTERVAL_MS = 250L
    private const val INITIAL_BOOT_DELAY_MS = 3_000L
    private val CONTENT_URI: Uri = Uri.parse("content://io.github.lantercx.gpssimulator.state/snapshot")

    private val started = AtomicBoolean(false)
    private val snapshotRef = AtomicReference(SimulationSnapshot.INACTIVE)
    @Volatile
    private var lastErrorLogMs = 0L

    fun ensureStarted(processTag: String) {
        if (!started.compareAndSet(false, true)) return
        val thread = Thread({
            // Boot-safe: wait briefly before touching ContentResolver during early init
            runCatching { Thread.sleep(INITIAL_BOOT_DELAY_MS) }
            while (true) {
                try {
                    pollOnce()
                } catch (t: Throwable) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastErrorLogMs > 60_000L) {
                        lastErrorLogMs = now
                        XposedBridge.log("${XposedEntry.TAG}[$processTag]: poll skipped (${t.javaClass.simpleName})")
                    }
                    // Fail-open if snapshot expired
                    val cur = snapshotRef.get()
                    if (cur.active && !cur.isValidAt(now)) {
                        snapshotRef.set(SimulationSnapshot.INACTIVE)
                    }
                }
                try {
                    Thread.sleep(POLL_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "gps-sim-poll-$processTag").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
        thread.start()
    }

    /**
     * Lock-free, I/O-free hot-path accessor.
     */
    fun activeSnapshotOrNull(): SimulationSnapshot? {
        val snap = snapshotRef.get()
        if (!snap.active) return null
        val now = SystemClock.elapsedRealtime()
        return if (snap.isValidAt(now)) snap else null
    }

    private fun pollOnce() {
        val context = resolveContext() ?: return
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
