package io.github.lantercx.gpssimulator.engine

import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.SimulationMode
import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Generates physically coherent kinematic frames:
 * - Monotonic elapsedRealtimeNanos (never backwards, never ahead of wall-clock monotonic source)
 * - Fixed point keeps coordinates stable with tiny natural accuracy/altitude micro-jitter
 * - Track mode derives speed & bearing smoothly from actual displacement
 */
class KinematicsGenerator(
    private val random: Random = Random.Default
) {
    private var lastElapsedNanos: Long = 0L
    private var lastTimeMs: Long = 0L
    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var lastBearing: Float = 0f
    private var tickCount: Long = 0L

    fun reset() {
        lastLat = null
        lastLon = null
        lastBearing = 0f
        tickCount = 0L
    }

    fun nextFixedPointSnapshot(
        coordinate: GeoCoordinate,
        generation: Long,
        nowTimeMs: Long,
        nowElapsedMs: Long,
        nowElapsedNanos: Long,
        targetUids: Set<Int>,
        ttlMs: Long = SimulationSnapshot.DEFAULT_TTL_MS
    ): SimulationSnapshot {
        tickCount++
        val safeNanos = ensureMonotonicNanos(nowElapsedNanos)
        val safeTimeMs = ensureMonotonicTimeMs(nowTimeMs)

        // Micro-jitter (< ~0.25m) so consecutive frames are not byte-identical dead values
        val phase = tickCount * 0.45
        val jitterLat = sin(phase) * 0.0000018 + (random.nextDouble() - 0.5) * 0.0000008
        val jitterLon = cos(phase) * 0.0000018 + (random.nextDouble() - 0.5) * 0.0000008
        val lat = (coordinate.latitude + jitterLat).coerceIn(-90.0, 90.0)
        val lon = (coordinate.longitude + jitterLon).coerceIn(-180.0, 180.0)
        val alt = coordinate.altitude + sin(phase * 0.7) * 0.35
        val acc = (coordinate.accuracy + (random.nextFloat() - 0.5f) * 0.8f).coerceIn(1.5f, 50.0f)

        lastLat = lat
        lastLon = lon

        return SimulationSnapshot(
            active = true,
            generation = generation,
            expiresAtElapsedRealtimeMs = nowElapsedMs + ttlMs,
            latitude = lat,
            longitude = lon,
            altitude = alt,
            accuracy = acc,
            speed = 0.0f,
            bearing = lastBearing,
            timeMs = safeTimeMs,
            elapsedRealtimeNanos = safeNanos,
            mode = SimulationMode.FIXED_POINT.name,
            targetUids = targetUids
        )
    }

    fun nextTrackSnapshot(
        sample: TrackSample,
        generation: Long,
        nowTimeMs: Long,
        nowElapsedMs: Long,
        nowElapsedNanos: Long,
        targetUids: Set<Int>,
        ttlMs: Long = SimulationSnapshot.DEFAULT_TTL_MS
    ): SimulationSnapshot {
        tickCount++
        val prevNanos = lastElapsedNanos
        val safeNanos = ensureMonotonicNanos(nowElapsedNanos)
        val safeTimeMs = ensureMonotonicTimeMs(nowTimeMs)

        val lat = sample.coordinate.latitude.coerceIn(-90.0, 90.0)
        val lon = sample.coordinate.longitude.coerceIn(-180.0, 180.0)
        val alt = sample.coordinate.altitude + sin(tickCount * 0.3) * 0.25
        val acc = (sample.coordinate.accuracy + (random.nextFloat() - 0.5f) * 0.6f).coerceIn(2.0f, 30.0f)

        val computedBearing = if (lastLat != null && lastLon != null) {
            val d = GpxParser.haversineMeters(lastLat!!, lastLon!!, lat, lon)
            if (d > 0.2) {
                GpxParser.bearingDegrees(lastLat!!, lastLon!!, lat, lon)
            } else {
                sample.bearingDeg
            }
        } else {
            sample.bearingDeg
        }

        val computedSpeed = if (lastLat != null && lastLon != null && prevNanos > 0L) {
            val dtSec = ((safeNanos - prevNanos) / 1_000_000_000.0).coerceAtLeast(0.05)
            val d = GpxParser.haversineMeters(lastLat!!, lastLon!!, lat, lon)
            val derived = (d / dtSec).toFloat()
            if (sample.speedMps <= 0.01f) 0f else ((derived * 0.5f) + (sample.speedMps * 0.5f)).coerceIn(0f, 120f)
        } else {
            sample.speedMps
        }

        lastLat = lat
        lastLon = lon
        if (computedBearing > 0f) lastBearing = computedBearing

        return SimulationSnapshot(
            active = true,
            generation = generation,
            expiresAtElapsedRealtimeMs = nowElapsedMs + ttlMs,
            latitude = lat,
            longitude = lon,
            altitude = alt,
            accuracy = acc,
            speed = computedSpeed,
            bearing = lastBearing,
            timeMs = safeTimeMs,
            elapsedRealtimeNanos = safeNanos,
            mode = SimulationMode.TRACK_PLAYBACK.name,
            targetUids = targetUids
        )
    }

    private fun ensureMonotonicNanos(nowElapsedNanos: Long): Long {
        val candidate = if (nowElapsedNanos > lastElapsedNanos) {
            nowElapsedNanos
        } else {
            lastElapsedNanos + 1_000_000L
        }
        lastElapsedNanos = candidate
        return candidate
    }

    private fun ensureMonotonicTimeMs(nowTimeMs: Long): Long {
        val candidate = if (nowTimeMs >= lastTimeMs) nowTimeMs else lastTimeMs
        lastTimeMs = candidate
        return candidate
    }
}
