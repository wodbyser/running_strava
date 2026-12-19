package com.running.strava.analysis.performance

import com.running.evidence.Conclusions
import com.running.evidence.Evidence
import com.running.strava.analysis.EfVerdict
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

class EfHolmTest {

    private fun trend(
        status: EfVerdict.Status,
        evidence: Evidence,
        p: Double?,
        changePct: Double? = 4.0,
        effectG: Double? = 1.0,
        stratum: Stratum = Stratum.ZONE_1_2,
        windowDays: Int = 90,
    ) = EfTrend(
        stratum = stratum,
        windowDays = windowDays,
        nA = 10,
        nB = 10,
        pooledA = 0.020,
        pooledB = 0.021,
        medianEfA = 0.020,
        medianEfB = 0.021,
        medianSpeedA = 3.0,
        medianSpeedB = 3.15,
        medianHrA = 150.0,
        medianHrB = 150.0,
        tempA = null,
        tempB = null,
        medianElevA = 2.0,
        medianElevB = 2.0,
        changePct = changePct,
        status = status,
        tempCapped = false,
        evidence = evidence,
        effectG = effectG,
        pValue = p,
    )

    @Test
    fun `a family correction downgrades a raw significant strong trend and keeps its estimate`() {
        val raw = listOf(
            trend(EfVerdict.Status.IMPROVED, Evidence.STRONG, 0.01, changePct = 4.2, effectG = 1.1),
            trend(EfVerdict.Status.DECLINED, Evidence.STRONG, 0.03, changePct = -3.5, effectG = -0.8, stratum = Stratum.ZONE_3),
            trend(EfVerdict.Status.BELOW_THRESHOLD, Evidence.BELOW_THRESHOLD, 0.04, changePct = 2.1, effectG = 0.5, stratum = Stratum.ZONE_4_PLUS),
        )
        val corrected = EfIndex.correct(raw)

        // Holm over [0.01, 0.03, 0.04] gives [0.03, 0.06, 0.06]: only the first survives.
        assertEquals(0.03, corrected[0].pAdjusted!!, 1e-12)
        assertEquals(EfVerdict.Status.IMPROVED, corrected[0].status)
        assertEquals(Evidence.STRONG, corrected[0].evidence)
        assertEquals(4.2, corrected[0].changePct!!, 1e-12)
        assertEquals(1.1, corrected[0].effectG!!, 1e-12)

        assertEquals(0.06, corrected[1].pAdjusted!!, 1e-12)
        assertEquals(EfVerdict.Status.UNCERTAIN, corrected[1].status)
        assertEquals(Evidence.INDICATION, corrected[1].evidence)
        // Direction, point estimate and effect size are not erased by the lower confidence class.
        assertEquals(-3.5, corrected[1].changePct!!, 1e-12)
        assertEquals(-0.8, corrected[1].effectG!!, 1e-12)
        assertEquals(0.03, corrected[1].pValue!!, 1e-12)

        assertEquals(0.06, corrected[2].pAdjusted!!, 1e-12)
        assertEquals(EfVerdict.Status.STABLE, corrected[2].status)
        assertEquals(Evidence.NO_DIFFERENCE, corrected[2].evidence)
        assertEquals(2.1, corrected[2].changePct!!, 1e-12)
        assertEquals(0.5, corrected[2].effectG!!, 1e-12)
    }

    @Test
    fun `a single test in the family keeps its verdict unchanged`() {
        val single = trend(EfVerdict.Status.IMPROVED, Evidence.STRONG, 0.03, changePct = 3.8, effectG = 0.9)
        val corrected = EfIndex.correct(listOf(single))
        assertEquals(EfVerdict.Status.IMPROVED, corrected.single().status)
        assertEquals(Evidence.STRONG, corrected.single().evidence)
        assertEquals(0.03, corrected.single().pAdjusted!!, 1e-12)
        assertEquals(single.changePct, corrected.single().changePct)
        assertEquals(single.effectG, corrected.single().effectG)
    }

    @Test
    fun `an existing improved trend with one testable trend keeps the same verdict`() {
        val today = LocalDate.of(2026, 10, 30)
        fun efRun(ef: Double, date: LocalDate) = EfRun(1, date, ef * 140 * 1800, 1800.0, 140.0, ef, null, null, 2.0)
        val low = listOf(0.0200, 0.0201, 0.0199, 0.0200, 0.0200)
        val high = listOf(0.0230, 0.0231, 0.0229, 0.0230, 0.0230)
        val runs = low.mapIndexed { i, ef -> efRun(ef, today.minusDays(100L + i)) to Stratum.ZONE_3 } +
            high.mapIndexed { i, ef -> efRun(ef, today.minusDays(5L + i)) to Stratum.ZONE_3 }
        val raw = EfIndex.trend(runs, Stratum.ZONE_3, today, 90)
        assertEquals(EfVerdict.Status.IMPROVED, raw.status)
        val corrected = EfIndex.correct(listOf(raw)).single()
        assertEquals(raw.status, corrected.status)
        assertEquals(raw.evidence, corrected.evidence)
        assertEquals(raw.changePct, corrected.changePct)
        assertEquals(raw.effectG, corrected.effectG)
        assertEquals(raw.pValue, corrected.pAdjusted)
    }

    @Test
    fun `a trend without a p value stays insufficient and gets no adjusted p`() {
        val raw = trend(EfVerdict.Status.INSUFFICIENT_DATA, Evidence.INSUFFICIENT, null, changePct = null, effectG = null)
        val corrected = EfIndex.correct(listOf(raw)).single()
        assertEquals(EfVerdict.Status.INSUFFICIENT_DATA, corrected.status)
        assertEquals(Evidence.INSUFFICIENT, corrected.evidence)
        assertNull(corrected.pAdjusted)
    }

    @Test
    fun `temperature capped verdict stays capped and corrections never upgrade a class`() {
        val capped = trend(EfVerdict.Status.UNCERTAIN, Evidence.INDICATION, 0.01).copy(tempCapped = true, equivalent = false)
        val corrected = EfIndex.correct(listOf(capped)).single()
        assertEquals(EfVerdict.Status.UNCERTAIN, corrected.status)
        assertEquals(Evidence.INDICATION, corrected.evidence)

        assertEquals(Evidence.STRONG, Conclusions.afterHolm(Evidence.STRONG, 0.01, 0.02))
        assertEquals(Evidence.INDICATION, Conclusions.afterHolm(Evidence.STRONG, 0.03, 0.06))
        assertEquals(Evidence.NO_DIFFERENCE, Conclusions.afterHolm(Evidence.BELOW_THRESHOLD, 0.03, 0.06))
        assertEquals(Evidence.INDICATION, Conclusions.afterHolm(Evidence.INDICATION, 0.01, 0.06))
    }
}
