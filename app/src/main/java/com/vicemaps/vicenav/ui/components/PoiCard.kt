package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.map.PoiIconFactory
import com.vicemaps.vicenav.map.PoiSelection
import com.vicemaps.vicenav.search.PoiArticle
import com.vicemaps.vicenav.search.PoiDetails
import com.vicemaps.vicenav.search.PoiPhoto
import com.vicemaps.vicenav.search.PoiReview
import com.vicemaps.vicenav.ui.theme.ViceSans
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * Bottom card shown in Explore when a POI icon is tapped: photo strip, place name, category with
 * straight-line distance, Wikipedia info, OSM contact tags, open reviews and the pink
 * "INDICAZIONI" CTA. The body scrolls when taller than [maxHeight].
 */
@Composable
fun PoiCard(
    poi: PoiSelection,
    distanceMeters: Double?,
    details: PoiDetails? = null,
    onDirections: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 390.dp,
    isSaved: Boolean = false,
    onToggleSave: () -> Unit = {},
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
            .heightIn(max = maxHeight)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .drawBehind {
                drawRect(color = HudStyle.Pink, size = size.copy(height = 2.dp.toPx()))
            }
            .blockTouches()
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            if (details == null) {
                PoiHeader(
                    poi = poi,
                    icon = icon,
                    previewSize = previewSize,
                    distanceMeters = distanceMeters,
                    reviews = emptyList(),
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = L10n.t("Carico foto, informazioni e recensioni..."),
                    color = HudStyle.Muted,
                    fontSize = 12.sp,
                    fontFamily = ViceSans,
                )
            } else {
                if (details.photos.isNotEmpty()) {
                    PhotoStrip(photos = details.photos, placeName = poi.name)
                    Spacer(modifier = Modifier.height(10.dp))
                }
                PoiHeader(
                    poi = poi,
                    icon = icon,
                    previewSize = previewSize,
                    distanceMeters = distanceMeters,
                    reviews = details.reviews,
                )
                val hasArticle = details.article != null
                val hasOsmInfo = details.address != null || details.phone != null ||
                    details.website != null || details.openingHours != null
                if (hasArticle || hasOsmInfo) {
                    Spacer(modifier = Modifier.height(10.dp))
                    SectionLabel(text = L10n.t("Informazioni"))
                    details.article?.let { article ->
                        ArticleBlock(article = article, context = context)
                        if (hasOsmInfo) Spacer(modifier = Modifier.height(4.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        details.address?.let { DetailLine(label = L10n.t("Indirizzo"), value = it, maxLines = 2) }
                        details.openingHours?.let {
                            OpenStatusLabel(openingHours = it)
                            DetailLine(label = L10n.t("Orari"), value = it, maxLines = 2)
                        }
                        details.phone?.let(::splitPhoneNumbers)?.forEach { number ->
                            DetailLine(label = L10n.t("Tel"), value = number, onClick = { dialNumber(context, number) })
                        }
                        details.website?.let {
                            DetailLine(label = L10n.t("Sito"), value = it, onClick = { openWebsite(context, it) })
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                ReviewsBlock(reviews = details.reviews)
                if (details.isEmpty) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = L10n.t("Nessuna informazione aggiuntiva disponibile"),
                        color = HudStyle.Muted,
                        fontSize = 12.sp,
                        fontFamily = ViceSans,
                    )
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
                    .size(MinTouchTarget)
                    .clip(HudStyle.ChipShape)
                    .background(HudStyle.SurfaceSecondary)
                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = L10n.t("Chiudi scheda POI") },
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
                    .size(MinTouchTarget)
                    .clip(HudStyle.ChipShape)
                    .background(if (isSaved) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
                    .border(
                        1.dp,
                        if (isSaved) HudStyle.Pink else HudStyle.SubtleBorder,
                        HudStyle.ChipShape,
                    )
                    .clickable(role = Role.Button, onClick = onToggleSave)
                    .semantics {
                        contentDescription = if (isSaved) L10n.t("Rimuovi dai salvati") else L10n.t("Salva luogo")
                    },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(18.dp)) {
                    val w = size.width
                    val h = size.height
                    val bookmark = Path().apply {
                        moveTo(w * 0.22f, h * 0.10f)
                        lineTo(w * 0.78f, h * 0.10f)
                        lineTo(w * 0.78f, h * 0.90f)
                        lineTo(w * 0.50f, h * 0.68f)
                        lineTo(w * 0.22f, h * 0.90f)
                        close()
                    }
                    if (isSaved) {
                        drawPath(bookmark, HudStyle.Pink)
                    } else {
                        drawPath(
                            bookmark,
                            HudStyle.Text,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 1.9.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = androidx.compose.ui.graphics.StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = MinTouchTarget)
                    .clip(HudStyle.ChipShape)
                    .background(HudStyle.Pink)
                    .clickable(role = Role.Button, onClick = onDirections)
                    .semantics { contentDescription = L10n.f("Indicazioni verso {0}", poi.name) },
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
                        text = L10n.t("Indicazioni"),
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
private fun PoiHeader(
    poi: PoiSelection,
    icon: androidx.compose.ui.graphics.ImageBitmap,
    previewSize: Dp,
    distanceMeters: Double?,
    reviews: List<PoiReview>,
) {
    val ratings = reviews.mapNotNull { it.rating }
    val average = if (ratings.isNotEmpty()) ratings.average().toFloat() else null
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
            if (average != null) {
                Spacer(modifier = Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RatingStars(rating = average, fontSize = 11.sp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${formatRating(average)} · ${reviews.size} ${if (reviews.size == 1) L10n.t("recensione") else L10n.t("recensioni")}",
                        color = HudStyle.Muted,
                        fontSize = 11.sp,
                        fontFamily = ViceSans,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoStrip(photos: List<PoiPhoto>, placeName: String) {
    val context = LocalContext.current
    Column {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(photos) { index, photo ->
                val image = rememberRemoteImage(photo.thumbUrl)
                Box(
                    modifier = Modifier
                        .width(172.dp)
                        .height(106.dp)
                        .clip(HudStyle.ChipShape)
                        .background(HudStyle.SurfaceSecondary)
                        .then(
                            if (photo.pageUrl != null) {
                                Modifier.clickable(role = Role.Button) { openWebsite(context, photo.pageUrl) }
                            } else {
                                Modifier
                            },
                        )
                        .semantics { contentDescription = L10n.f("Foto {0} di {1}", index + 1, placeName) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (image != null) {
                        Image(
                            bitmap = image,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        val sources = photos.map { it.source.label }.distinct().joinToString(" · ")
        Text(
            text = L10n.f("Foto nei dintorni · {0}", sources),
            color = HudStyle.Muted,
            fontSize = 10.sp,
            fontFamily = ViceSans,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
    }
}

@Composable
private fun ArticleBlock(article: PoiArticle, context: Context) {
    Column {
        Text(
            text = article.extract,
            color = HudStyle.Text,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontFamily = ViceSans,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (article.pageUrl != null) {
            Text(
                text = L10n.t("Leggi su Wikipedia"),
                color = HudStyle.Pink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = ViceSans,
                modifier = Modifier
                    .clickable(role = Role.Button) { openWebsite(context, article.pageUrl) }
                    .heightIn(min = MinTouchTarget)
                    .wrapContentHeight(),
            )
        }
    }
}

@Composable
private fun ReviewsBlock(reviews: List<PoiReview>) {
    SectionLabel(text = if (reviews.isEmpty()) L10n.t("Recensioni") else L10n.f("Recensioni · {0}", reviews.size))
    Spacer(modifier = Modifier.height(4.dp))
    if (reviews.isEmpty()) {
        Text(
            text = L10n.t("Nessuna recensione disponibile"),
            color = HudStyle.Muted,
            fontSize = 12.sp,
            fontFamily = ViceSans,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = L10n.t("Recensioni open data: Mangrove"),
            color = HudStyle.Muted,
            fontSize = 10.sp,
            fontFamily = ViceSans,
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            reviews.forEach { review -> ReviewRow(review) }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = L10n.t("Recensioni open data: Mangrove"),
            color = HudStyle.Muted,
            fontSize = 10.sp,
            fontFamily = ViceSans,
        )
    }
}

@Composable
private fun ReviewRow(review: PoiReview) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            review.rating?.let { rating ->
                RatingStars(rating = rating, fontSize = 11.sp)
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = review.author ?: L10n.t("Anonimo"),
                color = HudStyle.Text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (review.timestampSeconds > 0) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = formatReviewDate(review.timestampSeconds),
                    color = HudStyle.Muted,
                    fontSize = 11.sp,
                    fontFamily = ViceSans,
                    maxLines = 1,
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = review.opinion,
            color = HudStyle.Text,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontFamily = ViceSans,
        )
    }
}

@Composable
private fun RatingStars(rating: Float, fontSize: TextUnit) {
    val filled = rating.roundToInt().coerceIn(0, 5)
    // Filled and empty stars are the same character: describe the value instead.
    Row(modifier = Modifier.clearAndSetSemantics { contentDescription = L10n.f("Valutazione {0} su 5", formatRating(rating)) }) {
        if (filled > 0) {
            Text(
                text = "★".repeat(filled),
                color = HudStyle.Pink,
                fontSize = fontSize,
                fontFamily = ViceSans,
                maxLines = 1,
            )
        }
        if (filled < 5) {
            Text(
                text = "★".repeat(5 - filled),
                color = HudStyle.LaneMuted,
                fontSize = fontSize,
                fontFamily = ViceSans,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    HudLabel(
        text = text,
        color = HudStyle.Muted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
    )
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
                    Modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = MinTouchTarget)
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
            modifier = Modifier.width(66.dp),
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

private fun formatReviewDate(timestampSeconds: Long): String =
    SimpleDateFormat("dd MMM yyyy", L10n.locale).format(Date(timestampSeconds * 1000L))

private fun dialNumber(context: Context, phone: String) {
    val number = dialableDigits(phone)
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
