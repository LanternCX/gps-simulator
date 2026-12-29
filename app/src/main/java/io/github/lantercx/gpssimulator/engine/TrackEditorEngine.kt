package io.github.lantercx.gpssimulator.engine

import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.GpxPoint
import io.github.lantercx.gpssimulator.model.GpxTrack
import java.util.UUID
import kotlin.math.ceil

enum class RouteSpeedPreset(val label: String, val speedMps: Double) {
    WALK("步行 5km/h", 1.4),
    JOG("慢跑 10km/h", 2.8),
    BIKE("骑行 18km/h", 5.0),
    DRIVE("驾车 50km/h", 13.9)
}

data class TrackEditorSnapshot(
    val waypoints: List<GeoCoordinate>,
    val selectedIndex: Int?,
    val speedMps: Double
)

/**
 * Pure-Kotlin state machine & smooth route generator for the custom track editor.
 * Supports append, insert, move, delete, clear, full undo/redo, and smooth local
 * interpolation with monotonic timestamps (no online routing dependency).
 */
class TrackEditorEngine(
    initialWaypoints: List<GeoCoordinate> = emptyList(),
    initialSpeedMps: Double = RouteSpeedPreset.BIKE.speedMps
) {
    private val undoStack = ArrayDeque<TrackEditorSnapshot>()
    private val redoStack = ArrayDeque<TrackEditorSnapshot>()
    private val initialSignature = initialWaypoints.toList()

    var waypoints: List<GeoCoordinate> = initialWaypoints.toList()
        private set

    var selectedIndex: Int? = null
        private set

    var speedMps: Double = initialSpeedMps.coerceIn(MIN_SPEED_MPS, MAX_SPEED_MPS)
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val isDirty: Boolean get() = waypoints != initialSignature

    fun appendPoint(latitude: Double, longitude: Double, altitude: Double = 42.0) {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return
        pushUndo()
        val updated = waypoints.toMutableList()
        val point = GeoCoordinate(latitude, longitude, altitude, accuracy = 4.5f)
        updated.add(point)
        waypoints = updated
        selectedIndex = updated.lastIndex
    }

    fun insertPointAt(index: Int, latitude: Double, longitude: Double, altitude: Double = 42.0) {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return
        val safeIdx = index.coerceIn(0, waypoints.size)
        pushUndo()
        val updated = waypoints.toMutableList()
        updated.add(safeIdx, GeoCoordinate(latitude, longitude, altitude, accuracy = 4.5f))
        waypoints = updated
        selectedIndex = safeIdx
    }

    fun insertMidpointAfterSelected(): Boolean {
        val idx = selectedIndex ?: return false
        if (idx < 0 || idx >= waypoints.lastIndex) return false
        val p0 = waypoints[idx]
        val p1 = waypoints[idx + 1]
        insertPointAt(
            index = idx + 1,
            latitude = (p0.latitude + p1.latitude) / 2.0,
            longitude = (p0.longitude + p1.longitude) / 2.0,
            altitude = (p0.altitude + p1.altitude) / 2.0
        )
        return true
    }

    fun movePoint(index: Int, latitude: Double, longitude: Double) {
        if (index !in waypoints.indices) return
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return
        pushUndo()
        val updated = waypoints.toMutableList()
        updated[index] = updated[index].copy(latitude = latitude, longitude = longitude)
        waypoints = updated
        selectedIndex = index
    }

    fun deletePoint(index: Int) {
        if (index !in waypoints.indices) return
        pushUndo()
        val updated = waypoints.toMutableList()
        updated.removeAt(index)
        waypoints = updated
        selectedIndex = when {
            updated.isEmpty() -> null
            index >= updated.size -> updated.lastIndex
            else -> index
        }
    }

    fun clearAll() {
        if (waypoints.isEmpty()) return
        pushUndo()
        waypoints = emptyList()
        selectedIndex = null
    }

    fun selectPoint(index: Int?) {
        selectedIndex = if (index != null && index in waypoints.indices) index else null
    }

    fun setSpeedMps(newSpeedMps: Double) {
        val clamped = newSpeedMps.coerceIn(MIN_SPEED_MPS, MAX_SPEED_MPS)
        if (clamped == speedMps) return
        pushUndo()
        speedMps = clamped
    }

    fun setTargetDurationMs(targetDurationMs: Long) {
        val dist = estimatedDistanceMeters()
        if (dist <= 1.0 || targetDurationMs <= 0L) return
        val derivedSpeed = dist / (targetDurationMs / 1000.0)
        setSpeedMps(derivedSpeed)
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.addLast(currentSnapshot())
        val prev = undoStack.removeLast()
        waypoints = prev.waypoints
        selectedIndex = prev.selectedIndex
        speedMps = prev.speedMps
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.addLast(currentSnapshot())
        val next = redoStack.removeLast()
        waypoints = next.waypoints
        selectedIndex = next.selectedIndex
        speedMps = next.speedMps
        return true
    }

    fun estimatedDistanceMeters(): Double {
        if (waypoints.size < 2) return 0.0
        val smooth = generateSmoothedPath(waypoints)
        var total = 0.0
        for (i in 1 until smooth.size) {
            total += GpxParser.haversineMeters(
                smooth[i - 1].latitude, smooth[i - 1].longitude,
                smooth[i].latitude, smooth[i].longitude
            )
        }
        return total
    }

    fun estimatedDurationMs(): Long {
        val dist = estimatedDistanceMeters()
        if (dist <= 0.1) return 0L
        return ((dist / speedMps) * 1000.0).toLong().coerceAtLeast(2_000L)
    }

    fun previewPolylinePoints(): List<GeoCoordinate> {
        return generateSmoothedPath(waypoints)
    }

    /**
     * Generates a smooth, timestamped GpxTrack suitable for continuous playback without jumps.
     */
    fun buildTrack(
        name: String,
        existingTrackId: String? = null,
        startEpochMs: Long = System.currentTimeMillis()
    ): GpxTrack {
        require(waypoints.size >= 2) { "请至少在地图上添加 2 个路径点" }
        val finalName = name.trim().ifEmpty { "自定义轨迹" }
        val smoothCoords = generateSmoothedPath(waypoints)

        val gpxPoints = mutableListOf<GpxPoint>()
        var cumulativeDist = 0.0
        gpxPoints.add(
            GpxPoint(
                latitude = smoothCoords.first().latitude,
                longitude = smoothCoords.first().longitude,
                elevation = smoothCoords.first().altitude,
                timeMs = startEpochMs
            )
        )

        var lastTimeMs = startEpochMs
        for (i in 1 until smoothCoords.size) {
            val prev = smoothCoords[i - 1]
            val cur = smoothCoords[i]
            val segDist = GpxParser.haversineMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
            cumulativeDist += segDist
            val offsetMs = ((cumulativeDist / speedMps) * 1000.0).toLong()
            val t = maxOf(startEpochMs + offsetMs, lastTimeMs + 200L)
            lastTimeMs = t
            gpxPoints.add(
                GpxPoint(
                    latitude = cur.latitude,
                    longitude = cur.longitude,
                    elevation = cur.altitude,
                    timeMs = t
                )
            )
        }

        val durationMs = (gpxPoints.last().timeMs!! - gpxPoints.first().timeMs!!).coerceAtLeast(1_000L)
        return GpxTrack(
            id = existingTrackId ?: UUID.randomUUID().toString(),
            name = finalName,
            points = gpxPoints,
            totalDistanceMeters = cumulativeDist,
            durationMs = durationMs,
            hasTimestamps = true,
            createdAtMs = startEpochMs
        )
    }

    private fun pushUndo() {
        undoStack.addLast(currentSnapshot())
        if (undoStack.size > MAX_HISTORY) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    private fun currentSnapshot() = TrackEditorSnapshot(
        waypoints = waypoints.toList(),
        selectedIndex = selectedIndex,
        speedMps = speedMps
    )

    companion object {
        const val MIN_SPEED_MPS = 0.5
        const val MAX_SPEED_MPS = 35.0
        private const val MAX_HISTORY = 50
        private const val SUBDIVIDE_STEP_METERS = 25.0

        /**
         * Densifies segments and applies gentle Chaikin corner smoothing for >= 3 points
         * so playback bearing/speed transitions feel natural while preserving exact start & end.
         */
        fun generateSmoothedPath(raw: List<GeoCoordinate>): List<GeoCoordinate> {
            if (raw.size < 2) return raw
            // 1) Gentle single-pass Chaikin corner smoothing when >= 3 waypoints
            val smoothedControl = if (raw.size >= 3) {
                buildList {
                    add(raw.first())
                    for (i in 0 until raw.lastIndex) {
                        val a = raw[i]
                        val b = raw[i + 1]
                        if (i > 0) {
                            add(lerp(a, b, 0.2))
                        }
                        if (i < raw.lastIndex - 1) {
                            add(lerp(a, b, 0.8))
                        }
                    }
                    add(raw.last())
                }
            } else {
                raw
            }

            // 2) Distance-based densification so long segments interpolate smoothly
            val dense = mutableListOf<GeoCoordinate>()
            dense.add(smoothedControl.first())
            for (i in 1 until smoothedControl.size) {
                val a = smoothedControl[i - 1]
                val b = smoothedControl[i]
                val dist = GpxParser.haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
                val steps = ceil(dist / SUBDIVIDE_STEP_METERS).toInt().coerceIn(1, 40)
                for (s in 1..steps) {
                    dense.add(lerp(a, b, s.toDouble() / steps.toDouble()))
                }
            }
            return dense
        }

        private fun lerp(a: GeoCoordinate, b: GeoCoordinate, t: Double): GeoCoordinate {
            return GeoCoordinate(
                latitude = a.latitude + (b.latitude - a.latitude) * t,
                longitude = a.longitude + (b.longitude - a.longitude) * t,
                altitude = a.altitude + (b.altitude - a.altitude) * t,
                accuracy = 4.5f
            )
        }

        /**
         * Extracts a manageable set of editable control waypoints when opening an existing dense GPX track.
         */
        fun sampleEditableWaypoints(track: GpxTrack, maxControlPoints: Int = 24): List<GeoCoordinate> {
            val pts = track.points
            if (pts.isEmpty()) return emptyList()
            if (pts.size <= maxControlPoints) {
                return pts.map { GeoCoordinate(it.latitude, it.longitude, it.elevation, 4.5f) }
            }
            val result = mutableListOf<GeoCoordinate>()
            val step = (pts.size - 1).toDouble() / (maxControlPoints - 1).toDouble()
            for (i in 0 until maxControlPoints) {
                val idx = if (i == maxControlPoints - 1) {
                    pts.lastIndex
                } else {
                    (i * step).toInt().coerceIn(0, pts.lastIndex)
                }
                val p = pts[idx]
                result.add(GeoCoordinate(p.latitude, p.longitude, p.elevation, 4.5f))
            }
            return result
        }
    }
}
