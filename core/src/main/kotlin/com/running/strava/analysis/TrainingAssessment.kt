package com.running.strava.analysis

import com.running.load.MorningAfter
import com.running.load.toSessionClass
import com.running.plan.PlanDescription
import com.running.plan.PlannedForm
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.strava.domain.LapClassifier
import com.running.strava.domain.LapKind
import com.running.strava.domain.PersonalBaseline
import com.running.strava.domain.SessionClassifier
import com.running.strava.domain.SessionType
import com.running.strava.domain.WorkoutStructure
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Execution assessment of ONE training, from the summary and the laps.
 *
 * What this object does NOT do: it cannot know the goal of the session, how it felt (RPE), the weather, sleep,
 * illness, shoes or fuelling. It therefore judges the EXECUTION of the session, not whether the session was useful
 * for a training plan. The page says that explicitly.
 *
 * Every judgement here is an APP HEURISTIC built on lap averages (no GPS/HR streams), so the page labels it
 * "app-schatting". The thresholds below are coaching rules of thumb, not validated science; they are documented
 * per constant so the method section can explain them.
 */
object TrainingAssessment {

    // ---------------------------------------------------------------- thresholds (rules of thumb, documented in the UI)

    /** Tempo/steady pace drift between the two halves. */
    const val PACE_FADE_ATTENTION_PCT = 3.0
    const val PACE_FADE_BAD_PCT = 6.0

    /** Aerobic decoupling (EF drop between the halves), the well-known coaching rule of thumb (not validated as a test). */
    const val DECOUPLING_ATTENTION_PCT = 5.0
    const val DECOUPLING_BAD_PCT = 10.0

    /** Recovery laps that are less than this % slower than the reps are no real recovery. */
    const val RECOVERY_ATTENTION_RATIO = 1.10
    const val RECOVERY_BAD_RATIO = 1.03

    /** Reps shorter than this are dominated by GPS noise and HR lag; no consistency verdict. */
    const val SHORT_REP_SECONDS = 60

    /** The halves of a session are comparable only when the pace stayed within this band. */
    const val HALVES_SPEED_BAND = 0.05

    /** Below this many comparable reps, the spread says too little for a verdict. */
    const val MIN_REPS_FOR_CONSISTENCY = 3

    /** Tempo blocks shorter than this get no decoupling (HR lag at the start dominates). */
    const val MIN_TEMPO_SECONDS = 8 * 60

    /** Steady runs shorter than this get no decoupling (the halves are too short to mean anything). */
    const val MIN_STEADY_SECONDS = 20 * 60

    /** Warm-up that is left out of the decoupling halves of a steady run (standard). */
    const val STEADY_WARMUP_SECONDS = 10 * 60

    /** A run shorter than this is reported as very short; no claim about training effect. */
    const val VERY_SHORT_SECONDS = 15 * 60

    const val LOAD_DAYS = 7
    const val LOAD_COMPARE_DAYS = 28

    /** Plan execution: within this pace difference the app calls the session "volgens plan". */
    const val PLAN_PACE_GOOD_SECONDS = 3.0
    const val PLAN_PACE_GOOD_PCT = 1.5
    const val PLAN_PACE_ATTENTION_SECONDS = 10.0
    const val PLAN_PACE_ATTENTION_PCT = 4.0

    /** An easy or long run is less pace-bound than a tempo or interval session. */
    const val PLAN_EASY_GOOD_SECONDS = 10.0
    const val PLAN_EASY_GOOD_PCT = 3.0
    const val PLAN_EASY_ATTENTION_SECONDS = 20.0
    const val PLAN_EASY_ATTENTION_PCT = 6.0

    /** A heart-rate difference of this many bpm next to comparable runs makes the intensity "zwaarder" / "lichter". */
    const val PLAN_HR_DIFF_BPM = 5.0

    /** A planned rep and an actual rep count as the same rep when their distances differ by at most this much. */
    const val REP_MATCH_PCT = 15.0

    /** Pace difference from the target that counts as "zwaarder" when there is no comparable heart rate. */
    const val PLAN_PACE_INTENSITY_PCT = 2.0

    // ---------------------------------------------------------------- result model

    /** Visual/interpretive tone of one aspect. UNKNOWN = not enough data for a verdict, not "bad". */
    enum class RatingTone { GOOD, ATTENTION, BAD, UNKNOWN }

    /** Overall execution level. There is deliberately no numeric score: that would suggest a precision the data lacks. */
    enum class RatingLevel { SOUND, MIXED, OFF, INSUFFICIENT }

    enum class DataConfidence { HIGH, MEDIUM, LOW }

    /** How the executed pace relates to the planned target pace. UNKNOWN = no target pace filled in. */
    enum class PlanPaceVerdict { ON_PLAN, SLIGHTLY_OFF, OFF, NO_TARGET, UNKNOWN }

    /** Whether the session was heavier or lighter than comparable sessions / the planned pace. */
    enum class IntensityVerdict { HEAVIER, AS_PLANNED, LIGHTER, UNKNOWN }

    /** Reasons why a judgement is missing or weak. The page turns these into plain Dutch. */
    enum class Caveat {
        NO_LAPS,
        NO_HR,
        TREADMILL,
        MANUAL_ENTRY,
        SHORT_REPS,
        HILLY,
        FEW_REPS,
        LADDER,
        TIME_BASED,
        VERY_SHORT,
        NO_MAX_HR,
        LAP_AVERAGES_ONLY,
        NO_HISTORY,
    }

    data class ContextRun(val activity: Activity, val laps: List<Lap> = emptyList())

    data class Rep(
        val number: Int,
        val distanceMeters: Double,
        val seconds: Int,
        val paceSecondsPerKm: Double,
        val avgHr: Double?,
        val maxHr: Double?,
    )

    /**
     * One actual lap effort in running order for plan matching. [extra] marks a moderate float/tempo lap that the
     * classifier did not call a REP: it can still be a planned repetition when the plan alternates pace bands.
     */
    data class PlanCandidate(val rep: Rep, val extra: Boolean = false)

    /** The two halves of a block, with pace/HR/EF. */
    data class Halves(
        val firstPace: Double?,
        val secondPace: Double?,
        val fadePct: Double?,
        val firstHr: Double?,
        val secondHr: Double?,
        val hrDriftBpm: Double?,
        val decouplingPct: Double?,
        val comparable: Boolean,
    )

