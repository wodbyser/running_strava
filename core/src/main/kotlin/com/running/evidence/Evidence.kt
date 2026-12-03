package com.running.evidence

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * The one vocabulary for "how sure is the app?". Every conclusion that compares observations uses this, so a page
 * cannot invent its own confidence language.
 *
 * The four classes come from the improvement plan (1.3). [NO_DIFFERENCE] means "the data do not show a meaningful
 * change", not "there is proven to be no change". Only an equivalence test ([Conclusion.equivalent]) may be used to
 * claim that something is back within the norm.
 */
enum class Evidence(val label: String, val short: String) {
    STRONG("Sterk bewijs", "sterk bewijs"),
    INDICATION("Indicatie", "indicatie"),
    NO_DIFFERENCE("Geen verschil", "geen verschil aangetoond"),
    INSUFFICIENT("Onvoldoende data", "onvoldoende data"),
}

/** Direction of a difference; the caller decides whether higher is better, worse or neither. */
enum class EffectDirection(val text: String) {
    HIGHER("hoger"),
    LOWER("lager"),
    ;
}

/** Effect size and the change in the unit of the metric. */
data class Effect(
    /** Hedges' g (Cohen's d with the small-sample correction); null when the spread is undefined. */
    val hedgesG: Double?,
    /** Relative change of the mean in percent; null when the first mean is 0. */
    val pctChange: Double?,
    val absoluteChange: Double?,
) {
    /** Rough Cohen label, only used in the method explanation, never as a verdict on its own. */
    fun sizeLabel(): String? = hedgesG?.let {
        when {
            abs(it) < 0.2 -> "verwaarloosbaar"
            abs(it) < 0.5 -> "klein"
            abs(it) < 0.8 -> "middelgroot"
            else -> "groot"
        }
    }
}

/**
 * Outcome of a comparison. [pValue] is the uncorrected two-sided Welch p-value. When several conclusions are shown
 * together, correct them with [EvidenceStats.holm] and set [pAdjusted].
 */
data class Conclusion(
    val evidence: Evidence,
    val direction: EffectDirection?,
    val effect: Effect,
    val pValue: Double?,
    val equivalenceP: Double?,
    val equivalent: Boolean,
    val nA: Int,
    val nB: Int,
    val meanA: Double?,
    val meanB: Double?,
    val margin: Double?,
    val pAdjusted: Double? = null,
    val reason: String? = null,
) {
    /** True when the app may say "back within the norm" (equivalence demonstrated, not merely "no proof"). */
    val withinNorm: Boolean get() = equivalent
}

data class Welch(val t: Double, val df: Double, val pValue: Double, val meanA: Double, val meanB: Double, val sdA: Double?, val sdB: Double?, val se: Double)

data class TTest(val t: Double, val df: Double, val pValue: Double, val mean: Double, val sd: Double?, val se: Double)

/**
 * Pure statistics for the evidence layer. No Spring, no page logic. Student t uses the regularized incomplete beta
 * function, so the p-values are the real t-distribution p-values, not a normal approximation.
 */
object EvidenceStats {
    private const val LN_SQRT_2PI = 0.918_938_533_204_672_74
    private val LANCZOS = doubleArrayOf(
        0.999_999_999_999_809_9,
        676.520_368_121_885_1,
        -1_259.139_216_722_402_8,
        771.323_428_777_653_1,
        -176.615_029_162_140_6,
        12.507_343_278_686_905,
        -0.138_571_095_265_720_12,
        9.984_369_578_019_572e-6,
        1.505_632_735_149_311_6e-7,
    )

    fun mean(v: List<Double>): Double? = if (v.isEmpty()) null else v.average()

    /** Sample variance (n - 1), null for fewer than 2 values. */
    fun variance(v: List<Double>): Double? {
        if (v.size < 2) return null
        val m = v.average()
        return v.sumOf { (it - m).pow(2) } / (v.size - 1)
    }

    fun sd(v: List<Double>): Double? = variance(v)?.let { sqrt(it) }

