package com.running.coach

import com.running.load.DayStatus
import com.running.load.LoadSession
import com.running.load.LoadStats
import com.running.load.OwnLevel
import com.running.load.SessionClass
import com.running.plan.PlanMath
import com.running.plan.PlanStatus
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * How the week is filled in. [OPTIMIZE_PLAN] keeps the owner's own plan per day and only checks it; [RECOMMEND]
 * ignores the own plan (races stay) and builds the week from the owner's measured habits.
 */
enum class WeeklyMode(val label: String) {
    RECOMMEND("Aanbevolen week"),
    OPTIMIZE_PLAN("Mijn plan volgen"),
}

/** How much the forecast of a day can be trusted. No percentages: the same three words as the rest of the app. */
enum class WeeklyConfidence(val label: String, val certainty: Int) {
    HIGH("hoog", 3),
    MEDIUM("middel", 2),
    LOW("laag", 1),
}

/** Where the content of one day comes from. A day without a registration is never presented as rest. */
enum class DaySource(val label: String) {
    DONE("Uitgevoerd"),
    REST("Rust"),
    PLAN_PAST("Plan"),
    TODAY("Vandaag"),
    FORECAST("Verwachting"),
    WHAT_IF("Wat-als"),
    UNAVAILABLE("Niet beschikbaar"),
    UNKNOWN("Onbekend"),
}

/** One day of the week: what was done, what was planned, what the coach recommends, and how sure that is. */
data class WeeklyPlanDay(
    val date: LocalDate,
    /** The kind to show. For a past day the measured training, otherwise the recommendation. Null when unknown. */
    val kind: AdviceKind?,
    /** The full daily advice for today and the days after it. Null for a day that already passed. */
    val advice: DailyAdvice?,
    /** The owner's own plan for this date, untouched. */
    val plan: PlannedSession?,
    /** The hypothetical session of a what-if scenario, when this is the scenario day. */
    val whatIf: PlannedSession?,
    val done: List<LoadSession>,
    val planStatus: PlanStatus,
    val source: DaySource,
    val confidence: WeeklyConfidence,
    /** True when the advice does not follow the owner's plan. */
    val changed: Boolean,
    val changeNote: String?,
) {
    val doneKm: Double get() = done.sumOf { it.distanceMeters } / 1000.0
    val isRest: Boolean get() = kind == AdviceKind.REST
    val isTraining: Boolean get() = kind != null && kind != AdviceKind.REST
}

/**
 * The totals of the week. A day without an estimate (for example a race whose distance is not known) does not hide
 * the whole week: the sums cover the days that do have an estimate and [daysWithoutEstimate] says how many do not.
 * Only when no training day has an estimate at all do the totals stay null.
 */
data class WeeklyStats(
    val runDays: Int,
    val restDays: Int,
    val qualityDays: Int,
    val minutesLow: Int?,
    val minutesHigh: Int?,
    val kmLow: Double?,
    val kmHigh: Double?,
    val longRunDate: LocalDate?,
    val raceDates: List<LocalDate>,
    /** Kilometres in the owner's own plan for the period, and the kilometres actually run. */
    val plannedKm: Double,
    val doneKm: Double,
    /** Training days without a distance or duration estimate; the totals are then a lower bound. */
    val daysWithoutEstimate: Int = 0,
) {
    /** True when the totals leave out at least one training day. */
    val totalsAreLowerBound: Boolean get() = daysWithoutEstimate > 0 && runDays > daysWithoutEstimate
}

/** A complete week or two weeks: the days, the totals, the confidence and the data warnings. Pure data. */
data class WeeklyPlan(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val today: LocalDate,
    val days: Int,
    val mode: WeeklyMode,
    val dayPlans: List<WeeklyPlanDay>,
    val stats: WeeklyStats,
    val confidence: WeeklyConfidence,
    val warnings: List<String>,
    /** Days in the period where the owner's plan was not executed. Nothing is moved to another day. */
    val missedDates: List<LocalDate>,
    /** Days where the advice differs from the owner's plan. */
    val changedDates: List<LocalDate>,
) {
    val todayPlan: WeeklyPlanDay? get() = dayPlans.firstOrNull { it.date == today }
}

/** A hypothetical change: one day gets another kind, or rest. It is never written to the plan table. */
data class WhatIf(val date: LocalDate, val kind: PlannedKind, val distanceKm: Double? = null) {
    fun asPlan(): PlannedSession = PlannedSession(-1L, date, kind, distanceKm, NOTE)

    companion object {
        const val NOTE = "wat-als"
    }
}

/**
 * Everything the [WeeklyPlanner] may use. [base] is the measured [CoachInput] of today, exactly as the daily advice
 * builds it; the planner never looks at raw data or calls an AI model.
 */
