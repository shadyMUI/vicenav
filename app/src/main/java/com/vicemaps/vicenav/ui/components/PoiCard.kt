package com.vicemaps.vicenav.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.map.PoiIconFactory
import com.vicemaps.vicenav.map.PoiSelection
import com.vicemaps.vicenav.search.PoiDetails
import com.vicemaps.vicenav.ui.theme.ViceSans

/**
 * Compact bottom mini-card shown in Explore when a POI icon is tapped: icon preview, place name,
 * Italian category with straight-line distance, pink "INDICAZIONI" CTA and a close button.
 * Uses the square [HudStyle.PanelShape] to stay consistent with the rest of the HUD.
 */
@Composable
fun PoiCard(
    poi: PoiSelection,
    distanceMeters: Double?,
    details: PoiDetails? = null,
    onDirections: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val previewSize = 40.dp
    val previewPx = with(LocalDensity.current) { previewSize.roundToPx() }.coerceAtLeast(PoiIconFactory.ICON_SIZE)
    val icon = remember(poi.iconId, previewPx) {
        PoiIconFactory.createIcon(poi.iconId, previewPx).asImageBitmap()
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .drawBehind {
                drawRect(color = HudStyle.Pink, size = size.copy(height = 2.dp.toPx()))
            }
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                bitmap = icon,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.size(previewSize),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = poi.name,
                    color = HudStyle.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (distanceMeters != null) {
                        "${poi.categoryLabel} • ${formatDistance(distanceMeters)}"
                    } else {
                        poi.categoryLabel
                    },
                    color = HudStyle.Muted,
                    fontSize = 13.sp,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (details != null && !details.isEmpty) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                details.openingHours?.let { DetailLine(label = "Orari", value = it, maxLines = 2) }
                details.phone?.let {
                    DetailLine(label = "Tel", value = it, onClick = { dialNumber(context, it) })
                }
                details.website?.let {
                    DetailLine(label = "Sito", value = it, onClick = { openWebsite(context, it) })
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(HudStyle.ChipShape)
                    .background(HudStyle.SurfaceSecondary)
                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = "Chiudi scheda POI" },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(16.dp)) {
                    val stroke = 2.2.dp.toPx()
                    drawLine(
                        color = HudStyle.Text,
                        start = Offset(size.width * 0.15f, size.height * 0.15f),
                        end = Offset(size.width * 0.85f, size.height * 0.85f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = HudStyle.Text,
                        start = Offset(size.width * 0.85f, size.height * 0.15f),
                        end = Offset(size.width * 0.15f, size.height * 0.85f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(HudStyle.ChipShape)
                    .background(HudStyle.Pink)
                    .clickable(role = Role.Button, onClick = onDirections)
                    .semantics { contentDescription = "Indicazioni verso ${poi.name}" },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val arrow = Path().apply {
                            moveTo(size.width * 0.5f, size.height * 0.08f)
                            lineTo(size.width * 0.92f, size.height * 0.92f)
                            lineTo(size.width * 0.5f, size.height * 0.72f)
                            lineTo(size.width * 0.08f, size.height * 0.92f)
                            close()
                        }
                        drawPath(arrow, HudStyle.SelectedText)
                    }
                    HudLabel(
                        text = "Indicazioni",
                        color = HudStyle.SelectedText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailLine(
    label: String,
    value: String,
    maxLines: Int = 1,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label.uppercase(),
            color = HudStyle.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
            letterSpacing = 0.6.sp,
            modifier = Modifier.width(46.dp),
        )
        Text(
            text = value,
            color = if (onClick != null) HudStyle.Text else HudStyle.Muted,
            fontSize = 13.sp,
            fontFamily = ViceSans,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun dialNumber(context: Context, phone: String) {
    val number = phone.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
    if (number.isEmpty()) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
    }
}

private fun openWebsite(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}
