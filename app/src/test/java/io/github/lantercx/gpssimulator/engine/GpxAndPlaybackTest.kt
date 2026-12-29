package io.github.lantercx.gpssimulator.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxAndPlaybackTest {

    @Test
    fun parse_standardGpxWithTimestampsAndVendorExtensions_succeeds() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="Test">
              <trk>
                <name>晨跑测试</name>
                <trkseg>
                  <trkpt lat="39.9000" lon="116.4000">
                    <ele>40.0</ele>
                    <time>2026-01-01T00:00:00Z</time>
                    <extensions><gpxtpx:hr>135</gpxtpx:hr></extensions>
                  </trkpt>
                  <trkpt lat="39.9010" lon="116.4000">
                    <ele>42.0</ele>
                    <time>2026-01-01T00:00:20Z</time>
                  </trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()

        val track = GpxParser.parse(xml)
        assertEquals("晨跑测试", track.name)
        assertEquals(2, track.points.size)
        assertTrue(track.hasTimestamps)
        assertEquals(20_000L, track.durationMs)
        assertTrue(track.totalDistanceMeters > 100.0)
    }

    @Test
    fun parse_gpxWithoutTimestamps_fallsBackToDistanceAndDefaultSpeed() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.0">
              <rte>
                <name>无时间戳路线</name>
                <rtept lat="39.9000" lon="116.4000"><ele>30.0</ele></rtept>
                <rtept lat="39.9010" lon="116.4000"><ele>32.0</ele></rtept>
              </rte>
            </gpx>
        """.trimIndent()

        val track = GpxParser.parse(xml)
        assertFalse(track.hasTimestamps)
        assertEquals(2, track.points.size)
        assertTrue(track.durationMs > 15_000L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parse_malformedXml_throws() {
        GpxParser.parse("<gpx><trk><unclosed>")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parse_singlePointGpx_throws() {
        val xml = """<gpx version="1.1"><wpt lat="39.9" lon="116.4"/></gpx>"""
        GpxParser.parse(xml)
    }

    @Test
    fun playbackEngine_speedSeekAutoStopAndLoop() {
        val track = GpxParser.parse(GpxParser.createSampleGpxXml())
        val engine = TrackPlaybackEngine(track)
        engine.speedMultiplier = 2.0f

        val s1 = engine.advance(10_000L) // 20s in track time
        assertFalse(s1.finished)
        assertEquals(20_000L, s1.elapsedMs)
        assertTrue(s1.progress > 0f && s1.progress < 1f)
        assertTrue(s1.speedMps > 0f)

        engine.seekToFraction(0.5f)
        val mid = engine.currentSample()
        assertEquals(0.5f, mid.progress, 0.02f)

        // Advance past end without loop -> auto-stop
        val end = engine.advance(engine.totalDurationMs)
        assertTrue(end.finished)
        assertEquals(1.0f, end.progress, 0.001f)
        assertEquals(0f, end.speedMps, 0.001f)

        // Enable loop -> wraps around instead of finishing
        engine.reset()
        engine.loopEnabled = true
        engine.speedMultiplier = 1.0f
        val wrapped = engine.advance(engine.totalDurationMs + 5_000L)
        assertFalse(wrapped.finished)
        assertEquals(5_000L, wrapped.elapsedMs)
    }
}
