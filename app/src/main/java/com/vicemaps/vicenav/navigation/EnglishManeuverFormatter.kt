package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.routing.model.RouteStep
import java.util.Locale
import kotlin.math.roundToInt

/**
 * English counterpart of [ItalianManeuverFormatter] (same functions, same rounding rules),
 * used when the app language is English. Metric units.
 */
internal object EnglishManeuverFormatter {

    fun formatBannerDistance(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 10_000.0 -> "${(safe / 1000.0).roundToInt()} km"
            safe >= 1_000.0 -> String.format(Locale.UK, "%.1f km", safe / 1000.0)
            safe >= 200.0 -> {
                val rounded = ((safe / 50.0).roundToInt() * 50)
                if (rounded >= 1000) "1.0 km" else "$rounded m"
            }
            safe < 5.0 -> "0 m"
            else -> "${((safe / 10.0).roundToInt() * 10).coerceAtLeast(10)} m"
        }
    }

    fun formatBannerInstruction(step: RouteStep): String {
        val road = step.displayRoad
        val type = step.maneuverType.lowercase(Locale.ROOT)
        val modifier = step.maneuverModifier?.lowercase(Locale.ROOT)
        return when (type) {
            "arrive" -> if (road.isNotEmpty()) "Arrive • $road" else "Destination"
            "waypoint" -> if (road.isNotEmpty()) "Stop • $road" else "Intermediate stop"
            "walk" -> if (road.isNotEmpty()) "Walk to $road" else "Continue on foot"
            "transit" -> {
                val line = if (road.isNotEmpty()) "Take $road" else "Take the transit"
                val headsign = step.headsign.trim()
                if (headsign.isNotEmpty()) "$line → ${headsign.replaceFirstChar { it.uppercase(Locale.UK) }}" else line
            }
            "roundabout", "rotary", "roundabout turn" -> {
                val exit = step.roundaboutExit
                val prefix = if (exit != null && exit > 0) "Take the ${ordinal(exit)} exit" else "At the roundabout"
                if (road.isNotEmpty()) "$prefix • $road" else prefix
            }
            "exit roundabout", "exit rotary" -> if (road.isNotEmpty()) "Exit onto $road" else "Exit the roundabout"
            "fork" -> {
                val target = road.ifEmpty { shortSign(step.destinationSign) }
                val action = when (modifier) {
                    "left", "slight left", "sharp left" -> "Keep left"
                    "right", "slight right", "sharp right" -> "Keep right"
                    else -> "Keep straight"
                }
                exitOr(step, target, action)
            }
            "off ramp" -> {
                val target = road.ifEmpty { shortSign(step.destinationSign) }
                val action = when (modifier) {
                    "left", "slight left", "sharp left" -> "Exit left"
                    "right", "slight right", "sharp right" -> "Exit right"
                    else -> "Take the exit"
                }
                exitOr(step, target, action)
            }
            "on ramp", "merge" -> {
                val action = if (type == "merge") "Merge" else "Take the ramp"
                if (road.isNotEmpty()) "$action • $road" else action
            }
            else -> when {
                modifier == "uturn" -> if (road.isNotEmpty()) "U-turn • $road" else "Make a U-turn"
                road.isNotEmpty() -> "Onto $road"
                else -> directionFallback(modifier)
            }
        }
    }

    private fun exitOr(step: RouteStep, target: String, action: String): String = when {
        step.exitCode.isNotEmpty() && target.isNotEmpty() -> "Exit ${step.exitCode} • $target"
        step.exitCode.isNotEmpty() -> "Exit ${step.exitCode}"
        target.isNotEmpty() -> "$action • $target"
        else -> action
    }

    fun formatNextHint(step: RouteStep): String {
        val road = step.displayRoad
        val type = step.maneuverType.lowercase(Locale.ROOT)
        if (type == "walk") return if (road.isNotEmpty()) "Walk to $road" else "On foot"
        if (type == "transit") return if (road.isNotEmpty()) "Take $road" else "Take the transit"
        if (road.isNotEmpty()) return road
        return when (type) {
            "arrive" -> "Destination"
            "waypoint" -> "Intermediate stop"
            "roundabout", "rotary", "roundabout turn" ->
                step.roundaboutExit?.takeIf { it > 0 }?.let { "${ordinal(it)} exit" } ?: "Roundabout"
            else -> directionFallback(step.maneuverModifier?.lowercase(Locale.ROOT))
        }
    }

    fun formatSpokenDistance(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 1950.0 -> "In ${(safe / 1000.0).roundToInt()} kilometres"
            safe >= 1050.0 -> {
                val halfKm = ((safe / 500.0).roundToInt() * 0.5)
                when (halfKm) {
                    1.0 -> "In 1 kilometre"
                    2.0 -> "In 2 kilometres"
                    else -> "In ${String.format(Locale.UK, "%.1f", halfKm)} kilometres"
                }
            }
            safe >= 950.0 -> "In 1 kilometre"
            safe >= 150.0 -> {
                val rounded = ((safe / 50.0).roundToInt() * 50)
                if (rounded >= 1000) "In 1 kilometre" else "In $rounded metres"
            }
            else -> "In ${((safe / 10.0).roundToInt() * 10).coerceAtLeast(10)} metres"
        }
    }

    fun formatTransitSubtext(step: RouteStep): String? {
        if (!step.maneuverType.equals("transit", ignoreCase = true)) return null
        val stop = step.transitAlightStop.trim()
        if (stop.isEmpty()) return null
        return if (step.transitStopsCount > 0) {
            val word = if (step.transitStopsCount == 1) "stop" else "stops"
            "Get off at $stop (${step.transitStopsCount} $word)"
        } else {
            "Get off at $stop"
        }
    }

    fun formatArrivalSide(modifier: String?): String? = when (modifier?.lowercase(Locale.ROOT)) {
        "right", "slight right", "sharp right" -> "Your destination is on the right"
        "left", "slight left", "sharp left" -> "Your destination is on the left"
        else -> null
    }

    fun formatContinueAnnouncement(meters: Double, road: String): String {
        val safe = meters.coerceAtLeast(0.0)
        val span = if (safe >= 1_000.0) {
            val halfKm = ((safe / 500.0).roundToInt() * 0.5)
            when {
                halfKm <= 1.0 -> "1 kilometre"
                halfKm % 1.0 == 0.0 -> "${halfKm.roundToInt()} kilometres"
                else -> "${String.format(Locale.UK, "%.1f", halfKm)} kilometres"
            }
        } else {
            "${((safe / 100.0).roundToInt() * 100).coerceAtLeast(100)} metres"
        }
        val cleanRoad = road.trim()
        return if (cleanRoad.isNotEmpty()) "Continue straight for $span on $cleanRoad." else "Continue straight for $span."
    }

    fun formatTtsAnnouncement(step: RouteStep, thresholdMeters: Int?, spokenDistanceMeters: Double?): String {
        val prefix = when {
            spokenDistanceMeters != null -> formatSpokenDistance(spokenDistanceMeters)
            thresholdMeters == 2000 -> "In 2 kilometres"
            thresholdMeters == 1000 -> "In 1 kilometre"
            thresholdMeters == 500 -> "In five hundred metres"
            thresholdMeters == 200 -> "In two hundred metres"
            else -> null
        }
        val type = step.maneuverType.lowercase(Locale.ROOT)
        if (type == "arrive") {
            if (prefix != null) return "$prefix you will arrive at your destination."
            val side = when (step.maneuverModifier?.lowercase(Locale.ROOT)) {
                "right", "slight right", "sharp right" -> ", on the right"
                "left", "slight left", "sharp left" -> ", on the left"
                else -> ""
            }
            return "You have arrived at your destination$side."
        }
        if (type == "waypoint") {
            return if (prefix != null) "$prefix you will reach your stop." else "You have reached your stop."
        }
        val action = actionPhrase(step)
        return if (prefix != null) "$prefix, $action." else "${action.replaceFirstChar { it.uppercase(Locale.UK) }}."
    }

    fun formatRerouteAnnouncement(): String = "Recalculating route."

    fun formatSpeedCameraAnnouncement(distanceMeters: Double, limitKmh: Int?): String {
        val rounded = ((distanceMeters / 50.0).roundToInt() * 50).coerceAtLeast(50)
        val limit = limitKmh?.let { ", limit $it" }.orEmpty()
        return "Speed camera in $rounded metres$limit."
    }

    fun formatFasterRouteAnnouncement(savingSeconds: Int): String {
        val minutes = (savingSeconds / 60.0).roundToInt().coerceAtLeast(1)
        return if (minutes == 1) {
            "Faster route available, save one minute."
        } else {
            "Faster route available, save $minutes minutes."
        }
    }

    private fun actionPhrase(step: RouteStep): String {
        val road = step.displayRoad
        val onto = if (road.isNotEmpty()) " onto $road" else ""
        val type = step.maneuverType.lowercase(Locale.ROOT)
        val modifier = step.maneuverModifier?.lowercase(Locale.ROOT)
        return when (type) {
            "walk" -> if (road.isNotEmpty()) "walk to $road" else "continue on foot"
            "transit" -> {
                val line = if (road.isNotEmpty()) "take $road" else "take the public transport"
                val headsign = step.headsign.trim()
                if (headsign.isNotEmpty()) "$line towards $headsign" else line
            }
            "roundabout", "rotary", "roundabout turn" -> {
                val exit = step.roundaboutExit
                if (exit != null && exit > 0) "at the roundabout, take the ${ordinal(exit)} exit$onto" else "enter the roundabout$onto"
            }
            "exit roundabout", "exit rotary" -> "exit the roundabout$onto"
            "fork" -> when (modifier) {
                "left", "slight left", "sharp left" -> "keep left$onto"
                "right", "slight right", "sharp right" -> "keep right$onto"
                else -> "keep straight$onto"
            }
            "off ramp" -> {
                val sign = shortSign(step.destinationSign)
                when {
                    step.exitCode.isNotEmpty() && sign.isNotEmpty() -> "take exit ${step.exitCode} towards $sign"
                    step.exitCode.isNotEmpty() -> "take exit ${step.exitCode}$onto"
                    else -> when (modifier) {
                        "left", "slight left", "sharp left" -> "take the exit on the left$onto"
                        "right", "slight right", "sharp right" -> "take the exit on the right$onto"
                        else -> "take the exit$onto"
                    }
                }
            }
            "on ramp" -> "take the ramp$onto"
            "merge" -> "merge$onto"
            else -> when (modifier) {
                "uturn" -> "make a U-turn$onto"
                "sharp right" -> "turn sharp right$onto"
                "right" -> "turn right$onto"
                "slight right" -> "bear right$onto"
                "sharp left" -> "turn sharp left$onto"
                "left" -> "turn left$onto"
                "slight left" -> "bear left$onto"
                else -> "continue straight$onto"
            }
        }
    }

    private fun directionFallback(modifier: String?): String = when (modifier) {
        "uturn" -> "U-turn"
        "sharp right" -> "Turn sharp right"
        "right" -> "Turn right"
        "slight right" -> "Bear right"
        "sharp left" -> "Turn sharp left"
        "left" -> "Turn left"
        "slight left" -> "Bear left"
        else -> "Continue straight"
    }

    private fun shortSign(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(',', ';').firstOrNull()?.trim()?.take(48).orEmpty()
    }

    internal fun ordinal(n: Int): String {
        val suffix = when {
            n % 100 in 11..13 -> "th"
            n % 10 == 1 -> "st"
            n % 10 == 2 -> "nd"
            n % 10 == 3 -> "rd"
            else -> "th"
        }
        return "$n$suffix"
    }
}
