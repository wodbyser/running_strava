package com.running.plan

import com.running.load.LoadSession
import com.running.load.SessionClass
import com.running.load.WeekLoad
import java.time.LocalDate

/**
 * What the owner plans to run on a day. The kind maps onto the same session classes the load analysis uses, so a
 * planned session can be compared with what was actually run (and its load can be estimated from comparable sessions).
 */
enum class PlannedKind(val label: String, val sessionClass: SessionClass?) {
    EASY("Rustige duurloop", SessionClass.EASY),
    LONG("Lange duurloop", SessionClass.LONG),
    TEMPO("Tempo", SessionClass.TEMPO),
    INTERVAL("Interval", SessionClass.INTERVAL),
    RECOVERY("Herstelloop", SessionClass.EASY),
    RACE("Wedstrijd", SessionClass.RACE),
    OTHER("Anders", null),
    REST("Rustdag", null),
    ;

    val isRest: Boolean get() = this == REST

    companion object {
        /** The form posts the enum name; an unknown or blank value means "no plan for this day". */
        fun parse(value: String?): PlannedKind? =
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { v -> entries.firstOrNull { it.name == v } }
    }
}

/**
 * One planned day. There is at most one plan per date; a rest day is an explicit plan.
 *
 * [targetPaceSecondsPerKm] is optional and only means something when the owner filled it in. It makes the comparison
 * after the run concrete ("gepland 4:00/km, gelopen 4:08/km") without pretending that the plan is a prescription.
 */
data class PlannedSession(
    val id: Long,
    val date: LocalDate,
    val kind: PlannedKind,
    val distanceKm: Double?,
    val note: String?,
    val targetPaceSecondsPerKm: Double? = null,
)

/** Storage of the weekly plan. The adapter lives in the runner module (an additive table, `ddl-auto: update`). */
interface PlanRepository {
    fun findBetween(from: LocalDate, to: LocalDate): List<PlannedSession>
    fun upsert(
        date: LocalDate,
        kind: PlannedKind,
        distanceKm: Double?,
        note: String?,
        targetPaceSecondsPerKm: Double? = null,
    ): PlannedSession
    fun delete(date: LocalDate)
}

/** Parsing for the one target-pace input on the plan page. Accepts "4:00", "4.00" and "4,00" as min/km. */
object PlanTargetPace {
    const val MIN_SECONDS = 120.0
    const val MAX_SECONDS = 900.0

    fun parse(raw: String?): Double? {
        val text = raw?.trim()?.replace(',', '.')?.takeIf { it.isNotEmpty() } ?: return null
        val seconds = if (text.contains(':')) {
            val parts = text.split(':')
            if (parts.size != 2) return null
            val minutes = parts[0].trim().toIntOrNull() ?: return null
            val rest = parts[1].trim().toDoubleOrNull() ?: return null
            if (minutes < 0 || rest < 0 || rest >= 60) return null
            minutes * 60.0 + rest
        } else {
            val minutes = text.toDoubleOrNull() ?: return null
            if (minutes <= 0) return null
            minutes * 60.0
        }
        return seconds.takeIf { it in MIN_SECONDS..MAX_SECONDS }
    }

    fun format(seconds: Double?): String? = seconds?.takeIf { it > 0 }?.let {
        val rounded = it.toInt()
        "${rounded / 60}:${(rounded % 60).toString().padStart(2, '0')}"
    }
}

/** How a planned day compares with what was actually run. No judgement: "other training" is not a failure. */
enum class PlanStatus(val label: String) {
    NO_PLAN("geen plan"),
    PLANNED("gepland"),
    DONE("gedaan"),
    DIFFERENT("andere training"),
    MISSED("niet gedaan"),
    REST_DONE("rust gehouden"),
    REST_BROKEN("toch gelopen"),
    EXTRA("extra training"),
}

/** One day of the week: the plan, the estimate of its load, and the runs that were actually done. */
data class PlanDay(
    val date: LocalDate,
    val plan: PlannedSession?,
    val estimate: Double?,
    val sessions: List<LoadSession>,
    val status: PlanStatus,
) {
    val doneKm: Double get() = sessions.sumOf { it.distanceMeters } / 1000.0
    val doneLoad: Double? get() = sessions.mapNotNull { it.trimp }.takeIf { it.isNotEmpty() }?.sum()
}

/** TRIMP per kilometre for one kind of session, learned from the owner's own runs in the estimate window. */
data class EstimateRate(val trimpPerKm: Double?, val sessions: Int)

data class PlanTotals(
    val plannedCount: Int,
    val plannedTrainingCount: Int,
    val restCount: Int,
    val plannedKm: Double,
    val plannedLoad: Double?,
    val plannedLoadCount: Int,
    val doneCount: Int,
    val doneKm: Double,
    val doneLoad: Double?,
    val doneLoadCount: Int,
)

/** The average of the complete weeks before the selected week, the owner's usual build-up. */
data class UsualBuildUp(val weeks: Int, val load: Double?, val km: Double?)

data class PlanWeekSummary(
    val weekStart: LocalDate,
    val totals: PlanTotals,
    val hasPlan: Boolean,
)

