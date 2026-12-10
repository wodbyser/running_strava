package com.running.load

import com.running.strava.analysis.EfficiencyFactor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit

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

    @Test
    fun `every week covers its own seven days, so the chart adds up to the block`() {
        // One 1 km run a day and a load equal to the day number: week i must hold exactly days 7i .. 7i+6.
        val sessions = (0 until 28).map { T.session(100L + it, from.plusDays(it.toLong()), km = 1.0) }
        val d = daily { (it + 1).toDouble() }
        val b = BlockCompare.analyze(from, till, sessions, d, RecoverySeries.EMPTY, emptySet())

        assertEquals(listOf(0L, 7L, 14L, 21L), b.weeks.map { ChronoUnit.DAYS.between(from, it.start) })
        assertEquals(listOf(1, 2, 3, 4), b.weeks.map { it.number })
        assertEquals(List(4) { 7.0 }, b.weeks.map { it.km })
        // Week 1 = days 1..7 = 28, week 2 = 8..14 = 77, and so on; together the whole block.
        assertEquals(listOf(28.0, 77.0, 126.0, 175.0), b.weeks.map { it.trimp })
        assertEquals(b.km, b.weeks.sumOf { it.km }, 1e-9)
        // The block average is over the whole block, not over the four weeks only.
        assertEquals(listOf(28.0, 77.0, 126.0, 175.0).sum() / 28 * 7, b.loadPerWeek!!, 1e-9)
    }

    @Test
    fun `days past the last whole week stay out of the weekly chart but not out of the totals`() {
        // 45 days: six whole weeks in the chart, the last three days only in the totals.
        val long = from.plusDays(44)
        val sessions = (0 until 45).map { T.session(200L + it, from.plusDays(it.toLong()), km = 1.0) }
        val b = BlockCompare.analyze(from, long, sessions, emptyMap(), RecoverySeries.EMPTY, emptySet())

        assertEquals(45, b.days)
        assertEquals(6, b.weeks.size)
        assertEquals(45.0, b.km, 1e-9)
        assertEquals(42.0, b.weeks.sumOf { it.km }, 1e-9)
        assertEquals(3, b.days - b.weeks.size * 7)
    }

    @Test
    fun `efficiency per week pools the same way as the whole block`() {
        // Two easy runs in weeks 1 and 3, one in week 2, none in week 4; the interval reps only exist in weeks 2 and 4.
        fun easy(day: Int, metres: Double, seconds: Double, hr: Double) =
            EfficiencyFactor.DatedSample(from.plusDays(day.toLong()), EfficiencyFactor.Sample(metres, seconds, hr))
        val easySamples = listOf(
            easy(0, 10_000.0, 3_000.0, 150.0), easy(3, 8_000.0, 2_400.0, 140.0),
            easy(7, 9_000.0, 2_700.0, 145.0),
            easy(14, 12_000.0, 3_600.0, 148.0), easy(17, 6_000.0, 1_800.0, 138.0),
        )
        val intervalSamples = listOf(
            EfficiencyFactor.DatedSample(from.plusDays(8), EfficiencyFactor.Sample(1_000.0, 200.0, 170.0)),
            EfficiencyFactor.DatedSample(from.plusDays(8), EfficiencyFactor.Sample(1_000.0, 200.0, 172.0)),
            EfficiencyFactor.DatedSample(from.plusDays(22), EfficiencyFactor.Sample(1_000.0, 190.0, 165.0)),
        )

        val weeks = BlockCompare.perfWeeks(from, till, easySamples, intervalSamples)

        assertEquals(listOf(1, 2, 3, 4), weeks.map { it.number })
        assertNull(weeks[3].easyEf)
        assertNull(weeks[0].intervalEf)
        assertNull(weeks[2].intervalEf)
        // Week 1: 18 km in 5400 s at 150 and 140 bpm, pooled as distance over heartbeats.
        assertEquals(18_000.0 / (150 * 3_000 + 140 * 2_400), weeks[0].easyEf!!, 1e-12)
        assertEquals(300.0, weeks[0].easyPaceSeconds!!, 1e-9)
        assertEquals((150 * 3_000 + 140 * 2_400) / 5_400.0, weeks[0].easyHr!!, 1e-9)
        // Week 2 holds one easy run, week 3 two: no value is borrowed from another week.
        assertEquals(9_000.0 / (145 * 2_700), weeks[1].easyEf!!, 1e-12)
        assertEquals(18_000.0 / (148 * 3_600 + 138 * 1_800), weeks[2].easyEf!!, 1e-12)
        // Two reps in week 2 are pooled together; week 4 has one rep.
        assertEquals(2_000.0 / (170 * 200 + 172 * 200), weeks[1].intervalEf!!, 1e-12)
        assertEquals(1_000.0 / (165 * 190), weeks[3].intervalEf!!, 1e-12)
    }
}
