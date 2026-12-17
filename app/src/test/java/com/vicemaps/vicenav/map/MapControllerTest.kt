package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.VehicleState
import org.junit.Assert.assertEquals
import org.junit.Test

class MapControllerTest {

    private fun fix(speedKmh: Float, bearing: Float) = VehicleState(
        lat = 25.7746,
        lon = -80.1408,
        speedKmh = speedKmh,
        bearing = bearing,
        accuracy = 4f,
        timestamp = 1_000L,
    )

    @Test
    fun `puck follows travel bearing while moving even with device heading`() {
        val controller = MapController()
        controller.setDeviceHeading(120f)
        controller.onLocation(fix(speedKmh = 40f, bearing = 30f))
        controller.tick(0.1)

        val marker = controller.marker.value!!
        assertEquals(30.0, marker.puckBearingDeg, 1.0)
        assertEquals(30.0, marker.bearingDeg, 1.0)
    }

    @Test
    fun `puck follows device heading when stopped`() {
        val controller = MapController()
        controller.onLocation(fix(speedKmh = 0f, bearing = 30f))
        controller.setDeviceHeading(120f)
        repeat(30) { controller.tick(0.05) }

        val marker = controller.marker.value!!
        assertEquals(120.0, marker.puckBearingDeg, 1.0)
        // Travel bearing (and camera) stays on the GPS bearing.
        assertEquals(30.0, marker.bearingDeg, 1.0)
    }

    @Test
    fun `puck falls back to travel bearing when device heading is cleared`() {
        val controller = MapController()
        controller.onLocation(fix(speedKmh = 0f, bearing = 30f))
        controller.setDeviceHeading(120f)
        repeat(20) { controller.tick(0.05) }
        controller.setDeviceHeading(null)
        controller.tick(0.05)

        assertEquals(30.0, controller.marker.value!!.puckBearingDeg, 1.0)
    }

    @Test
    fun `map bearing flow normalizes live camera bearing`() {
        val controller = MapController()
        controller.onMapBearingChanged(-90.0)
        assertEquals(270.0, controller.mapBearing.value, 0.001)
        controller.onMapBearingChanged(450.0)
        assertEquals(90.0, controller.mapBearing.value, 0.001)
    }
}
