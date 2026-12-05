package com.running.garmin.recovery

import com.running.garmin.domain.GarminHrvDay
import com.running.garmin.domain.GarminRestingHrDay
import com.running.garmin.domain.GarminSleepDay
import com.running.garmin.domain.GarminSource
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The one conclusion of item 1.7: one deviating value is a fluctuation, several or one strong one is a pattern, and sleep
 * duration and Body Battery only count when they are lower than the own norm.
 */
class RecoveryPatternTest {
    private val d = LocalDate.of(2026, 3, 10)
    private val src = GarminSource("test", null, "test")

    private fun comp(kind: ReadinessKind, band: DeviationBand?, deviation: Double = 0.0) =
        ReadinessComponent(kind, band != null, 50.0, 50.0, deviation, band, 20)

    private fun summary(vararg bands: Pair<ReadinessKind, DeviationBand>): ReadinessSummary {
        val all = ReadinessKind.entries.map { k -> comp(k, bands.firstOrNull { it.first == k }?.second ?: DeviationBand.WITHIN) }
        return ReadinessAnalysis.fromComponents(all, null).summary
    }

    @Test
    fun `no deviating value is none`() {
        val s = summary()
        assertEquals(RecoveryPattern.NONE, s.pattern)
        assertTrue(s.deviating.isEmpty())
    }

    @Test
    fun `one deviating value is a single fluctuation`() {
        val s = summary(ReadinessKind.SLEEP to DeviationBand.DEVIATING)
        assertEquals(RecoveryPattern.SINGLE, s.pattern)
        assertEquals(1, s.deviating.size)
    }

    @Test
    fun `two deviating values are a pattern`() {
        val s = summary(ReadinessKind.SLEEP to DeviationBand.DEVIATING, ReadinessKind.RESTING_HR to DeviationBand.DEVIATING)
        assertEquals(RecoveryPattern.MULTIPLE, s.pattern)
    }

    @Test
    fun `one strong deviation is a pattern on its own`() {
        val s = summary(ReadinessKind.BODY_BATTERY to DeviationBand.STRONG)
        assertEquals(RecoveryPattern.MULTIPLE, s.pattern)
    }

    @Test
    fun `fewer than three components with data is insufficient`() {
        val two = listOf(comp(ReadinessKind.HRV, DeviationBand.WITHIN), comp(ReadinessKind.SLEEP, DeviationBand.WITHIN))
        val s = ReadinessAnalysis.fromComponents(two, null).summary
        assertEquals(RecoveryPattern.INSUFFICIENT, s.pattern)
        assertFalse(s.available)
        assertTrue(s.deviating.isEmpty()) // nothing is reported as deviating without a conclusion
    }

    // ---------------------------------------------------------------- one-sided: sleep and Body Battery only lower

    private data class Series(
        val hrv: Map<LocalDate, Double>,
        val sleep: Map<LocalDate, Double>,
        val battery: Map<LocalDate, Double>,
        val restingHr: Map<LocalDate, Double>,
    )

    private fun series(todaySleep: Double, todayBattery: Double, todayRestingHr: Double): Series {
        val days = (1..28).map { d.minusDays(it.toLong()) }
        return Series(
            hrv = days.associateWith { 50.0 } + (d to 50.0),        // own norm, no Garmin range
            sleep = days.associateWith { 480.0 } + (d to todaySleep),
            battery = days.associateWith { 50.0 } + (d to todayBattery),
            restingHr = days.associateWith { 50.0 } + (d to todayRestingHr),
        )
    }

    private fun day(todaySleep: Double = 480.0, todayBattery: Double = 50.0, todayRestingHr: Double = 50.0): RecoveryDayCount {
        val s = series(todaySleep, todayBattery, todayRestingHr)
        return ReadinessHistory.forDay(s.hrv, emptyMap(), emptyMap(), s.restingHr, s.sleep, s.battery, d, 28)
    }

    @Test
    fun `a longer night and a higher Body Battery are not deviations`() {
        val c = day(todaySleep = 600.0, todayBattery = 80.0)
        assertEquals(0, c.deviating)
        assertFalse(c.strong)
    }

    @Test
    fun `a shorter night and a lower Body Battery are deviations`() {
        val c = day(todaySleep = 360.0, todayBattery = 20.0)
        assertEquals(2, c.deviating)
        assertTrue(c.strong)
    }

    @Test
    fun `resting heart rate counts only higher`() {
        assertEquals(0, day(todayRestingHr = 45.0).deviating)
        assertEquals(1, day(todayRestingHr = 55.0).deviating)
    }

    // ---------------------------------------------------------------- calibration on the stored history

    @Test
    fun `base rate counts the mornings with one and with two or more values outside the norm`() {
        val days = (0..29).map { d.minusDays(it.toLong()) }
        val hrv = days.map { GarminHrvDay(it, 50, 50, null, null, null, null, null, "BALANCED", null, src) }
        val rhr = days.map { GarminRestingHrDay(it, 50, null, null, src) }
        // One night far too short: a single strong deviation on one morning.
        val sleep = days.map {
            GarminSleepDay(
                calendarDate = it, sleepTimeSeconds = if (it == d) 6 * 3600 else 8 * 3600,
                deepSleepSeconds = null, lightSleepSeconds = null, remSleepSeconds = null, awakeSleepSeconds = null,
                unmeasurableSleepSeconds = null, napTimeSeconds = null, sleepStartGmtMs = null, sleepEndGmtMs = null,
                avgRespiration = null, avgSleepStress = null, avgHeartRate = null, overallScore = null,
                overallQualifier = null, garminSleepNeedBaseline = null, garminSleepNeedActual = null, source = src,
            )
        }
        val rate = ReadinessHistory.baseRate(RecoveryInputs(hrv, sleep, rhr, emptyList(), emptyList(), emptyList(), null), d, 28)
        assertTrue(rate.available)
        assertTrue(rate.mornings in 1..30, rate.mornings.toString())
        assertEquals(1, rate.oneOrMore)
        assertEquals(0, rate.twoOrMore)
        assertEquals(1, rate.strong)
        assertTrue(rate.pct(rate.oneOrMore) in 1..100)
    }
}
