package io.github.lantercx.gpssimulator.data

import io.github.lantercx.gpssimulator.engine.GpxParser
import io.github.lantercx.gpssimulator.model.SavedPlace
import io.github.lantercx.gpssimulator.model.SimulationMode
import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import io.github.lantercx.gpssimulator.model.TargetUidFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageSnapshotAndFilterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun appStorage_persistsPlacesTracksAndTargetPackages() {
        val storage = AppStorage(tempFolder.newFolder("store"))
        val places = listOf(SavedPlace("p1", "北京", 39.9042, 116.4074, 43.0, 5.0f, 123L))
        storage.savePlaces(places)
        assertEquals(places, storage.loadPlaces())

        val track = GpxParser.parse(GpxParser.createSampleGpxXml())
        storage.saveTracks(listOf(track))
        val loadedTracks = storage.loadTracks()
        assertEquals(1, loadedTracks.size)
        assertEquals(track.name, loadedTracks.first().name)
        assertEquals(track.points.size, loadedTracks.first().points.size)

        val targets = setOf("com.example.a", "com.example.b")
        storage.saveTargetPackages(targets)
        assertEquals(targets, storage.loadTargetPackages())
    }

    @Test
    fun snapshot_jsonRoundTripAndTtlValidation() {
        val snap = SimulationSnapshot(
            active = true,
            generation = 7L,
            expiresAtElapsedRealtimeMs = 15_000L,
            latitude = 31.2304,
            longitude = 121.4737,
            altitude = 12.0,
            accuracy = 4.0f,
            speed = 1.5f,
            bearing = 90.0f,
            timeMs = 1_700_000_000_000L,
            elapsedRealtimeNanos = 10_000_000_000L,
            mode = SimulationMode.FIXED_POINT.name,
            targetUids = setOf(1000, 1001, 10200, 10300) // 1000/1001 must be stripped
        )

        val parsed = SimulationSnapshot.fromJson(snap.toJson())
        assertTrue(parsed.isValidAt(14_999L))
        assertFalse(parsed.isValidAt(15_001L)) // TTL expired -> fail-open
        assertEquals(setOf(10200, 10300), parsed.targetUids)
    }

    @Test
    fun targetUidFilter_strictlyProtectsCoreSystemUids() {
        val activeSnap = SimulationSnapshot(
            active = true,
            expiresAtElapsedRealtimeMs = 20_000L,
            latitude = 39.9,
            longitude = 116.4,
            targetUids = setOf(1000, 1001, 10250)
        )
        // Core system UIDs (< 10000) must NEVER be filtered
        assertFalse(TargetUidFilter.isSelectableAppUid(0))
        assertFalse(TargetUidFilter.isSelectableAppUid(1000))
        assertFalse(TargetUidFilter.isSelectableAppUid(1001))
        assertFalse(TargetUidFilter.shouldFilter(1000, activeSnap, 15_000L))
        assertFalse(TargetUidFilter.shouldFilter(1001, activeSnap, 15_000L))

        // Selected user app UID is filtered only when active & within TTL
        assertTrue(TargetUidFilter.shouldFilter(10250, activeSnap, 15_000L))
        assertFalse(TargetUidFilter.shouldFilter(10250, activeSnap, 25_000L))
        assertFalse(TargetUidFilter.shouldFilter(10999, activeSnap, 15_000L))

        // IPC caller authorization
        assertTrue(TargetUidFilter.isAuthorizedIpcCaller(1000, 10500))
        assertTrue(TargetUidFilter.isAuthorizedIpcCaller(1001, 10500))
        assertTrue(TargetUidFilter.isAuthorizedIpcCaller(10500, 10500))
        assertFalse(TargetUidFilter.isAuthorizedIpcCaller(10600, 10500))
    }
}
