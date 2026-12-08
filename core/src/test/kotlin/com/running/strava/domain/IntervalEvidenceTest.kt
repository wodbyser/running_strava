package com.running.strava.domain

import java.time.ZonedDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Interval evidence (LapClassifier step 11): alternating fast and slow laps are not enough for INTERVAL.
 * The first laps are real data of the runner (Strava activities), with the runner's own baseline (typical run
 * 6:03/km, max HR 197) for the personal variant.
 */
class IntervalEvidenceTest {

    /** d metres, t seconds (moving = elapsed), average HR, max HR, cadence per foot (Strava). */
    private data class R(val d: Double, val t: Int, val hr: Int?, val maxHr: Int?, val cad: Float?)

    private fun laps(rows: List<R>): List<Lap> = rows.mapIndexed { i, r ->
        Lap(
            id = i.toLong(), name = null, elapsedTime = r.t, movingTime = r.t, startDate = ZonedDateTime.parse("2025-05-12T10:19:37Z"),
            startIndex = 0, endIndex = 0, distance = r.d.toFloat(), averageSpeed = (r.d / r.t).toFloat(), maxSpeed = 0f,
            averageHeartrate = r.hr?.toFloat(), maxHeartrate = r.maxHr?.toFloat(), averageCadence = r.cad, lapIndex = i + 1, split = 0,
        )
    }

    private val personal = PersonalBaseline(typicalRunSpeedMs = 1000.0 / 363, maxHr = 197)

    private fun activity(laps: List<Lap>, cadencePerFoot: Float = 80.5f, workoutType: Int? = 0) = Activity(
        id = 1, name = "test", distance = laps.sumOf { it.distance.toDouble() }.toFloat(), movingTime = laps.sumOf { it.movingTime },
        elapsedTime = laps.sumOf { it.elapsedTime }, totalElevationGain = 10f, type = "Run", sportType = "Run",
        startDate = ZonedDateTime.parse("2025-05-12T10:19:37Z"), timezone = "Europe/Brussels", averageSpeed = 2.5f, maxSpeed = 5f,
        averageHeartrate = 148f, maxHeartrate = 160f, averageCadence = cadencePerFoot, averageWatts = null, maxWatts = null,
        weightedAverageWatts = null, kilojoules = null, deviceWatts = null, description = null, calories = null, sufferScore = null,
        hasHeartrate = true, elevHigh = null, elevLow = null, gearId = null, startLatlng = null, endLatlng = null, isTrainer = false,
        isCommute = false, isManual = false, isFlagged = false, workoutType = workoutType, originalStartDate = null, laps = null,
        splits = null, bestEfforts = null,
    )

    private fun type(laps: List<Lap>, baseline: PersonalBaseline? = null, workoutType: Int? = 0) =
        SessionClassifier.classify(laps, workoutType, 10.0 / 4.4, activity(laps, workoutType = workoutType), baseline)

    /** "Project - W3 T1" (12 May 2025): 4.39 km at 6:37/km, avg HR 148, max HR 160: jogging blocks with 79-97 m walking breaks. */
    private val projectW3T1 = laps(
        listOf(
            R(783.0, 310, 134, 149, 84.2f), R(79.0, 52, 141, 150, 54.9f), R(1000.0, 374, 149, 158, 83.9f), R(97.0, 60, 150, 158, 57.2f),
            R(1000.0, 378, 152, 159, 82.7f), R(265.0, 101, 155, 158, 82.1f), R(94.0, 59, 150, 158, 55.2f), R(1000.0, 384, 154, 160, 82.3f),
            R(71.0, 27, 155, 157, 81.4f),
        ),
    )

    /** "Project - W1 T1": run/walk, 4 min jogging at 6:30-7:10 and 2 min walking, avg HR 144. */
    private val projectW1T1 = laps(
        listOf(R(177.0, 120, 78, 86, 55f)) + (0 until 6).flatMap {
            listOf(R(600.0, 245, 137 + it * 3, 151 + it * 3, 82f), R(190.0, 119, 139 + it, 155 + it, 56f))
        },
    )

    // Real intervals, for contrast.
    private val twoReps = GoldenLaps.laps(
        GoldenLaps.L(2000.0, 720, 130), GoldenLaps.L(1000.0, 240, 170), GoldenLaps.L(1000.0, 420, 140),
        GoldenLaps.L(1000.0, 240, 172), GoldenLaps.L(1000.0, 420, 140), GoldenLaps.L(1000.0, 400, 135),
    )

    private val shortReps = GoldenLaps.laps(
        GoldenLaps.L(2000.0, 720, 130),
        *(1..10).flatMap { listOf(GoldenLaps.L(200.0, 40, 165), GoldenLaps.L(200.0, 90, 150)) }.toTypedArray(),
        GoldenLaps.L(1000.0, 400, 135),
    )