    /** Two-sided Welch t-test with Welch-Satterthwaite degrees of freedom. */
    fun welch(a: List<Double>, b: List<Double>): Welch? {
        if (a.size < 2 || b.size < 2) return null
        val meanA = a.average()
        val meanB = b.average()
        val varA = variance(a)!!
        val varB = variance(b)!!
        val se = sqrt(varA / a.size + varB / b.size)
        val diff = meanB - meanA
        if (se <= 1e-15) {
            val p = if (abs(diff) <= 1e-15) 1.0 else 0.0
            return Welch(if (diff == 0.0) 0.0 else sign(diff) * Double.MAX_VALUE, (a.size + b.size - 2).toDouble(), p, meanA, meanB, sqrt(varA), sqrt(varB), 0.0)
        }
        val t = diff / se
        val df = (varA / a.size + varB / b.size).pow(2) /
            ((varA / a.size).pow(2) / (a.size - 1) + (varB / b.size).pow(2) / (b.size - 1))
        return Welch(t, df, twoSidedP(t, df), meanA, meanB, sqrt(varA), sqrt(varB), se)
    }

    /** Two-sided one-sample t-test of the mean against 0. */
    fun oneSample(values: List<Double>): TTest? {
        if (values.size < 2) return null
        val m = values.average()
        val v = variance(values)!!
        val se = sqrt(v / values.size)
        if (se <= 1e-15) {
            val p = if (abs(m) <= 1e-15) 1.0 else 0.0
            return TTest(if (m == 0.0) 0.0 else sign(m) * Double.MAX_VALUE, (values.size - 1).toDouble(), p, m, sqrt(v), 0.0)
        }
        val t = m / se
        return TTest(t, (values.size - 1).toDouble(), twoSidedP(t, (values.size - 1).toDouble()), m, sqrt(v), se)
    }

    /** Hedges' g with the usual small-sample correction J = 1 - 3 / (4(nA + nB) - 9). */
    fun hedgesG(a: List<Double>, b: List<Double>): Double? {
        if (a.size < 2 || b.size < 2) return null
        val varA = variance(a)!!
        val varB = variance(b)!!
        val n = a.size + b.size
        val pooled = ((a.size - 1) * varA + (b.size - 1) * varB) / (n - 2)
        val diff = b.average() - a.average()
        if (pooled <= 1e-30) return if (abs(diff) <= 1e-15) 0.0 else sign(diff) * 10.0
        val d = diff / sqrt(pooled)
        val j = 1.0 - 3.0 / (4.0 * n - 9.0)
        return d * j
    }

    /** One-sample standardized effect (mean / SD); for z-scores this is the effect in own-norm SD. */
    fun standardizedMean(values: List<Double>): Double? {
        val sd = sd(values) ?: return null
        return if (sd <= 1e-15) if (values.average() == 0.0) 0.0 else sign(values.average()) * 10.0 else values.average() / sd
    }

    /**
     * TOST equivalence for two independent means: rejects both "the difference is at most -margin" and "at least
     * +margin". [margin] is in the unit of the values and must be positive.
     */
    fun tost(a: List<Double>, b: List<Double>, margin: Double): Double? {
        val w = welch(a, b) ?: return null
        if (margin <= 0 || w.df <= 0) return null
        if (w.se <= 1e-15) return if (abs(w.meanB - w.meanA) < margin) 0.0 else 1.0
        val diff = w.meanB - w.meanA
        val lower = 1.0 - studentTCdf((diff + margin) / w.se, w.df)
        val upper = studentTCdf((diff - margin) / w.se, w.df)
        return max(lower, upper).coerceIn(0.0, 1.0)
    }

    /** TOST equivalence of one sample against 0, [margin] in the unit of the values. */
    fun tostOneSample(values: List<Double>, margin: Double): Double? {
        val t = oneSample(values) ?: return null
        if (margin <= 0 || t.df <= 0) return null
        if (t.se <= 1e-15) return if (abs(t.mean) < margin) 0.0 else 1.0
        val lower = 1.0 - studentTCdf((t.mean + margin) / t.se, t.df)
        val upper = studentTCdf((t.mean - margin) / t.se, t.df)
        return max(lower, upper).coerceIn(0.0, 1.0)
    }

