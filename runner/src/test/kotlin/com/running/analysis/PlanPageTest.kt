package com.running.analysis

import com.running.plan.PlanDay
import com.running.plan.PlanMath
import com.running.plan.PlanStatus
import com.running.plan.PlanWeekReport
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.plan.UsualBuildUp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Wording of the weekly plan: the calculations are tested in core, this checks how the app names them. */
class PlanPageTest {

    private val today = LocalDate.of(2026, 11, 25)
    private val weekStart = LocalDate.of(2026, 11, 30)

    private fun plan(day: Long, kind: PlannedKind, km: Double?, estimate: Double?) = PlanDay(
        date = weekStart.plusDays(day),
        plan = PlannedSession(day + 1, weekStart.plusDays(day), kind, km, null),
        estimate = estimate,
        sessions = emptyList(),
        status = PlanStatus.PLANNED,
    )

    private fun report(
        days: List<PlanDay>,
        usual: UsualBuildUp? = UsualBuildUp(4, 300.0, 42.0),
        rest: List<PlanDay> = emptyList(),
    ): PlanWeekReport {
        val all = days + rest
        val filled = (0L..6L).map { offset ->
            all.firstOrNull { it.date == weekStart.plusDays(offset) }
                ?: PlanDay(weekStart.plusDays(offset), null, null, emptyList(), PlanStatus.NO_PLAN)
        }
        return PlanWeekReport(
            weekStart = weekStart,
            weekEnd = weekStart.plusDays(6),
            today = today,
            days = filled,
            totals = PlanMath.totals(filled),
            history = emptyList(),
            usual = usual,
            rates = emptyMap(),
        )
    }

    @Test
    fun `a heavier planned week says so in the headline and compares with the usual week`() {
        val v = PlanPageBuilder.build(
            report(listOf(plan(0, PlannedKind.EASY, 20.0, 180.0), plan(2, PlannedKind.INTERVAL, 14.0, 210.0))),
        )

        assertEquals("Je geplande week is 30 % zwaarder dan je gewone week", v.hero.headline)
        assertEquals("hero-warn", v.hero.css)
        assertTrue(v.hero.lines.any { it == "Gepland: 2 trainingen en 0 rustdagen, samen 34,0 km." })
        assertTrue(v.hero.lines.any { it == "Geschatte belasting: 390 punten, hoger dan 300 in je gewone week." })
        assertEquals("390", v.tiles[2].value)
        assertEquals("voor alle 2 trainingen", v.tiles[2].sub)
    }

    @Test
    fun `a week within ten percent of the usual week is called about equal`() {
        val v = PlanPageBuilder.build(report(listOf(plan(0, PlannedKind.EASY, 20.0, 165.0), plan(2, PlannedKind.EASY, 15.0, 120.0))))

        assertEquals("Je geplande week lijkt op je gewone week", v.hero.headline)
        assertEquals("", v.hero.css)
    }

    @Test
    fun `an unknown estimate is named honestly per training instead of counted`() {
        val v = PlanPageBuilder.build(report(listOf(plan(0, PlannedKind.EASY, 12.0, 108.0), plan(2, PlannedKind.INTERVAL, 10.0, null))))

        assertTrue(v.hero.lines.any { it == "De belasting van 1 van je 2 trainingen is nog niet te schatten." })
        assertEquals("108", v.tiles[2].value)
        assertEquals("voor 1 van de 2 trainingen", v.tiles[2].sub)
    }

    @Test
    fun `without enough earlier weeks the app does not compare at all`() {
        val v = PlanPageBuilder.build(report(listOf(plan(0, PlannedKind.EASY, 10.0, 90.0)), usual = null))

        assertEquals("Je week staat gepland", v.hero.headline)
        assertEquals("hero-na", v.hero.css)
        assertTrue(v.hero.lines.none { it.contains("gewone") })
    }

    @Test
    fun `a rest day alone is a closed rest week and a blank week is not called a failure`() {
        val rest = PlanPageBuilder.build(
            report(
                days = listOf(plan(0, PlannedKind.REST, null, 0.0)),
                usual = null,
                rest = emptyList(),
            ),
        )
        assertEquals("Je week staat gepland", rest.hero.headline)
        assertEquals("0,0 km", rest.tiles[0].value)
        assertEquals("0 trainingen · 1 rustdag", rest.tiles[0].sub)

        val past = PlanWeekReport(
            weekStart = weekStart.minusWeeks(1),
            weekEnd = weekStart.minusDays(1),
            today = weekStart.plusDays(3),
            days = emptyList(),
            totals = PlanMath.totals(emptyList()),
            history = emptyList(),
            usual = null,
            rates = emptyMap(),
        )
        val v = PlanPageBuilder.build(past)
        assertEquals("Je had geen plan voor deze week", v.hero.headline)
        assertTrue(v.hero.lines.isEmpty())
    }

    @Test
    fun `a future week has no done numbers yet`() {
        val v = PlanPageBuilder.build(report(listOf(plan(0, PlannedKind.EASY, 10.0, 90.0)), usual = null))

        assertEquals("geen meting", v.tiles[1].value)
        assertEquals("nog te komen", v.tiles[1].sub)
        assertEquals("geen meting", v.tiles[3].value)
    }
}
