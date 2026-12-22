package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.GeoPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Places the edge dot that points to a destination outside the visible part of the map. */
object OffScreenIndicator {
    data class Point(val x: Float, val y: Float)

    data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun contains(p: Point): Boolean = p.x in left..right && p.y in top..bottom
    }

    /**
     * @param projected screen position of [target] as given by the map projection. With a tilted
     *        camera a point behind it comes out mirrored, on the opposite side of the screen.
     * @param center geographic point shown at [origin] (the camera target).
     * @param bearingDeg camera bearing.
     * @return the dot position on the rim of [safe], or `null` when the target is visible.
     */
    fun place(
        projected: Point,
        origin: Point,
        safe: Rect,
        center: GeoPoint,
        target: GeoPoint,
        bearingDeg: Double,
    ): Point? {
        if (projected.x.isNaN() || projected.y.isNaN()) return null
        if (safe.right <= safe.left || safe.bottom <= safe.top) return null
        val start = Point(origin.x.coerceIn(safe.left, safe.right), origin.y.coerceIn(safe.top, safe.bottom))

        // Real direction on the ground, turned into screen axes (x right, y down).
        val east = (target.lon - center.lon) * cos(Math.toRadians(center.lat))
        val north = target.lat - center.lat
        val turn = Math.toRadians(bearingDeg)
        val groundX = east * cos(turn) - north * sin(turn)
        val groundY = -(east * sin(turn) + north * cos(turn))

        var dx = (projected.x - start.x).toDouble()
        var dy = (projected.y - start.y).toDouble()
        val mirrored = hypot(dx, dy) > NEAR_PX && dx * groundX + dy * groundY < 0.0
        if (!mirrored && safe.contains(projected)) return null
        if (mirrored) {
            // Long enough to reach the rim from anywhere inside it.
            val reach = 2.0 * ((safe.right - safe.left) + (safe.bottom - safe.top)) / hypot(groundX, groundY)
            dx = groundX * reach
            dy = groundY * reach
        }

        var scale = 1.0
        if (abs(dx) > 1e-3) scale = min(scale, ((if (dx > 0) safe.right else safe.left) - start.x) / dx)
        if (abs(dy) > 1e-3) scale = min(scale, ((if (dy > 0) safe.bottom else safe.top) - start.y) / dy)
        return Point(
            (start.x + dx * scale).toFloat().coerceIn(safe.left, safe.right),
            (start.y + dy * scale).toFloat().coerceIn(safe.top, safe.bottom),
        )
    }

    /** Next to the camera target rounding decides the direction: trust the projection there. */
    private const val NEAR_PX = 24.0
}
