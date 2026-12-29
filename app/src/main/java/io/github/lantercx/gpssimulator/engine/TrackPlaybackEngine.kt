package io.github.lantercx.gpssimulator.engine

import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.GpxTrack

data class TrackSample(
    val coordinate: GeoCoordinate,
    val speedMps: Float,
    val bearingDeg: Float,
    val progress: Float,
    val elapsedMs: Long,
    val finished: Boolean
)

class TrackPlaybackEngine(
    private val track: GpxTrack,
    defaultSpeedMps: Double = GpxParser.DEFAULT_SPEED_MPS
) {
    private val cumulativeTimelineMs: LongArray
    val totalDurationMs: Long

    var speedMultiplier: Float = 1.0f
        set(value) {
            field = value.coerceIn(0.25f, 50.0f)
        }

    var loopEnabled: Boolean = false
    var isPaused: Boolean = false
    var elapsedTrackMs: Double = 0.0
        private set

    init {
        require(track.points.size >= 2) { "Track must contain at least 2 points" }
        val n = track.points.size
        cumulativeTimelineMs = LongArray(n)
        if (track.hasTimestamps) {
            val t0 = track.points.first().timeMs!!
            for (i in 0 until n) {
                cumulativeTimelineMs[i] = (track.points[i].timeMs!! - t0).coerceAtLeast(0L)
            }
        } else {
            var accMs = 0.0
            cumulativeTimelineMs[0] = 0L
            for (i in 1 until n) {
                val dist = GpxParser.haversineMeters(
                    track.points[i - 1].latitude, track.points[i - 1].longitude,
                    track.points[i].latitude, track.points[i].longitude
                )
                accMs += (dist / defaultSpeedMps) * 1000.0
                cumulativeTimelineMs[i] = accMs.toLong()
            }
        }
        totalDurationMs = cumulativeTimelineMs.last().coerceAtLeast(1_000L)
    }

    fun seekToFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        elapsedTrackMs = totalDurationMs * clamped.toDouble()
    }

    fun reset() {
        elapsedTrackMs = 0.0
        isPaused = false
    }

    fun advance(deltaRealMs: Long): TrackSample {
        var finished = false
        if (!isPaused && deltaRealMs > 0L) {
            elapsedTrackMs += deltaRealMs * speedMultiplier.toDouble()
            if (elapsedTrackMs >= totalDurationMs) {
                if (loopEnabled) {
                    elapsedTrackMs %= totalDurationMs.toDouble()
                } else {
                    elapsedTrackMs = totalDurationMs.toDouble()
                    finished = true
                }
            }
        }
        return sampleAt(elapsedTrackMs, finished)
    }

    fun currentSample(): TrackSample {
        val finished = !loopEnabled && elapsedTrackMs >= totalDurationMs
        return sampleAt(elapsedTrackMs, finished)
    }

    private fun sampleAt(targetMs: Double, finished: Boolean): TrackSample {
        val clampedMs = targetMs.coerceIn(0.0, totalDurationMs.toDouble())
        val pts = track.points
        var segIdx = 0
        while (segIdx < pts.size - 2 && cumulativeTimelineMs[segIdx + 1] < clampedMs) {
            segIdx++
        }
        val p0 = pts[segIdx]
        val p1 = pts[segIdx + 1]
        val t0 = cumulativeTimelineMs[segIdx].toDouble()
        val t1 = cumulativeTimelineMs[segIdx + 1].toDouble()
        val segDurMs = (t1 - t0).coerceAtLeast(1.0)
        val frac = ((clampedMs - t0) / segDurMs).coerceIn(0.0, 1.0)

        val lat = p0.latitude + (p1.latitude - p0.latitude) * frac
        val lon = p0.longitude + (p1.longitude - p0.longitude) * frac
        val ele = p0.elevation + (p1.elevation - p0.elevation) * frac
        val distM = GpxParser.haversineMeters(p0.latitude, p0.longitude, p1.latitude, p1.longitude)
        val baseSpeedMps = (distM / (segDurMs / 1000.0)).toFloat()
        val effectiveSpeed = if (isPaused || finished) 0f else (baseSpeedMps * speedMultiplier).coerceIn(0f, 120f)
        val bearing = if (distM > 0.05) {
            GpxParser.bearingDegrees(p0.latitude, p0.longitude, p1.latitude, p1.longitude)
        } else {
            0f
        }

        return TrackSample(
            coordinate = GeoCoordinate(lat, lon, ele, accuracy = 4.5f),
            speedMps = effectiveSpeed,
            bearingDeg = bearing,
            progress = (clampedMs / totalDurationMs.toDouble()).toFloat().coerceIn(0f, 1f),
            elapsedMs = clampedMs.toLong(),
            finished = finished
        )
    }
}
