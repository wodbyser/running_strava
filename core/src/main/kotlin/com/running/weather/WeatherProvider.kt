package com.running.weather

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Port for historical hourly weather at a location. The implementation lives in `runner` (Open-Meteo);
 * `core` stays Spring-free and can be tested with a fake.
 *
 * Times are local wall-clock times at the requested coordinates, because that is how Open-Meteo returns hourly
 * values with `timezone=auto` and how activity start times are compared to them.
 */
interface WeatherProvider {
    /** Hourly weather for local dates [from]..[to] (inclusive), keyed by local hour. Missing values are omitted. */
    fun range(latitude: Double, longitude: Double, from: LocalDate, to: LocalDate): Map<LocalDateTime, Weather>

    /** Weather for the hour of [localDateTime] (hours are truncated to the hour). */
    fun at(latitude: Double, longitude: Double, localDateTime: LocalDateTime): Weather? {
        val hour = localDateTime.truncatedTo(ChronoUnit.HOURS)
        return range(latitude, longitude, hour.toLocalDate(), hour.toLocalDate())[hour]
    }
}
