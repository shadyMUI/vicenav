package com.vicemaps.vicenav.links

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.TravelMode
import java.net.URLDecoder

/** Destination asked from outside the app: a map link, a shared text or typed coordinates. */
sealed interface ExternalDestination {
    /** Exact point, with the name written in the link when there is one. */
    data class Point(
        val location: GeoPoint,
        val label: String? = null,
        val mode: TravelMode? = null,
        /** True for `google.navigation:` links, which ask for directions and not just the place. */
        val directions: Boolean = false,
    ) : ExternalDestination

    /** Address or name to look up. */
    data class Query(val text: String) : ExternalDestination
}

/**
 * Reads `geo:`, `google.navigation:`, openstreetmap.org and Google Maps links, plain coordinates
 * and shared texts. Pure Kotlin: anything not understood returns `null` instead of guessing.
 */
object ExternalDestinationParser {
    private const val MAX_QUERY_LENGTH = 200
    private const val NUMBER = """[-+]?\d{1,3}(?:\.\d+)?"""

    /** "45.4642, 9.1900", "45.4642 9.1900" or "45.4642;9.1900". */
    private val decimalPair = Regex("""^\s*\(?\s*($NUMBER)\s*°?\s*(?:[,;]\s*|\s+)($NUMBER)\s*°?\s*\)?\s*$""")

    /** Italian decimals: "45,4642 9,1900" or "45,4642; 9,1900". */
    private val commaDecimalPair = Regex("""^\s*([-+]?\d{1,3},\d+)\s*(?:;\s*|\s+)([-+]?\d{1,3},\d+)\s*$""")

    /** 45°27'51.1"N 9°11'24.0"E */
    private val dmsPair = Regex(
        """^\s*(\d{1,2})\s*°\s*(\d{1,2})\s*['′’]\s*(\d{1,2}(?:\.\d+)?)\s*(?:["″”]|'')\s*([NS])[\s,]+""" +
            """(\d{1,3})\s*°\s*(\d{1,2})\s*['′’]\s*(\d{1,2}(?:\.\d+)?)\s*(?:["″”]|'')\s*([EWO])\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val labelledPair = Regex("""^\s*($NUMBER)\s*,\s*($NUMBER)\s*(?:\((.*)\))?\s*$""")
    private val url = Regex("""(?:https?://|geo:|google\.navigation:)\S+""", RegexOption.IGNORE_CASE)
    private val googleAt = Regex("""/@($NUMBER),($NUMBER)""")
    private val googlePin = Regex("""!3d($NUMBER)!4d($NUMBER)""")
    private val googlePlace = Regex("""/maps/(?:place|search)/([^/@?]+)""")
    private val osmHash = Regex("""map=\d+(?:\.\d+)?/($NUMBER)/($NUMBER)""")
    private val googleHost = Regex("""(?:www\.|maps\.)?google\.[a-z]{2,3}(?:\.[a-z]{2})?""")

    /** Reads an intent link. */
    fun parseUri(raw: String): ExternalDestination? {
        val text = raw.trim()
        val scheme = text.substringBefore(':', "").lowercase()
        return when (scheme) {
            "geo" -> parseGeo(text.substringAfter(':'))
            "google.navigation" -> parseGoogleNavigation(text.substringAfter(':'))
            "http", "https" -> parseWeb(text)
            else -> null
        }
    }

    /** Reads a text shared by another app: a link inside it wins, then coordinates, then the text. */
    fun parseSharedText(raw: String): ExternalDestination? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val link = url.find(text)?.value
        if (link != null) {
            // As written first, then without the punctuation of the sentence around it.
            (parseUri(link) ?: parseUri(link.trimEnd('.', ',', ';', ')', '"')))?.let { return it }
        }
        parseCoordinates(text)?.let { return ExternalDestination.Point(it) }
        val words = url.replace(text, " ").lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        return words?.let(::query)
    }

    /** Coordinates typed in the search bar or shared as text; `null` for anything else. */
    fun parseCoordinates(text: String): GeoPoint? {
        decimalPair.matchEntire(text)?.let { match ->
            val (lat, lon) = match.destructured
            // Two whole numbers ("20 30") are more likely an address than a point on the map.
            if (!lat.contains('.') && !lon.contains('.')) return null
            return point(lat, lon)
        }
        commaDecimalPair.matchEntire(text)?.let { match ->
            val (lat, lon) = match.destructured
            return point(lat.replace(',', '.'), lon.replace(',', '.'))
        }
        dmsPair.matchEntire(text)?.let { match ->
            val g = match.groupValues
            val lat = degrees(g[1], g[2], g[3]) ?: return null
            val lon = degrees(g[5], g[6], g[7]) ?: return null
            return valid(
                if (g[4].equals("S", ignoreCase = true)) -lat else lat,
                // "O" is west in Italian (ovest).
                if (g[8].equals("E", ignoreCase = true)) lon else -lon,
            )
        }
        return null
    }

    private fun parseGeo(body: String): ExternalDestination? {
        val coordinates = body.substringBefore('?').substringBefore(';')
        val params = params(body.substringAfter('?', ""))
        params["q"]?.takeIf { it.isNotBlank() }?.let { q -> return labelledOrQuery(q) }
        val point = labelledPair.matchEntire(coordinates)?.let { point(it.groupValues[1], it.groupValues[2]) }
            ?: return null
        // geo:0,0 only means "no point here".
        return if (point.lat == 0.0 && point.lon == 0.0) null else ExternalDestination.Point(point)
    }

    private fun parseGoogleNavigation(body: String): ExternalDestination? {
        val params = params(body.substringAfter('?', body).removePrefix("//"))
        val target = (params["q"] ?: params["ll"])?.takeIf { it.isNotBlank() } ?: return null
        val mode = when (params["mode"]?.lowercase()) {
            "w" -> TravelMode.FOOT
            "b" -> TravelMode.BIKE
            "d", "l" -> TravelMode.CAR
            else -> null
        }
        return when (val found = labelledOrQuery(target)) {
            is ExternalDestination.Point -> found.copy(mode = mode, directions = true)
            else -> found
        }
    }

    private fun parseWeb(link: String): ExternalDestination? {
        val afterScheme = link.substringAfter("://")
        val host = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }.substringBefore(':').lowercase()
        val path = afterScheme.drop(host.length).substringBefore('?').substringBefore('#')
        val params = params(link.substringBefore('#').substringAfter('?', ""))
        return when {
            host == "openstreetmap.org" || host == "www.openstreetmap.org" || host == "osm.org" || host == "www.osm.org" ->
                parseOsm(link, params)
            googleHost.matches(host) && (host.startsWith("maps.") || path.startsWith("/maps")) ->
                parseGoogleMaps(link, params)
            else -> null
        }
    }

