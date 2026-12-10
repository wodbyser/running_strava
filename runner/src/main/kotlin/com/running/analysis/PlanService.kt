package com.running.analysis

import com.running.plan.PlanDay
import com.running.plan.PlanMath
import com.running.plan.PlanRepository
import com.running.plan.PlanWeekReport
import com.running.plan.PlanWeekSummary
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import org.springframework.stereotype.Service
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Assembly of one planned week and the only writer of the `planned_session` table. What was actually run and its load
 * come from the same load analysis as the Belasting page, so the two pages never disagree. Nothing is cached: a plan is
 * written on this page and must show up immediately.
 */
@Service
class PlanService(
    private val repository: PlanRepository,
    private val loadService: LoadService,
) {
    fun today(): LocalDate = loadService.today()

    /** Monday of the week that contains [requested], or the current week. */
    fun weekStart(requested: LocalDate?): LocalDate = (requested ?: today()).with(DayOfWeek.MONDAY)

    fun week(requested: LocalDate? = null): PlanWeekReport {
        val snapshot = loadService.snapshot()
        val today = snapshot.today
        val start = (requested ?: today).with(DayOfWeek.MONDAY)
        val end = start.plusDays(6)
        val firstHistory = start.minusWeeks((PlanMath.HISTORY_WEEKS - 1).toLong())

        val plans = repository.findBetween(firstHistory, end).associateBy { it.date }
        val rates = PlanMath.rates(snapshot.sessions, today)
        val runsByDay = snapshot.sessions.filter { it.isRun }.groupBy { it.date }

        fun day(date: LocalDate): PlanDay {
            val plan = plans[date]
            val sessions = runsByDay[date].orEmpty()
            return PlanDay(
                date = date,
                plan = plan,
                estimate = plan?.let { PlanMath.estimate(it, rates[it.kind]) },
                sessions = sessions,
                status = PlanMath.status(date, plan, sessions, today),
            )
        }

        val days = (0L..6L).map { day(start.plusDays(it)) }
        val allWeeks = (0 until PlanMath.HISTORY_WEEKS).map { index ->
            val weekStart = firstHistory.plusWeeks(index.toLong())
            val weekDays = (0L..6L).map { day(weekStart.plusDays(it)) }
            PlanWeekSummary(
                weekStart = weekStart,
                totals = PlanMath.totals(weekDays),
                hasPlan = weekDays.any { it.plan != null },
            )
        }
        // No rows of dashes at the start: the history begins at the first week with a plan or a training.
        val history = allWeeks.dropWhile { !it.hasPlan && it.totals.doneCount == 0 }.ifEmpty { allWeeks.takeLast(1) }

        return PlanWeekReport(
            weekStart = start,
            weekEnd = end,
            today = today,
            days = days,
            totals = PlanMath.totals(days),
            history = history,
            usual = PlanMath.usual(snapshot.overview.weeks.map { it.week }, start),
            rates = rates,
        )
    }

    fun plansForWeek(start: LocalDate): List<PlannedSession> = repository.findBetween(start, start.plusDays(6))

    /** Every plan row between two dates, for a horizon that can be longer or shorter than one week. */
    fun plansBetween(from: LocalDate, to: LocalDate): List<PlannedSession> = repository.findBetween(from, to)

    /** Only the seven days of the week are writable; anything else from a hand-made request is ignored. */
    fun saveWeek(weekStart: LocalDate, rows: List<PlanRow>): SaveResult {
        val end = weekStart.plusDays(6)
        val valid = rows
            .filter { !it.date.isBefore(weekStart) && !it.date.isAfter(end) }
            .associateBy { it.date }
            .values
        val errors = valid.mapNotNull { row ->
            if (row.kind != null && !row.kind.isRest && row.distanceKm == null && row.rawDistance.isNotBlank()) {
                "De afstand van ${PerfDates.dayShort(row.date)} begrijp ik niet."
            } else if (row.distanceKm != null && (row.distanceKm < 0.1 || row.distanceKm > 200)) {
                "De afstand van ${PerfDates.dayShort(row.date)} moet tussen 0,1 en 200 km liggen."
            } else if (row.rawTargetPace.isNotBlank() && row.targetPaceSecondsPerKm == null) {
                "Het doeltempo van ${PerfDates.dayShort(row.date)} begrijp ik niet. Gebruik bv. 4:00 of 4.30 (min/km)."
            } else null
        }
        if (errors.isNotEmpty()) return SaveResult(0, 0, errors)

        var saved = 0
        var removed = 0
        val existing = plansForWeek(weekStart).map { it.date }.toSet()
        valid.forEach { row ->
            when (val kind = row.kind) {
                null -> {
                    if (row.date in existing) {
                        repository.delete(row.date)
                        removed++
                    }
                }
                else -> {
                    repository.upsert(row.date, kind, row.distanceKm, row.note, row.targetPaceSecondsPerKm)
                    saved++
                }
            }
        }
        return SaveResult(saved, removed, emptyList())
    }

    data class PlanRow(
        val date: LocalDate,
        val kind: PlannedKind?,
        val distanceKm: Double?,
        val rawDistance: String,
        val note: String?,
        val targetPaceSecondsPerKm: Double? = null,
        val rawTargetPace: String = "",
    )
    data class SaveResult(val saved: Int, val removed: Int, val errors: List<String>)
}
