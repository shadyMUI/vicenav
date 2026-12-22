package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val etaClockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Compact distance string: "850 m", "1,4 km", "37 km". */
fun formatDistance(meters: Double): String {
    val safe = meters.coerceAtLeast(0.0)
    return when {
        // Limits sit where the rounded value would read "1000 m" or "100,0 km".
        safe < 995.0 -> "${(safe / 10.0).roundToInt() * 10} m"
        safe < 99_950.0 -> String.format(L10n.locale, "%.1f km", safe / 1000.0)
        else -> "${(safe / 1000.0).roundToInt()} km"
    }
}

/** Star average with one decimal ("4,5", or "4.5" in English). */
fun formatRating(rating: Float): String = String.format(L10n.locale, "%.1f", rating)

/** Travel time estimate: "1 min", "14 min", "1 h 05 min". */
fun formatTravelTime(seconds: Double): String {
    val minutes = (seconds / 60.0).roundToInt().coerceAtLeast(1)
    return if (minutes < 60) {
        "$minutes min"
    } else {
        String.format(Locale.US, "%d h %02d min", minutes / 60, minutes % 60)
    }
}

/** Estimated wall-clock arrival time ("17:42"). */
fun formatArrivalClock(remainingSeconds: Double): String {
    val arrival = LocalTime.now().plusSeconds(remainingSeconds.toLong().coerceAtLeast(60L))
    return arrival.format(etaClockFormatter)
}

/** Real scheduled arrival clock ("17:42") formatted from an epoch timestamp in local timezone. */
fun formatEpochClock(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()
        .format(etaClockFormatter)

/** Signed delta relative to the fastest route ("+4 min", "-2 min", "+1 h 05 min"), or "" if < 30 s. */
fun formatDeltaMinutes(deltaSeconds: Double): String {
    if (abs(deltaSeconds) < 30.0) return ""
    val sign = if (deltaSeconds >= 0.0) "+" else "-"
    val totalMinutes = (abs(deltaSeconds) / 60.0).roundToInt().coerceAtLeast(1)
    return if (totalMinutes < 60) {
        "$sign$totalMinutes min"
    } else {
        String.format(Locale.US, "%s%d h %02d min", sign, totalMinutes / 60, totalMinutes % 60)
    }
}

/** Session clock: "04:12" or "1:04:12". */
fun formatElapsed(millis: Long): String {
    val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
