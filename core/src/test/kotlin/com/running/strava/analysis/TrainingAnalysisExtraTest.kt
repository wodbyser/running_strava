package com.running.strava.analysis

import com.running.load.MorningAfterAnalysis
import com.running.load.MorningVerdict
import com.running.load.RecoverySeries
import com.running.plan.PlanDescription
import com.running.plan.PlannedForm
import com.running.plan.PlannedStep
import com.running.plan.PlannedSteps
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.strava.analysis.TrainingAssessment.IntensityVerdict
import com.running.strava.analysis.TrainingAssessment.PlanPaceVerdict
import com.running.strava.analysis.TrainingAssessment.RatingTone
import com.running.strava.domain.Activity
import com.running.strava.domain.GoldenLaps
import com.running.strava.domain.Lap
import com.running.strava.domain.SessionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZonedDateTime

/** The plan comparison, the EF comparison and the next-morning analysis that sit next to the existing training verdict. */
class TrainingAnalysisExtraTest {

    private val start = ZonedDateTime.parse("2026-09-01T08:00:00Z")
    private val date: LocalDate = ActivityTime.localDate(activity(emptyList()))

    private fun activity(
        laps: List<Lap>,
        hr: Double? = 150.0,
        trainer: Boolean = false,
        startDate: ZonedDateTime = start,
        elevationPerKm: Double = 0.0,
        id: Long = 1,
    ): Activity {
        val distance = laps.sumOf { it.distance.toDouble() }
        val seconds = laps.sumOf { it.movingTime }
        val withHr = laps.filter { it.averageHeartrate != null }
        val avgHr = if (withHr.isEmpty()) null else withHr.sumOf { it.averageHeartrate!!.toDouble() * it.movingTime } / withHr.sumOf { it.movingTime }
        return Activity(
            id = id, name = "testrun", distance = distance.toFloat(), movingTime = seconds, elapsedTime = seconds,
            totalElevationGain = (distance / 1000.0 * elevationPerKm).toFloat(), type = "Run", sportType = "Run", startDate = startDate,
            timezone = "(GMT+01:00) Europe/Brussels", averageSpeed = (distance / seconds).toFloat(), maxSpeed = 0f,
            averageHeartrate = (avgHr ?: hr)?.toFloat(), maxHeartrate = withHr.maxOfOrNull { it.maxHeartrate ?: 0f } ?: hr?.plus(20)?.toFloat(),
            averageCadence = 84f, averageWatts = null, maxWatts = null, weightedAverageWatts = null, kilojoules = null,
            deviceWatts = null, description = null, calories = null, sufferScore = null, hasHeartrate = avgHr != null || hr != null,
            elevHigh = null, elevLow = null, gearId = null, startLatlng = null, endLatlng = null, isTrainer = trainer,
            isCommute = false, isManual = false, isFlagged = false, workoutType = null, originalStartDate = null,
            laps = null, splits = null, bestEfforts = null,
        )
    }

    private fun assessed(
        laps: List<Lap>,
        plan: PlannedSession? = null,
        efSamples: List<EfficiencyComparison.RunEf> = emptyList(),
        hr: Double? = 150.0,
    ): TrainingAssessment.Result {
        val a = activity(laps, hr = hr)
        return TrainingAssessment.assess(
            a, laps, listOf(a), emptyList(),
            extra = TrainingAssessment.ExtraContext(plan = plan, efSamples = efSamples),
        )
    }

    @Test
    fun `a tempo run is compared with the planned target pace and type`() {
        val plan = PlannedSession(1, date, PlannedKind.TEMPO, 8.0, "5 km tempo", targetPaceSecondsPerKm = 260.0)
        val r = assessed(GoldenLaps.tempo, plan)
        val p = r.plan!!
        assertEquals(SessionType.TEMPO, p.actualType)
        assertEquals(PlannedKind.TEMPO, p.plannedKind)
        assertEquals(true, p.kindMatches)
        assertEquals(260.0, p.targetPaceSecondsPerKm!!, 0.01)
        // The tempo block is 5 km at 270 s/km, so 10 s/km slower than the target.
        assertEquals(270.0, p.judgedPaceSecondsPerKm!!, 0.5)
        assertEquals(10.0, p.paceDeltaSeconds!!, 0.5)
        assertEquals(PlanPaceVerdict.SLIGHTLY_OFF, p.paceVerdict)
        assertEquals(RatingTone.ATTENTION, p.paceTone)
    }

