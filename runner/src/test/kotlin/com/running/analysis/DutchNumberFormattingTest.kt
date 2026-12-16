package com.running.analysis

import com.running.plan.PlanDay
import com.running.plan.PlanMath
import com.running.plan.PlanStatus
import com.running.plan.PlanWeekReport
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.plan.UsualBuildUp
import com.running.strava.analysis.Format
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Representative user-facing numbers through the page text helpers: Dutch separators, rounding, signs and missing. */
class DutchNumberFormattingTest {

    @Test
    fun `percentages, efficiency and pace use the Dutch comma and a space`() {
        assertEquals("+3,2 %", PerformanceText.pct(3.24))
        assertEquals("-3,2 %", PerformanceText.pct(-3.24))
        assertEquals("27,30 m", PerformanceText.efMetres(0.455))
        assertEquals("5:00 /km", PerformanceText.pace(1000.0 / 300))
        assertEquals("1.234,6", PerformanceText.f(1234.56, 1))
    }

    @Test
    fun `missing values stay missing instead of turning into zero`() {
        assertEquals("geen meting", PerformanceText.nv(null))
        assertEquals("geen meting", PerformanceText.nv("-"))
        assertEquals("-", PerformanceText.pace(null))
        assertEquals("-", PerformanceText.efMetres(null))
        assertEquals("-", RaceFmt.time(null))
        assertEquals("-", RaceFmt.pct(null))
    }

    @Test
    fun `race text rounds, keeps signs and writes whole numbers with Dutch thousands`() {
        assertEquals("1.234,6", RaceFmt.d1(1234.56))
        assertEquals("0,0", RaceFmt.d1(-0.04))
        assertEquals("+3,3 %", RaceFmt.pct(3.26))
        assertEquals("15,0 km", RaceFmt.km(15000.0))
        assertEquals("1:02:03", RaceFmt.time(3723.0))
        assertEquals("4:10", RaceFmt.pace(250.0))
        assertEquals("1 dag", RaceFmt.days(1))
        assertEquals("3 dagen", RaceFmt.days(3))
        assertEquals("1.234", Format.integer(1234))
    }

    @Test
    fun `plan text shows grouped kilometres and loads through the builder`() {
        val start = LocalDate.of(2026, 11, 30)
        val monday = PlanDay(
            date = start,
            plan = PlannedSession(1, start, PlannedKind.EASY, 1234.5, null),
            estimate = 1234.4,
            sessions = emptyList(),
            status = PlanStatus.PLANNED,
        )
        val report = PlanWeekReport(
            weekStart = start,
            weekEnd = start.plusDays(6),
            today = LocalDate.of(2026, 11, 25),
            days = (0L..6L).map { offset ->
                if (offset == 0L) monday else PlanDay(start.plusDays(offset), null, null, emptyList(), PlanStatus.NO_PLAN)
            }.let { days -> days.map { day -> day.copy() } },
            totals = PlanMath.totals(listOf(monday)),
            history = emptyList(),
            usual = UsualBuildUp(4, 300.0, 42.0),
            rates = emptyMap(),
        )

        val view = PlanPageBuilder.build(report)

        assertEquals("1.234,5 km", view.tiles[0].value)
        assertEquals("1.234", view.tiles[2].value)
        assertEquals(true, view.hero.lines.any { it.contains("1.234,5 km") && it.contains("samen") }, view.hero.lines.toString())
        assertEquals(true, view.hero.lines.any { it.contains("1.234 punten") }, view.hero.lines.toString())
    }
}
