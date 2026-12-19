package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.VehicleState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSwitchAnimatorTest {

    private val rome = GeoPoint(41.9009, 12.4833)
    private val florence = GeoPoint(43.7696, 11.2558)

    private fun vehicleAt(point: GeoPoint, speedKmh: Float = 40f, bearing: Float = 35f) = VehicleState(
        lat = point.lat,
        lon = point.lon,
        speedKmh = speedKmh,
        bearing = bearing,
        accuracy = 4f,
        timestamp = 1_000L,
    )

    @Test
    fun `flight activates only at or above 1500 meters when toggle is on`() {
        assertFalse(CameraSwitchAnimator.shouldUseFlight(enabled = true, distanceMeters = 1499.0))
        assertTrue(CameraSwitchAnimator.shouldUseFlight(enabled = true, distanceMeters = 1500.0))
        assertTrue(CameraSwitchAnimator.shouldUseFlight(enabled = true, distanceMeters = 5000.0))
        assertFalse(CameraSwitchAnimator.shouldUseFlight(enabled = false, distanceMeters = 50_000.0))
    }

    @Test
    fun `short distance uses 400 ms ease without flight`() {
        val near = GeoPoint(41.9050, 12.4900) // ~800 m from Rome centre
        assertTrue(rome.distanceTo(near) < CameraSwitchAnimator.FAR_THRESHOLD_METERS)
        val plan = CameraSwitchAnimator.buildSearchPlan(
            vehicle = vehicleAt(rome),
            fallbackCenter = GeoPoint(45.0, 9.0),
            currentCamera = CameraPose(0.0, 0.0, 17.2, 50.0, 20.0),
            destination = near,
            enabled = true,
        )
        assertEquals(CameraSwitchKind.EASE, plan.kind)
        assertEquals(1, plan.legs.size)
        assertEquals(CameraLegKind.EASE, plan.legs.first().kind)
        assertEquals(CameraSwitchAnimator.EASE_DURATION_MILLIS, plan.totalDurationMillis)
        assertEquals(near.lat, plan.end.lat, 1e-9)
        assertEquals(near.lon, plan.end.lon, 1e-9)
        assertEquals(CameraSwitchAnimator.TARGET_ZOOM, plan.end.zoom, 1e-9)
        assertEquals(CameraSwitchAnimator.TARGET_PITCH_DEG, plan.end.pitchDeg, 1e-9)
    }

    @Test
    fun `disabled toggle uses standard overview instead of flight or ease`() {
        val plan = CameraSwitchAnimator.buildSearchPlan(
            vehicle = vehicleAt(rome),
            fallbackCenter = rome,
            currentCamera = CameraPose(rome.lat, rome.lon, 17.0, 50.0, 0.0),
            destination = florence,
            enabled = false,
        )
        assertEquals(CameraSwitchKind.OVERVIEW, plan.kind)
        assertTrue(plan.legs.isEmpty())
        assertEquals(CameraSwitchAnimator.OVERVIEW_DURATION_MILLIS, plan.totalDurationMillis)
    }

    @Test
    fun `peak zoom uses the new distance bands`() {
        assertEquals(11.8, CameraSwitchAnimator.peakZoomFor(1500.0), 1e-9)
        assertEquals(11.8, CameraSwitchAnimator.peakZoomFor(9999.0), 1e-9)
        assertEquals(9.5, CameraSwitchAnimator.peakZoomFor(10_000.0), 1e-9)
        assertEquals(9.5, CameraSwitchAnimator.peakZoomFor(59_999.0), 1e-9)
        assertEquals(7.4, CameraSwitchAnimator.peakZoomFor(60_000.0), 1e-9)
        assertEquals(7.4, CameraSwitchAnimator.peakZoomFor(250_000.0), 1e-9)
        assertEquals(5.8, CameraSwitchAnimator.peakZoomFor(250_001.0), 1e-9)
        assertEquals(5.8, CameraSwitchAnimator.peakZoomFor(1_000_000.0), 1e-9)
    }

    @Test
    fun `flight starts from vehicle fix even when camera was dragged elsewhere`() {
        val vehicle = vehicleAt(rome)
        val draggedCamera = CameraPose(45.0, 9.0, 16.8, 48.0, 120.0)
        val plan = CameraSwitchAnimator.buildSearchPlan(
            vehicle = vehicle,
            fallbackCenter = GeoPoint(45.0, 9.0),
            currentCamera = draggedCamera,
            destination = florence,
            enabled = true,
        )
        assertEquals(CameraSwitchKind.SEARCH_FLIGHT, plan.kind)
        assertEquals(rome.lat, plan.start.lat, 1e-9)
        assertEquals(rome.lon, plan.start.lon, 1e-9)
        assertEquals(draggedCamera.zoom, plan.start.zoom, 1e-9)

        val climb = plan.legs.filter { it.kind == CameraLegKind.CLIMB }
        assertEquals(3, climb.size)
        climb.forEach { leg ->
            assertEquals(rome.lat, leg.from.lat, 1e-9)
            assertEquals(rome.lon, leg.from.lon, 1e-9)
            assertEquals(rome.lat, leg.to.lat, 1e-9)
            assertEquals(rome.lon, leg.to.lon, 1e-9)
        }
        val flight = plan.legs.single { it.kind == CameraLegKind.FLIGHT }
        assertEquals(rome.lat, flight.from.lat, 1e-9)
        assertEquals(rome.lon, flight.from.lon, 1e-9)
        assertEquals(florence.lat, flight.to.lat, 1e-9)
        assertEquals(florence.lon, flight.to.lon, 1e-9)
        assertEquals(CameraSwitchAnimator.peakZoomFor(rome.distanceTo(florence)), flight.from.zoom, 1e-9)
        assertEquals(flight.from.zoom, flight.to.zoom, 1e-9)
    }

    @Test
    fun `flight has 3 climb steps, cruise and 3 dive steps landing on destination`() {
        val plan = CameraSwitchAnimator.buildSearchPlan(
            vehicle = vehicleAt(rome),
            fallbackCenter = rome,
            currentCamera = CameraPose(45.0, 9.0, 17.5, 55.0, 90.0),
            destination = florence,
            enabled = true,
        )
        assertEquals(CameraSwitchKind.SEARCH_FLIGHT, plan.kind)
        assertEquals(7, plan.legs.size)
        assertEquals(3, plan.legs.count { it.kind == CameraLegKind.CLIMB })
        assertEquals(1, plan.legs.count { it.kind == CameraLegKind.FLIGHT })
        assertEquals(3, plan.legs.count { it.kind == CameraLegKind.DIVE })
        assertEquals(plan.legs.sumOf { it.durationMillis }, plan.totalDurationMillis)

        val landing = plan.end
        assertEquals(florence.lat, landing.lat, 1e-9)
        assertEquals(florence.lon, landing.lon, 1e-9)
        assertEquals(16.5, landing.zoom, 1e-9)
        assertEquals(0.0, landing.pitchDeg, 1e-9)

        val dive = plan.legs.filter { it.kind == CameraLegKind.DIVE }
        dive.forEach { leg ->
            assertEquals(florence.lat, leg.to.lat, 1e-9)
            assertEquals(florence.lon, leg.to.lon, 1e-9)
            assertEquals(0.0, leg.to.pitchDeg, 1e-9)
        }
        val cruiseZoom = plan.legs.single { it.kind == CameraLegKind.FLIGHT }.from.zoom
        assertEquals(7.4, cruiseZoom, 1e-9) // Rome -> Florence is in the 60-250 km band
    }

    @Test
    fun `without any fix the camera center is the fallback starting point`() {
        val cameraCenter = GeoPoint(44.4949, 11.3426)
        val plan = CameraSwitchAnimator.buildSearchPlan(
            vehicle = null,
            fallbackCenter = cameraCenter,
            currentCamera = CameraPose(45.0, 9.0, 17.0, 50.0, 0.0),
            destination = rome,
            enabled = true,
        )
        assertEquals(cameraCenter.lat, plan.start.lat, 1e-9)
        assertEquals(cameraCenter.lon, plan.start.lon, 1e-9)
        assertEquals(CameraSwitchKind.SEARCH_FLIGHT, plan.kind)
    }

    @Test
    fun `compact return lasts 650 ms with one step up, fast flight and two steps down`() {
        val vehicle = vehicleAt(rome, speedKmh = 60f, bearing = 130f)
        val controller = MapController()
        val driving = controller.followPoseFor(vehicle)
        val start = CameraPose(florence.lat, florence.lon, 16.5, 0.0, 0.0)
        val plan = CameraSwitchAnimator.buildReturnPlan(
            currentCamera = start,
            vehicle = vehicle,
            drivingCamera = driving,
            distanceMeters = 230_000.0,
        )
        assertEquals(CameraSwitchKind.RETURN, plan.kind)
        assertEquals(650L, plan.totalDurationMillis)
        assertEquals(
            listOf(
                CameraLegKind.RETURN_UP,
                CameraLegKind.RETURN_FLIGHT,
                CameraLegKind.RETURN_DOWN,
                CameraLegKind.RETURN_DOWN,
            ),
            plan.legs.map { it.kind },
        )
        val cruise = plan.legs.first { it.kind == CameraLegKind.RETURN_FLIGHT }
        assertEquals(cruise.from.zoom, cruise.to.zoom, 1e-9)
        assertEquals(rome.lat, cruise.to.lat, 1e-9)
        assertEquals(rome.lon, cruise.to.lon, 1e-9)

        val end = plan.end
        assertEquals(rome.lat, end.lat, 1e-9)
        assertEquals(rome.lon, end.lon, 1e-9)
        assertEquals(driving.zoom, end.zoom, 1e-9)
        assertEquals(driving.pitchDeg, end.pitchDeg, 1e-9)
        assertEquals(driving.bearingDeg, end.bearingDeg, 1e-9)
        assertTrue(end.pitchDeg > 40.0) // tilted 3D driving view behind the cursor
    }

    @Test
    fun `pose sampling respects plan start, end and mid-flight position`() {
        val plan = CameraSwitchAnimator.buildSearchPlan(
            vehicle = vehicleAt(rome),
            fallbackCenter = rome,
            currentCamera = CameraPose(rome.lat, rome.lon, 17.0, 50.0, 0.0),
            destination = florence,
            enabled = true,
        )
        val atStart = CameraSwitchAnimator.poseAt(plan, 0f)
        assertEquals(plan.start, atStart)

        val atEnd = CameraSwitchAnimator.poseAt(plan, plan.totalDurationMillis.toFloat())
        assertEquals(plan.end.lat, atEnd.lat, 1e-9)
        assertEquals(plan.end.lon, atEnd.lon, 1e-9)
        assertEquals(16.5, atEnd.zoom, 1e-9)

        val flightStart = plan.legs.takeWhile { it.kind != CameraLegKind.FLIGHT }.sumOf { it.durationMillis }
        val flightDuration = plan.legs.single { it.kind == CameraLegKind.FLIGHT }.durationMillis
        val mid = CameraSwitchAnimator.poseAt(plan, (flightStart + flightDuration / 2).toFloat())
        assertTrue(mid.lat > rome.lat && mid.lat < florence.lat)
        assertTrue(mid.lon < rome.lon && mid.lon > florence.lon)
        assertEquals(7.4, mid.zoom, 1e-6)
    }
}