data class WeeklyInput(
    val base: CoachInput,
    val days: Int = WeeklyPlanner.WEEK_DAYS,
    val startDate: LocalDate = base.today.with(DayOfWeek.MONDAY),
    val mode: WeeklyMode = WeeklyMode.OPTIMIZE_PLAN,
    /** Every plan row in and just after the period. A race just after the period still counts for the race week. */
    val plans: List<PlannedSession> = emptyList(),
    /** The runs up to and including today. Used for the past days and as the measured history of the forecast. */
    val history: List<LoadSession> = emptyList(),
    /** Ids of the hard sessions ([com.running.load.HardSessions.ids]). */
    val hardIds: Set<Long> = emptySet(),
    /** Days on which the owner cannot train. */
    val unavailableDays: Set<LocalDate> = emptySet(),
    val whatIf: WhatIf? = null,
    /** Day statuses of the load analysis, so a day without a registration is never shown as rest. */
    val dayStatuses: Map<LocalDate, DayStatus> = emptyMap(),
)

/**
 * The planning layer above [DailyAdvisor]. It fills a week or two weeks with sessions, using the owner's own measured
 * rhythm for the distribution, and lets [DailyAdvisor] veto every single day (pain, race day, race week, recovery, an
 * interruption, insufficient data). It makes no daily decision of its own and invents no measurement: for a day after
 * today the recovery, the fatigue signals and the acute load window stay unknown, and the confidence says so.
 */
object WeeklyPlanner {
    const val WEEK_DAYS = 7
    const val EXTENDED_DAYS = 14
    const val MAX_DAYS = 14

    /** The recent weeks whose rhythm defines the week: the same window the easy-run averages use. */
    private const val RHYTHM_WEEKS = 8L

    /** Note on a session that the planner generated instead of the owner. No distance: the advisor derives it. */
    const val GENERATED_NOTE = "weekplanning"

    /**
     * A day the owner marked as unavailable is stored as an explicit rest day with this note, so the app needs no extra
     * table and the existing plan editor keeps working. It is an availability fact, not a training advice.
     */
    const val UNAVAILABLE_NOTE = "niet beschikbaar"

    /**
     * The rule names of the free choice in [DailyAdvisor]: the only advice the week distribution may turn into rest,
     * because the daily layer did not decide anything there. Everything else (pain, a race, recovery, the build-up
     * after a break, the owner's plan) keeps precedence.
     */
    private val FREE_RULES = setOf("rustig_vrij", "rustig_bij_hoog", "rustig_bij_frequentie", "kwaliteit_vrij", "lange_duurloop_vrij")

    fun plan(input: WeeklyInput): WeeklyPlan {
        val base = input.base
        val today = base.today
        val count = input.days.coerceIn(1, MAX_DAYS)
        val start = input.startDate
        val end = start.plusDays(count - 1L)
        val history = input.history.filter { it.isRun && !it.date.isAfter(today) }
        val plans = input.plans.filter { !it.date.isBefore(start) && !it.date.isAfter(end) }
        val races = input.plans.filter { it.kind == PlannedKind.RACE }
        val baseTarget = WeekTarget.of(base, history, input.hardIds, today)
        val weekTargets = HashMap<LocalDate, WeekTarget>()
        fun targetFor(d: LocalDate): WeekTarget = weekTargets.getOrPut(d.with(DayOfWeek.MONDAY)) {
            if (input.mode == WeeklyMode.RECOMMEND) baseTarget.fromPlan(d.with(DayOfWeek.MONDAY), plans) else baseTarget
        }
        val sim = ArrayList<SimRun>()
        val days = ArrayList<WeeklyPlanDay>(count)
        var todaySeen = history.any { it.date == today }

        var date = start
        while (!date.isAfter(end)) {
            val offset = ChronoUnit.DAYS.between(today, date).toInt()
            val ownerPlan = plans.firstOrNull { it.date == date }
            val whatIfPlan = input.whatIf?.takeIf { it.date == date }?.asPlan()
            val unavailable = date in input.unavailableDays
            val scenario = unavailable || whatIfPlan != null

            val day = when {
                offset < 0 -> pastDay(date, ownerPlan, history, input.dayStatuses, today)
                offset == 0 && !scenario -> todayDay(base, ownerPlan)
                else -> futureDay(
                    base, date, offset, input,
                    counters(date, input, history, sim),
                    weekPlan(date, input, plans, sim),
                    races, ownerPlan, whatIfPlan, unavailable, targetFor(date), end,
                )
            }
            days += day

            // The forecast of the following days assumes that the recommended run of this day really happens. A run
            // that is already in the history is not counted twice.
            if (offset >= 0 && day.isTraining) {
                if (offset > 0 || !todaySeen) {
                    sim += SimRun(date, day.kind!!, midKm(day.advice))
                    if (offset == 0) todaySeen = true
                }
            }
            date = date.plusDays(1)
        }

        val live = days.filter { !it.date.isBefore(today) }
        val stats = stats(days, today)
        return WeeklyPlan(
            startDate = start,
            endDate = end,
            today = today,
            days = count,
            mode = input.mode,
            dayPlans = days,
            stats = stats,
            // The week is as certain as its least certain day: one rough forecast makes the whole week an estimate.
            // A period that already ended has no forecast: its confidence comes from the measured days themselves.
            confidence = (live.ifEmpty { days }).minByOrNull { it.confidence.certainty }?.confidence
                ?: WeeklyConfidence.HIGH,
            warnings = warnings(base, start, count) + lowerBoundNote(stats),
            missedDates = days.filter { it.planStatus == PlanStatus.MISSED }.map { it.date },
            changedDates = days.filter { it.changed }.map { it.date },
        )
    }

