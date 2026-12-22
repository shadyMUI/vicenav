package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.OffScreenIndicator.Point
import com.vicemaps.vicenav.map.OffScreenIndicator.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OffScreenIndicatorTest {
    private val safe = Rect(20f, 200f, 520f, 900f)
    private val origin = Point(270f, 775f)
    private val center = GeoPoint(45.0803, 7.5930)

    private fun place(projected: Point, target: GeoPoint, bearing: Double = 0.0) =
        OffScreenIndicator.place(projected, origin, safe, center, target, bearing)

    @Test
    fun `a visible target has no dot`() {
        assertNull(place(Point(300f, 500f), GeoPoint(45.0813, 7.5931)))
    }

    @Test
    fun `a target ahead keeps the projected direction`() {
        val dot = place(Point(270f, -400f), GeoPoint(45.2, 7.5930))!!
        assertEquals(270f, dot.x, 0.5f)
        assertEquals(200f, dot.y, 0.5f)
    }

    @Test
    fun `a target behind the camera to the east is shown on the right, not mirrored to the left`() {
        // Via Roma, seen from Collegno with the map facing north: the projection says "far left".
        val dot = place(Point(-4000f, 300f), GeoPoint(45.0690, 7.6820))!!
        assertEquals(520f, dot.x, 0.5f)
        assertTrue(dot.y > origin.y)
    }

    @Test
    fun `a target straight behind is shown at the bottom even if mirrored inside the screen`() {
        val dot = place(Point(272f, 260f), GeoPoint(44.9, 7.5930))
        assertNotNull(dot)
        assertEquals(900f, dot!!.y, 0.5f)
        assertEquals(270f, dot.x, 1f)
    }

    @Test
    fun `the camera bearing turns the direction`() {
        // Facing east, a target to the west is behind and one to the south is on the right.
        assertEquals(900f, place(Point(270f, 210f), GeoPoint(45.0803, 7.3), 90.0)!!.y, 0.5f)
        assertEquals(520f, place(Point(-900f, 775f), GeoPoint(44.9, 7.5930), 90.0)!!.x, 0.5f)
    }

    @Test
    fun `a target on the camera point has no dot`() {
        assertNull(place(Point(271f, 774f), center))
    }
}
