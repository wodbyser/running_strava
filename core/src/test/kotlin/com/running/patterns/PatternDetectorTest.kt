package com.running.patterns

import com.running.evidence.EffectDirection
import com.running.evidence.Evidence
import com.running.strava.analysis.performance.TerrainClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class PatternDetectorTest {
    private val today = LocalDate.of(2026, 12, 10)

    private fun run(
        id: Long,
        date: LocalDate,
        speed: Double = 3.0,
        hr: Double = 150.0,
        distance: Double = 10_000.0,
        temp: Double? = 10.0,
        terrain: TerrainClass = TerrainClass.FLAT,
        ef: Double? = null,
        steady: Boolean = true,
        hrr60: Double? = null,
        signature: String? = null,
        protocol: String? = null,
        longRun: Boolean = false,
        longEfChange: Double? = null,
    ) = PatternRun(
        activityId = id,
        date = date,
        name = "run $id",
        distanceMeters = distance,
        movingSeconds = (distance / speed).toInt(),
        avgHr = hr,
        terrain = terrain,
        elevationPerKm = 0.0,
        tempC = temp,
        eligible = true,
        ef = if (steady) (ef ?: (speed / (hr / 60.0))) else null,
        efDistanceMeters = if (steady) distance else null,
        efSeconds = if (steady) distance / speed else null,
        efAvgHr = if (steady) hr else null,
        intervalSignature = signature,
        hrr60 = hrr60,
        hrrProtocol = protocol,
        longRun = longRun,
        longRunEfChangePct = longEfChange,
    )

    private fun dates(n: Int, startDaysAgo: Long, step: Long): List<LocalDate> =
        (0 until n).map { today.minusDays(startDaysAgo - it * step) }

    private fun finding(r: PatternReport, key: PatternKey): PatternFinding = r.findings.first { it.key == key }

    @Test
    fun `efficiency is detected only when heart rate, distance, terrain and temperature are comparable`() {
        val earlier = dates(6, 170, 5).mapIndexed { i, d -> run(i + 1L, d, speed = 3.0 + i * 0.001, hr = 150.0) }
        val recent = dates(6, 80, 5).mapIndexed { i, d -> run(20L + i, d, speed = 3.126 + i * 0.001, hr = 150.0) }
        val r = PatternDetector.detect(earlier + recent, today)
        val f = finding(r, PatternKey.EFFICIENCY)
        assertEquals(Evidence.STRONG, f.evidence)
        assertEquals(EffectDirection.HIGHER, f.direction)
        assertEquals(4.2, f.changePct!!, 0.1)
        assertEquals(Comparability.COMPARABLE, f.comparability)
        assertTrue(f.detected)
        assertNotNull(f.pAdjusted)
    }

    @Test
    fun `a distance difference stops the efficiency verdict instead of reporting a false improvement`() {
        val earlier = dates(6, 170, 5).mapIndexed { i, d -> run(i + 1L, d, speed = 3.0) }
        val recent = dates(6, 80, 5).mapIndexed { i, d -> run(20L + i, d, speed = 3.3, distance = 15_000.0) }
        val f = finding(PatternDetector.detect(earlier + recent, today), PatternKey.EFFICIENCY)
        assertEquals(Comparability.NOT_COMPARABLE, f.comparability)
        assertEquals(Evidence.INSUFFICIENT, f.evidence)
        assertFalse(f.detected)
        assertTrue(f.comparableOn.isEmpty())
        assertTrue(f.reason!!.contains("afstand"))
    }

    @Test
    fun `a check the data cannot support is not claimed`() {
        val earlier = dates(6, 170, 5).mapIndexed { i, d -> run(i + 1L, d, speed = 3.0, temp = null) }
        val recent = dates(6, 80, 5).mapIndexed { i, d -> run(20L + i, d, speed = 3.126, temp = null) }
        val f = finding(PatternDetector.detect(earlier + recent, today), PatternKey.EFFICIENCY)
        assertEquals(Comparability.COMPARABLE, f.comparability)
        assertTrue(f.comparableOn.contains("hartslag"))
        assertTrue(!f.comparableOn.contains("temperatuur"), f.comparableOn.toString())
    }

    @Test
    fun `heart rate at the same pace is detected when the pace is comparable and the heart rate differs`() {
        val earlier = dates(6, 170, 5).mapIndexed { i, d -> run(i + 1L, d, speed = 3.0 + i * 0.0005, hr = 158.0) }
        val recent = dates(6, 80, 5).mapIndexed { i, d -> run(20L + i, d, speed = 3.0 + i * 0.0005, hr = 150.0) }
        val r = PatternDetector.detect(earlier + recent, today)
        val f = finding(r, PatternKey.HR_AT_SPEED)
        assertEquals(Evidence.STRONG, f.evidence)
        assertEquals(EffectDirection.LOWER, f.direction)
        assertEquals(-8.0, f.changeAbs!!, 0.1)
        // The efficiency pattern itself may not judge this pair: the heart rate differs too much.
        assertEquals(Comparability.NOT_COMPARABLE, finding(r, PatternKey.EFFICIENCY).comparability)
    }

    @Test
    fun `recovery after intervals improves only within the same rep structure and protocol`() {
        val earlier = dates(5, 170, 6).mapIndexed { i, d ->
            run(i + 1L, d, hrr60 = 20.0 + i * 0.1, signature = "6 x 1000 m", protocol = "STANDING")
        }
        val recent = dates(5, 80, 6).mapIndexed { i, d ->
            run(20L + i, d, hrr60 = 26.0 + i * 0.1, signature = "6 x 1000 m", protocol = "STANDING")
        }
        val f = finding(PatternDetector.detect(earlier + recent, today), PatternKey.INTERVAL_RECOVERY)
        assertEquals(Evidence.STRONG, f.evidence)
        assertEquals(EffectDirection.HIGHER, f.direction)
        assertEquals(6.0, f.changeAbs!!, 0.2)
        assertTrue(f.detected)
    }

    @Test
    fun `long run efficiency change is compared in percentage points`() {
        val earlier = dates(5, 170, 6).mapIndexed { i, d ->
            run(i + 1L, d, distance = 20_000.0, longRun = true, longEfChange = -4.0 + i * 0.05)
        }
        val recent = dates(5, 80, 6).mapIndexed { i, d ->
            run(20L + i, d, distance = 20_000.0, longRun = true, longEfChange = -1.0 + i * 0.05)
        }
        val f = finding(PatternDetector.detect(earlier + recent, today), PatternKey.LONG_RUN)
        assertEquals(Evidence.STRONG, f.evidence)
        assertEquals(EffectDirection.HIGHER, f.direction)
        assertEquals(3.0, f.changeAbs!!, 0.2)
    }

    @Test
    fun `rising volume without an efficiency gain is flagged`() {
        val earlier = dates(6, 170, 5).mapIndexed { i, d -> run(i + 1L, d, speed = 3.0, hr = 150.0) }
        val recent = dates(9, 80, 4).mapIndexed { i, d -> run(20L + i, d, speed = 3.0, hr = 150.0) }
        val f = finding(PatternDetector.detect(earlier + recent, today), PatternKey.VOLUME_WITHOUT_GAIN)
        assertEquals(50.0, f.changePct!!, 1.0)
        assertTrue(f.volumeB!! > f.volumeA!!)
        assertEquals(Evidence.STRONG, f.evidence)
        assertTrue(f.detected)
    }

    @Test
    fun `a volume rise together with an efficiency gain is not called a warning`() {
        val earlier = dates(6, 170, 5).mapIndexed { i, d -> run(i + 1L, d, speed = 3.0, hr = 150.0) }
        val recent = dates(9, 80, 4).mapIndexed { i, d -> run(20L + i, d, speed = 3.2, hr = 150.0) }
        val f = finding(PatternDetector.detect(earlier + recent, today), PatternKey.VOLUME_WITHOUT_GAIN)
        assertFalse(f.detected)
        assertEquals(Evidence.NO_DIFFERENCE, f.evidence)
        assertTrue(f.reason!!.contains("verbeterde"))
    }

    @Test
    fun `runs after at least two rest days are compared with runs after a training day`() {
        val runs = ArrayList<PatternRun>()
        var id = 1L
        // Alternating: unsteady filler, loaded steady run, rested steady run. The filler keeps the loaded run a
        // back-to-back and makes the rested run follow at least two full days without a run.
        listOf(160L, 130L, 100L, 70L, 40L).forEach { base ->
            runs += run(id++, today.minusDays(base), steady = false)
            runs += run(id++, today.minusDays(base - 1), speed = 3.0, hr = 150.0)
            runs += run(id++, today.minusDays(base - 5), speed = 3.126, hr = 150.0)
        }
        val f = finding(PatternDetector.detect(runs, today), PatternKey.AFTER_REST)
        assertEquals(Comparability.COMPARABLE, f.comparability)
        assertEquals(Evidence.STRONG, f.evidence)
        assertEquals(EffectDirection.HIGHER, f.direction)
        assertEquals(5, f.nA)
        assertEquals(5, f.nB)
    }

    @Test
    fun `too few runs gives no verdict and a reason`() {
        val earlier = dates(2, 170, 5).mapIndexed { i, d -> run(i + 1L, d) }
        val recent = dates(2, 80, 5).mapIndexed { i, d -> run(20L + i, d, speed = 3.2) }
        val f = finding(PatternDetector.detect(earlier + recent, today), PatternKey.EFFICIENCY)
        assertEquals(Comparability.INSUFFICIENT, f.comparability)
        assertEquals(Evidence.INSUFFICIENT, f.evidence)
        assertTrue(f.reason!!.contains("minstens"))
    }

    @Test
    fun `an empty history leaves every pattern without a verdict`() {
        val r = PatternDetector.detect(emptyList(), today)
        assertEquals(6, r.findings.size)
        assertTrue(r.findings.all { it.evidence == Evidence.INSUFFICIENT && !it.detected })
        // An empty history must never read as "no difference": nothing was compared at all.
        assertTrue(r.findings.none { it.evidence == Evidence.NO_DIFFERENCE })
        assertTrue(r.findings.none { it.comparability == Comparability.COMPARABLE })
    }

    @Test
    fun `a strong difference that does not survive the multiple-pattern correction becomes an indication`() {
        val window = PatternWindow(90, today.minusDays(179), today)
        fun strong(key: PatternKey, p: Double) = PatternFinding(
            key = key, evidence = Evidence.STRONG, comparability = Comparability.COMPARABLE,
            direction = EffectDirection.HIGHER, unit = PatternUnit.PERCENT,
            changePct = 4.0, changeAbs = 0.1, meanA = 1.2, meanB = 1.25, nA = 8, nB = 8,
            pValue = p, detected = true, windowA = window, windowB = window,
        )
        val corrected = PatternDetector.correct(
            listOf(
                strong(PatternKey.EFFICIENCY, 0.001),
                strong(PatternKey.HR_AT_SPEED, 0.03),
                strong(PatternKey.INTERVAL_RECOVERY, 0.04),
            ),
        )
        val kept = corrected.first { it.key == PatternKey.EFFICIENCY }
        val downgraded = corrected.first { it.key == PatternKey.HR_AT_SPEED }
        assertEquals(Evidence.STRONG, kept.evidence)
        assertEquals(0.003, kept.pAdjusted!!, 1e-9)
        assertEquals(Evidence.INDICATION, downgraded.evidence)
        assertEquals(0.06, downgraded.pAdjusted!!, 1e-9)
        assertTrue(downgraded.caveats.any { it.contains("indicatie") })
    }
}