    /** Holm-Bonferroni adjusted p-values, in the input order. Controls the family-wise error rate. */
    fun holm(pValues: List<Double?>): List<Double?> {
        val present = pValues.indices.filter { pValues[it] != null }.sortedBy { pValues[it]!! }
        val adjusted = arrayOfNulls<Double>(pValues.size)
        var running = 0.0
        present.forEachIndexed { rank, i ->
            val value = min(1.0, (present.size - rank) * pValues[i]!!)
            running = max(running, value)
            adjusted[i] = running
        }
        return adjusted.toList()
    }

    /** Two-sided p-value of a t statistic. */
    fun twoSidedP(t: Double, df: Double): Double {
        if (df <= 0) return 1.0
        if (t.isNaN()) return 1.0
        if (t.isInfinite()) return 0.0
        val x = df / (df + t * t)
        return regularizedBeta(x, df / 2.0, 0.5).coerceIn(0.0, 1.0)
    }

    /** Student t cumulative distribution function. */
    fun studentTCdf(t: Double, df: Double): Double {
        if (df <= 0) return if (t < 0) 0.0 else 1.0
        if (t.isNaN()) return 0.5
        if (t.isInfinite()) return if (t < 0) 0.0 else 1.0
        val x = df / (df + t * t)
        val ib = regularizedBeta(x, df / 2.0, 0.5)
        return if (t >= 0) 1.0 - 0.5 * ib else 0.5 * ib
    }

    /** Regularized incomplete beta I_x(a, b), by the continued fraction of Lentz (Numerical Recipes). */
    fun regularizedBeta(x: Double, a: Double, b: Double): Double {
        if (x <= 0.0) return 0.0
        if (x >= 1.0) return 1.0
        val bt = exp(lnGamma(a + b) - lnGamma(a) - lnGamma(b) + a * ln(x) + b * ln(1.0 - x))
        return if (x < (a + 1.0) / (a + b + 2.0)) {
            bt * betacf(a, b, x) / a
        } else {
            1.0 - bt * betacf(b, a, 1.0 - x) / b
        }
    }

    private fun betacf(a: Double, b: Double, x: Double): Double {
        val maxIterations = 300
        val eps = 3e-12
        val fpMin = 1e-300
        val qab = a + b
        val qap = a + 1.0
        val qam = a - 1.0
        var c = 1.0
        var d = 1.0 - qab * x / qap
        if (abs(d) < fpMin) d = fpMin
        d = 1.0 / d
        var h = d
        for (m in 1..maxIterations) {
            val m2 = 2 * m
            var aa = m * (b - m) * x / ((qam + m2) * (a + m2))
            d = 1.0 + aa * d
            if (abs(d) < fpMin) d = fpMin
            c = 1.0 + aa / c
            if (abs(c) < fpMin) c = fpMin
            d = 1.0 / d
            h *= d * c
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2))
            d = 1.0 + aa * d
            if (abs(d) < fpMin) d = fpMin
            c = 1.0 + aa / c
            if (abs(c) < fpMin) c = fpMin
            d = 1.0 / d
            val del = d * c
            h *= del
            if (abs(del - 1.0) < eps) return h
        }
        return h
    }

    /** Lanczos approximation of ln Γ(x) for x > 0. */
    private fun lnGamma(x: Double): Double {
        if (x <= 0.0) return Double.NaN
        if (x < 0.5) return ln(Math.PI / kotlin.math.sin(Math.PI * x)) - lnGamma(1.0 - x)
        val z = x - 1.0
        var sum = LANCZOS[0]
        for (i in 1 until LANCZOS.size) sum += LANCZOS[i] / (z + i)
        val t = z + LANCZOS.size - 1.5
        return LN_SQRT_2PI + (z + 0.5) * ln(t) - t + ln(sum)
    }
}

/**
 * Turns the statistics into the four evidence classes. The practical thresholds are explicit inputs: a difference
 * that is statistically detectable but smaller than what the owner cares about is not "strong evidence".
 */
object Conclusions {
    const val ALPHA = 0.05
    /** Cohen's small effect; a difference below this is never called strong evidence. */
    const val MIN_EFFECT_G = 0.2
    /** Extra observations needed before a difference may be called strong evidence (below this: indication). */
    const val STRONG_MIN_PER_SIDE = 5

