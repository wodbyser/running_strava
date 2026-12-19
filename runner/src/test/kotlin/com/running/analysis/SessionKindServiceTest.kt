package com.running.analysis

import com.running.garmin.domain.GarminHeartRateZones
import com.running.strava.analysis.terrain.Terrain
import com.running.garmin.spi.GarminRepository
import com.running.strava.domain.Lap
import com.running.strava.domain.SessionType
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.time.ZonedDateTime

class SessionKindServiceTest {
    private val start: ZonedDateTime = ZonedDateTime.parse("2026-10-30T08:00:00Z")

    private class GarminStub : GarminRepository by mock(GarminRepository::class.java) {
        override fun findHeartRateZones() = emptyList<GarminHeartRateZones>()
    }

    /** 6 x 800 m with 200 m recovery, so the app recognises an interval session. */
    private fun sixBy800(): List<Lap> {
        val rows = listOf(1000 to 350, 1000 to 345) + (1..6).flatMap { listOf(800 to 180, 200 to 90) } + listOf(1000 to 355)
        return rows.mapIndexed { i, (d, t) ->
            Lap(i.toLong(), null, t, t, start, 0, 0, d.toFloat(), d.toFloat() / t, 0f,
                if (d == 800) 172.4f else 140f, if (d == 800) 178f else 150f, 84f, i + 1, 0)
        }
    }

    @Test
    fun `every run gets its kind from its laps and a ride gets none`() {
        val race = Fixtures.run(1, start, 10_000.0, 3000, workoutType = 1)
        val intervals = Fixtures.run(2, start.minusDays(2), 10_000.0, 3600)
        val easy = Fixtures.run(3, start.minusDays(4), 10_000.0, 3600)
        val ride = Fixtures.run(4, start.minusDays(6), 30_000.0, 3600, type = "Ride")
        val repo = FakeActivityRepository(listOf(race, intervals, easy, ride), laps = mapOf(2L to sixBy800()))

        val kinds = SessionKindService(repo, GarminStub()).kinds(listOf(race, intervals, easy, ride))

        assertEquals(SessionType.RACE, kinds[1L])
        assertEquals(SessionType.INTERVAL, kinds[2L])
        assertEquals(SessionType.STEADY, kinds[3L])
        assertNull(kinds[4L])
        assertEquals(3, kinds.size)
    }

    @Test
    fun `the filter choices are labelled in Dutch with their counts and skip what does not occur`() {
        val options = SessionKindService(FakeActivityRepository(emptyList()), GarminStub())
            .options(listOf(SessionType.INTERVAL, SessionType.INTERVAL, SessionType.STEADY))

        assertEquals(listOf("interval" to "interval", "steady" to "rustig"), options.map { it.value to it.label })
        assertEquals(listOf(2, 1), options.map { it.count })
    }

    @Test
    fun `a kind from the URL is read case blind and an unknown value filters nothing`() {
        val service = SessionKindService(FakeActivityRepository(emptyList()), GarminStub())
        assertEquals(SessionType.INTERVAL, service.parse("INTERVAL"))
        assertEquals(SessionType.RACE, service.parse(" race "))
        assertNull(service.parse(""))
        assertNull(service.parse("onzin"))
        assertNull(service.parse(null))
        assertTrue(service.isTrail("TRAIL"))
        assertTrue(service.isTrail(" trail "))
        assertFalse(service.isTrail("interval"))
        assertFalse(service.isTrail(null))
    }

    @Test
    fun `trail runs are the runs with trail terrain, from the manual label first, and never a ride`() {
        val manual = Fixtures.run(1, start, 10_000.0, 3600, terrain = Terrain.TRAIL, terrainConfirmed = true)
        val road = Fixtures.run(2, start, 10_000.0, 3600, terrain = Terrain.ROAD, terrainConfirmed = true)
        // A Strava TrailRun is classified TRAIL by the same central verdict, without a manual label.
        val strava = Fixtures.run(3, start, 10_000.0, 3600, type = "TrailRun")
        val ride = Fixtures.run(4, start, 30_000.0, 3600, type = "Ride", terrain = Terrain.TRAIL, terrainConfirmed = true)
        val service = SessionKindService(FakeActivityRepository(listOf(manual, road, strava, ride)), GarminStub())

        assertEquals(setOf(1L, 3L), service.trailIds(listOf(manual, road, strava, ride)))
        val option = service.trailOption(2)!!
        assertEquals(SessionKindService.TRAIL, option.value)
        assertEquals("trail", option.label)
        assertEquals(2, option.count)
        assertNull(service.trailOption(0))
    }
}
