package io.github.lantercx.gpssimulator.ipc

import android.content.Context
import android.content.Intent

/**
 * Sends explicit event-driven WAKE broadcasts to system processes ("android" and "com.android.phone")
 * so SnapshotClient only polls SimulationStateProvider during active simulation or settings heartbeat.
 * Receivers enforce signature-level CONTROL_PERMISSION so only this signed app can wake them.
 */
object WakeSignal {
    const val ACTION_WAKE = "io.github.lantercx.gpssimulator.action.WAKE"
    const val CONTROL_PERMISSION = "io.github.lantercx.gpssimulator.permission.CONTROL"

    private val TARGET_SYSTEM_PACKAGES = arrayOf("android", "com.android.phone")

    fun send(context: Context) {
        for (pkg in TARGET_SYSTEM_PACKAGES) {
            runCatching {
                val intent = Intent(ACTION_WAKE).setPackage(pkg)
                context.sendBroadcast(intent)
            }
        }
    }
}