    /**
     * Compare two groups on a relative scale. [meaningfulPct] is the smallest change that matters, for example 3 % for
     * EF. [equivalenceMarginPct] is the mirror image: the band within which "no meaningful change" is claimed by an
     * equivalence test. An equivalence test never decides [Evidence]; it only sets [Conclusion.equivalent].
     */
    fun compare(
        a: List<Double>,
        b: List<Double>,
        minPerSide: Int,
        meaningfulPct: Double,
        equivalenceMarginPct: Double? = null,
        strongMinPerSide: Int = max(minPerSide, STRONG_MIN_PER_SIDE),
        alpha: Double = ALPHA,
    ): Conclusion {
        val meanA = EvidenceStats.mean(a)
        val meanB = EvidenceStats.mean(b)
        val w = EvidenceStats.welch(a, b)
        val g = EvidenceStats.hedgesG(a, b)
        val pct = if (meanA != null && meanB != null && abs(meanA) > 1e-15) (meanB - meanA) / abs(meanA) * 100.0 else null
        val effect = Effect(g, pct, if (meanA != null && meanB != null) meanB - meanA else null)
        if (a.size < minPerSide || b.size < minPerSide || w == null) {
            return Conclusion(
                Evidence.INSUFFICIENT, null, effect, w?.pValue, null, false, a.size, b.size, meanA, meanB, null,
                reason = "minstens $minPerSide per periode nodig (nu ${a.size} en ${b.size})",
            )
        }
        val direction = if (w.meanB == w.meanA) null else if (w.meanB > w.meanA) EffectDirection.HIGHER else EffectDirection.LOWER
        val significant = w.pValue < alpha
        val bigEnough = pct != null && abs(pct) >= meaningfulPct
        val strongEnough = a.size >= strongMinPerSide && b.size >= strongMinPerSide
        val evidence = when {
            significant && bigEnough && strongEnough && (g == null || abs(g) >= MIN_EFFECT_G) -> Evidence.STRONG
            significant && bigEnough -> Evidence.INDICATION
            bigEnough -> Evidence.INDICATION
            else -> Evidence.NO_DIFFERENCE
        }
        val margin = if (equivalenceMarginPct != null && meanA != null) abs(meanA) * equivalenceMarginPct / 100.0 else null
        val eqP = if (margin != null && margin > 0) EvidenceStats.tost(a, b, margin) else null
        return Conclusion(evidence, direction, effect, w.pValue, eqP, eqP != null && eqP < alpha, a.size, b.size, meanA, meanB, margin)
    }

    /**
     * Same, on an absolute scale (for example percentage points of decoupling or bpm). [meaningfulDelta] and
     * [equivalenceMargin] are in the unit of the values.
     */
    fun compareAbsolute(
        a: List<Double>,
        b: List<Double>,
        minPerSide: Int,
        meaningfulDelta: Double,
        equivalenceMargin: Double? = null,
        strongMinPerSide: Int = max(minPerSide, STRONG_MIN_PER_SIDE),
        alpha: Double = ALPHA,
    ): Conclusion {
        val meanA = EvidenceStats.mean(a)
        val meanB = EvidenceStats.mean(b)
        val w = EvidenceStats.welch(a, b)
        val g = EvidenceStats.hedgesG(a, b)
        val pct = if (meanA != null && meanB != null && abs(meanA) > 1e-15) (meanB - meanA) / abs(meanA) * 100.0 else null
        val diff = if (meanA != null && meanB != null) meanB - meanA else null
        val effect = Effect(g, pct, diff)
        if (a.size < minPerSide || b.size < minPerSide || w == null) {
            return Conclusion(
                Evidence.INSUFFICIENT, null, effect, w?.pValue, null, false, a.size, b.size, meanA, meanB, equivalenceMargin,
                reason = "minstens $minPerSide per periode nodig (nu ${a.size} en ${b.size})",
            )
        }
        val direction = if (diff == null || abs(diff) < 1e-15) null else if (diff > 0) EffectDirection.HIGHER else EffectDirection.LOWER
        val significant = w.pValue < alpha
        val bigEnough = diff != null && abs(diff) >= meaningfulDelta
        val strongEnough = a.size >= strongMinPerSide && b.size >= strongMinPerSide
        val evidence = when {
            significant && bigEnough && strongEnough && (g == null || abs(g) >= MIN_EFFECT_G) -> Evidence.STRONG
            significant && bigEnough -> Evidence.INDICATION
            bigEnough -> Evidence.INDICATION
            else -> Evidence.NO_DIFFERENCE
        }
        val eqP = if (equivalenceMargin != null && equivalenceMargin > 0) EvidenceStats.tost(a, b, equivalenceMargin) else null
        return Conclusion(evidence, direction, effect, w.pValue, eqP, eqP != null && eqP < alpha, a.size, b.size, meanA, meanB, equivalenceMargin)
    }

