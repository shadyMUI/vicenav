package com.vicemaps.vicenav.location

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import com.vicemaps.vicenav.core.model.GeoPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Device pointing direction from the rotation vector sensor, in degrees clockwise from north
 * (0 = phone top pointing north, 90 = east). Used to rotate the location puck with the phone
 * when the vehicle is stopped or moving very slowly. Emits `null` until the first reading, and
 * stays `null` on devices without a rotation vector sensor.
 */
class DeviceHeadingTracker(context: Context) : SensorEventListener {
    private val sensorManager = context.applicationContext
        .getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val displayManager = context.applicationContext
        .getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private val rotationSensor: Sensor? = sensorManager?.let {
        it.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: it.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    }

    private val _headingDeg = MutableStateFlow<Float?>(null)
    val headingDeg: StateFlow<Float?> = _headingDeg.asStateFlow()

    private var started = false
    private var declinationDeg = 0f
    private var declinationPoint: GeoPoint? = null
    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    fun start() {
        if (started) return
        val manager = sensorManager ?: return
        val sensor = rotationSensor ?: return
        started = manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        if (!started) return
        sensorManager?.unregisterListener(this)
        started = false
    }

    /** Magnetic north is not map north: corrects the compass for the area around [point]. */
    fun updateLocation(point: GeoPoint) {
        if (declinationPoint?.let { it.distanceTo(point) < DECLINATION_REFRESH_METERS } == true) return
        declinationPoint = point
        declinationDeg = GeomagneticField(
            point.lat.toFloat(),
            point.lon.toFloat(),
            0f,
            System.currentTimeMillis(),
        ).declination
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size < 3) return
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        val matrix = remapForDisplayRotation(rotationMatrix)
        SensorManager.getOrientation(matrix, orientation)
        val azimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
        val raw = BearingSmoother.normalize(azimuth + declinationDeg)
        val previous = _headingDeg.value
        val next = if (previous == null) {
            raw
        } else {
            // Light low-pass filter: stays responsive but hides magnetometer jitter.
            BearingSmoother.normalize(
                previous + BearingSmoother.shortestDelta(previous, raw) * SMOOTHING_FACTOR,
            )
        }
        // Avoid flooding the state flow with sub-degree changes.
        if (previous == null || previous.roundToInt() != next.roundToInt()) {
            _headingDeg.value = next
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun remapForDisplayRotation(input: FloatArray): FloatArray {
        val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val (axisX, axisY) = when (rotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> return input
        }
        return if (SensorManager.remapCoordinateSystem(input, axisX, axisY, remappedMatrix)) {
            remappedMatrix
        } else {
            input
        }
    }

    private companion object {
        const val SMOOTHING_FACTOR = 0.35f
        const val DECLINATION_REFRESH_METERS = 10_000.0
    }
}
