package com.vicemaps.vicenav.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.core.model.TripStats
import com.vicemaps.vicenav.ui.theme.ViceSans
import kotlin.math.roundToInt

/**
 * Minimal bottom stats line drawn straight over the map (no background box):
 * distance travelled, max speed and elapsed time.
 */
@Composable
fun TripStatsLine(
    stats: TripStats,
    modifier: Modifier = Modifier,
) {
    OutlinedHudText(
        text = listOf(
            formatDistance(stats.distanceKm * 1000.0),
            "MAX ${stats.maxSpeedKmh.roundToInt()} KM/H",
            formatElapsed(stats.elapsedMillis),
        ).joinToString("  •  ").uppercase(),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = ViceSans,
        outlineWidth = 3.5f,
        letterSpacing = 0.4.sp,
        modifier = modifier,
    )
}
