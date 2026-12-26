package com.running.analysis

import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlanner
import com.running.config.GarminProperties
import com.running.garmin.spi.GarminRepository
import com.running.pain.PainRepository
import com.running.plan.PlanRepository
import com.running.plan.PlanStatus
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.race.PredictionLogRepository
import com.running.race.RaceGoalRepository
import com.running.strava.domain.Activity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** The calendar is a view: its plan, status and advice must equal what /plan, /week and /today say for the same day. */
class CalendarServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 7)

    private class MemoryPlans : PlanRepository {
        val rows = mutableMapOf<LocalDate, PlannedSession>()
        override fun findBetween(from: LocalDate, to: LocalDate) =
            rows.values.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedBy { it.date }

        override fun upsert(plan: PlannedSession): PlannedSession = plan.copy(id = 1).also { rows[it.date] = it }
        override fun delete(date: LocalDate) {
            rows.remove(date)
        }
    }

    private class Rig(
        val calendar: CalendarService,
        val weekly: WeeklyPlanningService,
        val planService: PlanService,
        val daily: DailyRecommendationService,
        val plans: MemoryPlans,
    )

    private fun run(id: Long, daysAgo: Long, km: Double = 8.0): Activity =
        Fixtures.run(id, ZonedDateTime.parse("2026-12-07T09:00:00Z").minusDays(daysAgo), km * 1000, 45 * 60, hr = 145.0, maxHr = 175.0)

    private fun rig(activities: List<Activity> = (0 until 30).map { run(it + 1L, 1L + it * 2) }): Rig {
        val repo = FakeActivityRepository(activities)
        val garmin = mock(GarminRepository::class.java)
        val tokens = mock(PhysiologyOverrides::class.java)
        `when`(tokens.restingHr()).thenReturn(null)
        val props = GarminProperties()
        val perf = PerformanceService(repo, garmin, props, clock)
        val recovery = RecoveryService(garmin, tokens, props, clock)
        val load = LoadService(repo, garmin, perf, recovery, props, clock)
        val plans = MemoryPlans()
        val planService = PlanService(plans, load)
        val race = RaceService(
            repo, garmin, BestEffortService(repo), perf, load, recovery,
            mock(RaceGoalRepository::class.java), mock(PredictionLogRepository::class.java), props, clock,
        )
        val daily = DailyRecommendationService(load, planService, race, PainService(mock(PainRepository::class.java), load))
        val weekly = WeeklyPlanningService(load, planService, daily)
        return Rig(CalendarService(load, planService, weekly, daily, race), weekly, planService, daily, plans)
    }

    @Test
    fun `plan and status of every day equal the plan page for the same week`() {
        val rig = rig()
        val monday = LocalDate.of(2026, 12, 7)
        rig.plans.upsert(PlannedSession(0, LocalDate.of(2026, 12, 3), PlannedKind.EASY, 10.0, null)) // past, ran on a different day pattern
        rig.plans.upsert(PlannedSession(0, LocalDate.of(2026, 12, 4), PlannedKind.REST, null, null))
        rig.plans.upsert(PlannedSession(0, monday.plusDays(2), PlannedKind.INTERVAL, 8.0, null))
        rig.plans.upsert(PlannedSession(0, monday.plusDays(5), PlannedKind.RACE, 21.1, null))

        val cal = rig.calendar.month(YearMonth.of(2026, 12))
        listOf(LocalDate.of(2026, 11, 30), monday).forEach { start ->
            val week = rig.planService.week(start)
            week.days.forEach { d ->
                val c = cal.day(d.date)!!
                assertEquals(d.plan, c.plan, "plan ${d.date}")
                assertEquals(d.status, c.status, "status ${d.date}")
                assertEquals(d.sessions, c.sessions, "runs ${d.date}")
            }
        }
        val weekReport = rig.planService.week(monday)
        val calWeek = cal.weeks.first { it.weekStart == monday }
        assertEquals(weekReport.totals, calWeek.totals)
        assertTrue(cal.day(monday.plusDays(5))!!.isRace)
        assertEquals(PlanStatus.REST_DONE, cal.day(LocalDate.of(2026, 12, 4))!!.status.takeIf { true }.let { it })
    }

    @Test
    fun `advice of today and the coming days equals the week page and the daily advice`() {
        val rig = rig()
        val cal = rig.calendar.month(YearMonth.of(2026, 12))
        val week = rig.weekly.plan(today, WeeklyPlanner.WEEK_DAYS, WeeklyMode.OPTIMIZE_PLAN, null)
        val nextWeek = rig.weekly.plan(today.plusWeeks(1), WeeklyPlanner.WEEK_DAYS, WeeklyMode.OPTIMIZE_PLAN, null)

        (week.dayPlans + nextWeek.dayPlans).forEach { d ->
            val advice = d.advice ?: return@forEach
            val c = cal.day(d.date)!!.recommended!!
            assertEquals(advice.kind, c.kind, "kind ${d.date}")
            assertEquals(advice.kmLow, c.kmLow, "km ${d.date}")
            assertEquals(advice.kmHigh, c.kmHigh, "km ${d.date}")
        }
        assertEquals(rig.daily.advice().kind, cal.day(today)!!.recommended!!.kind)
        assertNull(cal.day(today.minusDays(1))!!.recommended)
    }

    @Test
    fun `a completed training today keeps the measured kind on the calendar, not rest`() {
        val todayRun = Fixtures.run(999, ZonedDateTime.parse("2026-12-07T09:00:00Z"), 22_000.0, 129 * 60, hr = 145.0, maxHr = 175.0)
        val activities = (0 until 30).map { run(it + 1L, 1L + it * 2) } + todayRun
        val rig = rig(activities)
        rig.plans.upsert(PlannedSession(0, today, PlannedKind.LONG, 22.0, null))
        val advice = rig.daily.advice()
        assertEquals("training_al_gedaan", advice.rule)
        assertTrue(advice.displayKind != com.running.coach.AdviceKind.REST)
        val cal = rig.calendar.month(YearMonth.of(2026, 12))
        val rec = cal.day(today)!!.recommended!!
        assertEquals(advice.displayKind, rec.kind)
        assertEquals(PlannedKind.LONG, rec.kind.planned)
        val week = rig.weekly.plan(today, WeeklyPlanner.WEEK_DAYS, WeeklyMode.OPTIMIZE_PLAN, null)
        assertEquals(advice.displayKind, week.dayPlans.first { it.date == today }.kind)
    }

    @Test
    fun `a missed session stays on its date and nothing is moved or stored`() {
        val rig = rig()
        val yesterday = today.minusDays(2) // no run on this date in the fixture history
        rig.plans.upsert(PlannedSession(0, yesterday, PlannedKind.TEMPO, 8.0, null))
        val before = rig.plans.rows.toMap()

        val cal = rig.calendar.month(YearMonth.of(2026, 12))
        assertEquals(PlanStatus.MISSED, cal.day(yesterday)!!.status)
        assertTrue(cal.day(today)!!.plan == null)
        assertTrue(cal.monthDays.filter { it.date != yesterday }.none { it.plan?.kind == PlannedKind.TEMPO })
        assertEquals(before, rig.plans.rows)
    }
}