    data class Interval(
        val repCount: Int,
        /** Number of reps that were comparable enough to judge; can be lower than [repCount] (incomplete or mixed reps). */
        val comparableRepCount: Int,
        val excludedReps: Int,
        val distanceMeters: Double?,
        val seconds: Double?,
        val timeBased: Boolean,
        val ladder: Boolean,
        val type: IntervalAnalysis.Type,
        val profile: IntervalAnalysis.Profile,
        val paceSecondsPerKm: Double?,
        val paceMin: Double?,
        val paceMax: Double?,
        /** Fastest-to-slowest spread, kept as context next to the coefficient of variation. */
        val spreadPct: Double?,
        /** Coefficient of variation of the comparable rep paces: the metric the consistency verdict uses. */
        val cvPct: Double?,
        val consistency: RatingTone,
        /** Robust pace trend over all comparable reps (positive = slower later). */
        val paceFadePct: Double?,
        val paceFadeTone: RatingTone,
        /** Robust heart-rate trend over all comparable reps (positive = higher later). */
        val hrTrendBpm: Double?,
        val hrTrendTone: RatingTone,
        val avgHr: Double?,
        val minHr: Double?,
        val maxHr: Double?,
        val recoveryLaps: Int,
        /** True when the laps between the reps are moderate floats, not a jog: the set is a cruise interval, not full recovery. */
        val recoveryIsFloat: Boolean,
        val recoverySeconds: Double?,
        val recoveryMeters: Double?,
        val recoveryPace: Double?,
        val recoveryRatio: Double?,
        val recoveryTone: RatingTone,
        val recoveryTrendSeconds: Double?,
        val recoveryVaries: Boolean,
        val fadeExplainedByRecovery: Boolean,
        val warmupMeters: Double,
        val cooldownMeters: Double,
        val reps: List<Rep>,
        /** Reps plus moderate laps in lap order, used only to match an explicit alternating plan. */
        val planCandidates: List<PlanCandidate> = emptyList(),
        val reason: IntervalAnalysis.Reason?,
    )

    data class Tempo(
        val blockCount: Int,
        val laps: Int,
        val seconds: Int,
        val meters: Double,
        val paceSecondsPerKm: Double?,
        val avgHr: Double?,
        val halves: Halves,
        val warmupMeters: Double,
        val cooldownMeters: Double,
    )

    data class Steady(
        val substantialLaps: Int,
        val paceMin: Double?,
        val paceMax: Double?,
        val spreadPct: Double?,
        val evenness: RatingTone,
        val halves: Halves,
        val warmupMeters: Double,
    )

    data class Race(
        val halves: Halves,
        val firstHalfPace: Double?,
        val secondHalfPace: Double?,
        val pacing: RatingTone,
    )

    data class Load(
        val runsLast7: Int,
        val kmLast7: Double,
        val kmPrev28: Double,
        val kmAverage7: Double?,
        val changePct: Double?,
        val hardSessions7: Int,
        val hardSessionLabels: List<String>,
        val longestKm28: Double?,
        val daysSinceHard: Long?,
        val daysSinceAnyRun: Long?,
    )

    /**
     * What the plan says about the day, and what the training did with it. No judgement about whether the plan was
     * sensible: the app only sees the plan the owner wrote down.
     */
    data class PlanComparison(
        val plannedKind: PlannedKind,
        val plannedForm: PlannedForm? = null,
        /** The plan in one line: "korte intervallen · 6 × 800 m · 3:55–4:05/km". */
        val plannedStructure: String? = null,
        val plannedDistanceKm: Double?,
        val expectedType: SessionType?,
        val actualType: SessionType,
        val kindMatches: Boolean?,
        val distanceActualKm: Double,
        val distanceDeltaPct: Double?,
        /** The middle of the pace band, or the single target the plan had. */
        val targetPaceSecondsPerKm: Double?,
        val paceFastSecondsPerKm: Double? = null,
        val paceSlowSecondsPerKm: Double? = null,
        val hasPaceBand: Boolean = false,
        /** True when the planned distance came from the repetitions instead of a filled-in total. */
        val distanceFromReps: Boolean = false,
        /** The pace the plan is judged on: the rep pace for intervals, the tempo block pace for tempo, else the whole run. */
        val judgedPaceSecondsPerKm: Double?,
        val paceDeltaSeconds: Double?,
        val paceDeltaPct: Double?,
        val paceVerdict: PlanPaceVerdict,
        val paceTone: RatingTone,
        val intensity: IntensityVerdict,
        val comparableHr: Double?,
        val hrDeltaBpm: Double?,
        val comparableRuns: Int,
        /** The planned repetitions next to what the laps show, when the owner filled a structure in. */
        val reps: RepComparison? = null,
    )

    /** One planned repetition next to the lap the analysis paired with it. [deltaSeconds] is 0 inside the planned band. */
    data class RepRow(
        val number: Int,
        val plannedMeters: Double,
        val actualMeters: Double?,
        val paceFastSecondsPerKm: Double?,
        val paceSlowSecondsPerKm: Double?,
        val actualPaceSecondsPerKm: Double?,
        val deltaSeconds: Double?,
        val within: Boolean?,
    )

    /** The planned steps of an interval or tempo session next to the reps the lap analysis recognised. */
    data class RepComparison(
        val plannedReps: Int,
        val actualReps: Int?,
        val repCountMatches: Boolean?,
        val plannedTotalMeters: Double,
        val actualTotalMeters: Double?,
        val totalDeltaPct: Double?,
        /** Per repetition; only filled for intervals, where the analysis keeps the reps in order. */
        val rows: List<RepRow>,
        /** Repetitions with a planned pace and a paired lap, and how many of them ran inside their band. */
        val compared: Int,
        val withinBand: Int,
        val plannedRecoverySeconds: Double?,
        val actualRecoverySeconds: Double?,
        val recoveryDeltaSeconds: Double?,
    )

    /** Extra analysis that needs data outside the laps and summaries (plan, comparable EF, Garmin morning values). */
    data class ExtraContext(
        val plan: PlannedSession? = null,
        val efSamples: List<EfficiencyComparison.RunEf> = emptyList(),
        val morning: MorningAfter? = null,
    )

