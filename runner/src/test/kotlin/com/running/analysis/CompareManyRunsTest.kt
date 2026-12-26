package com.running.analysis

import com.running.strava.domain.Lap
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

    @Test
    fun `the picker offers a minimum distance filter backed by each run's distance`() {
        val short = Fixtures.run(601, at(20), 5000.0, 1800, 150.0, maxHr = 190.0)
        val long = Fixtures.run(602, at(21), 21000.0, 7200, 150.0, maxHr = 190.0)
        activityRepository.saveAll(listOf(short, long))

        val html = mvc.perform(get("/compare-runs?ids=601,602")).andExpect(status().isOk).andReturn().response.contentAsString

        assertTrue(html.contains("data-pick-filter=\"minKm\""), "minimum distance filter")
        assertTrue(html.contains("id=\"pick-min-km\""), "labelled distance input")
        assertTrue(html.contains("data-km=\"5.0\""), "distance of the short run")
        assertTrue(html.contains("data-km=\"21.0\""), "distance of the long run")
    }

    private fun lap(runId: Long, index: Int, meters: Double, pace: Int, hr: Int, start: ZonedDateTime) = Lap(
        id = runId * 100 + index, name = "Lap $index", elapsedTime = Math.round(meters / 1000.0 * pace).toInt(),
        movingTime = Math.round(meters / 1000.0 * pace).toInt(), startDate = start.plusMinutes(index.toLong() * 5),
        startIndex = 0, endIndex = 0, distance = meters.toFloat(), averageSpeed = (1000.0 / pace).toFloat(), maxSpeed = 0f,
        averageHeartrate = hr.toFloat(), maxHeartrate = (hr + 8).toFloat(), averageCadence = 84f,
        lapIndex = index, split = index + 1,
    )

    /** 2 km warm-up, [reps] x 800 m at [pace] with a 200 m jog, 1 km cool-down. */
    private fun seedIntervalRun(id: Long, start: ZonedDateTime, reps: Int, pace: Int) {
        var i = 0
        val laps = listOf(lap(id, ++i, 1000.0, 345, 135, start), lap(id, ++i, 1000.0, 345, 140, start)) +
            (1..reps).flatMap { listOf(lap(id, ++i, 800.0, pace, 172, start), lap(id, ++i, 200.0, 450, 150, start)) } +
            listOf(lap(id, ++i, 1000.0, 355, 150, start))
        activityRepository.save(
            Fixtures.run(id, start, laps.sumOf { it.distance.toDouble() }, laps.sumOf { it.movingTime }, hr = 160.0, maxHr = 192.0),
        )
        activityRepository.saveLaps(id, laps)
    }

    @Test
    fun `interval runs with the same rep size are compared rep by rep`() {
        seedIntervalRun(501, at(1), reps = 5, pace = 225)
        seedIntervalRun(502, at(8), reps = 4, pace = 240)

        val html = mvc.perform(get("/compare-runs?ids=501,502")).andExpect(status().isOk).andReturn().response.contentAsString

        assertFalse(html.contains("\${"), "no unresolved placeholders")
        assertTrue(html.contains("Rep voor rep"), "the rep-by-rep block")
        assertTrue(html.contains("id=\"cRepPace-0\""), "pace chart per rep")
        assertTrue(html.contains("Rep 5"), "the fifth rep exists for the run that did five")
        assertTrue(html.contains("alleen deze run had deze rep"), "a rep only one run did has no winner")
        assertTrue(html.contains("Toon rep voor rep als tabel"), "table folded away")
    }

    @Test
    fun `runs without a shared rep size get a clear note instead of a rep comparison`() {
        seedIntervalRun(511, at(15), reps = 5, pace = 225)
        activityRepository.save(Fixtures.run(512, at(16), 10000.0, 3300, 150.0, maxHr = 190.0))

        val html = mvc.perform(get("/compare-runs?ids=511,512")).andExpect(status().isOk).andReturn().response.contentAsString

        assertFalse(html.contains("id=\"cRepPace-0\""), "no rep chart")
        assertFalse(html.contains("\${"), "no unresolved placeholders")
    }
}
