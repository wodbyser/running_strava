package com.running.strava.analysis

import com.running.evidence.Conclusion
import com.running.evidence.Conclusions
import com.running.evidence.Evidence
import com.running.garmin.domain.GarminHeartRateZones
import com.running.strava.domain.Activity
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Efficiency factor (EF) = speed (m/s) / heart rate (bpm). ×60 this is metres per heartbeat (EF 0.022 ≈ 1.3 m
 * per beat). A trend PROXY for aerobic
 * fitness (known from TrainingPeaks), strongly affected by terrain, heat, fatigue and HR-strap quality.
 *
 * Pooled over several items it is computed as total distance / total heartbeats:
 *   EF = (Σd / Σt) / (Σ(hr·t) / Σt) = Σd / Σ(hr·t)
 * i.e. distance-weighted speed over time-weighted HR, using ONLY items that have both speed and HR.
 */
object EfficiencyFactor {
    data class Sample(val distanceMeters: Double, val seconds: Double, val hr: Double?)

    /**
     * One [Sample] on the day it happened: an easy run, or one rep of an interval session. A page that shows the
     * efficiency per week pools the samples of that week, so the weeks add up to the number of the whole block.
     */
    data class DatedSample(val date: LocalDate, val sample: Sample)

    fun usable(samples: List<Sample>) = samples.filter { it.hr != null && it.hr > 0 && it.seconds > 0 && it.distanceMeters > 0 }

    fun pooled(samples: List<Sample>): Double? {
        val u = usable(samples)
        if (u.isEmpty()) return null
        val beats = u.sumOf { it.hr!! * it.seconds }
        return u.sumOf { it.distanceMeters } / beats
    }

    /** Time-weighted average HR over the usable samples. */
    fun avgHr(samples: List<Sample>): Double? {
        val u = usable(samples)
        val t = u.sumOf { it.seconds }
        return if (t > 0) u.sumOf { it.hr!! * it.seconds } / t else null
    }

    /** Distance / time over the usable samples (so pace and HR describe the same population). */
    fun avgSpeed(samples: List<Sample>): Double? {
        val u = usable(samples)
        val t = u.sumOf { it.seconds }
        return if (t > 0) u.sumOf { it.distanceMeters } / t else null
    }

    /** EF shown in Dutch notation with four decimals, e.g. 0,0214. */
    fun format(ef: Double?): String = Format.ef(ef)
}

/**
 * App verdict on an EF change between two periods. HEURISTIC, through the one evidence layer ([Conclusions]):
 * - fewer than [minSessions] sessions with HR in either period → INSUFFICIENT_DATA;
 * - a Welch t-test (correct degrees of freedom) with a difference of at least [THRESHOLD_PCT] % and a Hedges' g of
 *   at least 0.2 → IMPROVED / DECLINED, but only with at least [Conclusions.STRONG_MIN_PER_SIDE] sessions per period;
 *   below that it stays an indication (UNCERTAIN), however clean the numbers look;
 * - a statistically detectable change that stays inside ±[THRESHOLD_PCT] % → BELOW_THRESHOLD: measured, but too
 *   small to call an improvement or a decline (never STABLE, because a difference was shown);
 * - when the pooled and per-session change both stay inside ±[THRESHOLD_PCT] % without a significant test → STABLE
 *   (no meaningful change shown, which is not the same as proven equal);
 * - everything else is UNCERTAIN with [Evidence.INDICATION].
 */
object EfVerdict {
    const val THRESHOLD_PCT = 3.0
    const val MIN_EASY_RUNS = 5
    const val MIN_INTERVAL_SESSIONS = 3

    enum class Status { INSUFFICIENT_DATA, STABLE, BELOW_THRESHOLD, UNCERTAIN, IMPROVED, DECLINED }

    data class Result(
        val status: Status,
        val changePct: Double?,
        val nA: Int,
        val nB: Int,
        val sdA: Double?,
        val sdB: Double?,
        /** The evidence class behind [status]; UNCERTAIN and STABLE both carry one, so the page can say why. */
        val evidence: Evidence = Evidence.INSUFFICIENT,
        /** Hedges' g of the per-session values. */
        val effectG: Double? = null,
        val pValue: Double? = null,
        /** True only when an equivalence test shows the change stays inside the practical band. */
        val equivalent: Boolean = false,
    )

