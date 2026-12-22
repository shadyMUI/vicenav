package com.vicemaps.vicenav.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BearingSmootherTest {
    @Test
    fun `heading is frozen when stopped`() {
        val smoother = BearingSmoother()
        smoother.smooth(90f, 30f, 1f)
        assertEquals(90f, smoother.smooth(270f, 2f, 1f), 0.01f)
    }

    @Test
    fun `walking heading turns once the threshold is lowered`() {
        val smoother = BearingSmoother()
        smoother.smooth(90f, 30f, 1f)
        smoother.minSpeedKmh = 1.5f
        repeat(5) { smoother.smooth(180f, 4.5f, 1f) }
        assertEquals(180f, smoother.current!!, 1f)
    }

    @Test
    fun `north crossing takes the short way`() {
        val smoother = BearingSmoother()
        smoother.smooth(350f, 40f, 1f)
        val next = smoother.smooth(10f, 40f, 0.2f)
        assertTrue("was $next", next > 350f || next < 10f)
    }
}
