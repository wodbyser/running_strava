package com.running.garmin.recovery

import com.running.garmin.domain.GarminBodyBatteryDay
import com.running.garmin.domain.GarminBodyBatterySample
import com.running.garmin.domain.GarminHrvDay
import com.running.garmin.domain.GarminRestingHrDay
import com.running.garmin.domain.GarminSleepDay
import com.running.garmin.domain.GarminStressDay
import java.time.LocalDate
import java.time.ZoneId

// ------------------------------------------------------------------ Readiness (#4): components, never a score

enum class ReadinessKind(val side: NormSide) {
    HRV(NormSide.BOTH_SIDES),
    RESTING_HR(NormSide.HIGHER_ONLY),
    SLEEP(NormSide.LOWER_ONLY),
    BODY_BATTERY(NormSide.LOWER_ONLY),
}

/**
 * `basis` says which norm decided the band. HRV uses Garmin's balanced range of the day ([ReadinessBasis.GARMIN_RANGE],
 * owner decision 2026-11-15); the others use the app's own median. `median` stays filled for HRV as a reference and
 * `garminLow`/`garminUpper` hold the range that was used.
 */
data class ReadinessComponent(
    val kind: ReadinessKind,
    val hasData: Boolean,
    val value: Double?,
    val median: Double?,
    val deviation: Double?,
    val band: DeviationBand?,
    val n: Int,
    val basis: ReadinessBasis = ReadinessBasis.OWN_NORM,
    val garminLow: Double? = null,
    val garminUpper: Double? = null,
)

enum class ReadinessBasis { OWN_NORM, SLEEP_TARGET, GARMIN_RANGE }

data class ReadinessDeviation(val kind: ReadinessKind, val deviation: Double, val band: DeviationBand, val basis: ReadinessBasis = ReadinessBasis.OWN_NORM)

/**
 * How many recovery values are outside the norm at the same time. One deviating value is an ordinary fluctuation; two or
 * more, or one strong deviation, is a pattern. This is the one place that decides it, so Herstel, Belasting and Wedstrijd
 * tell the same story instead of each page counting for itself.
 */
enum class RecoveryPattern { INSUFFICIENT, NONE, SINGLE, MULTIPLE }

/** A count summary, only when at least 3 of 4 components have data. No number that combines components. */
data class ReadinessSummary(
    val available: Boolean,
    val componentsWithData: Int,
    val within: Int,
    val deviating: List<ReadinessDeviation>,
    val pattern: RecoveryPattern = RecoveryPattern.INSUFFICIENT,
)

/**
 * Sleep counts once but is judged twice: against the own norm and against the owner's target (shortfall per night).
 * The larger deviation decides. `sleepTarget` is kept so the page can show both.
 */
data class Readiness(val components: List<ReadinessComponent>, val summary: ReadinessSummary, val sleepTarget: SleepTargetCheck? = null)

object ReadinessAnalysis {
    const val SUMMARY_MIN_COMPONENTS = 3

    private fun component(kind: ReadinessKind, m: MetricAnalysis?): ReadinessComponent {
        val p = m?.primary
        val has = p != null && p.status == BaselineStatus.OK && p.deviation != null
        return ReadinessComponent(kind, has, m?.value, p?.median, p?.deviation, p?.band, p?.n ?: 0)
    }

    /**
     * HRV is judged against Garmin's balanced range of that day when Garmin stored one. The app's own 20-of-28 minimum does
     * not apply there: Garmin's range already is a long-running personal norm, so a single night with a range is enough.
     * Without a range (older rows) the own median decides, exactly as before.
     */
    private fun hrvComponent(hrv: HrvResult): ReadinessComponent {
        val own = component(ReadinessKind.HRV, hrv.metric)
        val c = HrvClassifier.classify(hrv.lastNightAvg?.toDouble(), hrv.garminBalancedLow, hrv.garminBalancedUpper, hrv.metric?.primary)
            ?: return own
        return own.copy(
            hasData = true,
            value = c.value,
            deviation = c.deviation,
            band = c.band,
            basis = if (c.basis == HrvBasis.GARMIN_RANGE) ReadinessBasis.GARMIN_RANGE else ReadinessBasis.OWN_NORM,
            garminLow = c.garminLow,
            garminUpper = c.garminUpper,
        )
    }

    fun fromComponents(components: List<ReadinessComponent>, sleepTarget: SleepTargetCheck?): Readiness {
        val effective = components.mapNotNull { c ->
            val own = if (c.hasData) ReadinessDeviation(c.kind, c.deviation!!, c.band!!, c.basis) else null
            val target = if (c.kind == ReadinessKind.SLEEP && sleepTarget != null) ReadinessDeviation(c.kind, sleepTarget.deviation, sleepTarget.band, ReadinessBasis.SLEEP_TARGET) else null
            listOfNotNull(own, target).maxByOrNull { it.band.ordinal }
        }
        val available = effective.size >= SUMMARY_MIN_COMPONENTS
        val deviating = effective.filter { it.band != DeviationBand.WITHIN }
        val pattern = when {
            !available -> RecoveryPattern.INSUFFICIENT
            deviating.isEmpty() -> RecoveryPattern.NONE
            deviating.size >= 2 || deviating.any { it.band == DeviationBand.STRONG } -> RecoveryPattern.MULTIPLE
            else -> RecoveryPattern.SINGLE
        }
        return Readiness(components, ReadinessSummary(available, effective.size, effective.size - deviating.size, if (available) deviating else emptyList(), pattern), sleepTarget)
    }