    // ------------------------------------------------------------------ one day

    private fun todayDay(base: CoachInput, ownerPlan: PlannedSession?): WeeklyPlanDay {
        val advice = DailyAdvisor.recommend(base)
        val plan = ownerPlan ?: base.plan
        // Once the training of the day is in, the Daily Advisor closes the day with rest. The day itself is still
        // what was run, so the week counts and shows the measured kind instead of a rest day. A different session
        // than planned stays visible through PlanMath.status and the page's verdict.
        return WeeklyPlanDay(
            date = base.today, kind = advice.displayKind, advice = advice, plan = plan, whatIf = null,
            done = advice.done, planStatus = PlanMath.status(base.today, plan, advice.done, base.today),
            source = DaySource.TODAY, confidence = confidence(0, advice, base, DaySource.TODAY),
            changed = false, changeNote = null,
        )
    }

    private fun pastDay(
        date: LocalDate,
        plan: PlannedSession?,
        history: List<LoadSession>,
        statuses: Map<LocalDate, DayStatus>,
        today: LocalDate,
    ): WeeklyPlanDay {
        val done = history.filter { it.date == date }
        val status = statuses[date]
        val source = when {
            done.isNotEmpty() -> DaySource.DONE
            status == DayStatus.UNKNOWN -> DaySource.UNKNOWN
            plan != null -> DaySource.PLAN_PAST
            status == DayStatus.REST -> DaySource.REST
            status != null -> DaySource.DONE
            else -> DaySource.UNKNOWN
        }
        val kind = AdviceKind.doneKind(done) ?: plan?.let { AdviceKind.of(it.kind) }
            ?: if (status == DayStatus.REST) AdviceKind.REST else null
        return WeeklyPlanDay(
            date = date, kind = kind, advice = null,
            plan = plan, whatIf = null, done = done, planStatus = PlanMath.status(date, plan, done, today),
            // A day without a registration stays unknown, also after the fact: it never counts as a measured day.
            source = source,
            confidence = if (source == DaySource.UNKNOWN) WeeklyConfidence.LOW else WeeklyConfidence.HIGH,
            changed = false, changeNote = null,
        )
    }

    private fun futureDay(
        base: CoachInput,
        date: LocalDate,
        offset: Int,
        input: WeeklyInput,
        c: Counters,
        weekPlan: List<PlannedSession>,
        races: List<PlannedSession>,
        ownerPlan: PlannedSession?,
        whatIfPlan: PlannedSession?,
        unavailable: Boolean,
        target: WeekTarget,
        end: LocalDate,
    ): WeeklyPlanDay {
        // In the recommended week the owner's plan is no obligation, but it still gets a slot: it is the rhythm.
        val follows = ownerPlan != null && (input.mode == WeeklyMode.OPTIMIZE_PLAN || ownerPlan.kind == PlannedKind.RACE)
        val slot = if (unavailable || whatIfPlan != null || follows) null
        else template(date, c, target, end)
        val generated = (slot as? Slot.Run)?.let { PlannedSession(-1L, date, it.kind.planned, null, GENERATED_NOTE) }
        val requested = when {
            unavailable -> null
            whatIfPlan != null -> whatIfPlan
            // A race is a fact in both modes; a normal plan is only an obligation when the owner follows his plan.
            ownerPlan != null && (input.mode == WeeklyMode.OPTIMIZE_PLAN || ownerPlan.kind == PlannedKind.RACE) -> ownerPlan
            else -> generated
        }
        val rejected = requested?.let { reject(it, c, base) }
        val advisory = DailyAdvisor.recommend(
            context(base, date, offset, if (rejected == null) requested else null, weekPlan, races, c),
        )
        val advice = when {
            unavailable -> unavailableAdvice(date, ownerPlan, advisory)
            // A generated session still passes every daily check (the advisor can soften or reject it); only the why
            // changes, because the owner did not plan this session himself.
            generated != null && advisory.rule == "plan" -> weekAdvice(date, advisory, dayWord(offset))
            // A rest day from the week distribution only replaces a free choice, never a recovery, pain, a race week or
            // the build-up after an interruption: those stay the daily decision.
            slot == Slot.Rest && advisory.rule in FREE_RULES -> weekRestAdvice(date, advisory)
            else -> advisory
        }
        val planned = ownerPlan?.let { AdviceKind.of(it.kind) }
        val changed = input.mode == WeeklyMode.OPTIMIZE_PLAN && planned != null && planned != advice.kind
        val source = when {
            unavailable -> DaySource.UNAVAILABLE
            whatIfPlan != null -> DaySource.WHAT_IF
            offset == 0 -> DaySource.TODAY
            else -> DaySource.FORECAST
        }
        return WeeklyPlanDay(
            date = date, kind = advice.kind, advice = advice, plan = ownerPlan, whatIf = whatIfPlan,
            done = emptyList(),
            planStatus = PlanMath.status(date, ownerPlan, emptyList(), base.today),
            source = source, confidence = confidence(offset, advice, base, source),
            changed = changed,
            changeNote = rejected ?: if (advice.rule == "plan_aangepast") {
                advice.reasons.firstOrNull { it.tone == ReasonTone.KEY }?.detail
            } else null,
        )
    }

