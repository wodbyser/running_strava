package com.running.weather

import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.web.client.RestClient
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

/**
 * Open-Meteo historical/hourly weather adapter (no API key). Runs older than a few days use the archive API
 * (ERA5 reanalysis); recent runs use the forecast API with `start_date`/`end_date`. Both return local hourly
 * values (`timezone=auto`) for temperature, apparent temperature, humidity, precipitation and wind.
 *
 * The free API is used with small, grouped requests from [WeatherBackfillService]; a normal Strava sync asks for
 * one day at the new run's location. Errors propagate and are handled by the caller so weather never breaks a sync.
 * Wind is the model's 10 m wind (`wind_speed_10m`, `wind_direction_10m`, `wind_gusts_10m`), not adjusted to runner
 * height; because 10 m wind is generally stronger than wind at runner height, using it unchanged likely overstates
 * the wind effect on the runner. Temperature is the 2 m air temperature.
 */
class OpenMeteoClient(
    private val restClient: RestClient,
    private val mapper: ObjectMapper,
) : WeatherProvider {

    private val archiveUrl = "https://archive-api.open-meteo.com/v1/archive"
    private val forecastUrl = "https://api.open-meteo.com/v1/forecast"

    private val hourlyFields = listOf(
        "temperature_2m", "apparent_temperature", "relative_humidity_2m", "precipitation", "weather_code",
        "wind_speed_10m", "wind_direction_10m", "wind_gusts_10m",
    ).joinToString(",")

    override fun range(
        latitude: Double,
        longitude: Double,
        from: LocalDate,
        to: LocalDate,
    ): Map<LocalDateTime, Weather> {
        if (to.isBefore(from)) return emptyMap()
        val cutoff = LocalDate.now().minusDays(ARCHIVE_DELAY_DAYS)
        val result = linkedMapOf<LocalDateTime, Weather>()
        if (from.isBefore(cutoff)) {
            result.putAll(fetch(archiveUrl, latitude, longitude, from, minOf(to, cutoff.minusDays(1))))
        }
        if (!to.isBefore(cutoff)) {
            result.putAll(fetch(forecastUrl, latitude, longitude, maxOf(from, cutoff), to))
        }
        return result
    }

    private fun fetch(
        baseUrl: String,
        latitude: Double,
        longitude: Double,
        from: LocalDate,
        to: LocalDate,
    ): Map<LocalDateTime, Weather> {
        if (to.isBefore(from)) return emptyMap()
        val url = buildString {
            append(baseUrl)
            append("?latitude=").append(String.format(Locale.ROOT, "%.4f", latitude))
            append("&longitude=").append(String.format(Locale.ROOT, "%.4f", longitude))
            append("&start_date=").append(from)
            append("&end_date=").append(to)
            append("&hourly=").append(hourlyFields)
            append("&timezone=auto")
        }
        val json = restClient.get().uri(url).retrieve().body(String::class.java) ?: return emptyMap()
        return parse(mapper, json)
    }

    companion object {
        const val ARCHIVE_DELAY_DAYS = 5L

        /** Parses an Open-Meteo response into local-hour weather rows; missing or null values are skipped. */
        internal fun parse(mapper: ObjectMapper, json: String): Map<LocalDateTime, Weather> {
            val root = runCatching { mapper.readValue(json, Map::class.java) }.getOrNull() as? Map<*, *> ?: return emptyMap()
            val hourly = root["hourly"] as? Map<*, *> ?: return emptyMap()
            val times = hourly["time"] as? List<*> ?: return emptyMap()
            fun values(key: String): List<*>? = hourly[key] as? List<*>
            fun num(list: List<*>?, index: Int): Double? = (list?.getOrNull(index) as? Number)?.toDouble()

            val temps = values("temperature_2m")
            val apparent = values("apparent_temperature")
            val humidity = values("relative_humidity_2m")
            val precipitation = values("precipitation")
            val codes = values("weather_code")
            val windSpeed = values("wind_speed_10m")
            val windDirection = values("wind_direction_10m")
            val windGust = values("wind_gusts_10m")
            val out = linkedMapOf<LocalDateTime, Weather>()
            times.forEachIndexed { i, rawTime ->
                val time = (rawTime as? String)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
                    ?: return@forEachIndexed
                val temp = num(temps, i) ?: return@forEachIndexed
                out[time] = Weather(
                    temperatureC = temp,
                    apparentTemperatureC = num(apparent, i),
                    humidityPct = num(humidity, i),
                    precipitationMm = num(precipitation, i),
                    windSpeedKmh = num(windSpeed, i),
                    windDirectionDeg = num(windDirection, i),
                    windGustKmh = num(windGust, i),
                    condition = WeatherCondition.fromWmo(num(codes, i)?.toInt()),
                    source = "OPEN_METEO",
                )
            }
            return out
        }
    }
}
