package io.github.lantercx.gpssimulator.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.lantercx.gpssimulator.MainActivity
import io.github.lantercx.gpssimulator.R
import io.github.lantercx.gpssimulator.data.SnapshotStore
import io.github.lantercx.gpssimulator.engine.KinematicsGenerator
import io.github.lantercx.gpssimulator.engine.TrackPlaybackEngine
import io.github.lantercx.gpssimulator.ipc.WakeSignal
import io.github.lantercx.gpssimulator.model.PlaybackUiState
import io.github.lantercx.gpssimulator.model.SimulationMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class SimulationForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickJob: Job? = null
    private val kinematics = KinematicsGenerator()
    @Volatile
    private var playbackEngine: TrackPlaybackEngine? = null
    @Volatile
    private var activeTrackId: String? = null
    @Volatile
    private var generation: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_FIXED -> {
                if (!startInForeground("固定点定位模拟运行中")) return START_NOT_STICKY
                kinematics.reset()
                playbackEngine = null
                activeTrackId = null
                generation = SnapshotStore.nextGeneration()
                SnapshotStore.activeMode = SimulationMode.FIXED_POINT
                SnapshotStore.updatePlaybackUi(PlaybackUiState())
                startTickLoop()
            }

            ACTION_UPDATE_FIXED -> {
                if (SnapshotStore.activeMode == SimulationMode.FIXED_POINT) {
                    generation = SnapshotStore.nextGeneration()
                    emitOneTick(0L)
                }
            }

            ACTION_START_TRACK -> {
                val track = SnapshotStore.activeTrack
                if (track == null || track.points.size < 2) {
                    stopSimulationAndSelf()
                    return START_NOT_STICKY
                }
                if (!startInForeground("轨迹回放模拟：${track.name}")) return START_NOT_STICKY
                kinematics.reset()
                val engine = TrackPlaybackEngine(track).apply {
                    speedMultiplier = intent.getFloatExtra(EXTRA_SPEED, 1.0f)
                    loopEnabled = intent.getBooleanExtra(EXTRA_LOOP, false)
                    isPaused = false
                }
                playbackEngine = engine
                activeTrackId = track.id
                generation = SnapshotStore.nextGeneration()
                SnapshotStore.activeMode = SimulationMode.TRACK_PLAYBACK
                startTickLoop()
            }

            ACTION_TOGGLE_PAUSE -> {
                playbackEngine?.let { engine ->
                    engine.isPaused = !engine.isPaused
                    emitOneTick(0L)
                }
            }

            ACTION_SET_SPEED -> {
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f)
                playbackEngine?.let { engine ->
                    engine.speedMultiplier = speed
                    emitOneTick(0L)
                }
            }

            ACTION_SET_LOOP -> {
                val loop = intent.getBooleanExtra(EXTRA_LOOP, false)
                playbackEngine?.let { engine ->
                    engine.loopEnabled = loop
                    emitOneTick(0L)
                }
            }

            ACTION_SEEK -> {
                val fraction = intent.getFloatExtra(EXTRA_SEEK_FRACTION, 0f)
                playbackEngine?.let { engine ->
                    engine.seekToFraction(fraction)
                    emitOneTick(0L)
                }
            }

            ACTION_STOP, null -> {
                stopSimulationAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startInForeground(contentText: String): Boolean {
        return try {
            val notification = buildNotification(contentText)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: SecurityException) {
            stopSimulationAndSelf()
            false
        }
    }

    private fun startTickLoop() {
        tickJob?.cancel()
        tickJob = serviceScope.launch {
            var lastTickElapsed = SystemClock.elapsedRealtime()
            emitOneTick(0L)
            while (isActive && SnapshotStore.activeMode != SimulationMode.IDLE) {
                delay(TICK_INTERVAL_MS)
                val now = SystemClock.elapsedRealtime()
                val delta = (now - lastTickElapsed).coerceIn(0L, 5_000L)
                lastTickElapsed = now
                val shouldContinue = emitOneTick(delta)
                if (!shouldContinue) {
                    stopSimulationAndSelf()
                    break
                }
            }
        }
    }

    private fun emitOneTick(deltaMs: Long): Boolean {
        val nowTimeMs = System.currentTimeMillis()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val nowElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val targetUids = SnapshotStore.activeTargetUids

        return when (SnapshotStore.activeMode) {
            SimulationMode.FIXED_POINT -> {
                val coord = SnapshotStore.activeFixedPoint ?: return false
                val snapshot = kinematics.nextFixedPointSnapshot(
                    coordinate = coord,
                    generation = generation,
                    nowTimeMs = nowTimeMs,
                    nowElapsedMs = nowElapsedMs,
                    nowElapsedNanos = nowElapsedNanos,
                    targetUids = targetUids
                )
                SnapshotStore.publish(snapshot)
                WakeSignal.send(this)
                updateNotification(
                    String.format(
                        Locale.US,
                        "定点 %.5f, %.5f",
                        snapshot.latitude,
                        snapshot.longitude
                    )
                )
                true
            }

            SimulationMode.TRACK_PLAYBACK -> {
                val engine = playbackEngine ?: return false
                val sample = engine.advance(deltaMs)
                val snapshot = kinematics.nextTrackSnapshot(
                    sample = sample,
                    generation = generation,
                    nowTimeMs = nowTimeMs,
                    nowElapsedMs = nowElapsedMs,
                    nowElapsedNanos = nowElapsedNanos,
                    targetUids = targetUids
                )
                SnapshotStore.publish(snapshot)
                WakeSignal.send(this)
                SnapshotStore.updatePlaybackUi(
                    PlaybackUiState(
                        trackId = activeTrackId,
                        isPlaying = !sample.finished,
                        isPaused = engine.isPaused,
                        speedMultiplier = engine.speedMultiplier,
                        loopEnabled = engine.loopEnabled,
                        progress = sample.progress,
                        elapsedMs = sample.elapsedMs,
                        totalDurationMs = engine.totalDurationMs,
                        currentPoint = sample.coordinate,
                        currentSpeedMps = snapshot.speed,
                        currentBearingDeg = snapshot.bearing
                    )
                )
                val pct = (sample.progress * 100f).toInt()
                updateNotification("轨迹回放 ${pct}% · ${String.format(Locale.US, "%.1fx", engine.speedMultiplier)}")
                !sample.finished
            }

            SimulationMode.IDLE -> false
        }
    }

    private fun stopSimulationAndSelf() {
        tickJob?.cancel()
        tickJob = null
        playbackEngine = null
        activeTrackId = null
        SnapshotStore.clearToInactive()
        WakeSignal.send(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        tickJob?.cancel()
        SnapshotStore.clearToInactive()
        WakeSignal.send(this)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "位置模拟运行状态",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "仅在位置模拟激活时显示简洁状态通知"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SimulationForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("GPS Simulator")
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, "停止模拟", stopIntent)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    companion object {
        private const val CHANNEL_ID = "gps_sim_active_channel"
        private const val NOTIFICATION_ID = 10042
        private const val TICK_INTERVAL_MS = 1_000L

        const val ACTION_START_FIXED = "io.github.lantercx.gpssimulator.action.START_FIXED"
        const val ACTION_UPDATE_FIXED = "io.github.lantercx.gpssimulator.action.UPDATE_FIXED"
        const val ACTION_START_TRACK = "io.github.lantercx.gpssimulator.action.START_TRACK"
        const val ACTION_TOGGLE_PAUSE = "io.github.lantercx.gpssimulator.action.TOGGLE_PAUSE"
        const val ACTION_SET_SPEED = "io.github.lantercx.gpssimulator.action.SET_SPEED"
        const val ACTION_SET_LOOP = "io.github.lantercx.gpssimulator.action.SET_LOOP"
        const val ACTION_SEEK = "io.github.lantercx.gpssimulator.action.SEEK"
        const val ACTION_STOP = "io.github.lantercx.gpssimulator.action.STOP"

        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_LOOP = "extra_loop"
        const val EXTRA_SEEK_FRACTION = "extra_seek_fraction"

        fun startFixed(context: Context) {
            val intent = Intent(context, SimulationForegroundService::class.java)
                .setAction(ACTION_START_FIXED)
            ContextCompat.startForegroundService(context, intent)
        }

        fun updateFixed(context: Context) {
            val intent = Intent(context, SimulationForegroundService::class.java)
                .setAction(ACTION_UPDATE_FIXED)
            context.startService(intent)
        }

        fun startTrack(context: Context, speed: Float, loop: Boolean) {
            val intent = Intent(context, SimulationForegroundService::class.java)
                .setAction(ACTION_START_TRACK)
                .putExtra(EXTRA_SPEED, speed)
                .putExtra(EXTRA_LOOP, loop)
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendCommand(context: Context, action: String, block: Intent.() -> Unit = {}) {
            val intent = Intent(context, SimulationForegroundService::class.java)
                .setAction(action)
                .apply(block)
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SimulationForegroundService::class.java)
                .setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
