package com.running.plan

import com.running.load.LoadSession
import com.running.load.SessionClass
import com.running.load.WeekLoad
import com.running.strava.analysis.Format
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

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

    /** Whether this kind can carry a structured build-up: steps for interval/tempo, blocks for a long run. */
    val supportsStructure: Boolean get() = this == TEMPO || this == INTERVAL || this == LONG

    /**
     * Only interval and tempo steps set the pace target of the whole session. Long-run blocks describe a progression
     * and must never turn the whole run into a pace verdict against the fastest block.
     */
    val stepsArePaceTarget: Boolean get() = this == TEMPO || this == INTERVAL

    companion object {
        /** The form posts the enum name; an unknown or blank value means "no plan for this day". */
        fun parse(value: String?): PlannedKind? =
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { v -> entries.firstOrNull { it.name == v } }
    }
}

/**
 * The shape inside a kind of session: what the owner actually intends to run. Interval, tempo and long runs have one;
 * the other kinds are already unambiguous. The label is what the plan form offers and the pages show.
 */
enum class PlannedForm(val kind: PlannedKind, val label: String, val shortLabel: String) {
    INTERVAL_SHORT(PlannedKind.INTERVAL, "Korte intervallen", "korte intervallen"),
    INTERVAL_MEDIUM(PlannedKind.INTERVAL, "Middellange intervallen", "middellange intervallen"),
    INTERVAL_LONG(PlannedKind.INTERVAL, "Lange intervallen", "lange intervallen"),
    INTERVAL_HILLS(PlannedKind.INTERVAL, "Heuveltraining", "heuveltraining"),
    INTERVAL_LADDER(PlannedKind.INTERVAL, "Piramide of ladder", "piramide"),
    INTERVAL_MIXED(PlannedKind.INTERVAL, "Afwisselend (bv. 400 en 800)", "afwisselende intervallen"),
    INTERVAL_FARTLEK(PlannedKind.INTERVAL, "Fartlek of wisselend", "fartlek"),
    TEMPO_CONTINUOUS(PlannedKind.TEMPO, "Duurtempo, één blok", "duurtempo"),
    TEMPO_BLOCKS(PlannedKind.TEMPO, "Tempoblokken met pauze", "tempoblokken"),
    TEMPO_PROGRESSIVE(PlannedKind.TEMPO, "Progressief tempo", "progressief tempo"),
    TEMPO_RACE(PlannedKind.TEMPO, "Wedstrijdtempo", "wedstrijdtempo"),
    LONG_PROGRESSIVE(PlannedKind.LONG, "Progressieve lange duurloop", "progressieve lange duurloop"),
    LONG_BLOCKS(PlannedKind.LONG, "Lange duurloop met blok", "lange duurloop met blok"),
    ;

    companion object {
        /** The forms of one kind, in the order the plan form offers them. */
        fun of(kind: PlannedKind): List<PlannedForm> = entries.filter { it.kind == kind }

        /** The form posts the enum name; blank, unknown or a form of another kind means "no form". */
        fun parse(value: String?, kind: PlannedKind?): PlannedForm? =
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { v ->
                entries.firstOrNull { it.name == v && it.kind == kind }
            }
    }
}

/**
 * One line of an interval, tempo or long-run session: [reps] repetitions of [meters], each at a pace between
 * [paceFastSecondsPerKm] and [paceSlowSecondsPerKm] (either may be empty), with [recoverySeconds] of recovery after
 * every repetition. "6 × 400 m aan 3:50–3:55/km met 90 s pauze" is one step; a pyramid is several steps of one
 * repetition each, and a long-run block is one repetition of e.g. 6 km at 4:45/km.
 */
data class PlannedStep(
    val reps: Int,
    val meters: Double,
    val paceFastSecondsPerKm: Double? = null,
    val paceSlowSecondsPerKm: Double? = null,
    val recoverySeconds: Int? = null,
) {
    /** Fastest pace; a single bound counts as both. */
    val paceFast: Double? get() = paceFastSecondsPerKm ?: paceSlowSecondsPerKm
    val paceSlow: Double? get() = paceSlowSecondsPerKm ?: paceFastSecondsPerKm
    val hasPace: Boolean get() = paceFast != null
}

/** One repetition after a block of steps is unrolled: the unit the laps of the run are compared with. */
data class PlannedRep(
    val number: Int,
    val meters: Double,
    val paceFast: Double?,
    val paceSlow: Double?,
    val recoverySeconds: Int?,
)

