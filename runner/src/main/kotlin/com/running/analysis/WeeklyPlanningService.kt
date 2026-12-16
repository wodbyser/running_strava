package com.running.analysis

import com.running.coach.WhatIf
import com.running.coach.WeeklyInput
import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlan
import com.running.coach.WeeklyPlanner
import org.springframework.stereotype.Service
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Assembles the weekly input from the same measured base as the daily advice. This class decides nothing: the
 * distribution and every day's advice come from `core`, and the daily advisor remains the only daily decision layer.
 * Nothing is stored: the plan is recomputed on every request from the data that is in the database now, so a new run,
 * a new recovery value or a new pain entry changes the week immediately.
 */
@Service
class WeeklyPlanningService(
    private val loadService: LoadService,
    private val planService: PlanService,
    private val daily: DailyRecommendationService,
) {
    fun today(): LocalDate = loadService.today()

    /** Monday of the week around [requested], or of the current week. */
    fun weekStart(requested: LocalDate?): LocalDate = (requested ?: today()).with(DayOfWeek.MONDAY)

    fun plan(
        requested: LocalDate? = null,
        days: Int = WeeklyPlanner.WEEK_DAYS,
        mode: WeeklyMode = WeeklyMode.OPTIMIZE_PLAN,
        whatIf: WhatIf? = null,
    ): WeeklyPlan = plan(loadService.snapshot(), requested, days, mode, whatIf)

    /**
     * The week for an already loaded snapshot. The dashboard reuses its own snapshot, so a page never loads the load
     * analysis twice.
     */
    fun plan(
        snapshot: LoadSnapshot,
        requested: LocalDate?,
        days: Int,
        mode: WeeklyMode,
        whatIf: WhatIf?,
    ): WeeklyPlan = plan(snapshot, daily.basis(snapshot), requested, days, mode, whatIf)

    /**
     * The same plan with a base that was already assembled. The month calendar calls the planner once per week and
     * reuses one [DailyBasis], so the advice stays identical to Week and Vandaag without repeating the analysis.
     */
    fun plan(
        snapshot: LoadSnapshot,
        basis: DailyBasis,
        requested: LocalDate?,
        days: Int,
        mode: WeeklyMode,
        whatIf: WhatIf?,
    ): WeeklyPlan {
        val start = weekStart(requested)
        val count = if (days >= WeeklyPlanner.EXTENDED_DAYS) WeeklyPlanner.EXTENDED_DAYS else WeeklyPlanner.WEEK_DAYS
        val end = start.plusDays(count - 1L)
        // A race just after the horizon still counts for the race week of the last days of the horizon.
        val plans = planService.plansBetween(start, end.plusDays(WeeklyPlanner.WEEK_DAYS.toLong()))
        // "Kan niet" is stored as an explicit rest day with a note, so no extra table is needed.
        val unavailable = plans.filter { it.note == WeeklyPlanner.UNAVAILABLE_NOTE }.map { it.date }.toSet()
        return WeeklyPlanner.plan(
            WeeklyInput(
                base = basis.input,
                days = count,
                startDate = start,
                mode = mode,
                plans = plans,
                history = basis.runs,
                hardIds = snapshot.hardIds,
                unavailableDays = unavailable,
                whatIf = whatIf,
                dayStatuses = snapshot.days.associate { it.date to it.status },
            ),
        )
    }
}
