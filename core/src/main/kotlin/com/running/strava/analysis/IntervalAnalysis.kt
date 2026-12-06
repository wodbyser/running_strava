package com.running.strava.analysis

import com.running.strava.analysis.TrainingAssessment.RatingTone
import com.running.strava.domain.Lap
import com.running.strava.domain.LapClassifier
import com.running.strava.domain.WorkoutStructure
import kotlin.math.abs
import kotlin.math.max

/**
 * One definition of "how consistently were the reps executed" for an interval session, shared by the training
 * rating and the performance pages.
 *
 * What it does:
 * - keeps only reps of the main, comparable size, so a warm-up interval, a cool-down interval, an incomplete rep or
 *   a second set of another length does not pollute the numbers;
 * - measures the spread with the coefficient of variation (CV = sample SD / mean pace), not with the fastest and
 *   slowest rep alone;
 * - measures fade with a robust trend over all comparable reps (Theil-Sen: the median of all pairwise slopes), not
 *   with the first versus the last rep;
 * - reports the pace trend and the heart-rate trend separately, so "tempo zakt weg" and "hartslag loopt op" stay
 *   distinguishable;
 * - uses thresholds per interval type (short speed, VO2max, long tempo), because a 400 m rep and a 3 km tempo rep
 *   cannot be judged by the same numbers;
 * - takes the recovery into account: when the later recoveries were clearly shorter, a pace fade is softened one step
 *   instead of being called a loss of form.
 *
 * All thresholds are APP HEURISTICS (class D), not validated science. They are documented on the pages as
 * "automatisch herkend" and "app-schatting".
 */
object IntervalAnalysis {

    /** Reps shorter than this are dominated by GPS noise and HR lag; no consistency or HR verdict. */
    const val SHORT_REP_SECONDS = 60

    /** At least this many comparable reps are needed for a verdict. */
    const val MIN_COMPARABLE_REPS = 3

    /** A recovery that varies more than this between reps counts as "not the same protocol". */
    const val RECOVERY_VARIES_RATIO = 1.25

    /** A recovery trend of at least this % (shorter later) can explain a pace fade. */
    const val RECOVERY_TREND_EXPLAINS_PCT = 15.0

    enum class Type(val label: String) {
        SHORT_SPEED("korte snelheid"),
        VO2MAX("middellange intervallen"),
        THRESHOLD("lange tempo-intervallen"),
    }

    data class Profile(
        val type: Type,
        val cvGoodPct: Double,
        val cvAttentionPct: Double,
        val paceFadeAttentionPct: Double,
        val paceFadeBadPct: Double,
        val hrRiseAttentionBpm: Double,
        val hrRiseBadBpm: Double,
        val judgeHrTrend: Boolean,
    )

    data class Rep(val lap: Lap, val paceSecondsPerKm: Double)

    /** Why there is no consistency verdict, in the same words the pages use. */
    enum class Reason { FEW_REPS, SHORT_REPS, MIXED_SIZES, HILLY }

    data class Result(
        val profile: Profile,
        /** The comparable reps the statistics were computed from (may be fewer than the displayed reps). */
        val reps: List<Rep>,
        /** All real reps before filtering (the displayed rep count). */
        val repCount: Int,
        val excludedReps: Int,
        val cvPct: Double?,
        /** Fastest-to-slowest spread, kept as context next to the CV. */
        val rangePct: Double?,
        val consistency: RatingTone,
        val paceFadePct: Double?,
        val paceFadeTone: RatingTone,
        val hrTrendBpm: Double?,
        val hrTrendTone: RatingTone,
        val recoverySeconds: Double?,
        val recoveryPace: Double?,
        val recoveryRatio: Double?,
        val recoveryTrendSeconds: Double?,
        val recoveryVaries: Boolean,
        val fadeExplainedByRecovery: Boolean,
        val comparable: Boolean,
        val reason: Reason?,
    ) {
        val type: Type get() = profile.type
    }

