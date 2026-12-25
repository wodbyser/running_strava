package com.running.analysis

import com.running.config.GarminProperties
import com.running.garmin.spi.GarminRepository
import com.running.pain.PainEntry
import com.running.pain.PainRepository
import com.running.pain.PainSpot
import com.running.pain.PainTrend
import com.running.pain.PainWhen
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** AUD-06: the recovery guardrail must match the pain journal that a page prompt actually contains. */
class PagePromptPainGuardrailTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 7)

    private class MemoryPain : PainRepository {
        val rows = mutableListOf<PainEntry>()
        override fun findAll() = rows.sortedByDescending { it.date }
        override fun findBetween(from: LocalDate, to: LocalDate) =
            rows.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }
        override fun save(date: LocalDate, spot: PainSpot, severity: Int, trend: PainTrend?, whenItHurts: PainWhen?, note: String?): PainEntry =
            PainEntry(rows.size + 1L, date, spot, severity, trend, whenItHurts, note).also { rows += it }
        override fun delete(id: Long) { rows.removeIf { it.id == id } }
    }

    private fun start(daysAgo: Long) = ZonedDateTime.parse("2026-12-07T09:00:00Z").minusDays(daysAgo)

    private fun history(): List<Activity> = (0 until 40).map { i ->
        val daysAgo = 1L + i * 2
        val km = if (i % 6 == 0) 18.0 else 8.0
        Fixtures.run(i + 1L, start(daysAgo), km * 1000, (if (km > 10) 90 else 45) * 60, hr = 145.0, maxHr = 175.0)
    }

    private fun service(pain: MemoryPain): PagePromptService {
        val repo: ActivityRepository = FakeActivityRepository(history())
        val garmin = mock(GarminRepository::class.java)
        val tokens = mock(PhysiologyOverrides::class.java)
        `when`(tokens.restingHr()).thenReturn(null)
        val props = GarminProperties()
        val perf = PerformanceService(repo, garmin, props, clock)
        val recovery = RecoveryService(garmin, tokens, props, clock)
        val load = LoadService(repo, garmin, perf, recovery, props, clock)
        val painService = PainService(pain, load)
        val ai = AiAnalysisService(repo, PeriodComparisonService(repo), recovery)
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
            physiologyService = mock(PhysiologyService::class.java),
            garminProperties = props,
            activityRepository = repo,
        )
    }

    @Test
    fun `Belasting with a recent pain entry includes it and does not deny pain data`() {
        val pain = MemoryPain().also {
            it.rows += PainEntry(1, today.minusDays(1), PainSpot.KNEE, 4, PainTrend.SAME, PainWhen.RUNNING, "zeurt bij traplopen")
        }
        val p = service(pain).build(PromptPage.LOAD, emptyMap())!!
        assertTrue(p.text.contains("Klachten in de laatste twee weken:"), p.text.take(4000))
        assertTrue(p.text.contains("knie"), p.text.lines().firstOrNull { it.contains("Klachten in de laatste") }.orEmpty())
        assertFalse(p.text.contains("GEEN weer, ziekte, pijn/klachten"), "the prompt contains pain journal data")
        assertTrue(p.text.contains("Pijn/klachten in deze prompt"))
        assertTrue(p.text.contains("Garmin-schattingen"))
    }

    @Test
    fun `Belasting without pain keeps the absence guardrail`() {
        val p = service(MemoryPain()).build(PromptPage.LOAD, emptyMap())!!
        assertFalse(p.text.contains("Klachten in de laatste twee weken:"))
        assertTrue(p.text.contains("Deze data bevat GEEN weer, ziekte, pijn/klachten,"))
    }

    @Test
    fun `Klachten contains the journal and keeps the non-diagnostic guardrail`() {
        val pain = MemoryPain().also {
            it.rows += PainEntry(1, today.minusDays(1), PainSpot.KNEE, 4, PainTrend.WORSE, PainWhen.REST, "zeurt bij traplopen")
        }
        val p = service(pain).build(PromptPage.PAIN, emptyMap())!!
        assertTrue(p.text.contains("KLACHTEN"))
        assertTrue(p.text.contains("zeurt bij traplopen"))
        assertTrue(p.text.contains("Pijn of klachten wegen zwaarder dan elke score."))
        assertTrue(p.text.contains("De app stelt geen diagnose en voorspelt geen blessure."))
        assertFalse(p.text.contains("GEEN weer, ziekte, pijn/klachten"))
        assertTrue(p.text.contains("Pijn/klachten in deze prompt"))
        assertTrue(p.text.contains("niet bepaalbaar uit deze data"))
    }
}
