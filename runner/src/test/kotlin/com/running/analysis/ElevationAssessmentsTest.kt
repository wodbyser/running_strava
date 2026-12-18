package com.running.analysis

import com.running.settings.db.AppSettingEntity
import com.running.settings.db.AppSettingJpaRepository
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.EfficiencyFactor
import com.running.strava.analysis.performance.ElevationGate
import com.running.strava.analysis.performance.RunComparison
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Optional

class ElevationAssessmentsTest {
    private class CountingRepository(activities: List<Activity>, streams: Map<Long, ActivityStream>) : com.running.strava.spi.ActivityRepository by FakeActivityRepository(activities, streams = streams) {
        private val delegate = FakeActivityRepository(activities, streams = streams)
        var streamReads = 0
        override fun findStreams(activityId: Long): ActivityStream? {
            streamReads++
            return delegate.findStreams(activityId)
        }
    }

    private fun settings(on: Boolean): TerrainSettings {
        val rows = linkedMapOf<String, AppSettingEntity>()
        val repo = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AppSettingJpaRepository::class.java)) { _, m, args ->
            when (m.name) {
                "findAll" -> rows.values.toList()
                "findById" -> Optional.ofNullable(rows[args[0] as String])
                "existsById" -> rows.containsKey(args[0] as String)
                "save" -> (args[0] as AppSettingEntity).also { rows[it.key] = it }
                "deleteById" -> { rows.remove(args[0] as String); null }
                else -> error("unexpected ${m.name}")
            }
        } as AppSettingJpaRepository
        return TerrainSettings(repo).also { it.setEnabled(on, acknowledgeUnvalidated = true) }
    }

    private fun stream(speed: Double, pct: Double, hr: Int = 150): ActivityStream {
        val t = (0..2400).toList()
        val dist = t.map { (it * speed).toFloat() }
        val alt = dist.map { (100.0 + it * pct / 100.0).toFloat() }
        return ActivityStream(t, dist, null, alt, t.map { hr + if (it % 2 == 0) -1 else 1 }, null, null, t.map { pct.toFloat() }, null)
    }

    private fun run(id: Long, daysAgo: Long, speed: Double) =
        Fixtures.run(id, ZonedDateTime.parse("2026-10-30T08:00:00Z").minusDays(daysAgo), speed * 2400, 2400, hr = 150.0, maxHr = 190.0)

    private val a = DateRange(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 10, 5))
    private val b = DateRange(LocalDate.of(2026, 10, 6), LocalDate.of(2026, 10, 30))

    private fun fixture(): Pair<List<Activity>, Map<Long, ActivityStream>> {
        val earlier = (0 until 6).map { run(1L + it, 32L + it * 3, 2.8) }
        val recent = (0 until 6).map { run(100L + it, 2L + it * 3, 3.0) }
        val streams = earlier.associate { it.id to stream(2.8, 3.0) } + recent.associate { it.id to stream(3.0, 0.0) }
        return earlier + recent to streams
    }

    @Test
    fun `gap sample uses the summary distance, time and heart rate scaled by the stream factor`() {
        val (runs, streams) = fixture()
        val s = settings(true)
        val repo = CountingRepository(runs, streams)
        val assessments = ElevationAssessments(repo, s)
        for (r in runs) {
            val summary = EfficiencyFactor.pooled(listOf(EfficiencyFactor.Sample(r.distance.toDouble(), r.movingTime.toDouble(), r.averageHeartrate!!.toDouble())))!!
            val factor = assessments.of(r).gapDistanceFactor!!
            if (r.id >= 100) assertEquals(summary, summary * factor, 1e-9 * summary, "flat run: factor ${factor}")
            else assertTrue(factor > 1.0, "climbing run: factor $factor")
        }
        val climbing = runs.first { it.id == 1L }
        val f = assessments.of(climbing).gapDistanceFactor!!
        val summary = EfficiencyFactor.pooled(listOf(EfficiencyFactor.Sample(climbing.distance.toDouble(), climbing.movingTime.toDouble(), 150.0)))!!
        val gap = EfficiencyFactor.pooled(listOf(EfficiencyFactor.Sample(climbing.distance.toDouble() * f, climbing.movingTime.toDouble(), 150.0)))!!
        assertEquals(summary * f, gap, 1e-9 * gap)
    }

    @Test
    fun `flag off reads no streams, monthly trend never reads streams, a second compare hits the cache`() {
        val (runs, streams) = fixture()
        val offRepo = CountingRepository(runs, streams)
        val off = PeriodComparisonService(offRepo, terrain = settings(false))
        off.compare(a, b)
        off.buildMonthlyTrend(runs)
        assertEquals(0, offRepo.streamReads)

        val repo = CountingRepository(runs, streams)
        val on = PeriodComparisonService(repo, terrain = settings(true))
        on.buildMonthlyTrend(runs)
        assertEquals(0, repo.streamReads, "monthly trend adds no stream reads")
        on.compare(a, b)
        val afterFirst = repo.streamReads
        assertTrue(afterFirst > 0)
        on.compare(a, b)
        assertEquals(afterFirst, repo.streamReads, "second compare is served from the cache")
    }

    @Test
    fun `the cache key follows the ignore override`() {
        val (runs, streams) = fixture()
        val s = settings(true)
        val assessments = ElevationAssessments(CountingRepository(runs, streams), s)
        val r = runs.first { it.id == 100L }
        assertFalse(ElevationGate.MANUAL_IGNORE in assessments.of(r).assessment.reasons)
        s.setIgnored(r.id, true)
        assertTrue(ElevationGate.MANUAL_IGNORE in assessments.of(r).assessment.reasons)
        s.setIgnored(r.id, false)
        assertFalse(ElevationGate.MANUAL_IGNORE in assessments.of(r).assessment.reasons)
    }

    @Test
    fun `a trail run with type Run is recognised through sport_type`() {
        val (runs, streams) = fixture()
        // A freshly synced Strava TrailRun has no stored terrain yet: the central classifier reads sport_type.
        val trail = runs.first { it.id == 100L }.copy(
            sportType = "TrailRun", terrain = null, technicality = null, terrainSource = null,
            terrainConfidence = null, terrainConfirmed = false,
        )
        val assessments = ElevationAssessments(CountingRepository(listOf(trail), streams), settings(true))
        val entry = assessments.of(trail)
        assertTrue(ElevationGate.TRAIL in entry.assessment.reasons, entry.assessment.reasons.toString())
        assertFalse(entry.assessment.usableForDecision)
        assertNotNull(entry.gapDistanceFactor)
    }

    @Test
    fun `run comparison cautions about technical terrain for a sport_type TrailRun`() {
        val (runs, streams) = fixture()
        val s = settings(true)
        val trailed = runs.map {
            if (it.id == 100L) it.copy(
                sportType = "TrailRun", terrain = null, technicality = null, terrainSource = null,
                terrainConfidence = null, terrainConfirmed = false,
            ) else it
        }
        val repo = FakeActivityRepository(trailed, streams = streams)
        val garmin = org.mockito.Mockito.mock(com.running.garmin.spi.GarminRepository::class.java)
        val service = PerformanceService(repo, garmin, com.running.config.GarminProperties(), java.time.Clock.systemUTC(), terrain = s)
        val result = RunComparisonService(service, TrainingRatingService(repo), repo, SessionKindService(repo, garmin))
            .compare(listOf(100L, 101L, 102L))!!.result.aspect(RunComparison.CompareAspect.EFFICIENCY)
        assertTrue(RunComparison.Caution.TECHNICAL_TERRAIN in result.cautions, result.cautions.toString())
    }
}
