package com.running.coach

import com.running.load.LoadSession
import com.running.load.LoadStats
import com.running.load.OwnLevel
import com.running.load.ReadinessLevel
import com.running.load.ReadinessType
import com.running.load.SessionClass
import com.running.load.TypeReadiness
import com.running.plan.PlanDescription
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.race.RPart
import com.running.race.RStance
import com.running.strava.analysis.Format
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The kind of training the daily advice can point at. It mirrors [PlannedKind] on purpose: planned, recommended and
 * done are three different views of the same day, and the page can compare them without a second vocabulary.
 */
enum class AdviceKind(
    val label: String,
    val planned: PlannedKind,
    val sessionClass: SessionClass?,
    /** One plain sentence: what the session feels like. */
    val lead: String,
) {
    REST("Rustdag", PlannedKind.REST, null, "Vandaag geen training. Rust is de training."),
    RECOVERY("Herstelloop", PlannedKind.RECOVERY, SessionClass.EASY, "Zeer rustig en kort. Geen tempo, geen heuvels."),
    EASY("Rustige duurloop", PlannedKind.EASY, SessionClass.EASY, "Rustig tempo, ontspannen inspanning. Je moet kunnen praten."),
    LONG("Lange duurloop", PlannedKind.LONG, SessionClass.LONG, "Rustig en lang. Bouw je duurvermogen zonder te jagen."),
    TEMPO("Tempo", PlannedKind.TEMPO, SessionClass.TEMPO, "Rustige warming-up, daarna een langere snellere blok, rustig uitlopen."),
    INTERVAL("Interval", PlannedKind.INTERVAL, SessionClass.INTERVAL, "Rustige warming-up, korte snelle herhalingen met rust ertussen, rustig uitlopen."),
    RACE("Wedstrijd", PlannedKind.RACE, SessionClass.RACE, "Wedstrijddag: start rustig en loop je eigen tempo."),
    ;

    val isQuality: Boolean get() = this == TEMPO || this == INTERVAL || this == RACE
    val isHard: Boolean get() = isQuality || this == LONG

    fun readinessType(): ReadinessType = when (this) {
        REST, RECOVERY, EASY -> ReadinessType.EASY
        LONG -> ReadinessType.LONG
        TEMPO -> ReadinessType.TEMPO
        INTERVAL -> ReadinessType.INTERVAL
        RACE -> ReadinessType.RACE
    }

    companion object {
        fun of(plan: PlannedKind): AdviceKind = when (plan) {
            PlannedKind.REST -> REST
            PlannedKind.RECOVERY -> RECOVERY
            PlannedKind.EASY -> EASY
            PlannedKind.LONG -> LONG
            PlannedKind.TEMPO -> TEMPO
            PlannedKind.INTERVAL -> INTERVAL
            PlannedKind.RACE -> RACE
            PlannedKind.OTHER -> EASY
        }

        /** The kind of the hardest training in a completed day; null when no run is known. One rule for every page. */
        fun doneKind(done: List<LoadSession>): AdviceKind? =
            when (done.filter { it.isRun }.maxByOrNull { it.cls.severity }?.cls) {
                SessionClass.RACE -> RACE
                SessionClass.INTERVAL -> INTERVAL
                SessionClass.TEMPO -> TEMPO
                SessionClass.LONG -> LONG
                SessionClass.EASY -> EASY
                else -> null
            }
    }
}

enum class AdviceTone { OK, ATTENTION, URGENT, UNKNOWN }

enum class AdviceConfidence { NORMAL, CAUTION, INSUFFICIENT }

/** What the owner can do instead when the recommended session feels too much. The type is fixed, the text explains it. */
enum class AlternativeKind(val label: String) {
    VERY_EASY("Korte, zeer rustige duurloop"),
    EASY("Rustige duurloop"),
    REST("Rust"),
}

/**
 * The lighter option that always belongs to one advice. It is derived from the advice itself, never from an AI model,
 * and it uses the same usual minutes and pace as the recommendation. When those are unknown, the duration and distance
 * stay empty: the app does not invent them.
 */
data class AdviceAlternative(
    val kind: AlternativeKind,
    val text: String,
    val minutesLow: Int? = null,
    val minutesHigh: Int? = null,
    val kmLow: Double? = null,
    val kmHigh: Double? = null,
) {
    val durationText: String?
        get() = when {
            minutesLow == null && minutesHigh == null -> null
            minutesHigh == null || minutesLow == minutesHigh -> "$minutesLow min"
            else -> "$minutesLow–$minutesHigh min"
        }

    val distanceText: String?
        get() = when {
            kmLow == null && kmHigh == null -> null
            kmHigh == null || abs(kmLow!! - kmHigh!!) < 0.05 -> one(kmLow!!) + " km"
            else -> one(kmLow!!) + "–" + one(kmHigh!!) + " km"
        }

    /** Compact line for the dashboard. */
    val summary: String
        get() = listOfNotNull(kind.label, distanceText, durationText).joinToString(" · ")

    private fun one(v: Double) = Format.decimal(v, 1)
}

enum class ReasonTone {
    /** The rule that decided the advice. */
    KEY,
    SUPPORT,
    CAUTION,
    INFO,
}

/** One line under "Waarom deze aanbeveling?". */
data class AdviceReason(val title: String, val detail: String, val tone: ReasonTone)

data class CoachGoal(
    val name: String?,
    val distanceMeters: Double,
    val date: LocalDate,
    val targetSeconds: Int?,
)

/**
 * Everything the deterministic rule engine may use. Every field is already computed elsewhere in the app: the load,
 * the recovery verdict, the readiness per session type, the plan, the goal and the pain journal. The engine never
 * looks at raw data and never calls an AI model.
 */
