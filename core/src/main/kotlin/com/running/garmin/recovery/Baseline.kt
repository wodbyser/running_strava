package com.running.garmin.recovery

import com.running.garmin.domain.GarminDailyRecord
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max

object RecoveryAlgorithm {
    /**
     * v3: stricter bands (1.5 and 2.5 robust SD instead of 1 and 2), one-sided sleep duration and Body Battery, and a
     * central one-versus-multiple conclusion (owner feedback 2026-12-04).
     */
    const val VERSION = "recovery-v3"
}

enum class DeviationBand { WITHIN, DEVIATING, STRONG }

/**
 * Which side of the own norm counts as deviating. Most metrics use both sides. Resting heart rate is one-sided: only a
 * value above the own norm is a signal, because a lower resting heart rate is not a warning (owner decision 2026-11-16:
 * "lage hartslag is juist goed"). Sleep duration and Body Battery at waking are one-sided the other way: only a value
 * below the own norm is a signal, because a longer night or a higher Body Battery is not a warning (2026-12-04).
 */
enum class NormSide { BOTH_SIDES, HIGHER_ONLY, LOWER_ONLY }

/**
 * Every period the recovery analysis uses. Defaults are the documented ones; the page lets the user change them.
 * Minimum counts scale with the window (70 % of the days, as [Baseline.minimumCount]).
 */
data class RecoveryWindows(
    /** Own norm: median of the N days before the day. */
    val normDays: Int = Baseline.PRIMARY_WINDOW,
    /** Trend: median of the last N days ... */
    val trendRecentDays: Int = Trend.RECENT_DAYS,
    /** ... against the N days before those. */
    val trendBaselineDays: Int = Trend.BASELINE_DAYS,
    val debtNights: Int = SleepAnalysis.DEBT_DAYS,
    val regularityNights: Int = SleepAnalysis.REGULARITY_DAYS,
    val chartDays: Int = RecoveryAnalyzer.CHART_DAYS,
    val tableDays: Int = RecoveryAnalyzer.RECENT_DAYS,
) {
    /** Days of stored rows needed before the shown day. */
    val historyDays: Int get() = maxOf(RecoveryAnalyzer.HISTORY_DAYS, chartDays + normDays, trendRecentDays + trendBaselineDays, trendRecentDays + normDays, tableDays + normDays)

    companion object {
        val DEFAULT = RecoveryWindows()
    }
}

enum class BaselineStatus { OK, INSUFFICIENT }

/**
 * One baseline window. `n` is the number of days with a value in the window, `needed` the minimum (70 % of the days).
 * Below the minimum there is no median and no deviation. `value` and `deviation` refer to the evaluated day.
 */
data class BaselineResult(
    val windowDays: Int,
    val n: Int,
    val needed: Int,
    val status: BaselineStatus,
    val median: Double?,
    val robustSd: Double?,
    val value: Double?,
    val deviation: Double?,
    val band: DeviationBand?,
)

/** Pure personal-baseline machinery (docs/archive/garmin-phase-2-design.md section 2.1). Spring-free. */
object Baseline {
    val WINDOWS = listOf(7, 28, 60, 90)
    const val PRIMARY_WINDOW = 28
    const val SD_FLOOR = 1.0
    const val MAD_SCALE = 1.4826

    /**
     * A value counts as deviating from 1.5 robust SD and as strongly deviating from 2.5. The earlier 1 and 2 SD were too
     * eager: with four components, chance alone already made a warning fire on about a third of normal mornings, and a
     * warning that fires that often is ignored. These are app estimates, calibrated on the owner's own history (see
     * [ReadinessHistory.baseRate]) and not externally validated.
     */
    const val DEVIATING_AT = 1.5
    const val STRONG_AT = 2.5

    /** 70 % of the window, rounded up, in integer arithmetic: 7 gives 5, 28 gives 20, 60 gives 42, 90 gives 63. */
    fun minimumCount(windowDays: Int): Int = (windowDays * 7 + 9) / 10

