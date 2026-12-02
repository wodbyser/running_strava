package com.running.pain

import com.running.load.DayLoad
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The journal describes what was logged; the load comparison stays a plain difference, never a risk score. */
class PainAnalysisTest {
    private val today = LocalDate.of(2026, 12, 2)
    private var nextId = 1L

    private fun entry(date: LocalDate, spot: PainSpot = PainSpot.SHIN, severity: Int = 4, trend: PainTrend? = null, whenItHurts: PainWhen? = PainWhen.RUNNING) =
        PainEntry(nextId++, date, spot, severity, trend, whenItHurts, null)

    @Test
    fun `severity outside 0 to 10 is refused`() {
        listOf(-1, 11).forEach { s ->
            assertTrue(runCatching { entry(today, severity = s) }.isFailure, "severity $s")
        }
        entry(today, severity = 0)
        entry(today, severity = 10)
    }

    @Test
    fun `only pain at rest, walking or on a bone spot asks for a look`() {
        assertTrue(entry(today, spot = PainSpot.SHIN, severity = 4).worthChecking)
        assertFalse(entry(today, spot = PainSpot.SHIN, severity = 3).worthChecking)
        assertFalse(entry(today, spot = PainSpot.CALF, severity = 8).worthChecking)
        assertTrue(entry(today, spot = PainSpot.CALF, severity = 2, whenItHurts = PainWhen.REST).worthChecking)
        assertTrue(entry(today, spot = PainSpot.KNEE, severity = 1, whenItHurts = PainWhen.WALKING).worthChecking)
        assertFalse(entry(today, spot = PainSpot.KNEE, severity = 0, whenItHurts = PainWhen.REST).worthChecking)
    }

    @Test
    fun `the summary counts days and compares the last log with the previous log of the same spot`() {
        val entries = listOf(
            entry(today.minusDays(9), PainSpot.SHIN, 6),
            entry(today.minusDays(5), PainSpot.KNEE, 3),
            entry(today.minusDays(3), PainSpot.SHIN, 4, PainTrend.BETTER),
            entry(today, PainSpot.KNEE, 5, PainTrend.WORSE),
        )
        val s = PainAnalysis.summary(entries, today)

        assertEquals(4, s.entries)
        assertEquals(4, s.days)
        assertEquals(6, s.maxSeverity)
        assertEquals(today, s.last)
        assertEquals(today.minusDays(5), s.previousSameSpot?.date)
        // Last log is knee 5, the previous knee log was 3.
        assertEquals(2, s.change)
        assertEquals(0L, s.daysSinceLast)
        assertEquals(listOf(PainSpot.KNEE to 2, PainSpot.SHIN to 2), s.spots)
        assertEquals(2, s.toCheck.size)
    }

    @Test
    fun `a first log has no previous value and therefore no change`() {
        val s = PainAnalysis.summary(listOf(entry(today, PainSpot.SHIN, 5)), today)
        assertNull(s.previousSameSpot)
        assertNull(s.change)
    }

    @Test
    fun `between and recent use the calendar dates of the log`() {
        val old = entry(today.minusDays(40), PainSpot.HEEL, 3)
        val recent = entry(today.minusDays(2), PainSpot.SHIN, 5)
        assertEquals(listOf(recent), PainAnalysis.between(listOf(old, recent), today.minusDays(30), today))
        assertEquals(listOf(recent), PainAnalysis.recent(listOf(old, recent), today, 14))
        assertTrue(PainAnalysis.recent(listOf(old, recent), today, 41).contains(old))
    }

    @Test
    fun `days groups several spots on one date and keeps the worst first in the summary`() {
        val a = entry(today, PainSpot.SHIN, 3)
        val b = entry(today, PainSpot.KNEE, 7)
        val days = PainAnalysis.days(listOf(a, b))
        assertEquals(1, days.size)
        assertEquals(7, days.first().maxSeverity)
        assertEquals(listOf(PainSpot.SHIN, PainSpot.KNEE), days.first().spots)
        assertEquals(listOf(3, 7), days.first().entries.map { it.severity })
    }

    @Test
    fun `the week before a log is compared with the usual week, only from complete weeks`() {
        val date = today.minusDays(1)
        val days = (70L downTo 1L).map { d -> day(date.minusDays(d), 100.0) }
        // The last seven days before the log are 40 % heavier than the weeks before them.
        val heavier = days.map { d -> if (d.date.isAfter(date.minusDays(8))) day(d.date, 140.0) else d }

        val week = PainLoad.weekBefore(heavier, date)

        assertEquals(date.minusDays(7), week.from)
        assertEquals(date.minusDays(1), week.to)
        assertEquals(980.0, week.load!!, 0.001)
        assertEquals(700.0, week.usualLoad!!, 0.001)
        assertEquals(40.0, week.differencePct!!, 0.001)
        assertTrue(week.isAboveUsual)
        assertEquals(70.0, week.km!!, 0.001)
        assertEquals(25200, week.seconds!!)
    }

    @Test
    fun `a week with a missing day is unknown, not low`() {
        val date = today.minusDays(1)
        val days = (70L downTo 1L).map { d -> day(date.minusDays(d), 100.0) }
            .map { d -> if (d.date == date.minusDays(3)) day(d.date, null) else d }

        val week = PainLoad.weekBefore(days, date)

        assertNull(week.load)
        assertNull(week.differencePct)
        assertFalse(week.isAboveUsual)
    }

    @Test
    fun `without enough complete weeks there is no usual week and no percentage`() {
        val date = today.minusDays(1)
        val days = (20L downTo 1L).map { d -> day(date.minusDays(d), 100.0) }
        val week = PainLoad.weekBefore(days, date)
        assertEquals(700.0, week.load!!, 0.001)
        assertNull(week.usualLoad)
        assertNull(week.differencePct)
    }

    private fun day(date: LocalDate, trimp: Double?) = DayLoad(
        date = date, trimp = trimp, runTrimp = trimp ?: 0.0, otherTrimp = 0.0,
        runKm = if (trimp == null) 0.0 else 10.0, runSeconds = if (trimp == null) 0 else 3600,
        runCount = if (trimp == null) 0 else 1, otherCount = 0, withoutHrCount = if (trimp == null) 1 else 0,
        hardSeconds = 0.0, cls = null, multiple = false, sessions = emptyList(),
    )
}