    @Test
    fun `without a target pace the plan still compares type and distance`() {
        val plan = PlannedSession(1, date, PlannedKind.INTERVAL, 8.0, "6 x 800 m")
        val r = assessed(GoldenLaps.tempo, plan)
        val p = r.plan!!
        assertEquals(false, p.kindMatches)
        assertEquals(PlanPaceVerdict.NO_TARGET, p.paceVerdict)
        assertEquals(RatingTone.UNKNOWN, p.paceTone)
        assertEquals(0.0, p.distanceDeltaPct!!, 0.01)

        val easy = PlannedSession(2, date, PlannedKind.EASY, 12.0, null)
        val e = assessed(GoldenLaps.tempo, easy).plan!!
        assertEquals(false, e.kindMatches)
        assertEquals(-33.3, e.distanceDeltaPct!!, 0.2)
    }

    @Test
    fun `a higher heart rate than comparable runs makes the session heavier`() {
        val ref = activity(GoldenLaps.tempo, id = 9)
        val samples = (1..3).map {
            EfficiencyComparison.RunEf(
                activityId = 100L + it,
                date = date.minusDays(it.toLong()),
                sessionType = SessionType.TEMPO,
                distanceMeters = ref.distance.toDouble(),
                movingSeconds = ref.movingTime,
                avgHr = 150.0,
                elevationPerKm = 0.0,
                isTrainer = false,
                eligible = true,
            )
        }
        val plan = PlannedSession(1, date, PlannedKind.TEMPO, ref.distance / 1000.0, null, targetPaceSecondsPerKm = 270.0)
        val p = assessed(GoldenLaps.tempo, plan, samples).plan!!
        assertTrue(p.comparableRuns >= 3)
        assertTrue(p.hrDeltaBpm!! > TrainingAssessment.PLAN_HR_DIFF_BPM)
        assertEquals(IntensityVerdict.HEAVIER, p.intensity)
    }

    @Test
    fun `efficiency is compared with similar runs and stays honest about too few matches`() {
        val ref = EfficiencyComparison.RunEf(
            1, date, SessionType.TEMPO, 8000.0, 2160, 165.0, 0.0, false, true,
        )
        val samples = listOf(
            EfficiencyComparison.RunEf(2, date.minusDays(4), SessionType.TEMPO, 8000.0, 2300, 165.0, 0.0, false, true),
            EfficiencyComparison.RunEf(3, date.minusDays(9), SessionType.TEMPO, 8100.0, 2280, 168.0, 0.0, false, true),
            EfficiencyComparison.RunEf(4, date.minusDays(16), SessionType.TEMPO, 7900.0, 2270, 170.0, 0.0, false, true),
            // Too far in heart rate: this run is not comparable.
            EfficiencyComparison.RunEf(5, date.minusDays(20), SessionType.TEMPO, 8000.0, 2000, 190.0, 0.0, false, true),
            // Other session type: never used.
            EfficiencyComparison.RunEf(6, date.minusDays(5), SessionType.INTERVAL, 8000.0, 2100, 165.0, 0.0, false, true),
        )
        val result = EfficiencyComparison.analyze(ref, samples)!!
        assertEquals(3, result.matches)
        assertNotNull(result.medianEf)
        assertTrue(result.changePct!! > 0)
        assertEquals(RatingTone.GOOD, result.tone)

        val tooFew = EfficiencyComparison.analyze(ref, samples.filterIndexed { i, _ -> i != 2 })!!
        assertEquals(2, tooFew.matches)
        assertEquals(RatingTone.UNKNOWN, tooFew.tone)
        assertEquals(EfficiencyComparison.Reason.NOT_ENOUGH_MATCHES, tooFew.reason)

        val other = ref.copy(sessionType = SessionType.STEADY)
        assertNull(EfficiencyComparison.analyze(other, samples)?.medianEf)
    }

    @Test
    fun `a planned pace band counts a run inside the band as on plan`() {
        val plan = PlannedSession(
            1, date, PlannedKind.TEMPO, 8.0, null,
            paceFastSecondsPerKm = 265.0, paceSlowSecondsPerKm = 275.0,
        )
        val p = assessed(GoldenLaps.tempo, plan).plan!!
        assertTrue(p.hasPaceBand)
        assertEquals(270.0, p.targetPaceSecondsPerKm!!, 0.01)
        assertEquals(0.0, p.paceDeltaSeconds!!, 0.01)
        assertEquals(PlanPaceVerdict.ON_PLAN, p.paceVerdict)
        assertEquals(RatingTone.GOOD, p.paceTone)
        assertTrue(p.plannedStructure!!.contains("4:25–4:35/km"), "the plan is shown as the band the owner filled in")
    }

