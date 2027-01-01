package com.running.analysis

import com.running.strava.spi.ActivityRepository
import com.running.weather.Weather
import com.running.weather.WeatherCondition
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.ZonedDateTime

/** Renders the activity page against the real template: fastest kilometer primary, GPS peak secondary. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:activitydetail;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
class ActivityDetailControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val activityRepository: ActivityRepository,
) {
    private val start = ZonedDateTime.parse("2026-10-20T10:00:00Z")

    @Test
    fun `activity page shows fastest kilometer from the stream and the gps peak as secondary`() {
        val run = Fixtures.run(801, start, 6000.0, 1500, hr = 150.0).copy(maxSpeed = 4.0f)
        activityRepository.save(run)
        activityRepository.saveStreams(801, Fixtures.stream(1500 to 4.0)) // 6 km at 4:10/km

        val html = mvc.perform(get("/activity/801")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Snelste kilometer"))
        assertTrue(html.contains("4:10 /km"))
        assertTrue(html.contains("GPS-pieksnelheid (indicatief)"))
        assertFalse(html.contains("Snelste moment (max. snelheid)"))
    }

    @Test
    fun `activity page shows strava-style weather from an external model and the estimated wind effect`() {
        val weather = Weather(
            temperatureC = 3.0, apparentTemperatureC = -7.0, humidityPct = 94.0,
            windSpeedKmh = 32.0, windDirectionDeg = 135.0, windGustKmh = 48.0, condition = WeatherCondition.RAIN,
        )
        val run = Fixtures.run(804, start, 6000.0, 1500, hr = 150.0).copy(
            weather = weather,
            startLatlng = listOf(50.0, 3.0),
            endLatlng = listOf(49.99365, 3.00986), // south-east, straight into the wind from the south-east
        )
        activityRepository.save(run)

        val html = mvc.perform(get("/activity/804")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Weer"), html)
        assertTrue(html.contains("Regenachtig, 3 °C"), html)
        assertTrue(html.contains("Gevoelstemperatuur: -7 °C"), html)
        assertTrue(html.contains("Luchtvochtigheid: 94 %"), html)
        assertTrue(html.contains("Wind: 32,0 km/u vanuit ZO"), html)
        assertTrue(html.contains("extern weermodel"), html)
        assertTrue(html.contains("Open-Meteo"), html)
        assertTrue(html.contains("Tegenwind uit ZO"), html)
        assertTrue(html.contains("Windgecorrigeerd tempo"), html)
    }

    @Test
    fun `activity page shows not available when the stream is missing or shorter than 1 km`() {
        val noStream = Fixtures.run(802, start, 5000.0, 1500, hr = 150.0).copy(maxSpeed = 4.0f)
        activityRepository.save(noStream)
        val html = mvc.perform(get("/activity/802")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Snelste kilometer"))
        assertTrue(html.contains("Niet beschikbaar"))

        val short = Fixtures.run(803, start, 900.0, 225, hr = 150.0)
        activityRepository.save(short)
        activityRepository.saveStreams(803, Fixtures.stream(225 to 4.0)) // 900 m
        val shortHtml = mvc.perform(get("/activity/803")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(shortHtml.contains("Niet beschikbaar"))
    }
}
