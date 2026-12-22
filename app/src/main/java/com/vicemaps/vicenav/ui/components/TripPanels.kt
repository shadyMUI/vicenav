package com.vicemaps.vicenav.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.vicemaps.vicenav.config.ResumableTrip
import com.vicemaps.vicenav.config.SavedPlace
import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.trips.TripRecord
import com.vicemaps.vicenav.ui.theme.ViceSans
import kotlin.math.roundToInt

/** Dark plate with a pink square, for short messages that go away by themselves. */
@Composable
fun NoticeBanner(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.Pink, HudStyle.PanelShape)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(8.dp).background(HudStyle.Pink))
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = text,
            color = HudStyle.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = ViceSans,
        )
    }
}

/** Button of the small cards: pink for the main action, dark otherwise. */
@Composable
internal fun HudActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    description: String? = null,
) {
    Box(
        modifier = modifier
            .heightIn(min = MinTouchTarget)
            .clip(HudStyle.PanelShape)
            .background(
                when {
                    primary -> HudStyle.Pink
                    danger -> HudStyle.DangerFill
                    else -> HudStyle.SurfaceSecondary
                },
            )
            .border(
                1.dp,
                when {
                    primary -> HudStyle.Pink
                    danger -> HudStyle.DangerRed
                    else -> HudStyle.SubtleBorder
                },
                HudStyle.PanelShape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.uppercase(),
            color = if (primary) HudInk else HudStyle.Text,
            fontSize = 13.sp,
            fontWeight = if (primary) FontWeight.ExtraBold else FontWeight.Bold,
            fontFamily = ViceSans,
            maxLines = 1,
        )
    }
}

/** Guidance interrupted by closing the app: "NO" or the pink "RIPRENDI". */
@Composable
fun ResumeTripCard(
    trip: ResumableTrip,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HudPanel(
        modifier = modifier.fillMaxWidth(),
        topAccent = true,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                HudLabel(
                    text = L10n.t("Viaggio interrotto"),
                    color = HudStyle.Pink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = trip.destination.title,
                    color = HudStyle.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            HudActionButton(L10n.t("NO"), onDismiss, description = L10n.t("Non riprendere il viaggio"))
            Spacer(modifier = Modifier.width(8.dp))
            HudActionButton(L10n.t("Riprendi"), onResume, primary = true)
        }
    }
}

/** Distance, time and average speed of the trip just completed. */
@Composable
fun ArrivalSummary(trip: TripRecord, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TripStat(L10n.t("Distanza"), formatDistance(trip.distanceMeters), Modifier.weight(1f))
        TripStat(L10n.t("Tempo"), formatTravelTime(trip.durationSeconds.toDouble()), Modifier.weight(1f))
        TripStat(L10n.t("Media"), "${trip.averageSpeedKmh.roundToInt()} km/h", Modifier.weight(1f))
    }
}

/** Small box with a value and its label, used in the trip history and on arrival. */
@Composable
internal fun TripStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Text(
            text = value,
            color = HudStyle.Text,
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = ViceSans,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        HudLabel(text = label, color = HudStyle.Muted, fontSize = 10.sp)
    }
}

/** Changes the name of a saved place. */
@Composable
fun RenamePlaceDialog(place: SavedPlace, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember(place.id) { mutableStateOf(TextFieldValue(place.title, TextRange(0, place.title.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val confirm = {
        if (name.text.isNotBlank()) onConfirm(name.text)
        onDismiss()
    }
    Dialog(onDismissRequest = onDismiss) {
        HudPanel(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HudLabel(text = L10n.t("Rinomina luogo"), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                BasicTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    textStyle = TextStyle(color = HudStyle.Text, fontSize = 16.sp, fontFamily = ViceSans),
                    cursorBrush = SolidColor(HudStyle.Pink),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { confirm() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .background(HudStyle.SurfaceSecondary)
                        .border(1.dp, HudStyle.SubtleBorder)
                        .semantics { contentDescription = L10n.t("Nome del luogo") }
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HudActionButton(L10n.t("Annulla"), onDismiss, Modifier.weight(1f))
                    HudActionButton(L10n.t("Salva"), confirm, Modifier.weight(1f), primary = true)
                }
            }
        }
    }
}