/**
 * The steps are stored as one short text so the table needs one column: steps are separated by `;`, the fields of a
 * step by `,` in the order reps, metres, fast pace, slow pace, recovery (paces and recovery in seconds, empty when
 * unknown). `6,400,230,235,90;1,800,,,` is 6 × 400 m between 3:50 and 3:55 with 90 s rest, then one free 800 m.
 */
object PlannedSteps {
    const val MAX_STEPS = 12
    const val MAX_REPS = 50

    fun encode(steps: List<PlannedStep>): String? =
        steps.takeIf { it.isNotEmpty() }?.joinToString(";") { s ->
            listOf(
                s.reps.toString(), s.meters.roundToInt().toString(),
                s.paceFastSecondsPerKm?.roundToInt()?.toString().orEmpty(),
                s.paceSlowSecondsPerKm?.roundToInt()?.toString().orEmpty(),
                s.recoverySeconds?.toString().orEmpty(),
            ).joinToString(",")
        }

    fun decode(text: String?): List<PlannedStep> =
        text?.split(';')?.mapNotNull { part ->
            val f = part.split(',').map { it.trim() }
            val reps = f.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            val meters = f.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
            PlannedStep(
                reps, meters,
                f.getOrNull(2)?.toDoubleOrNull(), f.getOrNull(3)?.toDoubleOrNull(), f.getOrNull(4)?.toIntOrNull(),
            )
        }.orEmpty()
}

/**
 * One planned day. There is at most one plan per date; a rest day is an explicit plan.
 *
 * [targetPaceSecondsPerKm] is the single target pace the first version of the plan had; [paceFastSecondsPerKm] and
 * [paceSlowSecondsPerKm] are the band that replaced it (fastest and slowest acceptable pace). An old row with only a
 * single target still works: the band getters fall back to it.
 *
 * [steps] describe the structure of an interval, tempo or long-run session, each with its own pace band; [blockRepeat]
 * repeats the whole list ("4 × (400 m + 800 m)"). For a long run they are descriptive blocks (e.g. 6 km easy + 18 km
 * at marathon pace + 3 km easy), not repetitions to compare with laps. They are optional and only mean something when
 * the owner filled them in; the training assessment compares interval and tempo steps with what the laps show.
 * Nothing here is stored as a prescription.
 */
data class PlannedSession(
    val id: Long,
    val date: LocalDate,
    val kind: PlannedKind,
    val distanceKm: Double?,
    val note: String?,
    val targetPaceSecondsPerKm: Double? = null,
    val form: PlannedForm? = null,
    val paceFastSecondsPerKm: Double? = null,
    val paceSlowSecondsPerKm: Double? = null,
    val steps: List<PlannedStep> = emptyList(),
    val blockRepeat: Int = 1,
) {
    /**
     * Fastest acceptable pace of the whole session (lowest seconds per km). A plan-level band or an old single target
     * wins; else, for interval and tempo only, it is the fastest bound of the steps. Long-run blocks are descriptive.
     */
    val paceFast: Double?
        get() = paceFastSecondsPerKm ?: targetPaceSecondsPerKm
            ?: steps.takeIf { kind.stepsArePaceTarget }?.mapNotNull { it.paceFast }?.minOrNull()

    /** Slowest acceptable pace of the whole session. */
    val paceSlow: Double?
        get() = paceSlowSecondsPerKm ?: targetPaceSecondsPerKm
            ?: steps.takeIf { kind.stepsArePaceTarget }?.mapNotNull { it.paceSlow }?.maxOrNull()

    /** True only for a real band: two different bounds. A single target is compared as a point, as before. */
    val hasPaceBand: Boolean
        get() = paceFast != null && paceSlow != null && paceFast!! < paceSlow!!

    val hasPace: Boolean get() = paceFast != null || paceSlow != null

    /** The steps unrolled: every repetition of every step, repeated [blockRepeat] times, in running order. */
    val plannedReps: List<PlannedRep>
        get() {
            val out = mutableListOf<PlannedRep>()
            repeat(blockRepeat.coerceAtLeast(1)) {
                steps.forEach { s ->
                    repeat(s.reps) { out += PlannedRep(out.size + 1, s.meters, s.paceFast, s.paceSlow, s.recoverySeconds) }
                }
            }
            return out
        }

    /** Metres the repetitions cover; the recoveries and the warm-up are not in it. */
    val repsMeters: Double get() = plannedReps.sumOf { it.meters }

    /**
     * Kilometres this plan counts for: the total the owner filled in, else what the repetitions cover. A plan with
     * only "6 × 800 m" is 4,8 km, without pretending that the warm-up and cool-down are in it.
     */
    val plannedDistanceKm: Double?
        get() = distanceKm ?: repsMeters.takeIf { it > 0 }?.div(1000.0)
}