    data class Result(
        val sessionType: SessionType,
        val level: RatingLevel,
        val confidence: DataConfidence,
        val distanceMeters: Double,
        val movingSeconds: Int,
        val paceSecondsPerKm: Double,
        val avgHr: Double?,
        val maxHr: Double?,
        val elevationPerKm: Double,
        val lapCount: Int,
        val hasHr: Boolean,
        val maxHrEstimate: Int?,
        val avgHrPctMax: Double?,
        val interval: Interval?,
        val tempo: Tempo?,
        val steady: Steady?,
        val race: Race?,
        val load: Load,
        val caveats: List<Caveat>,
        val structureText: String?,
        val plan: PlanComparison? = null,
        val efficiency: EfficiencyComparison.Result? = null,
        val morning: MorningAfter? = null,
    )

    /**
     * [activity] is the run to judge; [laps] its laps. [allRuns] is used only for the max-HR estimate and the
     * load context; [contextRuns] holds the runs of the last [LOAD_COMPARE_DAYS] + [LOAD_DAYS] days with their laps,
     * needed to recognise other hard sessions. [garminMaxHr] is Garmin's own setting when it stored one; it wins
     * over the estimate, exactly as on every other page ([HrZones.resolveMaxHr]). [manualMaxHr] is the owner's
     * override and wins over both.
     */
    fun assess(
        activity: Activity,
        laps: List<Lap>,
        allRuns: List<Activity>,
        contextRuns: List<ContextRun>,
        garminMaxHr: Int? = null,
        extra: ExtraContext = ExtraContext(),
        manualMaxHr: Int? = null,
        stream: ActivityStream? = null,
    ): Result {
        val elevationPerKm = TerrainClass.elevationPerKm(activity, stream)
        val baseline = PersonalBaseline.from(allRuns.filter { it.isRun() }, garminMaxHr, activity.startDate, manualMaxHr)
        val sessionType = if (laps.size > 1 || activity.workoutType == 1) {
            SessionClassifier.classify(laps, activity.workoutType, elevationPerKm, activity, baseline)
        } else {
            SessionType.STEADY
        }
        val maxHrEstimate = HrZones.resolveMaxHr(allRuns.filter { it.isRun() }, garminMaxHr, activity.startDate, manualMaxHr)?.maxHr
        val avgHrPctMax = activity.averageHeartrate
            ?.takeIf { maxHrEstimate != null && maxHrEstimate!! > 0 }
            ?.let { it.toDouble() / maxHrEstimate!! * 100 }

        val structure = if (laps.size > 1) WorkoutStructure.analyze(laps, activity.workoutType, elevationPerKm, baseline) else null
        val caveats = mutableListOf<Caveat>()
        if (laps.size <= 1) caveats += Caveat.NO_LAPS
        if (activity.averageHeartrate == null) caveats += Caveat.NO_HR
        if (activity.isTrainer) caveats += Caveat.TREADMILL
        if (activity.isManual) caveats += Caveat.MANUAL_ENTRY
        if (activity.movingTime < VERY_SHORT_SECONDS) caveats += Caveat.VERY_SHORT
        if (laps.size > 1) caveats += Caveat.LAP_AVERAGES_ONLY
        if (maxHrEstimate == null) caveats += Caveat.NO_MAX_HR
        if (elevationPerKm > LapClassifier.HILLY_ELEVATION_PER_KM) caveats += Caveat.HILLY
        if (contextRuns.isEmpty()) caveats += Caveat.NO_HISTORY

        val interval = if (sessionType == SessionType.INTERVAL) {
            interval(laps, activity, elevationPerKm, structure, maxHrEstimate, caveats, baseline)
        } else {
            null
        }
        val tempo = if (sessionType == SessionType.TEMPO) {
            tempo(laps, activity, elevationPerKm, structure, baseline)
        } else {
            null
        }
        val steady = if (sessionType == SessionType.STEADY || sessionType == SessionType.STRIDES) {
            steady(laps, activity, elevationPerKm, baseline)
        } else {
            null
        }
        val race = if (sessionType == SessionType.RACE) race(laps, activity, elevationPerKm) else null

        val refEf = EfficiencyComparison.referenceFor(
            activityId = activity.id,
            date = ActivityTime.localDate(activity),
            sessionType = sessionType,
            distanceMeters = activity.distance.toDouble(),
            movingSeconds = activity.movingTime,
            avgHr = activity.averageHeartrate?.toDouble(),
            elevationPerKm = elevationPerKm,
            isTrainer = activity.isTrainer,
            eligible = !activity.isManual && !activity.isFlagged,
            surface = TerrainClassifier.resolve(activity).terrain,
        )
        val efficiency = refEf?.let { EfficiencyComparison.analyze(it, extra.efSamples) }
        val plan = extra.plan?.let {
            planComparison(it, sessionType, activity, interval, tempo, efficiency)
        }

        val level = level(sessionType, interval, tempo, steady, race, laps.size, activity, caveats)
        val confidence = when {
            activity.isTrainer || activity.isManual || (laps.size <= 1 && activity.averageHeartrate == null) -> DataConfidence.LOW
            laps.size > 4 && activity.averageHeartrate != null -> DataConfidence.HIGH
            else -> DataConfidence.MEDIUM
        }
        val load = loadContext(activity, contextRuns, baseline)

        return Result(
            sessionType = sessionType,
            level = level,
            confidence = confidence,
            distanceMeters = activity.distance.toDouble(),
            movingSeconds = activity.movingTime,
            paceSecondsPerKm = 1000.0 / activity.speedMs(),
            avgHr = activity.averageHeartrate?.toDouble(),
            maxHr = activity.maxHeartrate?.toDouble(),
            elevationPerKm = elevationPerKm,
            lapCount = laps.size,
            hasHr = activity.averageHeartrate != null,
            maxHrEstimate = maxHrEstimate,
            avgHrPctMax = avgHrPctMax,
            interval = interval,
            tempo = tempo,
            steady = steady,
            race = race,
            load = load,
            caveats = caveats.distinct(),
            structureText = structure?.let { WorkoutStructure.describe(laps, activity.workoutType, elevationPerKm, baseline) },
            plan = plan,
            efficiency = efficiency,
            morning = extra.morning,
        )
    }

