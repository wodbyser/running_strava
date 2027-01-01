package com.running.weather

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class OpenMeteoClientTest {
    private val mapper = ObjectMapper()

    private val response = """
        {
          "latitude": 50.8,
          "longitude": 3.2,
          "hourly": {
            "time": ["2025-01-05T08:00", "2025-01-05T09:00", "2025-01-05T10:00"],
            "temperature_2m": [2.4, 3.0, null],
            "apparent_temperature": [-7.1, -6.8, null],
            "relative_humidity_2m": [95, 94, null],
            "precipitation": [1.2, 0.8, null],
            "weather_code": [63, 61, null],
            "wind_speed_10m": [31.6, 32.0, null],
            "wind_direction_10m": [138, 135, null],
            "wind_gusts_10m": [48.0, 45.0, null]
          }
        }
    """.trimIndent()

    @Test
    fun `parses hourly weather into local-hour rows and skips missing values`() {
        val parsed = OpenMeteoClient.parse(mapper, response)

        assertEquals(2, parsed.size)
        val first = parsed.getValue(LocalDateTime.parse("2025-01-05T08:00"))
        assertEquals(2.4, first.temperatureC, 0.0)
        assertEquals(-7.1, first.apparentTemperatureC!!, 0.0)
        assertEquals(95.0, first.humidityPct!!, 0.0)
        assertEquals(1.2, first.precipitationMm!!, 0.0)
        assertEquals(31.6, first.windSpeedKmh!!, 0.0)
        assertEquals(138.0, first.windDirectionDeg!!, 0.0)
        assertEquals(48.0, first.windGustKmh!!, 0.0)
        assertEquals(WeatherCondition.RAIN, first.condition)
        assertEquals("OPEN_METEO", first.source)
        assertNull(parsed[LocalDateTime.parse("2025-01-05T10:00")])
    }

    @Test
    fun `tolerates missing fields and malformed responses`() {
        assertEquals(emptyMap<LocalDateTime, Weather>(), OpenMeteoClient.parse(mapper, "{}"))
        assertEquals(emptyMap<LocalDateTime, Weather>(), OpenMeteoClient.parse(mapper, "not json"))

        val minimal = """{"hourly":{"time":["2025-01-05T08:00"],"temperature_2m":[4.0]}}"""
        val one = OpenMeteoClient.parse(mapper, minimal).getValue(LocalDateTime.parse("2025-01-05T08:00"))
        assertEquals(4.0, one.temperatureC, 0.0)
        assertNull(one.windSpeedKmh)
        assertNull(one.windDirectionDeg)
        assertEquals(WeatherCondition.UNKNOWN, one.condition)
    }

    @Test
    fun `an hour without temperature is skipped even when the other fields are present`() {
        val json = """
            {"hourly":{
              "time":["2025-01-05T08:00"],
              "temperature_2m":[null],
              "wind_speed_10m":[20.0],
              "wind_direction_10m":[180]
            }}
        """.trimIndent()
        assertTrue(OpenMeteoClient.parse(mapper, json).isEmpty())
    }
}
