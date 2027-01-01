package com.running.analysis

import com.running.analysis.Fixtures.run
import com.running.coach.AdviceKind
import com.running.coach.DaySource
import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlan
import com.running.coach.WeeklyPlanner
import com.running.coach.WhatIf
import com.running.config.GarminProperties
import com.running.garmin.spi.GarminRepository
import com.running.pain.PainRepository
import com.running.plan.PlanRepository
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.plan.PlannedStep
import com.running.strava.analysis.DateRange
import com.running.race.PredictionLogRepository
import com.running.race.RaceGoalRepository
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Tests for [WeeklyPlanningService]: the wiring from the measured data to the deterministic week. The planning itself is
 * tested in `core` ([com.running.coach.WeeklyPlanner]); here only the assembly and the storage of the owner's own plan
 * and the "kan niet"-markering matter.
 */
class WeeklyPlanningServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 7)
    private val src = com.running.garmin.domain.GarminSource("test", null, "test")

    private class MemoryPlans : PlanRepository {
        val rows = mutableMapOf<LocalDate, PlannedSession>()
        override fun findBetween(from: LocalDate, to: LocalDate) =
            rows.values.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedBy { it.date }

        override fun upsert(plan: PlannedSession): PlannedSession =
            plan.copy(id = 1).also { rows[it.date] = it }

        override fun delete(date: LocalDate) {
            rows.remove(date)
        }
    }

    private class Rig(
        val weekly: WeeklyPlanningService,
        val daily: DailyRecommendationService,
        val ai: AiAnalysisService,
        val plans: MemoryPlans,
    )

    private fun start(daysAgo: Long) = ZonedDateTime.parse("2026-12-07T09:00:00Z").minusDays(daysAgo)

    private fun run(id: Long, daysAgo: Long, km: Double = 8.0, minutes: Int = 45): Activity =
        Fixtures.run(id, start(daysAgo), km * 1000, minutes * 60, hr = 145.0, maxHr = 175.0)

    /** A regular runner: a run every two days, the last one yesterday, with one long run a week. */
    private fun history(): List<Activity> = (0 until 40).map { i ->
        val daysAgo = 1L + i * 2
        if (i % 6 == 0) run(i + 1L, daysAgo, km = 18.0, minutes = 90) else run(i + 1L, daysAgo)
    }

    private fun rig(activities: List<Activity> = history()): Rig {
        val repo: ActivityRepository = FakeActivityRepository(activities)
        val garmin = mock(GarminRepository::class.java)
        val tokens = mock(PhysiologyOverrides::class.java)
        `when`(tokens.restingHr()).thenReturn(null)
        val props = GarminProperties()
        val perf = PerformanceService(repo, garmin, props, clock)
        val recovery = RecoveryService(garmin, tokens, props, clock)
        val load = LoadService(repo, garmin, perf, recovery, props, clock)
        val plans = MemoryPlans()
        val planService = PlanService(plans, load)
        val pain = mock(PainRepository::class.java)
        val race = RaceService(
            repo, garmin, BestEffortService(repo), perf, load, recovery,
            mock(RaceGoalRepository::class.java), mock(PredictionLogRepository::class.java), props, clock,
        )
        val daily = DailyRecommendationService(load, planService, race, PainService(pain, load))
        return Rig(
            WeeklyPlanningService(load, planService, daily),
            daily,
            AiAnalysisService(repo, PeriodComparisonService(repo)),
            plans,
        )
    }

    private fun WeeklyPlan.day(date: LocalDate) = dayPlans.first { it.date == date }

    @Test
    fun `today is exactly the daily advice`() {
        val rig = rig()
        val weekly = rig.weekly.plan(today, WeeklyPlanner.WEEK_DAYS, WeeklyMode.OPTIMIZE_PLAN, null)
        val daily = rig.daily.advice()

        val day = weekly.day(today)
        assertEquals(DaySource.TODAY, day.source)
        assertEquals(daily.kind, day.kind)
        assertEquals(daily.rule, day.advice!!.rule)
        assertEquals(daily.kmLow, day.advice!!.kmLow)
        assertEquals(daily.kmHigh, day.advice!!.kmHigh)
        assertEquals(daily.lead, day.advice!!.lead)
    }

    @Test
    fun `week starts on monday and the length is seven or fourteen days`() {
        val rig = rig()
        // Thursday 10 December belongs to the week of Monday 7 December.
        assertEquals(LocalDate.of(2026, 12, 7), rig.weekly.weekStart(LocalDate.of(2026, 12, 10)))
        assertEquals(LocalDate.of(2026, 12, 7), rig.weekly.weekStart(null))

        val seven = rig.weekly.plan(LocalDate.of(2026, 12, 10), 7, WeeklyMode.OPTIMIZE_PLAN, null)
        assertEquals(LocalDate.of(2026, 12, 7), seven.startDate)
        assertEquals(LocalDate.of(2026, 12, 13), seven.endDate)
        assertEquals(
            (0L..6L).map { LocalDate.of(2026, 12, 7).plusDays(it) },
            seven.dayPlans.map { it.date },
        )

        // Anything that is not fourteen becomes seven; more than fourteen is capped.
        assertEquals(7, rig.weekly.plan(today, 3, WeeklyMode.OPTIMIZE_PLAN, null).dayPlans.size)
        val fourteen = rig.weekly.plan(today, 14, WeeklyMode.OPTIMIZE_PLAN, null)
        assertEquals(14, fourteen.dayPlans.size)
        assertEquals(LocalDate.of(2026, 12, 20), fourteen.endDate)
        assertEquals(14, rig.weekly.plan(today, 99, WeeklyMode.OPTIMIZE_PLAN, null).dayPlans.size)
    }

    @Test
    fun `past day with a run is shown as done, never as rest`() {
        val rig = rig()
        // The week before today: every day is in the past, so only what happened is shown.
        val week = rig.weekly.plan(LocalDate.of(2026, 11, 30), 7, WeeklyMode.OPTIMIZE_PLAN, null)
        val yesterday = week.day(LocalDate.of(2026, 12, 6))

        assertEquals(DaySource.DONE, yesterday.source)
        assertTrue(yesterday.done.isNotEmpty())
        assertNotNull(yesterday.kind)
        assertFalse(yesterday.isRest)
        assertNull(yesterday.advice, "a past day has no advice, only what happened")
        assertTrue(yesterday.doneKm > 0.0)
    }

    /**
     * Regression for the week overview (17 Dec 2026): a past week used to count only the days from today, so the
     * whole week showed 0 trainingen, no distance and 0 rustdagen. The totals and the page now cover the full week.
     */
    @Test
    fun `a fully past week totals its runs and the page shows the whole week`() {
        val rig = rig()
        val week = rig.weekly.plan(LocalDate.of(2026, 11, 30), 7, WeeklyMode.OPTIMIZE_PLAN, null)

        assertEquals(4, week.stats.runDays)
        assertEquals(42.0, week.stats.kmLow!!, 0.001)
        assertEquals(42.0, week.stats.kmHigh!!, 0.001)
        assertEquals(42.0, week.stats.doneKm, 0.001)
        assertEquals(225, week.stats.minutesLow)
        assertEquals(225, week.stats.minutesHigh)
        assertEquals(0, week.stats.daysWithoutEstimate)
        // The unrecorded rest days stay unknown, so the past week is honest about its incomplete data.
        assertEquals(com.running.coach.WeeklyConfidence.LOW, week.confidence)

        val view = WeeklyPageBuilder.build(week)
        val stats = view.stats.associateBy { it.label }
        assertEquals("4", stats.getValue("Trainingen").value)
        assertEquals("42,0 km", stats.getValue("Afstand").value)
        assertEquals("laag", stats.getValue("Zekerheid").value)
        assertEquals("weinig of onvolledige gegevens", stats.getValue("Zekerheid").sub)
        assertTrue(view.heroSub.startsWith("Samen 42,0 km"), view.heroSub)
        assertTrue(view.heroTitle.startsWith("Die week "), view.heroTitle)
        assertTrue(view.heroTitle.contains("4 trainingen"), view.heroTitle)
    }

    @Test
    fun `the owner's own plan is followed and can be switched off`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        val wednesday = LocalDate.of(2026, 12, 9)
        rig.plans.rows[wednesday] = PlannedSession(1, wednesday, PlannedKind.TEMPO, 10.0, null)

        val follow = rig.weekly.plan(monday, 7, WeeklyMode.OPTIMIZE_PLAN, null)
        val plannedDay = follow.day(wednesday)
        assertNotNull(plannedDay.plan)
        assertEquals(AdviceKind.TEMPO, plannedDay.kind)
        assertEquals("plan", plannedDay.advice!!.rule)
        assertTrue(follow.stats.plannedKm >= 10.0)

        val recommend = rig.weekly.plan(monday, 7, WeeklyMode.RECOMMEND, null)
        assertNotNull(recommend.day(wednesday).plan, "the own plan stays visible")
        assertFalse(
            recommend.day(wednesday).advice!!.rule in setOf("plan", "plan_aangepast"),
            "the recommended week ignores a normal plan",
        )
    }

    @Test
    fun `a reps-only plan counts its reps distance in the week stats, page, dashboard and prompt`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        val wednesday = LocalDate.of(2026, 12, 9)
        rig.plans.rows[wednesday] = PlannedSession(
            1, wednesday, PlannedKind.INTERVAL, null, null, form = com.running.plan.PlannedForm.INTERVAL_SHORT,
            steps = listOf(PlannedStep(6, 800.0, 215.0, 235.0, 90)),
        )

        val week = rig.weekly.plan(monday, 7, WeeklyMode.OPTIMIZE_PLAN, null)
        assertEquals(4.8, week.stats.plannedKm, 0.001)

        val view = WeeklyPageBuilder.build(week)
        val stats = view.stats.associateBy { it.label }
        assertEquals("eigen plan: 4,8 km", stats.getValue("Afstand").sub)
        assertTrue(view.days.first { it.dateIso == wednesday.toString() }.planLine!!.contains("4,8 km"))

        val dashboard = DashboardPageBuilder.build(
            DashboardInput(
                today = today,
                now = java.time.LocalTime.NOON,
                periodLabel = "4 weken",
                periodDescription = "4 weken",
                range = DateRange.ALL,
                runs = emptyList(),
                todayPage = null,
                advice = null,
                snapshot = null,
                week = week,
                weekOpenUrl = "/week",
                weekPrevUrl = null,
                weekNextUrl = null,
                fitness = null,
                trendDays = 28,
                monthly = emptyList(),
                lastRun = null,
                lastRunZones = emptyList(),
                goal = null,
                predictions = emptyList(),
                lastSync = null,
                painRecent = emptyList(),
                garminTodayMissing = false,
                syncPossible = true,
                periodQuery = "?period=4w",
            ),
        )
        val totals = dashboard.week!!.totals
        assertEquals("4,8 km", totals.planned)
        assertNull(totals.note)
        assertNotNull(totals.progressPct)
        val day = dashboard.week!!.days.first { it.dateIso == wednesday.toString() }
        assertTrue(day.title.contains("4,8 km"), day.title)

        val prompt = rig.ai.buildWeeklyPlanPrompt(week)
        assertTrue(prompt.contains("Je eigen plan: 4,8 km"), prompt.lines().first { it.contains("Je eigen plan") })
    }

    @Test
    fun `future days on the week page say deze dag and never vandaag`() {
        val rig = rig()
        val saturday = today.plusDays(5)
        rig.plans.rows[saturday] = PlannedSession(1, saturday, PlannedKind.LONG, 20.0, null)

        val week = rig.weekly.plan(today, 7, WeeklyMode.OPTIMIZE_PLAN, null)
        val planned = week.day(saturday)
        assertEquals("plan", planned.advice!!.rule)
        assertTrue(planned.advice!!.reasons.first().detail.contains("deze dag"), planned.advice!!.reasons.first().detail)
        assertFalse(planned.advice!!.reasons.first().detail.contains("vandaag"))

        val generated = week.dayPlans.firstOrNull { it.date.isAfter(today) && it.advice?.rule == "weekplanning" }
        assertNotNull(generated, "a normal week must contain a generated future day")
        assertTrue(generated!!.advice!!.reasons.first().detail.contains("deze dag"), generated.advice!!.reasons.first().detail)
        assertFalse(generated.advice!!.reasons.first().detail.contains("vandaag"))

        val todayAdvice = week.day(today).advice!!
        if (todayAdvice.rule == "plan") {
            assertTrue(todayAdvice.reasons.first().detail.contains("vandaag"))
        }
    }

    @Test
    fun `a kan-niet day is stored as a rest note and shown as unavailable`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        val friday = LocalDate.of(2026, 12, 11)
        rig.plans.rows[friday] = PlannedSession(1, friday, PlannedKind.REST, null, WeeklyPlanner.UNAVAILABLE_NOTE)

        val week = rig.weekly.plan(monday, 7, WeeklyMode.OPTIMIZE_PLAN, null)
        val day = week.day(friday)

        assertEquals(DaySource.UNAVAILABLE, day.source)
        assertEquals(AdviceKind.REST, day.kind)
        assertEquals("niet_beschikbaar", day.advice!!.rule)
        assertFalse(week.stats.raceDates.contains(friday))
    }

    @Test
    fun `what-if changes the scenario day but writes nothing`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        val thursday = LocalDate.of(2026, 12, 10)
        val before = rig.plans.rows.toMap()

        val week = rig.weekly.plan(monday, 7, WeeklyMode.OPTIMIZE_PLAN, WhatIf(thursday, PlannedKind.REST))
        val day = week.day(thursday)

        assertEquals(DaySource.WHAT_IF, day.source)
        assertEquals(AdviceKind.REST, day.kind)
        assertEquals(before, rig.plans.rows, "a what-if is never stored")
    }

    @Test
    fun `the second week is a forecast and says so`() {
        val rig = rig()
        val week = rig.weekly.plan(today, 14, WeeklyMode.OPTIMIZE_PLAN, null)

        assertEquals(com.running.coach.WeeklyConfidence.LOW, week.day(week.endDate).confidence)
        assertTrue(week.warnings.isNotEmpty(), "missing recovery for the days after today is always mentioned")
        assertTrue(week.warnings.any { it.contains("herstel", ignoreCase = true) })
    }

    @Test
    fun `a what-if that the daily check refuses is shown as refused`() {
        // Back after a 39-day break: the daily layer may not accept a hard session, and the page must say why.
        val returning = (0 until 20).map { i -> run(900L + i, 39L + i * 2) }
        val rig = rig(returning)
        val thursday = LocalDate.of(2026, 12, 10)
        val whatIf = WhatIf(thursday, PlannedKind.INTERVAL, 10.0)

        val plan = rig.weekly.plan(today, 7, WeeklyMode.OPTIMIZE_PLAN, whatIf)
        val day = plan.day(thursday)
        assertNotEquals(AdviceKind.INTERVAL, day.kind)

        val card = WeeklyPageBuilder.build(plan, whatIf).days.first { it.dateIso == thursday.toString() }
        assertTrue(card.scenarioNote!!.contains("Gevraagd: interval"))
        assertEquals("Wat-als", card.source)
    }

    @Test
    fun `the AI prompt contains the whole week and never invents numbers`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        val friday = LocalDate.of(2026, 12, 11)
        rig.plans.rows[friday] = PlannedSession(1, friday, PlannedKind.REST, null, WeeklyPlanner.UNAVAILABLE_NOTE)
        val week = rig.weekly.plan(monday, 7, WeeklyMode.OPTIMIZE_PLAN, null)

        val prompt = rig.ai.buildWeeklyPlanPrompt(week)

        assertTrue(prompt.contains("<trainingshistoriek>"))
        assertTrue(prompt.contains("Week van"))
        assertTrue(prompt.contains("Per dag"))
        assertTrue(prompt.contains("Niet beschikbaar"), "the kan-niet day is named as such")
        assertTrue(prompt.contains("Onbekend blijft onbekend"))
        assertTrue(prompt.contains("Harde regels"))
        assertTrue(prompt.contains("[berekend]") && prompt.contains("[gemeten]"))
        assertFalse(prompt.contains("NaN"))
        assertFalse(prompt.contains("null"))
    }

    @Test
    fun `the AI prompt says the week total is a lower bound when a race day has no distance`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        val raceDay = LocalDate.of(2026, 12, 11)
        rig.plans.rows[raceDay] = PlannedSession(1, raceDay, PlannedKind.RACE, null, null)

        val week = rig.weekly.plan(monday, 7, WeeklyMode.RECOMMEND, null)

        assertTrue(week.stats.totalsAreLowerBound)
        val prompt = rig.ai.buildWeeklyPlanPrompt(week)
        assertTrue(prompt.contains("ondergrens"), prompt.take(1200))
    }

    @Test
    fun `a plan just after the period still counts for the race week`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        // A race on Sunday 20 December, outside a seven-day week but inside the race-week look-ahead.
        val raceDay = LocalDate.of(2026, 12, 20)
        rig.plans.rows[raceDay] = PlannedSession(1, raceDay, PlannedKind.RACE, 21.1, null)

        val week = rig.weekly.plan(monday, 7, WeeklyMode.OPTIMIZE_PLAN, null)
        assertEquals(7, week.dayPlans.size)
        assertTrue(week.startDate.dayOfWeek == DayOfWeek.MONDAY)
    }
}
