package com.running.strava.analysis.performance

import com.running.strava.analysis.performance.RepComparison.Status
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RepComparisonTest {
    private fun rep(number: Int, speed: Double, hr: Double? = 170.0) =
        RepComparison.Rep(number, 1000.0, (1000.0 / speed).toInt(), speed, 1000.0 / speed, hr)

    private fun run(id: Long, type: String?, count: Int, speed: (Int) -> Double = { 4.0 }) =
        RepComparison.Run(id, type, (1..count).map { rep(it, speed(it)) })

    @Test
    fun `runs with the same rep size are compared rep by rep, with the fastest first`() {
        val result = RepComparison.compare(
            listOf(
                run(1, "1000 m", 3) { if (it == 1) 4.0 else if (it == 3) 4.1 else 3.9 },
                run(2, "1000 m", 3) { if (it == 1) 4.2 else 4.0 },
                run(3, "1000 m", 2) { 3.8 },
            ),
        )
        val g = result.groups.single()
        assertEquals("1000 m", g.type)
        assertEquals(listOf(1L, 2L, 3L), g.runs)
        assertEquals(3, g.repCount)

        // Rep 1: run 2 is fastest, clearly outside the 1 % noise band.
        assertEquals(Status.WINNER, g.rows[0].status)
        assertEquals(setOf(2L), g.rows[0].winners)
        assertTrue(g.rows[0].cells.values.first().paceSecondsPerKm > 0)
        // Rep 3 exists only for runs 1 and 2 (still two, so they are compared).
        assertEquals(setOf(1L, 2L), g.rows[2].cells.keys)
        assertEquals(Status.WINNER, g.rows[2].status)
        assertEquals(setOf(1L), g.rows[2].winners)
        assertTrue(result.skipped.isEmpty())
    }

    @Test
    fun `a single remaining run on a later rep has no winner`() {
        val result = RepComparison.compare(
            listOf(
                run(1, "1000 m", 3) { 4.0 },
                run(2, "1000 m", 2) { 4.0 },
            ),
        )
        val rows = result.groups.single().rows
        assertEquals(Status.NO_DIFFERENCE, rows[0].status)
        assertEquals(emptySet<Long>(), rows[0].winners)
        assertEquals(Status.TOO_FEW, rows[2].status)
        assertEquals(setOf(1L), rows[2].cells.keys)
        assertEquals(emptySet<Long>(), rows[2].winners)
    }

    @Test
    fun `differences within one percent count as shared`() {
        val result = RepComparison.compare(
            listOf(
                run(1, "1000 m", 2) { if (it == 1) 4.0 else 4.0 },
                run(2, "1000 m", 2) { if (it == 1) 4.03 else 3.9 },
                run(3, "1000 m", 2) { if (it == 1) 3.8 else 3.8 },
            ),
        )
        val rows = result.groups.single().rows
        // 4.0 vs 4.03: 0.75 % at the first rep, both within the 1 % noise band of the best; run 3 is too slow.
        assertEquals(Status.SHARED, rows[0].status)
        assertEquals(setOf(1L, 2L), rows[0].winners)
        // On the second rep run 1 is alone within the noise.
        assertEquals(Status.WINNER, rows[1].status)
        assertEquals(setOf(1L), rows[1].winners)
    }

    @Test
    fun `different rep sizes, mixed structures and single reps are skipped`() {
        val result = RepComparison.compare(
            listOf(
                run(1, "1000 m", 2),
                run(2, "400 m", 4),
                run(3, null, 3),
                run(4, "1000 m", 1),
                run(5, "1000 m", 2),
            ),
        )
        val g = result.groups.single()
        assertEquals("1000 m", g.type)
        assertEquals(listOf(1L, 5L), g.runs)
        assertTrue(result.skipped.containsAll(listOf(2L, 3L, 4L)))
        assertNull(result.groups.firstOrNull { it.type == "400 m" })
    }

    @Test
    fun `groups are ordered by size and losers cannot be marked as winners`() {
        val result = RepComparison.compare(
            listOf(
                run(1, "400 m", 2),
                run(2, "400 m", 2),
                run(3, "400 m", 2),
                run(4, "1000 m", 2),
                run(5, "1000 m", 2),
            ),
        )
        assertEquals(listOf("400 m", "1000 m"), result.groups.map { it.type })
        assertTrue(result.groups[0].rows.all { it.status == Status.NO_DIFFERENCE && it.winners.isEmpty() })
    }
}
