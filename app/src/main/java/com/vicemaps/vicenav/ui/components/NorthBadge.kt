package com.vicemaps.vicenav.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.ui.theme.ViceSans
import kotlin.math.roundToInt

/**
 * North compass badge:
 * - `36.dp` solid black disc with an always-upright (`rotation = 0f`) bold white "N"
 * - a `6.dp` triangular pointer orbiting the outside of the rim by `-mapBearingDeg` to indicate
 *   geographic north without ever turning the letter upside-down or sideways
 * - tapping the badge rotates the map back to North (`bearing = 0°`)
 */
@Composable
fun NorthBadge(
    mapBearingDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val normalized = ((mapBearingDeg % 360f) + 360f) % 360f
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = "Bussola Nord, mappa a ${normalized.roundToInt()} gradi. Tocca per orientare a Nord"
            },
        contentAlignment = Alignment.Center,
    ) {
        // Outer orbiting north pointer (6 dp triangle outside the 36 dp black disc).
        Canvas(modifier = Modifier.size(48.dp)) {
            val discRadius = 18.dp.toPx()
            val pointerHeight = 6.dp.toPx()
            val pointerHalfWidth = 3.5.dp.toPx()
            val tipY = center.y - discRadius - pointerHeight
            val baseY = center.y - discRadius - 0.5.dp.toPx()

            rotate(degrees = -normalized, pivot = center) {
                val triangle = Path().apply {
                    moveTo(center.x, tipY)
                    lineTo(center.x + pointerHalfWidth, baseY)
                    lineTo(center.x - pointerHalfWidth, baseY)
                    close()
                }
                drawPath(path = triangle, color = HudStyle.Pink)
            }
        }

        // Fixed 36 dp black disc with upright "N".
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(HudInk, CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "N",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                fontFamily = ViceSans,
            )
        }
    }
}
