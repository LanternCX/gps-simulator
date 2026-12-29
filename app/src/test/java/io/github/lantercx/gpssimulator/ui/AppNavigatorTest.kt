package io.github.lantercx.gpssimulator.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigatorTest {

    @Test
    fun rootTabSelectionResetsBackStack() {
        val nav = AppNavigator(RootTab.MAP)
        assertEquals(AppDestination.Root(RootTab.MAP), nav.current)
        assertFalse(nav.canNavigateBack)

        nav.navigateTo(AppDestination.Settings)
        nav.navigateTo(AppDestination.SelfCheck)
        assertTrue(nav.canNavigateBack)
        assertEquals(AppDestination.SelfCheck, nav.current)

        nav.selectRootTab(RootTab.TRACKS)
        assertEquals(AppDestination.Root(RootTab.TRACKS), nav.current)
        assertFalse(nav.canNavigateBack)
        assertNull(nav.navigateBack())
    }

    @Test
    fun secondaryNavigationPopsInOrder() {
        val nav = AppNavigator(RootTab.TRACKS)
        nav.navigateTo(AppDestination.TrackEditor(null))
        assertEquals(AppDestination.TrackEditor(null), nav.current)

        // Saving replaces TrackEditor with TrackDetail so Back returns to TrackList
        nav.replaceTop(AppDestination.TrackDetail("trk-1"))
        assertEquals(AppDestination.TrackDetail("trk-1"), nav.current)

        val popped = nav.navigateBack()
        assertEquals(AppDestination.Root(RootTab.TRACKS), popped)
        assertFalse(nav.canNavigateBack)
    }
}
