package com.running.load

import com.running.garmin.recovery.Baseline
import com.running.garmin.recovery.DeviationBand
import com.running.garmin.recovery.HrvBasis
import com.running.garmin.recovery.HrvClassifier
import com.running.garmin.recovery.NormSide
import java.time.LocalDate

/**
 * One recovery value on the morning after a training, next to the owner's own norm.
 *
 * The norm is the same 28-day median that Herstel and Reactie op training use, and HRV keeps Garmin's balanced range
 * when it exists. This is deliberately ONE morning: it is a description of that morning, not proof of what caused it.
 */
data class MorningMetric(
    val metric: ResponseMetric,
    val value: Double?,
    val median: Double?,
    val diff: Double?,
    val deviation: Double?,
    val band: DeviationBand?,
    /** HRV only: Garmin's balanced range or the app's own norm decided the band. */
    val basis: HrvBasis? = null,
)

/** How many recovery values of the next morning were outside the own norm. No medical verdict. */
enum class MorningVerdict { WITHIN, SINGLE, MULTIPLE, UNKNOWN }

data class MorningAfter(
    val runDate: LocalDate,
    val morning: LocalDate,
    val metrics: List<MorningMetric>,
    val judged: Int,
    val deviating: Int,
    val strong: Boolean,
    val verdict: MorningVerdict,
    /** Actual wake-up timestamp (Garmin sleep end) when available; null means only the wake-up date is known. */
    val measuredAt: java.time.LocalDateTime? = null,
) {
    val hasData: Boolean get() = judged > 0
}

object MorningAfterAnalysis {
    const val NORM_DAYS = Baseline.PRIMARY_WINDOW
    const val MIN_JUDGED_FOR_WITHIN = 2

    /** The values of the morning after [runDate], judged against the norm that ended BEFORE that training. */
    fun after(series: RecoverySeries, runDate: LocalDate, today: LocalDate): MorningAfter = after(series, runDate, today, 1)

    /**
     * The values of the [morningOffset]-th morning after [runDate] (1 = the next morning), with the same norm that
     * ended before the training so the aftermath never moves its own reference. Used to follow a recovery reaction
     * beyond one calendar day.
     */
    fun after(series: RecoverySeries, runDate: LocalDate, today: LocalDate, morningOffset: Int): MorningAfter {
        require(morningOffset >= 1) { "morningOffset must be at least 1" }
        val morning = runDate.plusDays(morningOffset.toLong())
        if (morning.isAfter(today)) {
            return MorningAfter(runDate, morning, emptyList(), 0, 0, false, MorningVerdict.UNKNOWN)
        }
        val metrics = ResponseMetric.entries.mapNotNull { metric ->
            val values = series.of(metric)
            val value = values[morning] ?: return@mapNotNull null
            if (metric == ResponseMetric.HRV) {
                val own = Baseline.compute(values, runDate, NORM_DAYS, value)
                val c = HrvClassifier.classify(value, series.hrvBalancedLow[morning], series.hrvBalancedUpper[morning], own)
                    ?: return@mapNotNull MorningMetric(metric, value, own.median, own.median?.let { value - it }, null, null)
                MorningMetric(
                    metric = metric,
                    value = value,
                    median = own.median,
                    diff = own.median?.let { value - it },
                    deviation = c.deviation,
                    band = c.band,
                    basis = c.basis,
                )
            } else {
                val side = when (metric) {
                    ResponseMetric.RESTING_HR -> NormSide.HIGHER_ONLY
                    ResponseMetric.SLEEP, ResponseMetric.BODY_BATTERY -> NormSide.LOWER_ONLY
                    else -> NormSide.BOTH_SIDES
                }
                val b = Baseline.compute(values, runDate, NORM_DAYS, value, side)
                MorningMetric(
                    metric = metric,
                    value = value,
                    median = b.median,
                    diff = b.median?.let { value - it },
                    deviation = b.deviation,
                    band = b.band,
                )
            }
        }
        val judged = metrics.filter { it.band != null }
        val deviating = judged.count { it.band != DeviationBand.WITHIN }
        val strong = judged.any { it.band == DeviationBand.STRONG }
        val verdict = when {
            judged.isEmpty() -> MorningVerdict.UNKNOWN
            deviating >= 2 || strong -> MorningVerdict.MULTIPLE
            deviating == 1 && judged.size >= MIN_JUDGED_FOR_WITHIN -> MorningVerdict.SINGLE
            deviating == 0 && judged.size >= MIN_JUDGED_FOR_WITHIN -> MorningVerdict.WITHIN
            else -> MorningVerdict.UNKNOWN
        }
        val wake = series.wakeTime[morning]?.let { morning.atTime(it) }
        return MorningAfter(runDate, morning, metrics, judged.size, deviating, strong, verdict, wake)
    }
}
