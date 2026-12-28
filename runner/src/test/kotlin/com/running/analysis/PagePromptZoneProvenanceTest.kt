package com.running.analysis

import com.running.config.GarminProperties
import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.domain.GarminSource
import com.running.garmin.spi.GarminRepository
import com.running.physiology.ManualValue
import com.running.physiology.PhysiologyParameter
import com.running.physiology.ZoneMethod
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** AUD-11: the training prompt labels Garmin zones as Garmin's setting and app zones as app estimates. */
class PagePromptZoneProvenanceTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC)

    private fun start(daysAgo: Long) = ZonedDateTime.parse("2026-12-07T09:00:00Z").minusDays(daysAgo)

    private fun history(): List<Activity> = (0 until 8).map { i ->
        val daysAgo = 1L + i * 2
        val km = if (i % 4 == 0) 18.0 else 8.0
        Fixtures.run(i + 1L, start(daysAgo), km * 1000, (if (km > 10) 90 else 45) * 60, hr = 145.0, maxHr = 175.0)
    }

    private fun service(
        garminZones: List<GarminHeartRateZones>,
        zoneMethod: ZoneMethod?,
        manualMaxHr: Int? = null,
    ): PagePromptService {
        val repo: ActivityRepository = FakeActivityRepository(history())
        val garmin = mock(GarminRepository::class.java)
        `when`(garmin.findHeartRateZones()).thenReturn(garminZones)
        val overrides = mock(PhysiologyOverrides::class.java)
        `when`(overrides.zoneMethod()).thenReturn(zoneMethod)
        if (manualMaxHr != null) {
            `when`(overrides.manualValue(PhysiologyParameter.MAX_HR)).thenReturn(
                ManualValue(PhysiologyParameter.MAX_HR, manualMaxHr.toDouble(), Instant.parse("2026-12-01T10:00:00Z")),
            )
        }
        val props = GarminProperties()
        val perf = PerformanceService(repo, garmin, props, clock, overrides)
        val recovery = RecoveryService(garmin, overrides, props, clock)
        val load = LoadService(repo, garmin, perf, recovery, props, clock, overrides)
        val painService = PainService(PainRepositoryStub(), load)
        val physiology = PhysiologyService(repo, garmin, overrides, perf, clock)
        val ai = AiAnalysisService(repo, PeriodComparisonService(repo), recovery, props, null, null, garmin, overrides)
        return PagePromptService(
            ai = ai,
            loadService = load,
            recoveryService = recovery,
            performanceService = perf,
            patternService = mock(PatternService::class.java),
            raceService = mock(RaceService::class.java),
            painService = painService,
            deviationService = mock(DeviationService::class.java),
            planService = mock(PlanService::class.java),
            weeklyService = mock(WeeklyPlanningService::class.java),
            recommendation = mock(DailyRecommendationService::class.java),
            blockService = mock(BlockService::class.java),
            physiologyService = physiology,
            garminProperties = props,
            activityRepository = repo,
        )
    }

    private class PainRepositoryStub : com.running.pain.PainRepository {
        override fun findAll() = emptyList<com.running.pain.PainEntry>()
        override fun findBetween(from: java.time.LocalDate, to: java.time.LocalDate) = emptyList<com.running.pain.PainEntry>()
        override fun save(
            date: java.time.LocalDate,
            spot: com.running.pain.PainSpot,
            severity: Int,
            trend: com.running.pain.PainTrend?,
            whenItHurts: com.running.pain.PainWhen?,
            note: String?,
        ): com.running.pain.PainEntry = error("not used")
        override fun delete(id: Long) = Unit
    }

    private val garminZones = listOf(
        GarminHeartRateZones("RUNNING", "LT", 50, 170, 120, 140, 155, 170, 183, 190, GarminSource("test", null, "test")),
    )

    @Test
    fun `garmin HR zones keep their Garmin source and are not tagged as an app estimate`() {
        val p = service(garminZones, ZoneMethod.GARMIN).build(PromptPage.ACTIVITY, mapOf("id" to "5"))!!
        val hrLine = p.text.lines().first { it.startsWith("- Hartslagzones") }
        assertTrue(hrLine.contains("Garmin-zones"), hrLine)
        assertTrue(hrLine.contains("Garmin"), hrLine)
        assertFalse(hrLine.contains("[app-schatting]"), hrLine)
        p.text.lines().filter { it.startsWith("- Tempozones") }.forEach { line ->
            assertTrue(line.contains("onbekend") || line.contains("[app-schatting]"), line)
        }
        assertFalse(p.text.contains("Zones die de app gebruikt [app-schatting]:"))
        assertTrue(p.text.contains("Zones die de app gebruikt:"))
    }

    @Test
    fun `next training prompt uses the same app zones as the physiology page`() {
        val repo: ActivityRepository = FakeActivityRepository(history())
        val garmin = mock(GarminRepository::class.java)
        `when`(garmin.findHeartRateZones()).thenReturn(garminZones)
        val overrides = mock(PhysiologyOverrides::class.java)
        `when`(overrides.zoneMethod()).thenReturn(ZoneMethod.GARMIN)
        val props = GarminProperties()
        val perf = PerformanceService(repo, garmin, props, clock, overrides)
        val recovery = RecoveryService(garmin, overrides, props, clock)
        val physiology = PhysiologyService(repo, garmin, overrides, perf, clock)
        val ai = AiAnalysisService(
            repo, PeriodComparisonService(repo), recovery, props, null, null, garmin, overrides,
            physiologyService = physiology,
        )
        val p = ai.buildNextTrainingPrompt(NextTrainingParams(distanceKm = 12.0))
        assertTrue(p.contains("Zones die de app gebruikt"))
        assertTrue(p.contains("- Hartslagzones"), p)
        assertTrue(p.contains("Aanbevolen hartslagbereiken (bpm), aansluitend bij de zones die de app hieronder gebruikt"))
        assertFalse(p.contains("De max. hartslag hieronder is een app-schatting"))
    }

    @Test
    fun `app max-HR zones are marked as an app estimate`() {
        val p = service(emptyList(), ZoneMethod.PCT_MAX, manualMaxHr = 190).build(PromptPage.ACTIVITY, mapOf("id" to "5"))!!
        val hrLine = p.text.lines().first { it.startsWith("- Hartslagzones") }
        assertTrue(hrLine.contains("[app-schatting]"), hrLine)
        assertTrue(hrLine.contains("% van de max-HR"), hrLine)
    }
}
