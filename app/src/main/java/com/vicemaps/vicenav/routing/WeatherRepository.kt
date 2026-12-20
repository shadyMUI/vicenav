package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Broad weather family, used to pick the HUD glyph. */
enum class WeatherKind { CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, RAIN, SNOW, STORM }

/**
 * Forecast at the destination for the arrival hour.
 *
 * @property code WMO weather code from Open-Meteo
 */
data class WeatherForecast(
    val temperatureC: Double,
    val code: Int,
    val precipitationProbability: Int?,
    val atEpochSeconds: Long,
) {
    val kind: WeatherKind get() = WeatherCodes.kind(code)
    val description: String get() = L10n.t(WeatherCodes.italian(code))

    /** "14° · Pioggia 70%" (rain chance shown only when 30% or more). */
    val label: String
        get() {
            val rain = precipitationProbability?.takeIf { it >= 30 }?.let { " $it%" }.orEmpty()
            return "${temperatureC.roundToInt()}° · $description$rain"
        }
}

/** WMO weather interpretation codes (as used by Open-Meteo) in Italian. */
object WeatherCodes {
    fun kind(code: Int): WeatherKind = when (code) {
        0, 1 -> WeatherKind.CLEAR
        2 -> WeatherKind.PARTLY_CLOUDY
        3 -> WeatherKind.CLOUDY
        45, 48 -> WeatherKind.FOG
        in 51..67, in 80..82 -> WeatherKind.RAIN
        in 71..77, 85, 86 -> WeatherKind.SNOW
        in 95..99 -> WeatherKind.STORM
        else -> WeatherKind.CLOUDY
    }

    fun italian(code: Int): String = when (code) {
        0 -> "Sereno"
        1 -> "Poco nuvoloso"
        2 -> "Parz. nuvoloso"
        3 -> "Nuvoloso"
        45, 48 -> "Nebbia"
        51, 53, 55, 56, 57 -> "Pioviggine"
        61, 63, 80, 81 -> "Pioggia"
        65, 82 -> "Pioggia forte"
        66, 67 -> "Pioggia gelata"
        71, 73, 75, 77, 85, 86 -> "Neve"
        95 -> "Temporale"
        96, 99 -> "Temporale e grandine"
        else -> "Variabile"
    }
}

/**
 * Hourly forecast at a point from the free Open-Meteo API (no key), picking the hour closest to
 * the expected arrival.
 */
class WeatherRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val endpoint: HttpUrl = "https://api.open-meteo.com/v1/forecast".toHttpUrl(),
) {
    suspend fun forecastAt(location: GeoPoint, arrivalEpochSeconds: Long): WeatherForecast? {
        val body = client.getText(buildUrl(location))
        return withContext(Dispatchers.Default) { pick(body, arrivalEpochSeconds) }
    }

    internal fun buildUrl(location: GeoPoint): HttpUrl = endpoint.newBuilder()
        .addQueryParameter("latitude", String.format(Locale.US, "%.4f", location.lat))
        .addQueryParameter("longitude", String.format(Locale.US, "%.4f", location.lon))
        .addQueryParameter("hourly", "temperature_2m,weather_code,precipitation_probability")
        .addQueryParameter("timeformat", "unixtime")
        .addQueryParameter("forecast_days", "3")
        .build()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        internal fun pick(body: String, arrivalEpochSeconds: Long): WeatherForecast? {
            val hourly = json.decodeFromString<ForecastAnswer>(body).hourly ?: return null
            val index = hourly.time.indices.minByOrNull { abs(hourly.time[it] - arrivalEpochSeconds) } ?: return null
            if (abs(hourly.time[index] - arrivalEpochSeconds) > 2 * 3_600) return null
            return WeatherForecast(
                temperatureC = hourly.temperature.getOrNull(index) ?: return null,
                code = hourly.weatherCode.getOrNull(index) ?: return null,
                precipitationProbability = hourly.precipitationProbability.getOrNull(index),
                atEpochSeconds = hourly.time[index],
            )
        }
    }
}

@Serializable
private data class ForecastAnswer(val hourly: HourlyForecast? = null)

@Serializable
private data class HourlyForecast(
    val time: List<Long> = emptyList(),
    @SerialName("temperature_2m") val temperature: List<Double?> = emptyList(),
    @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
    @SerialName("precipitation_probability") val precipitationProbability: List<Int?> = emptyList(),
)
