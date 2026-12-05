package com.running.garmin.recovery

import java.time.LocalDate
import kotlin.math.roundToInt

/** How many recovery values a morning had a norm for, and how many were outside it. */
data class RecoveryDayCount(val withData: Int, val deviating: Int, val strong: Boolean) {
    val available: Boolean get() = withData >= ReadinessAnalysis.SUMMARY_MIN_COMPONENTS
}

/**
 * The one count of recovery values outside the norm for one morning, with the same norm and the same one-sided rules as
 * the conclusion. Herstel (the base rate), Belasting (the fatigue signals and the response page) and Wedstrijd all ask
 * this object, so a morning can never be "binnen" on one page and "afwijkend" on another.
 */
object ReadinessHistory {
    fun forDay(
        hrv: Map<LocalDate, Double>,
        hrvLow: Map<LocalDate, Int>,
        hrvUpper: Map<LocalDate, Int>,
        restingHr: Map<LocalDate, Double>,
        sleepMinutes: Map<LocalDate, Double>,
        bodyBatteryWake: Map<LocalDate, Double>,
        date: LocalDate,
        normDays: Int,
    ): RecoveryDayCount {
        var withData = 0
        var deviating = 0
        var strong = false
        fun count(band: DeviationBand?) {
            if (band == null) return
            withData++
            if (band != DeviationBand.WITHIN) deviating++
            if (band == DeviationBand.STRONG) strong = true
        }
        // HRV goes through the one classifier (Garmin's range when present, the own median as fallback). The others use
        // the own median with their documented side: resting heart rate only higher, sleep and Body Battery only lower.
        count(HrvClassifier.classifyDay(hrv, hrvLow, hrvUpper, date, RecoveryWindows(normDays = normDays))?.band)
        count(Baseline.compute(restingHr, date, normDays, side = ReadinessKind.RESTING_HR.side).band)
        count(Baseline.compute(sleepMinutes, date, normDays, side = ReadinessKind.SLEEP.side).band)
        count(Baseline.compute(bodyBatteryWake, date, normDays, side = ReadinessKind.BODY_BATTERY.side).band)
        return RecoveryDayCount(withData, deviating, strong)
    }

    /**
     * The share of mornings with one and with two or more values outside the norm, over the days in [inputs] up to [to]
     * that had at least 3 values with a norm. This is the calibration of the bands on the owner's own history: it shows
     * whether a warning fires on ordinary mornings or only when several values move together. Capped at
     * [MAX_DAYS] mornings so the page stays fast on a multi-year history; a year is plenty to see the rate.
     */
    fun baseRate(inputs: RecoveryInputs, to: LocalDate, normDays: Int): ReadinessBaseRate {
        val hrv = inputs.hrv.toSeries { it.lastNightAvg }
        val low = inputs.hrv.mapNotNull { d -> d.baselineBalancedLow?.let { d.calendarDate to it } }.toMap()
        val upper = inputs.hrv.mapNotNull { d -> d.baselineBalancedUpper?.let { d.calendarDate to it } }.toMap()
        val rhr = inputs.restingHr.toSeries { it.restingHr }
        val sleep = inputs.sleep.toSeries { it.sleepTimeSeconds?.let { s -> s / 60.0 } }
        val wake = BodyBatteryAnalysis.wakeLevels(inputs.bodyBatterySamples, inputs.sleep).mapValues { it.value.toDouble() }
        val first = listOf(hrv.keys, rhr.keys, sleep.keys, wake.keys).flatten().minOrNull() ?: return ReadinessBaseRate(0, 0, 0, 0)
        val from = maxOf(first, to.minusDays(MAX_DAYS - 1L))
        var mornings = 0
        var oneOrMore = 0
        var twoOrMore = 0
        var strong = 0
        for (d in generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }) {
            val c = forDay(hrv, low, upper, rhr, sleep, wake, d, normDays)
            if (!c.available) continue
            mornings++
            if (c.deviating >= 1) oneOrMore++
            if (c.deviating >= 2) twoOrMore++
            if (c.strong) strong++
        }
        return ReadinessBaseRate(mornings, oneOrMore, twoOrMore, strong)
    }

    /** One year of mornings is enough for a stable rate and keeps the Herstel page quick. */
    const val MAX_DAYS = 365L
}

/** Counts behind [ReadinessHistory.baseRate]; a share, not a probability. */
data class ReadinessBaseRate(val mornings: Int, val oneOrMore: Int, val twoOrMore: Int, val strong: Int) {
    val available: Boolean get() = mornings > 0

    fun pct(count: Int): Int = if (mornings == 0) 0 else (100.0 * count / mornings).roundToInt()
}