data class CoachInput(
    val today: LocalDate,
    /** The relative day used in reason texts; "vandaag" for the daily advice, a neutral phrase for another day. */
    val relativeDay: String = "vandaag",
    val plan: PlannedSession? = null,
    val weekPlan: List<PlannedSession> = emptyList(),
    /** Runs already done today. */
    val done: List<LoadSession> = emptyList(),
    /**
     * Race sessions in the owner's own plan that fall outside the current calendar week but still inside the race
     * horizon. Without this a race on Monday or Tuesday of next week would be invisible to the race week.
     */
    val upcomingRacePlans: List<PlannedSession> = emptyList(),
    val readiness: List<TypeReadiness> = emptyList(),
    /** Recovery values outside the own norm, or null when the summary is not available. Zero means measured and fine. */
    val deviatingComponents: Int? = null,
    val strongComponents: List<String> = emptyList(),
    val sleepShortfallMinutes: Double? = null,
    val activeSignals: Int? = null,
    val signalsWithData: Int = 0,
    val activeSignalNames: List<String> = emptyList(),
    val loadLevel: OwnLevel = OwnLevel.UNKNOWN,
    val load7: Double? = null,
    val loadDifferencePct: Double? = null,
    val daysSinceHard: Int? = null,
    val hardClass: SessionClass? = null,
    /** The owner's own recovery time after the last hard class, in mornings, when known. */
    val requiredAfterHard: Int? = null,
    val daysSinceLong: Int? = null,
    val requiredAfterLong: Int? = null,
    val daysSinceRun: Int? = null,
    /** False when some days since the last run are unknown: then the gap is not proof of an interruption. */
    val gapKnown: Boolean = true,
    val gapUnknownDays: Int = 0,
    /**
     * Length in days of the interruption that ended just before the current run streak, or null when there was no
     * interruption. Together with [runsSinceBreak] this keeps the first runs after a break a calm build-up even after
     * the last-run gap itself is gone.
     */
    val breakDays: Int? = null,
    /** Distinct run days since [breakDays]. Zero when there is no recent interruption. */
    val runsSinceBreak: Int = 0,
    val hardSessionsLast7: Int = 0,
    val runDaysLast7: Int = 0,
    val weekRuns: Int = 0,
    val weekKm: Double = 0.0,
    val usualRunDaysPerWeek: Double? = null,
    val usualEasyMinutes: Double? = null,
    val usualLongMinutes: Double? = null,
    val usualEasyPaceSecPerKm: Double? = null,
    val goal: CoachGoal? = null,
    /** The shared condition verdict ([com.running.race.RaceReadiness.condition]). */
    val condition: RPart? = null,
    /** The worst recent pain row, already turned into [painAlert] or [painNote] by the runner. */
    val painAlert: String? = null,
    val painSeverity: Int? = null,
    val painNote: String? = null,
    /** Window sizes actually used, so the reason texts never hard-code 7 or 28. */
    val acuteDays: Int = 7,
    val chronicDays: Int = 28,
)

/** The one recommendation for a day, with the evidence behind it and the alternative the owner may choose. */
data class DailyAdvice(
    val date: LocalDate,
    val kind: AdviceKind,
    val minutesLow: Int?,
    val minutesHigh: Int?,
    val kmLow: Double?,
    val kmHigh: Double?,
    val lead: String,
    val reasons: List<AdviceReason>,
    val alternative: AdviceAlternative?,
    /** Short name of the rule that decided, for the method section and tests. */
    val rule: String,
    val tone: AdviceTone,
    val confidence: AdviceConfidence,
    val planDiffers: Boolean,
    val plan: PlannedSession?,
    val done: List<LoadSession>,
    val goal: CoachGoal?,
    val daysToGoal: Long?,
    val warnings: List<String>,
) {
    val durationText: String?
        get() = when {
            minutesLow == null && minutesHigh == null -> null
            minutesHigh == null || minutesLow == minutesHigh -> "$minutesLow min"
            else -> "$minutesLow–$minutesHigh min"
        }

    val distanceText: String?
        get() = when {
            kmLow == null && kmHigh == null -> null
            kmHigh == null || abs(kmLow!! - kmHigh!!) < 0.05 -> one(kmLow!!) + " km"
            else -> one(kmLow!!) + "–" + one(kmHigh!!) + " km"
        }

    /** The line under the headline: duration and distance when the app knows an own pace. */
    val summary: String?
        get() = listOfNotNull(distanceText, durationText).joinToString(" · ").ifBlank { null }

    /**
     * The day's training kind for display. The Daily Advisor closes a day after the run with rest (the rest of the
     * day is recovery), but the day itself is what was run: the week, calendar and Today page show that measured kind.
     */
    val displayKind: AdviceKind
        get() = if (rule == "training_al_gedaan") AdviceKind.doneKind(done) ?: kind else kind

    private fun one(v: Double) = Format.decimal(v, 1)
}

/**
 * Deterministic daily training logic. The order is deliberate and always the same:
 *
 * 1. already trained today; 2. pain; 3. not enough history; 4. race day; 5. poor recovery; 6. return after an
 * interruption; 7. the race week; 8. the owner's plan for today; 9. a free choice (long run, quality, easy).
 *
 * Every threshold is an app rule, named in [rule]. The engine produces the advice; an AI model may explain it
 * afterwards, but it never decides the intensity.
 */
object DailyAdvisor {
    /**
     * Version of the deterministic rules below. Stored with every daily snapshot so an earlier recommendation can
     * be told apart from one made after a rule change, without changing any rule or outcome here.
     */
    const val VERSION = "daily-advisor-v1"

    const val PAIN_ALERT_SEVERITY = 7
    const val PAIN_NOTE_SEVERITY = 4
    const val SLEEP_SHORTFALL_MINUTES = 60.0
    const val MANY_SIGNALS = 3
    const val SOME_SIGNALS = 2
    const val RETURN_RECOVERY_DAYS = 14
    const val SHORT_BREAK_DAYS = 7
    /** The first runs after a short break stay easy; a long break earns one extra calm run before intensity returns. */
    const val RETURN_BUILDUP_RUNS = 3
    const val RETURN_BUILDUP_RUNS_LONG = 4
    const val RACE_WEEK_DAYS = 7
    const val FREE_LONG_DAYS = 6
    const val MIN_DAYS_AFTER_HARD = 2
    const val MAX_QUALITY_LAST_7 = 2
    const val MIN_DAYS_AFTER_LONG = 5

    /** A quality session needs at least one calm day after a long run: never two heavy days in a row. */
    const val MIN_DAYS_QUALITY_AFTER_LONG = 2

    // ------------------------------------------------------------------ shared checks

    /*
     * The checks below are the ones [recommend] already uses. The Weekly Planner calls the same functions instead of
     * repeating the thresholds, so a day can never be "too soon" on one page and fine on the other.
     */

    /** The owner's own recovery time after a hard session, with the fixed fallback when that time is unknown. */
    fun gapAfterHard(requiredAfterHard: Int?): Int =
        maxOf(requiredAfterHard ?: MIN_DAYS_AFTER_HARD, MIN_DAYS_AFTER_HARD)

    /** The owner's own recovery time after a long run, with the fixed floor when that time is unknown. */
    fun gapAfterLong(requiredAfterLong: Int?): Int =
        maxOf(requiredAfterLong ?: MIN_DAYS_AFTER_LONG, MIN_DAYS_AFTER_LONG)