    fun median(values: List<Double>): Double {
        require(values.isNotEmpty()) { "median of an empty list" }
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    fun robustSd(values: List<Double>, median: Double = median(values)): Double =
        max(MAD_SCALE * median(values.map { abs(it - median) }), SD_FLOOR)

    /**
     * The distance from the norm on the side that counts, in robust SD. Values on the safe side give 0, so a lower
     * resting heart rate or a longer night can never become a warning.
     */
    fun outside(deviation: Double, side: NormSide = NormSide.BOTH_SIDES): Double = when (side) {
        NormSide.BOTH_SIDES -> abs(deviation)
        NormSide.HIGHER_ONLY -> max(deviation, 0.0)
        NormSide.LOWER_ONLY -> max(-deviation, 0.0)
    }

    fun band(deviation: Double, side: NormSide = NormSide.BOTH_SIDES): DeviationBand {
        val a = outside(deviation, side)
        return when {
            a < DEVIATING_AT -> DeviationBand.WITHIN
            a < STRONG_AT -> DeviationBand.DEVIATING
            else -> DeviationBand.STRONG
        }
    }

    /** Values of the `days` calendar days before `date`. `date` itself is never part of its own window. */
    fun windowBefore(series: Map<LocalDate, Double>, date: LocalDate, days: Int): List<Double> =
        (1..days).mapNotNull { series[date.minusDays(it.toLong())] }

    fun compute(
        series: Map<LocalDate, Double>,
        date: LocalDate,
        windowDays: Int,
        value: Double? = series[date],
        side: NormSide = NormSide.BOTH_SIDES,
    ): BaselineResult = fromValues(windowBefore(series, date, windowDays), windowDays, minimumCount(windowDays), value, side)

    fun fromValues(values: List<Double>, windowDays: Int, needed: Int, value: Double?, side: NormSide = NormSide.BOTH_SIDES): BaselineResult {
        if (values.size < needed) {
            return BaselineResult(windowDays, values.size, needed, BaselineStatus.INSUFFICIENT, null, null, value, null, null)
        }
        val median = median(values)
        val sd = robustSd(values, median)
        val deviation = value?.let { (it - median) / sd }
        return BaselineResult(windowDays, values.size, needed, BaselineStatus.OK, median, sd, value, deviation, deviation?.let { band(it, side) })
    }
}

enum class SustainedDirection { HIGHER, LOWER, NONE, INSUFFICIENT }

/**
 * Trend: median of the 7 days ending at D (at least 5 values) against the 60 day baseline of days D-66 to D-7
 * (at least 42 values), plus the sustained-deviation rule: at least 5 of the last 7 daily deviations against the
 * 28 day baseline point the same way with |deviation| >= [Baseline.DEVIATING_AT].
 */
data class TrendResult(
    val status: BaselineStatus,
    val recentN: Int,
    val recentMedian: Double?,
    val baselineN: Int,
    val baselineMedian: Double?,
    val baselineSd: Double?,
    val deviation: Double?,
    val sustained: SustainedDirection,
    val sustainedDaysEvaluated: Int,
    val sustainedDaysHigher: Int,
    val sustainedDaysLower: Int,
)

object Trend {
    const val RECENT_DAYS = 7
    const val RECENT_MIN = 5
    const val BASELINE_DAYS = 60
    const val SUSTAINED_MIN = 5

