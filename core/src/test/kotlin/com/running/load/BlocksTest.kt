package com.running.load

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

class BlocksTest {
    private val from = T.D0
    private val till = from.plusDays(27)

    private fun daily(f: (Int) -> Double?) = T.series(from, 28, f)

    @Test
    fun `totals, rest days and weekly load by hand`() {
        val sessions = listOf(
            T.session(1, from, km = 10.0),
            T.session(2, from.plusDays(2), km = 30.0, cls = SessionClass.LONG, minutes = 150),
            T.session(3, from.plusDays(10), km = 12.0),
            T.session(4, from.minusDays(1), km = 99.0),
            T.session(5, from.plusDays(3), isRun = false, km = 5.0),
        )
        val d = daily { if (it % 7 == 0) 100.0 else 10.0 }
        val b = BlockCompare.analyze(from, till, sessions, d, RecoverySeries.EMPTY, hardIds = setOf(3L))

        assertEquals(28, b.days)
        assertEquals(3, b.runs)
        assertEquals(52.0, b.km, 1e-9)
        assertEquals(52.0 / 28 * 7, b.kmPerWeek, 1e-9)
        assertEquals(30.0, b.longestRunKm!!, 1e-9)
        assertEquals(1, b.longRuns)
        assertEquals(1, b.hardSessions)
        assertEquals(25, b.restDays)
        assertEquals(4, b.weeks.size)
        // 100 + 6 x 10 = 160 a week
        assertEquals(160.0, b.loadPerWeek!!, 1e-9)
        assertEquals(160.0, b.weeks[0].trimp!!, 1e-9)
        assertEquals(40.0, b.weeks[0].km, 1e-9)
        assertEquals(12.0, b.weeks[1].km, 1e-9)
    }

    @Test
    fun `unknown days make a week unknown, not low`() {
        val d = daily { if (it == 3) null else 10.0 }
        val b = BlockCompare.analyze(from, till, emptyList(), d, RecoverySeries.EMPTY, emptySet())
        assertNull(b.weeks[0].trimp)
        assertEquals(70.0, b.weeks[1].trimp!!, 1e-9)
        // 27 of 28 days known: the block average still exists
        assertEquals(27, b.knownLoadDays)
    }

    @Test
    fun `block load is unknown when under 70 percent of the days are known`() {
        val d = daily { if (it < 10) 10.0 else null }
        val b = BlockCompare.analyze(from, till, emptyList(), d, RecoverySeries.EMPTY, emptySet())
        assertNull(b.loadPerWeek)
    }

    @Test
    fun `recovery medians only use days inside the block`() {
        val hrv = T.series(from.minusDays(10), 60) { if (it < 10) 999.0 else 50.0 + (it % 2) }
        val series = RecoverySeries(hrv, emptyMap(), emptyMap(), emptyMap())
        val b = BlockCompare.analyze(from, till, emptyList(), emptyMap(), series, emptySet())
        assertEquals(28, b.hrv.days)
        assertEquals(50.5, b.hrv.median!!, 1e-9)
        assertEquals(0, b.restingHr.days)
        assertNull(b.restingHr.median)
        assertEquals(50.0, b.weeks[0].hrv!!, 1e-9)
    }

    @Test
    fun `a block shorter than a week has no weekly rows`() {
        val b = BlockCompare.analyze(from, from.plusDays(5), emptyList(), emptyMap(), RecoverySeries.EMPTY, emptySet())
        assertEquals(6, b.days)
        assertEquals(0, b.weeks.size)
        assertNull(b.longestRunKm)
    }
}
