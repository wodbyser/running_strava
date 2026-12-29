package com.running.plan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Structured build-ups: interval/tempo steps set a pace target, long-run blocks only describe the progression. */
class PlanStructureTest {

    private val longSteps = listOf(
        PlannedStep(1, 6000.0),
        PlannedStep(1, 6000.0, 285.0),
        PlannedStep(1, 6000.0, 275.0),
        PlannedStep(1, 5000.0, 255.0),
        PlannedStep(1, 1000.0),
    )

    @Test
    fun `long-run blocks describe the progression without becoming a whole-run pace target`() {
        val plan = PlannedSession(
            1, LocalDate.of(2027, 1, 2), PlannedKind.LONG, 24.0, "24 km progressieve lange loop",
            form = PlannedForm.LONG_PROGRESSIVE, steps = longSteps,
        )

        assertNull(plan.paceFast)
        assertNull(plan.paceSlow)
        assertFalse(plan.hasPaceBand)
        assertEquals(24.0, plan.plannedDistanceKm!!, 0.001)
        assertEquals(24.0, plan.repsMeters / 1000.0, 0.001)
        assertEquals(
            "progressieve lange duurloop · 6 km + 6 km aan 4:45/km + 6 km aan 4:35/km + 5 km aan 4:15/km + 1 km",
            PlanDescription.full(plan),
        )
        assertEquals(
            "6 km + 6 km aan 4:45/km + 6 km aan 4:35/km + 5 km aan 4:15/km + 1 km",
            PlanDescription.details(plan),
        )
    }

    @Test
    fun `interval and tempo steps still set the session pace band`() {
        val plan = PlannedSession(
            2, LocalDate.of(2027, 3, 1), PlannedKind.INTERVAL, 10.0, null,
            steps = listOf(
                PlannedStep(4, 800.0, 215.0, 215.0, 90),
                PlannedStep(7, 400.0, 205.0, 205.0, 60),
            ),
        )

        assertEquals(205.0, plan.paceFast!!, 0.001)
        assertEquals(215.0, plan.paceSlow!!, 0.001)
        assertTrue(plan.hasPaceBand)
    }

    @Test
    fun `long-run forms belong to a long run only`() {
        assertEquals(PlannedForm.LONG_PROGRESSIVE, PlannedForm.parse("LONG_PROGRESSIVE", PlannedKind.LONG))
        assertEquals(PlannedForm.LONG_BLOCKS, PlannedForm.parse("LONG_BLOCKS", PlannedKind.LONG))
        assertNull(PlannedForm.parse("LONG_PROGRESSIVE", PlannedKind.TEMPO))
        assertNull(PlannedForm.parse("TEMPO_BLOCKS", PlannedKind.LONG))
        assertEquals(listOf(PlannedForm.LONG_PROGRESSIVE, PlannedForm.LONG_BLOCKS), PlannedForm.of(PlannedKind.LONG))
        assertTrue(PlannedKind.LONG.supportsStructure)
        assertFalse(PlannedKind.LONG.stepsArePaceTarget)
        assertTrue(PlannedKind.TEMPO.stepsArePaceTarget)
        assertTrue(PlannedKind.INTERVAL.stepsArePaceTarget)
        assertFalse(PlannedKind.EASY.supportsStructure)
    }
}