    /** The quality type that alternates with the last hard session: after intervals a tempo, after a tempo intervals. */
    fun nextQuality(hardClass: SessionClass?): AdviceKind? = when (hardClass) {
        SessionClass.INTERVAL -> AdviceKind.TEMPO
        SessionClass.TEMPO -> AdviceKind.INTERVAL
        SessionClass.RACE -> AdviceKind.TEMPO
        else -> null
    }

    /**
     * Whether a quality session fits the recent history, apart from today's readiness and the plan: enough days since
     * the last hard session, no third quality inside seven days, not right after a long run, and no condition trend
     * against it. The readiness check stays in [recommend], because it needs today's measurement.
     */
    fun qualityFits(
        daysSinceHard: Int?,
        daysSinceLong: Int?,
        hardSessionsLast7: Int,
        condition: RPart?,
        requiredAfterHard: Int?,
    ): Boolean {
        if (hardSessionsLast7 >= MAX_QUALITY_LAST_7) return false
        if (condition?.stance == RStance.AGAINST) return false
        if (daysSinceLong != null && daysSinceLong < MIN_DAYS_QUALITY_AFTER_LONG) return false
        val days = daysSinceHard ?: return false
        return days >= gapAfterHard(requiredAfterHard)
    }

    /** Whether a long run fits the recent history: not right after a hard session and not too soon after a long one. */
    fun longFits(daysSinceLong: Int?, daysSinceHard: Int?, requiredAfterLong: Int?, requiredAfterHard: Int?): Boolean {
        if (daysSinceLong != null && daysSinceLong < gapAfterLong(requiredAfterLong)) return false
        return daysSinceHard == null || daysSinceHard >= gapAfterHard(requiredAfterHard)
    }

