package com.running.explain

import com.running.garmin.recovery.DeviationBand
import com.running.load.ClassRecovery
import com.running.load.ClassResponse
import com.running.load.MetricResponse
import com.running.load.MorningAfter
import com.running.load.MorningMetric
import com.running.load.MorningStat
import com.running.load.MorningVerdict
import com.running.load.RecoveryTime
import com.running.load.ResponseMetric
import com.running.load.SessionClass
import com.running.load.Verdict
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.domain.SessionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Improvement plan 2.7 follow-up: acute training load as a possible explanation for deviating recovery values. */
class RecoveryLoadTest {
    private val friday = LocalDate.of(2026, 12, 11) // Kerstloop Brugge

    private fun metric(
        metric: ResponseMetric,
        diff: Double,
        band: DeviationBand = DeviationBand.DEVIATING,
        value: Double? = null,
        median: Double? = null,
    ): MorningMetric {
        val base = median ?: when (metric) {
            ResponseMetric.HRV -> 65.0
            ResponseMetric.RESTING_HR -> 47.0
            ResponseMetric.SLEEP -> 470.0
            ResponseMetric.BODY_BATTERY -> 70.0
        }
        val v = value ?: (base + diff)
        return MorningMetric(metric, v, base, diff, if (band == DeviationBand.STRONG) -3.0 else -1.8, band)
    }

    private fun hrvLower(strong: Boolean = false) =
        metric(ResponseMetric.HRV, -8.0, if (strong) DeviationBand.STRONG else DeviationBand.DEVIATING)
    private fun batteryLower(strong: Boolean = false) =
        metric(ResponseMetric.BODY_BATTERY, -12.0, if (strong) DeviationBand.STRONG else DeviationBand.DEVIATING)
    private fun withinMetric() = metric(ResponseMetric.SLEEP, 2.0, DeviationBand.WITHIN)

    private fun morning(
        runDate: LocalDate,
        morningDate: LocalDate = runDate.plusDays(1),
        metrics: List<MorningMetric>,
        measuredAt: LocalDateTime? = morningDate.atTime(7, 0),
    ): MorningAfter {
        val judged = metrics.filter { it.band != null }.size
        val deviating = metrics.count { it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG }
        val strong = metrics.any { it.band == DeviationBand.STRONG }
        val verdict = when {
            judged == 0 -> MorningVerdict.UNKNOWN
            deviating >= 2 || strong -> MorningVerdict.MULTIPLE
            deviating == 1 && judged >= 2 -> MorningVerdict.SINGLE
            deviating == 0 && judged >= 2 -> MorningVerdict.WITHIN
            else -> MorningVerdict.UNKNOWN
        }
        return MorningAfter(runDate, morningDate, metrics, judged, deviating, strong, verdict, measuredAt)
    }

    private fun run(
        id: Long,
        date: LocalDate,
        name: String = "run $id",
        sessionType: SessionType = SessionType.STEADY,
        distance: Double = 10_000.0,
        movingSeconds: Int = 2400,
        avgHr: Double? = 145.0,
        ef: Double? = null,
        speed: Double = 3.0,
    ): DeviationRun {
        val steady = ef != null
        return DeviationRun(
            activityId = id,
            date = date,
            name = name,
            sessionType = sessionType,
            surface = SurfaceClass.ROAD,
            distanceMeters = distance,
            movingSeconds = movingSeconds,
            elevationPerKm = 2.0,
            terrain = TerrainClass.FLAT,
            avgHr = avgHr,
            tempC = 10.0,
            hasStream = true,
            hasHr = avgHr != null,
            hasGrade = true,
            steadyEf = ef,
            steadyEfGap = ef,
            steadyHr = if (steady) avgHr else null,
            steadySpeed = if (steady) speed else null,
            steadySeconds = if (steady) distance / speed else null,
            gapSpeed = if (steady) speed else null,
            evennessPct = null,
            eligible = true,
        )
    }