    // ---------------------------------------------------------------- interval

    private fun interval(
        laps: List<Lap>,
        activity: Activity,
        elevationPerKm: Double,
        structure: WorkoutStructure.Structure?,
        maxHrEstimate: Int?,
        caveats: MutableList<Caveat>,
        baseline: PersonalBaseline?,
    ): Interval? {
        val sets = structure?.sets.orEmpty()
        val primary = sets.maxByOrNull { it.reps.laps.size } ?: return null
        val repLaps = primary.reps.laps
        if (repLaps.isEmpty()) return null
        if (repLaps.any { it.movingTime < SHORT_REP_SECONDS }) caveats += Caveat.SHORT_REPS
        if (primary.ladder) caveats += Caveat.LADDER
        if (primary.timeBased) caveats += Caveat.TIME_BASED
        if (repLaps.size < MIN_REPS_FOR_CONSISTENCY) caveats += Caveat.FEW_REPS

        // Floats are the laps between reps of a cruise interval. They are reported as the break between reps, but
        // labelled as floats on the page: a float is moderate on purpose, so a fast float is not a mistake.
        val recoveryIsFloat = primary.recovery.laps.isEmpty() && primary.floats.laps.isNotEmpty()
        val recovery = if (recoveryIsFloat) primary.floats else primary.recovery

        // One shared definition for the training rating and the performance pages: comparable reps only, CV for the
        // spread, a robust trend over all reps for the fade, pace and HR separately, type-specific thresholds.
        val analysis = IntervalAnalysis.analyze(
            reps = repLaps,
            recoverySecondsPerRep = primary.recoverySecondsPerRep,
            recoveryLaps = recovery.laps,
            timeBased = primary.timeBased,
            ladder = primary.ladder,
            hilly = elevationPerKm > LapClassifier.HILLY_ELEVATION_PER_KM,
        )
        val used = analysis.reps.ifEmpty { repLaps.map { IntervalAnalysis.Rep(it, 1000.0 / it.speedMs()) } }
        val paces = used.map { it.paceSecondsPerKm }
        val mean = if (paces.isNotEmpty()) paces.average() else 0.0
        val min = paces.minOrNull()
        val max = paces.maxOrNull()
        val rows = if (primary.timeBased) used.map { it.lap.movingTime.toDouble() } else used.map { it.lap.distance.toDouble() }

        val hrLaps = repLaps.filter { it.averageHeartrate != null }
        val avgHr = EfficiencyFactor.avgHr(hrLaps.map { EfficiencyFactor.Sample(it.distance.toDouble(), it.movingTime.toDouble(), it.averageHeartrate?.toDouble()) })
        val minHr = hrLaps.mapNotNull { it.averageHeartrate?.toDouble() }.minOrNull()
        val maxHr = hrLaps.mapNotNull { it.averageHeartrate?.toDouble() }.maxOrNull()

        val recoveryCount = recovery.laps.size
        val recoveryPace = if (recovery.movingTime > 0 && recovery.distance > 0) 1000.0 / recovery.speed else null
        val recoveryRatio = recoveryPace?.takeIf { mean > 0 }?.let { it / mean }
        val recoveryTone = if (recoveryCount == 0) RatingTone.UNKNOWN else IntervalAnalysis.recoveryTone(recoveryRatio)

        fun repOf(lap: Lap, number: Int) = Rep(
            number = number,
            distanceMeters = lap.distance.toDouble(),
            seconds = lap.movingTime,
            paceSecondsPerKm = 1000.0 / lap.speedMs(),
            avgHr = lap.averageHeartrate?.toDouble(),
            maxHr = lap.maxHeartrate?.toDouble(),
        )
        // The classifier calls a moderate lap between fast reps a FLOAT (and the first such lap before the first rep
        // can become TEMPO). When the plan explicitly alternates pace bands those laps can be planned repetitions too.
        val kinds = LapClassifier.classify(laps, activity.workoutType, elevationPerKm, baseline)
        val candidates = buildList {
            repLaps.forEach { add(it to false) }
            primary.floats.laps.forEach { add(it to true) }
            laps.forEachIndexed { i, lap -> if (kinds.getOrNull(i) == LapKind.TEMPO) add(lap to true) }
        }.distinctBy { it.first.lapIndex }
            .sortedBy { it.first.lapIndex }
            .mapIndexed { i, (lap, extra) -> PlanCandidate(repOf(lap, i + 1), extra) }

        return Interval(
            repCount = analysis.repCount,
            comparableRepCount = used.size,
            excludedReps = analysis.excludedReps,
            distanceMeters = if (primary.timeBased) null else rows.average().takeIf { rows.isNotEmpty() },
            seconds = if (primary.timeBased) rows.average().takeIf { rows.isNotEmpty() } else null,
            timeBased = primary.timeBased,
            ladder = primary.ladder,
            type = analysis.type,
            profile = analysis.profile,
            paceSecondsPerKm = mean.takeIf { it > 0 },
            paceMin = min,
            paceMax = max,
            spreadPct = analysis.rangePct,
            cvPct = analysis.cvPct,
            consistency = analysis.consistency,
            paceFadePct = analysis.paceFadePct,
            paceFadeTone = analysis.paceFadeTone,
            hrTrendBpm = analysis.hrTrendBpm,
            hrTrendTone = analysis.hrTrendTone,
            avgHr = avgHr,
            minHr = minHr,
            maxHr = maxHr,
            recoveryLaps = recoveryCount,
            recoveryIsFloat = recoveryIsFloat,
            recoverySeconds = if (recoveryCount > 0) recovery.movingTime.toDouble() / recoveryCount else null,
            recoveryMeters = if (recoveryCount > 0) recovery.distance / recoveryCount else null,
            recoveryPace = recoveryPace,
            recoveryRatio = recoveryRatio,
            recoveryTone = recoveryTone,
            recoveryTrendSeconds = analysis.recoveryTrendSeconds,
            recoveryVaries = analysis.recoveryVaries,
            fadeExplainedByRecovery = analysis.fadeExplainedByRecovery,
            warmupMeters = structure?.warmup?.distance ?: 0.0,
            cooldownMeters = structure?.cooldown?.distance ?: 0.0,
            reps = repLaps.mapIndexed { i, lap -> repOf(lap, i + 1) },
            planCandidates = candidates,
            reason = analysis.reason,
        )
    }