    /**
     * The week template: the owner's own rhythm, not a new training doctrine. The number of run days comes from the
     * median of the complete recent weeks, the number of quality sessions from the hard sessions of the last seven
     * days (capped by the rule of [DailyAdvisor]), and the long run from the owner's usual long run. The weekdays are
     * the ones the owner actually uses. A day with no room in the template is rest.
     */
    private fun template(date: LocalDate, c: Counters, t: WeekTarget, end: LocalDate): Slot {
        if (t.runs <= 0) return Slot.Skip
        val slots = t.runs - c.weekRuns
        if (slots <= 0) return Slot.Rest
        val last = minOf(date.with(DayOfWeek.MONDAY).plusDays(6), end)
        val left = ChronoUnit.DAYS.between(date, last).toInt() + 1
        val mustRun = slots >= left

        val longLeft = t.long - c.weekLong
        val longOk = longLeft > 0 && DailyAdvisor.longFits(c.daysSinceLong, c.daysSinceHard, t.requiredAfterLong, t.requiredAfterHard)
        val quality = t.plannedQuality[date.dayOfWeek] ?: DailyAdvisor.nextQuality(c.hardClass)
        val qualityLeft = t.quality - c.weekQuality
        val qualityOk = qualityLeft > 0 && quality != null &&
            DailyAdvisor.qualityFits(c.daysSinceHard, c.daysSinceLong, c.hardSessionsLast7, t.condition, t.requiredAfterHard)

        // Keep a slot free for a long run or a quality session that is still ahead in this week, so the easy runs of
        // the owner's usual days cannot use up the target before the anchor session is placed.
        fun dayDate(w: DayOfWeek) = date.with(DayOfWeek.MONDAY).plusDays((w.value - 1).toLong())
        fun ahead(w: DayOfWeek) = w.value > date.dayOfWeek.value && !dayDate(w).isAfter(end)
        val reserve = (if (longLeft > 0 && t.longDay != null && ahead(t.longDay)) 1 else 0) +
            minOf(qualityLeft, t.qualityDays.count { ahead(it) })

        // The owner's own training days, plus the last chance to reach the target of the week.
        val allowed = mustRun || (date.dayOfWeek in t.runDays && slots - reserve > 0)
        val kind = when {
            allowed && date.dayOfWeek == t.longDay && longOk -> Slot.Run(AdviceKind.LONG)
            allowed && date.dayOfWeek in t.qualityDays && qualityOk -> Slot.Run(quality!!)
            mustRun && longOk -> Slot.Run(AdviceKind.LONG)
            mustRun && qualityOk -> Slot.Run(quality!!)
            allowed -> Slot.Run(AdviceKind.EASY)
            else -> Slot.Rest
        }
        return kind
    }

    /** Why the owner's plan does not fit the week, or null when it does. Only hard sessions can be rejected. */
    private fun reject(plan: PlannedSession, c: Counters, base: CoachInput): String? {
        val kind = AdviceKind.of(plan.kind)
        if (kind == AdviceKind.RACE || !kind.isHard) return null
        val gapHard = DailyAdvisor.gapAfterHard(base.requiredAfterHard)
        val gapLong = DailyAdvisor.gapAfterLong(base.requiredAfterLong)
        val why = when {
            kind == AdviceKind.LONG && c.daysSinceLong != null && c.daysSinceLong < gapLong ->
                "je lange duurloop was ${ago(c.daysSinceLong)} en je eigen herstel vraagt $gapLong dagen."
            c.daysSinceHard != null && c.daysSinceHard < gapHard ->
                "je laatste harde training was ${ago(c.daysSinceHard)} en je eigen herstel vraagt $gapHard dagen."
            kind.isQuality && c.hardSessionsLast7 >= DailyAdvisor.MAX_QUALITY_LAST_7 ->
                "je deed in de laatste 7 dagen al ${c.hardSessionsLast7} harde trainingen."
            kind.isQuality && c.daysSinceLong != null && c.daysSinceLong < DailyAdvisor.MIN_DAYS_QUALITY_AFTER_LONG ->
                "je lange duurloop was ${ago(c.daysSinceLong)}."
            else -> return null
        }
        return "Je plan stond op ${plan.kind.label.lowercase()}, maar $why Daarom is deze dag opnieuw bekeken."
    }

