package com.running.coach

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * The interruption that ended just before the current run streak, derived from the measured run days only. The same
 * rule is used by the daily advice and by the weekly planner, so a break cannot be forgotten on one of the two pages.
 */
object BreakState {
    data class Result(val breakDays: Int?, val runsSinceBreak: Int)

    /**
     * Walks back from the last run day while the gaps between run days stay shorter than
     * [DailyAdvisor.SHORT_BREAK_DAYS]; the gap that stops the walk is the interruption. The result is that gap in days
     * and the number of distinct run days after it. No runs, or only short gaps, give `null` to 0.
     */
    fun of(runDates: List<LocalDate>): Result {
        val dates = runDates.distinct().sorted()
        if (dates.isEmpty()) return Result(null, 0)
        var start = dates.lastIndex
        while (start > 0) {
            val gap = ChronoUnit.DAYS.between(dates[start - 1], dates[start]).toInt()
            if (gap >= DailyAdvisor.SHORT_BREAK_DAYS) return Result(gap, dates.size - start)
            start--
        }
        return Result(null, 0)
    }
}
