package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.i18n.fillPlaceholders
import com.vicemaps.vicenav.routing.model.RouteStep
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Counterpart of [ItalianManeuverFormatter] (same functions, same rounding rules) for every other
 * app language, whose words come from [p]. Metric units.
 */
internal class PhraseManeuverFormatter(private val p: ManeuverPhrases) {

    private fun String.fill(vararg args: Any?): String = fillPlaceholders(this, args)

    private fun decimal(value: Double): String = String.format(p.locale, "%.1f", value)

    fun formatBannerDistance(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 10_000.0 -> "${(safe / 1000.0).roundToInt()} km"
            safe >= 1_000.0 -> "${decimal(safe / 1000.0)} km"
            safe >= 200.0 -> {
                val rounded = ((safe / 50.0).roundToInt() * 50)
                if (rounded >= 1000) "${decimal(1.0)} km" else "$rounded m"
            }
            safe < 5.0 -> "0 m"
            else -> "${((safe / 10.0).roundToInt() * 10).coerceAtLeast(10)} m"
        }
    }

    fun formatBannerInstruction(step: RouteStep): String {
        val road = step.displayRoad
        val modifier = step.modifier()
        fun withRoad(action: String) = if (road.isNotEmpty()) "$action • $road" else action
        fun roadOr(template: String, plain: String) = if (road.isNotEmpty()) template.fill(road) else plain
        return when (step.type()) {
            "arrive" -> roadOr(p.arriveAt, p.destination)
            "waypoint" -> roadOr(p.stopAt, p.stop)
            "walk" -> roadOr(p.walkTo, p.walk)
            "transit" -> {
                val line = roadOr(p.takeLine, p.takeTransit)
                val headsign = step.headsign.trim()
                if (headsign.isNotEmpty()) "$line → ${headsign.capitalized()}" else line
            }
            "roundabout", "rotary", "roundabout turn" -> {
                val exit = step.roundaboutExit
                withRoad(if (exit != null && exit > 0) p.takeExitNumber.fill(p.ordinal(exit)) else p.atRoundabout)
            }
            "exit roundabout", "exit rotary" -> roadOr(p.exitOnto, p.exitRoundabout)
            "fork" -> exitOr(step, bySide(modifier, p.keepLeft, p.keepRight, p.keepStraight))
            "off ramp" -> exitOr(step, bySide(modifier, p.exitLeft, p.exitRight, p.takeExit))
            "on ramp" -> withRoad(p.takeRamp)
            "merge" -> withRoad(p.merge)
            else -> when {
                modifier == "uturn" -> if (road.isNotEmpty()) "${p.uTurn} • $road" else p.makeUTurn
                road.isNotEmpty() -> p.onto.fill(road)
                else -> directionFallback(modifier)
            }
        }
    }

    private fun exitOr(step: RouteStep, action: String): String {
        val target = step.displayRoad.ifEmpty { shortSign(step.destinationSign) }
        val start = if (step.exitCode.isNotEmpty()) p.exitCode.fill(step.exitCode) else action
        return if (target.isNotEmpty()) "$start • $target" else start
    }

    fun formatNextHint(step: RouteStep): String {
        val road = step.displayRoad
        val type = step.type()
        if (type == "walk") return if (road.isNotEmpty()) p.walkTo.fill(road) else p.onFoot
        if (type == "transit") return if (road.isNotEmpty()) p.takeLine.fill(road) else p.takeTransit
        if (road.isNotEmpty()) return road
        return when (type) {
            "arrive" -> p.destination
            "waypoint" -> p.stop
            "roundabout", "rotary", "roundabout turn" ->
                step.roundaboutExit?.takeIf { it > 0 }?.let { p.exitNumber.fill(p.ordinal(it)) } ?: p.roundabout
            else -> directionFallback(step.modifier())
        }
    }

    fun formatSpokenDistance(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 1950.0 -> p.inKilometres.fill((safe / 1000.0).roundToInt())
            safe >= 950.0 -> {
                val halfKm = (safe / 500.0).roundToInt() * 0.5
                when {
                    halfKm <= 1.0 -> p.inOneKilometre
                    halfKm == 2.0 -> p.inKilometres.fill(2)
                    else -> p.inKilometres.fill(decimal(halfKm))
                }
            }
            safe >= 150.0 -> p.inMetres.fill((safe / 50.0).roundToInt() * 50)
            else -> p.inMetres.fill(((safe / 10.0).roundToInt() * 10).coerceAtLeast(10))
        }
    }

    fun formatTransitSubtext(step: RouteStep): String? {
        if (step.type() != "transit") return null
        val stop = step.transitAlightStop.trim()
        return when {
            stop.isEmpty() -> null
            step.transitStopsCount == 1 -> p.getOffAfterOne.fill(stop, 1)
            step.transitStopsCount > 1 -> p.getOffAfter.fill(stop, step.transitStopsCount)
            else -> p.getOffAt.fill(stop)
        }
    }

    fun formatArrivalSide(modifier: String?): String? =
        bySide(modifier?.lowercase(Locale.ROOT), p.destinationOnLeft, p.destinationOnRight, null)

    fun formatContinueAnnouncement(meters: Double, road: String): String {
        val safe = meters.coerceAtLeast(0.0)
        val span = if (safe >= 1_000.0) {
            val halfKm = (safe / 500.0).roundToInt() * 0.5
            when {
                halfKm <= 1.0 -> p.oneKilometre
                halfKm % 1.0 == 0.0 -> p.kilometres.fill(halfKm.roundToInt())
                else -> p.kilometres.fill(decimal(halfKm))
            }
        } else {
            p.metres.fill(((safe / 100.0).roundToInt() * 100).coerceAtLeast(100))
        }
        val cleanRoad = road.trim()
        return if (cleanRoad.isNotEmpty()) p.sayContinueForOn.fill(span, cleanRoad) else p.sayContinueFor.fill(span)
    }

    fun formatTtsAnnouncement(step: RouteStep, thresholdMeters: Int?, spokenDistanceMeters: Double?): String {
        val distance = spokenDistanceMeters ?: thresholdMeters?.takeIf { it in SPOKEN_THRESHOLDS }?.toDouble()
        val prefix = distance?.let(::formatSpokenDistance)
        return when (step.type()) {
            "arrive" -> prefix?.let { p.sayWillArrive.fill(it) }
                ?: bySide(step.modifier(), p.sayArrivedLeft, p.sayArrivedRight, p.sayArrived)
            "waypoint" -> prefix?.let { p.sayWillReachStop.fill(it) } ?: p.sayReachedStop
            else -> {
                val action = actionPhrase(step)
                prefix?.let { p.sayInDistance.fill(it, action) } ?: "${action.capitalized()}."
            }
        }
    }

    fun formatRerouteAnnouncement(): String = p.sayReroute

    fun formatSpeedCameraAnnouncement(distanceMeters: Double, limitKmh: Int?): String {
        val rounded = ((distanceMeters / 50.0).roundToInt() * 50).coerceAtLeast(50)
        return if (limitKmh != null) p.sayCameraLimit.fill(rounded, limitKmh) else p.sayCamera.fill(rounded)
    }

    fun formatFasterRouteAnnouncement(savingSeconds: Int): String {
        val minutes = (savingSeconds / 60.0).roundToInt().coerceAtLeast(1)
        return if (minutes == 1) p.sayFasterOneMinute else p.sayFaster.fill(minutes)
    }

    private fun actionPhrase(step: RouteStep): String {
        val road = step.displayRoad
        val onto = if (road.isNotEmpty()) p.sayOnto.fill(road) else ""
        val on = if (road.isNotEmpty()) p.sayOn.fill(road) else ""
        val modifier = step.modifier()
        return when (step.type()) {
            "walk" -> if (road.isNotEmpty()) p.sayWalkTo.fill(road) else p.sayWalk
            "transit" -> {
                val line = if (road.isNotEmpty()) p.sayTakeLine.fill(road) else p.sayTakeTransit
                val headsign = step.headsign.trim()
                if (headsign.isNotEmpty()) line + p.sayTowards.fill(headsign) else line
            }
            "roundabout", "rotary", "roundabout turn" -> {
                val exit = step.roundaboutExit
                if (exit != null && exit > 0) {
                    p.sayRoundaboutExit.fill(p.ordinalSpoken(exit)) + onto
                } else {
                    p.sayEnterRoundabout + onto
                }
            }
            "exit roundabout", "exit rotary" -> p.sayExitRoundabout + onto
            "fork" -> bySide(modifier, p.sayKeepLeft, p.sayKeepRight, p.sayKeepStraight) + on
            "off ramp" -> {
                val sign = shortSign(step.destinationSign)
                when {
                    step.exitCode.isNotEmpty() ->
                        p.sayExitCode.fill(step.exitCode) + if (sign.isNotEmpty()) p.sayTowards.fill(sign) else onto
                    else -> bySide(modifier, p.sayExitLeft, p.sayExitRight, p.sayTakeExit) + onto
                }
            }
            "on ramp" -> p.sayTakeRamp + onto
            "merge" -> p.sayMerge + on
            else -> when (modifier) {
                "uturn" -> p.sayUTurn + on
                "sharp right" -> p.saySharpRight + onto
                "right" -> p.sayRight + onto
                "slight right" -> p.saySlightRight + onto
                "sharp left" -> p.saySharpLeft + onto
                "left" -> p.sayLeft + onto
                "slight left" -> p.saySlightLeft + onto
                else -> p.sayStraight + on
            }
        }
    }

    private fun directionFallback(modifier: String?): String = when (modifier) {
        "uturn" -> p.uTurn
        "sharp right" -> p.sharpRight
        "right" -> p.right
        "slight right" -> p.slightRight
        "sharp left" -> p.sharpLeft
        "left" -> p.left
        "slight left" -> p.slightLeft
        else -> p.straight
    }

    private fun <T> bySide(modifier: String?, left: T, right: T, other: T): T = when (modifier) {
        "left", "slight left", "sharp left" -> left
        "right", "slight right", "sharp right" -> right
        else -> other
    }

    private fun RouteStep.type(): String = maneuverType.lowercase(Locale.ROOT)

    private fun RouteStep.modifier(): String? = maneuverModifier?.lowercase(Locale.ROOT)

    private fun String.capitalized(): String = replaceFirstChar { it.uppercase(p.locale) }

    private fun shortSign(raw: String): String =
        raw.trim().split(',', ';').firstOrNull()?.trim()?.take(48).orEmpty()

    private companion object {
        val SPOKEN_THRESHOLDS = setOf(2000, 1000, 500, 200)
    }
}
