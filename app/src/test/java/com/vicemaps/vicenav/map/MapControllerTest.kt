package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.VehicleState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun `navigation lock keeps puck forward at rest even with device heading`() {
        val controller = MapController()
        controller.setNavigationLock(true)
        controller.onLocation(fix(speedKmh = 0f, bearing = 30f))
        controller.setDeviceHeading(120f)
        repeat(30) { controller.tick(0.05) }

        val marker = controller.marker.value!!
        assertEquals(30.0, marker.puckBearingDeg, 1.0)
        assertEquals(30.0, marker.bearingDeg, 1.0)
        assertEquals(30.0, controller.camera.value.bearingDeg, 1.0)
    }

    @Test
    fun `leaving navigation lock restores device heading puck at rest`() {
        val controller = MapController()
        controller.setNavigationLock(true)
        controller.onLocation(fix(speedKmh = 0f, bearing = 30f))
        controller.setDeviceHeading(120f)
        repeat(20) { controller.tick(0.05) }
        assertEquals(30.0, controller.marker.value!!.puckBearingDeg, 1.0)

        controller.setNavigationLock(false)
        repeat(30) { controller.tick(0.05) }
        assertEquals(120.0, controller.marker.value!!.puckBearingDeg, 1.0)
    }

    @Test
    fun `recenter after panning re-locks camera heading-up behind the vehicle`() {
        val controller = MapController()
        controller.setNavigationLock(true)
        controller.onLocation(fix(speedKmh = 40f, bearing = 30f))
        controller.onLocation(fix(speedKmh = 40f, bearing = 30f).copy(lat = 25.7800, lon = -80.1400))
        repeat(20) { controller.tick(0.05) }

        controller.onUserGesture()
        controller.syncCamera(lat = 25.70, lon = -80.20, zoom = 15.0, bearingDeg = 140.0, pitchDeg = 0.0)
        controller.tick(0.05)
        assertFalse(controller.isFollowing.value)

        controller.recenter()
        assertTrue(controller.isFollowing.value)
        repeat(120) { controller.tick(0.05) }

        val marker = controller.marker.value!!
        val camera = controller.camera.value
        assertEquals(marker.lat, camera.lat, 1e-4)
        assertEquals(marker.lon, camera.lon, 1e-4)
        assertEquals(30.0, camera.bearingDeg, 2.0)
        assertEquals(30.0, marker.puckBearingDeg, 2.0)
    }

    @Test
    fun `explore follow keeps the camera north-up while the vehicle moves`() {
        val controller = MapController()
        controller.onLocation(fix(speedKmh = 40f, bearing = 30f))
        assertEquals(0.0, controller.camera.value.bearingDeg, 1e-9)
        controller.onLocation(fix(speedKmh = 40f, bearing = 120f).copy(lat = 25.7800, lon = -80.1400))
        repeat(40) { controller.tick(0.05) }

        val marker = controller.marker.value!!
        val camera = controller.camera.value
        assertEquals(0.0, camera.bearingDeg, 1e-9)
        assertEquals(marker.lat, camera.lat, 1e-3)
        assertEquals(marker.lon, camera.lon, 1e-3)
        assertEquals(120.0, marker.puckBearingDeg, 1.0)
    }

    @Test
    fun `explore recenter returns north-up after a manual rotation`() {
        val controller = MapController()
        controller.onLocation(fix(speedKmh = 40f, bearing = 30f))
        controller.onLocation(fix(speedKmh = 40f, bearing = 30f).copy(lat = 25.7800, lon = -80.1400))
        repeat(20) { controller.tick(0.05) }

        controller.onUserGesture()
        controller.syncCamera(lat = 25.70, lon = -80.20, zoom = 15.0, bearingDeg = 140.0, pitchDeg = 0.0)
        controller.tick(0.05)
        assertFalse(controller.isFollowing.value)

        controller.recenter()
        assertTrue(controller.isFollowing.value)
        repeat(120) { controller.tick(0.05) }

        val marker = controller.marker.value!!
        val camera = controller.camera.value
        assertEquals(marker.lat, camera.lat, 1e-4)
        assertEquals(marker.lon, camera.lon, 1e-4)
        assertEquals(0.0, camera.bearingDeg, 1.0)
    }

    @Test
    fun `leaving navigation lock glides the camera back to north-up while following`() {
        val controller = MapController()
        controller.setNavigationLock(true)
        controller.onLocation(fix(speedKmh = 40f, bearing = 130f))
        controller.onLocation(fix(speedKmh = 40f, bearing = 130f).copy(lat = 25.7800, lon = -80.1400))
        repeat(40) { controller.tick(0.05) }
        assertEquals(130.0, controller.camera.value.bearingDeg, 2.0)
        assertTrue(controller.isFollowing.value)

        controller.setNavigationLock(false)
        repeat(120) { controller.tick(0.05) }

        val marker = controller.marker.value!!
        val camera = controller.camera.value
        assertEquals(0.0, camera.bearingDeg, 1.0)
        assertEquals(marker.lat, camera.lat, 1e-4)
        assertEquals(marker.lon, camera.lon, 1e-4)
        assertEquals(130.0, marker.bearingDeg, 1.0)
    }

    @Test
    fun `map bearing flow normalizes live camera bearing`() {
        val controller = MapController()
        controller.onMapBearingChanged(-90.0)
        assertEquals(270.0, controller.mapBearing.value, 0.001)
        controller.onMapBearingChanged(450.0)
        assertEquals(90.0, controller.mapBearing.value, 0.001)
    }

    @Test
    fun `walking guidance uses the compass at low speed and the car does not`() {
        val controller = MapController()
        controller.setNavigationLock(true, useCompassAtLowSpeed = true)
        controller.onLocation(fix(speedKmh = 4f, bearing = 30f))
        controller.setDeviceHeading(120f)
        repeat(30) { controller.tick(0.05) }
        assertEquals(120.0, controller.marker.value!!.puckBearingDeg, 1.0)

        controller.setNavigationLock(true)
        repeat(30) { controller.tick(0.05) }
        assertEquals(30.0, controller.marker.value!!.puckBearingDeg, 1.0)
    }
}
