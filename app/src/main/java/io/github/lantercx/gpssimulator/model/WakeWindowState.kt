package io.github.lantercx.gpssimulator.model

/**
 * Pure event-driven wake window state machine for SnapshotClient.
 * Keeps system processes completely idle (zero ContentProvider queries) unless
 * recently woken by an authorized WAKE broadcast.
 */
class WakeWindowState(
    private val wakeWindowMs: Long = DEFAULT_WAKE_WINDOW_MS
) {
    @Volatile
    var awakeUntilElapsedMs: Long = 0L
        private set

    @Synchronized
    fun onWake(nowElapsedMs: Long): Long {
        val target = nowElapsedMs + wakeWindowMs
        if (target > awakeUntilElapsedMs) {
            awakeUntilElapsedMs = target
        }
        return awakeUntilElapsedMs
    }

    fun shouldPollAt(nowElapsedMs: Long): Boolean {
        return awakeUntilElapsedMs > 0L && nowElapsedMs < awakeUntilElapsedMs
    }

    fun remainingWindowMs(nowElapsedMs: Long): Long {
        return (awakeUntilElapsedMs - nowElapsedMs).coerceAtLeast(0L)
    }

    companion object {
        const val DEFAULT_WAKE_WINDOW_MS = 1_500L
        const val POLL_INTERVAL_MS = 250L
    }
}