/** Everything one plan page shows. Pure data; formatting lives in the runner page builder. */
data class PlanWeekReport(
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    val today: LocalDate,
    val days: List<PlanDay>,
    val totals: PlanTotals,
    val history: List<PlanWeekSummary>,
    val usual: UsualBuildUp?,
    val rates: Map<PlannedKind, EstimateRate>,
)

/**
 * Pure calculations for the weekly plan. Load is always an app estimate: the owner's own TRIMP per kilometre for the
 * same kind of session, never a value from literature. When there is not enough comparable history, it stays unknown.
 */
object PlanMath {
    const val ESTIMATE_DAYS = 180L
    const val MIN_ESTIMATE_SESSIONS = 3
    const val HISTORY_WEEKS = 8
    const val USUAL_WEEKS = 4

    /** TRIMP per km per kind, from runs with a known load and a real distance in the [ESTIMATE_DAYS] before [today]. */
    fun rates(sessions: List<LoadSession>, today: LocalDate): Map<PlannedKind, EstimateRate> {
        val from = today.minusDays(ESTIMATE_DAYS)
        val runs = sessions.filter {
            it.isRun && it.trimp != null && it.distanceMeters >= 1000 &&
                !it.date.isBefore(from) && it.date.isBefore(today)
        }
        return PlannedKind.entries.filter { !it.isRest }.associateWith { kind ->
            val own = runs.filter { it.cls == kind.sessionClass }
            val perKm = own.mapNotNull { s -> s.trimp?.div(s.distanceMeters / 1000.0) }
            EstimateRate(
                trimpPerKm = if (perKm.size >= MIN_ESTIMATE_SESSIONS) median(perKm) else null,
                sessions = perKm.size,
            )
        }
    }

    fun estimate(plan: PlannedSession, rate: EstimateRate?): Double? {
        if (plan.kind.isRest) return 0.0
        if (plan.kind.sessionClass == null) return null
        val km = plan.distanceKm ?: return null
        val perKm = rate?.trimpPerKm ?: return null
        return km * perKm
    }

    /** The hardest actual session decides the day's class, the same rule the load analysis uses for a day. */
    fun hardest(sessions: List<LoadSession>): LoadSession? = sessions.maxByOrNull { it.cls.severity }

    fun status(date: LocalDate, plan: PlannedSession?, sessions: List<LoadSession>, today: LocalDate): PlanStatus {
        val past = date.isBefore(today)
        if (plan == null) return if (sessions.isEmpty()) PlanStatus.NO_PLAN else PlanStatus.EXTRA
        if (plan.kind.isRest) {
            return when {
                sessions.isNotEmpty() -> PlanStatus.REST_BROKEN
                past -> PlanStatus.REST_DONE
                else -> PlanStatus.PLANNED
            }
        }
        if (sessions.isEmpty()) return if (past) PlanStatus.MISSED else PlanStatus.PLANNED
        val expected = plan.kind.sessionClass
        val actual = hardest(sessions)?.cls
        return if (expected == null || actual == null || expected == actual) PlanStatus.DONE else PlanStatus.DIFFERENT
    }

    fun totals(days: List<PlanDay>): PlanTotals {
        val plans = days.mapNotNull { it.plan }
        val estimates = days.filter { it.plan?.kind?.isRest == false }.mapNotNull { it.estimate }
        val done = days.flatMap { it.sessions }
        val doneLoads = done.mapNotNull { it.trimp }
        return PlanTotals(
            plannedCount = plans.size,
            plannedTrainingCount = plans.count { !it.kind.isRest },
            restCount = plans.count { it.kind.isRest },
            plannedKm = plans.sumOf { it.distanceKm ?: 0.0 },
            plannedLoad = estimates.takeIf { it.isNotEmpty() }?.sum(),
            plannedLoadCount = estimates.size,
            doneCount = done.size,
            doneKm = done.sumOf { it.distanceMeters } / 1000.0,
            doneLoad = doneLoads.takeIf { it.isNotEmpty() }?.sum(),
            doneLoadCount = doneLoads.size,
        )
    }

    /**
     * The average load and distance of the last [USUAL_WEEKS] complete weeks before [weekStart]. At least
     * [USUAL_WEEKS] minus one of those weeks must be known, otherwise the comparison stays unknown (the 70 % rule).
     */
    fun usual(weeks: List<WeekLoad>, weekStart: LocalDate, count: Int = USUAL_WEEKS): UsualBuildUp? {
        val before = weeks
            .filter { it.complete && it.weekStart.isBefore(weekStart) }
            .sortedByDescending { it.weekStart }
            .take(count)
        if (before.size < count - 1) return null
        val loads = before.mapNotNull { it.trimp }
        val load = if (loads.size >= count - 1) loads.average() else null
        return UsualBuildUp(before.size, load, before.map { it.km }.average())
    }

    fun pct(value: Double?, reference: Double?): Double? =
        if (value != null && reference != null && reference > 0) (value / reference - 1) * 100 else null

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2 else sorted[middle]
    }
}
