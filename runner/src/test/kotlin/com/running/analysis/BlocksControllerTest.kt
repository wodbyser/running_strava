package com.running.analysis

import com.running.garmin.domain.EP_DAILY_SUMMARIES
import com.running.garmin.domain.GarminRestingHrDay
import com.running.garmin.domain.GarminSource
import com.running.garmin.spi.GarminRepository
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/** Renders the real blocks page with an empty database and with two seeded blocks that each lead up to a race. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:blockspage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BlocksControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val activityRepository: ActivityRepository,
    private val blockService: BlockService,
    private val garminRepository: GarminRepository,
) {
    private fun at(date: String) = ZonedDateTime.parse("${date}T08:00:00Z")

    private fun page(url: String) = mvc.perform(get(url)).andExpect(status().isOk).andReturn().response.contentAsString

    @Test
    fun `page explains what to do without training data`() {
        val out = page("/blocks")
        assertTrue(out.contains("Nog geen trainingsdata"))
        assertTrue(out.contains("Blok A") && out.contains("vroeger"))
        assertTrue(out.contains("Vergelijk met nu"))
        assertFalse(out.contains("id=\"conclusie\""))
    }

    @Test
    fun `without a date range the two latest races give the two default blocks`() {
        val runs = (0 until 40).map { Fixtures.run(1000L + it, at("2026-02-01").plusDays(it * 2L), 8000.0 + it * 100, 2700, hr = 145.0, maxHr = 190.0) }
        val races = listOf(
            Fixtures.run(2001, at("2026-04-05"), 10000.0, 2400, hr = 175.0, workoutType = 1, maxHr = 190.0),
            Fixtures.run(2002, at("2026-07-05"), 10000.0, 2300, hr = 176.0, workoutType = 1, maxHr = 190.0),
        )
        activityRepository.saveAll(runs + races)

        val out = page("/blocks")

        val order = listOf("id=\"conclusie\"", "id=\"opbouw\"", "id=\"mix\"", "id=\"herstel\"", "id=\"prestaties\"", "id=\"cijfers\"", "id=\"begrippen\"").map { out.indexOf(it) }
        assertTrue(order.all { it > 0 } && order == order.sorted(), order.toString())
        // The default is 6 weeks before the races, up to the day before
        assertTrue(out.contains("value=\"2026-02-22\"") && out.contains("value=\"2026-04-04\""), out)
        assertTrue(out.contains("value=\"2026-05-24\"") && out.contains("value=\"2026-07-04\""))
        assertTrue(out.contains("id=\"cKm\""))
        assertTrue(out.contains("id=\"cEasyEf\"") && out.contains("id=\"cEasyPace\"") && out.contains("id=\"cEasyHr\"") && out.contains("id=\"cIntervalEf\""), out)
        assertTrue(out.contains("Verband, geen oorzaak"))
        assertTrue(out.contains("Kies als A") && out.contains("Kies als B"))
        assertFalse(out.contains("\${"))
    }

    @Test
    fun `a half-beat resting heart rate difference shows as 46,5 and -0,5, not as two 47s with -1`() {
        val runs = (0 until 40).map { Fixtures.run(1000L + it, at("2026-02-01").plusDays(it * 2L), 8000.0 + it * 100, 2700, hr = 145.0, maxHr = 190.0) }
        val races = listOf(
            Fixtures.run(2001, at("2026-04-05"), 10000.0, 2400, hr = 175.0, workoutType = 1, maxHr = 190.0),
            Fixtures.run(2002, at("2026-07-05"), 10000.0, 2300, hr = 176.0, workoutType = 1, maxHr = 190.0),
        )
        activityRepository.saveAll(runs + races)
        val source = GarminSource(EP_DAILY_SUMMARIES, null, "bpm")
        val aDays = (0L..41L).map { GarminRestingHrDay(LocalDate.of(2026, 2, 22).plusDays(it), 47, 45, 50, source) }
        val bDays = (0L..41L).map { GarminRestingHrDay(LocalDate.of(2026, 5, 24).plusDays(it), if (it < 21) 46 else 47, 44, 50, source) }
        garminRepository.upsertRestingHr(aDays + bDays, Instant.parse("2026-07-05T10:00:00Z"))

        val out = page("/blocks")

        assertTrue(out.contains("46,5 bpm"), out)
        assertTrue(out.contains("-0,5 bpm"), out)
        assertFalse(out.contains("-1 bpm"), out)
    }

    @Test
    fun `a race block always gets the chosen length, also after a custom period`() {
        val runs = (0 until 24).map { Fixtures.run(6000L + it, at("2026-01-01").plusDays(it * 2L), 8000.0, 2700, hr = 145.0, maxHr = 190.0) }
        val race = Fixtures.run(7001, at("2026-04-05"), 10000.0, 2400, hr = 175.0, workoutType = 1, maxHr = 190.0)
        activityRepository.saveAll(runs + listOf(race))

        // 6 weeks is the default: the race block is 22 feb – 4 apr, and every pick shows that length too.
        val six = page("/blocks")
        assertTrue(six.contains("value=\"2026-02-22\"") && six.contains("value=\"2026-04-04\""), six)
        assertTrue(six.contains("22 feb – 4 apr 2026"), six)

        // Only the length changes: the block keeps its last day and only its start moves.
        val four = page("/blocks?fromB=2026-02-22&tillB=2026-04-04&w=true&weeks=4")
        assertTrue(four.contains("value=\"2026-03-08\"") && four.contains("value=\"2026-04-04\""), four)

        // The same length also applies to a period the user typed himself, around its own end date.
        val custom = page("/blocks?fromB=2026-01-01&tillB=2026-04-04&w=true&weeks=4&fromA=2026-05-01&tillA=2026-05-20")
        assertTrue(custom.contains("value=\"2026-03-08\"") && custom.contains("value=\"2026-04-04\""), custom)
        assertTrue(custom.contains("value=\"2026-04-23\"") && custom.contains("value=\"2026-05-20\""), custom)
    }

    @Test
    fun `a block can go up to yesterday, not to today`() {
        val runs = (0 until 20).map { Fixtures.run(8000L + it, at("2026-02-01").plusDays(it.toLong()), 8000.0, 2700, hr = 145.0, maxHr = 190.0) }
        activityRepository.saveAll(runs)
        val today = blockService.today()
        val now = BlockService.upToToday(today, 6)

        // Asking for today is capped at yesterday and says so: a day that is not over is not a training day.
        val capped = page("/blocks?fromA=${now.from}&tillA=$today")
        assertTrue(capped.contains("value=\"${now.till}\""), capped)
        assertTrue(capped.contains("De einddatum is"), capped)

        // The "compare with now" row offers exactly those weeks and marks them when they are one of the blocks.
        assertTrue(capped.contains("nu blok A"), capped)
        assertTrue(capped.contains(now.from.toString()) && capped.contains(now.till.toString()), capped)
    }

    @Test
    fun `the weekly table shows which day each week starts and says where extra days went`() {
        val runs = (0 until 45).map { Fixtures.run(11000L + it, at("2026-03-02").plusDays(it.toLong()), 1000.0, 300, hr = 140.0, maxHr = 190.0) }
        activityRepository.saveAll(runs)

        // A is 45 days (six whole weeks), B is 38 days (five): the chart shows six columns and both start dates per week.
        val out = page("/blocks?fromA=2026-03-02&tillA=2026-04-15&fromB=2026-03-02&tillB=2026-04-08")
        assertTrue(out.contains("A vanaf") && out.contains("B vanaf"), out)
        assertTrue(out.contains("Week 6") && !out.contains("Week 7"), out)
        assertTrue(out.contains("de weekgrafiek toont de eerste 6 hele weken"), out)
        assertTrue(out.contains("De laatste 3 dagen tellen alleen mee in de totalen"), out)
    }

    @Test
    fun `the race that is in use is marked as the current block`() {
        val runs = (0 until 24).map { Fixtures.run(4000L + it, at("2026-02-01").plusDays(it * 2L), 8000.0, 2700, hr = 145.0, maxHr = 190.0) }
        val race = Fixtures.run(5001, at("2026-04-05"), 10000.0, 2400, hr = 175.0, workoutType = 1, maxHr = 190.0)
        activityRepository.saveAll(runs + listOf(race))

        val out = page("/blocks")
        assertTrue(out.contains("in blok B"))
        assertTrue(out.contains("block-tag block-tag--b"))
        assertTrue(out.contains("is-picked"))
        assertTrue(out.contains("class=\"duel-head\""))
    }

    @Test
    fun `an invalid block falls back to the default and says so`() {
        activityRepository.saveAll(listOf(Fixtures.run(3001, at("2026-05-01"), 8000.0, 2400, hr = 145.0, maxHr = 190.0)))
        val out = page("/blocks?fromA=2026-05-10&tillA=2026-05-12&fromB=x&tillB=y")
        assertTrue(out.contains("geen geldige periode"))

        // Only one block given is not an error: the other one simply keeps the default.
        val one = page("/blocks?fromA=2026-05-01&tillA=2026-05-20")
        assertTrue(one.contains("value=\"2026-05-01\"") && one.contains("value=\"2026-05-20\""), one)
        assertFalse(one.contains("geen geldige periode"), one)
    }

    @Test
    fun `the efficiency charts show both blocks, not only block A`() {
        val a = (0 until 14).map { Fixtures.run(20000L + it, at("2024-01-02").plusDays(it * 3L), 8000.0, 2700, hr = 145.0, maxHr = 190.0) }
        val b = (0 until 14).map { Fixtures.run(21000L + it, at("2024-03-02").plusDays(it * 3L), 8000.0, 3000, hr = 145.0, maxHr = 190.0) }
        activityRepository.saveAll(a + b)

        val out = page("/blocks?fromA=2024-01-01&tillA=2024-02-11&fromB=2024-03-01&tillB=2024-04-11")
        val easyA = jsonList(out, "easyEfA")
        val easyB = jsonList(out, "easyEfB")
        assertTrue(easyA.any { it != "null" }, easyA.toString())
        assertTrue(easyB.any { it != "null" }, easyB.toString())
        // The same pace at a slower time is a lower efficiency, so A and B cannot be the same series.
        assertTrue(easyA.first { it != "null" }.toDouble() > easyB.first { it != "null" }.toDouble(), "$easyA against $easyB")
        assertTrue(out.contains("id=\"cEasyEf\"") && out.contains("id=\"cIntervalEf\""), out)
    }

    private fun jsonList(html: String, key: String): List<String> =
        Regex("\"$key\":\\[([^\\]]*)]").find(html)?.groupValues?.get(1)?.split(',')?.map { it.trim() }.orEmpty()

    @Test
    fun `a length outside the allowed range is clamped instead of breaking the page`() {
        activityRepository.saveAll(listOf(Fixtures.run(9001, at("2026-05-01"), 8000.0, 2400, hr = 145.0, maxHr = 190.0)))
        val out = page("/blocks?weeks=abc&fromA=2026-05-01&tillA=2026-05-20")
        assertTrue(out.contains("id=\"conclusie\""), out)
        assertFalse(out.contains("\${"))

        // A length on its own is not an invalid period: it only changes the default blocks.
        val longer = page("/blocks?weeks=8")
        assertTrue(longer.contains("value=\"8\""), longer)
        assertFalse(longer.contains("geen geldige periode"), longer)
    }
}