    @Test
    fun `a pace outside the band is measured from the nearest bound`() {
        val plan = PlannedSession(
            1, date, PlannedKind.TEMPO, 8.0, null,
            paceFastSecondsPerKm = 240.0, paceSlowSecondsPerKm = 255.0,
        )
        val p = assessed(GoldenLaps.tempo, plan).plan!!
        // The tempo block ran 270 s/km, 15 s/km slower than the slow bound of the band.
        assertEquals(15.0, p.paceDeltaSeconds!!, 0.5)
        assertEquals(PlanPaceVerdict.OFF, p.paceVerdict)
        assertEquals(RatingTone.BAD, p.paceTone)
    }

    @Test
    fun `a planned interval step is compared rep by rep with its own pace band`() {
        val plan = PlannedSession(
            1, date, PlannedKind.INTERVAL, null, "6 x 800",
            form = PlannedForm.INTERVAL_SHORT,
            steps = listOf(PlannedStep(6, 800.0, 215.0, 235.0, 90)),
        )
        val p = assessed(GoldenLaps.sixBy800NoHr, plan, hr = null).plan!!
        assertEquals(SessionType.INTERVAL, p.actualType)
        assertEquals(4.8, p.plannedDistanceKm!!, 0.01)
        assertTrue(p.distanceFromReps)
        assertTrue(p.plannedStructure!!.startsWith("korte intervallen"))
        assertTrue(p.plannedStructure!!.contains("6 × 800 m aan 3:35–3:55/km, pauze 90 s"), p.plannedStructure)
        val reps = p.reps!!
        assertEquals(6, reps.plannedReps)
        assertEquals(6, reps.actualReps)
        assertEquals(true, reps.repCountMatches)
        assertEquals(6, reps.rows.size)
        assertEquals(6, reps.compared)
        assertEquals(6, reps.withinBand)
        assertEquals(90.0, reps.actualRecoverySeconds!!, 2.0)
        assertEquals(0.0, reps.recoveryDeltaSeconds!!, 2.0)
        assertEquals(PlanPaceVerdict.ON_PLAN, p.paceVerdict)
    }

    @Test
    fun `a pyramid is planned as steps and every rung is judged against its own band`() {
        // GoldenLaps.pyramid runs 400 @ 3:45, 800 @ 3:55, 1200 @ 4:05, 800 @ 3:55, 400 @ 3:45.
        val steps = listOf(
            PlannedStep(1, 400.0, 220.0, 230.0), PlannedStep(1, 800.0, 230.0, 240.0), PlannedStep(1, 1200.0, 240.0, 250.0),
            PlannedStep(1, 800.0, 230.0, 240.0), PlannedStep(1, 400.0, 220.0, 230.0),
        )
        val p = assessed(GoldenLaps.pyramid, PlannedSession(1, date, PlannedKind.INTERVAL, null, null, steps = steps)).plan!!
        val reps = p.reps!!
        assertEquals(5, reps.plannedReps)
        assertEquals(5, reps.rows.size)
        assertEquals(5, reps.rows.count { it.actualMeters != null })
        assertEquals(5, reps.withinBand)
        assertEquals(PlanPaceVerdict.ON_PLAN, p.paceVerdict)

        // The same pyramid with a slower rung than planned: the 1200 m band is 20 s/km faster than what was run.
        val tight = steps.mapIndexed { i, st -> if (i == 2) st.copy(paceFastSecondsPerKm = 215.0, paceSlowSecondsPerKm = 225.0) else st }
        val off = assessed(GoldenLaps.pyramid, PlannedSession(1, date, PlannedKind.INTERVAL, null, null, steps = tight)).plan!!
        val row = off.reps!!.rows[2]
        assertEquals(false, row.within)
        assertTrue(row.deltaSeconds!! > 15, "slower than the slow bound, so positive")
        assertEquals(4, off.reps!!.withinBand)
    }