    private fun parseOsm(link: String, params: Map<String, String>): ExternalDestination? {
        val lat = params["mlat"]
        val lon = params["mlon"]
        if (lat != null && lon != null) point(lat, lon)?.let { return ExternalDestination.Point(it) }
        params["query"]?.takeIf { it.isNotBlank() }?.let { return labelledOrQuery(it) }
        return osmHash.find(link.substringAfter('#', ""))
            ?.let { point(it.groupValues[1], it.groupValues[2]) }
            ?.let { ExternalDestination.Point(it) }
    }

    private fun parseGoogleMaps(link: String, params: Map<String, String>): ExternalDestination? {
        val directions = params["destination"] ?: params["daddr"]
        if (!directions.isNullOrBlank()) {
            val found = labelledOrQuery(directions)
            return if (found is ExternalDestination.Point) found.copy(directions = true) else found
        }
        if (link.contains("/maps/dir/")) return parseGoogleDirections(link)
        val name = googlePlace.find(link)?.groupValues?.get(1)?.let(::decode)?.takeIf { it.isNotBlank() }
        val pinned = googlePin.find(link)?.let { point(it.groupValues[1], it.groupValues[2]) }
        if (pinned != null) return ExternalDestination.Point(pinned, name?.takeIf { parseCoordinates(it) == null })
        (params["q"] ?: params["query"])?.takeIf { it.isNotBlank() }?.let { return labelledOrQuery(it) }
        if (name != null) return labelledOrQuery(name)
        return googleAt.find(link)
            ?.let { point(it.groupValues[1], it.groupValues[2]) }
            ?.let { ExternalDestination.Point(it) }
    }

    /** ".../maps/dir/Milano/Roma/@43.6,10.8,7z": the last place; the "@" part is only the visible map. */
    private fun parseGoogleDirections(link: String): ExternalDestination? {
        val last = link.substringAfter("/maps/dir/").substringBefore('?').substringBefore('#').split('/')
            .takeWhile { !it.startsWith("@") && !it.startsWith("data=") }
            .map { decode(it).trim() }
            .drop(1) // the start
            .lastOrNull { it.isNotEmpty() } ?: return null
        val found = labelledOrQuery(last)
        return if (found is ExternalDestination.Point) found.copy(directions = true) else found
    }

    /** "45.1,9.2(Name)" is a named point; other texts are addresses to search. */
    private fun labelledOrQuery(text: String): ExternalDestination? {
        val match = labelledPair.matchEntire(text) ?: return query(text)
        val point = point(match.groupValues[1], match.groupValues[2]) ?: return null
        return ExternalDestination.Point(point, match.groupValues[3].trim().takeIf { it.isNotEmpty() }?.take(MAX_QUERY_LENGTH))
    }

    private fun query(text: String): ExternalDestination.Query? =
        text.trim().replace(Regex("""\s+"""), " ").take(MAX_QUERY_LENGTH).takeIf { it.isNotEmpty() }
            ?.let { ExternalDestination.Query(it) }

    private fun params(query: String): Map<String, String> = query.split('&')
        .filter { it.contains('=') }
        .associate { it.substringBefore('=').lowercase() to decode(it.substringAfter('=')) }

    private fun decode(text: String): String =
        runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)

    private fun degrees(d: String, m: String, s: String): Double? {
        val minutes = m.toInt()
        val seconds = s.toDouble()
        if (minutes >= 60 || seconds >= 60.0) return null
        return d.toInt() + minutes / 60.0 + seconds / 3600.0
    }

    private fun point(lat: String, lon: String): GeoPoint? {
        return valid(lat.toDoubleOrNull() ?: return null, lon.toDoubleOrNull() ?: return null)
    }

    private fun valid(lat: Double, lon: Double): GeoPoint? =
        if (lat in -90.0..90.0 && lon in -180.0..180.0) GeoPoint(lat, lon) else null
}