    // ------------------------------------------------------------------ input for one day

    private fun context(
        base: CoachInput,
        date: LocalDate,
        offset: Int,
        plan: PlannedSession?,
        weekPlan: List<PlannedSession>,
        races: List<PlannedSession>,
        c: Counters,
    ): CoachInput {
        val common = base.copy(
            today = date,
            relativeDay = dayWord(offset),
            plan = plan,
            weekPlan = weekPlan,
            upcomingRacePlans = races,
            done = emptyList(),
            daysSinceHard = c.daysSinceHard,
            hardClass = c.hardClass,
            daysSinceLong = c.daysSinceLong,
            daysSinceRun = c.daysSinceRun,
            hardSessionsLast7 = c.hardSessionsLast7,
            runDaysLast7 = c.runDaysLast7,
            weekRuns = c.weekRuns,
            weekKm = c.weekKm,
            breakDays = c.breakDays,
            runsSinceBreak = c.runsSinceBreak,
        )
        if (offset == 0) return common
        // No measurement of a future day is invented: recovery, signals and the acute window are unknown from tomorrow.
        return common.copy(
            readiness = emptyList(),
            deviatingComponents = null,
            strongComponents = emptyList(),
            sleepShortfallMinutes = null,
            activeSignals = null,
            signalsWithData = 0,
            activeSignalNames = emptyList(),
            loadLevel = OwnLevel.UNKNOWN,
            load7 = null,
            loadDifferencePct = null,
        )
    }

    /** The owner's plan and the already recommended days of the same calendar week, for the week-wide checks. */
    private fun weekPlan(
        date: LocalDate,
        input: WeeklyInput,
        plans: List<PlannedSession>,
        sim: List<SimRun>,
    ): List<PlannedSession> {
        val start = date.with(DayOfWeek.MONDAY)
        val end = start.plusDays(6)
        val window = { d: LocalDate -> !d.isBefore(start) && !d.isAfter(end) }
        val own = plans.filter { window(it.date) }
            .filter { input.mode == WeeklyMode.OPTIMIZE_PLAN || it.kind == PlannedKind.RACE }
        val done = sim.filter { window(it.date) }
            .map { PlannedSession(-1L, it.date, it.kind.planned, it.km, null) }
        // What is recommended for a date is what will happen there; it wins over the owner's plan on the same date.
        return (done + own).distinctBy { it.date }
    }

    private fun counters(
        date: LocalDate,
        input: WeeklyInput,
        history: List<LoadSession>,
        sim: List<SimRun>,
    ): Counters {
        val base = input.base
        val runDates = (history.map { it.date } + sim.map { it.date }).distinct().sorted()
        val hards = history.filter { it.id in input.hardIds || it.cls.hardByClass }.map { it.date to it.cls } +
            sim.filter { it.kind.isHard }.map { it.date to (it.kind.sessionClass ?: SessionClass.RACE) }
        val longs = history.filter { it.cls == SessionClass.LONG }.map { it.date } +
            sim.filter { it.kind == AdviceKind.LONG }.map { it.date }
        val lastRun = runDates.lastOrNull { it.isBefore(date) }
        val lastHard = hards.filter { it.first.isBefore(date) }.maxByOrNull { it.first }
        val lastLong = longs.filter { it.isBefore(date) }.maxOrNull()
        val weekStart = date.with(DayOfWeek.MONDAY)
        val from7 = date.minusDays(6)
        val breakState = BreakState.of(runDates)
        fun inWeek(d: LocalDate) = !d.isBefore(weekStart) && !d.isAfter(date)
        return Counters(
            daysSinceRun = lastRun?.let { ChronoUnit.DAYS.between(it, date).toInt() },
            daysSinceHard = lastHard?.let { ChronoUnit.DAYS.between(it.first, date).toInt() },
            hardClass = lastHard?.second,
            daysSinceLong = lastLong?.let { ChronoUnit.DAYS.between(it, date).toInt() },
            hardSessionsLast7 = hards.map { it.first }.distinct().count { !it.isBefore(from7) && !it.isAfter(date) },
            runDaysLast7 = runDates.count { !it.isBefore(from7) && !it.isAfter(date) },
            weekRuns = runDates.count { inWeek(it) },
            weekKm = history.filter { inWeek(it.date) }.sumOf { it.distanceMeters / 1000.0 } +
                sim.filter { inWeek(it.date) }.sumOf { it.km ?: 0.0 },
            weekQuality = hards.map { it.first }.distinct().count { inWeek(it) },
            weekLong = longs.distinct().count { inWeek(it) },
            breakDays = breakState.breakDays,
            runsSinceBreak = breakState.runsSinceBreak,
        )
    }