    fun evaluate(hrv: HrvResult, restingHr: RestingHrResult, sleep: SleepQuality, battery: BodyBatteryResult, sleepTarget: SleepTargetCheck?): Readiness =
        fromComponents(
            listOf(
                hrvComponent(hrv),
                component(ReadinessKind.RESTING_HR, restingHr.metric),
                component(ReadinessKind.SLEEP, sleep.duration),
                component(ReadinessKind.BODY_BATTERY, battery.wakeLevelMetric),
            ),
            sleepTarget,
        )
}

// ------------------------------------------------------------------ Aggregate

data class RecoveryInputs(
    val hrv: List<GarminHrvDay>,
    val sleep: List<GarminSleepDay>,
    val restingHr: List<GarminRestingHrDay>,
    val bodyBattery: List<GarminBodyBatteryDay>,
    val bodyBatterySamples: List<GarminBodyBatterySample>,
    val stress: List<GarminStressDay>,
    val manualRestingHr: Int?,
)

data class DayValue(val date: LocalDate, val value: Double?)

data class RecoveryReport(
    val algorithmVersion: String,
    val date: LocalDate,
    val isToday: Boolean,
    val hrv: HrvResult,
    val restingHr: RestingHrResult,
    val sleep: SleepQuality,
    val sleepDebt: SleepDebt,
    val bodyBattery: BodyBatteryResult,
    val stress: StressResult,
    val readiness: Readiness,
    val hrvSeries: List<DayValue>,
    val restingHrSeries: List<DayValue>,
    val recentNights: List<RecentNight>,
    /** The last [RecoveryAnalyzer.CHART_DAYS] days of every metric with its rolling own norm, for charts. */
    val daily: DailySeries = DailySeries.EMPTY,
    val windows: RecoveryWindows = RecoveryWindows.DEFAULT,
    /** How often the current bands fired on the owner's own stored history, for calibration. Null when there is none. */
    val readinessBaseRate: ReadinessBaseRate? = null,
)

data class RecentNight(val date: LocalDate, val hrv: Int?, val restingHr: Int?, val sleepMinutes: Int?)

object RecoveryAnalyzer {
    const val CHART_DAYS = 60
    const val RECENT_DAYS = 7
    /** Rows needed before D: the longest window. */
    const val HISTORY_DAYS = 90

    fun analyze(
        inputs: RecoveryInputs,
        date: LocalDate,
        today: LocalDate,
        sleepTargetMinutes: Int,
        zone: ZoneId,
        w: RecoveryWindows = RecoveryWindows.DEFAULT,
    ): RecoveryReport {
        val hrv = HrvAnalysis.analyze(inputs.hrv, date, w)
        val rhr = RestingHrAnalysis.analyze(inputs.restingHr, inputs.manualRestingHr, date, w)
        val sleep = SleepAnalysis.quality(inputs.sleep, date, zone, w)
        val battery = BodyBatteryAnalysis.analyze(inputs.bodyBattery, inputs.bodyBatterySamples, inputs.sleep, date, today, w)
        val debt = SleepAnalysis.debt(inputs.sleep, date, sleepTargetMinutes, w)
        val hrvByDate = inputs.hrv.associateBy { it.calendarDate }
        val rhrByDate = inputs.restingHr.associateBy { it.calendarDate }
        val sleepByDate = inputs.sleep.associateBy { it.calendarDate }
        fun span(n: Int) = (n - 1 downTo 0).map { date.minusDays(it.toLong()) }
        val historyEnd = if (date == today) today.minusDays(1) else date
        return RecoveryReport(
            RecoveryAlgorithm.VERSION, date, date == today, hrv, rhr, sleep,
            debt, battery,
            StressAnalysis.analyze(inputs.stress, date, today, w),
            ReadinessAnalysis.evaluate(hrv, rhr, sleep, battery, debt.target),
            span(CHART_DAYS).map { DayValue(it, hrvByDate[it]?.lastNightAvg?.toDouble()) },
            span(CHART_DAYS).map { DayValue(it, rhrByDate[it]?.restingHr?.toDouble()) },
            span(RECENT_DAYS).map { RecentNight(it, hrvByDate[it]?.lastNightAvg, rhrByDate[it]?.restingHr, sleepByDate[it]?.sleepTimeSeconds?.let { s -> s / 60 }) },
            DailyNorms.series(inputs, date.minusDays(maxOf(w.chartDays, w.tableDays) - 1L), date, today, w.normDays),
            w,
            ReadinessHistory.baseRate(inputs, historyEnd, w.normDays),
        )
    }
}