    fun evaluate(pooledA: Double?, pooledB: Double?, perSessionA: List<Double>, perSessionB: List<Double>, minSessions: Int): Result {
        val nA = perSessionA.size
        val nB = perSessionB.size
        val sdA = sd(perSessionA)
        val sdB = sd(perSessionB)
        val conclusion: Conclusion = Conclusions.compare(perSessionA, perSessionB, minSessions, THRESHOLD_PCT, THRESHOLD_PCT)
        val change = if (pooledA != null && pooledB != null && pooledA != 0.0) (pooledB - pooledA) / pooledA * 100 else null
        if (pooledA == null || pooledB == null || pooledA == 0.0 || conclusion.evidence == Evidence.INSUFFICIENT) {
            return Result(Status.INSUFFICIENT_DATA, change, nA, nB, sdA, sdB, conclusion.evidence, conclusion.effect.hedgesG, conclusion.pValue)
        }
        val sessionChange = conclusion.effect.pctChange
        val sessionDiff = conclusion.effect.absoluteChange
        // Direction and significance are judged on the per-session means. The pooled change (shown to the user) must
        // point the same way and exceed the band; if the two statistics disagree the data do not support a direction.
        val agree = change != null && sessionDiff != null && sign(change) == sign(sessionDiff)
        val strong = conclusion.evidence == Evidence.STRONG && agree && change != null &&
            abs(change) > THRESHOLD_PCT && abs(sessionChange ?: 0.0) > THRESHOLD_PCT
        val status = when {
            strong -> if (sessionDiff!! > 0) Status.IMPROVED else Status.DECLINED
            conclusion.evidence == Evidence.BELOW_THRESHOLD && agree && change != null && abs(change) <= THRESHOLD_PCT &&
                abs(sessionChange ?: 0.0) <= THRESHOLD_PCT -> Status.BELOW_THRESHOLD
            conclusion.evidence == Evidence.NO_DIFFERENCE && agree && change != null && abs(change) <= THRESHOLD_PCT &&
                abs(sessionChange ?: 0.0) <= THRESHOLD_PCT -> Status.STABLE
            else -> Status.UNCERTAIN
        }
        return Result(status, change, nA, nB, sdA, sdB, conclusion.evidence, conclusion.effect.hedgesG, conclusion.pValue, conclusion.equivalent)
    }

    /** Sample standard deviation (n - 1), null for fewer than 2 values. */
    fun sd(v: List<Double>): Double? {
        if (v.size < 2) return null
        val m = v.average()
        return sqrt(v.sumOf { (it - m).pow(2) } / (v.size - 1))
    }
}

/**
 * Riegel (1981): T2 = T1 · (D2 / D1)^1.06. Established model, derived from continuous maximal efforts of
 * roughly 3.5 to 230 minutes. It assumes the anchor was an all-out effort and that the runner is equally
 * trained for the target distance (typically optimistic for the marathon).
 */
object RacePredictor {
    const val RIEGEL_EXPONENT = 1.06
    const val MIN_RATIO = 0.4
    const val MAX_RATIO = 2.5
    const val MIN_ANCHORS = 2
    const val MIN_VALID_SECONDS = 210.0
    const val MAX_VALID_SECONDS = 230.0 * 60

    /** How the single-anchor predictions are combined (race-v4). */
    enum class Weighting { PLAIN, RECENCY }

    /**
     * The prediction model: exponent and weighting. [timeConstantDays] is only used with [Weighting.RECENCY]: an anchor's weight is
     * exp(-ageDays / timeConstantDays), an exponential decay with this e-folding time (at ageDays = timeConstantDays the weight
     * is exp(-1) ≈ 36.8 %, not 50 %). The default is the Phase A model, so existing callers keep their behaviour.
     */
    data class Model(
        val exponent: Double = RIEGEL_EXPONENT,
        val weighting: Weighting = Weighting.PLAIN,
        val timeConstantDays: Double = 42.0,
    ) {
        /** Recency weight of an anchor at [ageDays]: the implemented e-folding decay, exp(-ageDays / timeConstantDays). */
        fun recencyWeight(ageDays: Int): Double = kotlin.math.exp(-ageDays.toDouble() / timeConstantDays)

        companion object {
            val DEFAULT = Model()
        }
    }

    data class Anchor(val distanceMeters: Double, val seconds: Double, val source: String, val ageDays: Int = 0)

    data class Prediction(
        val targetMeters: Double,
        val seconds: Double,
        val lowSeconds: Double,
        val highSeconds: Double,
        val anchors: List<Anchor>,
        /** Predicted time outside Riegel's 3.5-230 min range: show, but flag. */
        val outsideValidRange: Boolean,
    )

