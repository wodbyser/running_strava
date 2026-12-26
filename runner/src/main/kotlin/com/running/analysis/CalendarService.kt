package com.running.analysis

import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlanner
import com.running.plan.CalendarAdvice
import com.running.plan.MonthCalendar
import com.running.plan.PlanCalendar
import com.running.plan.PlanMath
import com.running.race.RaceGoal
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.YearMonth

/**
 * Assembles the month calendar from the data and the planners that already exist. The plan rows come from
 * [PlanService], the runs from the same [LoadService] snapshot as the load analysis, the statuses from
 * [PlanMath.status] and the recommendation from [WeeklyPlanningService] (and therefore from the Daily Advisor).
 * Nothing is stored and nothing is moved: a missed session stays on its day.
 */
@Service
class CalendarService(
    private val loadService: LoadService,
    private val planService: PlanService,
    private val weeklyPlanningService: WeeklyPlanningService,
    private val dailyRecommendationService: DailyRecommendationService,
    private val raceService: RaceService,
) {
    fun today(): LocalDate = loadService.today()

    fun month(requested: YearMonth? = null): MonthCalendar {
        val snapshot = loadService.snapshot()
        val basis = dailyRecommendationService.basis(snapshot)
        return month(requested, snapshot, basis, raceService.goals())
    }

    /**
     * The same calendar with an already loaded snapshot and daily base. The planner is called once per visible week
     * with one shared base, so the advice matches Week and Vandaag and the analysis is not repeated per week.
     */
    fun month(
        requested: YearMonth?,
        snapshot: LoadSnapshot,
        basis: DailyBasis,
        goals: List<RaceGoal>,
    ): MonthCalendar {
        val today = snapshot.today
        val month = requested ?: YearMonth.from(today)
        val gridStart = PlanCalendar.firstMonday(month)
        val gridEnd = PlanCalendar.lastSunday(month)
        val plans = planService.plansBetween(gridStart, gridEnd)
        val rates = PlanMath.rates(snapshot.sessions, today)
        val recommended = mutableMapOf<LocalDate, CalendarAdvice>()

        PlanCalendar.weekStarts(month).forEach { weekStart ->
            val weekEnd = weekStart.plusDays(6)
            // A week wholly in the past has no advice; the planner would only repeat what was done.
            if (!weekEnd.isBefore(today)) {
                val week = weeklyPlanningService.plan(
                    snapshot, basis, weekStart, WeeklyPlanner.WEEK_DAYS, WeeklyMode.OPTIMIZE_PLAN, null,
                )
                week.dayPlans.forEach { day ->
                    val advice = day.advice ?: return@forEach
                    if (!day.date.isBefore(today)) {
                        recommended[day.date] = CalendarAdvice(
                            kind = advice.displayKind,
                            kmLow = advice.kmLow,
                            kmHigh = advice.kmHigh,
                            minutesLow = advice.minutesLow,
                            minutesHigh = advice.minutesHigh,
                            lead = advice.lead,
                        )
                    }
                }
            }
        }

        return PlanCalendar.build(
            month = month,
            today = today,
            plans = plans,
            sessions = snapshot.sessions,
            rates = rates,
            recommended = recommended,
            goals = goals,
        )
    }
}
