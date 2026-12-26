package com.running.garmin.recovery

import com.running.garmin.domain.GarminSleepDay
import com.running.garmin.domain.GarminSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.round

class SleepPhaseAnalysisTest {
    private val day = LocalDate.of(2026, 12, 26)
    private val src = GarminSource("test", null, "test")

    private fun night(
        date: LocalDate,
        minutes: Int,
        deepPct: Double? = null,
        lightPct: Double? = null,
        remPct: Double? = null,
        awakePct: Double? = null,
        unmeasurableSeconds: Int? = null,
        start: Long? = null,
        end: Long? = null,
    ): GarminSleepDay {
        val sleep = minutes * 60
        fun part(p: Double?) = p?.let { round(sleep * it / 100.0).toInt() }
        val awake = awakePct?.let { round(sleep * it / (100.0 - it)).toInt() }
        return GarminSleepDay(
            date, sleep, part(deepPct), part(lightPct), part(remPct), awake, unmeasurableSeconds,
            null, start, end, null, null, null, null, null, null, null, src,
        )
    }

    private fun stableNight(date: LocalDate, minutes: Int = 472, deep: Double = 20.0, light: Double = 55.0, rem: Double = 25.0, awake: Double = 3.0) =
        night(
            date, minutes, deep, light, rem, awake,
            start = date.minusDays(1).atTime(22, 30).toInstant(ZoneOffset.UTC).toEpochMilli(),
            end = date.atTime(6, 30).toInstant(ZoneOffset.UTC).toEpochMilli(),
        )

    @Test
    fun `component rules use the documented thresholds`() {
        assertEquals(10.0, SleepPhaseAnalysis.durationPoints(450.0, 450))
        assertEquals(8.0, SleepPhaseAnalysis.durationPoints(420.0, 450))
        assertEquals(0.0, SleepPhaseAnalysis.durationPoints(300.0, 450))
        assertEquals(0.0, SleepPhaseAnalysis.durationPoints(1.0, 1440))

        assertEquals(10.0, SleepPhaseAnalysis.lowerBoundPoints(15.0, 15.0))
        assertEquals(7.0, SleepPhaseAnalysis.lowerBoundPoints(12.0, 15.0))
        assertEquals(10.0, SleepPhaseAnalysis.lowerBoundPoints(25.0, 20.0))

        assertEquals(10.0, SleepPhaseAnalysis.lightPoints(50.0))
        assertEquals(7.5, SleepPhaseAnalysis.lightPoints(60.0))
        assertEquals(7.5, SleepPhaseAnalysis.lightPoints(40.0))

        assertEquals(10.0, SleepPhaseAnalysis.awakePoints(5.0))
        assertEquals(6.0, SleepPhaseAnalysis.awakePoints(10.0))

        assertEquals(10.0, SleepPhaseAnalysis.regularityPoints(30.0))
        assertEquals(8.0, SleepPhaseAnalysis.regularityPoints(40.0))
    }

    @Test
    fun `a night is scored against general ranges and the own 28-day median`() {
        val history = (1..28).map { stableNight(day.minusDays(it.toLong())) }
        val current = night(
            day, 486, deepPct = 25.0, lightPct = 60.0, remPct = 15.0, awakePct = 2.0,
            start = day.minusDays(1).atTime(22, 30).toInstant(ZoneOffset.UTC).toEpochMilli(),
            end = day.atTime(6, 30).toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        val quality = SleepAnalysis.quality(history + current, day, ZoneOffset.UTC)
        val report = SleepPhaseAnalysis.analyze(quality, 450)
        assertNotNull(report)
        report!!
        assertTrue(report.phasesAvailable)

        val duration = report.items.first { it.kind == SleepPhaseKind.DURATION }
        assertEquals(10.0, duration.points!!, 1e-9) // 8:06 is above the 7:30 target
        assertEquals(472.0, duration.ownMedian!!, 0.5)

        val deep = report.items.first { it.kind == SleepPhaseKind.DEEP }
        assertEquals(10.0, deep.points!!, 1e-9) // 25 % is above the 15 % lower bound
        assertEquals(0.0, deep.ownPenalty)
        assertFalse(deep.belowOwnNorm)

        val rem = report.items.first { it.kind == SleepPhaseKind.REM }
        // 15 % is 5 points below the 20 % lower bound; the night is also strongly below the own median (25 %).
        assertEquals(4.0, rem.points!!, 1e-9)
        assertEquals(1.0, rem.ownPenalty, 1e-9)
        assertTrue(rem.belowOwnNorm)
        assertEquals(25.0, rem.ownMedian!!, 0.5)

        val light = report.items.first { it.kind == SleepPhaseKind.LIGHT }
        // 60 % is 2.5 points above 55 %, and clearly above the own median (55 %): another point off.
        assertEquals(6.5, light.points!!, 1e-9)
        assertTrue(light.belowOwnNorm)

        val awake = report.items.first { it.kind == SleepPhaseKind.AWAKE }
        assertEquals(10.0, awake.points!!, 1e-9) // 2 % is under 5 %
        val regularity = report.items.first { it.kind == SleepPhaseKind.REGULARITY }
        assertEquals(10.0, regularity.points!!, 1e-9) // same times every night
        assertEquals(8.5, report.score, 1e-9)
    }

    @Test
    fun `hidden stages are left out and the remaining weights are spread`() {
        val history = (1..28).map { stableNight(day.minusDays(it.toLong())) }
        val current = night(
            day, 486, deepPct = 25.0, lightPct = 60.0, remPct = 15.0, awakePct = 2.0, unmeasurableSeconds = 4000,
            start = day.minusDays(1).atTime(22, 30).toInstant(ZoneOffset.UTC).toEpochMilli(),
            end = day.atTime(6, 30).toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        val quality = SleepAnalysis.quality(history + current, day, ZoneOffset.UTC)
        val report = SleepPhaseAnalysis.analyze(quality, 450)!!
        assertFalse(report.phasesAvailable)
        listOf(SleepPhaseKind.DEEP, SleepPhaseKind.LIGHT, SleepPhaseKind.REM).forEach { kind ->
            val item = report.items.first { it.kind == kind }
            assertNull(item.value)
            assertNull(item.points)
        }
        val available = report.items.filter { it.points != null }
        assertTrue(available.any { it.kind == SleepPhaseKind.DURATION })
        assertTrue(available.any { it.kind == SleepPhaseKind.REGULARITY })
        val expected = Math.round(available.sumOf { SleepPhaseAnalysis.weight(it.kind) * it.points!! } /
            available.sumOf { SleepPhaseAnalysis.weight(it.kind) } * 10.0) / 10.0
        assertEquals(expected, report.score, 1e-9)
    }

    @Test
    fun `a night without data or without sleep duration and phases gets no report`() {
        val empty = SleepAnalysis.quality(emptyList(), day, ZoneOffset.UTC)
        assertNull(SleepPhaseAnalysis.analyze(empty, 450))
        val onlyAwake = night(day, 486, awakePct = 2.0)
        val quality = SleepAnalysis.quality(listOf(onlyAwake), day, ZoneOffset.UTC)
        // sleepTimeSeconds exists so duration is present; remove it to simulate a night with only awake and no duration.
        val noDuration = quality.copy(night = quality.night?.copy(durationSeconds = null))
        assertNull(SleepPhaseAnalysis.analyze(noDuration, 450))
    }
}
