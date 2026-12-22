package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.ui.theme.ViceSans
import kotlin.math.roundToInt

/**
 * Floating live speed readout drawn directly over the map (zero background box):
 * 34 sp ExtraBold digits with crisp black stroke + compact 11 sp "KM/H" underneath.
 * When [speedLimitKmh] is provided, displays a European circular speed-limit sign beside it and
 * tints the readout red when exceeding the limit by more than 5 km/h.
 */
@Composable
fun Speedometer(
    speedKmh: Float,
    modifier: Modifier = Modifier,
    speedLimitKmh: Int? = null,
) {
    val animatedSpeed by animateFloatAsState(
        targetValue = speedKmh.coerceIn(0f, 999f),
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
        label = "speedKmh",
    )
    val value = animatedSpeed.roundToInt()
    val speeding = speedLimitKmh != null && value > speedLimitKmh + 5
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier.clearAndSetSemantics { contentDescription = L10n.f("Velocità {0} chilometri orari", value) },
            horizontalAlignment = Alignment.Start,
        ) {
            OutlinedHudText(
                text = value.toString(),
                fontSize = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = ViceSans,
                outlineWidth = 4f,
                color = if (speeding) HudStyle.DangerRed else Color.White,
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
        if (speedLimitKmh != null) {
            SpeedLimitSign(limitKmh = speedLimitKmh, speeding = speeding)
        }
    }
}

/** European circular road speed-limit sign (white disc, red border, bold dark digits). */
@Composable
fun SpeedLimitSign(
    limitKmh: Int,
    speeding: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.White)
            .border(4.dp, if (speeding) Color(0xFFFF1744) else HudStyle.DangerRed, CircleShape)
            .clearAndSetSemantics { contentDescription = L10n.f("Limite di velocità {0} chilometri orari", limitKmh) },
        contentAlignment = Alignment.Center,
    ) {
        // Sized in dp: the disc does not grow with the font scale, so the digits must not either.
        val digits = with(LocalDensity.current) { (if (limitKmh >= 100) 13.dp else 15.dp).toSp() }
        Text(
            text = limitKmh.toString(),
            color = HudInk,
            fontSize = digits,
            lineHeight = digits * 1.2f,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = ViceSans,
            maxLines = 1,
            softWrap = false,
        )
    }
}
