package com.vicemaps.vicenav.ui.drive

import org.junit.Assert.assertEquals
import org.junit.Test

class PoiFocusPaddingTest {
    @Test
    fun `card and top bar are both avoided when there is room`() {
        assertEquals(100 to 450, poiFocusPadding(heightPx = 800, topPx = 100, bottomPx = 450, minVisiblePx = 72))
    }

    @Test
    fun `a tall card always leaves some map visible`() {
        assertEquals(0 to 328, poiFocusPadding(heightPx = 400, topPx = 128, bottomPx = 390, minVisiblePx = 72))
        assertEquals(0 to 0, poiFocusPadding(heightPx = 0, topPx = 128, bottomPx = 390, minVisiblePx = 72))
    }
}
