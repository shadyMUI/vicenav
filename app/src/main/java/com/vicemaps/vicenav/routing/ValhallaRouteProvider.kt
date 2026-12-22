package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.HttpStatusException
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.postJson
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Car routing through the public FOSSGIS Valhalla server, used when the user enables the
 * "Evita pedaggi" / "Evita autostrade" filters. The OSRM demo server no longer supports
 * `exclude`, while Valhalla accepts `costing_options.auto.use_tolls` / `use_highways`.
 */
class ValhallaRouteProvider(
    private val client: OkHttpClient = ViceHttp.client,
    private val baseUrl: HttpUrl = "https://valhalla1.openstreetmap.de/".toHttpUrl(),
) {
    /** Returns up to three routes (best first), all computed with the requested car filters. */
    suspend fun routes(
        start: GeoPoint,
        destination: GeoPoint,
        destinationName: String = "",
        waypoints: List<GeoPoint> = emptyList(),
        avoidTolls: Boolean = false,
        avoidMotorways: Boolean = false,
        startBearingDeg: Double? = null,
    ): List<RouteResult> {
        val payload = buildRequestJson(
            start = start,
            destination = destination,
            waypoints = waypoints,
            avoidTolls = avoidTolls,
            avoidMotorways = avoidMotorways,
            startBearingDeg = startBearingDeg,
        )
        val url = baseUrl.newBuilder().addPathSegment("route").build()
        val body = try {
            client.postJson(url, payload)
        } catch (error: HttpStatusException) {
            if (error.code == 400) {
                val tooLong = error.body.contains("\"error_code\":154") ||
                    error.body.contains("max distance limit")
                throw RoutingException(
                    if (tooLong) {
                        "Tratta troppo lunga per i filtri attivi (max 1500 km)"
                    } else {
                        "Nessun percorso trovato"
                    },
                )
            }
            throw error
        }
        return withContext(Dispatchers.Default) {
            ValhallaParser.parseAll(body, destinationName, destination)
        }
    }

    internal fun buildRequestJson(
        start: GeoPoint,
        destination: GeoPoint,
        waypoints: List<GeoPoint> = emptyList(),
        avoidTolls: Boolean = false,
        avoidMotorways: Boolean = false,
        startBearingDeg: Double? = null,
    ): String {
        val points = buildList {
            add(start)
            addAll(waypoints)
            add(destination)
        }
        val heading = startBearingDeg?.takeIf { it.isFinite() }?.let(::normalizeBearing)
        val root = buildJsonObject {
            putJsonArray("locations") {
                points.forEachIndexed { index, point ->
                    addJsonObject {
                        put("lat", point.lat)
                        put("lon", point.lon)
                        if (index == 0 && heading != null) {
                            put("heading", heading)
                            put("heading_tolerance", START_BEARING_TOLERANCE_DEG)
                        }
                    }
                }
            }
            put("costing", "auto")
            putJsonObject("directions_options") { put("units", "kilometers") }
            put("alternates", 2)
            if (avoidTolls || avoidMotorways) {
                putJsonObject("costing_options") {
                    putJsonObject("auto") {
                        if (avoidTolls) put("use_tolls", 0)
                        if (avoidMotorways) put("use_highways", 0)
                    }
                }
            }
        }
        return root.toString()
    }

    private companion object {
        const val START_BEARING_TOLERANCE_DEG = 45

        fun normalizeBearing(deg: Double): Int =
            (((deg % 360.0) + 360.0) % 360.0).roundToInt() % 360
    }
}