    fun riegel(knownSeconds: Double, knownMeters: Double, targetMeters: Double, exponent: Double = RIEGEL_EXPONENT): Double =
        knownSeconds * (targetMeters / knownMeters).pow(exponent)

    /** Weighted median of the Riegel predictions from all valid anchors within 0.4-2.5x of the target, or null if < 2. */
    fun predict(targetMeters: Double, anchors: List<Anchor>, model: Model = Model.DEFAULT): Prediction? {
        val usable = anchors.filter {
            it.distanceMeters > 0 && it.seconds >= MIN_VALID_SECONDS && it.seconds <= MAX_VALID_SECONDS &&
                (targetMeters / it.distanceMeters) in MIN_RATIO..MAX_RATIO
        }
        if (usable.size < MIN_ANCHORS) return null
        val predictions = usable.map { riegel(it.seconds, it.distanceMeters, targetMeters, model.exponent) }
        val median = when (model.weighting) {
            Weighting.PLAIN -> median(predictions.sorted())
            Weighting.RECENCY -> weightedMedian(predictions, usable.map { model.recencyWeight(it.ageDays) })
        }
        return Prediction(
            targetMeters = targetMeters,
            seconds = median,
            lowSeconds = predictions.min(),
            highSeconds = predictions.max(),
            anchors = usable,
            outsideValidRange = median < MIN_VALID_SECONDS || median > MAX_VALID_SECONDS,
        )
    }

    fun median(sorted: List<Double>): Double {
        val n = sorted.size
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2
    }

    /** Median where every value carries a weight. Zero or negative weights are ignored. */
    fun weightedMedian(values: List<Double>, weights: List<Double>): Double {
        require(values.size == weights.size) { "values and weights must have the same size" }
        val pairs = values.zip(weights).filter { it.second > 0 }.sortedBy { it.first }
        if (pairs.isEmpty()) return median(values)
        val total = pairs.sumOf { it.second }
        var acc = 0.0
        for ((v, w) in pairs) {
            acc += w
            if (acc >= total / 2) return v
        }
        return pairs.last().first
    }

    /** Avoid false precision: 5 s below 20 min, 15 s below 1 h, whole minutes above. */
    fun roundSeconds(s: Double): Double {
        val step = when {
            s < 20 * 60 -> 5.0
            s < 60 * 60 -> 15.0
            else -> 60.0
        }
        return Math.round(s / step) * step
    }
}

/** Heart-rate zones. Percentages are textbook conventions; individual thresholds differ. */
object HrZones {
    /**
     * A run with average HR >= this fraction of (estimated) max HR is a hard continuous effort (race-like), not
     * an easy run. HEURISTIC: 85 % HRmax is the usual lower bound of threshold/tempo intensity; easy running is
     * typically below ~75-80 %.
     */
    const val HARD_EFFORT_FRACTION = 0.85

    fun isHardEffort(avgHr: Number?, maxHr: Int?): Boolean =
        avgHr != null && maxHr != null && maxHr > 0 && avgHr.toDouble() >= maxHr * HARD_EFFORT_FRACTION

    data class Zone(val zone: Int, val name: String, val description: String, val minBpm: Int, val maxBpm: Int, val pct: String)

    private val BOUNDS = listOf(0.50, 0.60, 0.70, 0.80, 0.90, 1.00)
    private val NAMES = listOf("Herstel", "Duur", "Matig", "Drempel", "VO2max")
    private val DESCRIPTIONS = listOf(
        "Zeer licht: herstellopen, warming-up en cooling-down.",
        "Licht: rustige duurlopen, aerobe basis. Moet vlot en ontspannen aanvoelen.",
        "Matig: steady duurloop; rond marathontempo voor veel lopers.",
        "Zwaar: tempolopen rond de (lactaat)drempel.",
        "Zeer zwaar: korte intervallen richting maximale inspanning.",
    )

    /** Non-overlapping integer ranges: zone i covers [round(p_i·X), round(p_{i+1}·X) − 1], last zone up to max. */
    private fun build(maxHr: Int, bpmAt: (Double) -> Int, suffix: String): List<Zone> =
        (0 until 5).map { i ->
            val lo = bpmAt(BOUNDS[i])
            val hi = if (i == 4) maxHr else bpmAt(BOUNDS[i + 1]) - 1
            Zone(i + 1, NAMES[i], DESCRIPTIONS[i], lo, hi, "${(BOUNDS[i] * 100).roundToInt()}-${(BOUNDS[i + 1] * 100).roundToInt()}%$suffix")
        }

