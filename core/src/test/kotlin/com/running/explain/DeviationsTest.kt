package com.running.explain

import com.running.garmin.recovery.DeviationBand
import com.running.load.MorningAfter
import com.running.load.MorningMetric
import com.running.load.MorningVerdict
import com.running.load.ResponseMetric
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.domain.SessionType
import com.running.weather.WindConfidence
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class DeviationsTest {
    private val today = LocalDate.of(2026, 12, 10)

    private fun run(
        id: Long,
        date: LocalDate,
        speed: Double = 3.0,
        hr: Double = 145.0,
        ef: Double? = 0.048,
        efGap: Double? = 0.048,
        distance: Double = 10_000.0,
        elevation: Double = 3.0,
        terrain: TerrainClass = TerrainClass.FLAT,
        surface: SurfaceClass = SurfaceClass.ROAD,
        temp: Double? = 10.0,
        gap: Double? = 3.0,
        sessionType: SessionType = SessionType.STEADY,
        interval: DeviationInterval? = null,
        hasStream: Boolean = true,
        hasHr: Boolean = true,
        hasGrade: Boolean = true,
        terrainConfirmable: Boolean = false,
        windSpeedKmh: Double? = null,
        windFromDeg: Double? = null,
        windPaceEffectSecondsPerKm: Double? = null,
        windConfidence: WindConfidence? = null,
    ) = DeviationRun(
        activityId = id,
        date = date,
        name = "run $id",
        sessionType = sessionType,
        surface = surface,
        distanceMeters = distance,
        movingSeconds = (distance / speed).toInt(),
        elevationPerKm = elevation,
        terrain = terrain,
        avgHr = if (hasHr) hr else null,
        tempC = temp,
        hasStream = hasStream,
        hasHr = hasHr,
        hasGrade = hasGrade,
        terrainConfirmable = terrainConfirmable,
        steadyEf = ef,
        steadyEfGap = efGap,
        steadyHr = if (hasHr) hr else null,
        steadySpeed = if (ef != null) speed else null,
        steadySeconds = if (ef != null) distance / speed else null,
        gapSpeed = gap,
        evennessPct = 2.0,
        interval = interval,
        windSpeedKmh = windSpeedKmh,
        windFromDeg = windFromDeg,
        windPaceEffectSecondsPerKm = windPaceEffectSecondsPerKm,
        windConfidence = windConfidence,
    )

    private fun baseline(n: Int = 5): List<DeviationRun> =
        (0 until n).map { i -> run(i + 1L, today.minusDays(7L * (i + 1))) }

    private fun explained(
        target: DeviationRun,
        history: List<DeviationRun>,
        context: DeviationContext = DeviationContext(),
    ) = DeviationDetector.explain(target, history, context)

    @Test
    fun `a lower efficiency with an unchanged grade-adjusted effort is explained by the terrain`() {
        val target = run(
            99, today, ef = 0.0435, efGap = 0.0475, elevation = 20.0, terrain = TerrainClass.HILLY, gap = 2.95,
            terrainConfirmable = true,
        )
        val eligibleBaseline = (1..5).map { i ->
            run(i.toLong(), today.minusDays(7L * i), terrainConfirmable = true)
        }
        val e = explained(target, eligibleBaseline + target)

        assertEquals(listOf(DeviationKind.EFFICIENCY), e.deviations.map { it.kind })
        assertTrue(e.deviating)
        assertTrue(e.confirmed.any { it.factor == Factor.TERRAIN })
        assertTrue(e.confirmed.first { it.factor == Factor.TERRAIN }.text.contains("hellingsgecorrigeerd"))
        assertTrue(e.possible.isEmpty())
    }

    @Test
    fun `without permission to confirm terrain, matching GAP values stay a possible explanation`() {
        val target = run(
            99, today, ef = 0.0435, efGap = 0.0475, elevation = 20.0, terrain = TerrainClass.HILLY, gap = 2.95,
            terrainConfirmable = false,
        )
        val comparable = (1..5).map { i ->
            run(i.toLong(), today.minusDays(7L * i), terrainConfirmable = true)
        }
        val e = explained(target, comparable + target)

        assertEquals(listOf(DeviationKind.EFFICIENCY), e.deviations.map { it.kind })
        assertTrue(e.deviating)
        assertTrue(e.confirmed.isEmpty())
        val terrain = e.possible.single { it.factor == Factor.TERRAIN }
        assertTrue(terrain.text.contains("Zonder goedgekeurde hellingscorrectie"), terrain.text)
        assertFalse(terrain.text.contains("verklaart niet alles"), "must not rule terrain out when quality is insufficient")
    }

    @Test
    fun `non-HIGH elevation on the comparison runs also blocks a confirmed terrain cause`() {
        val target = run(
            99, today, ef = 0.0435, efGap = 0.0475, elevation = 20.0, terrain = TerrainClass.HILLY, gap = 2.95,
            terrainConfirmable = true,
        )
        val comparable = (1..5).map { i ->
            run(i.toLong(), today.minusDays(7L * i), terrainConfirmable = false)
        }
        val e = explained(target, comparable + target)

        assertTrue(e.deviating)
        assertTrue(e.confirmed.isEmpty())
        val terrain = e.possible.single { it.factor == Factor.TERRAIN }
        assertTrue(terrain.text.contains("De hoogtedata van de vergelijkbare trainingen zijn niet goedgekeurd"), terrain.text)
        assertFalse(terrain.text.contains("verklaart niet alles"), "must not rule terrain out when comparison data are insufficient")
    }

    @Test
    fun `without a usable grade stream the possible terrain explanation and limitation wording stay`() {
        val target = run(
            99, today, ef = 0.0435, efGap = 0.0475, elevation = 20.0, terrain = TerrainClass.HILLY, gap = 2.95,
            hasGrade = false, terrainConfirmable = false,
        )
        val e = explained(target, baseline() + target)

        assertTrue(e.deviating)
        assertTrue(e.confirmed.isEmpty())
        val terrain = e.possible.single { it.factor == Factor.TERRAIN }
        assertTrue(terrain.text.contains("Zonder bruikbare hellingsdata kan de app niet controleren"), terrain.text)
    }

    @Test
    fun `estimated headwind on the route is a possible explanation with the wind-corrected pace`() {
        val target = run(
            99, today, ef = 0.0435, speed = 2.8,
            windSpeedKmh = 32.0, windFromDeg = 135.0, windPaceEffectSecondsPerKm = 15.0,
        )
        val e = explained(target, baseline() + target)

        assertTrue(e.deviating)
        val wind = e.possible.single { it.factor == Factor.WIND }
        assertTrue(wind.text.contains("wind uit ZO"), wind.text)
        assertTrue(wind.text.contains("temponadeel"), wind.text)
        assertTrue(wind.text.contains("tempo"), wind.text)
        assertTrue(e.undetermined.none { it.factor == Factor.WIND }, "with usable wind data wind is not listed as unknown")
    }

    @Test
    fun `a low-confidence route wind estimate is not presented as a possible explanation`() {
        val target = run(
            99, today, ef = 0.0435, speed = 2.8,
            windSpeedKmh = 32.0, windFromDeg = 135.0, windPaceEffectSecondsPerKm = 15.0,
            windConfidence = WindConfidence.LOW,
        )
        val e = explained(target, baseline() + target)

        assertTrue(e.deviating)
        assertTrue(e.possible.none { it.factor == Factor.WIND })
        val wind = e.undetermined.single { it.factor == Factor.WIND }
        assertTrue(wind.text.contains("onzeker"), wind.text)
    }

    @Test
    fun `without wind data the app says wind could not be checked instead of ignoring it`() {
        val target = run(99, today, ef = 0.0435, efGap = 0.0435)
        val e = explained(target, baseline() + target)

        val wind = e.undetermined.single { it.factor == Factor.WIND }
        assertTrue(wind.text.contains("geen bruikbare windgegevens"), wind.text)
    }

    @Test
    fun `when nothing explains the deviation the app says so instead of inventing a cause`() {
        val target = run(99, today, ef = 0.0435, efGap = 0.0435)
        val e = explained(target, baseline() + target)

        assertTrue(e.deviating)
        assertTrue(e.confirmed.isEmpty())
        assertTrue(e.possible.isEmpty())
        assertTrue(e.undetermined.any { it.text.contains("geen verschil in terrein") })
    }

    @Test
    fun `too few comparable runs means no verdict, never normal`() {
        val target = run(99, today, ef = 0.0435)
        val e = explained(target, baseline(2) + target)

        assertFalse(e.judged)
        assertFalse(e.deviating)
        assertTrue(e.undetermined.any { it.factor == Factor.COMPARABLES && it.text.contains("efficiëntie") })
        assertTrue(e.headline.startsWith("Deze training is niet te beoordelen"))
    }

    @Test
    fun `a higher heart rate at the same pace is a deviation`() {
        val target = run(99, today, hr = 155.0, ef = 0.048)
        val e = explained(target, baseline() + target)

        assertEquals(listOf(DeviationKind.HR_AT_PACE), e.deviations.map { it.kind })
        val d = e.deviations.first()
        assertEquals(DeviationUnit.BPM, d.unit)
        assertEquals(10.0, d.value - d.reference, 0.01)
    }

    @Test
    fun `a slower grade-adjusted pace is a deviation even without a heart rate difference`() {
        val target = run(99, today, gap = 2.7, ef = 0.048, efGap = 0.048)
        val e = explained(target, baseline() + target)

        assertEquals(listOf(DeviationKind.PACE), e.deviations.map { it.kind })
        assertTrue(e.deviations.first().changePct!! <= -9.0)
    }

    @Test
    fun `less consistent intervals need the same structure and at least three earlier sessions`() {
        val history = (0 until 3).map { i ->
            run(
                i + 1L, today.minusDays(7L * (i + 1)), sessionType = SessionType.INTERVAL,
                ef = null, efGap = null, gap = null,
                interval = DeviationInterval("6 x 1000 m", 6, 6, 3.0, 1.0, 35.0, "staand"),
            )
        }
        val target = run(
            99, today, sessionType = SessionType.INTERVAL, ef = null, efGap = null, gap = null,
            interval = DeviationInterval("6 x 1000 m", 6, 6, 6.0, 2.0, 30.0, "staand"),
        )
        val e = explained(target, history + target)

        assertEquals(listOf(DeviationKind.INTERVAL_CONSISTENCY), e.deviations.map { it.kind })
        assertTrue(e.judged)
    }

    @Test
    fun `per-rep wind explains spread between interval reps even when the whole-route average is neutral`() {
        val history = (0 until 3).map { i ->
            run(
                i + 1L, today.minusDays(7L * (i + 1)), sessionType = SessionType.INTERVAL,
                ef = null, efGap = null, gap = null,
                interval = DeviationInterval("10 x 400 m", 10, 10, 3.0, 1.0, 35.0, "staand"),
            )
        }
        val target = run(
            99, today, sessionType = SessionType.INTERVAL, ef = null, efGap = null, gap = null,
            windSpeedKmh = 32.0, windFromDeg = 270.0, windPaceEffectSecondsPerKm = 0.0,
            interval = DeviationInterval(
                "10 x 400 m", 10, 10, 6.0, 2.0, 30.0, "staand",
                repWindNote = "Wind per rep (geschat uit je GPS-route): rep 1–4 meewind (gem. 8 s/km voordeel); " +
                    "rep 5–10 tegenwind (gem. 15 s/km nadeel).",
                repWindVaries = true,
            ),
        )
        val e = explained(target, history + target)

        assertTrue(e.deviations.any { it.kind == DeviationKind.INTERVAL_CONSISTENCY })
        val wind = e.possible.single { it.factor == Factor.WIND }
        assertTrue(wind.text.contains("rep 1–4 meewind"), wind.text)
        assertTrue(wind.text.contains("rep 5–10 tegenwind"), wind.text)
        assertTrue(wind.text.contains("app-schatting"), wind.text)
    }

    @Test
    fun `uniform per-rep wind is not suggested as a cause of interval spread`() {
        val history = (0 until 3).map { i ->
            run(
                i + 1L, today.minusDays(7L * (i + 1)), sessionType = SessionType.INTERVAL,
                ef = null, efGap = null, gap = null,
                interval = DeviationInterval("10 x 400 m", 10, 10, 3.0, 1.0, 35.0, "staand"),
            )
        }
        val target = run(
            99, today, sessionType = SessionType.INTERVAL, ef = null, efGap = null, gap = null,
            windSpeedKmh = 32.0, windFromDeg = 270.0, windPaceEffectSecondsPerKm = 0.0,
            interval = DeviationInterval(
                "10 x 400 m", 10, 10, 6.0, 2.0, 30.0, "staand",
                repWindNote = "Wind per rep (geschat uit je GPS-route): rep 1–10 tegenwind (gem. 15 s/km nadeel).",
                repWindVaries = false,
            ),
        )
        val e = explained(target, history + target)

        assertTrue(e.deviations.any { it.kind == DeviationKind.INTERVAL_CONSISTENCY })
        assertTrue(e.possible.none { it.factor == Factor.WIND }, "uniform wind must not be offered as an explanation")
        assertTrue(
            e.possible.none { it.text.contains("De wind kan de tempo's tussen de reps verschillen") },
            "uniform wind must not claim it can spread the rep paces",
        )
    }

    @Test
    fun `deviating recovery values after the run are reported without a medical claim`() {
        val metrics = listOf(
            MorningMetric(ResponseMetric.HRV, 60.0, 65.0, -5.0, -1.5, DeviationBand.DEVIATING),
            MorningMetric(ResponseMetric.RESTING_HR, 50.0, 46.0, 4.0, 2.0, DeviationBand.STRONG),
        )
        val after = MorningAfter(today, today.plusDays(1), metrics, judged = 2, deviating = 2, strong = true, verdict = MorningVerdict.MULTIPLE)
        val target = run(99, today)
        val e = explained(target, baseline() + target, DeviationContext(morningAfter = after))

        assertEquals(listOf(DeviationKind.RECOVERY), e.deviations.map { it.kind })
        assertTrue(e.deviations.first().text.contains("herstelwaarden"))
        assertTrue(e.deviations.first().text.contains("2 van de 2 herstelwaarden wijken"))
        assertTrue(e.undetermined.any { it.text.contains("Slaapkwaliteit") })
    }

    @Test
    fun `a trail run next to road runs is a possible explanation, never a confirmed cause`() {
        val target = run(99, today, surface = SurfaceClass.TRAIL, ef = 0.0435, efGap = 0.0435)
        val e = explained(target, baseline() + target)

        val line = e.possible.firstOrNull { it.factor == Factor.SURFACE }
        assertNotNull(line)
        assertEquals(ExplanationClass.POSSIBLE, line!!.kind)
        assertTrue(line.text.contains("trail"))
        assertTrue(e.confirmed.none { it.factor == Factor.SURFACE })
    }

    @Test
    fun `a later run is never used as a baseline`() {
        val target = run(99, today, ef = 0.0435)
        val future = run(50, today.plusDays(5), ef = 0.060)
        val e = explained(target, baseline() + future + target)

        assertTrue(e.deviating)
        assertEquals(5, e.comparableRuns)
    }

    @Test
    fun `missing weather temperature does not claim there was no watch measurement`() {
        val target = run(99, today, temp = null)
        val e = explained(target, baseline() + target)

        val temp = e.undetermined.single { it.factor == Factor.TEMPERATURE }
        assertTrue(temp.text.contains("weermodel"), temp.text)
        assertTrue(temp.text.contains("horloge"), temp.text)
        assertTrue(temp.text.contains("telt niet mee"), temp.text)
    }

    @Test
    fun `the report counts deviating, explained and unjudged runs separately`() {
        val target = run(99, today, ef = 0.0435, efGap = 0.0435)
        val report = DeviationDetector.report(baseline() + target, today = today, windowDays = 1)

        assertEquals(1, report.runsInWindow)
        assertEquals(1, report.deviatingRuns)
        assertEquals(1, report.unexplained)
        assertEquals(0, report.withConfirmed)
        assertEquals(0, report.normalRuns)
        assertEquals(1, report.runs.size)
    }
}