    private fun load(
        id: Long,
        date: LocalDate,
        name: String = "training $id",
        cls: SessionClass = SessionClass.EASY,
        isRun: Boolean = true,
        movingSeconds: Int = 1800,
        distance: Double = 5000.0,
        startedAt: LocalDateTime? = null,
        avgHr: Double? = 150.0,
        trimp: Double? = 50.0,
        hard: Boolean = false,
    ) = DeviationLoad(
        activityId = id,
        date = date,
        name = name,
        cls = cls,
        isRun = isRun,
        movingSeconds = movingSeconds,
        distanceMeters = distance,
        startedAt = startedAt,
        sport = if (isRun) "Run" else "Other",
        avgHr = avgHr,
        trimp = trimp,
        hard = hard,
    )

    private fun context(
        loads: List<DeviationLoad>,
        mornings: List<MorningAfter>,
        history: List<ClassResponse> = emptyList(),
        times: List<ClassRecovery> = emptyList(),
    ) = DeviationContext(
        loadKnown = true,
        recoveryKnown = true,
        recoveryAfter = mornings,
        acuteLoad = loads,
        recoveryHistory = history,
        recoveryTimes = times,
    )

    private fun explain(target: DeviationRun, runs: List<DeviationRun>, context: DeviationContext) =
        DeviationDetector.explain(target, runs, context)

    private fun baselineEfRuns(): List<DeviationRun> =
        (0 until 5).map { i ->
            run(i + 1L, friday.minusDays(7L * (i + 1)), ef = 0.048)
        }

    @Test
    fun `scenario 1 - an intensive 5 km race with lower HRV the next morning is a possible acute load explanation`() {
        val target = run(
            99, friday, "Kerstloop Brugge", SessionType.RACE,
            distance = 5010.0, movingSeconds = 1139, avgHr = 182.0,
        )
        val race = load(
            99, friday, "Kerstloop Brugge", SessionClass.RACE,
            movingSeconds = 1139, distance = 5010.0, startedAt = friday.atTime(19, 0),
            avgHr = 182.0, trimp = 185.0, hard = true,
        )
        val after = morning(friday, metrics = listOf(hrvLower(), batteryLower()))
        val e = explain(target, listOf(target), context(listOf(race), listOf(after)))

        assertEquals(listOf(DeviationKind.RECOVERY), e.deviations.map { it.kind })
        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertEquals(ExplanationClass.POSSIBLE, line.kind)
        assertTrue(line.text.contains("wedstrijd"), line.text)
        assertTrue(line.text.contains("Kerstloop Brugge"), line.text)
        assertTrue(line.text.contains("5,0 km"), line.text)
        assertTrue(line.text.contains("18:59"), line.text)
        assertTrue(line.text.contains("3:47/km"), line.text)
        assertTrue(line.text.contains("182 bpm"), line.text)
        assertTrue(line.text.contains("acute herstelreactie"), line.text)
        assertTrue(e.confirmed.isEmpty())
        assertTrue(line.runs.contains(99L))
        assertTrue(e.deviations.single().text.contains("Body Battery is een samengestelde Garmin-score"))
    }

