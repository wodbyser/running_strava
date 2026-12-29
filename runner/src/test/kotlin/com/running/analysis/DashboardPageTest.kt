package com.running.analysis

import com.running.coach.AdviceKind
import com.running.coach.DaySource
import com.running.coach.WeeklyConfidence
import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlan
import com.running.coach.WeeklyPlanDay
import com.running.coach.WeeklyStats
import com.running.plan.PlanStatus
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.race.RaceGoal
import com.running.strava.analysis.DateRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class DashboardPageTest {
    private val today = LocalDate.of(2026, 12, 27)

    private fun input(
        week: WeeklyPlan? = null,
        goal: RaceGoal? = null,
        predictions: List<com.running.race.LoggedPrediction> = emptyList(),
    ) = DashboardInput(
        today = today, now = LocalTime.NOON, periodLabel = "4 weken", periodDescription = "4 weken",
        range = DateRange.ALL, runs = emptyList(), todayPage = null, advice = null, snapshot = null, week = week,
        weekOpenUrl = "/week", weekPrevUrl = null, weekNextUrl = null, fitness = null, trendDays = 28,
        monthly = emptyList(), lastRun = null, lastRunZones = emptyList(), goal = goal, predictions = predictions,
        lastSync = null, painRecent = emptyList(), garminTodayMissing = false, syncPossible = true, periodQuery = "?period=4w",
    )

    @Test
    fun `week progress keeps the real percentage when more is run than planned`() {
        val monday = LocalDate.of(2026, 12, 21)
        val week = WeeklyPlan(
            startDate = monday, endDate = monday.plusDays(6), today = today, days = 7, mode = WeeklyMode.OPTIMIZE_PLAN,
            dayPlans = emptyList(),
            stats = WeeklyStats(
                runDays = 6, restDays = 1, qualityDays = 2, minutesLow = 300, minutesHigh = 300, kmLow = 65.3, kmHigh = 65.3,
                longRunDate = null, raceDates = emptyList(), plannedKm = 64.0, doneKm = 65.3,
            ),
            confidence = WeeklyConfidence.LOW, warnings = emptyList(), missedDates = emptyList(), changedDates = emptyList(),
        )
        val totals = DashboardPageBuilder.build(input(week = week)).week!!.totals
        assertEquals("65,3 km", totals.done)
        assertEquals("64,0 km", totals.planned)
        assertEquals("0,0 km", totals.remaining)
        assertEquals(102, totals.progressPct)
    }

    @Test
    fun `planned day title closes the distance parenthesis once`() {
        val monday = LocalDate.of(2026, 12, 21)
        fun day(date: LocalDate, km: Double?) = WeeklyPlanDay(
            date = date,
            kind = AdviceKind.INTERVAL,
            advice = null,
            plan = PlannedSession(1, date, PlannedKind.INTERVAL, km, null),
            whatIf = null,
            done = emptyList(),
            planStatus = PlanStatus.PLANNED,
            source = DaySource.TODAY,
            confidence = WeeklyConfidence.LOW,
            changed = false,
            changeNote = null,
        )
        val week = WeeklyPlan(
            startDate = monday, endDate = monday.plusDays(6), today = today, days = 7, mode = WeeklyMode.OPTIMIZE_PLAN,
            dayPlans = listOf(day(monday, 13.0), day(monday.plusDays(1), null)),
            stats = WeeklyStats(
                runDays = 2, restDays = 5, qualityDays = 1, minutesLow = 0, minutesHigh = 0, kmLow = 13.0, kmHigh = 13.0,
                longRunDate = null, raceDates = emptyList(), plannedKm = 13.0, doneKm = 0.0,
            ),
            confidence = WeeklyConfidence.LOW, warnings = emptyList(), missedDates = emptyList(), changedDates = emptyList(),
        )
        val days = DashboardPageBuilder.build(input(week = week)).week!!.days
        val withDistance = days.first().title
        assertEquals("maandag 21 december 2026 · plan: Interval (13,0 km) · advies: Interval", withDistance)
        assertFalse(withDistance.contains("))"))
        assertEquals("dinsdag 22 december 2026 · plan: Interval · advies: Interval", days.last().title)
    }
}