    fun recommend(i: CoachInput): DailyAdvice {
        val today = i.today
        val goalDays = i.goal?.let { ChronoUnit.DAYS.between(today, it.date) }
        // Several races in one week stay one race week: only the nearest race decides, so a second race does not start
        // a second taper. A race in the owner's own plan counts too, also when it falls in next week but still within
        // the race horizon.
        val plannedRaceDays = (i.weekPlan + i.upcomingRacePlans)
            .filter { it.kind == PlannedKind.RACE && it.date.isAfter(today) }
            .map { ChronoUnit.DAYS.between(today, it.date) }
            .distinct()
        val raceDays = (listOfNotNull(goalDays?.takeIf { it > 0 }) + plannedRaceDays)
            .filter { it in 1..RACE_WEEK_DAYS.toLong() }
            .minOrNull()
        val done = i.done.filter { it.isRun }
        val warnings = ArrayList<String>()

        if (i.deviatingComponents == null) {
            warnings += "Geen recente Garmin-herstelmetingen: het advies leunt op je belasting, je planning en je eigen invoer."
        }
        if (i.load7 == null) {
            warnings += "De laatste ${i.acuteDays} dagen zijn niet volledig bekend, dus de app vergelijkt je belasting niet."
        }
        if (!i.gapKnown && i.gapUnknownDays > 0) {
            warnings += "Tussen je laatste run en vandaag ${if (i.gapUnknownDays == 1) "is 1 dag" else "zijn ${i.gapUnknownDays} dagen"} onbekend: het kan zijn dat je in die periode wel liep."
        }
        if (i.condition?.stance == RStance.UNKNOWN) {
            warnings += "Over je conditietrend zegt de app nog niets: daarvoor zijn te weinig indicatoren met een oordeel."
        }

        // 1. The training of the day is already in.
        if (done.isNotEmpty()) {
            val km = done.sumOf { it.distanceMeters } / 1000.0
            val minutes = (done.sumOf { it.movingSeconds } / 60.0).roundToInt()
            val names = done.joinToString(", ") { it.name }
            val key = AdviceReason(
                "Training al gedaan",
                "Je deed vandaag al $names (${one(km)} km, $minutes min). De rest van de dag is herstel.",
                ReasonTone.KEY,
            )
            return finish(
                i, AdviceKind.REST, null, null, null, null, "training_al_gedaan",
                tone = if (i.painAlert != null) AdviceTone.URGENT else toneForRecovery(i),
                confidence = if (i.painAlert != null) AdviceConfidence.CAUTION else AdviceConfidence.NORMAL,
                key = listOfNotNull(key, painReason(i)),
                extras = listOfNotNull(recoveryReason(i), loadReason(i), planReason(i), goalReason(i, goalDays)),
                planDiffers = false, warnings = warnings,
            ).copy(lead = "Je training van vandaag is al binnen. De rest van de dag is herstel.")
        }

        // 2. Pain outranks every training plan.
        if (i.painAlert != null) {
            return finish(
                i, AdviceKind.REST, null, null, null, null, "pijn",
                tone = if ((i.painSeverity ?: 0) >= PAIN_ALERT_SEVERITY) AdviceTone.URGENT else AdviceTone.ATTENTION,
                confidence = AdviceConfidence.CAUTION,
                key = listOfNotNull(painReason(i)),
                extras = listOfNotNull(recoveryReason(i), loadReason(i), planReason(i)),
                planDiffers = i.plan != null && !i.plan.kind.isRest, warnings = warnings,
            )
        }

        // 3. No usable history yet.
        if (i.daysSinceRun == null && i.load7 == null && i.deviatingComponents == null) {
            val key = AdviceReason(
                "Nog te weinig geschiedenis",
                "De app heeft nog geen run met belasting, geen herstelmeting en geen volledige week. Begin rustig en bouw pas daarna op.",
                ReasonTone.KEY,
            )
            return finish(
                i, AdviceKind.EASY, 20, 30, null, null, "opbouw",
                tone = AdviceTone.UNKNOWN, confidence = AdviceConfidence.INSUFFICIENT,
                key = listOf(key), extras = emptyList(), planDiffers = false, warnings = warnings,
            )
        }

        // 4. Race day. A race in the owner's own plan counts too: a second race in the same week must not be turned
        // into a training day by the race week of the goal race.
        val plannedRace = i.plan?.takeIf { it.kind == PlannedKind.RACE }
        if ((goalDays != null && goalDays == 0L) || plannedRace != null) {
            val raceKm = plannedRace?.distanceKm
                ?: i.goal?.takeIf { goalDays == 0L }?.let { it.distanceMeters / 1000.0 }
            val key = if (goalDays == 0L && i.goal != null) {
                AdviceReason(
                    "Wedstrijddag",
                    "Vandaag staat ${goalName(i.goal!!)} op de planning. Start rustig en loop je eigen tempo.",
                    ReasonTone.KEY,
                )
            } else {
                AdviceReason(
                    "Wedstrijddag",
                    "Vandaag staat een wedstrijd in je eigen planning. Start rustig en loop je eigen tempo.",
                    ReasonTone.KEY,
                )
            }
            return finish(
                i, AdviceKind.RACE, null, null, raceKm, raceKm, "wedstrijddag",
                tone = AdviceTone.OK, confidence = AdviceConfidence.NORMAL,
                key = listOf(key), extras = listOfNotNull(loadReason(i), recoveryReason(i), conditionReason(i), planReason(i)),
                planDiffers = i.plan != null && AdviceKind.of(i.plan.kind) != AdviceKind.RACE, warnings = warnings,
            )
        }

        // 5. Recovery first: a strongly reduced recovery asks for rest, two deviating values, a short night or three
        // active signals ask for a recovery run. All thresholds come from the shared recovery analysis.
        if (recoveryIsPoor(i)) {
            val strong = i.strongComponents.isNotEmpty()
            val kind = if (strong) AdviceKind.REST else AdviceKind.RECOVERY
            val key = if (strong) {
                AdviceReason(
                    "Sterk verminderd herstel",
                    "Je herstel is sterk verminderd: ${i.strongComponents.joinToString(", ")}. " +
                        "Vandaag is rust de training; een herstelloop zou de prikkel alleen maar verlengen.",
                    ReasonTone.KEY,
                )
            } else {
                (recoveryReason(i) ?: AdviceReason("Herstel", "Je herstel vraagt vandaag rust.", ReasonTone.KEY))
                    .copy(tone = ReasonTone.KEY)
            }
            return finish(
                i, kind, if (strong) null else 20, if (strong) null else 30, null, null, "herstel",
                tone = AdviceTone.ATTENTION, confidence = AdviceConfidence.CAUTION,
                key = listOf(key),
                extras = listOfNotNull(signalsReason(i), loadReason(i), planReason(i), goalReason(i, goalDays)),
                planDiffers = i.plan != null && AdviceKind.of(i.plan.kind) != kind, warnings = warnings,
            )
        }

        // 6. Coming back after an interruption. An unknown day in the gap is stated, and makes the advice cautious. A
        // short break gets a different build-up than a long one, and training that already resumed is in daysSinceRun.
        // A break also stays visible after the last-run gap is gone: the first runs after it are still a build-up, so
        // two or three calm runs cannot reopen quality or the long run. That uses the real run history, not a new
        // capacity estimate. The load before the break is deliberately not projected forward: it says what the runner
        // could do then, not what is safe now. The break length and the current recovery and load analyses decide.
        val gap = i.daysSinceRun
        if (gap != null) {
            val firstDayAfterBreak = gap >= SHORT_BREAK_DAYS
            // A nearby race keeps its own rule; the returning build-up must never turn a race-week rest into a run.
            val returning = !firstDayAfterBreak && raceDays == null && i.breakDays != null &&
                i.breakDays >= SHORT_BREAK_DAYS && i.runsSinceBreak < requiredBuildUpRuns(i.breakDays)
            // The last two days before a race are rest, also on the first day back from a break. The rest rule wins
            // there; for a race further away the safer build-up stays.
            val raceRest = raceDays != null && raceDays <= 2
            if ((firstDayAfterBreak || returning) && !raceRest) {
                val longBreak = if (returning) i.breakDays!! >= RETURN_RECOVERY_DAYS else gap >= RETURN_RECOVERY_DAYS
                // The first day after a long break is a recovery run; the following build-up days are short easy runs.
                val kind = if (longBreak && !returning) AdviceKind.RECOVERY else AdviceKind.EASY
                val key = if (returning) {
                    val runs = if (i.runsSinceBreak == 1) "1 run" else "${i.runsSinceBreak} runs"
                    AdviceReason(
                        "Na een onderbreking",
                        "Je bent terug aan het opbouwen na een onderbreking van ${i.breakDays} dagen. " +
                            "Je deed sindsdien $runs; houd het nog even rustig voor je weer intensiteit toevoegt.",
                        ReasonTone.KEY,
                    )
                } else {
                    val breakText = if (longBreak) "een langere onderbreking" else "een korte onderbreking"
                    AdviceReason(
                        "Na een onderbreking",
                        "Je laatste run was $gap dagen geleden: $breakText" +
                            (if (i.gapKnown) "" else " (met ${i.gapUnknownDays} onbekende ${if (i.gapUnknownDays == 1) "dag" else "dagen"} ertussen)") +
                            ". Bouw rustig op en zoek nog geen intensiteit.",
                        ReasonTone.KEY,
                    )
                }
                return finish(
                    i, kind, if (kind == AdviceKind.RECOVERY) 20 else 25, if (kind == AdviceKind.RECOVERY) 30 else 40,
                    null, null, "na_onderbreking",
                    tone = AdviceTone.ATTENTION, confidence = AdviceConfidence.CAUTION,
                    key = listOf(key), extras = listOfNotNull(loadReason(i), recoveryReason(i), planReason(i), goalReason(i, goalDays)),
                    planDiffers = i.plan != null && AdviceKind.of(i.plan.kind) != kind, warnings = warnings,
                )
            }
        }

        // 7. The race week of the nearest race. The last two days are rest; earlier in the week an easy run keeps the
        // legs awake. This also covers a race that only exists in the owner's own plan.
        if (raceDays != null) {
            val rest = raceDays <= 2
            val key = AdviceReason(
                if (rest) "Wedstrijd over $raceDays ${if (raceDays == 1L) "dag" else "dagen"}" else "Wedstrijdweek",
                if (rest) "Je wedstrijd is heel dichtbij. Rust en korte, rustige beweging zijn nu belangrijker dan trainingsprikkels."
                else "Je wedstrijd is over $raceDays dagen. Houd het rustig: geen zware training meer, wel de benen wakker houden.",
                ReasonTone.KEY,
            )
            return finish(
                i, if (rest) AdviceKind.REST else AdviceKind.EASY,
                if (rest) null else 30, if (rest) null else 40, null, null, if (rest) "wedstrijdweek_rust" else "wedstrijdweek",
                tone = AdviceTone.OK, confidence = AdviceConfidence.NORMAL,
                key = listOf(key), extras = listOfNotNull(recoveryReason(i), loadReason(i), goalReason(i, goalDays), planReason(i)),
                planDiffers = i.plan != null && AdviceKind.of(i.plan.kind) != (if (rest) AdviceKind.REST else AdviceKind.EASY), warnings = warnings,
            )
        }

        // 8. The owner's own plan for today. It is followed unless the recovery says otherwise.
        val plan = i.plan
        if (plan != null) {
            return fromPlan(i, plan, warnings)
        }

        // 9. No plan: a long run or a quality session only when every check says it fits, otherwise an easy run.
        val free = freeChoice(i)
        return finish(
            i, free.kind, free.minutesLow, free.minutesHigh, null, null, free.rule,
            tone = free.tone, confidence = free.confidence,
            key = listOfNotNull(free.reason, loadReason(i)),
            extras = listOfNotNull(
                free.support, recoveryReason(i), timingReason(i, free.kind), signalsReason(i),
                frequencyReason(i), conditionReason(i), goalReason(i, goalDays), planReason(i),
            ),
            planDiffers = false, warnings = warnings,
        )
    }

