package com.vicemaps.vicenav.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.ui.theme.ViceSans
import kotlin.math.roundToInt

/**
 * Floating live speed readout drawn directly over the map (zero background box):
 * 34 sp ExtraBold white digits with crisp black stroke + compact 11 sp "KM/H" underneath.
 */
@Composable
fun Speedometer(
    speedKmh: Float,
    modifier: Modifier = Modifier,
) {
    val animatedSpeed by animateFloatAsState(
        targetValue = speedKmh.coerceIn(0f, 999f),
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
        label = "speedKmh",
    )
    val value = animatedSpeed.roundToInt()
    Column(
        modifier = modifier.semantics { contentDescription = "Velocità $value chilometri orari" },
        horizontalAlignment = Alignment.Start,
    ) {
        OutlinedHudText(
            text = value.toString(),
            fontSize = 34.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = ViceSans,
            outlineWidth = 4f,
        )
        OutlinedHudText(
            text = "KM/H",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
            outlineWidth = 3f,
            letterSpacing = 0.8.sp,
            modifier = Modifier.offset(y = (-4).dp),
        )
    }
}
