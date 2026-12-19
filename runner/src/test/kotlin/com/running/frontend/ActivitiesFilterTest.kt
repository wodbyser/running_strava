package com.running.frontend

import com.running.analysis.Fixtures
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainSource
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

/** Renders the training list filter against the real template and database, including the trail choice. */
@SpringBootTest(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:activitiesfilter;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "garmin.api-key=",
    ],
)
@AutoConfigureMockMvc
class ActivitiesFilterTest @Autowired constructor(
    private val mvc: MockMvc,
    private val activityRepository: ActivityRepository,
) {
    private val at = ZonedDateTime.parse("2026-10-01T08:00:00Z")

    private fun page(query: String) = mvc.perform(get("/activities$query")).andExpect(status().isOk)
        .andReturn().response.contentAsString

    private fun optionTag(html: String, value: String) =
        Regex("""<option[^>]*\bvalue="$value"[^>]*>[^<]*</option>""").find(html)?.value

    @Test
    fun `the list offers trail as filter choice and trail only shows the manually labelled trail runs`() {
        val trail = Fixtures.run(
            6101, at, 10_000.0, 3600, terrain = Terrain.TRAIL, terrainConfirmed = true,
            terrainSource = TerrainSource.MANUAL, terrainConfidence = TerrainConfidence.HIGH,
        ).copy(name = "Bosloop Rode bos")
        val road = Fixtures.run(
            6102, at.minusDays(1), 10_000.0, 3600, terrain = Terrain.ROAD, terrainConfirmed = true,
            terrainSource = TerrainSource.MANUAL, terrainConfidence = TerrainConfidence.HIGH,
        ).copy(name = "Vlakke duurloop")
        activityRepository.saveAll(listOf(trail, road))

        val all = page("")
        val tag = optionTag(all, "trail")!!
        assertTrue(tag.endsWith(">Trail (1)</option>"), tag)
        assertFalse(tag.contains("selected"), tag)
        assertTrue(all.contains("Bosloop Rode bos"))
        assertTrue(all.contains("Vlakke duurloop"))

        val onlyTrail = page("?kind=trail")
        assertTrue(onlyTrail.contains("Bosloop Rode bos"))
        assertFalse(onlyTrail.contains("Vlakke duurloop"))
        assertTrue(optionTag(onlyTrail, "trail")!!.contains("selected"))
        assertTrue(onlyTrail.contains("1 trainingen gevonden"))
    }
}
