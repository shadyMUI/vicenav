package com.vicemaps.vicenav.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.vicemaps.vicenav.core.model.VehicleState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real GPS source built on [FusedLocationProviderClient].
 *
 * Requests high-accuracy updates at 1 Hz (fastest allowed interval 500 ms) and converts each
 * [Location] into a [VehicleState] with a smoothed bearing. On phones without Google Play services
 * it falls back to the GPS receiver through [LocationManager].
 */
class GpsLocationTracker(context: Context) : LocationTracker {
    private val appContext = context.applicationContext
    private val client: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(appContext)
    private val smoother = BearingSmoother()

    private val _fixes = MutableStateFlow<VehicleState?>(null)
    override val fixes: StateFlow<VehicleState?> = _fixes.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private var lastFixElapsedNanos: Long? = null
    private var requested = false

    /** Bumped on every start/stop so a late failure of an old request is ignored. */
    private var generation = 0
    private val locationManager = appContext.getSystemService(LocationManager::class.java)
    private var platformListener: LocationListener? = null

    private val callback = object : LocationCallback() {
        override fun onLocationResult(locationResult: LocationResult) {
            locationResult.lastLocation?.let(::onLocation)
        }
    }

    @SuppressLint("MissingPermission")
    override fun start() {
        if (requested) return
        if (!hasLocationPermission()) return

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_INTERVAL_MS)
            .setMinUpdateIntervalMillis(MIN_UPDATE_INTERVAL_MS)
            .setMinUpdateDistanceMeters(0f)
            .setWaitForAccurateLocation(false)
            .build()

        try {
            val current = ++generation
            requested = true
            _isRunning.value = true
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
                .addOnFailureListener { if (generation == current) startPlatformUpdates() }
        } catch (_: SecurityException) {
            requested = false
            _isRunning.value = false
        }
    }

    override fun stop() {
        generation++
        if (requested) {
            client.removeLocationUpdates(callback)
            requested = false
        }
        platformListener?.let { listener -> runCatching { locationManager?.removeUpdates(listener) } }
        platformListener = null
        _isRunning.value = false
    }

    /** Forgets the last position, so a new session does not start from where an old one ended. */
    fun reset() {
        _fixes.value = null
        lastFixElapsedNanos = null
        smoother.reset()
    }

    /** Speed from which the travel direction is trusted; slower on foot and by bike. */
    fun setMinHeadingSpeed(speedKmh: Float) {
        smoother.minSpeedKmh = speedKmh
    }

    @SuppressLint("MissingPermission")
    private fun startPlatformUpdates() {
        val manager = locationManager
        // Every callback is overridden: before Android 11 they are abstract in the platform.
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) = onLocation(location)
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        val started = manager != null && runCatching {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                UPDATE_INTERVAL_MS,
                0f,
                listener,
                Looper.getMainLooper(),
            )
        }.isSuccess
        if (started) {
            platformListener = listener
        } else {
            requested = false
            _isRunning.value = false
        }
    }

    private fun onLocation(location: Location) {
        val elapsedNanos = location.elapsedRealtimeNanos
        val dtSeconds = lastFixElapsedNanos
            ?.let { ((elapsedNanos - it) / 1_000_000_000.0).toFloat() }
            ?: 1f
        lastFixElapsedNanos = elapsedNanos

        val speedKmh = (if (location.hasSpeed()) location.speed.coerceAtLeast(0f) else 0f) * 3.6f
        val rawBearing = if (location.hasBearing()) location.bearing else null
        val bearing = smoother.smooth(rawBearing, speedKmh, dtSeconds)

        _fixes.value = VehicleState(
            lat = location.latitude,
            lon = location.longitude,
            speedKmh = speedKmh,
            bearing = bearing,
            accuracy = if (location.hasAccuracy()) location.accuracy else UNKNOWN_ACCURACY_METERS,
            timestamp = location.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        const val UPDATE_INTERVAL_MS = 1000L
        const val MIN_UPDATE_INTERVAL_MS = 500L
        private const val UNKNOWN_ACCURACY_METERS = 999f
    }
}
