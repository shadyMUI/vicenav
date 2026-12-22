package com.vicemaps.vicenav.map

import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow

/** Scale bar drawn on the map: [widthDp] on screen covers the distance in [label]. */
internal data class ScaleBarInfo(val label: String, val widthDp: Float)

/** Ground resolution helpers. MapLibre zooms are based on a 512 dp wide world at zoom 0. */
object MapScale {
    private const val METERS_PER_DP_EQUATOR_Z0 = 78_271.51696
    private const val SCALE_BAR_MAX_DP = 120.0
    private val SCALE_STEPS_METERS = intArrayOf(
        1, 2, 5, 10, 20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000, 20_000, 50_000,
        100_000, 200_000, 500_000, 1_000_000, 2_000_000, 5_000_000,
    )

    /** Metres covered by one dp (density-independent pixel, not physical pixel). */
    fun metersPerDp(lat: Double, zoom: Double): Double =
        METERS_PER_DP_EQUATOR_Z0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01) / 2.0.pow(zoom)

    /** Zoom at which [meters] are drawn [dp] long at latitude [lat]. */
    fun zoomFor(lat: Double, meters: Double, dp: Double): Double =
        log2(metersPerDp(lat, 0.0) * dp.coerceAtLeast(1.0) / meters.coerceAtLeast(1.0))

    /** Longest round distance that fits the scale bar. */
    internal fun scaleBarFor(lat: Double, zoom: Double): ScaleBarInfo? {
        val metersPerDp = metersPerDp(lat, zoom)
        if (metersPerDp <= 0.0 || !metersPerDp.isFinite()) return null
        val meters = SCALE_STEPS_METERS.lastOrNull { it / metersPerDp <= SCALE_BAR_MAX_DP } ?: return null
        val label = if (meters >= 1_000) "${meters / 1_000} km" else "$meters m"
        return ScaleBarInfo(label = label, widthDp = (meters / metersPerDp).toFloat())
    }
}
