package com.running.strava.analysis

import com.running.strava.analysis.TrainingAssessment.RatingTone
import com.running.strava.domain.Lap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

/**
 * The interval verdict: the coefficient of variation for the spread, a robust trend for the fade, pace and HR apart,
 * thresholds per interval type, and only the comparable reps.
 */
class IntervalAnalysisTest {

    private val day = ZonedDateTime.parse("2026-09-01T08:00:00Z")

    /** [pace] is seconds per km, so a 1000 m rep takes exactly [pace] seconds. */
    private fun lap(distance: Double, pace: Int, hr: Int? = null, index: Int = 0): Lap {
        val seconds = Math.round(distance / 1000.0 * pace).toInt()
        return Lap(
            id = index.toLong(), name = null, elapsedTime = seconds, movingTime = seconds, startDate = day,
            startIndex = 0, endIndex = 0, distance = distance.toFloat(),
            averageSpeed = (distance / seconds).toFloat(), maxSpeed = (distance / seconds).toFloat(),
            averageHeartrate = hr?.toFloat(), maxHeartrate = hr?.plus(10)?.toFloat(), averageCadence = null,
            lapIndex = index, split = 0,
        )
    }

    private fun km1000(vararg paces: Int, hr: (Int) -> Int? = { null }) =
        paces.mapIndexed { i, p -> lap(1000.0, p, hr(i), i) }

    @Test
    fun `spread is the coefficient of variation, not the fastest minus the slowest`() {
        // Paces 240..248: mean 244, sample SD 3.16, CV = 1.30 %. The fastest-to-slowest spread is 3.3 %.
        val r = IntervalAnalysis.analyze(km1000(240, 242, 244, 246, 248))
        assertEquals(1.30, r.cvPct!!, 0.01)
        assertEquals(3.28, r.rangePct!!, 0.01)
        assertEquals(RatingTone.GOOD, r.consistency)
        assertEquals(IntervalAnalysis.Type.VO2MAX, r.type)
    }

    @Test
    fun `one bad rep does not decide the fade, the trend over all reps does`() {
        // The last rep is 20 s slower than the first, but four of the five are 2 s apart: first-vs-last would say 8.3 %.
        val r = IntervalAnalysis.analyze(km1000(240, 242, 244, 246, 260))
        assertEquals(3.25, r.paceFadePct!!, 0.05)
        // The fastest-to-slowest spread (8.1 %) is much larger than the trend, because it is driven by the one outlier.
        assertEquals(8.1, r.rangePct!!, 0.1)
        assertTrue(r.cvPct!! > 3.0)
        assertEquals(RatingTone.BAD, r.consistency)
        assertEquals(RatingTone.ATTENTION, r.paceFadeTone)
    }

    @Test
    fun `a pace fade and a rising heart rate are separate signals`() {
        // Even pace, HR climbs 4 bpm per rep: no tempo verdict, a clear HR verdict.
        val r = IntervalAnalysis.analyze(km1000(240, 240, 240, 240, 240) { i -> 165 + 4 * i })
        assertEquals(0.0, r.paceFadePct!!, 1e-9)
        assertEquals(RatingTone.GOOD, r.paceFadeTone)
        assertEquals(16.0, r.hrTrendBpm!!, 1e-9)
        assertEquals(RatingTone.BAD, r.hrTrendTone)
        assertEquals(RatingTone.GOOD, r.consistency)
    }

    @Test
    fun `short speed reps are judged with their own wider thresholds and without an HR trend`() {
        // 6 x 400 m in 90 s: short speed, not a long tempo block.
        val reps = (1..6).map { lap(400.0, 225 + it, 180, it) }
        val r = IntervalAnalysis.analyze(reps)
        assertEquals(IntervalAnalysis.Type.SHORT_SPEED, r.type)
        assertEquals(2.5, r.profile.cvGoodPct, 1e-9)
        assertEquals(5.0, r.profile.cvAttentionPct, 1e-9)
        assertFalse(r.profile.judgeHrTrend)
        assertNull(r.hrTrendBpm)
        assertEquals(RatingTone.UNKNOWN, r.hrTrendTone)
        assertTrue(r.comparable)
    }