    fun evaluate(series: Map<LocalDate, Double>, date: LocalDate, w: RecoveryWindows = RecoveryWindows.DEFAULT, side: NormSide = NormSide.BOTH_SIDES): TrendResult {
        val recentDays = w.trendRecentDays
        // 5 of 7 for the defaults; scales with the chosen window.
        val recentMin = Baseline.minimumCount(recentDays)
        val recent = (0 until recentDays).mapNotNull { series[date.minusDays(it.toLong())] }
        val baselineEnd = date.minusDays(recentDays.toLong())
        val baseline = (0 until w.trendBaselineDays).mapNotNull { series[baselineEnd.minusDays(it.toLong())] }
        val baselineNeeded = Baseline.minimumCount(w.trendBaselineDays)
        val ok = recent.size >= recentMin && baseline.size >= baselineNeeded
        val recentMedian = if (recent.size >= recentMin) Baseline.median(recent) else null
        val baselineMedian = if (baseline.size >= baselineNeeded) Baseline.median(baseline) else null
        val baselineSd = baselineMedian?.let { Baseline.robustSd(baseline, it) }
        val deviation = if (ok) (recentMedian!! - baselineMedian!!) / baselineSd!! else null

        val dailyDeviations = (0 until recentDays).mapNotNull { i ->
            val d = date.minusDays(i.toLong())
            val value = series[d] ?: return@mapNotNull null
            Baseline.compute(series, d, w.normDays, value).deviation
        }
        val higher = if (side == NormSide.LOWER_ONLY) 0 else dailyDeviations.count { it >= Baseline.DEVIATING_AT }
        // One-sided metrics never count the safe direction as a sustained deviation (resting heart rate: lower is not a
        // warning; sleep duration and Body Battery: higher is not a warning).
        val lower = if (side == NormSide.HIGHER_ONLY) 0 else dailyDeviations.count { it <= -Baseline.DEVIATING_AT }
        val sustainedMin = Baseline.minimumCount(recentDays)
        val sustained = when {
            dailyDeviations.size < sustainedMin -> SustainedDirection.INSUFFICIENT
            higher >= sustainedMin -> SustainedDirection.HIGHER
            lower >= sustainedMin -> SustainedDirection.LOWER
            else -> SustainedDirection.NONE
        }
        return TrendResult(
            if (ok) BaselineStatus.OK else BaselineStatus.INSUFFICIENT,
            recent.size, recentMedian, baseline.size, baselineMedian, baselineSd, deviation,
            sustained, dailyDeviations.size, higher, lower,
        )
    }
}

/** Baselines for the four windows, the primary (28 day) result for the day, and the trend. */
data class MetricAnalysis(
    val value: Double?,
    val incomplete: Boolean,
    val windows: List<BaselineResult>,
    val primary: BaselineResult,
    val trend: TrendResult,
)

object MetricAnalyzer {
    fun analyze(
        series: Map<LocalDate, Double>,
        date: LocalDate,
        value: Double? = series[date],
        incomplete: Boolean = false,
        w: RecoveryWindows = RecoveryWindows.DEFAULT,
        side: NormSide = NormSide.BOTH_SIDES,
    ): MetricAnalysis {
        val windows = (Baseline.WINDOWS + w.normDays).distinct().sorted().map { Baseline.compute(series, date, it, value, side) }
        return MetricAnalysis(value, incomplete, windows, windows.first { it.windowDays == w.normDays }, Trend.evaluate(series, date, w, side))
    }
}

/**
 * HRV against Garmin's own norm: the balanced range (`baselineBalancedLow` to `baselineBalancedUpper`) that Garmin keeps
 * and adapts itself. The deviation is expressed in half ranges, so ±1 is exactly the edge of Garmin's range: inside is
 * within norm, from 1.5 half ranges outside (a quarter of the range width) deviating, from 2.5 (three quarters) strongly
 * deviating. That is the same [Baseline.DEVIATING_AT]/[Baseline.STRONG_AT] step as [Baseline.band], and the same
 * geometry as the green/yellow/red band on the page.
 *
 * Owner decision 2026-11-15: for HRV Garmin's range decides, not the app's own median. A value well inside Garmin's
 * balanced range can be one robust SD above the app's median of the last 28 days (a very stable series gives a very small
 * SD), and calling that "afwijkend" is wrong for the owner.
 */
data class GarminRangeNorm(
    val low: Int,
    val upper: Int,
    val value: Double,
    val deviation: Double,
    val band: DeviationBand,
) {
    /** Ms above the upper edge (positive) or below the lower edge (negative); 0 when the value is inside the range. */
    val outside: Double
        get() = when {
            value < low -> value - low
            value > upper -> value - upper
            else -> 0.0
        }
}

object GarminHrvNorm {
    /**
     * Null when the value or the range is missing, or when Garmin's range is empty (`upper <= low`), because then the
     * range cannot be a norm and the caller falls back to the app's own norm.
     */
    fun check(value: Double?, low: Int?, upper: Int?): GarminRangeNorm? {
        if (value == null || low == null || upper == null) return null
        if (low <= 0 || upper <= low) return null
        val deviation = (value - (low + upper) / 2.0) / ((upper - low) / 2.0)
        // Garmin's range is inclusive: exactly on an edge is still "within", only a value outside gets a band.
        val band = if (value in low.toDouble()..upper.toDouble()) DeviationBand.WITHIN else Baseline.band(deviation)
        return GarminRangeNorm(low, upper, value, deviation, band)
    }
}


fun <T : GarminDailyRecord> List<T>.toSeries(select: (T) -> Number?): Map<LocalDate, Double> =
    mapNotNull { r -> select(r)?.let { r.calendarDate to it.toDouble() } }.toMap()