    @Test
    fun `scenario 2 - an intensive interval session with a lower Body Battery is a possible explanation`() {
        val day = LocalDate.of(2026, 12, 8)
        val target = run(30, day, "6 x 1000 m", SessionType.INTERVAL, distance = 8000.0, movingSeconds = 3000, avgHr = 172.0)
        val interval = load(
            30, day, "6 x 1000 m", SessionClass.INTERVAL,
            movingSeconds = 3000, distance = 8000.0, startedAt = day.atTime(18, 30),
            avgHr = 172.0, trimp = 160.0, hard = true,
        )
        val after = morning(day, metrics = listOf(batteryLower(strong = true)))
        val e = explain(target, listOf(target), context(listOf(interval), listOf(after)))

        assertTrue(e.deviating)
        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("intervaltraining"), line.text)
        assertTrue(line.text.contains("Body Battery bij opstaan lager dan je norm"), line.text)
        assertTrue(line.text.contains("acute herstelreactie"), line.text)
    }

    @Test
    fun `scenario 3 - a long easy run with deviating recovery values is explained by duration load`() {
        val day = LocalDate.of(2026, 12, 5)
        val target = run(31, day, "Lange duurloop", SessionType.STEADY, distance = 18_000.0, movingSeconds = 7200, avgHr = 135.0)
        val longRun = load(
            31, day, "Lange duurloop", SessionClass.LONG,
            movingSeconds = 7200, distance = 18_000.0, startedAt = day.atTime(9, 0),
            avgHr = 135.0, trimp = 95.0, hard = false,
        )
        val after = morning(day, metrics = listOf(hrvLower(), batteryLower()))
        val e = explain(target, listOf(target), context(listOf(longRun), listOf(after)))

        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("Lange duurloop"), line.text)
        assertTrue(line.text.contains("18,0 km"), line.text)
        assertTrue(line.text.contains("2:00:00"), line.text)
        assertTrue(line.text.contains("duur van de inspanning"), line.text)
        assertTrue(e.confirmed.isEmpty())
    }

    @Test
    fun `scenario 4 - a short easy run without a recovery deviation is not flagged`() {
        val day = LocalDate.of(2026, 12, 9)
        val target = run(32, day, "Rustige run", distance = 3000.0, movingSeconds = 1200, avgHr = 130.0)
        val easy = load(
            32, day, "Rustige run", SessionClass.EASY,
            movingSeconds = 1200, distance = 3000.0, startedAt = day.atTime(8, 0),
            avgHr = 130.0, trimp = 20.0, hard = false,
        )
        val after = morning(
            day,
            metrics = listOf(
                metric(ResponseMetric.HRV, 0.5, DeviationBand.WITHIN),
                metric(ResponseMetric.BODY_BATTERY, -1.0, DeviationBand.WITHIN),
            ),
        )
        val e = explain(target, listOf(target), context(listOf(easy), listOf(after)))

        assertFalse(e.deviating)
        assertTrue(e.possible.none { it.factor == Factor.ACUTE_LOAD })
    }

    @Test
    fun `scenario 5 - multiple heavy trainings shortly after each other are named together`() {
        val intervalDay = friday.minusDays(2)
        val target = run(99, friday, "Kerstloop Brugge", SessionType.RACE, distance = 5010.0, movingSeconds = 1139, avgHr = 182.0)
        val race = load(
            99, friday, "Kerstloop Brugge", SessionClass.RACE,
            movingSeconds = 1139, distance = 5010.0, startedAt = friday.atTime(19, 0),
            avgHr = 182.0, trimp = 185.0, hard = true,
        )
        val interval = load(
            50, intervalDay, "Interval 6x1000", SessionClass.INTERVAL,
            movingSeconds = 3000, distance = 8000.0, startedAt = intervalDay.atTime(18, 0),
            avgHr = 172.0, trimp = 155.0, hard = true,
        )
        val after = morning(friday, metrics = listOf(hrvLower(), batteryLower()))
        val e = explain(target, listOf(target), context(listOf(interval, race), listOf(after)))

        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("combinatie van meerdere relevante inspanningen"), line.text)
        assertTrue(line.text.contains("Kerstloop Brugge"), line.text)
        assertTrue(line.text.contains("Interval 6x1000"), line.text)
        assertTrue(line.text.contains("langere herstelreactie") || line.text.contains("aanhoudende herstelreactie"), line.text)
        assertTrue(line.runs.containsAll(listOf(50L, 99L)))
    }

    @Test
    fun `scenario 6 - deviating recovery without a relevant training is honestly undetermined`() {
        val day = LocalDate.of(2026, 12, 8)
        val target = run(33, day, "Korte rustige run", distance = 4000.0, movingSeconds = 1200, avgHr = 130.0)
        val easy = load(
            33, day, "Korte rustige run", SessionClass.EASY,
            movingSeconds = 1200, distance = 4000.0, startedAt = day.atTime(9, 0),
            avgHr = 130.0, trimp = 20.0, hard = false,
        )
        val after = morning(day, metrics = listOf(hrvLower(), batteryLower()))
        val e = explain(target, listOf(target), context(listOf(easy), listOf(after)))

        assertTrue(e.deviating)
        assertTrue(e.possible.none { it.factor == Factor.ACUTE_LOAD })
        val line = e.undetermined.first { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("geen relevante intensieve of langdurige training"), line.text)
    }

    @Test
    fun `scenario 7 - missing heart rate still uses available duration and distance`() {
        val day = LocalDate.of(2026, 12, 8)
        val target = run(34, day, "Lange run zonder hartslag", distance = 15_000.0, movingSeconds = 5400, avgHr = null)
        val historyLoads = (1..10).map { i ->
            load(
                i.toLong(), day.minusDays(40L - i), "run $i", SessionClass.EASY,
                movingSeconds = 2400 + i * 60, distance = 7000.0, startedAt = day.minusDays(40L - i).atTime(9, 0),
                avgHr = 145.0, trimp = 60.0, hard = false,
            )
        }
        val targetLoad = load(
            34, day, "Lange run zonder hartslag", SessionClass.EASY,
            movingSeconds = 5400, distance = 15_000.0, startedAt = day.atTime(8, 0),
            avgHr = null, trimp = null, hard = false,
        )
        val after = morning(day, metrics = listOf(hrvLower(strong = true), withinMetric()))
        val e = explain(target, listOf(target), context(historyLoads + targetLoad, listOf(after)))

        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("Lange inspanning"), line.text)
        assertTrue(line.text.contains("15,0 km"), line.text)
        assertTrue(line.text.contains("1:30:00"), line.text)
        assertFalse(line.text.contains("bpm"), line.text)
    }

    @Test
    fun `scenario 8 - too little personal history still gives the general possible explanation`() {
        val target = run(99, friday, "Kerstloop Brugge", SessionType.RACE, distance = 5010.0, movingSeconds = 1139, avgHr = 182.0)
        val race = load(
            99, friday, "Kerstloop Brugge", SessionClass.RACE,
            movingSeconds = 1139, distance = 5010.0, startedAt = friday.atTime(19, 0),
            avgHr = 182.0, trimp = 185.0, hard = true,
        )
        val after = morning(friday, metrics = listOf(hrvLower(strong = true), withinMetric()))
        val e = explain(target, listOf(target), context(listOf(race), listOf(after)))

        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("fysiologisch plausibel"), line.text)
        assertFalse(line.text.contains("je eigen historiek"), line.text)
        assertTrue(e.confirmed.isEmpty())
    }

    @Test
    fun `scenario 9 - acute load sits next to existing explanations and never replaces them`() {
        val baseline = baselineEfRuns()
        val target = run(99, friday, "Kerstloop Brugge", SessionType.RACE, ef = 0.0435, avgHr = 145.0)
        val race = load(
            99, friday, "Kerstloop Brugge", SessionClass.RACE,
            movingSeconds = target.movingSeconds, distance = target.distanceMeters, startedAt = friday.atTime(19, 0),
            avgHr = 182.0, trimp = 185.0, hard = true,
        )
        val after = morning(friday, metrics = listOf(hrvLower(), batteryLower()))
        val ctx = context(listOf(race), listOf(after)).copy(hardDaysBefore = 1, hardName = "Interval 6x1000")
        val e = explain(target, baseline + target, ctx)

        assertTrue(e.deviating)
        assertTrue(e.possible.any { it.factor == Factor.LOAD }, e.possible.joinToString { it.factor.name })
        assertTrue(e.possible.any { it.factor == Factor.ACUTE_LOAD })
        assertTrue(e.confirmed.none { it.factor == Factor.ACUTE_LOAD })
    }

    @Test
    fun `scenario 10 - recovery values deviating several days after a race are linked as a longer effect`() {
        val recoveryDay = friday.plusDays(3)
        val target = run(99, friday, "Kerstloop Brugge", SessionType.RACE, distance = 5010.0, movingSeconds = 1139, avgHr = 182.0)
        val race = load(
            99, friday, "Kerstloop Brugge", SessionClass.RACE,
            movingSeconds = 1139, distance = 5010.0, startedAt = friday.atTime(19, 0),
            avgHr = 182.0, trimp = 185.0, hard = true,
        )
        val after = morning(friday, recoveryDay, listOf(hrvLower(), batteryLower()), measuredAt = recoveryDay.atTime(7, 0))
        val e = explain(target, listOf(target), context(listOf(race), listOf(after)))

        assertTrue(e.deviating)
        assertTrue(e.deviations.single().text.contains("14 december"), e.deviations.single().text)
        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("langer aanhoudend"), line.text)
        assertFalse(line.text.contains("acute herstelreactie"), line.text)
    }

    @Test
    fun `personal history strengthens the explanation only when the analyzer found a clear pattern`() {
        val target = run(99, friday, "Kerstloop Brugge", SessionType.RACE, distance = 5010.0, movingSeconds = 1139, avgHr = 182.0)
        val race = load(
            99, friday, "Kerstloop Brugge", SessionClass.RACE,
            movingSeconds = 1139, distance = 5010.0, startedAt = friday.atTime(19, 0),
            avgHr = 182.0, trimp = 185.0, hard = true,
        )
        val after = morning(friday, metrics = listOf(hrvLower(strong = true), withinMetric()))
        val stat = MorningStat(
            morning = 1, n = 12, medianZ = -1.9, lowZ = -2.3, highZ = -1.5, medianDiff = -6.5,
            verdict = Verdict.DIFFERENT, pValue = 0.001, effectD = -1.2, evidence = com.running.evidence.Evidence.STRONG,
        )
        val history = ClassResponse(
            cls = SessionClass.RACE, sessions = 14, isolated = 12,
            metrics = listOf(MetricResponse(ResponseMetric.HRV, listOf(stat))),
            medianSleepMinutes = null, medianEasyInWindow = null, enough = true,
        )
        val times = listOf(ClassRecovery(SessionClass.RACE, RecoveryTime.Mornings(2), 15))
        val e = explain(target, listOf(target), context(listOf(race), listOf(after), listOf(history), times))

        val line = e.possible.single { it.factor == Factor.ACUTE_LOAD }
        assertTrue(line.text.contains("je eigen historiek"), line.text)
        assertTrue(line.text.contains("verband in je eigen gegevens"), line.text)
        assertTrue(line.text.contains("de ochtend erna") || line.text.contains("wedstrijd"), line.text)
        assertTrue(e.confirmed.isEmpty())
    }

    @Test
    fun `a token race under ten minutes is not treated as acute load by its race flag alone`() {
        val target = run(99, friday, "Korte sprint", SessionType.RACE, distance = 1200.0, movingSeconds = 240, avgHr = 185.0)
        val sprint = load(
            99, friday, "Korte sprint", SessionClass.RACE,
            movingSeconds = 240, distance = 1200.0, startedAt = friday.atTime(19, 0),
            avgHr = 185.0, trimp = 35.0, hard = true,
        )
        val after = morning(friday, metrics = listOf(hrvLower(), batteryLower()))
        val e = explain(target, listOf(target), context(listOf(sprint), listOf(after)))

        assertTrue(e.deviating)
        assertTrue(e.possible.none { it.factor == Factor.ACUTE_LOAD })
        assertTrue(e.undetermined.any { it.factor == Factor.ACUTE_LOAD })
    }

    @Test
    fun `a training outside the timing window is not linked and a high HRV alone is not forced into a fatigue story`() {
        val oldDay = friday.minusDays(5)
        val target = run(99, friday, "Kerstloop Brugge", SessionType.RACE, distance = 5010.0, movingSeconds = 1139, avgHr = 182.0)
        val oldRace = load(
            99, oldDay, "Oude wedstrijd", SessionClass.RACE,
            movingSeconds = 1800, distance = 8000.0, startedAt = oldDay.atTime(19, 0),
            avgHr = 180.0, trimp = 150.0, hard = true,
        )
        val after = morning(friday, metrics = listOf(hrvLower(strong = true), withinMetric()))
        val e = explain(target, listOf(target), context(listOf(oldRace), listOf(after)))
        assertTrue(e.possible.none { it.factor == Factor.ACUTE_LOAD })
        assertTrue(e.undetermined.any { it.factor == Factor.ACUTE_LOAD })

        val targetToday = run(98, friday, "Kerstloop Brugge", SessionType.RACE, distance = 5010.0, movingSeconds = 1139, avgHr = 182.0)
        val raceToday = load(
            98, friday, "Kerstloop Brugge", SessionClass.RACE,
            movingSeconds = 1139, distance = 5010.0, startedAt = friday.atTime(19, 0),
            avgHr = 182.0, trimp = 185.0, hard = true,
        )
        val highHrv = morning(
            friday,
            metrics = listOf(
                metric(ResponseMetric.HRV, 8.0, DeviationBand.STRONG),
                withinMetric(),
            ),
        )
        val odd = explain(targetToday, listOf(targetToday), context(listOf(raceToday), listOf(highHrv)))
        assertTrue(odd.possible.none { it.factor == Factor.ACUTE_LOAD })
        assertTrue(odd.undetermined.any { it.factor == Factor.ACUTE_LOAD && it.text.contains("passen niet bij") })
    }
}
