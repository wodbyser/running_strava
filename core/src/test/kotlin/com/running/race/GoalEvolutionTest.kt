package com.running.race

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GoalEvolutionTest {
    private val today = LocalDate.of(2026, 12, 12)
    private val from = today.minusDays(90)
    private val goal = RaceGoal(1, 10_000.0, LocalDate.of(2027, 3, 1), 2400, "Doel", today.minusDays(60))

    private fun logged(date: LocalDate, meters: Double, seconds: Double) =
        LoggedPrediction(date, meters, seconds, null, null, "race-v4", 4, null)

    private fun daily(count: Int, meters: Double = 10_000.0, first: Double = 2600.0, step: Double = 4.0) =
        (0 until count).map { i -> logged(today.minusDays((count - 1 - i).toLong()), meters, first - i * step) }

    private fun weekly(count: Int, first: Double = 2600.0, step: Double = 10.0) =
        (0 until count).map { i ->
            val monday = today.minusWeeks((count - 1 - i).toLong())
            WeekPrediction(monday, mapOf(10_000.0 to first - i * step))
        }

    private fun build(log: List<LoggedPrediction> = emptyList(), weekly: List<WeekPrediction> = emptyList(), cfg: RaceConfig = RaceConfig.DEFAULT) =
        RaceProgress.build(goal, log, weekly, today, from, cfg)

    @Test
    fun `enough frozen days that get faster give a clear FASTER`() {
        val e = build(log = daily(30))
        assertEquals(EvolutionVerdict.FASTER, e.verdict)
        assertEquals(EvolutionSource.FROZEN, e.source)
        assertTrue(e.clear)
        assertTrue(e.changePct!! < -3, e.changePct.toString())
        // Median of the last three points (2492, 2488, 2484), not the very last one.
        assertEquals(2488.0, e.lastSeconds!!, 1e-9)
        assertTrue(e.frozen.size == 30)
        assertEquals(goal.createdAt, e.goalSetOn)
    }

    @Test
    fun `a change smaller than the one percent limit is not called an improvement`() {
        val log = (0 until 20).map { i -> logged(today.minusDays((19 - i).toLong()), 10_000.0, 2600.0 + (if (i % 2 == 0) 1.0 else -1.0)) }
        val e = build(log = log)
        assertEquals(EvolutionVerdict.STABLE, e.verdict)
        assertFalse(e.clear)
    }

    @Test
    fun `without a frozen log the weekly walk forward series gives the direction`() {
        val e = build(weekly = weekly(8))
        assertEquals(EvolutionSource.WALK_FORWARD, e.source)
        assertEquals(EvolutionVerdict.FASTER, e.verdict)
        assertTrue(e.changePct!! < 0)
        assertTrue(e.weekly.size == 8)
    }

    @Test
    fun `frozen days win from the weekly series when there are enough of them`() {
        val e = build(log = daily(30), weekly = weekly(8, step = -10.0))
        assertEquals(EvolutionSource.FROZEN, e.source)
        assertEquals(EvolutionVerdict.FASTER, e.verdict)
    }

    @Test
    fun `too few points abstain without a change`() {
        val e = build(log = daily(3))
        assertEquals(EvolutionVerdict.TOO_SHORT, e.verdict)
        assertNull(e.changePct)
        assertNull(e.firstSeconds)
    }

    @Test
    fun `no points at all is NO_DATA`() {
        val e = build()
        assertEquals(EvolutionVerdict.NO_DATA, e.verdict)
        assertNull(e.source)
        assertFalse(e.hasLine || e.hasFrozen)
    }

    @Test
    fun `points outside the window or at another distance never count`() {
        val rows = listOf(
            logged(today.minusDays(120), 10_000.0, 2500.0),
            logged(today.minusDays(10), 5_000.0, 1200.0),
            logged(today.minusDays(5), 21_000.0, 6_000.0),
        )
        val e = build(log = rows)
        assertEquals(EvolutionVerdict.NO_DATA, e.verdict)
        assertTrue(e.frozen.isEmpty())
    }

    @Test
    fun `the goal pace is the same number as the goal time`() {
        assertEquals(240.0, goal.targetPaceSecondsPerKm!!, 1e-9)
        assertNull(goal.copy(targetSeconds = null).targetPaceSecondsPerKm)
    }

    @Test
    fun `fewer than six weekly points is too short`() {
        val e = build(weekly = weekly(5))
        assertEquals(EvolutionVerdict.TOO_SHORT, e.verdict)
        assertEquals(EvolutionSource.WALK_FORWARD, e.source)
    }
}
