package com.running.analysis

import com.running.config.GarminProperties
import com.running.explain.DeviationKind
import com.running.explain.Factor
import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.spi.GarminRepository
import com.running.load.DayLoad
import com.running.load.DayStatus
import com.running.load.LoadWindows
import com.running.load.RecoverySeries
import com.running.strava.domain.ActivityStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

class DeviationServiceTest {
    private val now = Instant.parse("2026-12-10T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 10)

    private class GarminStub : GarminRepository by mock(GarminRepository::class.java) {
        override fun findHeartRateZones(): List<GarminHeartRateZones> = emptyList()
    }

    private fun stream(seconds: Int, hr: Int): ActivityStream {
        val t = (0..seconds).toList()
        return ActivityStream(t, t.map { it * 3f }, null, null, t.map { hr + if (it % 2 == 0) -1 else 1 }, null, null, null, null)
    }

    private fun service(days: List<DayLoad> = emptyList()): DeviationService {
        val baselines = (0 until 6).map { i ->
            Fixtures.run(
                i + 1L, ZonedDateTime.parse("2026-12-10T10:00:00Z").minusDays(10L * (i + 1)),
                7200.0, 2400, hr = 145.0, maxHr = 190.0,
            )
        }
        val target = Fixtures.run(99, ZonedDateTime.parse("2026-12-10T10:00:00Z"), 7200.0, 2400, hr = 155.0, maxHr = 190.0)
        val runs = baselines + target
        val repo = FakeActivityRepository(runs, streams = runs.associate { it.id to stream(2400, if (it.id == 99L) 155 else 145) })
        val perf = PerformanceService(repo, GarminStub(), GarminProperties(), clock)
        val load = mock(LoadService::class.java)
        val snapshot = mock(LoadSnapshot::class.java)
        `when`(snapshot.sessions).thenReturn(emptyList())
        `when`(snapshot.days).thenReturn(days)
        `when`(snapshot.series).thenReturn(RecoverySeries(emptyMap(), emptyMap(), emptyMap(), emptyMap()))
        `when`(snapshot.hardIds).thenReturn(emptySet())
        `when`(snapshot.today).thenReturn(today)
        `when`(load.snapshot(LoadWindows.DEFAULT)).thenReturn(snapshot)
        return DeviationService(perf, load, repo)
    }

    /** A known day with a load, the only fields the deviation context reads. */
    private fun day(offset: Long, trimp: Double): DayLoad {
        val d = today.minusDays(offset)
        return DayLoad(d, trimp, trimp, 0.0, 0.0, 0, 1, 0, 0, 0.0, null, false, emptyList(), DayStatus.TRAINING)
    }

    private fun loadDays(acutePerDay: Double, basePerDay: Double): List<DayLoad> =
        (1L..7L).map { day(it, acutePerDay) } + (8L..35L).map { day(it, basePerDay) }

    @Test
    fun `the usual week excludes the seven days it is compared with`() {
        // 7 x 120 = 840/week against 28 x 100 = 700/week: +20 %. A baseline that includes the last seven days would
        // give only +14 % and stay under the 15 % threshold, so the explanation would silently disappear.
        val e = service(loadDays(acutePerDay = 120.0, basePerDay = 100.0)).explain(99)

        assertNotNull(e)
        val load = e!!.possible.filter { it.factor == Factor.LOAD }
        assertEquals(1, load.size)
        assertTrue(load.single().text.contains("20.0 %"), load.single().text)
    }

    @Test
    fun `a week with an unknown day gives no load excess`() {
        val withGap = loadDays(acutePerDay = 120.0, basePerDay = 100.0).filterNot { it.date == today.minusDays(4) }
        val e = service(withGap).explain(99)

        assertNotNull(e)
        assertTrue(e!!.possible.none { it.factor == Factor.LOAD })
    }

    @Test
    fun `a deviating run is explained against the own earlier runs`() {
        val e = service().explain(99)

        assertNotNull(e)
        assertTrue(e!!.deviating)
        assertEquals(DeviationKind.HR_AT_PACE, e.deviations.first().kind)
        assertEquals(6, e.comparableRuns)
    }

    @Test
    fun `an early run without five earlier runs is not judged`() {
        val e = service().explain(6)

        assertNotNull(e)
        assertFalse(e!!.judged)
        assertFalse(e.deviating)
    }

    @Test
    fun `the report lists only the deviating run of the window`() {
        val r = service().report()

        assertEquals(7, r.runsInWindow)
        assertEquals(1, r.deviatingRuns)
        assertEquals(99L, r.runs.first().activityId)
    }
}
