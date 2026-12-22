package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import kotlin.math.pow

/**
 * Parses Transitous (MOTIS 2) `api/v1/plan` answers into [RouteResult]s that the existing
 * turn-by-turn engine can follow: each walking or transit leg becomes one guidance step.
 * Duplicate itineraries (same lines at a later departure) are dropped, up to [maxRoutes].
 */
object TransitousParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    fun parseAll(
        body: String,
        destinationName: String = "",
        destinationLocation: GeoPoint? = null,
        maxRoutes: Int = 3,
    ): List<RouteResult> {
        val response = json.decodeFromString<TransitPlanResponse>(body)
        val seen = HashSet<String>()
        val routes = ArrayList<RouteResult>()
        for (itinerary in response.itineraries) {
            val fingerprint = itinerary.legs.joinToString("|") { leg ->
                leg.mode.uppercase() + ":" + leg.lineLabel()
            }
            if (!seen.add(fingerprint)) continue
            val route = mapItinerary(itinerary, destinationName, destinationLocation) ?: continue
            routes += route
            if (routes.size >= maxRoutes) break
        }
        if (routes.isEmpty()) throw RoutingException("Nessun mezzo pubblico trovato")
        return routes
    }

    private fun mapItinerary(
        itinerary: TransitItinerary,
        destinationName: String,
        destinationLocation: GeoPoint?,
    ): RouteResult? {
        val parsedLegs = itinerary.legs.mapNotNull { leg ->
            if (leg.mode.isBlank()) return@mapNotNull null
            val points = legPoints(leg) ?: return@mapNotNull null
            ParsedLeg(leg, points, lengthOf(points))
        }
        if (parsedLegs.isEmpty()) return null

        val coordinates = ArrayList<GeoPoint>()
        val startIndices = IntArray(parsedLegs.size)
        for ((i, parsed) in parsedLegs.withIndex()) {
            val points = parsed.points
            val shared = coordinates.isNotEmpty() && coordinates.last() == points.first()
            startIndices[i] = when {
                coordinates.isEmpty() -> 0
                shared -> coordinates.lastIndex
                else -> coordinates.size
            }
            for (j in (if (shared) 1 else 0) until points.size) coordinates += points[j]
        }
        if (coordinates.size < 2) return null

        val steps = ArrayList<RouteStep>()
        steps += RouteStep(
            index = 0,
            distanceMeters = 0.0,
            durationSeconds = 0.0,
            roadName = "",
            roadRef = "",
            maneuverType = "depart",
            maneuverModifier = null,
            maneuverLocation = coordinates.first(),
            roundaboutExit = null,
            lanes = emptyList(),
            geometryStartIndex = 0,
        )
        val transitLines = ArrayList<String>()
        parsedLegs.forEachIndexed { i, parsed ->
            val leg = parsed.leg
            val isWalk = leg.isWalk()
            val isLast = i == parsedLegs.lastIndex
            if (!isWalk) {
                val line = leg.lineLabel()
                if (line.isNotBlank()) transitLines += line
            }
            steps += RouteStep(
                index = steps.size,
                distanceMeters = parsed.distanceMeters(),
                durationSeconds = stepSeconds(leg, parsedLegs.getOrNull(i + 1)?.leg),
                roadName = if (isWalk) walkTargetName(leg, isLast, destinationName) else leg.lineLabel(),
                roadRef = "",
                maneuverType = if (isWalk) "walk" else "transit",
                maneuverModifier = null,
                maneuverLocation = parsed.points.first(),
                roundaboutExit = null,
                lanes = emptyList(),
                geometryStartIndex = startIndices[i],
                headsign = if (isWalk) "" else leg.headsign.orEmpty().trim(),
                transitStopsCount = if (isWalk) 0 else leg.intermediateStops.size + 1,
                transitAlightStop = if (isWalk) "" else leg.to?.name.orEmpty().trim(),
            )
        }
        steps += RouteStep(
            index = steps.size,
            distanceMeters = 0.0,
            durationSeconds = 0.0,
            roadName = destinationName,
            roadRef = "",
            maneuverType = "arrive",
            maneuverModifier = null,
            maneuverLocation = coordinates.last(),
            roundaboutExit = null,
            lanes = emptyList(),
            geometryStartIndex = coordinates.lastIndex,
        )

        val totalDistance = parsedLegs.sumOf { it.distanceMeters() }
        val totalDuration = itinerary.duration.takeIf { it > 0.0 }
            ?: parsedLegs.sumOf { it.leg.duration }
        return RouteResult(
            coordinates = coordinates,
            totalDistanceMeters = totalDistance,
            totalDurationSeconds = totalDuration,
            steps = steps,
            destinationName = destinationName,
            destinationLocation = destinationLocation ?: coordinates.last(),
            summary = transitLines.joinToString(" → "),
            arrivalEpochMillis = epochMillis(itinerary.endTime),
            departureEpochMillis = epochMillis(itinerary.startTime),
        )
    }

    /**
     * Time from the start of [leg] to the start of [next], so the wait for the next vehicle is
     * part of the step; the plain leg duration for the last leg or when times are missing.
     */
    private fun stepSeconds(leg: TransitLeg, next: TransitLeg?): Double {
        val start = epochMillis(leg.startTime) ?: return leg.duration
        val nextStart = epochMillis(next?.startTime) ?: return leg.duration
        return ((nextStart - start) / 1000.0).coerceAtLeast(leg.duration)
    }

    private fun epochMillis(raw: String?): Long? = raw
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { text -> runCatching { Instant.parse(text).toEpochMilli() }.getOrNull() }

    private data class ParsedLeg(
        val leg: TransitLeg,
        val points: List<GeoPoint>,
        val lengthMeters: Double,
    ) {
        fun distanceMeters(): Double = leg.distance?.takeIf { it > 0.0 } ?: lengthMeters
    }

    private fun TransitLeg.isWalk(): Boolean = mode.equals("WALK", ignoreCase = true)

    private fun walkTargetName(leg: TransitLeg, isLast: Boolean, destinationName: String): String {
        if (isLast && destinationName.isNotBlank()) return destinationName
        val name = leg.to?.name.orEmpty().trim()
        if (name.isBlank() || name.equals("START", ignoreCase = true) || name.equals("END", ignoreCase = true)) {
            return destinationName
        }
        return name
    }

    private fun legPoints(leg: TransitLeg): List<GeoPoint>? {
        val geometry = leg.legGeometry
        val decoded = geometry?.points
            ?.takeIf { it.isNotBlank() }
            ?.let { decodePolyline(it, geometry.precision) }
            .orEmpty()
        if (decoded.size >= 2) return decoded
        val from = leg.from?.toGeoPoint()
        val to = leg.to?.toGeoPoint()
        return if (from != null && to != null) listOf(from, to) else null
    }

    /**
     * Decodes a Google encoded polyline (MOTIS uses precision 7) into WGS84 points.
     */
    fun decodePolyline(encoded: String, precision: Int = 7): List<GeoPoint> {
        if (encoded.isEmpty()) return emptyList()
        val factor = 10.0.pow(precision.coerceIn(0, 9))
        val points = ArrayList<GeoPoint>()
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            val latRead = readDelta(encoded, index) ?: break
            val lonRead = readDelta(encoded, latRead.first) ?: break
            index = lonRead.first
            lat += latRead.second
            lon += lonRead.second
            points += GeoPoint(lat = lat / factor, lon = lon / factor)
        }
        return points
    }

    private fun readDelta(encoded: String, start: Int): Pair<Int, Long>? {
        var index = start
        var shift = 0
        var result = 0L
        while (index < encoded.length) {
            val byte = encoded[index++].code - 63
            result = result or ((byte and 0x1f).toLong() shl shift)
            shift += 5
            if (byte < 0x20) {
                val delta = if (result and 1L != 0L) (result shr 1).inv() else (result shr 1)
                return index to delta
            }
            if (shift > 60) return null
        }
        return null
    }

    private fun lengthOf(points: List<GeoPoint>): Double {
        var total = 0.0
        for (i in 1 until points.size) total += points[i - 1].distanceTo(points[i])
        return total
    }

    internal fun TransitLeg.lineLabel(): String =
        routeShortName.orEmpty().trim()
            .ifBlank { displayName.orEmpty().trim() }
            .ifBlank { routeLongName.orEmpty().trim() }
            .ifBlank { tripShortName.orEmpty().trim() }
}

@Serializable
internal data class TransitPlanResponse(
    val itineraries: List<TransitItinerary> = emptyList(),
)

@Serializable
internal data class TransitItinerary(
    val duration: Double = 0.0,
    val startTime: String? = null,
    val endTime: String? = null,
    val legs: List<TransitLeg> = emptyList(),
)

@Serializable
internal data class TransitLeg(
    val mode: String = "",
    val duration: Double = 0.0,
    val startTime: String? = null,
    val endTime: String? = null,
    val distance: Double? = null,
    val from: TransitPlace? = null,
    val to: TransitPlace? = null,
    val legGeometry: TransitGeometry? = null,
    val headsign: String? = null,
    val routeShortName: String? = null,
    val routeLongName: String? = null,
    val displayName: String? = null,
    val tripShortName: String? = null,
    val intermediateStops: List<TransitPlace> = emptyList(),
)

@Serializable
internal data class TransitPlace(
    val name: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
) {
    fun toGeoPoint(): GeoPoint? = if (lat != null && lon != null) GeoPoint(lat, lon) else null
}

@Serializable
internal data class TransitGeometry(
    val points: String = "",
    val precision: Int = 7,
)
