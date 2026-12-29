package io.github.lantercx.gpssimulator.model

data class GeoCoordinate(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 35.0,
    val accuracy: Float = 5.0f
)

data class SavedPlace(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 35.0,
    val accuracy: Float = 5.0f,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class GpxPoint(
    val latitude: Double,
    val longitude: Double,
    val elevation: Double = 35.0,
    val timeMs: Long? = null
)

data class GpxTrack(
    val id: String,
    val name: String,
    val points: List<GpxPoint>,
    val totalDistanceMeters: Double,
    val durationMs: Long,
    val hasTimestamps: Boolean,
    val createdAtMs: Long = System.currentTimeMillis()
)

enum class SimulationMode {
    IDLE,
    FIXED_POINT,
    TRACK_PLAYBACK
}

data class PlaybackUiState(
    val trackId: String? = null,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val speedMultiplier: Float = 1.0f,
    val loopEnabled: Boolean = false,
    val progress: Float = 0f,
    val elapsedMs: Long = 0L,
    val totalDurationMs: Long = 0L,
    val currentPoint: GeoCoordinate? = null,
    val currentSpeedMps: Float = 0f,
    val currentBearingDeg: Float = 0f
)

enum class SelfCheckStatus {
    PASS,
    WARN,
    FAIL,
    INFO
}

data class SelfCheckItem(
    val title: String,
    val status: SelfCheckStatus,
    val detail: String
)

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val uid: Int
)