    @Test
    fun `alternating 400 and 800 repeated four times unrolls into eight planned reps`() {
        val plan = PlannedSession(
            1, date, PlannedKind.INTERVAL, null, null, form = PlannedForm.INTERVAL_MIXED,
            steps = listOf(PlannedStep(1, 400.0, 220.0, 230.0, 60), PlannedStep(1, 800.0, 230.0, 240.0, 90)),
            blockRepeat = 4,
        )
        assertEquals(8, plan.plannedReps.size)
        assertEquals(listOf(400.0, 800.0, 400.0, 800.0, 400.0, 800.0, 400.0, 800.0), plan.plannedReps.map { it.meters })
        assertEquals(4.8, plan.plannedDistanceKm!!, 0.001)
        assertEquals(
            "afwisselende intervallen · 4 × (400 m aan 3:40–3:50/km, pauze 60 s + 800 m aan 3:50–4:00/km, pauze 90 s)",
            PlanDescription.full(plan),
        )
        val rows = (1..4).flatMap { listOf(GoldenLaps.p(400.0, 225), GoldenLaps.L(200.0, 60), GoldenLaps.p(800.0, 235), GoldenLaps.L(200.0, 90)) }
        val run = GoldenLaps.laps(GoldenLaps.p(1500.0, 345), *rows.toTypedArray(), GoldenLaps.p(1000.0, 355))
        val p = assessed(run, plan, hr = null).plan!!
        val reps = p.reps!!
        assertEquals(8, reps.plannedReps)
        assertEquals(8, reps.rows.size)
        assertEquals(8, reps.actualReps)
        assertEquals(8, reps.rows.count { it.actualMeters != null })
        assertEquals(8, reps.withinBand)
    }

    @Test
    fun `alternating moderate and fast 1 km steps match all six planned repetitions`() {
        // Real session of 23 Dec 2026: 1 km warm-up, 3x (1 km moderate + 1 km fast), walk break, 1 km cool-down.
        val run = GoldenLaps.laps(
            GoldenLaps.L(1000.0, 339, 134), GoldenLaps.L(1000.0, 274, 158),
            GoldenLaps.L(1000.0, 232, 183), GoldenLaps.L(1000.0, 273, 179),
            GoldenLaps.L(1000.0, 237, 191), GoldenLaps.L(1000.0, 281, 186),
            GoldenLaps.L(1000.0, 243, 180), GoldenLaps.L(152.54, 90, 145),
            GoldenLaps.L(1000.0, 371, 141), GoldenLaps.L(21.24, 6, 153),
        )
        val plan = PlannedSession(
            1, date, PlannedKind.INTERVAL, 8.0, "Aan- uit k's",
            form = PlannedForm.INTERVAL_MIXED,
            steps = listOf(
                PlannedStep(1, 1000.0, 265.0, 285.0),
                PlannedStep(1, 1000.0, 225.0, 245.0),
            ),
            blockRepeat = 3,
        )
        val r = assessed(run, plan)
        // The lap classifier itself is unchanged: the three fast laps are the reps, the moderate ones are floats/tempo.
        assertEquals(SessionType.INTERVAL, r.sessionType)
        assertEquals(3, r.interval!!.repCount)

        val p = r.plan!!
        val reps = p.reps!!
        assertEquals(6, reps.plannedReps)
        assertEquals(6, reps.actualReps)
        assertEquals(true, reps.repCountMatches)
        assertEquals(6, reps.rows.size)
        assertEquals(6, reps.rows.count { it.actualMeters != null })
        reps.rows.forEach { assertEquals(1000.0, it.actualMeters!!, 0.01) }
        assertEquals(6, reps.compared)
        assertEquals(6, reps.withinBand)
        assertEquals(0.0, reps.totalDeltaPct!!, 0.01)
        assertEquals(PlanPaceVerdict.ON_PLAN, p.paceVerdict)
        // Planned order is moderate, fast, moderate, fast, moderate, fast: every row got its own lap in order.
        assertTrue(reps.rows[0].actualPaceSecondsPerKm!! in 265.0..285.0)
        assertTrue(reps.rows[1].actualPaceSecondsPerKm!! in 225.0..245.0)
        assertTrue(reps.rows[2].actualPaceSecondsPerKm!! in 265.0..285.0)
        assertTrue(reps.rows[3].actualPaceSecondsPerKm!! in 225.0..245.0)
        assertTrue(reps.rows[4].actualPaceSecondsPerKm!! in 265.0..285.0)
        assertTrue(reps.rows[5].actualPaceSecondsPerKm!! in 225.0..245.0)
    }

