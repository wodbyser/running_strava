package com.running.analysis

import com.running.plan.PlanRepository
import com.running.plan.PlannedForm
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.plan.PlannedStep
import com.running.strava.domain.Lap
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Renders the real training-assessment page, so a broken Thymeleaf fragment or a missing model field shows up without
 * a browser. The numbers themselves are tested in `core`; this checks the plan card, the six analysis points and the
 * next-morning card end up on the page.
 */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:ratetraining;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
class RateTrainingControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val activityRepository: ActivityRepository,
    private val plans: PlanRepository,
) {

    private val start = ZonedDateTime.parse("2026-05-05T08:00:00Z")
    private val date: LocalDate = LocalDate.of(2026, 5, 5)

    /** Each test starts without a plan on this day; the H2 database is shared by both tests. */
    @org.junit.jupiter.api.BeforeEach
    fun cleanPlan() {
        plans.delete(date)
    }

    private fun lap(index: Int, meters: Double, pace: Int, hr: Int) = Lap(
        id = index.toLong(), name = "Lap $index", elapsedTime = Math.round(meters / 1000.0 * pace).toInt(),
        movingTime = Math.round(meters / 1000.0 * pace).toInt(), startDate = start.plusMinutes(index.toLong() * 5),
        startIndex = 0, endIndex = 0, distance = meters.toFloat(), averageSpeed = (1000.0 / pace).toFloat(), maxSpeed = 0f,
        averageHeartrate = hr.toFloat(), maxHeartrate = (hr + 8).toFloat(), averageCadence = 84f,
        lapIndex = index, split = index + 1,
    )

    private fun tempoLaps(): List<Lap> = listOf(
        lap(1, 1000.0, 345, 135), lap(2, 1000.0, 345, 140),
        lap(3, 1000.0, 270, 165), lap(4, 1000.0, 270, 168), lap(5, 1000.0, 270, 170),
        lap(6, 1000.0, 268, 172), lap(7, 1000.0, 272, 173),
        lap(8, 1000.0, 350, 150),
    )

    /** 2 km warm-up, 6 x 800 m @ 3:45 with a 90 s jog, 1 km cool-down. */
    private fun intervalLaps(): List<Lap> {
        var i = 0
        return listOf(lap(++i, 1000.0, 345, 135), lap(++i, 1000.0, 345, 140)) +
            (1..6).flatMap { listOf(lap(++i, 800.0, 225, 172), jog(++i)) } +
            listOf(lap(++i, 1000.0, 355, 150))
    }

    private fun jog(index: Int) = lap(index, 200.0, 450, 150)

    private fun seededRun(id: Long, laps: List<Lap> = tempoLaps()): Long {
        val seconds = laps.sumOf { it.movingTime }
        val metres = laps.sumOf { it.distance.toDouble() }
        activityRepository.save(Fixtures.run(id, start, metres, seconds, hr = 160.0, maxHr = 192.0))
        activityRepository.saveLaps(id, laps)
        return id
    }

    @Test
    fun `a planned tempo run shows the plan, the six analyses and no unresolved placeholders`() {
        val id = seededRun(701)
        plans.upsert(date, PlannedKind.TEMPO, 8.0, "5 km tempo", targetPaceSecondsPerKm = 268.0)

        val html = mvc.perform(get("/rate-training/$id")).andExpect(status().isOk).andReturn().response.contentAsString

        assertEquals(1, Regex("""id="h-plan"""").findAll(html).count())
        assertTrue(html.contains("Gepland en gedaan"))
        assertTrue(html.contains("Dicht bij je plan"))
        // Plan 4:28 vs the run's 4:30 tempo block: both paces are on the card, no double units.
        assertTrue(html.contains("4:28"))
        assertTrue(html.contains("4:30"))

        assertTrue(html.contains("id=\"h-analysis\""))
        listOf("Uitvoering", "Intensiteit", "Intervallen", "Vermoeidheid", "Efficiëntie", "Herstel").forEach {
            assertTrue(html.contains(">$it<"), it)
        }
        // No Garmin rows were seeded, so the morning card is left out instead of showing invented numbers.
        assertFalse(html.contains("id=\"h-morning\""))
        assertFalse(html.contains("\${"))
    }

    @Test
    fun `a planned interval session shows its structure and the reps that were found`() {
        val id = seededRun(703, intervalLaps())
        plans.upsert(
            PlannedSession(
                id = 0, date = date, kind = PlannedKind.INTERVAL, distanceKm = null,
                note = "6 x 800", form = PlannedForm.INTERVAL_SHORT,
                steps = listOf(PlannedStep(4, 800.0, 215.0, 235.0, 90), PlannedStep(2, 800.0, 200.0, 210.0, 90)),
            ),
        )

        val html = mvc.perform(get("/rate-training/$id")).andExpect(status().isOk).andReturn().response.contentAsString

        assertTrue(html.contains("Je plan:"))
        assertTrue(html.contains("korte intervallen · 4 × 800 m aan 3:35–3:55/km, pauze 90 s + 2 × 800 m aan 3:20–3:30/km, pauze 90 s"))
        assertTrue(html.contains("Opbouw"))
        assertTrue(html.contains("Per herhaling"))
        assertTrue(html.contains("binnen je tempo"))
        assertTrue(html.contains("te traag"), "the last two reps were planned faster than the 3:45 that was run")
        assertFalse(html.contains("\${"))
    }

    @Test
    fun `the performance analysis links to the training rating of the same run`() {
        val id = seededRun(704)

        val html = mvc.perform(get("/performance/run/$id")).andExpect(status().isOk).andReturn().response.contentAsString

        assertTrue(html.contains("href=\"/rate-training/$id\""))
        assertTrue(html.contains("Beoordeling"))
        assertFalse(html.contains("\${"))
    }

    @Test
    fun `interval sessions show the interval type filter on the comparable runs`() {
        fun longInterval(repMetres: Double, reps: Int): List<Lap> {
            var i = 0
            val laps = mutableListOf(lap(++i, 2000.0, 345, 135), lap(++i, 2000.0, 345, 140))
            repeat(reps) {
                laps += lap(++i, repMetres, if (repMetres == 1000.0) 230 else 180, 172)
                laps += jog(++i)
            }
            laps += lap(++i, 1000.0, 355, 150)
            laps += lap(++i, 1000.0, 355, 150)
            return laps
        }

        val laps706 = longInterval(1000.0, 5).mapIndexed { i, l -> l.copy(id = 706_000L + i) }
        val laps707 = longInterval(800.0, 7).mapIndexed { i, l -> l.copy(id = 707_000L + i) }
        val fiveK = seededRun(706, laps706)
        seededRun(707, laps707)

        val html = mvc.perform(get("/performance/run/$fiveK")).andExpect(status().isOk).andReturn().response.contentAsString

        assertTrue(html.contains("id=\"cmp-interval\""))
        assertTrue(html.contains("Soort interval"))
        assertTrue(html.contains("data-interval=\"1000 m\""))
        assertTrue(html.contains("data-interval=\"800 m\""))
        assertTrue(html.contains("1000 m (1)"))
        assertTrue(html.contains("800 m (1)"))
        assertFalse(html.contains("\${"))
    }

    @Test
    fun `one training has one header with Overzicht, Analyse and Beoordeling`() {
        val id = seededRun(705)

        val html = mvc.perform(get("/activity/$id")).andExpect(status().isOk).andReturn().response.contentAsString

        // Improvement plan 3.2: the three URLs are one page for the user, with one shared header and tab row.
        assertTrue(html.contains("href=\"/activity/$id\""))
        assertTrue(html.contains("href=\"/performance/run/$id\""))
        assertTrue(html.contains("href=\"/rate-training/$id\""))
        assertTrue(html.contains("Alle trainingen"))
        assertFalse(html.contains("\${"))
    }

    @Test
    fun `a ride has only the overview tab`() {
        activityRepository.save(Fixtures.run(706, start, 30000.0, 3600, type = "Ride"))

        val html = mvc.perform(get("/activity/706")).andExpect(status().isOk).andReturn().response.contentAsString

        assertTrue(html.contains("href=\"/activity/706\""))
        assertFalse(html.contains("href=\"/performance/run/706\""))
        assertFalse(html.contains("href=\"/rate-training/706\""))
    }

    @Test
    fun `without a plan the page still explains what the app cannot judge`() {
        val id = seededRun(702)

        val html = mvc.perform(get("/rate-training/$id")).andExpect(status().isOk).andReturn().response.contentAsString

        assertTrue(html.contains("Geen plan voor deze dag"))
        assertTrue(html.contains("Vul je weekplanning in om de uitvoering aan je doel te toetsen."))
        assertTrue(html.contains("id=\"h-analysis\""))
        assertFalse(html.contains("\${"))
    }
}