    fun pctMax(maxHr: Int): List<Zone> = build(maxHr, { p -> (p * maxHr).roundToInt() }, "")

    /** Karvonen / heart-rate reserve: RHR + p · (HRmax − RHR). Requires a real resting HR. */
    fun karvonen(maxHr: Int, restingHr: Int): List<Zone> =
        build(maxHr, { p -> (restingHr + p * (maxHr - restingHr)).roundToInt() }, " HRR")

    /**
     * App ESTIMATE of max HR: 95th percentile (nearest rank) of the per-run max HR values, to ignore strap
     * spikes. From [SPIKE_PROOF_MIN_RUNS] runs on the top 5 % never sets the estimate, so one outlier cannot move
     * the zones; below that the p95 is computed over too few values and one spike can still pull it up (and under
     * five runs the app has no choice but the plain maximum). It is a lower bound of the true max HR unless the
     * runner regularly runs all-out.
     */
    fun estimateMaxHr(perRunMax: List<Int>): Int? {
        if (perRunMax.isEmpty()) return null
        val s = perRunMax.sorted()
        if (s.size < 5) return s.last()
        val rank = ceil(0.95 * s.size).toInt().coerceIn(1, s.size)
        return s[rank - 1]
    }

    /** From this many runs the p95 is spike-proof; the physiology page uses it for its "voorlopig" wording. */
    const val SPIKE_PROOF_MIN_RUNS = 20

    /**
     * The runs the max-HR estimate is based on: the 12 months before [now]; if there are none, all runs.
     * Shared by the coach page and the period comparison so both use the same max HR.
     */
    fun maxHrWindow(runs: List<Activity>, now: ZonedDateTime): List<Activity> =
        runs.filter { it.startDate.isAfter(now.minusYears(1)) }.ifEmpty { runs }

    /** [estimateMaxHr] over the per-run max HR of [maxHrWindow]. */
    fun estimateMaxHrForRuns(runs: List<Activity>, now: ZonedDateTime): Int? =
        estimateMaxHr(maxHrWindow(runs, now).mapNotNull { it.maxHeartrate?.toInt() })

    /**
     * The one max-HR policy. A value the owner set by hand wins over everything, because that is the only way to
     * correct a wrong measurement without it leaking into every analysis. Then a usable Garmin setting, because it is
     * a value the owner measured and entered; otherwise the app estimate. No page chooses a source on its own.
     * [garminMaxHr] is null when Garmin stored no usable setting; [manualMaxHr] is null when there is no override.
     */
    fun resolveMaxHr(
        runs: List<Activity>,
        garminMaxHr: Int?,
        now: ZonedDateTime,
        manualMaxHr: Int? = null,
    ): MaxHrChoice? {
        if (manualMaxHr != null && manualMaxHr > 0) return MaxHrChoice(manualMaxHr, MaxHrSource.MANUAL_SETTING)
        if (garminMaxHr != null && garminMaxHr > 0) return MaxHrChoice(garminMaxHr, MaxHrSource.GARMIN_SETTING)
        return estimateMaxHrForRuns(runs, now)?.let { MaxHrChoice(it, MaxHrSource.APP_ESTIMATE) }
    }

    /** Same policy, over Garmin's stored settings instead of one value. */
    fun resolveMaxHr(
        runs: List<Activity>,
        garminRows: List<GarminHeartRateZones>,
        now: ZonedDateTime,
        manualMaxHr: Int? = null,
    ): MaxHrChoice? = resolveMaxHr(runs, garminSetting(garminRows)?.maxHr, now, manualMaxHr)

    /** Garmin's own max-HR setting: the running row wins over the default row. Null when Garmin stored none. */
    fun garminSetting(rows: List<GarminHeartRateZones>): GarminHeartRateZones? =
        rows.firstOrNull { it.sport.equals("RUNNING", true) && (it.maxHr ?: 0) > 0 }
            ?: rows.firstOrNull { it.sport.equals("DEFAULT", true) && (it.maxHr ?: 0) > 0 }
}

enum class MaxHrSource(val text: String) {
    MANUAL_SETTING("handmatig ingesteld"),
    GARMIN_SETTING("Garmin-instelling"),
    APP_ESTIMATE("app-schatting"),
}

data class MaxHrChoice(val maxHr: Int, val source: MaxHrSource)