    // ------------------------------------------------------------------ plan

    private fun fromPlan(i: CoachInput, plan: PlannedSession, warnings: List<String>): DailyAdvice {
        if (plan.kind.isRest) {
            val key = AdviceReason("Rust gepland", "Je hebt ${i.relativeDay} een rustdag gepland.", ReasonTone.KEY)
            return finish(
                i, AdviceKind.REST, null, null, null, null, "plan_rust",
                tone = toneForRecovery(i), confidence = AdviceConfidence.NORMAL,
                key = listOf(key), extras = listOfNotNull(loadReason(i), recoveryReason(i), signalsReason(i), conditionReason(i), goalReason(i, goalDays(i))),
                planDiffers = false, warnings = warnings,
            )
        }

        val kind = AdviceKind.of(plan.kind)
        val type = kind.readinessType()
        val level = level(i, type)
        val against = againstParts(i, type)
        val planned = plannedText(plan)

        if (kind.isHard && level == ReadinessLevel.MANY) {
            val easy = if (plan.kind == PlannedKind.LONG) AdviceKind.EASY else AdviceKind.RECOVERY
            val key = AdviceReason(
                "Je plan wijkt af van je herstel",
                "Je plan staat op $planned, maar ${against.size} tegensignalen voor ${type.label.lowercase()} pleiten er vandaag tegen.",
                ReasonTone.KEY,
            )
            return finish(
                i, easy,
                if (easy == AdviceKind.RECOVERY) 20 else 30, if (easy == AdviceKind.RECOVERY) 30 else 45,
                null, null, "plan_aangepast",
                tone = AdviceTone.ATTENTION, confidence = AdviceConfidence.CAUTION,
                key = listOf(key) + against.map { partReason(it, ReasonTone.CAUTION) },
                extras = listOfNotNull(recoveryReason(i), loadReason(i), signalsReason(i), goalReason(i, goalDays(i))),
                planDiffers = true, warnings = warnings,
            )
        }

        val key = AdviceReason(
            "Je eigen planning",
            "Je hebt ${i.relativeDay} $planned gepland." + if (level == ReadinessLevel.NONE) " De controles voor ${type.label.lowercase()} geven geen tegensignaal." else "",
            ReasonTone.KEY,
        )
        val caution = against.map { partReason(it, ReasonTone.CAUTION) }
        val confidence = if (against.isNotEmpty()) AdviceConfidence.CAUTION else AdviceConfidence.NORMAL
        return finish(
            i, kind,
            if (kind == AdviceKind.RECOVERY) 20 else null,
            if (kind == AdviceKind.RECOVERY) 30 else null,
            plan.distanceKm, plan.distanceKm, "plan",
            tone = if (against.isNotEmpty()) AdviceTone.ATTENTION else toneForRecovery(i),
            confidence = confidence,
            key = listOf(key) + caution,
            extras = listOfNotNull(recoveryReason(i), loadReason(i), timingReason(i, kind), signalsReason(i), conditionReason(i), goalReason(i, goalDays(i))),
            planDiffers = false, warnings = warnings,
        )
    }

    // ------------------------------------------------------------------ free choice

    private data class FreeChoice(
        val kind: AdviceKind,
        val rule: String,
        val reason: AdviceReason?,
        val support: AdviceReason?,
        val minutesLow: Int?,
        val minutesHigh: Int?,
        val tone: AdviceTone,
        val confidence: AdviceConfidence,
    )

    private fun freeChoice(i: CoachInput): FreeChoice {
        val laterQuality = i.weekPlan.any {
            it.date.isAfter(i.today) && (it.kind == PlannedKind.TEMPO || it.kind == PlannedKind.INTERVAL || it.kind == PlannedKind.RACE)
        }
        val laterLong = i.weekPlan.any { it.date.isAfter(i.today) && it.kind == PlannedKind.LONG }

        // A high own load or several active signals still allow a run, but not a hard one.
        if (i.loadLevel == OwnLevel.HIGH || (i.activeSignals ?: 0) >= SOME_SIGNALS) {
            val key = AdviceReason(
                "Geen zware prikkel vandaag",
                if (i.loadLevel == OwnLevel.HIGH) "Je belasting van de laatste ${i.acuteDays} dagen is hoog voor jou."
                else "${i.activeSignals} vermoeidheidssignalen zijn actief.",
                ReasonTone.KEY,
            )
            return FreeChoice(AdviceKind.EASY, "rustig_bij_hoog", key, null, 30, 45, AdviceTone.ATTENTION, AdviceConfidence.CAUTION)
        }

        // Already more days than usual this week: the extra day is a calm one, not a new stimulus.
        if (moreRunsThanUsual(i)) {
            val key = AdviceReason(
                "Je liep deze week al vaker dan gewoonlijk",
                "Deze week staan er ${i.weekRuns} runs (${one(i.weekKm)} km). Je liep de laatste weken gemiddeld " +
                    "${one(i.usualRunDaysPerWeek!!)} dagen per week, dus vandaag hoeft er geen prikkel bij.",
                ReasonTone.KEY,
            )
            val range = easyRange(i)
            return FreeChoice(AdviceKind.EASY, "rustig_bij_frequentie", key, null, range?.first, range?.second, AdviceTone.ATTENTION, AdviceConfidence.NORMAL)
        }

        // The long run comes first when it is due: it is the anchor of the week. It is never stacked on a hard session.
        val longLevel = level(i, ReadinessType.LONG)
        val hardTooRecent = hardTooRecent(i)
        val longDue = i.usualLongMinutes != null && i.daysSinceLong != null &&
            i.daysSinceLong >= FREE_LONG_DAYS &&
            (i.requiredAfterLong == null || i.daysSinceLong >= maxOf(i.requiredAfterLong, MIN_DAYS_AFTER_LONG)) &&
            longLevel == ReadinessLevel.NONE && !laterLong && !hardTooRecent
        if (longDue) {
            val key = AdviceReason(
                "Lange duurloop is aan de beurt",
                "Je laatste lange duurloop was ${i.daysSinceLong} dagen geleden. Er staat geen lange duurloop meer gepland deze week en de controles geven geen tegensignaal.",
                ReasonTone.KEY,
            )
            val range = longRange(i)!!
            return FreeChoice(AdviceKind.LONG, "lange_duurloop_vrij", key, null, range.first, range.second, AdviceTone.OK, AdviceConfidence.NORMAL)
        }

        // A quality session only when the owner already trains hard and every check is positive.
        val quality = qualityCandidate(i, laterQuality)
        if (quality != null) {
            val type = quality.readinessType()
            val key = AdviceReason(
                "Een kwaliteitstraining past vandaag",
                "Je laatste harde training was ${i.daysSinceHard} dagen geleden, er staan geen kwaliteitssessies meer gepland deze week en de controles voor ${type.label.lowercase()} geven geen tegensignaal.",
                ReasonTone.KEY,
            )
            val (lo, hi) = if (quality == AdviceKind.TEMPO) 40 to 60 else 45 to 60
            return FreeChoice(quality, "kwaliteit_vrij", key, conditionReason(i), lo, hi, AdviceTone.OK, AdviceConfidence.NORMAL)
        }

        val key = AdviceReason(
            "Rustige duurloop past vandaag",
            "Er is vandaag geen zware prikkel nodig: je herstel en je belasting geven geen aanleiding voor kwaliteit of een lange duurloop.",
            ReasonTone.KEY,
        )
        val range = easyRange(i)
        return FreeChoice(AdviceKind.EASY, "rustig_vrij", key, null, range?.first, range?.second, toneForRecovery(i), AdviceConfidence.NORMAL)
    }

