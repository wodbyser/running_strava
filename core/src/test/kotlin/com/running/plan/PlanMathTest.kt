package com.running.plan

import com.running.load.LoadSession
import com.running.load.SessionClass
import com.running.load.TrimpSource
import com.running.load.WeekLoad
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class PlanMathTest {

    private fun run(
        id: Long,
        date: String,
        cls: SessionClass,
        km: Double,
        trimp: Double?,
    ) = LoadSession(
        id = id,
        date = LocalDate.parse(date),
        name = "run $id",
        sport = "Run",
        isRun = true,
        cls = cls,
        movingSeconds = (km * 300).toInt(),
        distanceMeters = km * 1000,
        elevationGain = 0.0,
        flatEquivalentMeters = km * 1000,
        hardSeconds = null,
        trimp = trimp,
        trimpSource = if (trimp == null) TrimpSource.NONE else TrimpSource.STREAM,
        kilojoules = null,
    )

    private fun week(start: String, load: Double?, km: Double, complete: Boolean = true) = WeekLoad(
        weekStart = LocalDate.parse(start), complete = complete, trimp = load, knownDays = if (complete) 7 else 3,
        km = km, seconds = 0, flatKm = km * 1000, hardMinutes = 0.0, runs = 3,
        monotony = null, strain = null, monotonyNote = null, other = 0.0,
    )

    private val today = LocalDate.of(2026, 11, 30)

    @Test
    fun `load per kind is the median of the owner's own comparable runs`() {
        val sessions = listOf(
            run(1, "2026-11-01", SessionClass.INTERVAL, 10.0, 100.0),
            run(2, "2026-11-08", SessionClass.INTERVAL, 10.0, 110.0),
            run(3, "2026-11-15", SessionClass.INTERVAL, 10.0, 120.0),
            run(4, "2026-11-20", SessionClass.EASY, 10.0, 70.0),
            run(5, "2026-11-22", SessionClass.EASY, 10.0, 80.0),
            run(6, "2026-11-24", SessionClass.EASY, 10.0, 90.0),
        )
        val rates = PlanMath.rates(sessions, today)

        assertEquals(11.0, rates.getValue(PlannedKind.INTERVAL).trimpPerKm!!, 0.001)
        assertEquals(3, rates.getValue(PlannedKind.INTERVAL).sessions)
        assertEquals(8.0, rates.getValue(PlannedKind.EASY).trimpPerKm!!, 0.001)
        assertNull(rates.getValue(PlannedKind.LONG).trimpPerKm)
        assertEquals(0, rates.getValue(PlannedKind.LONG).sessions)
    }

    @Test
    fun `fewer than three comparable runs keeps the estimate unknown instead of guessing`() {
        val sessions = listOf(
            run(1, "2026-11-20", SessionClass.LONG, 20.0, 200.0),
            run(2, "2026-10-01", SessionClass.LONG, 20.0, 220.0),
        )
        val rates = PlanMath.rates(sessions, today)
        val plan = PlannedSession(1, today, PlannedKind.LONG, 18.0, null)

        assertNull(rates.getValue(PlannedKind.LONG).trimpPerKm)
        assertNull(PlanMath.estimate(plan, rates[PlannedKind.LONG]))
    }

    @Test
    fun `a planned session is estimated from its distance and a rest day has no load`() {
        val rate = EstimateRate(trimpPerKm = 9.0, sessions = 4)
        assertEquals(72.0, PlanMath.estimate(PlannedSession(1, today, PlannedKind.EASY, 8.0, null), rate)!!, 0.001)
        assertEquals(0.0, PlanMath.estimate(PlannedSession(2, today, PlannedKind.REST, null, null), rate)!!, 0.001)
        assertNull(PlanMath.estimate(PlannedSession(3, today, PlannedKind.OTHER, 8.0, null), rate))
    }

    @Test
    fun `status compares the kind of the hardest run with the plan`() {
        val past = LocalDate.parse("2026-11-25")
        val interval = PlannedSession(1, past, PlannedKind.INTERVAL, 10.0, null)
        val rest = PlannedSession(2, past, PlannedKind.REST, null, null)
        val tempo = run(1, "2026-11-25", SessionClass.TEMPO, 10.0, 100.0)
        val hard = run(2, "2026-11-25", SessionClass.INTERVAL, 10.0, 110.0)

        assertEquals(PlanStatus.MISSED, PlanMath.status(past, interval, emptyList(), today))
        assertEquals(PlanStatus.DIFFERENT, PlanMath.status(past, interval, listOf(tempo), today))
        assertEquals(PlanStatus.DONE, PlanMath.status(past, interval, listOf(tempo, hard), today))
        assertEquals(PlanStatus.REST_BROKEN, PlanMath.status(past, rest, listOf(tempo), today))
        assertEquals(PlanStatus.REST_DONE, PlanMath.status(past, rest, emptyList(), today))
        assertEquals(PlanStatus.EXTRA, PlanMath.status(past, null, listOf(tempo), today))
        assertEquals(PlanStatus.NO_PLAN, PlanMath.status(past, null, emptyList(), today))
        assertEquals(PlanStatus.PLANNED, PlanMath.status(today, interval, emptyList(), today))
    }

    @Test
    fun `totals separate planned training days from rest days and count known loads`() {
        val days = listOf(
            PlanDay(today, PlannedSession(1, today, PlannedKind.EASY, 10.0, null), 80.0, emptyList(), PlanStatus.PLANNED),
            PlanDay(today.plusDays(1), PlannedSession(2, today.plusDays(1), PlannedKind.REST, null, null), 0.0, emptyList(), PlanStatus.PLANNED),
            PlanDay(
                today.minusDays(1),
                PlannedSession(3, today.minusDays(1), PlannedKind.INTERVAL, 8.0, null),
                null,
                listOf(run(5, "2026-11-29", SessionClass.INTERVAL, 8.0, 95.0)),
                PlanStatus.DONE,
            ),
        )

        val totals = PlanMath.totals(days)
        assertEquals(3, totals.plannedCount)
        assertEquals(2, totals.plannedTrainingCount)
        assertEquals(1, totals.restCount)
        assertEquals(18.0, totals.plannedKm, 0.001)
        assertEquals(80.0, totals.plannedLoad!!, 0.001)
        assertEquals(1, totals.plannedLoadCount)
        assertEquals(1, totals.doneCount)
        assertEquals(8.0, totals.doneKm, 0.001)
        assertEquals(95.0, totals.doneLoad!!, 0.001)
    }

    @Test
    fun `usual build-up averages the four complete weeks before the chosen week`() {
        val weeks = listOf(
            week("2026-10-26", 300.0, 40.0),
            week("2026-11-02", 320.0, 42.0),
            week("2026-11-09", 340.0, 44.0),
            week("2026-11-16", 360.0, 46.0),
            week("2026-11-23", null, 20.0, complete = false),
            week("2026-11-30", 999.0, 99.0),
        )
        val usual = PlanMath.usual(weeks, LocalDate.parse("2026-11-30"))!!

        assertEquals(4, usual.weeks)
        assertEquals(330.0, usual.load!!, 0.001)
        assertEquals(43.0, usual.km!!, 0.001)
        assertEquals(30.0, PlanMath.pct(429.0, usual.load!!)!!, 0.001)
    }

    @Test
    fun `a comparison needs at least three of the four earlier weeks`() {
        val weeks = listOf(
            week("2026-11-09", 340.0, 44.0),
            week("2026-11-16", 360.0, 46.0),
            week("2026-11-30", 999.0, 99.0),
        )
        assertNull(PlanMath.usual(weeks, LocalDate.parse("2026-11-30")))
        assertTrue(PlanMath.usual(weeks + week("2026-11-02", 320.0, 42.0), LocalDate.parse("2026-11-30")) != null)
    }
}
