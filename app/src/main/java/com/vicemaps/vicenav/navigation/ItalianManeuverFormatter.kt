package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.i18n.L10n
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
     * - >= 1 km: 0,1 km ("1,4 km")
     * - 200 m .. 999 m: multiples of 50 m ("450 m")
     * - < 200 m: multiples of 10 m ("80 m")
     */
    fun formatBannerDistance(meters: Double): String {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatBannerDistance(meters)
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 10_000.0 -> "${(safe / 1000.0).roundToInt()} km"
            safe >= 1_000.0 -> String.format(Locale.ITALIAN, "%.1f km", safe / 1000.0)
            safe >= 200.0 -> {
                val rounded = ((safe / 50.0).roundToInt() * 50)
                if (rounded >= 1000) "1,0 km" else "$rounded m"
            }
            safe < 5.0 -> "0 m"
            else -> "${((safe / 10.0).roundToInt() * 10).coerceAtLeast(10)} m"
        }
    }

    /** Short banner text (max ~2 lines) paired with the maneuver icon. */
    fun formatBannerInstruction(step: RouteStep): String {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatBannerInstruction(step)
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
            "fork" -> {
                val sign = shortSign(step.destinationSign)
                val target = road.ifEmpty { sign }
                val action = when (modifier) {
                    "left", "slight left", "sharp left" -> "Mantieni la sinistra"
                    "right", "slight right", "sharp right" -> "Mantieni la destra"
                    else -> "Mantieni la direzione"
                }
                when {
                    step.exitCode.isNotEmpty() && target.isNotEmpty() -> "Uscita ${step.exitCode} • $target"
                    step.exitCode.isNotEmpty() -> "Uscita ${step.exitCode}"
                    target.isNotEmpty() -> "$action • $target"
                    else -> action
                }
            }
            "off ramp" -> {
                val sign = shortSign(step.destinationSign)
                val target = road.ifEmpty { sign }
                val action = when (modifier) {
                    "left", "slight left", "sharp left" -> "Esci a sinistra"
                    "right", "slight right", "sharp right" -> "Esci a destra"
                    else -> "Prendi l'uscita"
                }
                when {
                    step.exitCode.isNotEmpty() && target.isNotEmpty() -> "Uscita ${step.exitCode} • $target"
                    step.exitCode.isNotEmpty() -> "Uscita ${step.exitCode}"
                    target.isNotEmpty() -> "$action • $target"
                    else -> action
                }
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
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatNextHint(step)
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
     * Rounds a real distance in meters to a natural spoken Italian prefix ("Tra 300 metri",
     * "Tra 1 chilometro", "Tra 1,5 chilometri", "Tra 2 chilometri").
     */
    fun formatSpokenDistance(meters: Double): String {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatSpokenDistance(meters)
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 1950.0 -> "Tra ${(safe / 1000.0).roundToInt()} chilometri"
            safe >= 1050.0 -> {
                val halfKm = ((safe / 500.0).roundToInt() * 0.5)
                if (halfKm == 1.0) {
                    "Tra 1 chilometro"
                } else if (halfKm == 2.0) {
                    "Tra 2 chilometri"
                } else {
                    "Tra ${String.format(Locale.ITALIAN, "%.1f", halfKm)} chilometri"
                }
            }
            safe >= 950.0 -> "Tra 1 chilometro"
            safe >= 150.0 -> {
                val rounded = ((safe / 50.0).roundToInt() * 50)
                if (rounded >= 1000) "Tra 1 chilometro" else "Tra $rounded metri"
            }
            else -> {
                val rounded = ((safe / 10.0).roundToInt() * 10).coerceAtLeast(10)
                "Tra $rounded metri"
            }
        }
    }

    /** Subtitle for a transit step telling the user where and after how many stops to get off. */
    fun formatTransitSubtext(step: RouteStep): String? {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatTransitSubtext(step)
        if (!step.maneuverType.equals("transit", ignoreCase = true)) return null
        val stop = step.transitAlightStop.trim()
        if (stop.isEmpty()) return null
        return if (step.transitStopsCount > 0) {
            val word = if (step.transitStopsCount == 1) "fermata" else "fermate"
            "Scendi a $stop (${step.transitStopsCount} $word)"
        } else {
            "Scendi a $stop"
        }
    }

    /** Side-of-road hint shown on arrival when the router provides left/right modifier. */
    fun formatArrivalSide(modifier: String?): String? = if (L10n.isEnglish) {
        EnglishManeuverFormatter.formatArrivalSide(modifier)
    } else when (modifier?.lowercase(Locale.ROOT)) {
        "right", "slight right", "sharp right" -> "La destinazione è sulla tua destra"
        "left", "slight left", "sharp left" -> "La destinazione è sulla tua sinistra"
        else -> null
    }

    /** Long-straight reassurance spoken on highway stretches (e.g. "Prosegui dritto per 3 chilometri su A4."). */
    fun formatContinueAnnouncement(meters: Double, road: String): String {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatContinueAnnouncement(meters, road)
        val safe = meters.coerceAtLeast(0.0)
        val span = if (safe >= 1_000.0) {
            val halfKm = ((safe / 500.0).roundToInt() * 0.5)
            when {
                halfKm <= 1.0 -> "1 chilometro"
                halfKm % 1.0 == 0.0 -> "${halfKm.roundToInt()} chilometri"
                else -> "${String.format(Locale.ITALIAN, "%.1f", halfKm)} chilometri"
            }
        } else {
            "${((safe / 100.0).roundToInt() * 100).coerceAtLeast(100)} metri"
        }
        val cleanRoad = road.trim()
        return if (cleanRoad.isNotEmpty()) {
            "Prosegui dritto per $span su $cleanRoad."
        } else {
            "Prosegui dritto per $span."
        }
    }

    /**
     * Natural Italian TTS prompt for a maneuver. When [spokenDistanceMeters] is provided, the
     * prompt speaks the real rounded distance; otherwise falls back to [thresholdMeters].
     */
    fun formatTtsAnnouncement(
        step: RouteStep,
        thresholdMeters: Int? = null,
        spokenDistanceMeters: Double? = null,
    ): String {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatTtsAnnouncement(step, thresholdMeters, spokenDistanceMeters)
        val prefix = when {
            spokenDistanceMeters != null -> formatSpokenDistance(spokenDistanceMeters)
            thresholdMeters == 2000 -> "Tra 2 chilometri"
            thresholdMeters == 1000 -> "Tra 1 chilometro"
            thresholdMeters == 500 -> "Tra cinquecento metri"
            thresholdMeters == 200 -> "Tra duecento metri"
            else -> null
        }
        val type = step.maneuverType.lowercase(Locale.ROOT)
        if (type == "arrive") {
            if (prefix != null) return "$prefix arriverai a destinazione."
            val side = when (step.maneuverModifier?.lowercase(Locale.ROOT)) {
                "right", "slight right", "sharp right" -> " sulla destra"
                "left", "slight left", "sharp left" -> " sulla sinistra"
                else -> ""
            }
            return "Sei arrivato a destinazione$side."
        }
        if (type == "waypoint") {
            return if (prefix != null) "$prefix arriverai alla tappa intermedia." else "Sei alla tappa intermedia."
        }

        val action = ttsActionPhrase(step)
        return if (prefix != null) {
            "$prefix, $action."
        } else {
            "${action.replaceFirstChar { it.uppercase(Locale.ITALIAN) }}."
        }
    }

    fun formatRerouteAnnouncement(): String = if (L10n.isEnglish) EnglishManeuverFormatter.formatRerouteAnnouncement() else "Ricalcolo del percorso."

    /** "Autovelox tra 300 metri, limite 50." */
    fun formatSpeedCameraAnnouncement(distanceMeters: Double, limitKmh: Int?): String {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatSpeedCameraAnnouncement(distanceMeters, limitKmh)
        val rounded = ((distanceMeters / 50.0).roundToInt() * 50).coerceAtLeast(50)
        val limit = limitKmh?.let { ", limite $it" }.orEmpty()
        return "Autovelox tra $rounded metri$limit."
    }

    /** "Percorso più veloce disponibile, risparmi 4 minuti." */
    fun formatFasterRouteAnnouncement(savingSeconds: Int): String {
        if (L10n.isEnglish) return EnglishManeuverFormatter.formatFasterRouteAnnouncement(savingSeconds)
        val minutes = (savingSeconds / 60.0).roundToInt().coerceAtLeast(1)
        return if (minutes == 1) {
            "Percorso più veloce disponibile, risparmi un minuto."
        } else {
            "Percorso più veloce disponibile, risparmi $minutes minuti."
        }
    }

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
            "fork" -> when (modifier) {
                "left", "slight left", "sharp left" -> "mantieni la sinistra$ontoRoad"
                "right", "slight right", "sharp right" -> "mantieni la destra$ontoRoad"
                else -> "mantieni la direzione$ontoRoad"
            }
            "off ramp" -> {
                val sign = shortSign(step.destinationSign)
                when {
                    step.exitCode.isNotEmpty() && sign.isNotEmpty() -> "prendi l'uscita ${step.exitCode} verso $sign"
                    step.exitCode.isNotEmpty() -> "prendi l'uscita ${step.exitCode}$ontoRoad"
                    else -> when (modifier) {
                        "left", "slight left", "sharp left" -> "esci a sinistra$ontoRoad"
                        "right", "slight right", "sharp right" -> "esci a destra$ontoRoad"
                        else -> "prendi l'uscita$ontoRoad"
                    }
                }
            }
            "on ramp" -> "prendi lo svincolo$ontoRoad"
            "merge" -> "immettiti$ontoRoad"
            else -> when (modifier) {
                "uturn" -> "fai inversione a U$ontoRoad"
                "sharp right" -> "svolta stretta a destra$ontoRoad"
                "right" -> "gira a destra$ontoRoad"
                "slight right" -> "svolta leggermente a destra$ontoRoad"
                "sharp left" -> "svolta stretta a sinistra$ontoRoad"
                "left" -> "gira a sinistra$ontoRoad"
                "slight left" -> "svolta leggermente a sinistra$ontoRoad"
                else -> "prosegui dritto$ontoRoad"
            }
        }
    }

    private fun directionFallback(modifier: String?): String = when (modifier) {
        "uturn" -> "Inversione a U"
        "sharp right" -> "Svolta stretta a destra"
        "right" -> "Gira a destra"
        "slight right" -> "Svolta leggermente a destra"
        "sharp left" -> "Svolta stretta a sinistra"
        "left" -> "Gira a sinistra"
        "slight left" -> "Svolta leggermente a sinistra"
        else -> "Prosegui dritto"
    }

    private fun shortSign(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(',', ';').firstOrNull()?.trim()?.take(48).orEmpty()
    }

    private fun ordinalShort(n: Int): String = "${n}ª"

    private fun ordinalSpoken(n: Int): String = when (n) {
        1 -> "prima"
        2 -> "seconda"
        3 -> "terza"
        4 -> "quarta"
        5 -> "quinta"
        6 -> "sesta"
        7 -> "settima"
        8 -> "ottava"
        9 -> "nona"
        10 -> "decima"
        else -> "${n}ª"
    }
}