    /** 6x 400 m at 3:50/km with a 200 m walk (cadence 55) after a jogged warm-up and before a jogged cool-down. */
    private val walkingRecoveryWithWarmup = laps(
        listOf(R(2000.0, 720, 130, 140, 84f)) +
            (1..6).flatMap { listOf(R(400.0, 92, 170 + it, 182 + it, 88f), R(200.0, 150, 155, 178, 55f)) } +
            listOf(R(1000.0, 400, 140, 150, 84f)),
    )

    /** The same session recorded without any running lap besides the reps: only a baseline can tell it from a walk/jog. */
    private val walkingRecoveryNoWarmup = laps(
        (1..6).flatMap { listOf(R(400.0, 92, 170 + it, 182 + it, 88f), R(200.0, 150, 155, 178, 55f)) },
    )

    @Test
    fun `project W3 T1 is not an interval session`() {
        assertEquals(SessionType.STEADY, type(projectW3T1))
        assertEquals(SessionType.STEADY, type(projectW3T1, personal))
        assertTrue(LapClassifier.classify(projectW3T1).none { it == LapKind.REP })
        assertTrue(LapClassifier.classify(projectW3T1, baseline = personal).none { it == LapKind.REP })
        assertTrue(LapClassifier.realReps(projectW3T1, 0).isEmpty())
    }

    @Test
    fun `project W3 T1 laps are all easy, not a tempo block either`() {
        assertTrue(LapClassifier.classify(projectW3T1).all { it == LapKind.EASY })
    }

    @Test
    fun `a run walk session is not an interval session`() {
        assertEquals(SessionType.STEADY, type(projectW1T1))
        assertEquals(SessionType.STEADY, type(projectW1T1, personal))
    }

    @Test
    fun `a strava workout label counts as the runners own evidence`() {
        assertEquals(SessionType.INTERVAL, type(projectW3T1, workoutType = 3))
    }

    @Test
    fun `two real reps and short reps stay intervals, with and without baseline`() {
        for (l in listOf(twoReps, shortReps, GoldenLaps.flatAutoLapIntervals, GoldenLaps.pyramid, GoldenLaps.floatsShortWarmup)) {
            assertEquals(SessionType.INTERVAL, SessionClassifier.classify(l, null), "structure only")
            assertEquals(SessionType.INTERVAL, SessionClassifier.classify(l, null, null, null, personal), "personal")
        }
    }

    @Test
    fun `hill reps with little speed contrast stay intervals through HR relative to max HR`() {
        assertEquals(SessionType.INTERVAL, SessionClassifier.classify(GoldenLaps.hillRepeats, null, null, null, personal))
    }

    @Test
    fun `intervals with walking recovery and a running warm-up stay intervals`() {
        assertEquals(SessionType.INTERVAL, type(walkingRecoveryWithWarmup))
        assertEquals(SessionType.INTERVAL, type(walkingRecoveryWithWarmup, personal))
        assertEquals(6, LapClassifier.realReps(walkingRecoveryWithWarmup, 0).size)
    }

    @Test
    fun `intervals with walking recovery and no other running lap need the personal baseline`() {
        assertEquals(SessionType.INTERVAL, type(walkingRecoveryNoWarmup, personal))
        assertEquals(SessionType.STEADY, type(walkingRecoveryNoWarmup), "no evidence beyond the structure: conservative")
    }

    @Test
    fun `reps slower than the runners usual run are no intervals even with a jog recovery`() {
        // Fast/slow alternation of 6:00 against 8:00, but 6:00 is the runner's normal easy pace and HR stays low.
        val easyAlternation = GoldenLaps.laps(
            GoldenLaps.L(1000.0, 480, 125), *(1..4).flatMap { listOf(GoldenLaps.L(800.0, 288, 140), GoldenLaps.L(300.0, 144, 130)) }.toTypedArray(),
            GoldenLaps.L(1000.0, 470, 125),
        )
        assertEquals(SessionType.INTERVAL, SessionClassifier.classify(easyAlternation, null), "structure alone cannot tell")
        assertNotEquals(SessionType.INTERVAL, SessionClassifier.classify(easyAlternation, null, null, null, personal))
    }

    @Test
    fun `an unusable baseline is ignored`() {
        assertFalse(PersonalBaseline(null, null).usable)
        assertEquals(SessionType.INTERVAL, SessionClassifier.classify(twoReps, null, null, null, PersonalBaseline(null, null)))
    }

    @Test
    fun `walk classification is untouched`() {
        val walkJog = GoldenLaps.laps(
            GoldenLaps.L(1000.0, 620, 110), GoldenLaps.L(1000.0, 610, 115), GoldenLaps.L(400.0, 150, 150), GoldenLaps.L(1000.0, 630, 112),
            GoldenLaps.L(1000.0, 640, 110), GoldenLaps.L(300.0, 120, 155), GoldenLaps.L(1000.0, 615, 114), GoldenLaps.L(1000.0, 625, 112),
        )
        assertEquals(SessionType.WALK, SessionClassifier.classify(walkJog, 0, 5.0, activity(walkJog, cadencePerFoot = 54f).copy(movingTime = 6000, distance = 6700f)))
    }
}
