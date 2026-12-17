package com.running.analysis

import com.running.analysis.Fixtures.run
import com.running.strava.analysis.terrain.OsmPoint
import com.running.strava.analysis.terrain.OsmWay
import com.running.strava.analysis.terrain.OsmWaySource
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.strava.domain.SyncStatus
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

/** Small mutable repository: only the terrain fields and basic reads are used by [TerrainService]. */
private class MutableActivityRepository(initial: List<Activity>) : ActivityRepository {
    private val activities = initial.associateBy { it.id }.toMutableMap()
    private val streams = HashMap<Long, ActivityStream>()

    override fun save(activity: Activity) { activities[activity.id] = activity }
    override fun saveAll(activities: List<Activity>) = activities.forEach { save(it) }
    override fun saveStreams(activityId: Long, streams: ActivityStream) { this.streams[activityId] = streams }
    override fun saveLaps(activityId: Long, laps: List<Lap>) = Unit
    override fun findById(id: Long) = activities[id]
    override fun findStreams(activityId: Long) = streams[activityId]
    override fun findAll(after: ZonedDateTime?) = activities.values.filter { after == null || it.startDate.isAfter(after) }
    override fun findAllIds() = activities.keys.toSet()
    override fun findLaps(activityId: Long) = emptyList<Lap>()
    override fun findLapsForActivities(activityIds: Collection<Long>) = emptyMap<Long, List<Lap>>()
    override fun findLatestActivityTimestamp() = activities.values.maxOfOrNull { it.startDate }
    override fun getSyncStatus() = SyncStatus(null, null, activities.size, false)
    override fun updateSyncStatus(lastActivityId: Long?, lastSyncAt: ZonedDateTime) = Unit
    override fun updateTerrain(
        activityId: Long,
        terrain: Terrain?,
        technicality: Technicality?,
        source: TerrainSource?,
        confidence: com.running.strava.analysis.terrain.TerrainConfidence?,
        confirmed: Boolean,
    ): Boolean {
        val a = activities[activityId] ?: return false
        activities[activityId] = a.copy(
            terrain = terrain,
            technicality = technicality,
            terrainSource = source,
            terrainConfidence = confidence,
            terrainConfirmed = confirmed,
        )
        return true
    }
}

class TerrainServiceTest {
    private val plain = run(
        1, ZonedDateTime.parse("2026-10-20T08:00:00Z"), 10000.0, 3000, type = "Run",
        terrain = null, technicality = null, terrainSource = null, terrainConfidence = null, terrainConfirmed = false,
    ).copy(name = "Ochtendloop", sportType = "Run")

    private fun routeStream(count: Int = 20): ActivityStream {
        val latlng = (0 until count).map { listOf(50.0, 4.0 + it * 0.0002) }
        return ActivityStream(null, null, latlng, null, null, null, null, null, null)
    }

    private fun way(surface: String) = OsmWay(
        id = 1,
        highway = "footway",
        surface = surface,
        geometry = listOf(OsmPoint(50.0, 3.999), OsmPoint(50.0, 4.01)),
    )

    @Test
    fun `a plain Run without information is UNKNOWN and a manual TRAIL choice is stored as manual`() {
        val repo = MutableActivityRepository(listOf(plain))
        val service = TerrainService(repo)

        val before = service.classify(plain)
        assertEquals(Terrain.UNKNOWN, before.terrain)
        assertEquals(TerrainSource.NONE, before.source)
        assertNull(before.suggestion)

        assertTrue(service.setManual(1, Terrain.TRAIL, Technicality.NON_TECHNICAL))
        val stored = repo.findById(1)!!
        assertEquals(Terrain.TRAIL, stored.terrain)
        assertEquals(Technicality.NON_TECHNICAL, stored.technicality)
        assertEquals(TerrainSource.MANUAL, stored.terrainSource)
        assertTrue(stored.terrainConfirmed)

        val after = service.classify(stored)
        assertEquals(Terrain.TRAIL, after.terrain)
        assertEquals(Technicality.NON_TECHNICAL, after.technicality)
        assertEquals(TerrainSource.MANUAL, after.source)
        assertTrue(after.confirmed)
        assertEquals(Terrain.TRAIL, service.terrainOf(stored))
    }

    @Test
    fun `only a reliable map match is stored automatically, unreliable or missing data stays UNKNOWN`() {
        val repo = MutableActivityRepository(listOf(plain))
        repo.saveStreams(1, routeStream())
        val unreliable = TerrainService(repo, object : OsmWaySource {
            override fun waysNear(points: List<OsmPoint>) = emptyList<OsmWay>()
        })
        val failed = unreliable.detectFromRoute(repo.findById(1)!!)
        assertEquals(false, failed?.stored)
        assertEquals(Terrain.UNKNOWN, failed?.classification?.terrain)
        assertNull(repo.findById(1)!!.terrain, "an unreliable map check never writes a classification")

        val reliable = TerrainService(repo, object : OsmWaySource {
            override fun waysNear(points: List<OsmPoint>) = listOf(way("gravel"))
        })
        val result = reliable.detectFromRoute(repo.findById(1)!!)
        assertEquals(true, result?.stored)
        assertEquals(Terrain.TRAIL, result?.classification?.terrain)
        assertEquals(TerrainSource.OSM, result?.classification?.source)
        val stored = repo.findById(1)!!
        assertEquals(Terrain.TRAIL, stored.terrain)
        assertEquals(TerrainSource.OSM, stored.terrainSource)
        assertFalse(stored.terrainConfirmed)
    }

    @Test
    fun `a manual choice is never overwritten by a reliable route check`() {
        val repo = MutableActivityRepository(listOf(plain))
        repo.saveStreams(1, routeStream())
        val service = TerrainService(repo, object : OsmWaySource {
            override fun waysNear(points: List<OsmPoint>) = listOf(way("gravel"))
        })
        assertTrue(service.setManual(1, Terrain.ROAD, Technicality.NON_TECHNICAL))
        val result = service.detectFromRoute(repo.findById(1)!!)
        assertEquals(false, result?.stored)
        assertEquals(Terrain.ROAD, result?.classification?.terrain)
        assertEquals(TerrainSource.MANUAL, result?.classification?.source)
        assertEquals(Terrain.ROAD, repo.findById(1)!!.terrain)
        assertEquals(TerrainSource.MANUAL, repo.findById(1)!!.terrainSource)
    }

    @Test
    fun `a route check without GPS or with a route that cannot be matched leaves the classification unchanged`() {
        val repo = MutableActivityRepository(listOf(plain))
        val service = TerrainService(repo, object : OsmWaySource {
            override fun waysNear(points: List<OsmPoint>) = listOf(way("asphalt"))
        })
        // No stream at all.
        assertNull(service.detectFromRoute(repo.findById(1)!!))

        // Stream with GPS points far away from the map ways.
        val far = (0 until 20).map { listOf(51.0, 5.0 + it * 0.0002) }
        repo.saveStreams(1, ActivityStream(null, null, far, null, null, null, null, null, null))
        val result = service.detectFromRoute(repo.findById(1)!!)
        assertEquals(false, result?.stored)
        assertEquals(Terrain.UNKNOWN, result?.classification?.terrain)
        assertNull(repo.findById(1)!!.terrain)
    }
}
