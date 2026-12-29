package io.github.lantercx.gpssimulator.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackEditorEngineTest {

    @Test
    fun editOperations_appendInsertMoveDeleteClearAndUndoRedo() {
        val engine = TrackEditorEngine()
        assertFalse(engine.canUndo)
        assertFalse(engine.canRedo)
        assertFalse(engine.isDirty)

        engine.appendPoint(39.9000, 116.4000)
        engine.appendPoint(39.9020, 116.4020)
        assertEquals(2, engine.waypoints.size)
        assertEquals(1, engine.selectedIndex)
        assertTrue(engine.isDirty)
        assertTrue(engine.canUndo)

        // Select first point and insert midpoint between #0 and #1
        engine.selectPoint(0)
        assertTrue(engine.insertMidpointAfterSelected())
        assertEquals(3, engine.waypoints.size)
        assertEquals(39.9010, engine.waypoints[1].latitude, 1e-6)
        assertEquals(116.4010, engine.waypoints[1].longitude, 1e-6)

        // Move midpoint
        engine.movePoint(1, 39.9015, 116.4005)
        assertEquals(39.9015, engine.waypoints[1].latitude, 1e-6)

        // Undo move -> restores previous midpoint
        assertTrue(engine.undo())
        assertEquals(39.9010, engine.waypoints[1].latitude, 1e-6)
        assertTrue(engine.canRedo)

        // Redo move -> re-applies moved midpoint
        assertTrue(engine.redo())
        assertEquals(39.9015, engine.waypoints[1].latitude, 1e-6)

        // Delete middle point
        engine.deletePoint(1)
        assertEquals(2, engine.waypoints.size)

        // Clear all and undo clear
        engine.clearAll()
        assertEquals(0, engine.waypoints.size)
        assertNull(engine.selectedIndex)
        assertTrue(engine.undo())
        assertEquals(2, engine.waypoints.size)
    }

    @Test
    fun buildTrack_generatesSmoothDensifiedPathAndMonotonicTimeline() {
        val engine = TrackEditorEngine(initialSpeedMps = RouteSpeedPreset.BIKE.speedMps)
        engine.appendPoint(39.9000, 116.4000)
        engine.appendPoint(39.9020, 116.4000)
        engine.appendPoint(39.9020, 116.4025)

        val track = engine.buildTrack("测试自定义路线", startEpochMs = 1_700_000_000_000L)
        assertEquals("测试自定义路线", track.name)
        assertTrue(track.hasTimestamps)
        assertTrue("Expected densified smooth path > 10 points, got ${track.points.size}", track.points.size > 10)
        assertTrue(track.totalDistanceMeters > 350.0)
        assertTrue(track.durationMs > 50_000L)

        // Verify strict monotonic timestamps and no sudden teleportation jumps
        for (i in 1 until track.points.size) {
            val prev = track.points[i - 1]
            val cur = track.points[i]
            assertTrue("Timestamps must strictly increase", cur.timeMs!! > prev.timeMs!!)
            val segDist = GpxParser.haversineMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
            assertTrue("Segment step should be smooth (< 35m), got $segDist", segDist < 35.0)
        }

        // Verify exact start and end preservation
        assertEquals(39.9000, track.points.first().latitude, 1e-6)
        assertEquals(116.4025, track.points.last().longitude, 1e-6)
    }

    @Test
    fun speedAndTargetDuration_updateEstimatedDuration() {
        val engine = TrackEditorEngine(initialSpeedMps = RouteSpeedPreset.WALK.speedMps)
        engine.appendPoint(39.9000, 116.4000)
        engine.appendPoint(39.9050, 116.4000)

        val walkDur = engine.estimatedDurationMs()
        engine.setSpeedMps(RouteSpeedPreset.DRIVE.speedMps)
        val driveDur = engine.estimatedDurationMs()
        assertTrue("Driving duration ($driveDur) should be much shorter than walking ($walkDur)", driveDur < walkDur / 4)

        engine.setTargetDurationMs(120_000L)
        assertEquals(120_000.0, engine.estimatedDurationMs().toDouble(), 3_000.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildTrack_withFewerThanTwoPoints_throws() {
        val engine = TrackEditorEngine()
        engine.appendPoint(39.9000, 116.4000)
        engine.buildTrack("单点无效")
    }

    @Test
    fun sampleEditableWaypoints_capsDenseImportedTracks() {
        val sample = GpxParser.parse(GpxParser.createSampleGpxXml())
        val denseEngine = TrackEditorEngine(TrackEditorEngine.sampleEditableWaypoints(sample))
        val denseTrack = denseEngine.buildTrack("密集轨迹")
        assertTrue(denseTrack.points.size > 30)

        val sampled = TrackEditorEngine.sampleEditableWaypoints(denseTrack, maxControlPoints = 12)
        assertEquals(12, sampled.size)
        assertEquals(denseTrack.points.first().latitude, sampled.first().latitude, 1e-6)
        assertEquals(denseTrack.points.last().latitude, sampled.last().latitude, 1e-6)
    }
}
