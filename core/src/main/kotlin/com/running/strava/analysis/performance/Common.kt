package com.running.strava.analysis.performance

import com.running.evidence.Conclusions
import com.running.evidence.EffectDirection
import com.running.evidence.Evidence
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

object PerformanceAlgorithm {
    /**
     * v4: temperature comparisons between runs use only the external Open-Meteo weather temperature; the Strava
     * sensor temperature is single-run display only. Bumped so cached per-run analyses are recomputed.
     */
    const val VERSION = "performance-v4"
}

/** All thresholds are PROPOSALS (design section 2.4), UNVERIFIED, and configurable via `garmin.performance.*`. */
data class PerformanceConfig(
    val warmupMinutes: Int = 10,
    val minSteadyWindowMinutes: Int = 30,
    val speedCvLimit: Double = 0.10,
    val elevationLimitMPerKm: Double = 15.0,
    val minHrCoverage: Double = 0.90,
    val minRunsTrend: Int = 5,
    val minRunsDrift: Int = 5,
    val minDurabilityMinutes: Int = 75,
    val minRunsDurability: Int = 5,
    val minLongRunsList: Int = 3,
    val minLongRunsTrend: Int = 5,
    val minIntervalSessions: Int = 3,
    val minHrrMeasurements: Int = 10,
    val minPowerRuns: Int = 5,
    val minPowerCoverage: Double = 0.70,
    val minConsistencyWeeks: Int = 8,
    val maxTempGapC: Double = 8.0,
    /** Use minute 20-30 as durability baseline when it is reliable. Set false to keep the old minute 10-20 baseline. */
    val durabilityLateBaseline: Boolean = true,
) {
    val warmupSeconds: Double get() = warmupMinutes * 60.0

    companion object {
        val DEFAULT = PerformanceConfig()
    }
}

/** Direction of a slow variable between two windows. Whether a direction is favourable is stated per indicator. */
enum class Direction(val text: String) {
    HIGHER("hoger"),
    LOWER("lager"),
    /** A measured difference under the practical threshold: not nothing, but not an improvement or a decline either. */
    BELOW_THRESHOLD("klein verschil, onder de drempel"),
    STABLE("geen verschil aangetoond"),
    UNCERTAIN("indicatie"),
    INSUFFICIENT("onvoldoende data"),
}

object Stats {
    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }

    fun mean(values: List<Double>): Double? = if (values.isEmpty()) null else values.average()

    /** Sample standard deviation (n - 1), null for fewer than 2 values. */
    fun sd(values: List<Double>): Double? {
        if (values.size < 2) return null
        val m = values.average()
        return sqrt(values.sumOf { (it - m).pow(2) } / (values.size - 1))
    }

    /** Coefficient of variation (sample SD / mean), null when undefined. */
    fun cv(values: List<Double>): Double? {
        val m = mean(values) ?: return null
        val sd = sd(values) ?: return null
        return if (m > 0) sd / m else null
    }
}

/**
 * Verdict on the difference of per-run values (percentage points, bpm) between an earlier window A and a recent
 * window B, through the one evidence layer. APP HEURISTIC. A difference beyond the practical [threshold] is only
 * strong evidence with enough observations and a significant Welch t-test; a significant difference that stays under
 * the threshold is BELOW_THRESHOLD ("measured, not meaningful"), and STABLE means no difference was shown at all.
 */
object DifferenceTrend {
    data class Result(
        val direction: Direction,
        val difference: Double?,
        val nA: Int,
        val nB: Int,
        val medianA: Double?,
        val medianB: Double?,
        val evidence: Evidence = Evidence.INSUFFICIENT,
        val effectG: Double? = null,
        val pValue: Double? = null,
    )

    fun evaluate(a: List<Double>, b: List<Double>, minN: Int, threshold: Double): Result {
        val medA = Stats.median(a)
        val medB = Stats.median(b)
        val conclusion = Conclusions.compareAbsolute(a, b, minN, threshold, threshold)
        val direction = when (conclusion.evidence) {
            Evidence.INSUFFICIENT -> Direction.INSUFFICIENT
            Evidence.STRONG -> if (conclusion.direction == EffectDirection.HIGHER) Direction.HIGHER else Direction.LOWER
            Evidence.NO_DIFFERENCE -> Direction.STABLE
            Evidence.BELOW_THRESHOLD -> Direction.BELOW_THRESHOLD
            Evidence.INDICATION -> Direction.UNCERTAIN
        }
        return Result(
            direction, conclusion.effect.absoluteChange, a.size, b.size, medA, medB,
            conclusion.evidence, conclusion.effect.hedgesG, conclusion.pValue,
        )
    }
}