    @Test
    fun `a single-band fast plan still ignores moderate float laps`() {
        val plan = PlannedSession(
            1, date, PlannedKind.INTERVAL, null, "8 x 400",
            form = PlannedForm.INTERVAL_SHORT,
            steps = listOf(PlannedStep(8, 400.0, 225.0, 235.0, 60)),
        )
        val p = assessed(GoldenLaps.floatsShortWarmup, plan, hr = null).plan!!
        val reps = p.reps!!
        assertEquals(8, reps.plannedReps)
        assertEquals(8, reps.actualReps)
        assertEquals(8, reps.rows.size)
        assertEquals(8, reps.rows.count { it.actualMeters != null })
        assertEquals(8, reps.withinBand)
        assertTrue(reps.rows.all { it.actualPaceSecondsPerKm!! <= 235.0 }, "floats must not be paired as reps")
        assertEquals(PlanPaceVerdict.ON_PLAN, p.paceVerdict)
    }

    @Test
    fun `the steps survive being stored as text`() {
        val steps = listOf(PlannedStep(6, 400.0, 230.0, 235.0, 90), PlannedStep(1, 1200.0, null, null, null))
        assertEquals("6,400,230,235,90;1,1200,,,", PlannedSteps.encode(steps))
        assertEquals(steps, PlannedSteps.decode(PlannedSteps.encode(steps)))
        assertEquals(emptyList<PlannedStep>(), PlannedSteps.decode(null))
    }

    @Test
    fun `without a planned structure the rep comparison stays empty`() {
        val plan = PlannedSession(1, date, PlannedKind.INTERVAL, 8.0, "6 x 800 m")
        val p = assessed(GoldenLaps.sixBy800NoHr, plan, hr = null).plan!!
        assertNull(p.reps)
    }

    @Test
    fun `a structured long run is described but not judged on block pace or repetitions`() {
        val plan = PlannedSession(
            1, date, PlannedKind.LONG, 18.0, null,
            form = PlannedForm.LONG_PROGRESSIVE,
            steps = listOf(
                PlannedStep(1, 6000.0),
                PlannedStep(1, 6000.0, 345.0),
                PlannedStep(1, 6000.0, 330.0),
            ),
        )
        val p = assessed(GoldenLaps.longRun, plan).plan!!

        assertEquals(true, p.kindMatches)
        assertNull(p.targetPaceSecondsPerKm)
        assertEquals(PlanPaceVerdict.NO_TARGET, p.paceVerdict)
        assertNull(p.reps)
        assertEquals("progressieve lange duurloop · 6 km + 6 km aan 5:45/km + 6 km aan 5:30/km", p.plannedStructure)
    }

    @Test
    fun `the morning after is judged against the norm before the training`() {
        val runDate = LocalDate.of(2026, 9, 1)
        val days = (1L..28L).map { runDate.minusDays(it) }
        fun series(value: Double) = days.associateWith { value }
        val normal = RecoverySeries(
            hrv = series(60.0),
            restingHr = series(50.0),
            sleepMinutes = series(480.0),
            bodyBatteryWake = series(60.0),
        ).let {
            it.copy(
                hrv = it.hrv + (runDate.plusDays(1) to 30.0),
                restingHr = it.restingHr + (runDate.plusDays(1) to 56.0),
                sleepMinutes = it.sleepMinutes + (runDate.plusDays(1) to 400.0),
                bodyBatteryWake = it.bodyBatteryWake + (runDate.plusDays(1) to 45.0),
            )
        }
        val after = MorningAfterAnalysis.after(normal, runDate, runDate.plusDays(2))
        assertEquals(4, after.judged)
        assertEquals(4, after.deviating)
        assertEquals(MorningVerdict.MULTIPLE, after.verdict)
        assertTrue(after.strong)

        val within = RecoverySeries(
            hrv = normal.hrv + (runDate.plusDays(1) to 61.0),
            restingHr = normal.restingHr + (runDate.plusDays(1) to 50.0),
            sleepMinutes = normal.sleepMinutes + (runDate.plusDays(1) to 480.0),
            bodyBatteryWake = normal.bodyBatteryWake + (runDate.plusDays(1) to 61.0),
        )
        assertEquals(MorningVerdict.WITHIN, MorningAfterAnalysis.after(within, runDate, runDate.plusDays(2)).verdict)

        assertEquals(
            MorningVerdict.UNKNOWN,
            MorningAfterAnalysis.after(normal, runDate, runDate).verdict,
        )
    }
}