    /** The week distribution chose rest, and the daily layer had no opinion of its own: the rest gets its own why. */
    private fun weekRestAdvice(date: LocalDate, seed: DailyAdvice): DailyAdvice = seed.copy(
        kind = AdviceKind.REST,
        minutesLow = null, minutesHigh = null, kmLow = null, kmHigh = null,
        lead = AdviceKind.REST.lead,
        reasons = listOf(
            AdviceReason(
                "Rustdag in de week",
                "Deze week heeft genoeg trainingen en deze dag houdt de zware dagen uit elkaar. Rust is dan de training.",
                ReasonTone.KEY,
            ),
        ),
        alternative = null,
        rule = "weekplanning_rust",
        tone = AdviceTone.OK,
        confidence = AdviceConfidence.NORMAL,
        planDiffers = false,
        date = date,
    )

    /** The relative-day wording in reason texts: today keeps "vandaag", any other day is neutral. */
    private fun dayWord(offset: Int): String = if (offset == 0) "vandaag" else "deze dag"

    /** A session generated by the week distribution: same advice, but the why is the week, not an owner's plan. */
    private fun weekAdvice(date: LocalDate, seed: DailyAdvice, relativeDay: String): DailyAdvice = seed.copy(
        reasons = listOf(
            AdviceReason(
                "Deze week",
                "${seed.kind.label} past $relativeDay in je gebruikelijke weekritme. De verdeling komt uit je eigen " +
                    "trainingsgeschiedenis; de dag zelf is opnieuw gecontroleerd.",
                ReasonTone.KEY,
            ),
        ) + seed.reasons.filter { it.tone != ReasonTone.KEY },
        rule = "weekplanning",
        date = date,
    )

    private fun unavailableAdvice(date: LocalDate, plan: PlannedSession?, seed: DailyAdvice): DailyAdvice = seed.copy(
        kind = AdviceKind.REST,
        minutesLow = null, minutesHigh = null, kmLow = null, kmHigh = null,
        lead = AdviceKind.REST.lead,
        reasons = listOf(
            AdviceReason(
                "Niet beschikbaar",
                "Je gaf aan dat je op deze dag niet kunt lopen. De rest van de week is daarop aangepast.",
                ReasonTone.KEY,
            ),
        ),
        alternative = null, rule = "niet_beschikbaar", tone = AdviceTone.OK, confidence = AdviceConfidence.NORMAL,
        planDiffers = plan != null && !plan.kind.isRest,
        date = date,
    )

    // ------------------------------------------------------------------ output helpers

    private fun stats(days: List<WeeklyPlanDay>, today: LocalDate): WeeklyStats {
        // Every day of the period counts: a past day contributes what was actually done, today and after the advice.
        // A training that was planned but not executed is not a training day, and unknown stays unknown.
        val running = days.filter { d ->
            d.isTraining && (!d.date.isBefore(today) || d.done.isNotEmpty())
        }
        val km = running.mapNotNull { kmRange(it, today) }
        val minutes = running.mapNotNull { minutesRange(it, today) }
        // A day without an estimate may not wipe out the week: the sums are then a lower bound and say so.
        val without = running.count { kmRange(it, today) == null || minutesRange(it, today) == null }
        return WeeklyStats(
            runDays = running.size,
            restDays = days.count { it.kind == AdviceKind.REST },
            qualityDays = running.count { it.kind == AdviceKind.TEMPO || it.kind == AdviceKind.INTERVAL },
            minutesLow = if (minutes.isEmpty()) null else minutes.sumOf { it.first },
            minutesHigh = if (minutes.isEmpty()) null else minutes.sumOf { it.second },
            kmLow = if (km.isEmpty()) null else km.sumOf { it.first },
            kmHigh = if (km.isEmpty()) null else km.sumOf { it.second },
            longRunDate = running.firstOrNull { it.kind == AdviceKind.LONG }?.date,
            raceDates = days.filter { it.kind == AdviceKind.RACE }.map { it.date },
            plannedKm = days.sumOf { it.plan?.plannedDistanceKm ?: 0.0 },
            doneKm = days.sumOf { it.doneKm },
            daysWithoutEstimate = without,
        )
    }

