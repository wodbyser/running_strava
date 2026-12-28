package com.running.analysis

import com.running.coach.WeeklyConfidence
import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlan
import com.running.coach.WeeklyStats
import com.running.race.RaceGoal
import com.running.strava.analysis.DateRange
import org.junit.jupiter.api.Assertions.assertEquals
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
}
