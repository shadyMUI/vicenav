package com.vicemaps.vicenav.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.vicemaps.vicenav.R

/**
 * Condensed face for headers, tabs and values (menu-style uppercase labels).
 * Barlow Condensed, SIL Open Font License (assets/licenses/Barlow-OFL.txt).
 */
val ViceCondensed = FontFamily(
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
)

/** Body face for descriptions and row labels. Barlow, SIL Open Font License. */
val ViceSans = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

internal val ViceTypography: Typography = Typography().let { base ->
    fun TextStyle.sans() = copy(fontFamily = ViceSans)
    base.copy(
        bodyLarge = base.bodyLarge.sans(),
        bodyMedium = base.bodyMedium.sans(),
        bodySmall = base.bodySmall.sans(),
        labelLarge = base.labelLarge.sans(),
        labelMedium = base.labelMedium.sans(),
        labelSmall = base.labelSmall.sans(),
        titleLarge = base.titleLarge.sans(),
        titleMedium = base.titleMedium.sans(),
        titleSmall = base.titleSmall.sans(),
    )
}