    /** A completed session counts its measured kilometres, also when it was run today; a future day uses its advice. */
    private fun kmRange(day: WeeklyPlanDay, today: LocalDate): Pair<Double, Double>? = when {
        !day.date.isAfter(today) && day.done.isNotEmpty() -> day.doneKm to day.doneKm
        day.date.isBefore(today) -> null
        else -> day.advice?.let { a ->
            if (a.kmLow != null && a.kmHigh != null) a.kmLow!! to a.kmHigh!! else null
        }
    }

    /** Same rule as [kmRange] for the measured moving time. */
    private fun minutesRange(day: WeeklyPlanDay, today: LocalDate): Pair<Int, Int>? = when {
        !day.date.isAfter(today) && day.done.isNotEmpty() ->
            (day.done.sumOf { it.movingSeconds } / 60.0).roundToInt().let { it to it }
        day.date.isBefore(today) -> null
        else -> day.advice?.let { a ->
            if (a.minutesLow != null && a.minutesHigh != null) a.minutesLow!! to a.minutesHigh!! else null
        }
    }

    /**
     * A total that leaves a training day out is a lower bound. Saying that is better than hiding the whole week because
     * one day (a race, for example) has no distance yet.
     */
    private fun lowerBoundNote(s: WeeklyStats): List<String> = if (!s.totalsAreLowerBound) emptyList() else {
        val days = s.daysWithoutEstimate
        listOf(
            "Voor ${if (days == 1) "1 trainingsdag" else "$days trainingsdagen"} is geen afstand of duur bekend; " +
                "het weektotaal is een ondergrens.",
        )
    }

    private fun confidence(
        offset: Int,
        advice: DailyAdvice?,
        base: CoachInput,
        source: DaySource,
    ): WeeklyConfidence {
        if (source == DaySource.UNAVAILABLE) return WeeklyConfidence.HIGH
        if (source == DaySource.UNKNOWN || advice == null) return WeeklyConfidence.LOW
        if (advice.confidence == AdviceConfidence.INSUFFICIENT) return WeeklyConfidence.LOW
        if (base.daysSinceRun == null && base.load7 == null) return WeeklyConfidence.LOW
        val limited = base.deviatingComponents == null || base.load7 == null
        return when {
            offset < 0 -> WeeklyConfidence.HIGH
            offset == 0 -> if (limited) WeeklyConfidence.MEDIUM else WeeklyConfidence.HIGH
            offset < WEEK_DAYS -> if (limited) WeeklyConfidence.LOW else WeeklyConfidence.MEDIUM
            else -> WeeklyConfidence.LOW
        }
    }

    private fun warnings(base: CoachInput, start: LocalDate, days: Int): List<String> = buildList {
        // Recovery is measured per day, so from tomorrow it is unknown, whatever today's measurement says.
        if (start.plusDays(days - 1L).isAfter(base.today)) {
            add("Voor de dagen na vandaag zijn er nog geen herstelmetingen: de planning gaat uit van je belasting, je geschiedenis en je eigen plan.")
        }
        if (base.load7 == null) {
            add("De laatste ${base.acuteDays} dagen zijn niet volledig bekend; de app vergelijkt je belasting daarom niet.")
        }
        if (base.daysSinceRun == null && base.load7 == null) {
            add("Er is nog te weinig trainingsgeschiedenis om een hele week te plannen.")
        }
        if (days > WEEK_DAYS) add("De tweede week is een vooruitblik: hoe verder weg, hoe minder zeker.")
        if (base.painAlert != null) {
            add("Je pijnregistratie geldt voor de hele week: zolang die er staat blijven dagen met pijn rust.")
        }
    }

    private fun midKm(advice: DailyAdvice?): Double? {
        val low = advice?.kmLow ?: return advice?.kmHigh
        val high = advice.kmHigh ?: return low
        return (low + high) / 2
    }

    private fun ago(days: Int): String = when (days) {
        0 -> "vandaag"
        1 -> "1 dag geleden"
        else -> "$days dagen geleden"
    }

    // ------------------------------------------------------------------ internal types

    private sealed class Slot {
        class Run(val kind: AdviceKind) : Slot()
        object Rest : Slot()
        object Skip : Slot()
    }

    private data class SimRun(val date: LocalDate, val kind: AdviceKind, val km: Double?)

    private data class Counters(
        val daysSinceRun: Int?,
        val daysSinceHard: Int?,
        val hardClass: SessionClass?,
        val daysSinceLong: Int?,
        val hardSessionsLast7: Int,
        val runDaysLast7: Int,
        val weekRuns: Int,
        val weekKm: Double,
        val weekQuality: Int,
        val weekLong: Int,
        val breakDays: Int?,
        val runsSinceBreak: Int,
    )

