package com.running.analysis

import com.running.config.GarminProperties
import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.domain.GarminSource
import com.running.garmin.spi.GarminRepository
import com.running.race.LoggedPrediction
import com.running.race.PredictionLogRepository
import com.running.race.RaceGoal
import com.running.race.RaceGoalRepository
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.strava.domain.SyncStatus
import com.running.strava.spi.ActivityRepository
import com.running.tenant.TenantContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * IMP-02: the aggregate analyses (performance report, load base, race overview) are cached per tenant, day and data
 * revision; changing parameters gets its own entry, a write recomputes, and tenants never share entries.
 */
class AggregateCacheTest {
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @AfterEach
    fun clearSharedBaselines() {
        listOf(null, "anna", "wout").forEach { PersonalBaselines.evict(it) }
    }

    private class GarminStub : GarminRepository by mock(GarminRepository::class.java) {
        override fun findHeartRateZones() = listOf(
            GarminHeartRateZones("RUNNING", "LT", 50, 170, 120, 140, 155, 170, 183, 190, GarminSource("test", null, "test")),
        )
    }

    private class NoGoals : RaceGoalRepository {
        override fun findAll(): List<RaceGoal> = emptyList()
        override fun save(distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal = error("unused")
        override fun update(id: Long, distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal? = null
        override fun delete(id: Long) = Unit
    }

    private class NoLog : PredictionLogRepository {
        override fun record(entries: List<LoggedPrediction>) = Unit
        override fun findAll(): List<LoggedPrediction> = emptyList()
    }

    private class CountingRepo(
        private val revision: DataRevision,
        activities: Map<String?, List<Activity>>,
        streams: Map<String?, Map<Long, ActivityStream>>,
    ) : ActivityRepository {
        private val store = HashMap<String?, MutableMap<Long, Activity>>()
        private val streamStore = HashMap<String?, MutableMap<Long, ActivityStream>>()
        var findAllCalls = 0
            private set
        val streamReads = HashMap<String?, Int>()

        init {
            activities.forEach { (tenant, list) -> store[tenant] = list.associateBy { it.id }.toMutableMap() }
            streams.forEach { (tenant, map) -> streamStore[tenant] = map.toMutableMap() }
        }

        private fun tenant() = TenantContext.current()

        override fun save(activity: Activity) {
            store.getOrPut(tenant()) { mutableMapOf() }[activity.id] = activity
            revision.bump()
        }

        override fun saveAll(activities: List<Activity>) {
            val target = store.getOrPut(tenant()) { mutableMapOf() }
            activities.forEach { target[it.id] = it }
            if (activities.isNotEmpty()) revision.bump()
        }

        override fun saveStreams(activityId: Long, streams: ActivityStream) {
            streamStore.getOrPut(tenant()) { mutableMapOf() }[activityId] = streams
            revision.bump()
        }

        override fun saveLaps(activityId: Long, laps: List<Lap>) {
            revision.bump()
        }

        override fun findById(id: Long): Activity? = store[tenant()]?.get(id)
        override fun findStreams(activityId: Long): ActivityStream? {
            streamReads[tenant()] = (streamReads[tenant()] ?: 0) + 1
            return streamStore[tenant()]?.get(activityId)
        }
        override fun findLaps(activityId: Long): List<Lap> = emptyList()
        override fun findLapsForActivities(activityIds: Collection<Long>): Map<Long, List<Lap>> = activityIds.associateWith { emptyList() }
        override fun findAll(after: ZonedDateTime?): List<Activity> {
            findAllCalls++
            return store[tenant()].orEmpty().values.filter { after == null || it.startDate.isAfter(after) }
        }
        override fun findAllIds(): Set<Long> = store[tenant()].orEmpty().keys.toSet()
        override fun findLatestActivityTimestamp(): ZonedDateTime? = store[tenant()].orEmpty().values.maxOfOrNull { it.startDate }
        override fun getSyncStatus(): SyncStatus = SyncStatus(null, null, store[tenant()].orEmpty().size, false)
        override fun updateSyncStatus(lastActivityId: Long?, lastSyncAt: ZonedDateTime) = Unit
    }

    private fun stream(seconds: Int, meters: Double, hr: Int = 150): ActivityStream {
        val time = (0..seconds).toList()
        val distance = time.map { (meters * it / seconds).toFloat() }
        return ActivityStream(time, distance, null, null, time.map { hr }, null, null, null, null)
    }

    private fun overrides(): PhysiologyOverrides {
        val m = mock(PhysiologyOverrides::class.java)
        org.mockito.Mockito.`when`(m.restingHr()).thenReturn(null)
        return m
    }

    private fun activity(distance: Double = 8012.5, time: Int = 2698, name: String = "Middagloop") = Fixtures.run(
        42, ZonedDateTime.parse("2026-12-19T10:00:00Z"), distance, time, hr = 150.0, workoutType = 1,
    ).copy(name = name, maxHeartrate = 170f)

    private class Services(val perf: PerformanceService, val load: LoadService, val race: RaceService)

    private fun services(repo: ActivityRepository, revision: DataRevision): Services {
        val garmin = GarminStub()
        val props = GarminProperties()
        val overrides = overrides()
        val perf = PerformanceService(repo, garmin, props, clock, overrides, dataRevision = revision)
        val recovery = RecoveryService(garmin, overrides, props, clock)
        val load = LoadService(repo, garmin, perf, recovery, props, clock, overrides, revision)
        val race = RaceService(
            repo, garmin, BestEffortService(repo, revision), perf, load, recovery,
            NoGoals(), NoLog(), props, clock, overrides, dataRevision = revision,
        )
        return Services(perf, load, race)
    }

    private fun repo(revision: DataRevision, tenant: String? = null, activity: Activity = activity()): CountingRepo =
        CountingRepo(
            revision,
            mapOf(tenant to listOf(activity)),
            mapOf(tenant to mapOf(42L to stream(activity.movingTime, activity.distance.toDouble()))),
        )

    @Test
    fun `warm performance report, load base and race overview are reused without touching the repository again`() {
        val revision = DataRevision()
        val repository = repo(revision)
        val services = services(repository, revision)

        val report = services.perf.report()
        val callsAfterReport = repository.findAllCalls
        assertSame(report, services.perf.report(), "the unchanged performance report is served from the cache")
        assertEquals(callsAfterReport, repository.findAllCalls)

        val snapshot = services.load.snapshot()
        val callsAfterSnapshot = repository.findAllCalls
        val snapshotAgain = services.load.snapshot()
        assertEquals(callsAfterSnapshot, repository.findAllCalls, "the unchanged load base is served from the cache")
        assertEquals(snapshot.sessions, snapshotAgain.sessions)
        assertEquals(snapshot.overview.acute, snapshotAgain.overview.acute)

        val overview = services.race.overview()
        val callsAfterOverview = repository.findAllCalls
        assertSame(overview, services.race.overview(), "the unchanged race overview is served from the cache")
        assertEquals(callsAfterOverview, repository.findAllCalls)
    }

    @Test
    fun `zone preference and performance windows each get their own cached report`() {
        val revision = DataRevision()
        val services = services(repo(revision), revision)

        val garmin = services.perf.report("garmin", PerformanceWindows.DEFAULT)
        val app = services.perf.report("app", PerformanceWindows.DEFAULT)
        val other = services.perf.report(null, PerformanceWindows.DEFAULT.copy(trendDays = 30))

        assertNotSame(garmin, app)
        assertNotEquals(garmin.zoneNote, app.zoneNote)
        assertEquals(30, other.windows.trendDays)
        assertSame(garmin, services.perf.report("garmin", PerformanceWindows.DEFAULT))
        assertSame(app, services.perf.report("app", PerformanceWindows.DEFAULT))
        assertSame(other, services.perf.report(null, PerformanceWindows.DEFAULT.copy(trendDays = 30)))
    }

    @Test
    fun `a write invalidates the cached aggregates and the next request recomputes from stored data`() {
        val revision = DataRevision()
        val repository = repo(revision)
        val services = services(repository, revision)

        val beforeReport = services.perf.report()
        val beforeSnapshot = services.load.snapshot()
        val beforeOverview = services.race.overview()
        assertEquals(2698, beforeReport.recent.first().a.movingSeconds)
        assertEquals(8012.5, beforeSnapshot.sessions.single().distanceMeters, 0.0)

        val edited = activity(distance = 3000.0, time = 1000, name = "Middagloop (ingekort)")
        repository.save(edited)
        repository.saveStreams(42, stream(1000, 3000.0))

        val afterReport = services.perf.report()
        val afterSnapshot = services.load.snapshot()
        val afterOverview = services.race.overview()
        assertNotSame(beforeReport, afterReport)
        assertEquals(1000, afterReport.recent.first().a.movingSeconds)
        assertEquals("Middagloop (ingekort)", afterReport.recent.first().a.name)
        assertEquals(3000.0, afterSnapshot.sessions.single().distanceMeters, 0.0)
        assertEquals(1000, afterSnapshot.sessions.single().movingSeconds)
        assertNotSame(beforeOverview, afterOverview)
        assertEquals(3000.0, afterOverview.anchors.first().distanceMeters, 0.0)
    }

    @Test
    fun `the aggregate caches stay isolated per tenant and a write in one tenant leaves the other cached`() {
        val revision = DataRevision()
        val repository = CountingRepo(
            revision,
            mapOf("anna" to listOf(activity(distance = 8012.5)), "wout" to listOf(activity(distance = 7000.0))),
            mapOf(
                "anna" to mapOf(42L to stream(2698, 8012.5)),
                "wout" to mapOf(42L to stream(2698, 7000.0)),
            ),
        )
        val services = services(repository, revision)

        val annaReport = TenantContext.asTenant("anna") { services.perf.report() }
        val woutReport = TenantContext.asTenant("wout") { services.perf.report() }
        assertEquals(8012.5, annaReport.recent.first().a.distanceMeters, 0.0)
        assertEquals(7000.0, woutReport.recent.first().a.distanceMeters, 0.0)

        val annaSnapshot = TenantContext.asTenant("anna") { services.load.snapshot() }
        val woutSnapshot = TenantContext.asTenant("wout") { services.load.snapshot() }
        assertEquals(8012.5, annaSnapshot.sessions.single().distanceMeters, 0.0)
        assertEquals(7000.0, woutSnapshot.sessions.single().distanceMeters, 0.0)

        TenantContext.asTenant("wout") { repository.save(activity(distance = 3000.0, time = 1000)) }

        assertSame(annaReport, TenantContext.asTenant("anna") { services.perf.report() })
        assertSame(annaSnapshot.sessions, TenantContext.asTenant("anna") { services.load.snapshot() }.sessions)
        assertEquals(1000, TenantContext.asTenant("wout") { services.perf.report() }.recent.first().a.movingSeconds)
        assertEquals(3000.0, TenantContext.asTenant("wout") { services.load.snapshot() }.sessions.single().distanceMeters, 0.0)
    }

    @Test
    fun `performance parameters still produce the same numbers with the cache enabled`() {
        val revision = DataRevision()
        val services = services(repo(revision), revision)

        val first = services.perf.report()
        val second = services.perf.report()
        assertEquals(first.efPoints, second.efPoints)
        assertEquals(first.fitness, second.fitness)
        assertEquals(first.consistency, second.consistency)
        assertEquals(first.hrr, second.hrr)
    }
}
