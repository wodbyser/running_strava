package com.running.evidence

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EvidenceStatsTest {

    @Test
    fun `student t cdf matches the published critical value`() {
        // Two-sided 5 % at df = 8 is t = 2.306; CDF(2.306) = 0.975.
        assertEquals(0.975, EvidenceStats.studentTCdf(2.306, 8.0), 5e-4)
        assertEquals(0.025, EvidenceStats.studentTCdf(-2.306, 8.0), 5e-4)
        assertEquals(0.5, EvidenceStats.studentTCdf(0.0, 8.0), 1e-12)
        assertEquals(0.05, EvidenceStats.twoSidedP(2.306, 8.0), 1e-3)
    }

    @Test
    fun `welch t-test uses the real t distribution, not z equals 2`() {
        // 1..5 against 2..6: mean 3 vs 4, variance 2.5, SE 1, t = +1, df = 8.
        val r = EvidenceStats.welch(listOf(1.0, 2.0, 3.0, 4.0, 5.0), listOf(2.0, 3.0, 4.0, 5.0, 6.0))!!
        assertEquals(1.0, r.t, 1e-12)
        assertEquals(8.0, r.df, 1e-12)
        assertEquals(0.3466, r.pValue, 1e-3)
        assertEquals(0.05, EvidenceStats.twoSidedP(2.306, 8.0), 1e-3)
        // A difference of exactly 2 standard errors is not significant at n = 5 per side (t = 2.0 < 2.306);
        // the old "z = 2" rule called it significant.
        val a = listOf(0.0, 0.1, -0.1, 0.1, -0.1)
        val b = a.map { it + 0.1265 }
        val wide = EvidenceStats.welch(a, b)!!
        assertEquals(2.0, wide.t, 1e-3)
        assertTrue(wide.pValue > 0.05, "p=${wide.pValue}")
    }

    @Test
    fun `hedges g has the right sign and a small-sample correction`() {
        val a = listOf(1.0, 2.0, 3.0, 4.0, 5.0)
        val b = listOf(2.0, 3.0, 4.0, 5.0, 6.0)
        val g = EvidenceStats.hedgesG(a, b)!!
        // d = 1 / sqrt(2.5) = 0.6325; J = 1 - 3/(4*10-9) = 0.9032 -> 0.5712
        assertEquals(0.5712, g, 1e-3)
        assertTrue(EvidenceStats.hedgesG(b, a)!! < 0)
        assertNull(EvidenceStats.hedgesG(listOf(1.0), b))
    }

    @Test
    fun `holm correction is monotone and controls the family`() {
        assertEquals(listOf(0.03, 0.06, 0.06), EvidenceStats.holm(listOf(0.01, 0.04, 0.03)))
        assertEquals(listOf(null, 0.5, null), EvidenceStats.holm(listOf(null, 0.5, null)))
    }

    @Test
    fun `tost says equivalent only when the whole interval is inside the margin`() {
        val a = listOf(0.0200, 0.0201, 0.0199, 0.0200, 0.0200, 0.0201, 0.0199, 0.0200)
        val b = a.map { it * 1.001 }
        assertTrue(EvidenceStats.tost(a, b, 0.0006)!! < 0.05)
        // A wider margin is easier to pass; a narrower one fails.
        assertTrue(EvidenceStats.tost(a, b, 0.00001)!! > 0.05)
        // No proof of a difference is not proof of equivalence.
        val noisy = listOf(0.017, 0.025, 0.019, 0.024, 0.020, 0.018, 0.026, 0.020)
        assertFalse(EvidenceStats.tost(a, noisy, 0.0006)!! < 0.05)
    }

    @Test
    fun `one sample t and one sample equivalence`() {
        val v = listOf(-0.1, 0.0, 0.1, -0.1, 0.0, 0.1, 0.0, 0.0)
        assertTrue(EvidenceStats.tostOneSample(v, 0.5)!! < 0.05)
        assertTrue(EvidenceStats.tostOneSample(v.map { it + 3.0 }, 0.5)!! > 0.05)
        assertEquals(3.0, EvidenceStats.oneSample(v.map { it + 3.0 })!!.mean, 1e-12)
    }
}

class ConclusionsTest {

    @Test
    fun `three against three is an indication, never strong evidence`() {
        val a = listOf(0.0200, 0.0201, 0.0199)
        val b = listOf(0.0204, 0.0205, 0.0203)
        val c = Conclusions.compare(a, b, minPerSide = 3, meaningfulPct = 2.0)
        assertEquals(Evidence.INDICATION, c.evidence)
        assertEquals(EffectDirection.HIGHER, c.direction)
        assertNotNull(c.effect.pctChange)
    }

