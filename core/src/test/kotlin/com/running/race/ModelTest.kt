package com.running.race

import com.running.strava.analysis.RacePredictor
import com.running.strava.domain.SessionType
import kotlin.math.pow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** race-v4: recency weighting, de-duplicated anchors and a personal exponent that is only used when it wins walk-forward. */
class ModelTest {

    private val asOf = R.D0.plusDays(200)

    @Test
    fun `a race is not also used as a best effort of itself`() {
        val race = R.run(
            1, R.D0, 5000.0, 1200, workoutType = 1, type = SessionType.RACE, efforts = mapOf(5000.0 to 1200.0),
        )
        val training = R.run(2, R.D0.plusDays(1), 6000.0, 1500, efforts = mapOf(5000.0 to 1190.0))
        val anchors = Anchors.collect(listOf(race, training), R.D0.plusDays(10), 180, null)
        assertEquals(listOf(AnchorKind.RACE, AnchorKind.BEST_EFFORT), anchors.map { it.kind })
        // The fastest 5 km segment comes from the training run, not from the race itself.
        assertEquals(1190.0, anchors.first { it.kind == AnchorKind.BEST_EFFORT }.seconds, 1e-9)
    }

    @Test
    fun `recent anchors decide the weighted median, older ones the plain median`() {
        val anchors = listOf(
            RacePredictor.Anchor(5000.0, 2500.0, "old", ageDays = 120),
            RacePredictor.Anchor(5000.0, 2400.0, "new", ageDays = 10),
        )
        assertEquals(2450.0, RacePredictor.predict(5000.0, anchors)!!.seconds, 1e-9)
        val recency = RacePredictor.Model(weighting = RacePredictor.Weighting.RECENCY, timeConstantDays = 42.0)
        assertEquals(2400.0, RacePredictor.predict(5000.0, anchors, recency)!!.seconds, 1e-9)
        assertEquals(RacePredictor.Weighting.RECENCY, RaceModel(weighting = RacePredictor.Weighting.RECENCY).predictor.weighting)
    }

    @Test
    fun `the default recency weighting is an e-folding decay with a 42-day time constant, not a half-life`() {
        val model = RacePredictor.Model(weighting = RacePredictor.Weighting.RECENCY)
        assertEquals(42.0, model.timeConstantDays, 1e-9)
        // Weight at 42 days is exp(-1) = 0.3679; a true half-life of 42 days would give 0.5.
        assertEquals(0.367879, model.recencyWeight(42), 1e-5)
        assertTrue(model.recencyWeight(29) > 0.5, "weight at 29 days is just above 0.5")
        // The public race model uses the same constant as the predictor.
        assertEquals(model, RaceModel(weighting = RacePredictor.Weighting.RECENCY).predictor)
    }

    @Test
    fun `a personal exponent needs enough races over a wide enough span, and stays inside 1,06 to 1,12`() {
        val thin = listOf(R.race(1, R.D0, 5000.0, 1200), R.race(2, R.D0.plusDays(30), 10000.0, 2500))
        assertEquals(RacePredictor.RIEGEL_EXPONENT, RaceModelFitter.exponent(thin, asOf).exponent, 1e-9)
        assertFalse(RaceModelFitter.exponent(thin, asOf).enough)

        val distances = listOf(5000.0, 10000.0, 15000.0, 21097.5, 30000.0)
        val profile = distances.mapIndexed { i, d ->
            R.race(i + 1L, R.D0.plusDays(i * 30L), d, (1200.0 * (d / 5000.0).pow(1.08)).toInt())
        }
        val fit = RaceModelFitter.exponent(profile, asOf)
        assertTrue(fit.enough)
        assertEquals(8, fit.pairs)
        // Fitted 1,08 shrunk towards 1,06 with two pseudo-pairs: 1,06 + 0,02 x 8/10.
        assertEquals(1.076, fit.exponent, 5e-3)
        assertTrue(fit.exponent in 1.06..1.12)
    }

    @Test
    fun `without enough races the simple model stays, even when a fit is possible`() {
        val runs = listOf(R.race(1, R.D0, 5000.0, 1200), R.race(2, R.D0.plusDays(30), 10000.0, 2500))
        val choice = RaceModelFitter.choose(runs, asOf, 180, 190)
        assertFalse(choice.enough)
        assertEquals(RacePredictor.Weighting.PLAIN, choice.model.weighting)
        assertFalse(choice.model.personal)
        assertEquals(RacePredictor.RIEGEL_EXPONENT, choice.model.exponent, 1e-9)
    }

    @Test
    fun `recency is only chosen after it wins walk-forward, and a personal exponent only after it wins too`() {
        // Three slow old 5 km races and three recent fast 10 km hard runs: for the first 10 km race the plain median sits
        // between them, while recency follows the recent runs. All later races are exactly predicted by either.
        val old = (0..2).map { i -> R.race(i + 1L, R.D0.plusDays(i * 10L), 5000.0, 1300) }
        val hard = (0..2).map { i -> R.run(11L + i, R.D0.plusDays(25L + i * 5), 10000.0, 2500, hr = 180.0, type = SessionType.STEADY) }
        val tenK = (0..5).map { i -> R.race(21L + i, R.D0.plusDays(40L + i * 30), 10000.0, 2500) }
        val choice = RaceModelFitter.choose(old + hard + tenK, asOf, 180, 190)

        assertTrue(choice.enough)
        assertEquals(RacePredictor.Weighting.RECENCY, choice.model.weighting)
        assertTrue(choice.recencyGainPct!! > 0.0)
        // The fitted exponent is 1,06 after clamping, so it cannot beat the fixed one and is not used.
        assertTrue(choice.personalEnough)
        assertFalse(choice.model.personal)
        assertEquals(RacePredictor.RIEGEL_EXPONENT, choice.model.exponent, 1e-9)
    }
}