    @Test
    fun `long tempo intervals are judged more strictly than short ones`() {
        // 3 x 3000 m in 12 min: a tempo block, so the same 2 % spread is a bigger deal.
        val reps = listOf(lap(3000.0, 240), lap(3000.0, 245), lap(3000.0, 250))
        val r = IntervalAnalysis.analyze(reps)
        assertEquals(IntervalAnalysis.Type.THRESHOLD, r.type)
        assertEquals(1.25, r.profile.cvGoodPct, 1e-9)
        // CV = 2.04 %: good for a short speed session (2.5 %), an attention point for a tempo block (1.25 %).
        assertEquals(2.04, r.cvPct!!, 0.02)
        assertEquals(RatingTone.ATTENTION, r.consistency)
    }

    @Test
    fun `a rep of another size, like a warm-up stride, is left out of the numbers`() {
        val reps = listOf(lap(400.0, 200, 170, 0)) + (1..5).map { lap(1000.0, 240 + it, 175, it) }
        val r = IntervalAnalysis.analyze(reps)
        assertEquals(6, r.repCount)
        assertEquals(5, r.reps.size)
        assertEquals(1, r.excludedReps)
        assertEquals(RatingTone.GOOD, r.consistency)
    }

    @Test
    fun `shorter recoveries later explain part of a pace fade instead of calling it a loss of form`() {
        val laps = (1..5).map { lap(1000.0, 240 + 2 * it, 175, it) }
        val equalBreaks = IntervalAnalysis.analyze(laps, recoverySecondsPerRep = listOf(120, 120, 120, 120, 120))
        assertEquals(RatingTone.ATTENTION, equalBreaks.paceFadeTone)
        assertFalse(equalBreaks.fadeExplainedByRecovery)

        val shorterLater = IntervalAnalysis.analyze(laps, recoverySecondsPerRep = listOf(130, 120, 110, 100, 90))
        assertTrue(shorterLater.recoveryVaries)
        assertTrue(shorterLater.fadeExplainedByRecovery)
        // One step softer: an attention point becomes good, a real loss of form is never hidden completely.
        assertEquals(RatingTone.GOOD, shorterLater.paceFadeTone)
        assertTrue(shorterLater.paceFadePct!! > 3.0)
    }

    @Test
    fun `fewer than three comparable reps gives no verdict`() {
        val r = IntervalAnalysis.analyze(km1000(240, 242))
        assertFalse(r.comparable)
        assertNull(r.cvPct)
        assertNull(r.paceFadePct)
        assertEquals(RatingTone.UNKNOWN, r.consistency)
        assertEquals(IntervalAnalysis.Reason.FEW_REPS, r.reason)
    }

    @Test
    fun `mixed rep sizes are not pooled`() {
        val reps = listOf(lap(400.0, 200), lap(800.0, 230), lap(1200.0, 250))
        val r = IntervalAnalysis.analyze(reps)
        assertFalse(r.comparable)
        assertEquals(IntervalAnalysis.Reason.MIXED_SIZES, r.reason)
        assertEquals(RatingTone.UNKNOWN, r.consistency)
    }

    @Test
    fun `a hilly course gets the numbers but no verdict`() {
        val r = IntervalAnalysis.analyze(km1000(240, 242, 244, 246, 248), hilly = true)
        assertNull(r.cvPct)
        assertEquals(RatingTone.UNKNOWN, r.consistency)
        assertEquals(IntervalAnalysis.Reason.HILLY, r.reason)
    }

    @Test
    fun `a ladder is reported as mixed sizes, never as one comparable set`() {
        val reps = (1..5).map { lap(400.0 * it, 200 + 10 * it, 180, it) }
        val r = IntervalAnalysis.analyze(reps, ladder = true)
        assertFalse(r.comparable)
        assertEquals(IntervalAnalysis.Reason.MIXED_SIZES, r.reason)
    }

    @Test
    fun `the recovery tone is the shared rule`() {
        assertEquals(RatingTone.BAD, IntervalAnalysis.recoveryTone(1.02))
        assertEquals(RatingTone.ATTENTION, IntervalAnalysis.recoveryTone(1.06))
        assertEquals(RatingTone.GOOD, IntervalAnalysis.recoveryTone(1.20))
        assertEquals(RatingTone.UNKNOWN, IntervalAnalysis.recoveryTone(null))
    }
}
