package com.running.analysis

import com.running.evidence.EffectDirection
import com.running.evidence.Evidence
import com.running.patterns.Comparability
import com.running.patterns.PatternFinding
import com.running.patterns.PatternKey
import com.running.patterns.PatternReport
import com.running.patterns.PatternUnit
import com.running.patterns.PatternWindow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class PatternPageTest {
    private val today = LocalDate.of(2026, 12, 10)
    private val earlier = PatternWindow(90, today.minusDays(179), today.minusDays(90))
    private val recent = PatternWindow(90, today.minusDays(89), today)

    private fun finding(
        key: PatternKey = PatternKey.EFFICIENCY,
        evidence: Evidence = Evidence.STRONG,
        comparability: Comparability = Comparability.COMPARABLE,
        direction: EffectDirection? = EffectDirection.HIGHER,
        changePct: Double? = 4.2,
        changeAbs: Double? = 0.126,
        detected: Boolean = true,
        reason: String? = null,
    ) = PatternFinding(
        key = key, evidence = evidence, comparability = comparability,
        comparableOn = if (comparability == Comparability.COMPARABLE) listOf("hartslag", "afstand", "terrein") else emptyList(),
        direction = direction,
        unit = PatternUnit.PERCENT, changePct = changePct, changeAbs = changeAbs, meanA = 3.0, meanB = 3.126,
        nA = 6, nB = 6, pValue = 0.001, pAdjusted = 0.006, detected = detected,
        windowA = earlier, windowB = recent, reason = reason,
    )

    private fun page(f: PatternFinding) = PatternPageBuilder.build(
        PatternReport("patterns-v1", today, 90, 12, listOf(f), emptyList(), correctedOver = 6),
    )

    @Test
    fun `a strong efficiency gain reads as a favourable change with its comparability`() {
        val p = page(finding())
        val card = p.cards.single()
        assertEquals("Sterk bewijs", card.evidence)
        assertEquals(Tone.GOOD, card.tone)
        assertTrue(card.conclusion.contains("4.2"), card.conclusion)
        assertTrue(card.conclusion.contains("sneller"), card.conclusion)
        assertTrue(card.conclusion.startsWith("Je "), card.conclusion)
        assertTrue(card.comparability!!.contains("hartslag"), card.comparability)
        assertTrue(card.periods.contains("Ervoor"), card.periods)
        assertTrue(p.headline.contains("één duidelijke verandering"), p.headline)
    }

    @Test
    fun `a non comparable pair gets no verdict and says why`() {
        val f = finding(
            evidence = Evidence.INSUFFICIENT, comparability = Comparability.NOT_COMPARABLE,
            direction = null, changePct = null, changeAbs = null, detected = false,
            reason = "de afstand verschilt te veel tussen de periodes",
        )
        val p = page(f)
        val card = p.cards.single()
        assertEquals("Geen oordeel", card.evidence)
        assertEquals(Tone.NONE, card.tone)
        assertEquals("Geen oordeel: de afstand verschilt te veel tussen de periodes.", card.conclusion)
        // Without a comparison the card already gives the reason; the comparability line is not repeated.
        assertEquals(null, card.comparability)
        assertFalse(card.triggered)
        assertEquals(1, p.notJudged)
    }

    @Test
    fun `an indication is labelled as such and not as strong evidence`() {
        val p = page(finding(evidence = Evidence.INDICATION))
        val card = p.cards.single()
        assertEquals("Indicatie", card.evidence)
        assertEquals(Tone.UNCERTAIN, card.tone)
        assertTrue(card.conclusion.startsWith("Indicatie: "), card.conclusion)
    }

    @Test
    fun `an empty history says there is not enough data instead of no difference`() {
        val empty = finding(
            evidence = Evidence.INSUFFICIENT, comparability = Comparability.INSUFFICIENT,
            direction = null, changePct = null, changeAbs = null, detected = false,
            reason = "minstens 5 vergelijkbare rustige runs per periode nodig (nu 0 en 0)",
        )
        val p = PatternPageBuilder.build(
            PatternReport("patterns-v1", today, 90, 0, List(6) { empty }, emptyList(), correctedOver = 6),
        )
        assertTrue(p.headline.startsWith("Nog te weinig vergelijkbare trainingen"), p.headline)
        assertEquals(6, p.notJudged)
        assertEquals(0, p.neutral)
    }
}