    private fun qualityCandidate(i: CoachInput, laterQuality: Boolean): AdviceKind? {
        if (laterQuality) return null
        if ((i.activeSignals ?: 0) >= SOME_SIGNALS) return null
        if (!qualityFits(i.daysSinceHard, i.daysSinceLong, i.hardSessionsLast7, i.condition, i.requiredAfterHard)) return null
        val kind = nextQuality(i.hardClass) ?: return null
        return if (level(i, kind.readinessType()) == ReadinessLevel.NONE) kind else null
    }

    // ------------------------------------------------------------------ reasons

    private fun painReason(i: CoachInput): AdviceReason? = i.painAlert?.let {
        AdviceReason("Pijn", "$it Pijn weegt zwaarder dan een schema of een advies.", ReasonTone.CAUTION)
    }

    /** A logged complaint below the alert threshold is stated, not used to change the advice. */
    private fun painNoteReason(i: CoachInput): AdviceReason? = i.painNote?.let {
        AdviceReason("Pijnjournaal", it, ReasonTone.CAUTION)
    }

    private fun frequencyReason(i: CoachInput): AdviceReason? {
        val usual = i.usualRunDaysPerWeek ?: return null
        val runs = if (i.weekRuns == 1) "1 run" else "${i.weekRuns} runs"
        return AdviceReason(
            "Frequentie",
            "Je liep ${i.runDaysLast7} van de laatste 7 dagen en deze week staan er $runs (${one(i.weekKm)} km). " +
                "Gemiddeld liep je de laatste weken ${one(usual)} dagen per week.",
            if (moreRunsThanUsual(i)) ReasonTone.CAUTION else ReasonTone.INFO,
        )
    }

    private fun moreRunsThanUsual(i: CoachInput): Boolean {
        val usual = i.usualRunDaysPerWeek ?: return false
        return i.weekRuns >= usual + 1
    }

    private fun loadReason(i: CoachInput): AdviceReason {
        val load = i.load7
        if (load == null) {
            return AdviceReason(
                "Belasting",
                "De laatste ${i.acuteDays} dagen zijn niet volledig bekend; de app vergelijkt je belasting daarom niet.",
                ReasonTone.INFO,
            )
        }
        val cmp = i.loadDifferencePct?.let {
            " Dat is ${Format.percent(abs(it), 0)} ${if (it >= 0) "boven" else "onder"} je gemiddelde week van de ${i.chronicDays} dagen daarvoor."
        }.orEmpty()
        val tone = when (i.loadLevel) {
            OwnLevel.HIGH -> ReasonTone.CAUTION
            OwnLevel.NORMAL -> ReasonTone.SUPPORT
            else -> ReasonTone.INFO
        }
        return AdviceReason(
            "Belasting",
            "Je belasting van de laatste ${i.acuteDays} dagen is ${i.loadLevel.text} (${Format.integer(load)} punten).$cmp",
            tone,
        )
    }

    private fun recoveryReason(i: CoachInput): AdviceReason? {
        val dev = i.deviatingComponents
        if (dev == null) {
            return AdviceReason("Herstel", "Nog te weinig Garmin-herstelmetingen om je herstel te vergelijken.", ReasonTone.INFO)
        }
        if (dev == 0) {
            return AdviceReason("Herstel", "Je herstelwaarden liggen allemaal binnen je eigen norm.", ReasonTone.SUPPORT)
        }
        val strong = if (i.strongComponents.isEmpty()) "" else " Sterk afwijkend: ${i.strongComponents.joinToString(", ")}."
        return AdviceReason(
            "Herstel",
            "$dev ${if (dev == 1) "herstelwaarde wijkt" else "herstelwaarden wijken"} af van je eigen norm.$strong",
            ReasonTone.CAUTION,
        )
    }

    private fun signalsReason(i: CoachInput): AdviceReason? {
        val active = i.activeSignals ?: return AdviceReason(
            "Vermoeidheidssignalen",
            "Nog te weinig data om de vermoeidheidssignalen te controleren.",
            ReasonTone.INFO,
        )
        if (i.signalsWithData < 3) {
            return AdviceReason(
                "Vermoeidheidssignalen",
                "Te weinig data: ${i.signalsWithData} van 6 signalen te controleren.",
                ReasonTone.INFO,
            )
        }
        val names = if (i.activeSignalNames.isEmpty()) "" else " (${i.activeSignalNames.joinToString(", ")})"
        return when {
            active == 0 -> AdviceReason("Vermoeidheidssignalen", "Geen van de 6 signalen is actief.", ReasonTone.SUPPORT)
            active < MANY_SIGNALS -> AdviceReason("Vermoeidheidssignalen", "$active van 6 signalen actief$names.", ReasonTone.INFO)
            else -> AdviceReason("Vermoeidheidssignalen", "$active van 6 signalen actief$names.", ReasonTone.CAUTION)
        }
    }

    private fun conditionReason(i: CoachInput): AdviceReason? = i.condition?.let { partReason(it, when (it.stance) {
        RStance.FOR -> ReasonTone.SUPPORT
        RStance.AGAINST -> ReasonTone.CAUTION
        else -> ReasonTone.INFO
    }) }

