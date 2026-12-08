package com.running.strava.domain

import com.running.strava.domain.GoldenLaps.L

import java.time.ZonedDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WalkClassificationTest {

    /**
     * Strava activity for the classifier. Moving time and distance default to the sums of the laps; a test overrides
     * them when it needs activity-level values that differ from the laps. [cadencePerFoot] is Strava's per-foot value
     * (x2 = steps per minute for running types).
     */
    private fun activity(
        laps: List<Lap>,
        cadencePerFoot: Float? = 88f,
        movingTime: Int = laps.sumOf { it.movingTime },
        distance: Float = laps.sumOf { it.distance.toDouble() }.toFloat(),
        elevationPerKm: Double = 5.0,
        type: String = "Run",
    ) = Activity(
        id = 1, name = "test", distance = distance, movingTime = movingTime, elapsedTime = movingTime,
        totalElevationGain = (elevationPerKm * distance / 1000.0).toFloat(), type = type, sportType = type,
        startDate = ZonedDateTime.parse("2026-09-01T08:00:00Z"), timezone = "Europe/Brussels",
        averageSpeed = distance / movingTime, maxSpeed = 5f, averageHeartrate = 140f, maxHeartrate = 170f,
        averageCadence = cadencePerFoot, averageWatts = null, maxWatts = null, weightedAverageWatts = null,
        kilojoules = null, deviceWatts = null, description = null, calories = null, sufferScore = null,
        hasHeartrate = true, elevHigh = null, elevLow = null, gearId = null, startLatlng = null, endLatlng = null,
        isTrainer = false, isCommute = false, isManual = false, isFlagged = false, workoutType = 0,
        originalStartDate = null, laps = null, splits = null, bestEfforts = null,
    )

    private fun classify(laps: List<Lap>, activity: Activity?) =
        SessionClassifier.classify(laps, activity?.workoutType, activity?.let { it.totalElevationGain / (it.distance / 1000.0) }, activity)

    private fun laps(rows: List<L>): List<Lap> = GoldenLaps.laps(*rows.toTypedArray())

    /** Weekendje Frankrijk: rondes sum to elapsed time (10405 s), the activity has 7429 s moving time, 114 spm. */
    private val weekendje = laps(List(10) { L(1000.0, 946) } + L(645.8, 614))

    @Test
    fun `weekendje frankrijk is a walk at 11 38 per km activity moving pace`() {
        val a = activity(weekendje, cadencePerFoot = 57f, movingTime = 7429, distance = 10645.8f)
        assertEquals(SessionType.WALK, classify(weekendje, a))
    }

    @Test
    fun `the lap sum of elapsed time never decides a walk`() {
        // Laps are slow (elapsed), the activity is a fast run at 8:20 per km with a running cadence.
        val a = activity(weekendje, cadencePerFoot = 85f, movingTime = 5000, distance = 10000f)
        assertEquals(SessionType.STEADY, classify(weekendje, a))
    }

    @Test
    fun `a slow technical trail run with a running cadence is not a walk`() {
        val trail = laps(List(12) { L(1000.0, 600, 150) })
        val a = activity(trail, cadencePerFoot = 70f, elevationPerKm = 40.0)
        assertEquals(SessionType.STEADY, classify(trail, a))
    }

    @Test
    fun `a walk with short jogging moments is a walk`() {
        val walkJog = laps(listOf(L(1000.0, 620, 110), L(1000.0, 610, 115), L(400.0, 150, 150), L(1000.0, 630, 112),
            L(1000.0, 640, 110), L(300.0, 120, 155), L(1000.0, 615, 114), L(1000.0, 625, 112)))
        val a = activity(walkJog, cadencePerFoot = 54f)
        assertEquals(SessionType.WALK, classify(walkJog, a))
    }

    @Test
    fun `a slow walk without cadence is not classified as walk`() {
        val a = activity(weekendje, cadencePerFoot = null, movingTime = 7429, distance = 10645.8f)
        assertEquals(SessionType.STEADY, classify(weekendje, a))
    }

    @Test
    fun `zero cadence or zero moving time is unreliable and never a walk`() {
        assertEquals(SessionType.STEADY, classify(weekendje, activity(weekendje, cadencePerFoot = 0f, movingTime = 7429, distance = 10645.8f)))
        assertEquals(SessionType.STEADY, classify(weekendje, activity(weekendje, cadencePerFoot = 57f, movingTime = 0, distance = 10645.8f)))
        assertEquals(SessionType.STEADY, classify(weekendje, activity(weekendje, cadencePerFoot = 57f, movingTime = 7429, distance = 0f)))
    }

    @Test
    fun `without an activity the laps decide and no walk is inferred`() {
        assertEquals(SessionType.STEADY, classify(weekendje, null))
    }

    @Test
    fun `normal easy run stays steady`() {
        assertEquals(SessionType.STEADY, classify(GoldenLaps.easyRun, activity(GoldenLaps.easyRun, cadencePerFoot = 85f)))
    }

    @Test
    fun `two real interval reps are an interval session`() {
        val two = laps(listOf(L(2000.0, 720, 130), L(1000.0, 240, 170), L(1000.0, 420, 140), L(1000.0, 240, 172), L(1000.0, 420, 140), L(1000.0, 400, 135)))
        assertEquals(SessionType.INTERVAL, classify(two, activity(two, cadencePerFoot = 88f)))
    }

    @Test
    fun `five real interval reps are an interval session`() {
        val five = laps(listOf(L(2000.0, 720, 130)) + (1..5).flatMap { listOf(L(1000.0, 240, 170), L(400.0, 420, 140)) } + listOf(L(1000.0, 420, 135)))
        assertEquals(SessionType.INTERVAL, classify(five, activity(five, cadencePerFoot = 88f)))
    }

    @Test
    fun `strides in an easy run are strides`() {
        assertEquals(SessionType.STRIDES, classify(GoldenLaps.easyWithStrides, activity(GoldenLaps.easyWithStrides, cadencePerFoot = 88f)))
    }

    @Test
    fun `progressive long run is a tempo session`() {
        assertEquals(SessionType.TEMPO, classify(GoldenLaps.progression, activity(GoldenLaps.progression, cadencePerFoot = 88f)))
    }

    @Test
    fun `a race stays a race even when slow with a walking cadence`() {
        val a = activity(weekendje, cadencePerFoot = 57f, movingTime = 7429, distance = 10645.8f)
        assertEquals(SessionType.RACE, SessionClassifier.classify(weekendje, 1, null, a))
    }
}
