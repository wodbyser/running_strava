package com.running.analysis

import com.running.explain.DeviationKind
import com.running.explain.DeviationMeasurement
import com.running.explain.DeviationReport
import com.running.explain.DeviationUnit
import com.running.explain.Explanation
import com.running.explain.ExplanationClass
import com.running.explain.Factor
import com.running.explain.RunExplanation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class DeviationPageTest {
    private val day = LocalDate.of(2026, 12, 5)

    private fun measurement(kind: DeviationKind = DeviationKind.PACE, text: String = "24,9 % trager dan je gebruikelijke tempo.") =
        DeviationMeasurement(
            kind = kind, unit = DeviationUnit.PERCENT, value = 2.4, reference = 3.2, changePct = -24.9,
            text = text, comparables = 8,
        )

    private fun run(
        id: Long = 1,
        confirmed: List<Explanation> = emptyList(),
        possible: List<Explanation> = emptyList(),
        undetermined: List<Explanation> = emptyList(),
        deviations: List<DeviationMeasurement> = listOf(measurement()),
        judged: Boolean = true,
    ) = RunExplanation(
        version = "deviation-v1",
        activityId = id,
        date = day,
        name = "Run $id",
        deviating = deviations.isNotEmpty(),
        judged = judged,
        headline = if (deviations.isEmpty()) "Geen sterke afwijking van je gebruikelijke trainingen." else "Deze training wijkt af: onverwacht trager tempo.",
        scope = "Vergeleken met 10 eerdere trainingen uit je eigen historiek (maximaal 180 dagen terug).",
        deviations = deviations,
        confirmed = confirmed,
        possible = possible,
        undetermined = undetermined,
        baselineFrom = day.minusDays(90),
        baselineTill = day.minusDays(1),
        comparableRuns = 10,
    )

    private fun report(vararg runs: RunExplanation, inWindow: Int = 12, normal: Int = 10) = DeviationReport(
        version = "deviation-v1", today = day, windowDays = 90,
        runsInWindow = inWindow, deviatingRuns = runs.size,
        withConfirmed = runs.count { it.confirmed.isNotEmpty() },
        possibleOnly = runs.count { it.confirmed.isEmpty() && it.possible.isNotEmpty() },
        unexplained = runs.count { it.confirmed.isEmpty() && it.possible.isEmpty() },
        runs = runs.toList(), notJudged = mapOf("geen seconde-data" to 1), normalRuns = normal,
    )

    @Test
    fun `a run with only a possible explanation gets the possible badge and its counts`() {
        val p = DeviationPageBuilder.build(
            report(
                run(possible = listOf(Explanation(ExplanationClass.POSSIBLE, Factor.TERRAIN, "Hoogtemeters."))),
                run(2, possible = listOf(Explanation(ExplanationClass.POSSIBLE, Factor.LOAD, "Belasting.")))
                    .copy(confirmed = listOf(Explanation(ExplanationClass.CONFIRMED, Factor.SURFACE, "Ondergrond."))),
            ),
        )

        val first = p.rows.first()
        assertEquals("mogelijk", first.badge)
        assertEquals(Tone.UNCERTAIN, first.tone)
        assertEquals("1 mogelijk", first.counts)
        assertTrue(p.headline.contains("1 met een vastgestelde verklaring"), p.headline)
        assertEquals("geen seconde-data" to 1, p.notJudged.single().reason to p.notJudged.single().count)
    }

    @Test
    fun `a page without deviating runs says so instead of inventing a problem`() {
        val p = DeviationPageBuilder.build(report())

        assertEquals(0, p.deviating)
        assertTrue(p.headline.startsWith("Geen sterk afwijkende training"), p.headline)
        assertTrue(p.rows.isEmpty())
    }

    @Test
    fun `the why block keeps the three buckets apart and uses the plain factor labels`() {
        val why = DeviationPageBuilder.why(
            run(
                possible = listOf(Explanation(ExplanationClass.POSSIBLE, Factor.TERRAIN, "Hoogtemeters en terrein.")),
                undetermined = listOf(Explanation(ExplanationClass.UNDETERMINED, Factor.TEMPERATURE, "Geen temperatuurmeting.")),
            ),
        )

        assertTrue(why.judged)
        assertTrue(why.deviating)
        assertEquals(listOf("Onverwacht trager tempo"), why.deviations.map { it.factor })
        assertTrue(why.confirmed.isEmpty())
        assertEquals("Hoogtemeters en terrein", why.possible.single().factor)
        assertEquals("Temperatuur", why.undetermined.single().factor)
    }
}