    private fun goalReason(i: CoachInput, days: Long?): AdviceReason? {
        val goal = i.goal ?: return null
        if (days == null || days < 0) return null
        val text = when {
            days == 0L -> "Vandaag is je doelwedstrijd: ${goalName(goal)}."
            days == 1L -> "Doel: ${goalName(goal)} over 1 dag."
            else -> "Doel: ${goalName(goal)} over $days dagen."
        }
        return AdviceReason("Doel", text, ReasonTone.INFO)
    }

    private fun planReason(i: CoachInput): AdviceReason? {
        val plan = i.plan ?: return AdviceReason("Planning", "Er staat geen training gepland voor vandaag.", ReasonTone.INFO)
        return AdviceReason("Planning", "Je weekplanning voor vandaag: ${plannedText(plan)}.", ReasonTone.INFO)
    }

    private fun timingReason(i: CoachInput, kind: AdviceKind): AdviceReason? {
        if (kind == AdviceKind.REST) return null
        val part = i.readiness.firstOrNull { it.type == kind.readinessType() }?.parts?.firstOrNull { it.key == "hard" || it.key == "long" } ?: return null
        return partReason(part, if (part.stance == com.running.load.Stance.AGAINST) ReasonTone.CAUTION else ReasonTone.SUPPORT)
    }

    private fun partReason(part: com.running.load.ReadinessPart, tone: ReasonTone) =
        AdviceReason(part.title, part.detail, tone)

    private fun partReason(part: RPart, tone: ReasonTone) = AdviceReason(part.title, part.detail, tone)

    // ------------------------------------------------------------------ helpers

    private fun finish(
        i: CoachInput,
        kind: AdviceKind,
        minutesLow: Int?,
        minutesHigh: Int?,
        kmLow: Double?,
        kmHigh: Double?,
        rule: String,
        tone: AdviceTone,
        confidence: AdviceConfidence,
        key: List<AdviceReason>,
        extras: List<AdviceReason?>,
        planDiffers: Boolean,
        warnings: List<String>,
    ): DailyAdvice {
        val (lo, hi) = durations(i, kind, minutesLow, minutesHigh, rule)
        val km = distances(i, kind, lo, hi, kmLow, kmHigh)
        val reasons = (key + extras.filterNotNull() + listOfNotNull(painNoteReason(i)))
            .distinctBy { it.title }
            .let { list -> (list.filter { it.tone == ReasonTone.KEY } + list.filter { it.tone != ReasonTone.KEY }).take(6) }
        return DailyAdvice(
            date = i.today,
            kind = kind,
            minutesLow = lo,
            minutesHigh = hi,
            kmLow = km.first,
            kmHigh = km.second,
            lead = kind.lead,
            reasons = reasons,
            alternative = alternativeFor(i, kind),
            rule = rule,
            tone = tone,
            confidence = confidenceFor(i, confidence, rule),
            planDiffers = planDiffers,
            plan = i.plan,
            done = i.done.filter { it.isRun },
            goal = i.goal,
            daysToGoal = i.goal?.let { ChronoUnit.DAYS.between(i.today, it.date) },
            warnings = warnings.distinct(),
        )
    }

    /**
     * The planned distance only defines the session when the advice really follows the plan. When a rule overrules the
     * plan, the plan's kilometres must not leak into the advice. Without an own pace or own usual duration the app
     * leaves the duration out instead of inventing one.
     */
    private fun durations(i: CoachInput, kind: AdviceKind, low: Int?, high: Int?, rule: String): Pair<Int?, Int?> {
        val planKm = i.plan?.distanceKm?.takeIf { rule == "plan" && i.plan?.kind?.isRest == false && kind != AdviceKind.REST }
        if (planKm != null) {
            val pace = i.usualEasyPaceSecPerKm
            if (pace != null && pace > 0) {
                val center = (planKm * pace / 60).roundToInt().coerceAtLeast(10)
                return maxOf(5, center - 5) to center + 5
            }
            return when (kind) {
                AdviceKind.RECOVERY -> 20 to 30
                AdviceKind.EASY -> easyRange(i)
                AdviceKind.LONG -> longRange(i)
                AdviceKind.TEMPO -> 40 to 60
                AdviceKind.INTERVAL -> 45 to 60
                AdviceKind.RACE, AdviceKind.REST -> null to null
            } ?: (null to null)
        }
        if (low != null || high != null) return low to (high ?: low)
        return when (kind) {
            AdviceKind.REST, AdviceKind.RACE -> null to null
            AdviceKind.RECOVERY -> 20 to 30
            AdviceKind.EASY -> easyRange(i)
            AdviceKind.LONG -> longRange(i)
            AdviceKind.TEMPO -> 40 to 60
            AdviceKind.INTERVAL -> 45 to 60
        } ?: (null to null)
    }

    private fun distances(i: CoachInput, kind: AdviceKind, low: Int?, high: Int?, kmLow: Double?, kmHigh: Double?): Pair<Double?, Double?> {
        if (kmLow != null || kmHigh != null) return kmLow to (kmHigh ?: kmLow)
        if (kind == AdviceKind.RACE) {
            val d = i.goal?.distanceMeters ?: return null to null
            return d / 1000.0 to d / 1000.0
        }
        return kmRange(i, low, high)
    }

    /** Distance from the own easy pace. Null when the pace or the minutes are unknown: never a made-up distance. */
    private fun kmRange(i: CoachInput, low: Int?, high: Int?): Pair<Double?, Double?> {
        val pace = i.usualEasyPaceSecPerKm ?: return null to null
        if (pace <= 0 || low == null) return null to null
        val lo = low * 60.0 / pace
        val hi = (high ?: low) * 60.0 / pace
        return round1(lo) to round1(hi)
    }

    private fun easyRange(i: CoachInput): Pair<Int, Int>? {
        val base = i.usualEasyMinutes ?: return null
        if (base < 25) return 30 to 40
        val lo = round5(base - 5).coerceIn(25, 80)
        val hi = round5(base + 5).coerceIn(lo, 85)
        return lo to hi
    }

    private fun longRange(i: CoachInput): Pair<Int, Int>? {
        val base = i.usualLongMinutes ?: return null
        val lo = round5(base - 10).coerceIn(60, 170)
        val hi = round5(base + 10).coerceIn(lo, 180)
        return lo to hi
    }

    /** A short very easy variant of the easy or long run, based on the owner's own usual minutes. */
    private fun shortRange(base: Double?): Pair<Int, Int>? {
        if (base == null) return null
        val lo = round5(base / 2).coerceIn(15, 30)
        return lo to (lo + 10).coerceAtMost(40)
    }