/** Storage of the weekly plan. The adapter lives in the runner module (an additive table, `ddl-auto: update`). */
interface PlanRepository {
    fun findBetween(from: LocalDate, to: LocalDate): List<PlannedSession>
    fun upsert(plan: PlannedSession): PlannedSession
    fun delete(date: LocalDate)

    /** Convenience for callers that only write kind, distance and note. */
    fun upsert(
        date: LocalDate,
        kind: PlannedKind,
        distanceKm: Double?,
        note: String?,
        targetPaceSecondsPerKm: Double? = null,
    ): PlannedSession = upsert(PlannedSession(0, date, kind, distanceKm, note, targetPaceSecondsPerKm))
}

/**
 * One place that turns the details of a planned session into the short Dutch line every page shows, so the plan page,
 * the week forecast and the training assessment never describe the same plan differently.
 */
object PlanDescription {
    /** "korte intervallen", "tempoblokken", or the kind itself when the owner chose no form. */
    fun label(plan: PlannedSession): String = plan.form?.shortLabel ?: plan.kind.label.lowercase()

    /** "6 × 400 m aan 3:50–3:55/km, pauze 90 s": one step. */
    fun stepText(step: PlannedStep): String {
        val head = if (step.reps > 1) "${step.reps} × ${meters(step.meters)}" else meters(step.meters)
        val pace = paceRange(step.paceFast, step.paceSlow)?.let { " aan $it/km" }.orEmpty()
        val rest = step.recoverySeconds?.takeIf { it > 0 }?.let { ", pauze ${duration(it)}" }.orEmpty()
        return head + pace + rest
    }

    /** All steps: "4 × (400 m aan 3:50/km + 800 m aan 4:05/km)", null when no steps were planned. */
    fun repsText(plan: PlannedSession): String? {
        if (plan.steps.isEmpty()) return null
        val body = plan.steps.joinToString(" + ") { stepText(it) }
        return if (plan.blockRepeat > 1) "${plan.blockRepeat} × ($body)" else body
    }

    /** "3:55–4:05/km", "4:10/km" or null without a plan-level pace target. */
    fun paceText(plan: PlannedSession): String? =
        paceRange(plan.paceFast, plan.paceSlow)?.let { "$it/km" }

    fun paceRange(fast: Double?, slow: Double?): String? = when {
        fast == null && slow == null -> null
        fast != null && slow != null && fast < slow -> "${PlanTargetPace.format(fast)}–${PlanTargetPace.format(slow)}"
        else -> PlanTargetPace.format(fast ?: slow)
    }

    /** The structure only, for a day card. The plan-level pace is left out when the steps carry their own. */
    fun details(plan: PlannedSession): String? {
        val stepsHavePace = plan.steps.any { it.hasPace }
        return listOfNotNull(repsText(plan), if (stepsHavePace) null else paceText(plan))
            .takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Label plus structure: "korte intervallen · 6 × 800 m aan 3:55–4:05/km". */
    fun full(plan: PlannedSession): String = listOfNotNull(label(plan), details(plan)).joinToString(" · ")

    /** "800 m", "1 km", "1,6 km"; rounded to 10 m like the rest of the app. */
    fun meters(meters: Double): String {
        val rounded = (meters / 10).roundToInt() * 10
        return when {
            rounded < 1000 -> "$rounded m"
            rounded % 1000 == 0 -> "${rounded / 1000} km"
            else -> Format.decimal(rounded / 1000.0, 1, unit = "km")
        }
    }

    /** "90 s", "2 min", "1:30 min": short enough to sit in one line. */
    fun duration(seconds: Int): String = when {
        seconds < 120 -> "$seconds s"
        seconds % 60 == 0 -> "${seconds / 60} min"
        else -> "${clock(seconds)} min"
    }

    /** "10:00" from a number of seconds. */
    fun clock(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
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
        val km = plan.plannedDistanceKm ?: return null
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
            plannedKm = plans.sumOf { it.plannedDistanceKm ?: 0.0 },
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
