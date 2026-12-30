package com.running.analysis

import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.ZonedDateTime

/** Renders the terrain review page and its manual actions against the real templates and database. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:terrainpage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
class TerrainControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val activityRepository: ActivityRepository,
) {
    private fun at(date: String) = ZonedDateTime.parse("${date}T08:00:00Z")

    @Test
    fun `review page lists trail-named runs with a reason and manual save survives and is shown`() {
        val plain = Fixtures.run(
            701, at("2026-10-01"), 10000.0, 3000, type = "Run",
            terrain = null, technicality = null, terrainSource = null, terrainConfidence = null,
        ).copy(name = "Kluisbos trail", sportType = "Run")
        val other = Fixtures.run(
            702, at("2026-10-02"), 10000.0, 3000, type = "Run",
            terrain = null, technicality = null, terrainSource = null, terrainConfidence = null,
        ).copy(name = "Duurloop", sportType = "Run")
        activityRepository.saveAll(listOf(plain, other))
        // These are legacy rows that existed before the standard choice: keep them explicitly unknown.
        activityRepository.updateTerrain(701, null, null, null, null, false)
        activityRepository.updateTerrain(702, null, null, null, null, false)

        val html = mvc.perform(get("/terrain")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Kluisbos trail"))
        assertTrue(html.contains("naam bevat &quot;trail&quot;"))
        assertTrue(html.contains("Onbekend terrein"))
        assertTrue(html.contains("Opgeslagen") || html.contains("Review") || html.contains("Terrein"))
        assertFalse(html.contains("\${"))
        // Both tables offer a select-all toggle in the header that drives their bulk form.
        assertTrue(html.contains("data-check-all=\"bulkReviewForm\""))
        assertTrue(html.contains("data-check-all=\"bulkUnknownForm\""))

        // Saving a manual choice goes back to the activity page and honours only an in-app return target.
        val result = mvc.perform(
            post("/terrain/701")
                .param("terrain", "TRAIL").param("technicality", "NON_TECHNICAL")
                .param("action", "save").param("back", "/activity/701"),
        ).andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/activity/701")).andReturn()
        assertTrue(result.flashMap.containsKey("flashMessage"))
        val stored = activityRepository.findById(701)!!
        assertEquals(Terrain.TRAIL, stored.terrain)
        assertEquals(Technicality.NON_TECHNICAL, stored.technicality)
        assertEquals(TerrainSource.MANUAL, stored.terrainSource)
        assertTrue(stored.terrainConfirmed)

        val activityHtml = mvc.perform(get("/activity/701")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(activityHtml.contains("Trail / onverhard"))
        assertTrue(activityHtml.contains("handmatig bevestigd"))

        // An external return target is refused.
        mvc.perform(
            post("/terrain/702")
                .param("terrain", "ROAD").param("technicality", "NON_TECHNICAL")
                .param("action", "save").param("back", "https://example.com/phish"),
        ).andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/terrain"))
    }

    @Test
    fun `a route check without GPS points changes nothing and reports it`() {
        val plain = Fixtures.run(
            703, at("2026-10-03"), 10000.0, 3000, type = "Run",
            terrain = null, technicality = null, terrainSource = null, terrainConfidence = null,
        ).copy(name = "Bosloop", sportType = "Run")
        activityRepository.saveAll(listOf(plain))
        val result = mvc.perform(post("/terrain/703/route"))
            .andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/terrain")).andReturn()
        assertTrue(result.flashMap["flashMessage"].toString().contains("ongeclassificeerd") || result.flashMap["flashMessage"].toString().contains("ongewijzigd"))
        val stored = activityRepository.findById(703)!!
        assertEquals(Terrain.ROAD, stored.terrain)
        assertEquals(TerrainSource.NONE, stored.terrainSource)
        assertEquals(TerrainSource.DEFAULT, com.running.strava.analysis.terrain.TerrainClassifier.resolve(stored).source)
    }
}
