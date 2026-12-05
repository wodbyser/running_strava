package com.running

import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.domain.GarminHrvDay
import com.running.garmin.recovery.DeviationBand
import com.running.garmin.recovery.HrvClassifier
import com.running.garmin.recovery.ReadinessBasis
import com.running.garmin.recovery.ReadinessKind
import com.running.garmin.recovery.RecoveryAnalyzer
import com.running.garmin.recovery.RecoveryInputs
import com.running.garmin.recovery.RecoveryWindows
import com.running.garmin.source
import com.running.load.DailyDeviation
import com.running.load.RecoverySeries
import com.running.strava.analysis.Evenness
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.MaxHrSource
import com.running.strava.analysis.TrainingAssessment.RatingTone
import com.running.strava.analysis.performance.Synth
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The central definitions must give one answer. These tests exercise the same input through the two pages that used to
 * decide for themselves, so a future change to one page's copy cannot silently change a verdict.
 */
class CentralDefinitionsTest {
    private val day = LocalDate.of(2026, 1, 15)
    private val brussels = ZoneId.of("Europe/Brussels")

    // ---------------------------------------------------------------- HRV: Herstel vs Belasting

    private fun hrv(date: LocalDate, value: Int?, low: Int? = 40, upper: Int? = 60) =
        GarminHrvDay(date, value, value, null, null, low, upper, null, "BALANCED", null, source())

    @Test
    fun `the same HRV night gets the same band on Herstel and Belasting`() {
        val days = (1..28).map { hrv(day.minusDays(it.toLong()), 50) } + hrv(day, 76)
        val report = RecoveryAnalyzer.analyze(
            RecoveryInputs(days, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null),
            day, day.plusDays(1), 450, brussels,
        )
        val herstel = report.readiness.components.first { it.kind == ReadinessKind.HRV }
        assertEquals(ReadinessBasis.GARMIN_RANGE, herstel.basis)

        val series = RecoverySeries(
            hrv = days.mapNotNull { d -> d.lastNightAvg?.let { d.calendarDate to it.toDouble() } }.toMap(),
            restingHr = emptyMap(),
            sleepMinutes = emptyMap(),
            bodyBatteryWake = emptyMap(),
            hrvBalancedLow = days.mapNotNull { d -> d.baselineBalancedLow?.let { d.calendarDate to it } }.toMap(),
            hrvBalancedUpper = days.mapNotNull { d -> d.baselineBalancedUpper?.let { d.calendarDate to it } }.toMap(),
        )
        val belasting = HrvClassifier.classifyDay(series.hrv, series.hrvBalancedLow, series.hrvBalancedUpper, day)
        assertNotNull(belasting)
        assertEquals(DeviationBand.STRONG, belasting!!.band)
        assertEquals(herstel.band, belasting.band)
        assertTrue(DailyDeviation.forDay(series, day, RecoveryWindows.DEFAULT.normDays).strong)
    }

    @Test
    fun `without a Garmin range both pages fall back to the own norm`() {
        val days = (1..28).map { hrv(day.minusDays(it.toLong()), 50, low = null, upper = null) } + hrv(day, 52, low = null, upper = null)
        val series = RecoverySeries(
            hrv = days.mapNotNull { d -> d.lastNightAvg?.let { d.calendarDate to it.toDouble() } }.toMap(),
            restingHr = emptyMap(),
            sleepMinutes = emptyMap(),
            bodyBatteryWake = emptyMap(),
        )
        val classification = HrvClassifier.classifyDay(series.hrv, series.hrvBalancedLow, series.hrvBalancedUpper, day)
        assertNotNull(classification)
        // A flat 50 series gives a floor of one unit of spread, so 52 is two units (2 SD) out and deviating.
        assertEquals(DeviationBand.DEVIATING, classification!!.band)
    }

    // ---------------------------------------------------------------- evenness

    @Test
    fun `evenness has one formula and one set of thresholds`() {
        assertEquals(6.451612903225806, Evenness.spreadPct(listOf(300.0, 310.0, 320.0))!!, 1e-9)
        assertEquals(
            Evenness.spreadPct(listOf(300.0, 310.0, 320.0)),
            Evenness.spreadPctFromSpeeds(listOf(1000.0 / 300, 1000.0 / 310, 1000.0 / 320)),
        )
        assertEquals(RatingTone.GOOD, Evenness.tone(Evenness.GOOD_PCT, 3))
        assertEquals(RatingTone.ATTENTION, Evenness.tone(Evenness.GOOD_PCT + 0.01, 3))
        assertEquals(RatingTone.ATTENTION, Evenness.tone(Evenness.ATTENTION_PCT, 3))
        assertEquals(RatingTone.BAD, Evenness.tone(Evenness.ATTENTION_PCT + 0.01, 3))
        assertEquals(RatingTone.UNKNOWN, Evenness.tone(1.0, Evenness.MIN_SEGMENTS - 1))
        assertEquals(RatingTone.UNKNOWN, Evenness.tone(1.0, 3, comparable = false))
    }

    // ---------------------------------------------------------------- max HR

    private fun zones(sport: String, maxHr: Int?) =
        GarminHeartRateZones(sport, "MAX_HEART_RATE", 50, null, null, null, null, null, null, maxHr, source())

    @Test
    fun `Garmin's max heart rate setting wins over the estimate`() {
        val runs = (1L..3L).map { Synth.activity(it, avgHr = 150.0) }
        val now = ZonedDateTime.parse("2026-10-02T08:00:00Z")

        val garmin = HrZones.resolveMaxHr(runs, listOf(zones("DEFAULT", 185), zones("RUNNING", 191)), now)
        assertNotNull(garmin)
        assertEquals(191, garmin!!.maxHr)
        assertEquals(MaxHrSource.GARMIN_SETTING, garmin.source)

        val estimate = HrZones.resolveMaxHr(runs, emptyList<GarminHeartRateZones>(), now)
        assertNotNull(estimate)
        assertEquals(170, estimate!!.maxHr)
        assertEquals(MaxHrSource.APP_ESTIMATE, estimate.source)
    }

    @Test
    fun `a Garmin row without a max never wins`() {
        val runs = listOf(Synth.activity(1, avgHr = 150.0))
        val now = ZonedDateTime.parse("2026-10-02T08:00:00Z")
        val choice = HrZones.resolveMaxHr(runs, listOf(zones("RUNNING", null)), now)
        assertEquals(MaxHrSource.APP_ESTIMATE, choice!!.source)
    }
}