    // ---------------------------------------------------------------- tempo

    private fun tempo(
        laps: List<Lap>,
        activity: Activity,
        elevationPerKm: Double,
        structure: WorkoutStructure.Structure?,
        baseline: PersonalBaseline?,
    ): Tempo? {
        val blocks = structure?.tempoBlocks.orEmpty()
        val kinds = LapClassifier.classify(laps, activity.workoutType, elevationPerKm, baseline)
        val validLaps = laps.indices
            .filter { kinds.getOrNull(it) != LapKind.NOISE }
            .map { laps[it] }
            .toSet()
        val used = blocks.flatMap { it.laps }
            .filter { it in validLaps }
            .distinctBy { it.lapIndex }
            .sortedBy { it.lapIndex }
        if (used.isEmpty()) return null
        val distance = used.sumOf { it.distance.toDouble() }
        val seconds = used.sumOf { it.movingTime }
        val pace = if (seconds > 0 && distance > 0) seconds / (distance / 1000.0) else null
        val halves = halves(used)
        return Tempo(
            blockCount = blocks.size,
            laps = used.size,
            seconds = seconds,
            meters = distance,
            paceSecondsPerKm = pace,
            avgHr = EfficiencyFactor.avgHr(used.map { EfficiencyFactor.Sample(it.distance.toDouble(), it.movingTime.toDouble(), it.averageHeartrate?.toDouble()) }),
            halves = halves,
            warmupMeters = structure?.warmup?.distance ?: 0.0,
            cooldownMeters = structure?.cooldown?.distance ?: 0.0,
        )
    }

    // ---------------------------------------------------------------- steady / strides

    private fun steady(laps: List<Lap>, activity: Activity, elevationPerKm: Double, baseline: PersonalBaseline?): Steady? {
        val kinds = if (laps.size > 1) LapClassifier.classify(laps, activity.workoutType, elevationPerKm, baseline) else emptyList()
        val valid = laps.indices.filter { kinds.getOrNull(it) != LapKind.NOISE }.map { laps[it] }
            .filter { it.movingTime >= 60 && it.distance >= 200 }
        if (valid.size < 2) return null
        val paces = valid.map { 1000.0 / it.speedMs() }
        val spread = Evenness.spreadPct(paces)
        // One definition, shared with the comparison page: see [Evenness].
        val evenness = Evenness.tone(spread, valid.size, comparable = elevationPerKm <= LapClassifier.HILLY_ELEVATION_PER_KM)
        // Decoupling ignores the warm-up; evenness above uses the whole run.
        val warmup = warmupLaps(valid, STEADY_WARMUP_SECONDS).let { drop ->
            if (drop >= valid.size) emptyList() else valid.drop(drop)
        }
        val window = if (warmup.size >= 2 && warmup.sumOf { it.movingTime } >= MIN_STEADY_SECONDS) warmup else valid
        // On a hilly run the pace difference between the halves is terrain, not effort: decoupling would be noise.
        val h = if (elevationPerKm > LapClassifier.HILLY_ELEVATION_PER_KM) {
            Halves(null, null, null, null, null, null, null, false)
        } else {
            halves(window)
        }
        return Steady(
            substantialLaps = valid.size,
            paceMin = paces.min(),
            paceMax = paces.max(),
            spreadPct = spread,
            evenness = evenness,
            halves = h,
            warmupMeters = valid.take(warmupLaps(valid, STEADY_WARMUP_SECONDS)).sumOf { it.distance.toDouble() },
        )
    }

    // ---------------------------------------------------------------- race

    private fun race(laps: List<Lap>, activity: Activity, elevationPerKm: Double): Race? {
        val kinds = if (laps.size > 1) LapClassifier.classify(laps, activity.workoutType, elevationPerKm) else emptyList()
        val valid = laps.indices.filter { kinds.getOrNull(it) != LapKind.NOISE }.map { laps[it] }
        if (valid.size < 2) return null
        val h = halves(valid)
        // For a race the pace split is the point: it does not need comparable halves (that rule protects decoupling).
        val pacing = when {
            h.fadePct == null -> RatingTone.UNKNOWN
            h.fadePct <= 2.0 -> RatingTone.GOOD // even or a negative split
            h.fadePct <= 5.0 -> RatingTone.ATTENTION
            else -> RatingTone.BAD
        }
        return Race(h, h.firstPace, h.secondPace, pacing)
    }

    // ---------------------------------------------------------------- halves, level, load

    /**
     * Splits [laps] by moving time and compares pace, HR and EF (metres per heartbeat). Positive fade = slower
     * second half. Decoupling is only meaningful when the pace stayed within ±5 %.
     */
    fun halves(laps: List<Lap>): Halves {
        if (laps.size < 2) return Halves(null, null, null, null, null, null, null, false)
        val total = laps.sumOf { it.movingTime }
        if (total <= 0) return Halves(null, null, null, null, null, null, null, false)
        var acc = 0
        val first = mutableListOf<Lap>()
        val second = mutableListOf<Lap>()
        for (lap in laps.sortedBy { it.lapIndex }) {
            if (acc < total / 2.0) first += lap else second += lap
            acc += lap.movingTime
        }
        fun pace(ls: List<Lap>): Double? {
            val d = ls.sumOf { it.distance.toDouble() }
            val t = ls.sumOf { it.movingTime }
            return if (d > 0 && t > 0) t / (d / 1000.0) else null
        }
        fun hr(ls: List<Lap>): Double? = EfficiencyFactor.avgHr(ls.map {
            EfficiencyFactor.Sample(it.distance.toDouble(), it.movingTime.toDouble(), it.averageHeartrate?.toDouble())
        })
        fun ef(ls: List<Lap>): Double? = EfficiencyFactor.pooled(ls.map {
            EfficiencyFactor.Sample(it.distance.toDouble(), it.movingTime.toDouble(), it.averageHeartrate?.toDouble())
        })
        val p1 = pace(first)
        val p2 = pace(second)
        val h1 = hr(first)
        val h2 = hr(second)
        val e1 = ef(first)
        val e2 = ef(second)
        val fade = if (p1 != null && p2 != null && p1 > 0) (p2 - p1) / p1 * 100 else null
        val speedRatio = if (p1 != null && p2 != null && p1 > 0 && p2 > 0) p1 / p2 else null
        val comparable = speedRatio != null && abs(speedRatio - 1.0) <= HALVES_SPEED_BAND
        val decoupling = if (e1 != null && e2 != null && e1 > 0) (e1 - e2) / e1 * 100 else null
        return Halves(p1, p2, fade, h1, h2, if (h1 != null && h2 != null) h2 - h1 else null, decoupling, comparable)
    }