    /**
     * [reps] are the rep efforts (merged laps), in order. [recoverySecondsPerRep] is the recovery after each rep,
     * parallel to [reps]; [recoveryLaps] is the flat recovery block used for the recovery pace. [timeBased] may be
     * passed when the caller already knows it; otherwise it is derived from the reps.
     */
    fun analyze(
        reps: List<Lap>,
        recoverySecondsPerRep: List<Int?> = emptyList(),
        recoveryLaps: List<Lap> = emptyList(),
        timeBased: Boolean? = null,
        ladder: Boolean = false,
        hilly: Boolean = false,
    ): Result {
        val real = reps.filter { it.movingTime >= LapClassifier.MIN_REP_SECONDS && it.speedMs() > 0 }
        val tb = timeBased ?: isTimeBased(real)
        val main = if (ladder) emptyList() else mainGroup(real, tb)
        val used = main.ifEmpty { real }
        val profile = profileOf(used)
        val comparable = !ladder && main.size >= MIN_COMPARABLE_REPS
        val medianSeconds = median(used.map { it.movingTime.toDouble() }) ?: 0.0
        val statsAvailable = comparable && medianSeconds >= SHORT_REP_SECONDS && !hilly

        val paces = used.map { 1000.0 / it.speedMs() }
        val meanPace = if (paces.isNotEmpty()) paces.average() else 0.0
        val cv = if (statsAvailable) cvPct(paces) else null
        val range = if (statsAvailable && paces.size >= 2 && meanPace > 0) (paces.max() - paces.min()) / meanPace * 100 else null
        val consistency = when {
            !statsAvailable || cv == null -> RatingTone.UNKNOWN
            cv <= profile.cvGoodPct -> RatingTone.GOOD
            cv <= profile.cvAttentionPct -> RatingTone.ATTENTION
            else -> RatingTone.BAD
        }

        val paceFade = if (statsAvailable && paces.size >= 2 && meanPace > 0) {
            theilSen(paces)?.let { it * (paces.size - 1) / meanPace * 100 }
        } else null
        val rawPaceTone = if (!statsAvailable) {
            RatingTone.UNKNOWN
        } else {
            toneFor(paceFade, profile.paceFadeAttentionPct, profile.paceFadeBadPct)
        }

        val hrs = used.mapNotNull { it.averageHeartrate?.toDouble() }
        val hrTrend = if (comparable && profile.judgeHrTrend && hrs.size >= MIN_COMPARABLE_REPS) {
            theilSen(hrs)?.let { it * (hrs.size - 1) }
        } else null
        val hrTone = if (!statsAvailable || !profile.judgeHrTrend) {
            RatingTone.UNKNOWN
        } else {
            toneFor(hrTrend, profile.hrRiseAttentionBpm, profile.hrRiseBadBpm)
        }

        val recoveries = recoverySecondsPerRep.filterNotNull().map { it.toDouble() }
        val recoveryMean = if (recoveries.isNotEmpty()) recoveries.average() else null
        val recoveryVaries = recoveries.size >= 2 && recoveries.min() > 0 &&
            recoveries.max() / recoveries.min() > RECOVERY_VARIES_RATIO
        val recoveryTrend = if (recoveries.size >= 2) theilSen(recoveries)?.let { it * (recoveries.size - 1) } else null
        val recoveryPace = if (recoveryLaps.isNotEmpty()) {
            val d = recoveryLaps.sumOf { it.distance.toDouble() }
            val t = recoveryLaps.sumOf { it.movingTime }
            if (d > 0 && t > 0) t / (d / 1000.0) else null
        } else null
        val recoveryRatio = if (recoveryPace != null && meanPace > 0) recoveryPace / meanPace else null
        val fadeExplained = recoveryVaries && paceFade != null && paceFade > 0 &&
            recoveryTrend != null && recoveryMean != null && recoveryMean > 0 &&
            recoveryTrend / recoveryMean * 100 <= -RECOVERY_TREND_EXPLAINS_PCT
        val paceTone = if (fadeExplained) soften(rawPaceTone) else rawPaceTone

        val reason = when {
            real.size < MIN_COMPARABLE_REPS -> Reason.FEW_REPS
            ladder -> Reason.MIXED_SIZES
            main.size < MIN_COMPARABLE_REPS -> Reason.MIXED_SIZES
            medianSeconds < SHORT_REP_SECONDS -> Reason.SHORT_REPS
            hilly -> Reason.HILLY
            else -> null
        }

        return Result(
            profile = profile,
            reps = used.map { Rep(it, 1000.0 / it.speedMs()) },
            repCount = reps.size,
            excludedReps = (reps.size - used.size).coerceAtLeast(0),
            cvPct = cv,
            rangePct = range,
            consistency = consistency,
            paceFadePct = paceFade,
            paceFadeTone = paceTone,
            hrTrendBpm = hrTrend,
            hrTrendTone = hrTone,
            recoverySeconds = recoveryMean,
            recoveryPace = recoveryPace,
            recoveryRatio = recoveryRatio,
            recoveryTrendSeconds = recoveryTrend,
            recoveryVaries = recoveryVaries,
            fadeExplainedByRecovery = fadeExplained,
            comparable = comparable,
            reason = reason,
        )
    }

    /** The same recovery rule as on the training rating: < 3 % slower than the reps is no real recovery. */
    fun recoveryTone(ratio: Double?): RatingTone = when {
        ratio == null -> RatingTone.UNKNOWN
        ratio <= TrainingAssessment.RECOVERY_BAD_RATIO -> RatingTone.BAD
        ratio <= TrainingAssessment.RECOVERY_ATTENTION_RATIO -> RatingTone.ATTENTION
        else -> RatingTone.GOOD
    }

