package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Compass badge:
 * - the same `36.dp` solid black disc as before, without any letter
 * - inside it a classic two-tone needle: pink half points to geographic north, white half south
 * - the needle rotates live with `-mapBearingDeg` so it always shows where north is on screen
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
                contentDescription = L10n.f("Bussola, mappa a {0} gradi. Tocca per orientare a Nord", normalized.roundToInt())
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(48.dp)) {
            val discRadius = 18.dp.toPx()
            drawCircle(color = HudInk, radius = discRadius, center = center)
            drawCircle(
                color = Color.White.copy(alpha = 0.2f),
                radius = discRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )

            rotate(degrees = -normalized, pivot = center) {
                val halfWidth = 4.2.dp.toPx()
                val tipDistance = discRadius * 0.74f

                // Pink north pointer.
                val north = Path().apply {
                    moveTo(center.x, center.y - tipDistance)
                    lineTo(center.x + halfWidth, center.y)
                    lineTo(center.x - halfWidth, center.y)
                    close()
                }
                drawPath(path = north, color = HudStyle.Pink)

                // White south pointer.
                val south = Path().apply {
                    moveTo(center.x, center.y + tipDistance)
                    lineTo(center.x + halfWidth, center.y)
                    lineTo(center.x - halfWidth, center.y)
                    close()
                }
                drawPath(path = south, color = Color.White)
            }

            // Center pivot cap.
            drawCircle(color = HudInk, radius = 1.9.dp.toPx(), center = center)
            drawCircle(color = Color.White.copy(alpha = 0.9f), radius = 0.9.dp.toPx(), center = center)
        }
    }
}