    /** Number of leading laps that together cover the warm-up, capped so at least two laps remain. */
    private fun warmupLaps(laps: List<Lap>, seconds: Int): Int {
        var acc = 0
        var n = 0
        for (lap in laps) {
            if (acc >= seconds) break
            acc += lap.movingTime
            n++
        }
        return n.coerceAtMost(maxOf(0, laps.size - 2))
    }

    // ---------------------------------------------------------------- plan comparison

    private fun expectedType(kind: PlannedKind): SessionType? = when (kind) {
        PlannedKind.EASY, PlannedKind.RECOVERY, PlannedKind.LONG -> SessionType.STEADY
        PlannedKind.TEMPO -> SessionType.TEMPO
        PlannedKind.INTERVAL -> SessionType.INTERVAL
        PlannedKind.RACE -> SessionType.RACE
        PlannedKind.OTHER, PlannedKind.REST -> null
    }

    private fun planComparison(
        plan: PlannedSession,
        sessionType: SessionType,
        activity: Activity,
        interval: Interval?,
        tempo: Tempo?,
        efficiency: EfficiencyComparison.Result?,
    ): PlanComparison {
        val expected = expectedType(plan.kind)
        val actualKm = activity.distance / 1000.0
        val distanceDelta = plan.distanceKm
            ?.takeIf { it > 0 }
            ?.let { (actualKm - it) / it * 100 }
        val reps = repComparison(plan, sessionType, interval, tempo)
        // With a pace per repetition the verdict is the average miss of the paired reps, not one number for the whole set.
        val perRep = reps?.rows.orEmpty().filter { it.deltaSeconds != null && it.actualPaceSecondsPerKm != null }
        val judgedPace = when {
            perRep.isNotEmpty() -> perRep.map { it.actualPaceSecondsPerKm!! }.average()
            sessionType == SessionType.INTERVAL -> interval?.paceSecondsPerKm
            sessionType == SessionType.TEMPO -> tempo?.paceSecondsPerKm
            else -> activity.speedMs().takeIf { it > 0 }?.let { 1000.0 / it }
        }
        val band = if (plan.hasPaceBand) plan.paceFast!!..plan.paceSlow!! else null
        val target = when {
            perRep.isNotEmpty() -> perRep.map { ((it.paceFastSecondsPerKm ?: 0.0) + (it.paceSlowSecondsPerKm ?: 0.0)) / 2 }.average()
            band != null -> (band.start + band.endInclusive) / 2
            else -> plan.paceFast ?: plan.paceSlow
        }
        val paceDelta = when {
            perRep.isNotEmpty() -> perRep.map { it.deltaSeconds!! }.average()
            judgedPace == null -> null
            band != null -> when {
                judgedPace < band.start -> judgedPace - band.start
                judgedPace > band.endInclusive -> judgedPace - band.endInclusive
                else -> 0.0
            }
            target != null -> judgedPace - target
            else -> null
        }
        val reference = when {
            perRep.isNotEmpty() -> target
            band != null && judgedPace != null && band.start > 0 && band.endInclusive > 0 ->
                if (judgedPace < band.start) band.start else band.endInclusive
            else -> target
        }
        val paceDeltaPct = if (reference != null && reference > 0 && paceDelta != null) paceDelta / reference * 100 else null
        val verdictSeconds = if (perRep.isNotEmpty()) perRep.map { abs(it.deltaSeconds!!) }.average() else paceDelta?.let { abs(it) }
        val verdictPct = if (reference != null && reference > 0 && verdictSeconds != null) verdictSeconds / reference * 100 else null
        val easy = plan.kind == PlannedKind.EASY || plan.kind == PlannedKind.LONG || plan.kind == PlannedKind.RECOVERY
        val goodSeconds = if (easy) PLAN_EASY_GOOD_SECONDS else PLAN_PACE_GOOD_SECONDS
        val goodPct = if (easy) PLAN_EASY_GOOD_PCT else PLAN_PACE_GOOD_PCT
        val attentionSeconds = if (easy) PLAN_EASY_ATTENTION_SECONDS else PLAN_PACE_ATTENTION_SECONDS
        val attentionPct = if (easy) PLAN_EASY_ATTENTION_PCT else PLAN_PACE_ATTENTION_PCT
        // A band is already a tolerance of the owner's own: inside it, the app counts no difference. Just outside it,
        // the same margins as a single target decide whether it still counts as "volgens plan".
        val paceVerdict = when {
            target == null || paceDelta == null || paceDeltaPct == null || verdictSeconds == null || verdictPct == null ->
                PlanPaceVerdict.NO_TARGET
            verdictSeconds <= goodSeconds || verdictPct <= goodPct -> PlanPaceVerdict.ON_PLAN
            verdictSeconds <= attentionSeconds || verdictPct <= attentionPct -> PlanPaceVerdict.SLIGHTLY_OFF
            else -> PlanPaceVerdict.OFF
        }
        val paceTone = when (paceVerdict) {
            PlanPaceVerdict.ON_PLAN -> RatingTone.GOOD
            PlanPaceVerdict.SLIGHTLY_OFF -> RatingTone.ATTENTION
            PlanPaceVerdict.OFF -> RatingTone.BAD
            PlanPaceVerdict.NO_TARGET, PlanPaceVerdict.UNKNOWN -> RatingTone.UNKNOWN
        }
        val hrDelta = if (efficiency != null && efficiency.matches >= EfficiencyComparison.MIN_MATCHES) {
            efficiency.hrMedian?.let { median -> activity.averageHeartrate?.toDouble()?.minus(median) }
        } else null
        val intensity = when {
            hrDelta != null && hrDelta >= PLAN_HR_DIFF_BPM -> IntensityVerdict.HEAVIER
            hrDelta != null && hrDelta <= -PLAN_HR_DIFF_BPM -> IntensityVerdict.LIGHTER
            hrDelta != null -> IntensityVerdict.AS_PLANNED
            paceDeltaPct != null && paceDeltaPct <= -PLAN_PACE_INTENSITY_PCT -> IntensityVerdict.HEAVIER
            paceDeltaPct != null && paceDeltaPct >= PLAN_PACE_INTENSITY_PCT -> IntensityVerdict.LIGHTER
            paceDeltaPct != null -> IntensityVerdict.AS_PLANNED
            else -> IntensityVerdict.UNKNOWN
        }
        return PlanComparison(
            plannedKind = plan.kind,
            plannedForm = plan.form,
            plannedStructure = PlanDescription.full(plan),
            plannedDistanceKm = plan.plannedDistanceKm,
            expectedType = expected,
            actualType = sessionType,
            kindMatches = when {
                plan.kind.isRest -> false
                expected == null -> null
                expected == SessionType.STEADY -> sessionType == SessionType.STEADY || sessionType == SessionType.STRIDES
                else -> sessionType == expected
            },
            distanceActualKm = actualKm,
            distanceDeltaPct = distanceDelta,
            targetPaceSecondsPerKm = target,
            paceFastSecondsPerKm = plan.paceFast,
            paceSlowSecondsPerKm = plan.paceSlow,
            hasPaceBand = band != null || perRep.any { (it.paceFastSecondsPerKm ?: 0.0) < (it.paceSlowSecondsPerKm ?: 0.0) },
            distanceFromReps = plan.distanceKm == null && plan.plannedDistanceKm != null,
            judgedPaceSecondsPerKm = judgedPace,
            paceDeltaSeconds = paceDelta,
            paceDeltaPct = paceDeltaPct,
            paceVerdict = paceVerdict,
            paceTone = paceTone,
            intensity = intensity,
            comparableHr = efficiency?.hrMedian,
            hrDeltaBpm = hrDelta,
            comparableRuns = efficiency?.matches ?: 0,
            reps = reps,
        )
    }

