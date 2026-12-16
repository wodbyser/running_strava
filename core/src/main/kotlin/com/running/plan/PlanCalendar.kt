package com.running.plan

import com.running.coach.AdviceKind
import com.running.load.LoadSession
import com.running.load.SessionClass
import com.running.race.RaceGoal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * The Daily Advisor's recommendation for one calendar day. It comes from the same weekly plan as the Week and
 * Vandaag pages, so the calendar never has an advice of its own.
 */
data class CalendarAdvice(
    val kind: AdviceKind,
    val kmLow: Double? = null,
    val kmHigh: Double? = null,
    val minutesLow: Int? = null,
    val minutesHigh: Int? = null,
    val lead: String? = null,
)

/**
 * One day of the month grid. [inMonth] is false for the days of the neighbouring months that complete a week row.
 * The status is the same [PlanMath.status] the week plan uses; nothing is recalculated with another rule.
 */
data class CalendarDay(
    val date: LocalDate,
    val inMonth: Boolean,
    val plan: PlannedSession?,
    val estimate: Double?,
    val sessions: List<LoadSession>,
    val status: PlanStatus,
    val recommended: CalendarAdvice?,
    val goals: List<RaceGoal>,
) {
    val doneKm: Double get() = sessions.sumOf { it.distanceMeters } / 1000.0
    val isRace: Boolean get() = plan?.kind == PlannedKind.RACE || sessions.any { it.cls == SessionClass.RACE }

    /** The same shape [PlanMath.totals] uses, so the calendar totals cannot drift from the week plan. */
    val planDay: PlanDay get() = PlanDay(date, plan, estimate, sessions, status)
}

/** One complete Monday-to-Sunday row of the month grid, with the same totals as the weekly plan. */
data class CalendarWeek(
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    val days: List<CalendarDay>,
    val totals: PlanTotals,
    val hasPlan: Boolean,
)

/**
 * A month view over the existing plan rows and runs. The grid always consists of complete weeks (Monday to Sunday);
 * [monthDays] and [totals] cover only the days of the requested month.
 */
data class MonthCalendar(
    val month: YearMonth,
    val today: LocalDate,
    val weeks: List<CalendarWeek>,
    val monthDays: List<CalendarDay>,
    val totals: PlanTotals,
) {
    val gridStart: LocalDate get() = weeks.first().weekStart
    val gridEnd: LocalDate get() = weeks.last().weekEnd

    fun day(date: LocalDate): CalendarDay? =
        weeks.asSequence().flatMap { it.days.asSequence() }.firstOrNull { it.date == date }

    fun hasPlan(): Boolean = monthDays.any { it.plan != null }
}

/**
 * Pure assembly of the month calendar. No storage and no second planning rule: plans are the rows of
 * `planned_session`, runs are the same [LoadSession]s as the load analysis, and every status is [PlanMath.status].
 */
object PlanCalendar {
    /** Monday on or before the first day of [month]. */
    fun firstMonday(month: YearMonth): LocalDate {
        val first = month.atDay(1)
        return first.minusDays((first.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())
    }

    /** Sunday on or after the last day of [month]. */
    fun lastSunday(month: YearMonth): LocalDate {
        val last = month.atEndOfMonth()
        return last.plusDays((DayOfWeek.SUNDAY.value - last.dayOfWeek.value).toLong())
    }

    /** The Monday of every week row that touches [month]. */
    fun weekStarts(month: YearMonth): List<LocalDate> {
        val first = firstMonday(month)
        val last = lastSunday(month)
        val out = mutableListOf<LocalDate>()
        var date = first
        while (!date.isAfter(last)) {
            out += date
            date = date.plusWeeks(1)
        }
        return out
    }

    fun build(
        month: YearMonth,
        today: LocalDate,
        plans: List<PlannedSession>,
        sessions: List<LoadSession>,
        rates: Map<PlannedKind, EstimateRate> = emptyMap(),
        recommended: Map<LocalDate, CalendarAdvice> = emptyMap(),
        goals: List<RaceGoal> = emptyList(),
    ): MonthCalendar {
        val planByDate = plans.associateBy { it.date }
        val runsByDay = sessions.filter { it.isRun }.groupBy { it.date }
        val goalsByDay = goals.groupBy { it.date }

        fun day(date: LocalDate): CalendarDay {
            val plan = planByDate[date]
            val runs = runsByDay[date].orEmpty()
            return CalendarDay(
                date = date,
                inMonth = YearMonth.from(date) == month,
                plan = plan,
                estimate = plan?.let { PlanMath.estimate(it, rates[it.kind]) },
                sessions = runs,
                status = PlanMath.status(date, plan, runs, today),
                // An advice only exists for today and the days after it; the past shows what was done.
                recommended = if (date.isBefore(today)) null else recommended[date],
                goals = goalsByDay[date].orEmpty(),
            )
        }

        val weeks = weekStarts(month).map { start ->
            val days = (0L..6L).map { day(start.plusDays(it)) }
            CalendarWeek(
                weekStart = start,
                weekEnd = start.plusDays(6),
                days = days,
                totals = PlanMath.totals(days.map { it.planDay }),
                hasPlan = days.any { it.plan != null },
            )
        }
        val monthDays = weeks.flatMap { it.days }.filter { it.inMonth }
        return MonthCalendar(
            month = month,
            today = today,
            weeks = weeks,
            monthDays = monthDays,
            totals = PlanMath.totals(monthDays.map { it.planDay }),
        )
    }
}
