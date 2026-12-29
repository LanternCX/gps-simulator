package io.github.lantercx.gpssimulator.engine

import io.github.lantercx.gpssimulator.model.GeoCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class KinematicsAndGnssTest {

    @Test
    fun kinematics_fixedPointIsMonotonicAndCoherent() {
        val gen = KinematicsGenerator(Random(42))
        val base = GeoCoordinate(39.9042, 116.4074, 45.0, 5.0f)

        val f1 = gen.nextFixedPointSnapshot(base, 1L, 1_700_000_000_000L, 10_000L, 10_000_000_000L, setOf(10123))
        val f2 = gen.nextFixedPointSnapshot(base, 1L, 1_700_000_001_000L, 11_000L, 11_000_000_000L, setOf(10123))

        assertTrue(f2.elapsedRealtimeNanos > f1.elapsedRealtimeNanos)
        assertTrue(f2.timeMs >= f1.timeMs)
        // Micro-jitter stays within < 1 meter of base point
        val drift = GpxParser.haversineMeters(base.latitude, base.longitude, f2.latitude, f2.longitude)
        assertTrue("Expected micro-jitter < 1m, got $drift", drift < 1.0)
        assertEquals(0f, f2.speed, 0.001f)
    }

    @Test
    fun kinematics_trackModeProducesConsistentSpeedAndBearing() {
        val track = GpxParser.parse(GpxParser.createSampleGpxXml())
        val engine = TrackPlaybackEngine(track)
        val gen = KinematicsGenerator(Random(7))

        val s1 = engine.advance(1_000L)
        val snap1 = gen.nextTrackSnapshot(s1, 1L, 1_700_000_000_000L, 10_000L, 10_000_000_000L, emptySet())
        val s2 = engine.advance(1_000L)
        val snap2 = gen.nextTrackSnapshot(s2, 1L, 1_700_000_001_000L, 11_000L, 11_000_000_000L, emptySet())

        assertTrue(snap2.elapsedRealtimeNanos > snap1.elapsedRealtimeNanos)
        assertTrue(snap2.speed > 0f && snap2.speed < 25f)
        assertTrue(snap2.bearing in 0f..360f)
    }

    @Test
    fun gnssSynthesizer_multiConstellationAndDynamicCn0() {
        val gen = KinematicsGenerator(Random(1))
        val snap = gen.nextFixedPointSnapshot(
            GeoCoordinate(39.9042, 116.4074, 45.0, 4.5f),
            1L, 1_700_000_000_000L, 10_000L, 10_000_000_000L, emptySet()
        )
        val satsT1 = GnssDataSynthesizer.generateSatellites(snap, 1000L)
        val satsT2 = GnssDataSynthesizer.generateSatellites(snap, 1300L)

        val constellations = satsT1.map { it.constellationType }.toSet()
        assertTrue("Should contain >= 3 constellations", constellations.size >= 3)
        val usedCount = satsT1.count { it.usedInFix }
        assertTrue("usedInFix should be in 6..12, got $usedCount", usedCount in 6..12)
        assertTrue(satsT1.all { it.cn0DbHz in 20f..45f })
        assertTrue("CN0 should vary over time", satsT1.first().cn0DbHz != satsT2.first().cn0DbHz)
    }

    @Test
    fun nmeaSynthesizer_checksumsAndFieldsAreValid() {
        val gen = KinematicsGenerator(Random(1))
        val snap = gen.nextFixedPointSnapshot(
            GeoCoordinate(39.9042, 116.4074, 45.0, 4.5f),
            1L, 1_700_000_000_000L, 10_000L, 10_000_000_000L, emptySet()
        )
        val sats = GnssDataSynthesizer.generateSatellites(snap, 1000L)
        val sentences = GnssDataSynthesizer.generateNmeaSentences(snap, sats)

        assertEquals(4, sentences.size)
        assertTrue(sentences[0].startsWith("\$GPGGA,"))
        assertTrue(sentences[1].startsWith("\$GPRMC,"))
        assertTrue(sentences[2].startsWith("\$GPGSA,"))
        assertTrue(sentences[3].startsWith("\$GPGSV,"))
        sentences.forEach { sentence ->
            assertTrue("Invalid NMEA checksum: $sentence", GnssDataSynthesizer.verifyNmeaChecksum(sentence))
        }
        assertTrue(sentences[0].contains(",N,"))
        assertTrue(sentences[0].contains(",E,"))
    }
}