    private fun recoveryIsPoor(i: CoachInput): Boolean =
        i.strongComponents.isNotEmpty() ||
            (i.deviatingComponents ?: 0) >= 2 ||
            (i.activeSignals ?: 0) >= MANY_SIGNALS ||
            (i.sleepShortfallMinutes ?: 0.0) > SLEEP_SHORTFALL_MINUTES

    /** A long break needs one more calm run than a short one before quality or the long run may return. */
    private fun requiredBuildUpRuns(breakDays: Int): Int =
        if (breakDays >= RETURN_RECOVERY_DAYS) RETURN_BUILDUP_RUNS_LONG else RETURN_BUILDUP_RUNS

    /** The owner's own recovery time after a hard session, with the fixed fallback when that time is unknown. */
    private fun requiredAfterHard(i: CoachInput): Int = gapAfterHard(i.requiredAfterHard)

    private fun hardTooRecent(i: CoachInput): Boolean {
        val days = i.daysSinceHard ?: return false
        return days < requiredAfterHard(i)
    }

    private fun toneForRecovery(i: CoachInput): AdviceTone = when {
        i.strongComponents.isNotEmpty() || (i.deviatingComponents ?: 0) >= 2 -> AdviceTone.ATTENTION
        (i.activeSignals ?: 0) >= MANY_SIGNALS -> AdviceTone.ATTENTION
        else -> AdviceTone.OK
    }

    private fun level(i: CoachInput, type: ReadinessType): ReadinessLevel =
        i.readiness.firstOrNull { it.type == type }?.level ?: ReadinessLevel.INSUFFICIENT

    private fun againstParts(i: CoachInput, type: ReadinessType): List<com.running.load.ReadinessPart> =
        i.readiness.firstOrNull { it.type == type }?.parts.orEmpty().filter { it.stance == com.running.load.Stance.AGAINST }

    /**
     * The alternative is derived from the chosen advice, never chosen separately:
     * easy and long become a shorter, very easy run (or rest), quality becomes an easy run, a recovery run becomes rest,
     * and rest, race day or pain have no alternative. Durations use the same usual minutes as the advice; unknown stays
     * unknown.
     */
    private fun alternativeFor(i: CoachInput, kind: AdviceKind): AdviceAlternative? = when (kind) {
        AdviceKind.REST, AdviceKind.RACE -> null
        AdviceKind.RECOVERY -> AdviceAlternative(
            AlternativeKind.REST,
            "Rust in plaats van de herstelloop. Een gemiste herstelloop kost niets.",
        )
        AdviceKind.EASY, AdviceKind.LONG -> {
            val range = if (kind == AdviceKind.LONG) {
                shortRange(i.usualLongMinutes ?: i.usualEasyMinutes)
            } else {
                shortRange(i.usualEasyMinutes)
            }
            val suffix = if (kind == AdviceKind.LONG) "in plaats van de lange duurloop" else "in plaats van de rustige duurloop"
            val duration = range?.let { " van ${it.first}–${it.second} min" }.orEmpty()
            val km = kmRange(i, range?.first, range?.second)
            AdviceAlternative(
                AlternativeKind.VERY_EASY,
                "Een korte, zeer rustige duurloop$duration $suffix, of rust.",
                range?.first, range?.second, km.first, km.second,
            )
        }
        AdviceKind.TEMPO, AdviceKind.INTERVAL -> {
            val range = i.usualEasyMinutes?.let { easyRange(i) }
            val duration = range?.let { " van ${it.first}–${it.second} min" }.orEmpty()
            val km = kmRange(i, range?.first, range?.second)
            AdviceAlternative(
                AlternativeKind.EASY,
                "Een rustige duurloop$duration in plaats van de kwaliteitstraining.",
                range?.first, range?.second, km.first, km.second,
            )
        }
    }

    /**
     * Limited information makes a normal advice cautious. The distinction is the existing [AdviceConfidence]: a missing
     * recovery measurement or an incomplete load window never counts as "measured and fine". A rule that is already
     * cautious stays cautious; measures that are known and fine do not become "unknown" just because a third source is
     * missing.
     */
    private fun confidenceFor(i: CoachInput, base: AdviceConfidence, rule: String): AdviceConfidence {
        if (base != AdviceConfidence.NORMAL) return base
        if (rule == "training_al_gedaan" || rule == "pijn" || rule == "wedstrijddag") return base
        val limited = i.deviatingComponents == null || i.load7 == null
        return if (limited) AdviceConfidence.CAUTION else AdviceConfidence.NORMAL
    }

    private fun plannedText(plan: PlannedSession): String {
        val km = plan.plannedDistanceKm?.let { " (" + Format.kmValue(it, 1) + ")" }.orEmpty()
        val details = PlanDescription.details(plan)?.let { " · $it" }.orEmpty()
        return PlanDescription.label(plan) + details + km
    }

    private fun goalName(goal: CoachGoal): String {
        val label = distanceLabel(goal.distanceMeters)
        return if (goal.name.isNullOrBlank()) label else "${goal.name} ($label)"
    }

    private fun distanceLabel(meters: Double): String = when {
        abs(meters - 5000.0) < 1 -> "5 km"
        abs(meters - 10_000.0) < 1 -> "10 km"
        abs(meters - 21_097.5) < 1 -> "halve marathon"
        abs(meters - 42_195.0) < 1 -> "marathon"
        meters >= 1000 -> Format.kmValue(meters / 1000, 1)
        else -> Format.decimal(meters, 0, unit = "m")
    }

    private fun one(v: Double) = Format.decimal(v, 1)

    private fun round1(v: Double) = (v * 10).roundToInt() / 10.0

    private fun round5(v: Double) = (v / 5).roundToInt() * 5

    private fun goalDays(i: CoachInput): Long? = i.goal?.let { ChronoUnit.DAYS.between(i.today, it.date) }

    /** Median minutes of the runs of one class, or null. Used by the runner to fill [CoachInput]. */
    fun usualMinutes(sessions: List<LoadSession>, cls: SessionClass, from: LocalDate): Double? =
        LoadStats.median(
            sessions.filter { it.isRun && it.cls == cls && !it.date.isBefore(from) && it.movingSeconds > 0 }
                .map { it.minutes },
        )

    /** Median pace (seconds per km) of the runs of one class, or null. Used by the runner to fill [CoachInput]. */
    fun usualPace(sessions: List<LoadSession>, cls: SessionClass, from: LocalDate): Double? =
        LoadStats.median(
            sessions.filter { it.isRun && it.cls == cls && !it.date.isBefore(from) && it.distanceMeters >= 1000 && it.movingSeconds > 0 }
                .map { it.movingSeconds / (it.distanceMeters / 1000.0) },
        )
}