/** Maps Valhalla `/route` answers (polyline6 geometry + maneuver indices) to [RouteResult]. */
object ValhallaParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    fun parseAll(
        body: String,
        destinationName: String = "",
        destinationLocation: GeoPoint? = null,
    ): List<RouteResult> {
        val response = json.decodeFromString<ValhallaResponse>(body)
        val trips = buildList {
            response.trip?.let(::add)
            response.alternates.forEach { alternate -> alternate.trip?.let(::add) }
        }
        val routes = trips.mapNotNull { trip -> mapTrip(trip, destinationName, destinationLocation) }
        if (routes.isEmpty()) {
            throw RoutingException(response.status_message?.takeIf { it.isNotBlank() } ?: "Nessun percorso trovato")
        }
        return routes
    }

    private fun mapTrip(
        trip: ValhallaTrip,
        destinationName: String,
        destinationLocation: GeoPoint?,
    ): RouteResult? {
        if (trip.legs.isEmpty()) return null
        val coordinates = ArrayList<GeoPoint>()
        val steps = ArrayList<RouteStep>()
        for ((legIndex, leg) in trip.legs.withIndex()) {
            val legPoints = decodePolyline6(leg.shape)
            val baseOffset = if (coordinates.isNotEmpty() && legPoints.isNotEmpty() && coordinates.last() == legPoints.first()) {
                coordinates.addAll(legPoints.drop(1))
                coordinates.size - legPoints.size
            } else {
                val offset = coordinates.size
                coordinates.addAll(legPoints)
                offset
            }
            val isLastLeg = legIndex == trip.legs.lastIndex
            for (maneuver in leg.maneuvers) {
                val (type, modifier) = mapManeuverType(maneuver.type, isLastLeg)
                val startIndex = (baseOffset + maneuver.begin_shape_index)
                    .coerceIn(0, (coordinates.size - 1).coerceAtLeast(0))
                val location = coordinates.getOrNull(startIndex) ?: coordinates.lastOrNull() ?: continue
                val exitCode = maneuver.sign?.exit_number_elements
                    ?.firstNotNullOfOrNull { it.text.trim().takeIf(String::isNotEmpty) }
                    .orEmpty()
                val destinationSign = maneuver.sign?.let { sign ->
                    (sign.exit_branch_elements + sign.exit_toward_elements)
                        .map { it.text.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .take(2)
                        .joinToString(" • ")
                }.orEmpty()
                steps.add(
                    RouteStep(
                        index = steps.size,
                        distanceMeters = (maneuver.length * 1000.0).coerceAtLeast(0.0),
                        durationSeconds = maneuver.time.coerceAtLeast(0.0),
                        roadName = maneuver.street_names.firstOrNull { it.isNotBlank() }.orEmpty().trim(),
                        roadRef = "",
                        maneuverType = type,
                        maneuverModifier = modifier,
                        maneuverLocation = location,
                        roundaboutExit = if (maneuver.type == 26) maneuver.roundabout_exit_count else null,
                        lanes = emptyList(),
                        geometryStartIndex = startIndex,
                        exitCode = exitCode,
                        destinationSign = destinationSign,
                    ),
                )
            }
        }
        if (coordinates.size < 2) return null
        val summary = trip.summary
        val distanceKm = summary?.length ?: trip.legs.sumOf { it.summary?.length ?: 0.0 }
        val durationSeconds = summary?.time ?: trip.legs.sumOf { it.summary?.time ?: 0.0 }
        return RouteResult(
            coordinates = coordinates,
            totalDistanceMeters = distanceKm * 1000.0,
            totalDurationSeconds = durationSeconds,
            steps = steps,
            destinationName = destinationName,
            destinationLocation = destinationLocation ?: coordinates.last(),
        )
    }

    /** Valhalla maneuver type → OSRM-like (type, modifier) understood by the HUD formatter. */
    private fun mapManeuverType(type: Int, isLastLeg: Boolean): Pair<String, String?> = when (type) {
        // 2 and 3 only tell on which side of the road the start lies: there is no turn to show.
        1, 2, 3 -> "depart" to null
        4 -> (if (isLastLeg) "arrive" else "waypoint") to null
        5 -> (if (isLastLeg) "arrive" else "waypoint") to "right"
        6 -> (if (isLastLeg) "arrive" else "waypoint") to "left"
        7, 8 -> "continue" to null
        9 -> "turn" to "slight right"
        10 -> "turn" to "right"
        11 -> "turn" to "sharp right"
        12, 13 -> "turn" to "uturn"
        14 -> "turn" to "sharp left"
        15 -> "turn" to "left"
        16 -> "turn" to "slight left"
        17 -> "continue" to "straight"
        18 -> "on ramp" to "right"
        19 -> "on ramp" to "left"
        20 -> "off ramp" to "right"
        21 -> "off ramp" to "left"
        22 -> "continue" to "straight"
        23 -> "fork" to "slight right"
        24 -> "fork" to "slight left"
        25 -> "merge" to null
        26 -> "roundabout" to null
        27 -> "exit roundabout" to null
        28 -> "ferry" to null
        29 -> "ferry" to null
        37 -> "merge" to "right"
        38 -> "merge" to "left"
        else -> "continue" to null
    }

    /** Decodes a Valhalla polyline6 string into WGS84 points. */
    internal fun decodePolyline6(encoded: String): List<GeoPoint> {
        if (encoded.isEmpty()) return emptyList()
        val result = ArrayList<GeoPoint>()
        var index = 0
        var lat = 0
        var lon = 0
        val factor = 10.0.pow(6)
        while (index < encoded.length) {
            var shift = 0
            var value = 0
            var byte: Int
            do {
                if (index >= encoded.length) return result
                byte = encoded[index++].code - 63
                value = value or ((byte and 0x1f) shl shift)
                shift += 5
            } while (byte >= 0x20)
            lat += if (value and 1 != 0) (value shr 1).inv() else (value shr 1)

            shift = 0
            value = 0
            do {
                if (index >= encoded.length) return result
                byte = encoded[index++].code - 63
                value = value or ((byte and 0x1f) shl shift)
                shift += 5
            } while (byte >= 0x20)
            lon += if (value and 1 != 0) (value shr 1).inv() else (value shr 1)

            result.add(GeoPoint(lat = lat / factor, lon = lon / factor))
        }
        return result
    }
}

@Serializable
internal data class ValhallaResponse(
    val trip: ValhallaTrip? = null,
    val alternates: List<ValhallaAlternate> = emptyList(),
    val error: String? = null,
    val error_code: Int? = null,
    val status_message: String? = null,
)

@Serializable
internal data class ValhallaAlternate(
    val trip: ValhallaTrip? = null,
)

@Serializable
internal data class ValhallaTrip(
    val legs: List<ValhallaLeg> = emptyList(),
    val summary: ValhallaSummary? = null,
)

@Serializable
internal data class ValhallaLeg(
    val shape: String = "",
    val maneuvers: List<ValhallaManeuver> = emptyList(),
    val summary: ValhallaSummary? = null,
)

@Serializable
internal data class ValhallaSummary(
    val length: Double = 0.0,
    val time: Double = 0.0,
)

@Serializable
internal data class ValhallaManeuver(
    val type: Int = 0,
    val length: Double = 0.0,
    val time: Double = 0.0,
    val street_names: List<String> = emptyList(),
    val begin_shape_index: Int = 0,
    val end_shape_index: Int = 0,
    val roundabout_exit_count: Int? = null,
    val sign: ValhallaSign? = null,
)

@Serializable
internal data class ValhallaSign(
    val exit_number_elements: List<ValhallaSignElement> = emptyList(),
    val exit_branch_elements: List<ValhallaSignElement> = emptyList(),
    val exit_toward_elements: List<ValhallaSignElement> = emptyList(),
)

@Serializable
internal data class ValhallaSignElement(
    val text: String = "",
)
