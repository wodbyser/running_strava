package com.running.strava.analysis

import com.running.strava.domain.Activity
import java.time.ZonedDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ActivitySurfaceTest {
    private fun activity(type: String, sportType: String?) = Activity(
        id = 1, name = "run", distance = 10000f, movingTime = 3000, elapsedTime = 3000, totalElevationGain = 0f,
        type = type, sportType = sportType, startDate = ZonedDateTime.parse("2026-10-30T10:00:00Z"), timezone = "Europe/Brussels",
        averageSpeed = 3.3f, maxSpeed = 5f, averageHeartrate = 150f, maxHeartrate = 170f, averageCadence = 84f,
        averageWatts = null, maxWatts = null, weightedAverageWatts = null, kilojoules = null, deviceWatts = null,
        description = null, calories = null, sufferScore = null, hasHeartrate = true, elevHigh = null, elevLow = null,
        gearId = null, startLatlng = null, endLatlng = null, isTrainer = false, isCommute = false, isManual = false,
        isFlagged = false, workoutType = 0, originalStartDate = null, laps = null, splits = null, bestEfforts = null,
    )

    @Test
    fun `sport type TrailRun is a trail even though type stays Run`() {
        val a = activity("Run", "TrailRun")
        assertEquals("TrailRun", ActivitySurface.stravaType(a))
        assertTrue(ActivitySurface.isTrail(a))
    }

    @Test
    fun `a missing or blank sport type falls back to type`() {
        assertEquals("Run", ActivitySurface.stravaType(activity("Run", null)))
        assertEquals("Run", ActivitySurface.stravaType(activity("Run", " ")))
        assertFalse(ActivitySurface.isTrail(activity("Run", null)))
        assertTrue(ActivitySurface.isTrail(activity("TrailRun", null)))
    }
}
