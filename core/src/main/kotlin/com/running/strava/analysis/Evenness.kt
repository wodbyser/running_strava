package com.running.strava.analysis

import com.running.strava.analysis.TrainingAssessment.RatingTone

/**
 * The one definition of "gelijkmatig" for a continuous run: the spread of the pace between its segments, as a
 * percentage of the mean pace:
 *
 *     spread = (slowest pace − fastest pace) / mean pace × 100
 *
 * Every page that calls a run even uses this object. The segments come from the data of that page: the laps on the
 * training rating, the 5-minute blocks from the stream on the performance pages. The metric and the thresholds are
 * identical; only the segment source differs. No page may compare a spread against its own numbers.
 *
 * Interval reps answer a different question ("waren de reps onderling gelijk?") and have their own documented
 * thresholds in [TrainingAssessment.REP_SPREAD_GOOD_PCT] / [TrainingAssessment.REP_SPREAD_ATTENTION_PCT]. They are
 * never called "gelijkmatigheid" on the page.
 */
object Evenness {
    const val GOOD_PCT = 8.0
    const val ATTENTION_PCT = 15.0
    const val MIN_SEGMENTS = 3

    /**
     * Spread in % of the mean pace, from pace segments in seconds per kilometre (or any pace unit: the ratio is
     * unit-free). Null without a usable segment. Non-positive or non-finite values are ignored (a pause is not a
     * segment).
     */
    fun spreadPct(paceSecondsPerKm: List<Double>): Double? {
        val valid = paceSecondsPerKm.filter { it > 0 && it.isFinite() }
        if (valid.isEmpty()) return null
        val mean = valid.average()
        return if (mean > 0) (valid.max() - valid.min()) / mean * 100 else null
    }

    /** Same spread, from segment speeds in m/s. Converted to pace first so every caller ends up with the same unit. */
    fun spreadPctFromSpeeds(speeds: List<Double>): Double? =
        spreadPct(speeds.filter { it > 0 && it.isFinite() }.map { 1000.0 / it })

    /**
     * The verdict on a spread. [segments] is the number of segments the spread was computed from, [comparable]
     * false when the terrain makes the pace difference meaningless (hilly run).
     */
    fun tone(spreadPct: Double?, segments: Int, comparable: Boolean = true): RatingTone = when {
        spreadPct == null || segments < MIN_SEGMENTS || !comparable -> RatingTone.UNKNOWN
        spreadPct <= GOOD_PCT -> RatingTone.GOOD
        spreadPct <= ATTENTION_PCT -> RatingTone.ATTENTION
        else -> RatingTone.BAD
    }
}
