package io.github.lantercx.gpssimulator.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWindowStateTest {

    @Test
    fun initialState_isIdleWithZeroPolling() {
        val state = WakeWindowState(1_500L)
        assertFalse(state.shouldPollAt(0L))
        assertFalse(state.shouldPollAt(10_000L))
        assertEquals(0L, state.remainingWindowMs(10_000L))
    }

    @Test
    fun onWake_opensWindowAndExpiresCleanly() {
        val state = WakeWindowState(1_500L)
        state.onWake(10_000L)

        assertTrue(state.shouldPollAt(10_000L))
        assertTrue(state.shouldPollAt(11_499L))
        assertEquals(1_000L, state.remainingWindowMs(10_500L))

        // At and after 11_500ms -> back to idle (zero polling)
        assertFalse(state.shouldPollAt(11_500L))
        assertFalse(state.shouldPollAt(12_000L))
        assertEquals(0L, state.remainingWindowMs(12_000L))
    }

    @Test
    fun onWake_extendsMonotonicallyWithoutShrinking() {
        val state = WakeWindowState(1_500L)
        assertEquals(11_500L, state.onWake(10_000L))
        // Repeated wake at 10_800 extends to 12_300
        assertEquals(12_300L, state.onWake(10_800L))
        // Out-of-order earlier timestamp must not shrink awakeUntil
        assertEquals(12_300L, state.onWake(10_200L))
        assertTrue(state.shouldPollAt(12_200L))
        assertFalse(state.shouldPollAt(12_300L))
    }
}
