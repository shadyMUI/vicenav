package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.routing.model.RouteStep
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Formats OSRM maneuvers into concise Italian banner strings and natural Italian TTS sentences.
 * Handles roundabouts, ramps, forks, U-turns and unnamed roads cleanly without broken phrases.
 */
object ItalianManeuverFormatter {

    /**
     * Rounds distance to clean steps so the turn banner does not flicker every meter:
     * - >= 10 km: whole km ("14 km")
     * - >= 1 km: 0.1 km ("1.4 km")
     * - 200 m .. 999 m: multiples of 50 m ("450 m")
     * - < 200 m: multiples of 10 m ("80 m")
     */
    fun formatBannerDistance(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 10_000.0 -> "${(safe / 1000.0).roundToInt()} km"
            safe >= 1_000.0 -> String.format(Locale.US, "%.1f km", safe / 1000.0)
            safe >= 200.0 -> {
                val rounded = ((safe / 50.0).roundToInt() * 50)
                if (rounded >= 1000) "1.0 km" else "$rounded m"
            }
            safe < 5.0 -> "0 m"
            else -> "${((safe / 10.0).roundToInt() * 10).coerceAtLeast(10)} m"
        }
    }

    /** Short banner text (max ~2 lines) paired with the maneuver icon. */
    fun formatBannerInstruction(step: RouteStep): String {
        val road = step.displayRoad
        val type = step.maneuverType.lowercase(Locale.ROOT)
        val modifier = step.maneuverModifier?.lowercase(Locale.ROOT)

        return when (type) {
            "arrive" -> if (road.isNotEmpty()) "Arrivo • $road" else "Destinazione"
            "waypoint" -> if (road.isNotEmpty()) "Tappa • $road" else "Tappa intermedia"
            "walk" -> if (road.isNotEmpty()) "A piedi fino a $road" else "Prosegui a piedi"
            "transit" -> {
                val line = if (road.isNotEmpty()) "Prendi $road" else "Prendi il mezzo"
                val headsign = step.headsign.trim()
                if (headsign.isNotEmpty()) "$line → ${headsign.replaceFirstChar { it.uppercase(Locale.ITALIAN) }}" else line
            }
            "roundabout", "rotary", "roundabout turn" -> {
                val exit = step.roundaboutExit
                val prefix = if (exit != null && exit > 0) {
                    "Prendi la ${ordinalShort(exit)} uscita"
                } else {
                    "Alla rotonda"
                }
                if (road.isNotEmpty()) "$prefix • $road" else prefix
            }
            "exit roundabout", "exit rotary" -> {
                if (road.isNotEmpty()) "Esci su $road" else "Esci dalla rotonda"
            }
            "fork", "off ramp" -> {
                val action = when (modifier) {
                    "left", "slight left", "sharp left" -> "Mantieni la sinistra"
                    "right", "slight right", "sharp right" -> "Mantieni la destra"
                    else -> "Prendi l'uscita"
                }
                if (road.isNotEmpty()) "$action • $road" else action
            }
            "on ramp", "merge" -> {
                val action = if (type == "merge") "Immettiti" else "Prendi lo svincolo"
                if (road.isNotEmpty()) "$action • $road" else action
            }
            else -> {
                if (modifier == "uturn") {
                    if (road.isNotEmpty()) "Inversione a U • $road" else "Fai inversione a U"
                } else if (road.isNotEmpty()) {
                    "Su $road"
                } else {
                    directionFallback(modifier)
                }
            }
        }
    }

    /** Compact label for the "Poi:" sub-banner when the next maneuver is < 250 m away. */
    fun formatNextHint(step: RouteStep): String {
        val road = step.displayRoad
        val type = step.maneuverType.lowercase(Locale.ROOT)
        if (type == "walk") return if (road.isNotEmpty()) "A piedi fino a $road" else "A piedi"
        if (type == "transit") return if (road.isNotEmpty()) "Prendi $road" else "Prendi il mezzo"
        if (road.isNotEmpty()) return road
        return when (type) {
            "arrive" -> "Destinazione"
            "waypoint" -> "Tappa intermedia"
            "roundabout", "rotary", "roundabout turn" ->
                step.roundaboutExit?.takeIf { it > 0 }?.let { "${ordinalShort(it)} uscita" } ?: "Rotonda"
            else -> directionFallback(step.maneuverModifier?.lowercase(Locale.ROOT))
        }
    }

    /**
     * Natural Italian TTS prompt for a maneuver at [thresholdMeters] (500, 200, 50 or null for now).
     */
    fun formatTtsAnnouncement(step: RouteStep, thresholdMeters: Int? = null): String {
        val type = step.maneuverType.lowercase(Locale.ROOT)
        if (type == "arrive") {
            return when (thresholdMeters) {
                500 -> "Tra cinquecento metri arriverai a destinazione."
                200 -> "Tra duecento metri arriverai a destinazione."
                else -> "Sei arrivato a destinazione."
            }
        }
        if (type == "waypoint") {
            return when (thresholdMeters) {
                500 -> "Tra cinquecento metri arriverai alla tappa intermedia."
                200 -> "Tra duecento metri arriverai alla tappa intermedia."
                else -> "Sei alla tappa intermedia."
            }
        }

        val action = ttsActionPhrase(step)
        return when (thresholdMeters) {
            500 -> "Tra cinquecento metri, $action."
            200 -> "Tra duecento metri, $action."
            else -> "${action.replaceFirstChar { it.uppercase(Locale.ITALIAN) }}."
        }
    }

    fun formatRerouteAnnouncement(): String = "Ricalcolo del percorso."

    private fun ttsActionPhrase(step: RouteStep): String {
        val road = step.displayRoad
        val ontoRoad = if (road.isNotEmpty()) " su $road" else ""
        val type = step.maneuverType.lowercase(Locale.ROOT)
        val modifier = step.maneuverModifier?.lowercase(Locale.ROOT)

        return when (type) {
            "walk" -> if (road.isNotEmpty()) "prosegui a piedi fino a $road" else "prosegui a piedi"
            "transit" -> {
                val line = if (road.isNotEmpty()) "prendi $road" else "prendi il mezzo pubblico"
                val headsign = step.headsign.trim()
                if (headsign.isNotEmpty()) "$line direzione $headsign" else line
            }
            "roundabout", "rotary", "roundabout turn" -> {
                val exit = step.roundaboutExit
                if (exit != null && exit > 0) {
                    "alla rotonda prendi la ${ordinalSpoken(exit)} uscita$ontoRoad"
                } else {
                    "entra nella rotonda$ontoRoad"
                }
            }
            "exit roundabout", "exit rotary" -> "esci dalla rotonda$ontoRoad"
            "fork", "off ramp" -> when (modifier) {
                "left", "slight left", "sharp left" -> "mantieni la sinistra$ontoRoad"
                "right", "slight right", "sharp right" -> "mantieni la destra$ontoRoad"
                else -> "prendi l'uscita$ontoRoad"
            }
            "on ramp" -> "prendi lo svincolo$ontoRoad"
            "merge" -> "immettiti$ontoRoad"
            else -> when (modifier) {
                "uturn" -> "fai inversione a U$ontoRoad"
                "sharp right" -> "svolta stretta a destra$ontoRoad"
                "right" -> "gira a destra$ontoRoad"
                "slight right" -> "tieni la destra$ontoRoad"
                "sharp left" -> "svolta stretta a sinistra$ontoRoad"
                "left" -> "gira a sinistra$ontoRoad"
                "slight left" -> "tieni la sinistra$ontoRoad"
                else -> "prosegui dritto$ontoRoad"
            }
        }
    }

    private fun directionFallback(modifier: String?): String = when (modifier) {
        "uturn" -> "Inversione a U"
        "sharp right" -> "Svolta stretta a destra"
        "right" -> "Gira a destra"
        "slight right" -> "Tieni la destra"
        "sharp left" -> "Svolta stretta a sinistra"
        "left" -> "Gira a sinistra"
        "slight left" -> "Tieni la sinistra"
        else -> "Prosegui dritto"
    }

    private fun ordinalShort(n: Int): String = "${n}ª"

    private fun ordinalSpoken(n: Int): String = when (n) {
        1 -> "prima"
        2 -> "seconda"
        3 -> "terza"
        4 -> "quarta"
        5 -> "quinta"
        6 -> "sesta"
        else -> "${n}ª"
    }
}