    /** Profile with the thresholds of the interval type. The median rep duration decides the type. */
    fun profileOf(reps: List<Lap>): Profile {
        val seconds = median(reps.map { it.movingTime.toDouble() }) ?: 0.0
        val distance = median(reps.map { it.distance.toDouble() }) ?: 0.0
        val type = when {
            seconds < 120 || (distance < 600 && seconds < 180) -> Type.SHORT_SPEED
            seconds >= 360 || distance >= 2000 -> Type.THRESHOLD
            else -> Type.VO2MAX
        }
        return when (type) {
            Type.SHORT_SPEED -> Profile(
                type, cvGoodPct = 2.5, cvAttentionPct = 5.0,
                paceFadeAttentionPct = 4.0, paceFadeBadPct = 8.0,
                hrRiseAttentionBpm = 10.0, hrRiseBadBpm = 20.0, judgeHrTrend = false,
            )
            Type.VO2MAX -> Profile(
                type, cvGoodPct = 1.5, cvAttentionPct = 3.0,
                paceFadeAttentionPct = 3.0, paceFadeBadPct = 6.0,
                hrRiseAttentionBpm = 6.0, hrRiseBadBpm = 12.0, judgeHrTrend = true,
            )
            Type.THRESHOLD -> Profile(
                type, cvGoodPct = 1.25, cvAttentionPct = 2.5,
                paceFadeAttentionPct = 2.5, paceFadeBadPct = 5.0,
                hrRiseAttentionBpm = 5.0, hrRiseBadBpm = 10.0, judgeHrTrend = true,
            )
        }
    }

    /** Coefficient of variation of the rep paces in %, sample SD (n - 1), null for fewer than two values. */
    fun cvPct(paces: List<Double>): Double? {
        if (paces.size < 2) return null
        val mean = paces.average()
        if (mean <= 0) return null
        val sd = kotlin.math.sqrt(paces.sumOf { (it - mean) * (it - mean) } / (paces.size - 1))
        return sd / mean * 100
    }

    /** True when the reps are time-based (durations nearly equal and varying less than the distances). */
    fun isTimeBased(reps: List<Lap>): Boolean {
        if (reps.size < 2) return false
        val dur = reps.map { it.movingTime.toDouble() }
        val dist = reps.map { it.distance.toDouble() }
        val durSpread = spread(dur)
        val distSpread = spread(dist)
        return durSpread <= 0.03 && durSpread < distSpread
    }

    private fun spread(values: List<Double>): Double {
        val max = values.maxOrNull() ?: return 0.0
        val min = values.minOrNull() ?: return 0.0
        return if (max <= 0) 0.0 else (max - min) / max
    }

    private fun mainGroup(reps: List<Lap>, timeBased: Boolean): List<Lap> {
        if (reps.isEmpty()) return emptyList()
        val key = { lap: Lap -> if (timeBased) lap.movingTime.toDouble() else lap.distance.toDouble() }
        val groups = mutableListOf<MutableList<Lap>>()
        for (rep in reps) {
            val group = groups.firstOrNull { within(key(rep), key(it.first())) }
            if (group != null) group.add(rep) else groups.add(mutableListOf(rep))
        }
        return groups.maxWithOrNull(compareBy<List<Lap>> { it.size }.thenBy { g -> g.sumOf { it.movingTime } })
            ?: emptyList()
    }

    private fun within(a: Double, b: Double): Boolean =
        a > 0 && b > 0 && abs(a - b) / max(a, b) <= WorkoutStructure.SAME_SIZE_TOLERANCE + 1e-9

    /** Median of all pairwise slopes (Theil-Sen): robust against one bad rep. */
    private fun theilSen(values: List<Double>): Double? {
        if (values.size < 2) return null
        val slopes = mutableListOf<Double>()
        for (i in values.indices) {
            for (j in i + 1 until values.size) {
                slopes += (values[j] - values[i]) / (j - i).toDouble()
            }
        }
        return median(slopes)
    }

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    private fun toneFor(value: Double?, attention: Double, bad: Double): RatingTone = when {
        value == null -> RatingTone.UNKNOWN
        value > bad -> RatingTone.BAD
        value > attention -> RatingTone.ATTENTION
        else -> RatingTone.GOOD
    }

    private fun soften(tone: RatingTone): RatingTone = when (tone) {
        RatingTone.BAD -> RatingTone.ATTENTION
        RatingTone.ATTENTION -> RatingTone.GOOD
        else -> tone
    }
}
