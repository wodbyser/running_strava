package com.running.plan

import com.running.coach.AdviceKind
import com.running.load.LoadSession
import com.running.load.SessionClass
import com.running.load.TrimpSource
import com.running.race.RaceGoal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * The month view over the existing plan rules (improvement plan 2.5). Pure, so the boundaries, weekdays, statuses,
 * totals and goals are checked here; the runner only formats the result.
 */
class PlanCalendarTest {

    private fun plan(date: LocalDate, kind: PlannedKind, km: Double? = null, note: String? = null) =
        PlannedSession(0, date, kind, km, note)

    private fun run(
        id: Long,
        date: LocalDate,
        cls: SessionClass = SessionClass.EASY,
        km: Double = 8.0,
        trimp: Double? = null,
    ) = LoadSession(
        id = id, date = date, name = "loop $id", sport = "Run", isRun = true, cls = cls,
        movingSeconds = 2700, distanceMeters = km * 1000, elevationGain = 0.0,
        flatEquivalentMeters = null, hardSeconds = null, trimp = trimp,
        trimpSource = if (trimp != null) TrimpSource.AVERAGE else TrimpSource.NONE, kilojoules = null,
    )

    @Test
    fun `a month that starts and ends midweek gets complete Monday to Sunday rows`() {
        // December 2026: Tuesday 1 December, Thursday 31 December.
        val month = YearMonth.of(2026, 12)
        assertEquals(LocalDate.of(2026, 11, 30), PlanCalendar.firstMonday(month))
        assertEquals(LocalDate.of(2027, 1, 3), PlanCalendar.lastSunday(month))
        val starts = PlanCalendar.weekStarts(month)
        assertEquals(
            listOf(
                LocalDate.of(2026, 11, 30),
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 14),
                LocalDate.of(2026, 12, 21),
                LocalDate.of(2026, 12, 28),
            ),
            starts,
        )