    /** The week's target from the owner's own rhythm, with the weekdays he actually uses for each kind. */
    private data class WeekTarget(
        val runs: Int,
        val quality: Int,
        val long: Int,
        val longDay: DayOfWeek?,
        val qualityDays: Set<DayOfWeek>,
        val runDays: Set<DayOfWeek>,
        val requiredAfterHard: Int?,
        val requiredAfterLong: Int?,
        val condition: com.running.race.RPart?,
        val plannedQuality: Map<DayOfWeek, AdviceKind> = emptyMap(),
    ) {
        /**
         * The recommended week follows the rhythm of the owner's own plan for that calendar week (how many runs, which
         * days are quality or long, which are rest) when at least two runs are planned; the daily checks still veto
         * every day. Without such a plan the rhythm from the history stays.
         */
        fun fromPlan(weekStart: LocalDate, plans: List<PlannedSession>): WeekTarget {
            val week = plans.filter {
                !it.date.isBefore(weekStart) && !it.date.isAfter(weekStart.plusDays(6)) &&
                    !it.kind.isRest && it.kind != PlannedKind.RACE
            }
            if (week.size < 2) return this
            val quality = week.filter { it.kind == PlannedKind.TEMPO || it.kind == PlannedKind.INTERVAL }
            val longs = week.filter { it.kind == PlannedKind.LONG }
            return copy(
                runs = week.size.coerceIn(1, 6),
                quality = quality.size,
                long = longs.size.coerceAtMost(1),
                longDay = longs.firstOrNull()?.date?.dayOfWeek,
                qualityDays = quality.map { it.date.dayOfWeek }.toSet(),
                runDays = week.map { it.date.dayOfWeek }.toSet(),
                plannedQuality = quality.associate { it.date.dayOfWeek to AdviceKind.of(it.kind) },
            )
        }

        companion object {
            fun of(base: CoachInput, history: List<LoadSession>, hardIds: Set<Long>, today: LocalDate): WeekTarget {
                val usual = base.usualRunDaysPerWeek?.roundToInt()
                val runs = (usual ?: base.runDaysLast7.takeIf { it > 0 } ?: base.weekRuns.takeIf { it > 0 } ?: 3)
                    .coerceIn(1, 6)
                // Quality comes from the owner's own rhythm per complete week, not from the last seven days: that window
                // is the daily rule (at most MAX_QUALITY_LAST_7 hard sessions), so using it as the weekly target made a
                // second quality session in one week impossible by construction. One hard session if he ever did one.
                val quality = if (base.hardClass == null) 0
                else usualQualityPerWeek(history, hardIds, today).coerceIn(1, DailyAdvisor.MAX_QUALITY_LAST_7)
                val long = if (base.usualLongMinutes != null && runs >= 3) 1 else 0
                val byRun = countsByWeekday(history)
                val byLong = countsByWeekday(history.filter { it.cls == SessionClass.LONG })
                val byHard = countsByWeekday(history.filter { it.cls.hardByClass })
                val longDay = byLong.entries.maxByOrNull { it.value }?.key
                val qualityDays = byHard.entries.sortedByDescending { it.value }.take(quality).map { it.key }.toSet()
                val runDays = byRun.entries.sortedByDescending { it.value }.take(runs).map { it.key }.toSet()
                return WeekTarget(
                    runs = runs,
                    quality = quality,
                    long = long,
                    longDay = longDay,
                    qualityDays = qualityDays,
                    runDays = runDays + setOfNotNull(longDay) + qualityDays,
                    requiredAfterHard = base.requiredAfterHard,
                    requiredAfterLong = base.requiredAfterLong,
                    condition = base.condition,
                )
            }

            /**
             * Median number of hard sessions in the weeks with at least one run, over the same recent window as the
             * run-day median. A week without any registration is left out (that week is not a measured zero), a week
             * with runs but no hard session counts as zero.
             */
            private fun usualQualityPerWeek(history: List<LoadSession>, hardIds: Set<Long>, today: LocalDate): Int {
                val thisWeek = today.with(DayOfWeek.MONDAY)
                val from = thisWeek.minusWeeks(RHYTHM_WEEKS)
                val past = history.filter { it.date.isBefore(thisWeek) && !it.date.isBefore(from) }
                val perWeek = past.groupBy { it.date.with(DayOfWeek.MONDAY) }
                    .map { (_, runs) ->
                        runs.filter { it.id in hardIds || it.cls.hardByClass }.map { it.date }.distinct().size
                    }
                return LoadStats.median(perWeek.map { it.toDouble() })?.roundToInt() ?: 1
            }

            /** Distinct run days per weekday, so two runs on one day count once. */
            private fun countsByWeekday(sessions: List<LoadSession>): Map<DayOfWeek, Int> =
                sessions.groupBy { it.date.dayOfWeek }.mapValues { (_, list) -> list.map { it.date }.distinct().size }
        }
    }
}