    /** A moderate lap belongs to a planned pace band when it sits in it (with the attention margin for small misses). */
    private fun bandFits(paceSecondsPerKm: Double, fast: Double?, slow: Double?): Boolean {
        val bounds = listOfNotNull(fast, slow)
        if (bounds.isEmpty()) return false
        val low = bounds.min() - PLAN_PACE_ATTENTION_SECONDS
        val high = bounds.max() + PLAN_PACE_ATTENTION_SECONDS
        return paceSecondsPerKm in low..high
    }

    /**
     * The planned repetitions next to the reps the lap analysis found. Null when the owner planned no structure, or
     * for a long run: its blocks describe a progression and are not repetitions to count against laps.
     */
    private fun repComparison(
        plan: PlannedSession,
        sessionType: SessionType,
        interval: Interval?,
        tempo: Tempo?,
    ): RepComparison? {
        if (!plan.kind.stepsArePaceTarget) return null
        val planned = plan.plannedReps
        if (planned.isEmpty()) return null
        val recognized = if (sessionType == SessionType.INTERVAL) interval?.reps.orEmpty() else emptyList()
        val candidates = if (sessionType == SessionType.INTERVAL) {
            interval?.planCandidates?.ifEmpty { recognized.map { PlanCandidate(it) } }.orEmpty()
        } else {
            emptyList()
        }
        // Moderate float/tempo laps may only stand in for planned repetitions when the plan itself has more than one
        // pace band (an alternating or multi-step session). A single-band plan keeps pairing only real reps, so a
        // classic fast/float session is not counted as twice as many reps.
        val plannedBands = planned
            .mapNotNull { p -> if (p.paceFast != null || p.paceSlow != null) p.paceFast to p.paceSlow else null }
            .distinct()
        val allowExtra = plannedBands.size >= 2
        val usedExtras = mutableListOf<Rep>()

        // Pair in running order: each planned rep takes the next actual rep of about the same length, so one skipped
        // or extra rep does not shift every pair after it. A moderate extra lap only fills a row whose pace band it
        // actually matches, so it cannot steal a fast planned row.
        var next = 0
        val rows = planned.map { p ->
            var pick: Rep? = null
            var pickExtra = false
            var i = next
            while (i < candidates.size) {
                val candidate = candidates[i]
                val a = candidate.rep
                if (abs(a.distanceMeters - p.meters) <= p.meters * REP_MATCH_PCT / 100) {
                    val extraOk = !candidate.extra ||
                        (allowExtra && bandFits(a.paceSecondsPerKm, p.paceFast, p.paceSlow))
                    if (extraOk) {
                        pick = a
                        pickExtra = candidate.extra
                        next = i + 1
                        break
                    }
                }
                i++
            }
            if (pickExtra && pick != null) usedExtras += pick
            val pace = pick?.paceSecondsPerKm
            val fast = p.paceFast
            val slow = p.paceSlow
            // A single planned pace is a point; give it the same small margin the plan verdict uses.
            val lo = if (fast != null && fast == slow) fast - PLAN_PACE_GOOD_SECONDS else fast
            val hi = if (slow != null && fast == slow) slow + PLAN_PACE_GOOD_SECONDS else slow
            val delta = if (pace != null && lo != null && hi != null) {
                when {
                    pace < lo -> pace - lo
                    pace > hi -> pace - hi
                    else -> 0.0
                }
            } else null
            RepRow(p.number, p.meters, pick?.distanceMeters, fast, slow, pace, delta, delta?.let { it == 0.0 })
        }
        val actualReps = when (sessionType) {
            SessionType.INTERVAL -> interval?.repCount?.plus(usedExtras.size)
            SessionType.TEMPO -> tempo?.blockCount
            else -> null
        }
        val actualTotal = when (sessionType) {
            SessionType.INTERVAL -> (recognized.sumOf { it.distanceMeters } + usedExtras.sumOf { it.distanceMeters })
                .takeIf { it > 0 }
            SessionType.TEMPO -> tempo?.meters?.takeIf { it > 0 }
            else -> null
        }
        // For tempo a block is one planned step repetition: "3 x 2 km" is three blocks, "5 km" is one.
        val plannedCount = if (sessionType == SessionType.TEMPO) plan.steps.sumOf { it.reps } * plan.blockRepeat.coerceAtLeast(1) else planned.size
        val total = plan.repsMeters
        val rec = planned.dropLast(1).mapNotNull { it.recoverySeconds?.takeIf { s -> s > 0 }?.toDouble() }.takeIf { it.isNotEmpty() }?.average()
        val actualRecovery = if (sessionType == SessionType.INTERVAL) interval?.recoverySeconds else null
        val compared = rows.count { it.deltaSeconds != null }
        return RepComparison(
            plannedReps = plannedCount,
            actualReps = actualReps,
            repCountMatches = actualReps?.let { it == plannedCount },
            plannedTotalMeters = total,
            actualTotalMeters = actualTotal,
            totalDeltaPct = if (total > 0 && actualTotal != null) (actualTotal - total) / total * 100 else null,
            rows = if (sessionType == SessionType.INTERVAL) rows else emptyList(),
            compared = compared,
            withinBand = rows.count { it.within == true },
            plannedRecoverySeconds = rec,
            actualRecoverySeconds = actualRecovery,
            recoveryDeltaSeconds = if (rec != null && actualRecovery != null) actualRecovery - rec else null,
        )
    }

