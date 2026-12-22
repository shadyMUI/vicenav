package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shown when the GPS source is selected without location permission. Styled as a mission
 * notification (icon tile, condensed title, body) followed by a settings-style list offering
 * the runtime permission request or a simulated drive that needs no sensors.
 */
@Composable
fun PermissionCard(
    onEnableGps: () -> Unit,
    onStartSimulation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HudPanel(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CursorTile()
                HudLabel(text = "Free Roam", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = L10n.t("Consenti la posizione per guidare con il GPS, oppure prova la guida simulata su un percorso di South Beach."),
                color = HudStyle.Text,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            )
            Spacer(modifier = Modifier.height(18.dp))
            HudLabel(text = L10n.t("Sorgente posizione"), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(6.dp))
            HudMenuRow(
                label = L10n.t("Attiva GPS"),
                value = L10n.t("Posizione reale"),
                highlighted = true,
                onClick = onEnableGps,
            )
            HudMenuRow(
                label = L10n.t("Avvia simulazione"),
                value = "South Beach",
                onClick = onStartSimulation,
            )
        }
    }
}

/** Square icon tile with a pink border holding the vehicle cursor glyph. */
@Composable
private fun CursorTile() {
    Box(
        modifier = Modifier
            .size(32.dp)
            .border(1.5.dp, HudStyle.Pink, HudStyle.Shape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            drawCircle(color = Color(0xFFD9DADC), radius = size.minDimension / 2f)
            drawCircle(color = HudInk, radius = size.minDimension / 2f - 1.2.dp.toPx())
            val w = size.width
            val arrow = Path().apply {
                moveTo(w * 0.5f, w * 0.22f)
                lineTo(w * 0.72f, w * 0.74f)
                lineTo(w * 0.5f, w * 0.62f)
                lineTo(w * 0.28f, w * 0.74f)
                close()
            }
            drawPath(arrow, Color.White)
        }
    }
}

/**
 * Shown when the system no longer asks for the location permission: explains what is missing and
 * opens the app settings, the only place where it can still be granted.
 */
@Composable
fun PermissionSettingsCard(
    message: String,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HudPanel(modifier = modifier) {
        Column {
            HudLabel(text = L10n.t("Sorgente posizione"), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = message, color = HudStyle.Text, fontSize = 16.sp, lineHeight = 22.sp)
            Spacer(modifier = Modifier.height(12.dp))
            HudMenuRow(label = L10n.t("Apri impostazioni"), highlighted = true, onClick = onOpenSettings)
            HudMenuRow(label = L10n.t("Non ora"), onClick = onDismiss)
        }
    }
}
