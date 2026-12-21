package com.running.analysis

import com.running.race.AccuracySummary
import com.running.race.RaceModel
import com.running.race.RacePrediction
import com.running.race.RaceRun
import com.running.race.RangeBasis
import com.running.strava.domain.SessionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class RacePagesTest {
    private fun accuracy(median: Double?, enough: Boolean = true, n: Int = 13) =
        AccuracySummary(n, enough, 5, median, -18.4, 1.5, -11.6, -0.5, 10.0, 9, 2.7, 4.9, "main")

    private fun prediction(seconds: Double, marathon: Boolean = false) =
        RacePrediction(5000.0, seconds, seconds + 0.9, seconds - 90, seconds + 40, emptyList(), false, marathon, null, RaceModel())

    private fun forecast(p: RacePrediction?, high: Double?, basis: RangeBasis = RangeBasis.OWN_ERRORS) = DistanceForecast(
        5000.0, true, p, p?.let { it.seconds - 90 }, high, basis, 4, null, RaceModel(), null, 0,
    )

    @Test
    fun `a difference is always written with its meaning in words`() {
        assertTrue(RaceFmt.diff(-1.2).endsWith("sneller"))
        assertTrue(RaceFmt.diff(3.0).endsWith("trager"))
        assertTrue(RaceFmt.diff(0.0).endsWith("gelijk"))
        assertEquals(PerformanceText.NO_MEASUREMENT, RaceFmt.diff(null))
    }

    @Test
    fun `the slow edge sentence only shows where the prediction sits on the slow edge of an own-error range`() {
        val p = prediction(1135.0)
        assertEquals(RacePageBuilder.SLOW_EDGE, RacePageBuilder.slowEdgeNote(forecast(p, 1135.0), accuracy(-2.5)))
        assertNull(RacePageBuilder.slowEdgeNote(forecast(p, 1180.0), accuracy(-2.5)), "range reaches past the prediction")
        assertNull(RacePageBuilder.slowEdgeNote(forecast(p, 1135.0), accuracy(+1.0)), "you mostly ran slower")
        assertNull(RacePageBuilder.slowEdgeNote(forecast(p, 1135.0, RangeBasis.ANCHOR_SPREAD), accuracy(-2.5)), "no own errors behind the range")
        assertNull(RacePageBuilder.slowEdgeNote(forecast(p, 1135.0), accuracy(-2.5, enough = false, n = 3)))
        assertNull(RacePageBuilder.slowEdgeNote(forecast(null, 1135.0), accuracy(-2.5)))
    }

    @Test
    fun `the main error figure says faster or slower and that it was recalculated afterwards`() {
        val faster = RaceText.recomputedHeadline(accuracy(-2.5))
        assertTrue(faster.contains("2,5 % sneller dan voorspeld"), faster)
        assertTrue(faster.contains("achteraf herberekend"), faster)
        assertTrue(RaceText.recomputedHeadline(accuracy(1.4)).contains("1,4 % trager dan voorspeld"))
        assertTrue(RaceText.recomputedHeadline(accuracy(null, enough = false, n = 2)).contains("Nog te weinig wedstrijden"))
    }

    @Test
    fun `a measured race is shown as measured, and a short course is recognised`() {
        val run = RaceRun(1, LocalDate.of(2026, 12, 5), 0L, "Wintercorrida Kortrijk: 17:25", 4554.6, 1040, 1040, null, 1, false, 5.0, SessionType.RACE)
        assertEquals("4,55 km in 17:20", RaceFmt.measured(run))
        assertTrue(RaceFmt.differsFromAnnounced(4554.6, 5000.0))
        assertFalse(RaceFmt.differsFromAnnounced(5012.6, 5000.0))
    }
}
