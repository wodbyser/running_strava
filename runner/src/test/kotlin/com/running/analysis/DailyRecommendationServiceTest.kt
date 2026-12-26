package com.running.analysis

import com.running.analysis.Fixtures.run
import com.running.coach.AdviceConfidence
import com.running.coach.AdviceKind
import com.running.coach.DailyAdvice
import com.running.config.GarminProperties
import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.domain.GarminHrvDay
import com.running.garmin.domain.GarminRestingHrDay
import com.running.garmin.domain.GarminSleepDay
import com.running.garmin.domain.GarminSource
import com.running.garmin.spi.GarminRepository
import com.running.load.ReadinessLevel
import com.running.load.ReadinessPart
import com.running.load.ReadinessType
import com.running.load.Stance
import com.running.load.TypeReadiness
import com.running.pain.PainEntry
import com.running.pain.PainRepository
import com.running.pain.PainSpot
import com.running.pain.PainTrend
import com.running.pain.PainWhen
import com.running.plan.PlanRepository
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.race.LoggedPrediction
import com.running.race.PredictionLogRepository
import com.running.race.RaceGoal
import com.running.race.RaceGoalRepository
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Integration tests for [DailyRecommendationService]. They use the real load analysis, the real weekly plan, the real
 * pain journal and the real race analysis; [com.running.coach.DailyAdvisor] is never mocked. Only the storage adapters
 * are in memory, exactly like the other service tests.
 */
class DailyRecommendationServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 7)
    private val src = GarminSource("test", null, "test")
    private val zones = listOf(GarminHeartRateZones("RUNNING", "LT", 50, 170, 120, 140, 155, 170, 183, 190, src))

    private class GarminStub(
        val zones: List<GarminHeartRateZones> = emptyList(),
        val hrv: List<GarminHrvDay> = emptyList(),
        val rhr: List<GarminRestingHrDay> = emptyList(),
        val sleep: List<GarminSleepDay> = emptyList(),
    ) : GarminRepository by mock(GarminRepository::class.java) {
        override fun findHeartRateZones() = zones
        override fun findHrv(from: LocalDate, to: LocalDate) = hrv.filter { it.calendarDate in from..to }
        override fun findRestingHr(from: LocalDate, to: LocalDate) = rhr.filter { it.calendarDate in from..to }
        override fun findSleep(from: LocalDate, to: LocalDate) = sleep.filter { it.calendarDate in from..to }
    }

    private class MemoryPlans : PlanRepository {
        val rows = mutableMapOf<LocalDate, PlannedSession>()
        override fun findBetween(from: LocalDate, to: LocalDate) = rows.values.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedBy { it.date }
        override fun upsert(plan: PlannedSession): PlannedSession =
            plan.copy(id = 1).also { rows[it.date] = it }
        override fun delete(date: LocalDate) { rows.remove(date) }
    }

    private class MemoryPain : PainRepository {
        val rows = mutableListOf<PainEntry>()
        private var next = 1L
        override fun findAll() = rows.sortedByDescending { it.date }
        override fun findBetween(from: LocalDate, to: LocalDate) = rows.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }
        override fun save(date: LocalDate, spot: PainSpot, severity: Int, trend: PainTrend?, whenItHurts: PainWhen?, note: String?): PainEntry =
            PainEntry(next++, date, spot, severity, trend, whenItHurts, note).also { rows += it }
        override fun delete(id: Long) { rows.removeIf { it.id == id } }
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

    private class Rig(
        val recommendation: DailyRecommendationService,
        val load: LoadService,
        val race: RaceService,
        val plans: MemoryPlans,
        val pain: MemoryPain,
        val goals: MemoryGoals,
    )

    private fun start(daysAgo: Long) = ZonedDateTime.parse("2026-12-07T09:00:00Z").minusDays(daysAgo)

    private fun run(id: Long, daysAgo: Long, km: Double = 8.0, minutes: Int = 45, hr: Double? = 145.0): Activity =
        Fixtures.run(id, start(daysAgo), km * 1000, minutes * 60, hr = hr, maxHr = hr?.plus(30))

    private fun hrv(days: Int) = (0 until days).map {
        GarminHrvDay(today.minusDays(it.toLong()), 50 + it % 2, 50, null, 40, 45, 60, null, "BALANCED", null, src)
    }

    private fun rhr(days: Int) = (0 until days).map { GarminRestingHrDay(today.minusDays(it.toLong()), 50 + it % 2, null, null, src) }

    private fun sleep(days: Int) = (0 until days).map {
        GarminSleepDay(
            calendarDate = today.minusDays(it.toLong()),
            sleepTimeSeconds = 8 * 3600,
            deepSleepSeconds = null,
            lightSleepSeconds = null,
            remSleepSeconds = null,
            awakeSleepSeconds = null,
            unmeasurableSleepSeconds = null,
            napTimeSeconds = null,
            sleepStartGmtMs = null,
            sleepEndGmtMs = null,
            avgRespiration = null,
            avgSleepStress = null,
            avgHeartRate = null,
            overallScore = null,
            overallQualifier = null,
            garminSleepNeedBaseline = null,
            garminSleepNeedActual = null,
            source = src,
        )
    }

    private fun tokens(): PhysiologyOverrides {
        val m = mock(PhysiologyOverrides::class.java)
        `when`(m.restingHr()).thenReturn(null)
        return m
    }

    private fun rig(
        activities: List<Activity>,
        plans: MemoryPlans = MemoryPlans(),
        pain: MemoryPain = MemoryPain(),
        goals: MemoryGoals = MemoryGoals(),
        garmin: GarminStub = GarminStub(zones, hrv(120), rhr(120), sleep(120)),
    ): Rig {
        val repo: ActivityRepository = FakeActivityRepository(activities)
        val props = GarminProperties()
        val perf = PerformanceService(repo, garmin, props, clock)
        val recovery = RecoveryService(garmin, tokens(), props, clock)
        val load = LoadService(repo, garmin, perf, recovery, props, clock)
        val planService = PlanService(plans, load)
        val painService = PainService(pain, load)
        val race = RaceService(repo, garmin, BestEffortService(repo), perf, load, recovery, goals, MemoryLog(), props, clock)
        return Rig(DailyRecommendationService(load, planService, race, painService), load, race, plans, pain, goals)
    }

    /** A regular runner: a run every two days, the last one yesterday, with one long run a week. */
    private fun history(): List<Activity> = (0 until 40).map { i ->
        val daysAgo = 1L + i * 2
        if (i % 6 == 0) run(i + 1L, daysAgo, km = 18.0, minutes = 90) else run(i + 1L, daysAgo)
    }

    /**
     * History before a break whose last run is [lastRunDaysAgo] days ago. A [heavy] period has a run on each of the
     * fourteen days before the break; a limited one has four runs spread over those two weeks. The two histories differ
     * in the load the existing analysis computes, so they can show whether that load changes the advice.
     */
    private fun beforeBreak(lastRunDaysAgo: Long, heavy: Boolean): List<Activity> {
        val days = if (heavy) {
            (0L until 14L).map { lastRunDaysAgo + it }
        } else {
            listOf(lastRunDaysAgo, lastRunDaysAgo + 5, lastRunDaysAgo + 10, lastRunDaysAgo + 15)
        }
        return days.mapIndexed { i, d -> run(5000L + i, d) }
    }

    /** The load the existing analysis computed over the two weeks ending with the last run before the break. */
    private fun preBreakLoad(snapshot: LoadSnapshot, lastRunDaysAgo: Long): Double = snapshot.sessions
        .filter {
            it.isRun && !it.date.isBefore(today.minusDays(lastRunDaysAgo + 14)) &&
                !it.date.isAfter(today.minusDays(lastRunDaysAgo))
        }
        .sumOf { it.trimp ?: 0.0 }

    private fun plan(kind: PlannedKind, km: Double? = null, date: LocalDate = today) = PlannedSession(1, date, kind, km, null)

    // ------------------------------------------------------------------ ordinary week and the plan

    @Test
    fun `an ordinary week follows the owner's own plan`() {
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.TEMPO, 8.0) }
        val rig = rig(history(), plans)
        val advice = rig.recommendation.advice()
        assertEquals(AdviceKind.TEMPO, advice.kind)
        assertEquals("plan", advice.rule)
        assertEquals(8.0, advice.kmLow!!, 0.001)
        assertEquals(
            AdviceConfidence.NORMAL,
            advice.confidence,
            advice.reasons.joinToString(" | ") { "${it.title}:${it.tone}" } + " /// " + advice.warnings.joinToString(" | "),
        )
        val alt = advice.alternative!!
        assertEquals(com.running.coach.AlternativeKind.EASY, alt.kind)
        assertNotNull(alt.minutesLow)
        assertNotNull(alt.kmLow)
        assertEquals("Je eigen planning", advice.reasons.first().title)
    }

    @Test
    fun `poor readiness for a planned quality session becomes plan_aangepast`() {
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.TEMPO, 10.0) }
        val rig = rig(history(), plans)
        val base = rig.load.snapshot()
        val against = listOf(ReadinessPart("hard", "Laatste harde training", Stance.AGAINST, "nog maar 1 dag geleden"))
        val readiness = base.overview.readiness!!.copy(
            types = base.overview.readiness.types.map {
                if (it.type == ReadinessType.TEMPO) it.copy(level = ReadinessLevel.MANY, parts = against) else it
            },
            deviating = 0,
            strongNames = emptyList(),
        )
        val advice = rig.recommendation.advice(base.copy(overview = base.overview.copy(readiness = readiness)))
        assertEquals(AdviceKind.RECOVERY, advice.kind)
        assertEquals("plan_aangepast", advice.rule)
        assertTrue(advice.planDiffers)
        assertEquals(AdviceConfidence.CAUTION, advice.confidence)
        assertEquals(com.running.coach.AlternativeKind.REST, advice.alternative!!.kind)
        assertNull(advice.alternative!!.minutesLow)
    }

    // ------------------------------------------------------------------ races

    @Test
    fun `a race early in the week asks for a short easy run`() {
        val goals = MemoryGoals().apply { save(10_000.0, today.plusDays(4), null, "Tien") }
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.INTERVAL, 10.0) }
        val advice = rig(history(), plans, goals = goals).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("wedstrijdweek", advice.rule)
        assertEquals(30 to 40, advice.minutesLow to advice.minutesHigh)
        assertEquals(AdviceConfidence.NORMAL, advice.confidence)
        assertTrue(advice.planDiffers)
        assertEquals(com.running.coach.AlternativeKind.VERY_EASY, advice.alternative!!.kind)
        assertEquals(25 to 35, advice.alternative!!.minutesLow to advice.alternative!!.minutesHigh)
    }

    @Test
    fun `the last two days before a race are rest`() {
        val goals = MemoryGoals().apply { save(10_000.0, today.plusDays(2), null, "Tien") }
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.INTERVAL, 10.0) }
        val advice = rig(history(), plans, goals = goals).recommendation.advice()
        assertEquals(AdviceKind.REST, advice.kind)
        assertEquals("wedstrijdweek_rust", advice.rule)
        assertNull(advice.minutesLow)
        assertNull(advice.alternative)
        assertEquals("Wedstrijd over 2 dagen", advice.reasons.first().title)
    }

    @Test
    fun `a second race in the same week is still a race day`() {
        val goals = MemoryGoals().apply { save(21_097.5, today.plusDays(5), null, "Halve") }
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.RACE, 10.0) }
        val advice = rig(history(), plans, goals = goals).recommendation.advice()
        assertEquals(AdviceKind.RACE, advice.kind)
        assertEquals("wedstrijddag", advice.rule)
        assertEquals(10.0, advice.kmLow!!, 0.001)
        assertNull(advice.alternative)
        assertEquals(AdviceConfidence.NORMAL, advice.confidence)
        assertFalse(advice.planDiffers)
    }

    @Test
    fun `a second race in the same week does not start a second race week`() {
        val goals = MemoryGoals().apply { save(21_097.5, today.plusDays(6), null, "Halve") }
        val plans = MemoryPlans().apply {
            rows[today] = plan(PlannedKind.TEMPO, 10.0)
            rows[today.plusDays(3)] = plan(PlannedKind.RACE, 10.0, today.plusDays(3))
        }
        val advice = rig(history(), plans, goals = goals).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("wedstrijdweek", advice.rule)
        assertEquals(30 to 40, advice.minutesLow to advice.minutesHigh)
        assertTrue(advice.planDiffers)
    }

    @Test
    fun `a race in next week's plan also starts the race week`() {
        val raceDate = today.plusDays(7)
        val plans = MemoryPlans().apply {
            rows[raceDate] = PlannedSession(1, raceDate, PlannedKind.RACE, 10.0, null)
        }
        val advice = rig(history(), plans).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("wedstrijdweek", advice.rule)
        assertEquals(30 to 40, advice.minutesLow to advice.minutesHigh)
    }

    @Test
    fun `the condition verdict is the same one the race page uses`() {
        val goals = MemoryGoals().apply { save(10_000.0, today.plusDays(30), 3_000, "Tien") }
        val rig = rig(history(), plans = MemoryPlans(), goals = goals)
        val advice = rig.recommendation.advice()
        val reason = advice.reasons.firstOrNull { it.title == "Conditietrend" }
        val condition = rig.race.advice().condition
        assertNotNull(reason)
        assertEquals(condition.detail, reason!!.detail)
    }

    // ------------------------------------------------------------------ pain, interruption, history

    @Test
    fun `pain overrules the owner's plan`() {
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.INTERVAL, 10.0) }
        val pain = MemoryPain().apply {
            save(today, PainSpot.KNEE, 8, PainTrend.WORSE, PainWhen.RUNNING, "pijn bij het afzetten")
        }
        val advice = rig(history(), plans, pain).recommendation.advice()
        assertEquals(AdviceKind.REST, advice.kind)
        assertEquals("pijn", advice.rule)
        assertTrue(advice.planDiffers)
        assertNull(advice.alternative)
        assertEquals(AdviceConfidence.CAUTION, advice.confidence)
        assertNull(advice.minutesLow)
    }

    @Test
    fun `a training that is already done closes the day`() {
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.TEMPO, 8.0) }
        val activities = history() + run(999, 0)
        val advice = rig(activities, plans).recommendation.advice()
        assertEquals(AdviceKind.REST, advice.kind)
        assertEquals("training_al_gedaan", advice.rule)
        assertEquals(AdviceConfidence.NORMAL, advice.confidence)
        assertNull(advice.alternative)
    }

    @Test
    fun `without any history the advice is an insufficient build-up`() {
        val advice = rig(emptyList(), garmin = GarminStub()).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("opbouw", advice.rule)
        assertEquals(AdviceConfidence.INSUFFICIENT, advice.confidence)
        assertEquals(20 to 30, advice.minutesLow to advice.minutesHigh)
        assertNotNull(advice.alternative)
        assertNull(advice.alternative!!.minutesLow)
    }

    @Test
    fun `seven days without a run is a short break`() {
        val activities = history().filter { java.time.temporal.ChronoUnit.DAYS.between(it.startDate.toLocalDate(), today) >= 7 }
        val advice = rig(activities).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("na_onderbreking", advice.rule)
        assertTrue(advice.reasons.first().detail.contains("korte onderbreking"))
        assertEquals(AdviceConfidence.CAUTION, advice.confidence)
        assertEquals(com.running.coach.AlternativeKind.VERY_EASY, advice.alternative!!.kind)
        assertEquals(25 to 35, advice.alternative!!.minutesLow to advice.alternative!!.minutesHigh)
    }

    @Test
    fun `three weeks without a run is a longer break with a very easy build-up`() {
        val activities = history().filter { java.time.temporal.ChronoUnit.DAYS.between(it.startDate.toLocalDate(), today) >= 21 }
        val advice = rig(activities).recommendation.advice()
        assertEquals(AdviceKind.RECOVERY, advice.kind)
        assertEquals("na_onderbreking", advice.rule)
        assertEquals(20 to 30, advice.minutesLow to advice.minutesHigh)
        assertTrue(advice.reasons.first().detail.contains("langere onderbreking"))
        assertEquals(com.running.coach.AlternativeKind.REST, advice.alternative!!.kind)
        assertNull(advice.alternative!!.minutesLow)
    }

    @Test
    fun `two easy runs after a long break stay a build-up, not a long run`() {
        val old = history().filter { java.time.temporal.ChronoUnit.DAYS.between(it.startDate.toLocalDate(), today) >= 30 }
        val resumed = listOf(run(1001, 2), run(1002, 1))
        val advice = rig(old + resumed).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("na_onderbreking", advice.rule)
        assertEquals(25 to 40, advice.minutesLow to advice.minutesHigh)
        assertTrue(advice.reasons.first().detail.contains("opbouwen"))
    }

    @Test
    fun `a short break gives the same cautious advice after a heavy or a limited period`() {
        val heavy = rig(beforeBreak(lastRunDaysAgo = 8, heavy = true))
        val limited = rig(beforeBreak(lastRunDaysAgo = 8, heavy = false))
        val heavySnapshot = heavy.load.snapshot()
        val limitedSnapshot = limited.load.snapshot()
        // The existing analysis really sees two different pre-break loads; the advice must not treat them as capacity.
        assertTrue(preBreakLoad(heavySnapshot, 8) > 2 * preBreakLoad(limitedSnapshot, 8))

        val heavyAdvice = heavy.recommendation.advice(heavySnapshot)
        val limitedAdvice = limited.recommendation.advice(limitedSnapshot)
        for (advice in listOf(heavyAdvice, limitedAdvice)) {
            assertEquals(AdviceKind.EASY, advice.kind)
            assertEquals("na_onderbreking", advice.rule)
            assertEquals(25 to 40, advice.minutesLow to advice.minutesHigh)
            assertTrue(advice.reasons.first().detail.contains("korte onderbreking"))
        }
    }

    @Test
    fun `a long break gives the same recovery run after a heavy or a limited period`() {
        val heavy = rig(beforeBreak(lastRunDaysAgo = 23, heavy = true))
        val limited = rig(beforeBreak(lastRunDaysAgo = 23, heavy = false))
        val heavySnapshot = heavy.load.snapshot()
        val limitedSnapshot = limited.load.snapshot()
        assertTrue(preBreakLoad(heavySnapshot, 23) > 2 * preBreakLoad(limitedSnapshot, 23))

        val heavyAdvice = heavy.recommendation.advice(heavySnapshot)
        val limitedAdvice = limited.recommendation.advice(limitedSnapshot)
        for (advice in listOf(heavyAdvice, limitedAdvice)) {
            assertEquals(AdviceKind.RECOVERY, advice.kind)
            assertEquals("na_onderbreking", advice.rule)
            assertEquals(20 to 30, advice.minutesLow to advice.minutesHigh)
            assertTrue(advice.reasons.first().detail.contains("langere onderbreking"))
        }
    }

    @Test
    fun `two easy runs after a short break stay a build-up`() {
        val activities = beforeBreak(lastRunDaysAgo = 9, heavy = true) + listOf(run(6001, 2), run(6002, 1))
        val advice = rig(activities).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("na_onderbreking", advice.rule)
        assertEquals(25 to 40, advice.minutesLow to advice.minutesHigh)
        assertTrue(advice.reasons.first().detail.contains("opbouwen"))
    }

    @Test
    fun `a break without known load before it is still handled as a break`() {
        // The runs before the break have no heart rate, so the analysis knows the dates but no load.
        val activities = (0L until 14L).map { run(7000L + it, 8 + it, hr = null) }
        val rig = rig(activities)
        val snapshot = rig.load.snapshot()
        assertEquals(0.0, preBreakLoad(snapshot, 8))
        val advice = rig.recommendation.advice(snapshot)
        assertEquals(AdviceKind.EASY, advice.kind)
        assertEquals("na_onderbreking", advice.rule)
        assertEquals(25 to 40, advice.minutesLow to advice.minutesHigh)
        assertEquals(AdviceConfidence.CAUTION, advice.confidence)
    }

    @Test
    fun `a break that coincides with pain is handled as pain, not as a normal break`() {
        val activities = history().filter { java.time.temporal.ChronoUnit.DAYS.between(it.startDate.toLocalDate(), today) >= 10 }
        val pain = MemoryPain().apply {
            save(today.minusDays(5), PainSpot.SHIN, 8, PainTrend.SAME, PainWhen.WALKING, null)
        }
        val advice = rig(activities, pain = pain).recommendation.advice()
        assertEquals(AdviceKind.REST, advice.kind)
        assertEquals("pijn", advice.rule)
        assertNull(advice.alternative)
    }

    // ------------------------------------------------------------------ free choice and uncertainty

    @Test
    fun `two hard sessions close together give no quality today`() {
        val rig = rig(history())
        val base = rig.load.snapshot()
        val readiness = base.overview.readiness!!.copy(
            daysSinceHard = 1,
            hardClass = com.running.load.SessionClass.INTERVAL,
            deviating = 0,
            strongNames = emptyList(),
        )
        val advice = rig.recommendation.advice(base.copy(overview = base.overview.copy(readiness = readiness)))
        assertEquals(AdviceKind.EASY, advice.kind)
        assertTrue(advice.rule != "kwaliteit_vrij")
        assertEquals(com.running.coach.AlternativeKind.VERY_EASY, advice.alternative!!.kind)
    }

    @Test
    fun `without Garmin recovery measurements the advice is cautious and says what it misses`() {
        val rig = rig(history(), garmin = GarminStub(zones))
        val advice = rig.recommendation.advice()
        assertEquals(AdviceConfidence.CAUTION, advice.confidence)
        assertTrue(advice.warnings.any { it.contains("Geen recente Garmin-herstelmetingen") })
        assertTrue(advice.reasons.any { it.title == "Herstel" && it.detail.contains("te weinig") })
    }

    @Test
    fun `an activity without distance or duration never produces an invented duration`() {
        val incomplete = listOf(run(1, 1, km = 0.0, minutes = 0, hr = null))
        val advice = rig(incomplete, garmin = GarminStub()).recommendation.advice()
        assertEquals(AdviceKind.EASY, advice.kind)
        assertNull(advice.minutesLow)
        assertNull(advice.kmLow)
        assertNull(advice.durationText)
        assertNull(advice.distanceText)
        assertNotNull(advice.alternative)
        assertNull(advice.alternative!!.minutesLow)
    }

    /**
     * Audit 2026-12-10: `usualRunDaysPerWeek` was the median of every complete week in the 26-week load window. A
     * build-up of six runs a week therefore still read as four, and the weekly plan proposed three or four run days in
     * weeks where the owner ran six (14 and 21 Sep, 16 and 23 Nov). The number now uses the same recent eight weeks as
     * the easy-run average.
     */
    @Test
    fun `the usual run days follow the recent weeks, not an older quiet period`() {
        val older = (9..26).flatMap { w -> listOf(1L, 3L, 5L).map { w * 7L + it } }
        val recent = (1..8).flatMap { w -> (0L..5L).map { w * 7L + it } }
        val activities = (older + recent).mapIndexed { i, daysAgo -> run(i + 1L, daysAgo) }
        val rig = rig(activities)
        val base = rig.recommendation.basis(rig.load.snapshot())
        assertEquals(6.0, base.input.usualRunDaysPerWeek!!, 0.001)
    }

    @Test
    fun `a completed training day says completed and keeps its measured kind, not a rest day`() {
        val plans = MemoryPlans().apply { rows[today] = plan(PlannedKind.LONG, 22.0) }
        val activities = history() + run(999, 0, km = 22.0, minutes = 129)
        val rig = rig(activities, plans)
        val advice = rig.recommendation.advice()
        assertEquals("training_al_gedaan", advice.rule)
        assertTrue(advice.displayKind != AdviceKind.REST)

        val page = DailyAdvicePageBuilder.build(advice)
        assertEquals("Training voltooid", page.kind)
        assertTrue(page.recommended.startsWith(advice.displayKind.label), page.recommended)
        assertTrue(DailyAdvicePageBuilder.promptBlock(advice).contains("Aanbevolen training: ${advice.displayKind.label}"))
    }

    @Test
    fun `the dashboard and the today page use the same advice fields`() {
        val rig = rig(history())
        val advice = rig.recommendation.advice()
        val page = com.running.analysis.DailyAdvicePageBuilder.build(advice)
        assertEquals(advice.kind.label, page.kind)
        assertEquals(advice.durationText, page.duration)
        assertEquals(advice.alternative?.text, page.alternative)
        assertEquals(advice.alternative?.summary, page.alternativeShort)
    }
}
