package com.running.analysis

import com.running.strava.spi.ActivityRepository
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

/** Renders the real blocks page with an empty database and with two seeded blocks that each lead up to a race. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:blockspage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
class BlocksControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val activityRepository: ActivityRepository,
) {
    private fun at(date: String) = ZonedDateTime.parse("${date}T08:00:00Z")

    @Test
    fun `page explains what to do without training data`() {
        val html = mvc.perform(get("/blocks")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Nog geen trainingsdata"))
        assertTrue(html.contains("Blok A (vroeger)"))
        assertFalse(html.contains("id=\"conclusie\""))
    }

    @Test
    fun `without a date range the two latest races give the two default blocks`() {
        val runs = (0 until 40).map { Fixtures.run(1000L + it, at("2026-02-01").plusDays(it * 2L), 8000.0 + it * 100, 2700, hr = 145.0, maxHr = 190.0) }
        val races = listOf(
            Fixtures.run(2001, at("2026-04-05"), 10000.0, 2400, hr = 175.0, workoutType = 1, maxHr = 190.0),
            Fixtures.run(2002, at("2026-07-05"), 10000.0, 2300, hr = 176.0, workoutType = 1, maxHr = 190.0),
        )
        activityRepository.saveAll(runs + races)

        val html = mvc.perform(get("/blocks")).andExpect(status().isOk).andReturn().response.contentAsString

        val order = listOf("id=\"conclusie\"", "id=\"belasting\"", "id=\"herstel\"", "id=\"cijfers\"").map { html.indexOf(it) }
        assertTrue(order.all { it > 0 } && order == order.sorted(), order.toString())
        // 8 weeks before the races, up to the day before
        assertTrue(html.contains("value=\"2026-02-08\"") && html.contains("value=\"2026-04-04\""))
        assertTrue(html.contains("value=\"2026-05-10\"") && html.contains("value=\"2026-07-04\""))
        assertTrue(html.contains("id=\"cKm\""))
        assertTrue(html.contains("Verband, geen oorzaak"))
        assertTrue(html.contains("Als blok A") && html.contains("Als blok B"))
        assertFalse(html.contains("\${"))
    }

    @Test
    fun `an invalid block falls back to the default and says so`() {
        activityRepository.saveAll(listOf(Fixtures.run(3001, at("2026-05-01"), 8000.0, 2400, hr = 145.0, maxHr = 190.0)))
        val html = mvc.perform(get("/blocks?fromA=2026-05-10&tillA=2026-05-12&fromB=x&tillB=y")).andExpect(status().isOk)
            .andReturn().response.contentAsString
        assertTrue(html.contains("geen geldige periode"))
    }
}
