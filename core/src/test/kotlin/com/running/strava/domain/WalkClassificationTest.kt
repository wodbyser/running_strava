package com.running.strava.domain

import com.running.strava.domain.GoldenLaps.L
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WalkClassificationTest {

    @Test
    fun `walk with jogging slower than 9 min per km is not a run session`() {
        val laps = GoldenLaps.laps(
            L(1000.0, 700), L(1000.0, 700), L(1000.0, 700), L(1000.0, 700), L(1000.0, 700),
            L(1000.0, 700), L(1000.0, 700), L(1000.0, 700), L(1000.0, 700), L(1000.0, 700),
            L(647.0, 450),
        )
        assertEquals(SessionType.WALK, SessionClassifier.classify(laps, null, 10.0))
    }

    @Test
    fun `run at 9 min per km or faster keeps the run classification`() {
        assertEquals(SessionType.STEADY, SessionClassifier.classify(GoldenLaps.easyRun, null))
    }
}
