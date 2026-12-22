package com.vicemaps.vicenav.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingUtterancesTest {
    private val pending = PendingUtterances(maxAlertAgeMillis = 5_000L)

    @Test
    fun `audio focus is released only after the last utterance`() {
        pending.add("1", "Gira a destra.", isAlert = false, createdAtMillis = 0L)
        pending.add("2", "Autovelox tra 300 metri.", isAlert = true, createdAtMillis = 500L)
        assertFalse(pending.remove("1"))
        assertTrue(pending.remove("2"))
        assertFalse(pending.remove("2")) // late duplicate callback
    }

    @Test
    fun `an instruction gives back the recent alerts it cuts`() {
        pending.add("1", "Autovelox tra 300 metri.", isAlert = true, createdAtMillis = 1_000L)
        pending.add("2", "Gira a destra.", isAlert = false, createdAtMillis = 1_500L)
        assertEquals(listOf(InterruptedAlert("Autovelox tra 300 metri.", 1_000L)), pending.flush(nowMillis = 3_000L))
        // The engine reports the flushed ones later: they must not release the focus.
        pending.add("3", "Gira a sinistra.", isAlert = false, createdAtMillis = 3_000L)
        assertFalse(pending.remove("1"))
        assertTrue(pending.remove("3"))
    }

    @Test
    fun `old alerts and stopped speech are not read again`() {
        pending.add("1", "Autovelox tra 300 metri.", isAlert = true, createdAtMillis = 0L)
        assertTrue(pending.flush(nowMillis = 6_000L).isEmpty())
        pending.add("2", "Autovelox tra 300 metri.", isAlert = true, createdAtMillis = 6_000L)
        pending.clear()
        assertTrue(pending.flush(nowMillis = 6_100L).isEmpty())
    }
}