        val cal = PlanCalendar.build(month, LocalDate.of(2026, 12, 16), emptyList(), emptyList())
        assertEquals(5, cal.weeks.size)
        cal.weeks.forEach { week ->
            assertEquals(DayOfWeek.MONDAY, week.days.first().date.dayOfWeek)
            assertEquals(DayOfWeek.SUNDAY, week.days.last().date.dayOfWeek)
            assertEquals(7, week.days.size)
            assertEquals(week.weekStart, week.days.first().date)
            assertEquals(week.weekStart.plusDays(6), week.weekEnd)
        }
        assertFalse(cal.weeks.first().days.first().inMonth)
        assertFalse(cal.weeks.last().days.last().inMonth)
        assertEquals(31, cal.monthDays.size)
        assertEquals(LocalDate.of(2026, 12, 1), cal.monthDays.first().date)
        assertEquals(LocalDate.of(2026, 12, 31), cal.monthDays.last().date)
    }

    @Test
    fun `a month that starts on Monday and ends on Sunday has exactly four complete weeks`() {
        // February 2027: Monday 1 February, Sunday 28 February.
        val month = YearMonth.of(2027, 2)
        assertEquals(LocalDate.of(2027, 2, 1), PlanCalendar.firstMonday(month))
        assertEquals(LocalDate.of(2027, 2, 28), PlanCalendar.lastSunday(month))
        val cal = PlanCalendar.build(month, LocalDate.of(2027, 2, 10), emptyList(), emptyList())
        assertEquals(4, cal.weeks.size)
        assertEquals(LocalDate.of(2027, 2, 1), cal.gridStart)
        assertEquals(LocalDate.of(2027, 2, 28), cal.gridEnd)
        assertTrue(cal.weeks.flatMap { it.days }.all { it.inMonth })
        assertEquals(28, cal.monthDays.size)
    }

    @Test
    fun `a month that starts on Sunday gets the previous Monday and a month ending on Monday the next Sunday`() {
        // November 2026: Sunday 1 November, Monday 30 November.
        val november = YearMonth.of(2026, 11)
        assertEquals(LocalDate.of(2026, 10, 26), PlanCalendar.firstMonday(november))
        assertEquals(LocalDate.of(2026, 12, 6), PlanCalendar.lastSunday(november))
        val nov = PlanCalendar.build(november, LocalDate.of(2026, 11, 15), emptyList(), emptyList())
        assertEquals(6, nov.weeks.size)
        assertFalse(nov.weeks.first().days.first().inMonth)
        assertTrue(nov.weeks.first().days.last().date == LocalDate.of(2026, 11, 1))
        // 30 November is a Monday and needs its own row, from 30 November to 6 December.
        assertEquals(LocalDate.of(2026, 12, 6), nov.gridEnd)
        assertEquals(30, nov.monthDays.size)

        // March 2027 starts on Monday and ends on Wednesday.
        val march = YearMonth.of(2027, 3)
        assertEquals(LocalDate.of(2027, 3, 1), PlanCalendar.firstMonday(march))
        assertEquals(LocalDate.of(2027, 4, 4), PlanCalendar.lastSunday(march))
    }

    @Test
    fun `february in a leap year has 29 days and the same complete weeks`() {
        // 2028 is a leap year: Tuesday 1 February and Tuesday 29 February.
        val leap = YearMonth.of(2028, 2)
        val cal = PlanCalendar.build(leap, LocalDate.of(2028, 2, 15), emptyList(), emptyList())
        assertEquals(29, cal.monthDays.size)
        assertEquals(LocalDate.of(2028, 2, 29), cal.monthDays.last().date)
        assertEquals(LocalDate.of(2028, 1, 31), cal.gridStart)
        assertEquals(LocalDate.of(2028, 3, 5), cal.gridEnd)
        assertEquals(5, cal.weeks.size)

        // 2026 is not a leap year: Sunday 1 February to Saturday 28 February, completing rows from 26 January to 1 March.
        val normal = YearMonth.of(2026, 2)
        val calNormal = PlanCalendar.build(normal, LocalDate.of(2026, 2, 15), emptyList(), emptyList())
        assertEquals(28, calNormal.monthDays.size)
        assertEquals(LocalDate.of(2026, 1, 26), calNormal.gridStart)
        assertEquals(LocalDate.of(2026, 3, 1), calNormal.gridEnd)
        assertEquals(5, calNormal.weeks.size)
    }

    @Test
    fun `a year boundary keeps the Monday to Sunday grid intact`() {
        val cal = PlanCalendar.build(YearMonth.of(2027, 1), LocalDate.of(2027, 1, 10), emptyList(), emptyList())
        assertEquals(LocalDate.of(2026, 12, 28), cal.gridStart)
        assertEquals(LocalDate.of(2027, 1, 31), cal.gridEnd)
        assertEquals(5, cal.weeks.size)
        assertTrue(cal.monthDays.all { YearMonth.from(it.date) == YearMonth.of(2027, 1) })
    }

    @Test
    fun `every plan status comes from the shared plan rule`() {
        val today = LocalDate.of(2026, 12, 7)
        val month = YearMonth.of(2026, 12)
        val d = { day: Int -> LocalDate.of(2026, 12, day) }
        val plans = listOf(
            plan(d(1), PlannedKind.EASY, 10.0),   // past, nothing run: missed
            plan(d(2), PlannedKind.INTERVAL, 8.0), // done as interval
            plan(d(3), PlannedKind.EASY, 10.0),   // ran tempo instead: different
            plan(d(4), PlannedKind.REST),         // rest kept
            plan(d(5), PlannedKind.REST),         // rest broken
            plan(d(7), PlannedKind.EASY, 12.0),   // today, not yet run: planned
            plan(d(9), PlannedKind.LONG, 18.0),   // future: planned
        )
        val runs = listOf(
            run(1, d(2), SessionClass.INTERVAL, 8.0),
            run(2, d(3), SessionClass.TEMPO, 9.0),
            run(3, d(5), SessionClass.EASY, 6.0),
            run(4, d(6), SessionClass.EASY, 7.0), // no plan: extra
        )
        val cal = PlanCalendar.build(month, today, plans, runs)

        assertEquals(PlanStatus.MISSED, cal.day(d(1))!!.status)
        assertEquals(PlanStatus.DONE, cal.day(d(2))!!.status)
        assertEquals(PlanStatus.DIFFERENT, cal.day(d(3))!!.status)
        assertEquals(PlanStatus.REST_DONE, cal.day(d(4))!!.status)
        assertEquals(PlanStatus.REST_BROKEN, cal.day(d(5))!!.status)
        assertEquals(PlanStatus.EXTRA, cal.day(d(6))!!.status)
        assertEquals(PlanStatus.PLANNED, cal.day(d(7))!!.status)
        assertEquals(PlanStatus.NO_PLAN, cal.day(d(8))!!.status)
        assertEquals(PlanStatus.PLANNED, cal.day(d(9))!!.status)

        // The exact same inputs give the exact same statuses as the weekly plan rule, day by day.
        val planByDate = plans.associateBy { it.date }
        val runsByDate = runs.filter { it.isRun }.groupBy { it.date }
        (1..9).forEach { day ->
            val date = d(day)
            assertEquals(
                PlanMath.status(date, planByDate[date], runsByDate[date].orEmpty(), today),
                cal.day(date)!!.status,
                "status of $date",
            )
        }
    }

    @Test
    fun `month totals cover only this month while a week row includes its neighbouring days`() {
        val month = YearMonth.of(2026, 12)
        val today = LocalDate.of(2026, 12, 20)
        val plans = listOf(
            plan(LocalDate.of(2026, 11, 30), PlannedKind.EASY, 5.0),  // Monday in November, in the first row
            plan(LocalDate.of(2026, 12, 2), PlannedKind.EASY, 10.0),
            plan(LocalDate.of(2026, 12, 4), PlannedKind.REST),
            plan(LocalDate.of(2026, 12, 9), PlannedKind.TEMPO, 8.0),
            plan(LocalDate.of(2027, 1, 2), PlannedKind.LONG, 20.0),   // Saturday in January, in the last row
        )
        val runs = listOf(
            run(1, LocalDate.of(2026, 11, 30), SessionClass.EASY, 5.0, trimp = 40.0),
            run(2, LocalDate.of(2026, 12, 2), SessionClass.EASY, 10.0, trimp = 80.0),
            run(3, LocalDate.of(2026, 12, 11), SessionClass.EASY, 6.0, trimp = 50.0),
            run(4, LocalDate.of(2027, 1, 2), SessionClass.LONG, 20.0, trimp = 160.0),
        )
        val rates = mapOf(
            PlannedKind.EASY to EstimateRate(10.0, 3),
            PlannedKind.TEMPO to EstimateRate(11.0, 3),
            PlannedKind.LONG to EstimateRate(9.0, 3),
        )
        val cal = PlanCalendar.build(month, today, plans, runs, rates)

        val totals = cal.totals
        assertEquals(3, totals.plannedCount)
        assertEquals(2, totals.plannedTrainingCount)
        assertEquals(1, totals.restCount)
        assertEquals(18.0, totals.plannedKm, 0.001)
        assertEquals(2, totals.doneCount)
        assertEquals(16.0, totals.doneKm, 0.001)
        assertEquals(188.0, totals.plannedLoad!!, 0.001) // EASY 10 × 10 + TEMPO 8 × 11; rest is not a load
        assertEquals(2, totals.plannedLoadCount)
        assertEquals(130.0, totals.doneLoad!!, 0.001)

        // The first week includes the Monday of November and the last week the Saturday of January.
        val first = cal.weeks.first()
        assertTrue(first.hasPlan)
        assertEquals(15.0, first.totals.plannedKm, 0.001)
        assertEquals(15.0, first.totals.doneKm, 0.001)
        val last = cal.weeks.last()
        assertTrue(last.hasPlan)
        assertEquals(20.0, last.totals.plannedKm, 0.001)
        assertEquals(20.0, last.totals.doneKm, 0.001)
        assertTrue(cal.hasPlan())

        // A month with no plan rows and no runs has no plan either.
        val empty = PlanCalendar.build(YearMonth.of(2027, 4), today, emptyList(), emptyList())
        assertFalse(empty.hasPlan())
        assertEquals(0, empty.totals.plannedCount)
        assertEquals(0.0, empty.totals.doneKm, 0.001)
    }

    @Test
    fun `races, goals and recommendations are carried on their own day`() {
        val today = LocalDate.of(2026, 12, 16)
        val month = YearMonth.of(2026, 12)
        val raceDate = LocalDate.of(2026, 12, 20)
        val runRaceDate = LocalDate.of(2026, 12, 6)
        val goal = RaceGoal(1, 21_097.5, raceDate, 6300, "Halve marathon")
        val plans = listOf(plan(raceDate, PlannedKind.RACE, 21.1))
        val runs = listOf(run(1, runRaceDate, SessionClass.RACE, 10.0))

        val advice = mapOf(
            LocalDate.of(2026, 12, 15) to CalendarAdvice(AdviceKind.EASY, kmLow = 8.0, kmHigh = 9.0),
            LocalDate.of(2026, 12, 16) to CalendarAdvice(AdviceKind.TEMPO, kmLow = 7.0, kmHigh = 8.0, lead = "Tempo mag."),
            raceDate to CalendarAdvice(AdviceKind.RACE, minutesLow = 60, minutesHigh = 65),
        )
        val cal = PlanCalendar.build(month, today, plans, runs, recommended = advice, goals = listOf(goal))

        assertTrue(cal.day(raceDate)!!.isRace)
        assertTrue(cal.day(runRaceDate)!!.isRace)
        assertFalse(cal.day(LocalDate.of(2026, 12, 16))!!.isRace)
        assertEquals(listOf(goal), cal.day(raceDate)!!.goals)
        assertTrue(cal.day(LocalDate.of(2026, 12, 17))!!.goals.isEmpty())

        // Past days never get advice, even when a map entry exists; today and later days keep it.
        assertNull(cal.day(LocalDate.of(2026, 12, 15))!!.recommended)
        assertEquals(AdviceKind.TEMPO, cal.day(LocalDate.of(2026, 12, 16))!!.recommended!!.kind)
        assertEquals("Tempo mag.", cal.day(LocalDate.of(2026, 12, 16))!!.recommended!!.lead)
        assertEquals(AdviceKind.RACE, cal.day(raceDate)!!.recommended!!.kind)
    }

    @Test
    fun `a rest day with the kan-niet note is still a rest row`() {
        val today = LocalDate.of(2026, 12, 16)
        val date = LocalDate.of(2026, 12, 18)
        val plan = plan(date, PlannedKind.REST, note = "Kan niet")
        val cal = PlanCalendar.build(
            YearMonth.of(2026, 12), today, listOf(plan), emptyList(),
        )
        val day = cal.day(date)!!
        assertEquals(PlannedKind.REST, day.plan!!.kind)
        assertEquals("Kan niet", day.plan!!.note)
        assertEquals(PlanStatus.PLANNED, day.status)
    }
}
