package com.running.strava.analysis.performance

import com.running.strava.analysis.EfVerdict
import com.running.strava.domain.ActivityStream
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.domain.SessionType
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TerrainAwareTest {

    /** 1 Hz run at 3 m/s. The altitude and grade streams come from a smooth "true" profile; [noise] only disturbs the recorded altitude. */
    private fun stream(
        seconds: Int = 3300,
        profile: (Double) -> Double,
        noise: (Int) -> Double = { 0.0 },
        timeJump: Pair<Int, Int>? = null,
        distanceJump: Pair<Int, Double>? = null,
        grade: Boolean = true,
        altitude: Boolean = true,
    ): ActivityStream {
        val time = ArrayList<Int>()
        val dist = ArrayList<Float>()
        val alt = ArrayList<Float>()
        val gr = ArrayList<Float>()
        val hr = ArrayList<Int>()
        var offset = 0
        var extraDist = 0.0
        for (i in 0..seconds) {
            if (timeJump != null && i == timeJump.first) offset += timeJump.second
            if (distanceJump != null && i == distanceJump.first) extraDist += distanceJump.second
            val d = i * 3.0
            time += i + offset
            dist += (d + extraDist).toFloat()
            alt += (profile(d) + noise(i)).toFloat()
            gr += ((profile(d + 15) - profile(d - 15)) / 30.0 * 100).toFloat()
            hr += 150 + if (i % 2 == 0) -1 else 1
        }
        return ActivityStream(time, dist, null, if (altitude) alt else null, hr, null, null, if (grade) gr else null, null)
    }

    private val flat: (Double) -> Double = { 100.0 }
    private val climb: (Double) -> Double = { 100.0 + it * 0.015 } // 150 m over 10 km
    private val rolling: (Double) -> Double = { 100.0 + 12 * sin(it / 800.0 * PI) } // alternating grades

    @Test
    fun `a genuine sustained climb is HIGH quality and eligible, a big ascent alone proves nothing`() {
        val a = ElevationGate.assess(stream(profile = climb))
        assertEquals(ElevationQuality.HIGH, a.quality, a.reasons.toString())
        assertTrue(a.eligibleForGap)
        assertTrue(a.usableForDecision)
    }

    @Test
    fun `a sustained descent is HIGH quality and eligible`() {
        val a = ElevationGate.assess(stream(profile = { 250.0 - it * 0.015 }))
        assertEquals(ElevationQuality.HIGH, a.quality, a.reasons.toString())
        assertTrue(a.eligibleForGap)
    }

    @Test
    fun `alternating grades stay HIGH and eligible`() {
        val a = ElevationGate.assess(stream(profile = rolling))
        assertEquals(ElevationQuality.HIGH, a.quality, a.reasons.toString())
        assertTrue(a.eligibleForGap)
    }

    @Test
    fun `a flat run is reliable but not eligible because the correction would only add noise`() {
        val a = ElevationGate.assess(stream(profile = flat))
        assertEquals(ElevationQuality.HIGH, a.quality, a.reasons.toString())
        assertFalse(a.eligibleForGap)
        assertTrue("negligible_gap_effect" in a.reasons)
        assertFalse(a.usableForDecision)
    }

    @Test
    fun `missing streams are UNKNOWN and never reliable`() {
        assertEquals(ElevationQuality.UNKNOWN, ElevationGate.assess(null).quality)
        assertEquals(ElevationQuality.UNKNOWN, ElevationGate.assess(stream(profile = climb, altitude = false)).quality)
        val noGrade = ElevationGate.assess(stream(profile = climb, grade = false))
        assertEquals(ElevationQuality.UNKNOWN, noGrade.quality)
        assertFalse(noGrade.usableForDecision)
    }

    @Test
    fun `an altitude spike makes the run LOW quality`() {
        val a = ElevationGate.assess(stream(profile = climb, noise = { if (it == 1500) 12.0 else 0.0 }))
        assertEquals(ElevationQuality.LOW, a.quality)
        assertTrue("altitude_spike" in a.reasons)
        assertFalse(a.usableForDecision)
    }

    @Test
    fun `a GPS gap makes the run LOW quality`() {
        val a = ElevationGate.assess(stream(profile = climb, timeJump = 1200 to 60, distanceJump = 1200 to 300.0))
        assertEquals(ElevationQuality.LOW, a.quality)
        assertTrue("gps_gap" in a.reasons)
        assertFalse(ElevationGate.RECORDING_PAUSE in a.reasons)
    }

    @Test
    fun `a time jump without distance is a recording pause, not a GPS gap, and still LOW`() {
        val a = ElevationGate.assess(stream(profile = climb, timeJump = 1200 to 60))
        assertEquals(ElevationQuality.LOW, a.quality)
        assertTrue(ElevationGate.RECORDING_PAUSE in a.reasons, a.reasons.toString())
        assertFalse("gps_gap" in a.reasons)
        assertEquals(1.0, a.diagnostics.getValue("recording_pauses"), 0.0)
        assertEquals(0.0, a.diagnostics.getValue("gps_gaps"), 0.0)
    }

    @Test
    fun `trail never changes quality but blocks GAP eligibility and compatibility`() {
        val a = ElevationGate.assess(stream(profile = climb), trail = true)
        assertEquals(ElevationQuality.HIGH, a.quality, a.reasons.toString())
        assertFalse(a.eligibleForGap)
        assertFalse(a.gapCompatible)
        assertTrue(ElevationGate.TRAIL in a.reasons)
        val none = ElevationGate.assess(null, trail = true)
        assertEquals(ElevationQuality.UNKNOWN, none.quality)
        assertTrue(ElevationGate.TRAIL in none.reasons)
        val both = ElevationGate.assess(stream(profile = climb), ignored = true, trail = true)
        assertEquals(listOf(ElevationGate.MANUAL_IGNORE, ElevationGate.TRAIL), both.reasons.takeLast(2))
    }

    @Test
    fun `a non-technical trail stays eligible for GAP while unknown or technical difficulty blocks it`() {
        val nonTechnical = ElevationGate.assess(
            stream(profile = climb), terrain = Terrain.TRAIL, technicality = Technicality.NON_TECHNICAL,
        )
        assertEquals(ElevationQuality.HIGH, nonTechnical.quality, nonTechnical.reasons.toString())
        assertTrue(nonTechnical.eligibleForGap)
        assertTrue(nonTechnical.usableForDecision)
        assertTrue(nonTechnical.gapCompatible)
        assertFalse(ElevationGate.TRAIL in nonTechnical.reasons)

        // Unknown technical difficulty is never turned into NON_TECHNICAL to make GAP look usable.
        for (tech in listOf(Technicality.UNKNOWN, Technicality.TECHNICAL)) {
            val blocked = ElevationGate.assess(stream(profile = climb), terrain = Terrain.TRAIL, technicality = tech)
            assertEquals(ElevationQuality.HIGH, blocked.quality, "terrain difficulty never changes elevation quality")
            assertFalse(blocked.eligibleForGap)
            assertFalse(blocked.gapCompatible)
            assertTrue(ElevationGate.TRAIL in blocked.reasons)
        }
        val mixed = ElevationGate.assess(stream(profile = climb), terrain = Terrain.MIXED, technicality = Technicality.NON_TECHNICAL)
        assertTrue(mixed.eligibleForGap)
        val unknownTechMixed = ElevationGate.assess(stream(profile = climb), terrain = Terrain.MIXED, technicality = Technicality.UNKNOWN)
        assertFalse(unknownTechMixed.eligibleForGap)
    }

    @Test
    fun `GradeAdjusted distanceFactor is about 1 on flat, above 1 on a climb and null without grade stream`() {
        fun samples(grade: Double) = List(600) { Sample(it.toDouble(), 1.0, 3.0, 150, 3.0, grade, null, null, it.toDouble()) }
        assertEquals(1.0, GradeAdjusted.distanceFactor(samples(0.0), true)!!, 0.01)
        assertTrue(GradeAdjusted.distanceFactor(samples(5.0), true)!! > 1.1)
        assertNull(GradeAdjusted.distanceFactor(samples(5.0), false))
    }

    @Test
    fun `the same route recorded with an inflated 30 m ascent is flagged while the 8 m recording is not`() {
        val route: (Double) -> Double = { 100.0 + 8 * sin(it / 10000.0 * PI) }
        val good = ElevationGate.assess(stream(seconds = 3300, profile = route))
        val rnd = Random(7)
        val noisy = ElevationGate.assess(stream(seconds = 3300, profile = route, noise = { rnd.nextDouble(-1.4, 1.4) }))
        assertNotEquals(ElevationQuality.LOW, good.quality, good.reasons.toString())
        assertTrue(noisy.quality == ElevationQuality.LOW || noisy.quality == ElevationQuality.MEDIUM, noisy.toString())
        assertFalse(noisy.usableForDecision)
    }

    @Test
    fun `grade stream that contradicts the altitude stream is not trusted`() {
        val s = stream(profile = climb)
        val contradicting = s.copy(gradeSmooth = s.gradeSmooth!!.map { -it })
        val a = ElevationGate.assess(contradicting)
        assertNotEquals(ElevationQuality.HIGH, a.quality)
        assertFalse(a.usableForDecision)
    }

    @Test
    fun `a manual override downgrades eligibility but never upgrades quality`() {
        val ok = ElevationGate.assess(stream(profile = climb), ignored = true)
        assertFalse(ok.eligibleForGap)
        assertFalse(ok.usableForDecision)
        assertTrue(ElevationGate.MANUAL_IGNORE in ok.reasons)
        val bad = ElevationGate.assess(stream(profile = climb, noise = { if (it == 1500) 12.0 else 0.0 }), ignored = true)
        assertEquals(ElevationQuality.LOW, bad.quality)
        val none = ElevationGate.assess(null, ignored = true)
        assertEquals(ElevationQuality.UNKNOWN, none.quality)
    }

    @Test
    fun `assessment is deterministic and finite`() {
        val s = stream(profile = rolling)
        val a = ElevationGate.assess(s)
        assertEquals(a, ElevationGate.assess(s))
        a.diagnostics.filterKeys { it != "grade_mae_pct" && it != "grade_correlation" }.values.forEach { assertTrue(it.isFinite()) }
        assertEquals(ElevationGate.VERSION, a.algorithmVersion)
        val nan = s.copy(altitude = s.altitude!!.mapIndexed { i, v -> if (i == 10) Float.NaN else v })
        assertEquals(ElevationQuality.LOW, ElevationGate.assess(nan).quality)
    }

    // ---------------------------------------------------------------- cohort policy

    private val high = ElevationAssessment(ElevationQuality.HIGH, true, emptyList(), 5.0)
    private val medium = ElevationAssessment(ElevationQuality.MEDIUM, false, listOf("noisy_elevation"), 5.0)
    private val flatHigh = ElevationAssessment(ElevationQuality.HIGH, false, listOf("negligible_gap_effect"), 0.1)

    private fun obs(n: Int, a: ElevationAssessment?, ef: Double = 0.02, gap: Double? = 0.022, surface: Terrain = Terrain.UNKNOWN) =
        List(n) { MetricObservation(ef, gap, a, surface) }

    @Test
    fun `the cohort uses GAP-EF only when feature is on and every run is HIGH and eligible`() {
        assertEquals(ComparisonMetric.GAP_EF, TerrainComparison.select(obs(6, high), true).metric)
        val off = TerrainComparison.select(obs(6, high), false)
        assertEquals(ComparisonMetric.ORDINARY_EF, off.metric)
        assertEquals(TerrainComparison.FEATURE_OFF, off.fallbackReason)
    }

    @Test
    fun `a flat HIGH run may sit in a GAP cohort next to a hilly one but an all-flat cohort stays ordinary`() {
        val s = TerrainComparison.select(obs(3, high) + obs(3, flatHigh), true)
        assertEquals(ComparisonMetric.GAP_EF, s.metric)
        assertEquals(6, s.eligibleGap)
        assertEquals(ComparisonMetric.ORDINARY_EF, TerrainComparison.select(obs(6, flatHigh), true).metric)
    }

    @Test
    fun `mixed quality falls back as a whole and is reported as mixed availability`() {
        val s = TerrainComparison.select(obs(4, high) + obs(2, medium) + obs(1, null, gap = null), true)
        assertEquals(ComparisonMetric.ORDINARY_EF, s.metric)
        assertTrue(s.mixedAvailability)
        assertEquals(TerrainComparison.MIXED, s.fallbackReason)
        assertEquals(4, s.eligibleGap)
        assertEquals(7, s.total)
        assertEquals(7, s.eligibleOrdinary)
        assertTrue(TerrainComparison.describe(s).contains("gemengde"))
    }

    @Test
    fun `unknown, limited, unreliable and flat cohorts each give their own reason`() {
        assertEquals(TerrainComparison.UNKNOWN, TerrainComparison.select(obs(5, null, gap = null), true).fallbackReason)
        assertEquals(TerrainComparison.LIMITED, TerrainComparison.select(obs(5, medium), true).fallbackReason)
        val low = ElevationAssessment(ElevationQuality.LOW, false, listOf("altitude_spike"))
        assertEquals(TerrainComparison.UNRELIABLE, TerrainComparison.select(obs(5, low), true).fallbackReason)
        assertEquals(TerrainComparison.NOT_ELIGIBLE, TerrainComparison.select(obs(5, flatHigh), true).fallbackReason)
        assertEquals(TerrainComparison.NO_RUNS, TerrainComparison.select(emptyList(), true).fallbackReason)
    }

    @Test
    fun `one trail observation sends the cohort back to ordinary EF with reason TRAIL`() {
        val trail = ElevationAssessment(ElevationQuality.HIGH, false, listOf(ElevationGate.TRAIL), 5.0)
        val s = TerrainComparison.select(obs(5, high) + obs(1, trail), true)
        assertEquals(ComparisonMetric.ORDINARY_EF, s.metric)
        assertEquals(TerrainComparison.TRAIL, s.fallbackReason)
        assertTrue(TerrainComparison.describe(s).contains("technisch terrein", ignoreCase = true))
    }

    // ---------------------------------------------------------------- EfIndex.trend

    private val today = LocalDate.of(2026, 12, 1)
    private fun efRun(id: Long, daysBack: Long, ef: Double, gap: Double?, a: ElevationAssessment?, surface: Terrain = Terrain.UNKNOWN) =
        EfRun(id, today.minusDays(daysBack), 10000.0, 10000.0 / (ef * 140.0) , 140.0, ef, gap, null, 10.0, a, gap?.let { 10000.0 * it / ef }, surface)

    private fun runs(hillyEf: Double, flatEf: Double, gapEf: Double, a: ElevationAssessment?, gapAvailable: Boolean = true): List<Pair<EfRun, Stratum>> {
        val earlier = (0 until 6).map { efRun(it + 1L, 30L + it * 3, hillyEf * (1 + 0.002 * (it % 3)), if (gapAvailable) gapEf * (1 + 0.002 * (it % 3)) else null, a) }
        val recent = (0 until 6).map { efRun(100L + it, 2L + it * 3, flatEf * (1 + 0.002 * (it % 3)), if (gapAvailable) gapEf * (1 + 0.002 * (it % 3)) else null, a) }
        return (earlier + recent).map { it to Stratum.ZONE_1_2 }
    }

    @Test
    fun `terrain differences are not read as fitness once the cohort is HIGH quality`() {
        val data = runs(hillyEf = 0.0200, flatEf = 0.0220, gapEf = 0.0221, a = high)
        val ordinary = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28)
        assertEquals(EfVerdict.Status.IMPROVED, ordinary.status)
        val terrain = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28, terrainAware = true)
        assertEquals(ComparisonMetric.GAP_EF, terrain.metric)
        assertEquals(EfVerdict.Status.STABLE, terrain.status)
        assertEquals(12, terrain.eligibleGapA + terrain.eligibleGapB)
    }

    @Test
    fun `flag off gives exactly the baseline trend`() {
        val data = runs(0.0200, 0.0220, 0.0221, high)
        val baseline = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28)
        val off = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28, terrainAware = false)
        assertEquals(baseline, off)
        assertEquals(ComparisonMetric.ORDINARY_EF, off.metric)
    }

    @Test
    fun `a mixed cohort is computed on ordinary EF only, identical to the baseline verdict`() {
        val data = runs(0.0200, 0.0220, 0.0221, high).toMutableList()
        data[0] = data[0].first.copy(efGap = null, elevationAssessment = null, gapDistanceMeters = null) to Stratum.ZONE_1_2
        val baseline = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28)
        val terrain = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28, terrainAware = true)
        assertEquals(ComparisonMetric.ORDINARY_EF, terrain.metric)
        assertTrue(terrain.mixedAvailability)
        assertEquals(baseline.status, terrain.status)
        assertEquals(baseline.pooledA, terrain.pooledA)
        assertEquals(baseline.pooledB, terrain.pooledB)
        assertEquals(baseline.changePct, terrain.changePct)
        assertEquals(baseline.nA, terrain.nA)
    }

    @Test
    fun `missing elevation falls back to the baseline numbers without dropping runs`() {
        val data = runs(0.0200, 0.0220, 0.0221, null, gapAvailable = false)
        val baseline = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28)
        val terrain = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28, terrainAware = true)
        assertEquals(baseline.status, terrain.status)
        assertEquals(baseline.nA + baseline.nB, terrain.nA + terrain.nB)
        assertEquals(TerrainComparison.UNKNOWN, terrain.fallbackReason)
    }

    @Test
    fun `a trend separates ROAD and TRAIL runs instead of mixing their cohorts`() {
        val road = runs(0.0200, 0.0220, 0.0221, high, gapAvailable = false).map { (r, s) -> r.copy(surface = Terrain.ROAD) to s }
        val trailEarlier = (0 until 4).map { efRun(500L + it, 30L + it * 3, 0.0150, 0.0160, high, Terrain.TRAIL) to Stratum.ZONE_1_2 }
        val trailRecent = (0 until 4).map { efRun(600L + it, 2L + it * 3, 0.0170, 0.0180, high, Terrain.TRAIL) to Stratum.ZONE_1_2 }
        val trend = EfIndex.trend(road + trailEarlier + trailRecent, Stratum.ZONE_1_2, today, 28, terrainAware = true)
        assertEquals(Terrain.ROAD, trend.cohort)
        assertEquals(6, trend.nA)
        assertEquals(6, trend.nB)
        assertEquals(8, trend.excludedOtherTerrain)
        assertEquals(EfVerdict.Status.IMPROVED, trend.status)
    }

    @Test
    fun `a MIXED cohort is kept separate from ROAD and an unknown run is not turned into ROAD`() {
        val mixed = (0 until 4).map { efRun(700L + it, 30L + it * 3, 0.0200, 0.0210, high, Terrain.MIXED) to Stratum.ZONE_1_2 } +
            (0 until 4).map { efRun(800L + it, 2L + it * 3, 0.0220, 0.0230, high, Terrain.MIXED) to Stratum.ZONE_1_2 }
        val road = (0 until 6).map { efRun(900L + it, 30L + it * 3, 0.0200, 0.0210, high, Terrain.ROAD) to Stratum.ZONE_1_2 } +
            (0 until 6).map { efRun(1000L + it, 2L + it * 3, 0.0220, 0.0230, high, Terrain.ROAD) to Stratum.ZONE_1_2 }
        // Most recent window has more ROAD runs, so the trend uses the ROAD cohort only and excludes MIXED.
        val trend = EfIndex.trend(mixed + road, Stratum.ZONE_1_2, today, 28, terrainAware = true)
        assertEquals(Terrain.ROAD, trend.cohort)
        assertEquals(6, trend.nA)
        assertEquals(6, trend.nB)
        assertEquals(8, trend.excludedOtherTerrain)

        // Only UNKNOWN runs: the trend stays UNKNOWN and never labels them ROAD.
        val unknown = (0 until 6).map { efRun(1100L + it, 30L + it * 3, 0.0200, 0.0210, high, Terrain.UNKNOWN) to Stratum.ZONE_1_2 } +
            (0 until 6).map { efRun(1200L + it, 2L + it * 3, 0.0220, 0.0230, high, Terrain.UNKNOWN) to Stratum.ZONE_1_2 }
        val unknownTrend = EfIndex.trend(unknown, Stratum.ZONE_1_2, today, 28, terrainAware = true)
        assertEquals(Terrain.UNKNOWN, unknownTrend.cohort)
        assertEquals(12, unknownTrend.nA + unknownTrend.nB)
    }

    @Test
    fun `comparable runs only match the same terrain class and unknown is never road`() {
        fun profile(id: Long, surface: Terrain) = RunProfile(
            activityId = id, date = today.minusDays(id), sessionType = SessionType.STEADY, isTrainer = false,
            distanceMeters = 10000.0, movingSeconds = 3000, terrain = TerrainClass.FLAT, elevationPerKm = 10.0,
            hasHr = true, avgHr = 145.0, zone = 2, tempC = 12.0, startLat = null, startLon = null,
            eligible = true, gapSpeed = null, efWindow = 0.02, driftPct = null, surface = surface,
        )
        val ref = profile(1, Terrain.ROAD)
        val others = listOf(
            ref,
            profile(2, Terrain.ROAD),
            profile(3, Terrain.ROAD),
            profile(7, Terrain.ROAD),
            profile(4, Terrain.TRAIL),
            profile(5, Terrain.MIXED),
            profile(6, Terrain.UNKNOWN),
        )
        val result = ComparableRuns.find(ref, others)
        assertTrue(result.enough)
        assertEquals(setOf(2L, 3L, 7L), result.matches.map { it.run.activityId }.toSet())
        assertTrue(result.matches.all { it.run.surface == Terrain.ROAD })
        assertEquals(3, result.excluded[ExclusionReason.SURFACE])

        // A single trail match is not enough, and the reason names terrain instead of silently mixing.
        val sparse = ComparableRuns.find(ref, listOf(ref, profile(2, Terrain.TRAIL), profile(3, Terrain.MIXED)))
        assertFalse(sparse.enough)
        assertTrue(sparse.message!!.contains("te weinig vergelijkbare runs"))
        assertTrue(sparse.message!!.contains("ondergrond"))
    }

    @Test
    fun `a high-quality cohort from different terrain classes falls back to ordinary EF`() {
        val roads = obs(4, high, 0.020, 0.022, Terrain.ROAD)
        val trails = obs(4, high, 0.022, 0.024, Terrain.TRAIL)
        val s = TerrainComparison.select(roads + trails, true)
        assertEquals(ComparisonMetric.ORDINARY_EF, s.metric)
        assertEquals(TerrainComparison.MIXED_TERRAIN, s.fallbackReason)
        assertTrue(TerrainComparison.describe(s).contains("verschillende terreinklassen"))
    }

    @Test
    fun `an ignored run keeps its ordinary EF in the cohort but sends the whole cohort back to ordinary EF`() {
        val ignored = ElevationAssessment(ElevationQuality.HIGH, false, listOf(ElevationGate.MANUAL_IGNORE), 5.0)
        val data = runs(0.0200, 0.0220, 0.0221, high).toMutableList()
        data[3] = data[3].first.copy(elevationAssessment = ignored) to Stratum.ZONE_1_2
        val terrain = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28, terrainAware = true)
        assertEquals(ComparisonMetric.ORDINARY_EF, terrain.metric)
        assertEquals(EfVerdict.Status.IMPROVED, terrain.status)
        assertEquals(6, terrain.nA)
    }

    // ---------------------------------------------------------------- run comparison and consistency

    private fun cmp(id: Long, ef: Double, gap: Double?, a: ElevationAssessment?, hilly: Boolean) = ComparedRun(
        id, SessionType.STEADY, false, 10000.0, 3300, 145.0, if (hilly) TerrainClass.HILLY else TerrainClass.FLAT, null, null, ef, 145.0, null,
        2400.0, null, null, null, steadyEfGap = gap, elevationAssessment = a,
    )

    @Test
    fun `run comparison picks GAP-EF for a HIGH cohort and does not mistake a hilly route for a better run`() {
        val runs = listOf(cmp(1, 0.0200, 0.0221, high, true), cmp(2, 0.0222, 0.0222, high, false))
        val off = RunComparison.compare(runs).aspect(RunComparison.CompareAspect.EFFICIENCY)
        assertEquals(ComparisonMetric.ORDINARY_EF, off.metric)
        val on = RunComparison.compare(runs, true).aspect(RunComparison.CompareAspect.EFFICIENCY)
        assertEquals(ComparisonMetric.GAP_EF, on.metric)
        assertEquals(0.0221, on.values.getValue(1), 1e-12)
        assertEquals(2, on.eligibleGap)
    }

    @Test
    fun `a trail run adds the technical terrain caution and forces ordinary EF`() {
        val trailA = ElevationGate.assess(stream(profile = climb), trail = true)
        val runs = listOf(cmp(1, 0.0200, 0.0221, high, true).copy(gapSpeed = 3.0), cmp(2, 0.0222, 0.0222, trailA, false).copy(gapSpeed = 3.1, surface = Terrain.TRAIL, technicality = Technicality.UNKNOWN))
        val result = RunComparison.compare(runs, true)
        assertTrue(RunComparison.Caution.TECHNICAL_TERRAIN in result.aspect(RunComparison.CompareAspect.GAP).cautions)
        val eff = result.aspect(RunComparison.CompareAspect.EFFICIENCY)
        assertTrue(RunComparison.Caution.TECHNICAL_TERRAIN in eff.cautions)
        assertEquals(ComparisonMetric.ORDINARY_EF, eff.metric)
    }

    @Test
    fun `run comparison marks a mixed terrain selection and never treats UNKNOWN as ROAD`() {
        val road = cmp(1, 0.0200, 0.0210, high, false).copy(surface = Terrain.ROAD)
        val unknown = cmp(2, 0.0220, 0.0230, high, false).copy(surface = Terrain.UNKNOWN)
        val result = RunComparison.compare(listOf(road, unknown), true)
        assertEquals(false, result.comparability.checks.getValue(RunComparison.Check.SAME_GROUND))
        assertTrue(RunComparison.Caution.SURFACE in result.aspect(RunComparison.CompareAspect.EFFICIENCY).cautions)
        assertEquals(ComparisonMetric.ORDINARY_EF, result.aspect(RunComparison.CompareAspect.EFFICIENCY).metric)
        assertEquals(TerrainComparison.MIXED_TERRAIN, result.aspect(RunComparison.CompareAspect.EFFICIENCY).fallbackReason)
    }

    @Test
    fun `run comparison and trend select the same metric for the same observations`() {
        val scenarios = listOf(
            "all high" to Triple(high, high, true),
            "mixed" to Triple(high, medium, true),
            "unknown" to Triple(null, null, false),
            "flat" to Triple(flatHigh, flatHigh, true),
        )
        for ((name, s) in scenarios) {
            val a = s.first
            val b = s.second
            val gapAvail = s.third
            val trendRuns = (0 until 6).map { efRun(it + 1L, 30L + it * 3, 0.02, if (gapAvail) 0.021 else null, a) to Stratum.ZONE_1_2 } +
                (0 until 6).map { efRun(100L + it, 2L + it * 3, 0.021, if (gapAvail) 0.021 else null, if (it == 0) b else a) to Stratum.ZONE_1_2 }
            val trend = EfIndex.trend(trendRuns, Stratum.ZONE_1_2, today, 28, terrainAware = true)
            val compared = (trendRuns.map { it.first }).take(12).mapIndexed { i, r -> cmp(r.activityId, r.ef, r.efGap, r.elevationAssessment, i % 2 == 0) }
            val result = RunComparison.compare(compared, true).aspect(RunComparison.CompareAspect.EFFICIENCY)
            assertEquals(trend.metric, result.metric, name)
            assertEquals(trend.mixedAvailability, result.mixedAvailability, name)
            assertEquals(trend.fallbackReason, result.fallbackReason, name)
        }
    }

    @Test
    fun `the verdict never mixes metrics and outputs are finite`() {
        val data = runs(0.0200, 0.0220, 0.0221, high)
        for (on in listOf(false, true)) {
            val t = EfIndex.trend(data, Stratum.ZONE_1_2, today, 28, terrainAware = on)
            listOfNotNull(t.pooledA, t.pooledB, t.medianEfA, t.medianEfB, t.changePct).forEach { assertTrue(it.isFinite()) }
            assertNotNull(t.pooledA)
        }
        assertNull(EfIndex.trend(emptyList(), Stratum.ZONE_1_2, today, 28, terrainAware = true).pooledA)
    }
}
