package io.github.lantercx.gpssimulator.data

import android.os.SystemClock
import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.GpxTrack
import io.github.lantercx.gpssimulator.model.PlaybackUiState
import io.github.lantercx.gpssimulator.model.SimulationMode
import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class ModuleHeartbeat(
    val systemServerLastPollMs: Long = 0L,
    val phoneProcessLastPollMs: Long = 0L
) {
    fun isSystemServerAlive(nowElapsedMs: Long): Boolean =
        systemServerLastPollMs > 0L && (nowElapsedMs - systemServerLastPollMs) <= 3_000L

    fun isPhoneProcessAlive(nowElapsedMs: Long): Boolean =
        phoneProcessLastPollMs > 0L && (nowElapsedMs - phoneProcessLastPollMs) <= 3_000L
}

object SnapshotStore {
    private val snapshotRef = AtomicReference(SimulationSnapshot.INACTIVE)
    private val generationCounter = AtomicLong(0L)

    private val _snapshotFlow = MutableStateFlow(SimulationSnapshot.INACTIVE)
    val snapshotFlow: StateFlow<SimulationSnapshot> = _snapshotFlow.asStateFlow()

    private val _playbackFlow = MutableStateFlow(PlaybackUiState())
    val playbackFlow: StateFlow<PlaybackUiState> = _playbackFlow.asStateFlow()

    private val _heartbeatFlow = MutableStateFlow(ModuleHeartbeat())
    val heartbeatFlow: StateFlow<ModuleHeartbeat> = _heartbeatFlow.asStateFlow()

    // Active simulation configuration read by SimulationForegroundService
    @Volatile
    var activeMode: SimulationMode = SimulationMode.IDLE

    @Volatile
    var activeFixedPoint: GeoCoordinate? = null

    @Volatile
    var activeTrack: GpxTrack? = null

    @Volatile
    var activeTargetUids: Set<Int> = emptySet()

    fun currentSnapshot(): SimulationSnapshot = snapshotRef.get()

    fun nextGeneration(): Long = generationCounter.incrementAndGet()

    fun publish(snapshot: SimulationSnapshot) {
        snapshotRef.set(snapshot)
        _snapshotFlow.value = snapshot
    }

    fun updatePlaybackUi(state: PlaybackUiState) {
        _playbackFlow.value = state
    }

    fun clearToInactive() {
        activeMode = SimulationMode.IDLE
        val inactive = SimulationSnapshot(
            active = false,
            generation = nextGeneration(),
            expiresAtElapsedRealtimeMs = 0L,
            mode = SimulationMode.IDLE.name
        )
        publish(inactive)
        _playbackFlow.value = PlaybackUiState()
    }

    fun recordSystemServerPoll() {
        val now = SystemClock.elapsedRealtime()
        _heartbeatFlow.value = _heartbeatFlow.value.copy(systemServerLastPollMs = now)
    }

    fun recordPhoneProcessPoll() {
        val now = SystemClock.elapsedRealtime()
        _heartbeatFlow.value = _heartbeatFlow.value.copy(phoneProcessLastPollMs = now)
    }
}