    /**
     * Conclusion for one group against 0 (own-norm z units, a change, a deviation). [meaningful] is in the unit of the
     * values. [equivalenceMargin] enables the affirmative "within norm" claim.
     */
    fun oneSample(
        values: List<Double>,
        minN: Int,
        meaningful: Double,
        equivalenceMargin: Double? = null,
        strongMinN: Int = max(minN, STRONG_MIN_PER_SIDE),
        alpha: Double = ALPHA,
    ): Conclusion {
        val mean = EvidenceStats.mean(values)
        val t = EvidenceStats.oneSample(values)
        val g = EvidenceStats.standardizedMean(values)
        val effect = Effect(g, null, mean)
        if (values.size < minN || t == null) {
            return Conclusion(
                Evidence.INSUFFICIENT, null, effect, t?.pValue, null, false, values.size, 0, mean, null, equivalenceMargin,
                reason = "minstens $minN nodig (nu ${values.size})",
            )
        }
        val direction = if (abs(t.mean) < 1e-15) null else if (t.mean > 0) EffectDirection.HIGHER else EffectDirection.LOWER
        val significant = t.pValue < alpha
        val bigEnough = abs(t.mean) >= meaningful
        val strongEnough = values.size >= strongMinN
        val evidence = when {
            significant && bigEnough && strongEnough && (g == null || abs(g) >= MIN_EFFECT_G) -> Evidence.STRONG
            significant && bigEnough -> Evidence.INDICATION
            bigEnough -> Evidence.INDICATION
            else -> Evidence.NO_DIFFERENCE
        }
        val eqP = if (equivalenceMargin != null && equivalenceMargin > 0) EvidenceStats.tostOneSample(values, equivalenceMargin) else null
        return Conclusion(evidence, direction, effect, t.pValue, eqP, eqP != null && eqP < alpha, values.size, 0, mean, null, equivalenceMargin)
    }

    /**
     * Conclusion for a monotone association (Spearman rho) with its permutation p-value. An association is only
     * strong with enough observations AND a coefficient beyond [strongRho] AND a p-value below alpha; a coefficient
     * beyond the bar without significance stays an indication. No correction here: the caller passes the corrected
     * p-value when the association belongs to a family.
     */
    fun correlation(
        rho: Double?,
        pValue: Double?,
        n: Int,
        minN: Int,
        strongRho: Double = 0.3,
        strongMinN: Int = max(minN, 15),
        alpha: Double = ALPHA,
    ): Conclusion {
        val effect = Effect(rho, null, rho)
        if (rho == null || pValue == null || n < minN) {
            return Conclusion(
                Evidence.INSUFFICIENT, null, effect, pValue, null, false, n, 0, null, null, null,
                reason = "minstens $minN nodig (nu $n)",
            )
        }
        val direction = if (abs(rho) < 1e-15) null else if (rho > 0) EffectDirection.HIGHER else EffectDirection.LOWER
        val significant = pValue < alpha
        val bigEnough = abs(rho) >= strongRho
        val evidence = when {
            significant && bigEnough && n >= strongMinN -> Evidence.STRONG
            significant || bigEnough -> Evidence.INDICATION
            else -> Evidence.NO_DIFFERENCE
        }
        return Conclusion(evidence, direction, effect, pValue, null, false, n, 0, null, null, null)
    }
}
