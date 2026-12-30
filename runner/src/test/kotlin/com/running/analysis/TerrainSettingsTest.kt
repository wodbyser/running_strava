package com.running.analysis

import com.running.config.GarminProperties
import com.running.garmin.spi.GarminRepository
import com.running.settings.db.AppSettingEntity
import com.running.settings.db.AppSettingJpaRepository
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.performance.ComparisonMetric
import com.running.strava.analysis.performance.ElevationGate
import com.running.strava.analysis.performance.TerrainComparison
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.domain.ActivityStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Optional

class TerrainSettingsTest {
    private val clock = Clock.fixed(Instant.parse("2026-10-30T10:00:00Z"), ZoneOffset.UTC)

    private class GarminStub : GarminRepository by mock(GarminRepository::class.java) {
        override fun findHeartRateZones() = emptyList<com.running.garmin.domain.GarminHeartRateZones>()
    }

    /** In-memory stand-in for the `app_settings` table; only the methods [TerrainSettings] uses. */
    private fun fakeRepo(rows: MutableMap<String, AppSettingEntity> = linkedMapOf()): AppSettingJpaRepository =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AppSettingJpaRepository::class.java)) { _, m, args ->
            when (m.name) {
                "findAll" -> rows.values.toList()
                "findById" -> Optional.ofNullable(rows[args[0] as String])
                "existsById" -> rows.containsKey(args[0] as String)
                "save" -> (args[0] as AppSettingEntity).also { rows[it.key] = it }
                "deleteById" -> { rows.remove(args[0] as String); null }
                else -> error("unexpected ${m.name}")
            }
        } as AppSettingJpaRepository

    // ---------------------------------------------------------------- settings

    @Test
    fun `the flag is off by default, persists across instances and can be switched back off`() {
        val rows = linkedMapOf<String, AppSettingEntity>()
        val first = TerrainSettings(fakeRepo(rows))
        assertFalse(first.enabled())
        first.setEnabled(true, acknowledgeUnvalidated = true)
        assertTrue(first.enabled())
        assertTrue(TerrainSettings(fakeRepo(rows)).enabled(), "a restart reads the stored value")
        assertEquals(ElevationGate.VERSION, rows[TerrainSettings.UNVALIDATED_ACK_KEY]?.value)
        first.setEnabled(false)
        assertFalse(first.enabled())
        assertFalse(TerrainSettings(fakeRepo(rows)).enabled())
        assertTrue(rows.isEmpty(), "switching off leaves no trace")
    }

    @Test
    fun `enabling without the explicit unvalidated acknowledgement is refused and changes nothing`() {
        val rows = linkedMapOf<String, AppSettingEntity>()
        val s = TerrainSettings(fakeRepo(rows))
        assertThrows(IllegalArgumentException::class.java) { s.setEnabled(true) }
        assertThrows(IllegalArgumentException::class.java) { s.setEnabled(true, acknowledgeUnvalidated = false) }
        assertFalse(s.enabled())
        assertTrue(rows.isEmpty())
    }

    @Test
    fun `a legacy enabled row without acknowledgement stays off until confirmed for the current gate version`() {
        val rows = linkedMapOf(
            TerrainSettings.ENABLED_KEY to AppSettingEntity(TerrainSettings.ENABLED_KEY, "true", Instant.parse("2026-12-17T11:06:54Z")),
        )
        val legacy = TerrainSettings(fakeRepo(rows))
        assertFalse(legacy.enabled(), "a stored true row alone must not activate unvalidated GAP")
        legacy.setEnabled(true, acknowledgeUnvalidated = true)
        assertTrue(TerrainSettings(fakeRepo(rows)).enabled())
        assertEquals(ElevationGate.VERSION, rows[TerrainSettings.UNVALIDATED_ACK_KEY]?.value)
        // An acknowledgement of another gate version no longer counts as confirming this method.
        rows[TerrainSettings.UNVALIDATED_ACK_KEY] = AppSettingEntity(TerrainSettings.UNVALIDATED_ACK_KEY, "elevation-v1", Instant.now())
        assertFalse(TerrainSettings(fakeRepo(rows)).enabled())
        TerrainSettings(fakeRepo(rows)).setEnabled(false)
        assertTrue(rows.isEmpty())
    }

    @Test
    fun `existing databases without any settings row read as off, and a repository failure reads as off too`() {
        assertFalse(TerrainSettings(fakeRepo()).enabled())
        val broken = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AppSettingJpaRepository::class.java)) { _, _, _ -> error("no table") } as AppSettingJpaRepository
        assertFalse(TerrainSettings(broken).enabled())
        assertFalse(TerrainSettings(broken).ignored(1))
        assertNull(TerrainSettings(broken).defaultTerrain(), "a storage failure never invents a default")
    }

    @Test
    fun `new activities default to road non-technical until the owner changes or removes the default`() {
        val rows = linkedMapOf<String, AppSettingEntity>()
        val s = TerrainSettings(fakeRepo(rows))
        assertEquals(Terrain.ROAD, s.defaultTerrain(), "absent row means road for new activities")
        val stored = s.newActivityTerrain()!!
        assertEquals(Terrain.ROAD, stored.terrain)
        assertEquals(Technicality.NON_TECHNICAL, stored.technicality)
        assertEquals(TerrainSource.NONE, stored.source, "persisted as NONE to respect the existing terrain_source check constraint")
        assertFalse(stored.confirmed)

        s.setDefaultTerrain(Terrain.TRAIL)
        assertEquals(Terrain.TRAIL, TerrainSettings(fakeRepo(rows)).defaultTerrain())

        s.setDefaultTerrain(null)
        assertNull(s.defaultTerrain())
        assertNull(s.newActivityTerrain(), "an explicit no-default keeps unknown unknown")
        assertEquals(TerrainSettings.DEFAULT_TERRAIN_NONE, rows[TerrainSettings.DEFAULT_TERRAIN_KEY]?.value)
        assertNull(TerrainSettings(fakeRepo(rows)).defaultTerrain())
    }

    @Test
    fun `the ignore override is persisted per activity and removable`() {
        val rows = linkedMapOf<String, AppSettingEntity>()
        val s = TerrainSettings(fakeRepo(rows))
        s.setIgnored(7, true)
        assertTrue(s.ignored(7))
        assertFalse(s.ignored(8))
        assertEquals(setOf(7L), TerrainSettings(fakeRepo(rows)).ignoredIds())
        s.setIgnored(7, false)
        assertFalse(s.ignored(7))
        assertTrue(rows.isEmpty())
    }

    @Test
    fun `the cache signature changes with the flag and the override, and is empty-equivalent while off`() {
        val s = TerrainSettings(fakeRepo())
        assertEquals("off", s.cacheSignature(1))
        s.setEnabled(true, acknowledgeUnvalidated = true)
        val on = s.cacheSignature(1)
        s.setIgnored(1, true)
        val ignored = s.cacheSignature(1)
        assertTrue(on != "off" && on != ignored)
        s.setEnabled(false)
        assertEquals("off", s.cacheSignature(1))
    }

    // ---------------------------------------------------------------- services

    /** 1 Hz, 3 m/s-ish run with a recorded altitude and grade stream on a [pct] % constant slope. */
    private fun stream(speed: Double, pct: Double, hr: Int = 150, noise: Boolean = false): ActivityStream {
        val n = 2400
        val t = (0..n).toList()
        val dist = t.map { (it * speed).toFloat() }
        val alt = t.mapIndexed { i, _ -> (100.0 + dist[i] * pct / 100.0 + if (noise) (if (i % 2 == 0) 5.0 else -5.0) else 0.0).toFloat() }
        val grade = t.map { pct.toFloat() }
        return ActivityStream(t, dist, null, alt, t.map { hr + if (it % 2 == 0) -1 else 1 }, null, null, grade, null)
    }

    private data class Setup(val runs: List<com.running.strava.domain.Activity>, val streams: Map<Long, ActivityStream>)

    /** Earlier period: hilly (1.2 %) and slower. Recent period: flat and faster. Same heart rate. */
    private fun setup(noisy: Set<Long> = emptySet(), noElevation: Set<Long> = emptySet()): Setup {
        val earlier = (0 until 6).map { Fixtures.run(1L + it, ZonedDateTime.parse("2026-10-30T08:00:00Z").minusDays(32L + it * 3), 2.8 * 2400, 2400, hr = 150.0, maxHr = 190.0) }
        val recent = (0 until 6).map { Fixtures.run(100L + it, ZonedDateTime.parse("2026-10-30T08:00:00Z").minusDays(2L + it * 3), 3.0 * 2400, 2400, hr = 150.0, maxHr = 190.0) }
        val streams = (earlier.associate { it.id to stream(2.8, 1.2, noise = it.id in noisy) } + recent.associate { it.id to stream(3.0, 0.0, noise = it.id in noisy) })
            .mapValues { (id, s) -> if (id in noElevation) s.copy(altitude = null, gradeSmooth = null) else s }
        return Setup(earlier + recent, streams)
    }

    private fun perf(s: Setup, terrain: TerrainSettings?): PerformanceService =
        PerformanceService(FakeActivityRepository(s.runs, streams = s.streams), GarminStub(), GarminProperties(), clock, terrain = terrain)

    private fun bigTrend(r: PerformanceReport) = r.efTrends.filter { it.windowDays == 28 }.maxByOrNull { it.nA + it.nB }!!

    @Test
    fun `flag off produces the baseline report, flag on changes only the terrain-aware parts`() {
        val s = setup()
        val baseline = bigTrend(perf(s, null).report())
        val settings = TerrainSettings(fakeRepo())
        val service = perf(s, settings)
        val off = bigTrend(service.report())
        assertEquals(baseline, off)
        assertEquals(ComparisonMetric.ORDINARY_EF, off.metric)

        settings.setEnabled(true, acknowledgeUnvalidated = true)
        val on = bigTrend(service.report())
        assertEquals(ComparisonMetric.GAP_EF, on.metric, on.fallbackReason)
        assertEquals(6, on.eligibleGapA)
        assertEquals(6, on.eligibleGapB)
        assertTrue(Math.abs(on.changePct!!) < Math.abs(off.changePct!!), "terrain correction must shrink a change that was only terrain: ${on.changePct} vs ${off.changePct}")

        settings.setEnabled(false)
        assertEquals(baseline, bigTrend(service.report()), "switching off restores the baseline on the next refresh")
    }

    @Test
    fun `cached analyses are invalidated by the flag and by an ignore override`() {
        val s = setup()
        val settings = TerrainSettings(fakeRepo())
        val service = perf(s, settings)
        assertNull(service.allAnalyses().first().elevation)
        settings.setEnabled(true, acknowledgeUnvalidated = true)
        val first = service.allAnalyses().first()
        assertNotNull(first.elevation)
        assertTrue(first.elevation!!.usableForDecision, first.elevation.toString())
        settings.setIgnored(first.id, true)
        val ignored = service.allAnalyses().first { it.id == first.id }
        assertFalse(ignored.elevation!!.usableForDecision)
        assertTrue(ElevationGate.MANUAL_IGNORE in ignored.elevation!!.reasons)
        assertEquals(first.ef!!.ef, ignored.ef!!.ef, "ordinary EF is untouched by the override")
        assertEquals(first.ef!!.efGap, ignored.ef!!.efGap)
        settings.setIgnored(first.id, false)
        assertTrue(service.allAnalyses().first { it.id == first.id }.elevation!!.usableForDecision)
    }

    @Test
    fun `mixed quality in the cohort falls back as a whole to ordinary EF without dropping runs`() {
        val s = setup(noElevation = setOf(1L))
        val settings = TerrainSettings(fakeRepo()).also { it.setEnabled(true, acknowledgeUnvalidated = true) }
        val baseline = bigTrend(perf(s, null).report())
        val on = bigTrend(perf(s, settings).report())
        assertEquals(ComparisonMetric.ORDINARY_EF, on.metric)
        assertTrue(on.mixedAvailability)
        assertEquals(baseline.nA + baseline.nB, on.nA + on.nB)
        assertEquals(baseline.changePct, on.changePct)
        assertEquals(baseline.status, on.status)
    }

    @Test
    fun `an ignored run sends the whole cohort back to ordinary EF but is not deleted from it`() {
        val s = setup()
        val settings = TerrainSettings(fakeRepo()).also { it.setEnabled(true, acknowledgeUnvalidated = true); it.setIgnored(1, true) }
        val on = bigTrend(perf(s, settings).report())
        assertEquals(ComparisonMetric.ORDINARY_EF, on.metric)
        assertEquals(12, on.nA + on.nB)
    }

    @Test
    fun `period comparison, run comparison and trend agree on the metric and fall back together`() {
        val a = DateRange(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 10, 5))
        val b = DateRange(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 30))
        for ((name, s) in listOf("clean" to setup(), "mixed" to setup(noElevation = setOf(1L)), "noisy" to setup(noisy = setOf(2L)))) {
            val settings = TerrainSettings(fakeRepo()).also { it.setEnabled(true, acknowledgeUnvalidated = true) }
            val repo = FakeActivityRepository(s.runs, streams = s.streams)
            val service = PerformanceService(repo, GarminStub(), GarminProperties(), clock, terrain = settings)
            val trend = bigTrend(service.report())
            val period = PeriodComparisonService(repo, terrain = settings).compare(a, b)
            val runCmp = RunComparisonService(service, TrainingRatingService(repo), repo, SessionKindService(repo, GarminStub()))
                .compare(s.runs.map { it.id }.take(12))!!.result.aspect(com.running.strava.analysis.performance.RunComparison.CompareAspect.EFFICIENCY)
            assertEquals(trend.metric, period.easySelection.metric, name)
            assertEquals(trend.metric, runCmp.metric, name)
            assertEquals(trend.fallbackReason, period.easySelection.fallbackReason, name)
            assertEquals(trend.fallbackReason, runCmp.fallbackReason, name)
        }
    }

    @Test
    fun `period comparison is unchanged while the flag is off and changes only its metric when on`() {
        val s = setup()
        val repo = FakeActivityRepository(s.runs, streams = s.streams)
        val a = DateRange(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 10, 5))
        val b = DateRange(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 30))
        val baseline = PeriodComparisonService(repo).compare(a, b)
        val settings = TerrainSettings(fakeRepo())
        val off = PeriodComparisonService(repo, terrain = settings).compare(a, b)
        assertEquals(baseline, off)
        settings.setEnabled(true, acknowledgeUnvalidated = true)
        val on = PeriodComparisonService(repo, terrain = settings).compare(a, b)
        assertEquals(ComparisonMetric.GAP_EF, on.easySelection.metric, on.terrainNote)
        assertTrue(on.verdict.contains("GAP-EF"))
        assertTrue(Math.abs(on.easyEfChangePct!!) < Math.abs(off.easyEfChangePct!!))
        assertEquals(baseline.periodA.easyRunCount, on.periodA.easyRunCount)
        assertEquals(baseline.periodA.easyAvgPace, on.periodA.easyAvgPace, "raw pace is never replaced by GAP")
        assertEquals(TerrainComparison.FEATURE_OFF, off.easySelection.fallbackReason)
    }
}