    private fun level(
        type: SessionType,
        interval: Interval?,
        tempo: Tempo?,
        steady: Steady?,
        race: Race?,
        lapCount: Int,
        activity: Activity,
        caveats: List<Caveat>,
    ): RatingLevel {
        if (activity.isTrainer || activity.isManual) return RatingLevel.INSUFFICIENT
        if (lapCount <= 1 && activity.averageHeartrate == null) return RatingLevel.INSUFFICIENT
        val tones = (when (type) {
            SessionType.INTERVAL -> listOfNotNull(
                interval?.consistency,
                interval?.recoveryTone,
                interval?.paceFadeTone,
                interval?.hrTrendTone,
            )
            SessionType.TEMPO -> tempo?.let { listOfNotNull(paceFadeTone(it.halves.fadePct), decouplingTone(it.halves)) }.orEmpty()
            SessionType.RACE -> listOfNotNull(race?.pacing)
            SessionType.STEADY, SessionType.STRIDES -> steady?.let { listOfNotNull(it.evenness, decouplingTone(it.halves)) }.orEmpty()
            SessionType.WALK -> emptyList()
        })
            .filter { it != RatingTone.UNKNOWN }
        return when {
            // No single aspect could be judged (no laps, no HR, or every aspect is outside what the data can support,
            // e.g. a hilly auto-lapped run): no level, instead of a green level that would suggest a verdict.
            tones.isEmpty() -> RatingLevel.INSUFFICIENT
            tones.contains(RatingTone.BAD) -> RatingLevel.OFF
            tones.contains(RatingTone.ATTENTION) -> RatingLevel.MIXED
            else -> RatingLevel.SOUND
        }
    }

    private fun paceFadeTone(fadePct: Double?): RatingTone = when {
        fadePct == null -> RatingTone.UNKNOWN
        fadePct > PACE_FADE_BAD_PCT -> RatingTone.BAD
        fadePct > PACE_FADE_ATTENTION_PCT -> RatingTone.ATTENTION
        else -> RatingTone.GOOD
    }

    private fun decouplingTone(h: Halves): RatingTone = when {
        h.decouplingPct == null || !h.comparable -> RatingTone.UNKNOWN
        h.decouplingPct > DECOUPLING_BAD_PCT -> RatingTone.BAD
        h.decouplingPct > DECOUPLING_ATTENTION_PCT -> RatingTone.ATTENTION
        else -> RatingTone.GOOD
    }

    private fun loadContext(activity: Activity, context: List<ContextRun>, baseline: PersonalBaseline?): Load {
        val date = ActivityTime.localDate(activity)
        val runs = context.filter { it.activity.isRun() && !it.activity.isManual }
        val last7 = runs.filter { !ActivityTime.localDate(it.activity).isBefore(date.minusDays(LOAD_DAYS - 1L)) && !ActivityTime.localDate(it.activity).isAfter(date) }
        val prev28 = runs.filter { !ActivityTime.localDate(it.activity).isBefore(date.minusDays(LOAD_DAYS + LOAD_COMPARE_DAYS - 1L)) && ActivityTime.localDate(it.activity).isBefore(date.minusDays(LOAD_DAYS - 1L)) }
        val km7 = last7.sumOf { it.activity.distance.toDouble() } / 1000
        val km28 = prev28.sumOf { it.activity.distance.toDouble() } / 1000
        val avg7 = if (prev28.isEmpty()) null else km28 / (LOAD_COMPARE_DAYS / LOAD_DAYS.toDouble())
        val change = if (avg7 != null && avg7 > 0) (km7 - avg7) / avg7 * 100 else null

        fun typeOf(run: ContextRun): SessionType =
            if (run.laps.size > 1 || run.activity.workoutType == 1) {
                SessionClassifier.classify(run.laps, run.activity.workoutType, TerrainClass.elevationPerKm(run.activity), run.activity, baseline)
            } else {
                SessionType.STEADY
            }
        val hardLast7 = last7.filter { typeOf(it).toSessionClass().hardByClass }
        val labels = hardLast7.map { typeOf(it) }
        val previous = context.filter { it.activity.startDate.isBefore(activity.startDate) && typeOf(it).toSessionClass().hardByClass }
            .maxByOrNull { it.activity.startDate }
        val previousAny = context.filter { it.activity.startDate.isBefore(activity.startDate) }.maxByOrNull { it.activity.startDate }
        val longest28 = runs.filter {
            !ActivityTime.localDate(it.activity).isBefore(date.minusDays(27)) && !ActivityTime.localDate(it.activity).isAfter(date)
        }.maxOfOrNull { it.activity.distance.toDouble() }?.div(1000)

        return Load(
            runsLast7 = last7.size,
            kmLast7 = km7,
            kmPrev28 = km28,
            kmAverage7 = avg7,
            changePct = change,
            hardSessions7 = hardLast7.size,
            hardSessionLabels = labels.map { it.name },
            longestKm28 = longest28,
            daysSinceHard = previous?.let { ChronoUnit.DAYS.between(ActivityTime.localDate(it.activity), date) },
            daysSinceAnyRun = previousAny?.let { ChronoUnit.DAYS.between(ActivityTime.localDate(it.activity), date) },
        )
    }

}
