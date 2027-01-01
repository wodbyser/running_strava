package com.running.analysis

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.running.config.GarminProperties
import com.running.garmin.domain.GarminBodyBatterySample
import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.domain.GarminHrvDay
import com.running.garmin.domain.GarminSource
import com.running.garmin.spi.GarminRepository
import com.running.race.ModelScore
import com.running.race.RaceAlgorithm
import com.running.race.RaceGoal
import com.running.race.RaceGoalRepository
import com.running.race.RaceModel
import com.running.race.LoggedPrediction
import com.running.race.PredictionLogRepository
import com.running.race.RaceWindows
import com.running.race.RangeBasis
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.RacePredictor
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

class RaceServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-10-30T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 10, 30)
    private val src = GarminSource("test", null, "test")

    private class GarminStub : GarminRepository by mock(GarminRepository::class.java) {
        var bodyBatterySampleReads = 0
            private set
        override fun findHeartRateZones() = listOf(GarminHeartRateZones("RUNNING", "LT", 50, 170, 120, 140, 155, 170, 183, 190, GarminSource("test", null, "test")))
        override fun findHrv(from: LocalDate, to: LocalDate): List<GarminHrvDay> = emptyList()
        override fun findBodyBatterySamples(fromMs: Long, toMs: Long): List<GarminBodyBatterySample> {
            bodyBatterySampleReads++
            return emptyList()
        }
    }

    private class MemoryGoals : RaceGoalRepository {
        val goals = mutableListOf<RaceGoal>()
        private var next = 1L
        override fun findAll() = goals.sortedBy { it.date }
        override fun save(distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal =
            RaceGoal(next++, distanceMeters, date, targetSeconds, name).also { goals += it }
        override fun update(id: Long, distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal? {
            val i = goals.indexOfFirst { it.id == id }
            if (i < 0) return null
            val updated = goals[i].copy(distanceMeters = distanceMeters, date = date, targetSeconds = targetSeconds, name = name)
            goals[i] = updated
            return updated
        }
        override fun delete(id: Long) { goals.removeIf { it.id == id } }
    }

    private class MemoryLog : PredictionLogRepository {
        val rows = mutableListOf<LoggedPrediction>()
        override fun record(entries: List<LoggedPrediction>) {
            entries.forEach { e -> rows.removeIf { it.date == e.date && it.distanceMeters == e.distanceMeters }; rows += e }
        }
        override fun findAll() = rows.sortedBy { it.date }
    }

    private fun start(daysAgo: Long) = ZonedDateTime.parse("2026-10-30T09:00:00Z").minusDays(daysAgo)
    private fun race(id: Long, daysAgo: Long, meters: Double, seconds: Int, elevation: Float = 0f): Activity =
        Fixtures.run(id, start(daysAgo), meters, seconds, hr = 150.0, workoutType = 1).copy(totalElevationGain = elevation)
    private fun easy(id: Long, daysAgo: Long) = Fixtures.run(id, start(daysAgo), 8000.0, 2800, hr = 140.0)

    private fun tokens(): PhysiologyOverrides {
        val m = mock(PhysiologyOverrides::class.java)
        `when`(m.restingHr()).thenReturn(null)
        return m
    }

    private fun service(
        activities: List<Activity>,
        goals: MemoryGoals = MemoryGoals(),
        streams: Map<Long, ActivityStream> = emptyMap(),
        log: MemoryLog = MemoryLog(),
        revision: DataRevision? = null,
        garmin: GarminStub = GarminStub(),
    ): RaceService {
        val repo = FakeActivityRepository(activities, streams = streams)
        val props = GarminProperties()
        val perf = PerformanceService(repo, garmin, props, clock, dataRevision = revision)
        val recovery = RecoveryService(garmin, tokens(), props, clock, revision)
        val load = LoadService(repo, garmin, perf, recovery, props, clock, dataRevision = revision)
        return RaceService(
            repo, garmin, BestEffortService(repo, revision), perf, load, recovery, goals, log, props, clock,
            dataRevision = revision,
        )
    }

    private val races = listOf(
        race(1, 120, 5000.0, 1200),
        race(2, 90, 10000.0, 2520),
        race(3, 60, 5000.0, 1190),
        race(4, 30, 10000.0, 2480),
    )

    @Test
    fun `the overview predicts from the marked races and lists every race with a walk forward outcome`() {
        val o = service(races + (0 until 20).map { easy(100L + it, 1L + it * 3) }).overview()
        assertEquals(RaceAlgorithm.VERSION, o.algorithmVersion)
        assertEquals(4, o.raceCount)
        val p5 = o.forecasts.first { it.distanceMeters == 5000.0 }.prediction!!
        assertTrue(p5.anchors.size >= 2)
        assertEquals(listOf(1L, 2L, 3L, 4L), o.outcomes.map { it.race.id })
        assertNull(o.outcomes[0].predictedSeconds)
        assertNotNull(o.outcomes[2].predictedSeconds)
        assertFalse(o.accuracy.enough)
        assertEquals(RangeBasis.ANCHOR_SPREAD, o.forecasts.first { it.prediction != null }.rangeBasis)
    }

    @Test
    fun `without any data the overview and the history still render their abstain state`() {
        val s = service(emptyList())
        val o = s.overview()
        assertEquals(0, o.runCount)
        assertTrue(o.forecasts.all { it.prediction == null })
        assertNull(o.focus)
        assertNull(o.plan)
        val h = s.history()
        assertTrue(h.outcomes.isEmpty())
        assertFalse(h.taperSummary.enough)
        val page = RacePageBuilder.build(o)
        assertEquals("Nog geen voorspelling mogelijk", page.hero.headline)
        assertEquals("Nog geen gemarkeerde wedstrijden", HistoryPageBuilder.build(h).headline)
    }

    @Test
    fun `a goal gets a band, a plan with the same total time and the race week check only inside 7 days`() {
        val goals = MemoryGoals().also { it.save(5000.0, today.plusDays(20), 1150, "Kerstloop") }
        val s = service(races, goals)
        val far = s.overview()
        val focus = far.focus!!
        assertEquals(20, focus.daysToGo)
        assertNotNull(focus.feasibility)
        assertEquals(1150.0, far.plan!!.even.sumOf { it.seconds }, 1e-6)
        assertEquals(1150.0, far.plan!!.calm.sumOf { it.seconds }, 1e-6)
        assertNull(far.raceWeek)
        assertEquals(20L, far.raceWeekHiddenDays)

        goals.save(5000.0, today.plusDays(3), null, null)
        val near = s.overview()
        assertEquals(3, near.focus!!.daysToGo)
        assertNotNull(near.raceWeek)
        assertNull(near.raceWeekHiddenDays)
    }

    @Test
    fun `the unrounded prediction time is shown on the race page, the plan, the preparation page and the dashboard`() {
        val log = MemoryLog()
        val goals = MemoryGoals().also { it.save(21097.5, today.plusDays(20), null, "Halve marathon") }
        // Frozen rows over the last 40 days, all at the same raw prediction 1:31:12 (not a whole minute).
        (0 until 5).forEach { i ->
            log.rows += LoggedPrediction(today.minusDays(i * 10L), 21097.5, 5472.0, 5000.0, 6000.0, RaceAlgorithm.VERSION, 3, null)
        }
        val o = service(races, goals, log = log).overview()
        val p = o.focus!!.forecast!!.prediction!!
        assertEquals(p.rawSeconds, p.seconds, 1e-9)
        assertEquals(p.rawSeconds, o.plan!!.targetSeconds, 1e-9)
        val shown = RaceFmt.time(p.rawSeconds)
        assertNotEquals(RaceFmt.time(5460.0), shown, "the fixture must not sit on a rounding step")

        val race = RacePageBuilder.build(o)
        assertTrue(race.hero.sub.contains(shown), race.hero.sub)
        assertTrue(race.planLines.first().contains("in $shown"), race.planLines.first())

        val prep = PrepPageBuilder.build(o)
        assertTrue(prep.hero.sub.contains(shown), prep.hero.sub)
        val change = prep.evolution!!.changeText!!
        val first = o.evolution!!.firstSeconds!!
        val last = o.evolution!!.lastSeconds!!
        assertEquals(5472.0, first, 1e-9)
        assertTrue(change.contains("Van 1:31:12"), change)
        assertTrue(change.contains("naar ${RaceFmt.time(last)}"), change)
        assertFalse(change.contains("1:31:00"), change)

        val dash = DashboardPageBuilder.build(
            DashboardInput(
                today = today, now = java.time.LocalTime.NOON, periodLabel = "4 weken", periodDescription = "4 weken",
                range = DateRange.ALL, runs = emptyList(), todayPage = null, advice = null, snapshot = null, week = null,
                weekOpenUrl = "/week", weekPrevUrl = null, weekNextUrl = null, fitness = null, trendDays = 28,
                monthly = emptyList(), lastRun = null, lastRunZones = emptyList(), goal = o.focus!!.goal,
                predictions = log.rows.filter { it.distanceMeters == 21097.5 }, lastSync = null, painRecent = emptyList(),
                garminTodayMissing = false, syncPossible = true, periodQuery = "?period=4w",
            ),
        )
        assertEquals(shown, dash.tiles.single { it.key == "wedstrijd" }.word)
    }

    @Test
    fun `a goal on the date of a marked race of about the same distance finds that race afterwards`() {
        val goals = MemoryGoals().also { it.save(5000.0, today.minusDays(60), 1200, null) }
        val o = service(races, goals).overview()
        val g = o.goals.single()
        assertTrue(g.past)
        assertEquals(3L, g.matchedRace!!.id)
        assertNull(g.forecast)
    }

    @Test
    fun `trail races are listed and never an anchor`() {
        val trail = race(9, 10, 21000.0, 7800, elevation = 700f)
        val o = service(races + trail).overview()
        assertTrue(o.outcomes.single { it.race.id == 9L }.trail)
        assertTrue(o.anchors.none { it.activityId == 9L })
        assertNull(o.outcomes.single { it.race.id == 9L }.errorPct)
    }

    @Test
    fun `a later race changes no earlier outcome in the history`() {
        val before = service(races).history().outcomes
        val after = service(races + race(8, 3, 5000.0, 1100)).history().outcomes
        before.forEach { b -> assertEquals(b.predictedSeconds, after.single { it.race.id == b.race.id }.predictedSeconds) }
        assertEquals(5, after.size)
    }

    @Test
    fun `a warm history request reuses the cached per-day recovery reports`() {
        val revision = DataRevision()
        val garmin = GarminStub()
        val s = service(races + easy(50, 61), revision = revision, garmin = garmin)
        val first = s.history()
        val readsAfterFirst = garmin.bodyBatterySampleReads
        assertTrue(readsAfterFirst > 0, "the first request computes the recovery reports")

        val second = s.history()
        assertEquals(readsAfterFirst, garmin.bodyBatterySampleReads, "the second request reuses the cached recovery reports")
        assertEquals(first.outcomes.map { it.predictedSeconds }, second.outcomes.map { it.predictedSeconds })
    }

    @Test
    fun `the race recap recovery line agrees in number with one deviating value`() {
        assertEquals("1 van 4 herstelwaarden wijkt af van je norm (HRV)", recoveryMorningSummary(1, 4, listOf("HRV")))
        assertEquals(
            "2 van 4 herstelwaarden wijken af van je norm (HRV, Rusthartslag)",
            recoveryMorningSummary(2, 4, listOf("HRV", "Rusthartslag")),
        )
    }

    @Test
    fun `the history explains each race with factors, never as a cause`() {
        val h = service(races + easy(50, 61)).history()
        val post = h.postRaces.first { it.race.id == 3L }
        assertNotNull(post.diffPct)
        assertTrue(post.factors.any { it.key == "elevation" })
        assertTrue(post.factors.any { it.key == "warmup" })
        assertTrue(com.running.race.PostRaceAnalysis.NOTE.startsWith("Verband, geen oorzaak"))
    }

    @Test
    fun `the window settings are clamped and the defaults are the design values`() {
        val w = RaceWindowSettings.from(mapOf("anchor" to "5", "chart" to "9999", "taper14" to "3", "taper7" to "10"))
        assertEquals(30, w.anchorDays)
        assertEquals(156, w.chartWeeks)
        assertEquals(10, w.taperLongDays)
        assertEquals(RaceWindows.DEFAULT, RaceWindowSettings.from(emptyMap()))
        assertTrue(RaceWindowSettings.changed(RaceWindows.DEFAULT).isEmpty())
        assertEquals(mapOf("anchor" to 60), RaceWindowSettings.changed(RaceWindows(anchorDays = 60)))
    }

    @Test
    fun `typed times parse as minutes and seconds or hours, minutes and seconds`() {
        assertEquals(1140, RaceFmt.parseTime("19:00"))
        assertEquals(6300, RaceFmt.parseTime("1:45:00"))
        assertEquals(1200, RaceFmt.parseTime("20"))
        assertNull(RaceFmt.parseTime("abc"))
        assertNull(RaceFmt.parseTime("19:"))
        assertNull(RaceFmt.parseTime("0:10"))
        assertNull(RaceFmt.parseTime(""))
    }

    @Test
    fun `out-of-range time fields and oversized numbers are rejected`() {
        assertNull(RaceFmt.parseTime("0:60"))
        assertNull(RaceFmt.parseTime("4:75"))
        assertNull(RaceFmt.parseTime("1:99:99"))
        assertNull(RaceFmt.parseTime("1:60:00"))
        assertNull(RaceFmt.parseTime("99999999999999999999"))
        assertEquals(43200, RaceFmt.parseTime("12:00:00"))
        assertNull(RaceFmt.parseTime("12:00:01"))
    }

    @Test
    fun `typed paces parse and out-of-range fields or huge numbers are rejected`() {
        assertEquals(270.0, RaceFmt.parsePaceKm("4:30"))
        assertEquals(120.0, RaceFmt.parsePaceKm("2:00"))
        assertEquals(900.0, RaceFmt.parsePaceKm("15:00"))
        assertNull(RaceFmt.parsePaceKm("4:75"))
        assertNull(RaceFmt.parsePaceKm("5:60"))
        assertNull(RaceFmt.parsePaceKm("15:01"))
        assertNull(RaceFmt.parsePaceKm("1:59"))
        assertNull(RaceFmt.parsePaceKm("99999999999999999999:30"))
        assertNull(RaceFmt.parsePaceKm(""))
    }

    @Test
    fun `no page text has a verdict word`() {
        val goals = MemoryGoals().also { it.save(5000.0, today.plusDays(3), 1150, null) }
        val o = service(races, goals).overview()
        val page = RacePageBuilder.build(o)
        val text = (listOf(page.hero.headline, page.hero.sub) + page.hero.lines + page.fitness.parts.map { it.detail + it.title } + page.planLines +
            (page.weekCheck?.lines.orEmpty())).joinToString(" ").lowercase()
        listOf("haalbaar", "veilig", "klaar voor", "je loopt ").forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun `the race page calls the recency weight a time constant, not a half-life`() {
        val o = service(races).overview()
        val recencyModel = RaceModel(weighting = RacePredictor.Weighting.RECENCY)
        val recencyChoice = o.modelChoice.copy(
            model = recencyModel,
            races = 12,
            recencyFixed = ModelScore(12, 4.0, 3.0),
            plainFixed = ModelScore(12, 5.0, 4.0),
            personalEnough = false,
        )
        val page = RacePageBuilder.build(o.copy(modelChoice = recencyChoice, model = recencyModel))
        val line = page.modelLines.single { it.startsWith("Model: recentere ankers") }
        assertFalse(line.contains("halfwaardetijd"), line)
        assertTrue(line.contains("tijdconstante 42 dagen"), line)
        assertTrue(line.contains("ongeveer 37 %"), line)
    }

    @Test
    fun `the preparation page has no verdict word either`() {
        val goals = MemoryGoals().also { it.save(5000.0, today.plusDays(3), 1150, null) }
        val page = PrepPageBuilder.build(service(races, goals).overview())
        val text = (listOf(page.hero.headline, page.hero.sub) + page.hero.lines + page.tiles.flatMap { listOf(it.label, it.value, it.sub) } +
            page.evolution?.lines.orEmpty() + page.honesty + page.raceLead + page.recoveryNote).joinToString(" ").lowercase()
        listOf("haalbaar", "veilig", "klaar voor", "je loopt ").forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun `the preparation page follows the chosen goal, including one that is not the nearest`() {
        val goals = MemoryGoals()
        goals.save(5000.0, today.plusDays(40), 1150, "Doel A")
        goals.save(10000.0, today.plusDays(90), 2400, "Doel B")
        val s = service(races, goals)
        assertEquals(1L, s.overview().focus!!.goal.id)
        val o = s.overview(focusGoalId = 2L)
        assertEquals(2L, o.focus!!.goal.id)
        assertNotNull(o.evolution)
        assertEquals(10_000.0, o.evolution!!.distanceMeters, 1e-9)
        val page = PrepPageBuilder.build(o)
        assertEquals(2L, page.selectedId)
        assertTrue(page.hasGoal)
        assertNotNull(page.evolution)
        assertTrue(page.goals.single { it.id == 2L }.selected)
    }

    @Test
    fun `logging has counts only, no times, names or goals`() {
        val logger = LoggerFactory.getLogger(RaceService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        logger.addAppender(appender)
        val old = logger.level
        logger.level = Level.DEBUG
        try {
            val goals = MemoryGoals().also { it.save(5000.0, today.plusDays(20), 1150, "Kerstloop geheim") }
            val s = service(races, goals)
            s.overview()
            s.history()
        } finally {
            logger.detachAppender(appender)
            logger.level = old
        }
        val text = appender.list.joinToString("\n") { it.formattedMessage }
        assertTrue(text.contains(RaceAlgorithm.VERSION))
        listOf("run 1", "Kerstloop", "1150", "1200", "2520").forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun `the default overview freezes today's predictions, custom periods do not, and a later race is compared with the frozen row`() {
        val log = MemoryLog()
        val s = service(races, log = log)
        s.overview(RaceWindows.DEFAULT.copy(anchorDays = 90))
        assertTrue(log.rows.isEmpty())
        val o = s.overview()
        assertTrue(log.rows.isNotEmpty())
        assertTrue(log.rows.all { it.date == today && it.algorithmVersion == RaceAlgorithm.VERSION })
        val p5 = o.forecasts.first { it.distanceMeters == 5000.0 }.prediction!!
        assertEquals(p5.rawSeconds, log.rows.first { it.distanceMeters == 5000.0 }.seconds, 1e-9)
        assertEquals(0, o.loggedSummary.n)
        assertEquals(today, o.loggedSummary.firstLogDate)

        // a frozen row from 3 days before an older race (that race is 30 days ago)
        log.rows += LoggedPrediction(today.minusDays(33), 10000.0, 2600.0, 2500.0, 2700.0, "race-v2", 3, null)
        val h = s.history()
        val row = h.logged.single()
        assertEquals(4L, row.race.id)
        assertEquals(3L, row.daysBefore)
        assertEquals((2480 - 2600.0) / 2600.0 * 100, row.errorPct, 1e-9)
        assertEquals(false, row.withinRange)
        assertEquals(1, h.loggedSummary.n)
    }

    @Test
    fun `recordToday writes the same rows as the default overview`() {
        val a = MemoryLog().also { service(races, log = it).recordToday() }
        val b = MemoryLog().also { service(races, log = it).overview() }
        assertEquals(b.rows.map { it.distanceMeters to it.seconds }, a.rows.map { it.distanceMeters to it.seconds })
        assertEquals(b.rows.map { it.lowSeconds to it.highSeconds }, a.rows.map { it.lowSeconds to it.highSeconds })
    }
}
