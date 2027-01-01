package com.running.weather

/**
 * Hourly weather at the start of an activity, from an external weather model (Open-Meteo). This is not a
 * measurement at the runner: the app labels it as external weather data, never as a sensor value.
 *
 * [windDirectionDeg] is the meteorological direction the wind comes FROM (0 = north, 90 = east, 180 = south,
 * 270 = west), the same convention as Strava and Open-Meteo. [windSpeedKmh] is in km/h.
 */
data class Weather(
    val temperatureC: Double,
    val apparentTemperatureC: Double? = null,
    val humidityPct: Double? = null,
    val precipitationMm: Double? = null,
    val windSpeedKmh: Double? = null,
    val windDirectionDeg: Double? = null,
    val windGustKmh: Double? = null,
    val condition: WeatherCondition = WeatherCondition.UNKNOWN,
    val source: String = "OPEN_METEO",
)

/** Plain-Dutch condition derived from the WMO weather code Open-Meteo returns. */
enum class WeatherCondition(val label: String) {
    CLEAR("Helder"),
    MAINLY_CLEAR("Overwegend helder"),
    PARTLY_CLOUDY("Half bewolkt"),
    CLOUDY("Bewolkt"),
    FOG("Mist"),
    DRIZZLE("Motregen"),
    FREEZING_DRIZZLE("Bevriezende motregen"),
    RAIN("Regenachtig"),
    FREEZING_RAIN("Bevriezende regen"),
    SNOW("Sneeuw"),
    SHOWERS("Buien"),
    SNOW_SHOWERS("Sneeuwbuien"),
    THUNDERSTORM("Onweer"),
    UNKNOWN("Onbekend"),
    ;

    companion object {
        /** WMO weather interpretation codes as used by Open-Meteo. Unknown or missing codes stay UNKNOWN. */
        fun fromWmo(code: Int?): WeatherCondition = when (code) {
            0 -> CLEAR
            1 -> MAINLY_CLEAR
            2 -> PARTLY_CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            51, 53, 55 -> DRIZZLE
            56, 57 -> FREEZING_DRIZZLE
            61, 63, 65 -> RAIN
            66, 67 -> FREEZING_RAIN
            71, 73, 75, 77 -> SNOW
            80, 81, 82 -> SHOWERS
            85, 86 -> SNOW_SHOWERS
            95, 96, 99 -> THUNDERSTORM
            else -> UNKNOWN
        }
    }
}

/** One hourly weather value at a local wall-clock time; the provider keys its results with this. */
data class HourlyWeather(val localDateTime: java.time.LocalDateTime, val weather: Weather)