    @Test
    fun `enough observations with a large difference is strong evidence`() {
        val a = listOf(0.0200, 0.0201, 0.0199, 0.0200, 0.0200)
        val b = listOf(0.0230, 0.0231, 0.0229, 0.0230, 0.0230)
        val c = Conclusions.compare(a, b, minPerSide = 5, meaningfulPct = 3.0)
        assertEquals(Evidence.STRONG, c.evidence)
        assertEquals(EffectDirection.HIGHER, c.direction)
        assertTrue(c.pValue!! < 0.05)
        assertTrue(c.effect.hedgesG!! > 0.2)
    }

    @Test
    fun `a small change is no difference, but it is not called equivalent without a test`() {
        val a = listOf(0.0200, 0.0201, 0.0199, 0.0200, 0.0200)
        val b = a.map { it * 1.005 }
        val c = Conclusions.compare(a, b, minPerSide = 5, meaningfulPct = 3.0)
        assertEquals(Evidence.NO_DIFFERENCE, c.evidence)
        // NO_DIFFERENCE is "not demonstrated"; equivalence is a separate, affirmative claim.
        assertFalse(c.equivalent)
    }

    @Test
    fun `too few observations is insufficient data whatever the numbers say`() {
        val c = Conclusions.compare(listOf(0.020), listOf(0.030), minPerSide = 3, meaningfulPct = 3.0)
        assertEquals(Evidence.INSUFFICIENT, c.evidence)
        assertNull(c.direction)
        assertTrue(c.reason!!.contains("minstens 3"))
    }

    @Test
    fun `absolute comparison flags an indication for a large but noisy change`() {
        val a = listOf(0.0, 4.0, 1.0, 5.0, 1.0)
        val b = listOf(3.0, 7.0, 4.0, 8.0, 4.0)
        val c = Conclusions.compareAbsolute(a, b, minPerSide = 5, meaningfulDelta = 1.0)
        assertEquals(Evidence.INDICATION, c.evidence)
        assertEquals(EffectDirection.HIGHER, c.direction)
    }

    @Test
    fun `a correlation is only strong with enough observations, a clear rho and a significant p`() {
        assertEquals(Evidence.STRONG, Conclusions.correlation(0.55, 0.01, 20, 8).evidence)
        // The same numbers with fewer observations stay an indication.
        assertEquals(Evidence.INDICATION, Conclusions.correlation(0.55, 0.01, 10, 8).evidence)
        // A clear coefficient that is not significant is an indication, never strong.
        assertEquals(Evidence.INDICATION, Conclusions.correlation(0.45, 0.12, 20, 8).evidence)
        // A significant but tiny association is an indication, not strong.
        assertEquals(Evidence.INDICATION, Conclusions.correlation(0.1, 0.01, 20, 8).evidence)
        assertEquals(Evidence.NO_DIFFERENCE, Conclusions.correlation(0.1, 0.4, 20, 8).evidence)
        assertEquals(Evidence.INSUFFICIENT, Conclusions.correlation(null, null, 5, 8).evidence)
    }

    @Test
    fun `one sample conclusion keeps the four classes apart`() {
        val small = listOf(-0.1, 0.0, 0.1, -0.1, 0.0, 0.1)
        assertEquals(Evidence.NO_DIFFERENCE, Conclusions.oneSample(small, 5, meaningful = 0.5).evidence)
        // An equivalence test never upgrades or downgrades the evidence class, it is a separate claim.
        val shifted = Conclusions.oneSample(small.map { it + 1.0 }, 5, meaningful = 0.5, equivalenceMargin = 0.5)
        assertFalse(shifted.equivalent)
        val clear = listOf(2.0, 2.1, 1.9, 2.0, 2.0, 2.1, 1.9, 2.0)
        assertEquals(Evidence.STRONG, Conclusions.oneSample(clear, 5, meaningful = 0.5).evidence)
        assertTrue(Conclusions.oneSample(small, 5, meaningful = 0.5, equivalenceMargin = 0.5).equivalent)
    }

    // ---------------------------------------------------------------- improvement plan 1.3: below the threshold

    /** The eight EF values the next tests reuse: mean 0.0200, sd ≈ 0.00017. */
    private val ef = listOf(0.0198, 0.0202, 0.0199, 0.0200, 0.0201, 0.0198, 0.0202, 0.0200)

    private fun ef(changePct: Double, values: List<Double> = ef) = values.map { it * (1 + changePct / 100) }

    @Test
    fun `a 2_9 percent change with too few observations is insufficient data`() {
        val c = Conclusions.compare(ef.take(4), ef(2.9).take(4), minPerSide = 5, meaningfulPct = 3.0)
        assertEquals(Evidence.INSUFFICIENT, c.evidence)
        assertTrue(c.reason!!.contains("minstens 5"))
        assertNull(c.direction)
    }

