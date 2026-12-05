package com.running.garmin.recovery

import java.time.LocalDate

/**
 * The one classification of HRV.
 *
 * Owner decision 2026-11-15: Garmin's balanced range of that night decides when Garmin stored one, because it is a
 * long-running personal norm that Garmin adapts itself. The app's own 28-day median is the documented fallback for
 * older rows without a range. Every page (Herstel, Belasting, the daily history) goes through this object; no page
 * compares HRV against its own numbers.
 */
enum class HrvBasis { GARMIN_RANGE, OWN_NORM }

data class HrvClassification(
    val value: Double,
    val band: DeviationBand,
    val basis: HrvBasis,
    /** In norm units: ±1 is the edge of the norm. */
    val deviation: Double?,
    val garminLow: Double? = null,
    val garminUpper: Double? = null,
) {
    /**
     * Signed distance on the norm scale: positive above the norm, negative below, 0 inside Garmin's range (or inside
     * the own band). Used for the sustained-deviation count, so "outside" means at least one norm step.
     */
    val signed: Double
        get() = when (basis) {
            HrvBasis.GARMIN_RANGE -> when {
                garminLow != null && value < garminLow -> deviation ?: -1.0
                garminUpper != null && value > garminUpper -> deviation ?: 1.0
                else -> 0.0
            }
            HrvBasis.OWN_NORM -> deviation ?: 0.0
        }
}

object HrvClassifier {
    /** Same sustained rule as the other recovery metrics: 5 of the last 7 days. */
    const val SUSTAINED_DAYS = 7
    const val SUSTAINED_MIN = 5

    /** Garmin's range when present and valid, otherwise the own baseline. Null when neither can judge the value. */
    fun classify(value: Double?, garminLow: Int?, garminUpper: Int?, own: BaselineResult?): HrvClassification? {
        val g = GarminHrvNorm.check(value, garminLow, garminUpper)
        if (g != null) {
            return HrvClassification(g.value, g.band, HrvBasis.GARMIN_RANGE, g.deviation, g.low.toDouble(), g.upper.toDouble())
        }
        if (own == null || own.status != BaselineStatus.OK || own.value == null || own.band == null || own.deviation == null) return null
        return HrvClassification(own.value, own.band, HrvBasis.OWN_NORM, own.deviation)
    }

    /** The classification of [date], with the own 28-day (or [windows] norm) baseline as fallback. */
    fun classifyDay(
        series: Map<LocalDate, Double>,
        garminLow: Map<LocalDate, Int>,
        garminUpper: Map<LocalDate, Int>,
        date: LocalDate,
        windows: RecoveryWindows = RecoveryWindows.DEFAULT,
    ): HrvClassification? {
        val value = series[date] ?: return null
        return classify(value, garminLow[date], garminUpper[date], Baseline.compute(series, date, windows.normDays, value))
    }

    /**
     * Sustained direction over the last [SUSTAINED_DAYS] days: at least [SUSTAINED_MIN] days on the same side of the
     * norm, at least [Baseline.DEVIATING_AT] norm steps out. Garmin's range decides when it exists; the own median is the
     * fallback.
     */
    fun sustained(
        series: Map<LocalDate, Double>,
        garminLow: Map<LocalDate, Int>,
        garminUpper: Map<LocalDate, Int>,
        date: LocalDate,
        windows: RecoveryWindows = RecoveryWindows.DEFAULT,
    ): SustainedDirection {
        val judged = (0 until SUSTAINED_DAYS).mapNotNull { i ->
            classifyDay(series, garminLow, garminUpper, date.minusDays(i.toLong()), windows)
        }
        if (judged.size < SUSTAINED_MIN) return SustainedDirection.INSUFFICIENT
        val higher = judged.count { it.signed >= Baseline.DEVIATING_AT }
        val lower = judged.count { it.signed <= -Baseline.DEVIATING_AT }
        return when {
            higher >= SUSTAINED_MIN -> SustainedDirection.HIGHER
            lower >= SUSTAINED_MIN -> SustainedDirection.LOWER
            else -> SustainedDirection.NONE
        }
    }
}
