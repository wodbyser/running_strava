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

/**
 * The comparison page with nine runs or more. It has its own in-memory database, so the seeded runs cannot leak into
 * the empty-page tests of [CompareControllerTest] (JUnit does not promise an order).
 */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:comparemany;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
class CompareManyRunsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val activityRepository: ActivityRepository,
) {

    private fun at(day: Int) = ZonedDateTime.parse("2026-06-%02dT08:00:00Z".format(day))

    @Test
    fun `ten chosen runs switch to the compact ranking-first layout`() {
        val runs = (1..10).map {
            Fixtures.run(300L + it, at(it), 10000.0, 3300 + it * 20, 150.0, maxHr = 190.0)
        }
        activityRepository.saveAll(runs)
        val ids = runs.joinToString(",") { it.id.toString() }

        val html = mvc.perform(get("/compare-runs?ids=$ids")).andExpect(status().isOk).andReturn().response.contentAsString

        assertFalse(html.contains("\${"), "no unresolved placeholders")
        // Above eight runs: a ranking board instead of a pip row per run, the best five per aspect, the rest folded.
        assertTrue(html.contains("Rangschikking"), "ranking first")
        assertTrue(html.contains("board-list"), "ranking board")
        assertTrue(html.contains("Toon de andere 5 runs"), "folded rest of the aspect")
        // One row per run instead of ten columns, and no wide comparison table.
        assertTrue(html.contains("class=\"run-table\""), "transposed table")
        assertTrue(html.contains("Kerncijfers per run"), "the table explains its one-row-per-run shape")
        assertTrue(html.contains("één rij per run"), "one row per run")
        assertFalse(html.contains("cmp-runs-table"), "no twenty-column table")
        assertTrue(html.contains("Alles wissen"), "clear the whole choice in one click")
        // Letters run further than F and every colour has a matching CSS class.
        assertTrue(html.contains(">J<"), "letter for the tenth run")
        assertTrue(html.contains("run-10"), "colour class for the tenth run")
    }

    @Test
    fun `six chosen runs keep the detailed layout`() {
        val runs = (1..6).map {
            Fixtures.run(400L + it, at(it + 10), 10000.0, 3300 + it * 20, 150.0, maxHr = 190.0)
        }
        activityRepository.saveAll(runs)
        val ids = runs.joinToString(",") { it.id.toString() }

        val html = mvc.perform(get("/compare-runs?ids=$ids")).andExpect(status().isOk).andReturn().response.contentAsString

        assertFalse(html.contains("board-list"), "no ranking board for a small choice")
        assertFalse(html.contains("run-table"), "no transposed table for a small choice")
        assertTrue(html.contains("Hoe vaak bij de besten"), "the pip tally stays")
        assertTrue(html.contains("Toon als tabel"), "the detailed table stays folded away")
    }
}