    @Test
    fun `a 2_9 percent change with enough observations is a small difference, not no difference`() {
        val c = Conclusions.compare(ef, ef(2.9), minPerSide = 5, meaningfulPct = 3.0, equivalenceMarginPct = 3.0)
        // The t-test does show the difference; it is simply smaller than what the app calls meaningful.
        assertEquals(Evidence.BELOW_THRESHOLD, c.evidence)
        assertEquals(EffectDirection.HIGHER, c.direction)
        assertTrue(c.pValue!! < 0.05)
        // With only eight values the equivalence test cannot confirm that the whole band is excluded.
        assertFalse(c.equivalent)
        assertEquals(3.0, c.meaningfulPct!!, 1e-12)
    }

    @Test
    fun `a 3_5 percent change with too few observations is still insufficient data`() {
        val c = Conclusions.compare(ef.take(4), ef(3.5).take(4), minPerSide = 5, meaningfulPct = 3.0)
        assertEquals(Evidence.INSUFFICIENT, c.evidence)
    }

    @Test
    fun `a practically relevant and supported difference is strong evidence`() {
        val c = Conclusions.compare(ef, ef(4.0), minPerSide = 5, meaningfulPct = 3.0, equivalenceMarginPct = 3.0)
        assertEquals(Evidence.STRONG, c.evidence)
        assertEquals(EffectDirection.HIGHER, c.direction)
        assertTrue(c.pValue!! < 0.05)
        assertTrue(c.effect.hedgesG!! >= Conclusions.MIN_EFFECT_G)
    }

    @Test
    fun `only a passing equivalence test may claim the difference stays inside the band`() {
        val wide = (0..11).map { ef[it % ef.size] }
        val c = Conclusions.compare(wide, wide.map { it * 1.005 }, minPerSide = 5, meaningfulPct = 3.0, equivalenceMarginPct = 3.0)
        assertEquals(Evidence.NO_DIFFERENCE, c.evidence)
        assertTrue(c.equivalent, "the band is excluded on both sides")
        // The same small change without the equivalence test is "not demonstrated", never "proven equal".
        val plain = Conclusions.compare(wide, wide.map { it * 1.005 }, minPerSide = 5, meaningfulPct = 3.0)
        assertEquals(Evidence.NO_DIFFERENCE, plain.evidence)
        assertFalse(plain.equivalent)
    }

    @Test
    fun `missing observations give an insufficient-data conclusion instead of a number`() {
        assertEquals(Evidence.INSUFFICIENT, Conclusions.compare(emptyList(), ef, 5, 3.0).evidence)
        assertEquals(Evidence.INSUFFICIENT, Conclusions.oneSample(emptyList(), 5, meaningful = 0.5).evidence)
        assertEquals(
            Evidence.INSUFFICIENT,
            Conclusions.fromInterval(1, 2.9, 0.4, true, minN = 5, meaningful = 3.0).evidence,
        )
        assertNull(Conclusions.oneSample(emptyList(), 5, meaningful = 0.5).direction)
    }

    @Test
    fun `the fatigue grouping uses the same rule for a 2_9 percent difference`() {
        // What FatigueAdjusted passes to the evidence layer: 70 steady runs, mean +2.9 %, sd 4 %.
        val rnd = java.util.Random(7)
        val values = (0 until 70).map { 2.9 + rnd.nextGaussian() * 4.0 }
        val c = Conclusions.oneSample(values, minN = 30, meaningful = 3.0, equivalenceMargin = 3.0)
        assertEquals(Evidence.BELOW_THRESHOLD, c.evidence)
        assertTrue(c.pValue!! < Conclusions.ALPHA)
        // The interval reaches across 3 %, so a meaningful difference cannot be ruled out either.
        assertFalse(c.equivalent)
    }

    @Test
    fun `the load-response case keeps its estimate and its uncertainty apart`() {
        // /load/response, 3 Dec 2026: +2.9 % with a bootstrap interval of +2.1 to +4.5 % and n = 70. The point
        // estimate is under the 3 % threshold, but the interval reaches across it, so the app may not claim the
        // difference is meaningless either.
        val c = Conclusions.fromInterval(
            n = 70, estimate = 2.9, pValue = 0.001, intervalExcludesZero = true,
            minN = 5, meaningful = 3.0, effectSize = 0.6, equivalenceP = 0.4,
        )
        assertEquals(Evidence.BELOW_THRESHOLD, c.evidence)
        assertEquals(EffectDirection.HIGHER, c.direction)
        assertEquals(3.0, c.meaningful!!, 1e-12)
        assertEquals(true, EvidenceText.intervalCrossesThreshold(2.1, 4.5, 3.0))
        assertEquals(false, EvidenceText.intervalCrossesThreshold(0.5, 2.4, 3.0))
        assertNull(EvidenceText.intervalCrossesThreshold(null, 2.4, 3.0))
        // The wording says all three things: measurable, under the threshold, and not proven to stay inside the band.
        val text = EvidenceText.meaning(Evidence.BELOW_THRESHOLD, "3 %")
        assertTrue(text.contains("meetbaar"))
        assertTrue(text.contains("3 %"))
        assertTrue(text.contains("niet uit"))
    }
}
