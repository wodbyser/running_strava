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
import com.running.strava.domain.StravaToken
import com.running.strava.domain.SyncStatus
import com.running.strava.spi.ActivityRepository
import com.running.strava.spi.StravaApiClient
import com.running.strava.spi.StravaTokenRepository
import com.running.strava.usecase.sync.impl.SyncStravaDataImpl
import com.running.tenant.TenantContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * IMP-01: once Strava sync updates/crops an existing activity, every derived analysis must be recomputed from the
 * stored data on the next call, without creating a new service instance. Also proves tenant isolation of the cache
 * revision: a write in one tenant never invalidates or leaks another tenant's cached result.
 */
class CacheInvalidationAfterSyncTest {
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val src = GarminSource("test", null, "test")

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

    /** In-memory repository per tenant whose writes, like [com.running.strava.db.ActivityRepositoryImpl], bump [DataRevision]. */
    private class MutableRepo(
        private val revision: DataRevision,
        activities: Map<String?, List<Activity>>,
        streams: Map<String?, Map<Long, ActivityStream>>,
    ) : ActivityRepository {
        private val store = HashMap<String?, MutableMap<Long, Activity>>()
        private val streamStore = HashMap<String?, MutableMap<Long, ActivityStream>>()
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
        override fun findAll(after: ZonedDateTime?): List<Activity> =
            store[tenant()].orEmpty().values.filter { after == null || it.startDate.isAfter(after) }
        override fun findAllIds(): Set<Long> = store[tenant()].orEmpty().keys.toSet()
        override fun findLatestActivityTimestamp(): ZonedDateTime? = store[tenant()].orEmpty().values.maxOfOrNull { it.startDate }
        override fun getSyncStatus(): SyncStatus = SyncStatus(null, null, store[tenant()].orEmpty().size, false)
        override fun updateSyncStatus(lastActivityId: Long?, lastSyncAt: ZonedDateTime) = Unit
    }

    private val tokens = object : StravaTokenRepository {
        override fun save(token: StravaToken) {}
        override fun get() = StravaToken("a", "r", Long.MAX_VALUE, 1)
        override fun delete() {}
    }

    private class Api(val summary: Activity, val stream: ActivityStream) : StravaApiClient {
        override fun exchangeToken(code: String): StravaToken = error("unused")
        override fun refreshToken(refreshToken: String): StravaToken = error("unused")
        override fun getAthleteActivities(token: StravaToken, page: Int, perPage: Int, after: Long?): List<Activity> =
            if (page == 1) listOf(summary) else emptyList()
        override fun getActivity(token: StravaToken, activityId: Long): Activity = summary
        override fun getActivityStreams(token: StravaToken, activityId: Long): ActivityStream = stream
    }

    private fun stream(seconds: Int, meters: Double, hr: Int = 150): ActivityStream {
        val time = (0..seconds).toList()
        val distance = time.map { (meters * it / seconds).toFloat() }
        return ActivityStream(time, distance, null, null, time.map { hr }, null, null, null, null)
    }

    private fun overrides(): PhysiologyOverrides {
        val m = mock(PhysiologyOverrides::class.java)
        `when`(m.restingHr()).thenReturn(null)
        return m
    }

    private fun activity() = Fixtures.run(
        42, ZonedDateTime.parse("2026-12-19T10:00:00Z"), 8012.5, 2698, hr = 150.0, workoutType = 1,
    ).copy(name = "Middagloop", maxHeartrate = 170f)

    private fun services(repo: ActivityRepository, revision: DataRevision): Services {
        val garmin = GarminStub()
        val props = GarminProperties()
        val overrides = overrides()
        val perf = PerformanceService(repo, garmin, props, clock, overrides, dataRevision = revision)
        val recovery = RecoveryService(garmin, overrides, props, clock)
        val load = LoadService(repo, garmin, perf, recovery, props, clock, overrides, revision)
        val best = BestEffortService(repo, revision)
        val race = RaceService(repo, garmin, best, perf, load, recovery, NoGoals(), NoLog(), props, clock, overrides, dataRevision = revision)
        return Services(perf, load, best, race)
    }

    private data class Services(val perf: PerformanceService, val load: LoadService, val best: BestEffortService, val race: RaceService)

    @Test
    fun `an edit synced from Strava refreshes load, performance, best efforts and race halves without new services`() {
        val revision = DataRevision()
        val originalStream = stream(2698, 8012.5)
        val repo = MutableRepo(revision, mapOf(null to listOf(activity())), mapOf(null to mapOf(42L to originalStream)))
        val services = services(repo, revision)

        // Warm every per-activity cache on the original data.
        val beforePerf = services.perf.report()
        val beforeLoad = services.load.snapshot()
        val beforeEfforts = services.best.streamEfforts(42)
        val beforeHalves = services.race.history().pacing.rows.single().halves

        assertEquals(2698, beforePerf.recent.first().a.movingSeconds)
        assertEquals(8012.5f, beforeLoad.sessions.single().distanceMeters.toFloat())
        val beforeTrimp = beforeLoad.sessions.single().trimp!!
        assertTrue(beforeTrimp > 0)
        assertTrue(beforeEfforts.isNotEmpty())
        assertTrue(beforeHalves.firstSeconds > 1000)

        // Strava sync sees the activity was cropped, stores the new summary + detail + stream.
        val edited = activity().copy(name = "Middagloop (ingekort)", distance = 3000f, movingTime = 1000, elapsedTime = 1000, averageSpeed = 3f)
        val editedStream = stream(1000, 3000.0)
        val result = SyncStravaDataImpl(Api(edited, editedStream), tokens, repo).execute()
        assertEquals(1, result.updatedActivities)
        assertEquals(1, result.streamsFetched)

        // Same service instances, no restart: every derived result now reflects the stored data.
        val afterPerf = services.perf.report()
        val afterLoad = services.load.snapshot()
        val afterEfforts = services.best.streamEfforts(42)
        val afterHalves = services.race.history().pacing.rows.single().halves

        assertEquals(1000, afterPerf.recent.first().a.movingSeconds)
        assertEquals("Middagloop (ingekort)", afterPerf.recent.first().a.name)
        assertEquals(3000.0, afterLoad.sessions.single().distanceMeters, 0.0)
        assertEquals(1000, afterLoad.sessions.single().movingSeconds)
        assertTrue(afterLoad.sessions.single().trimp!! < beforeTrimp)
        val runDay = LocalDate.of(2026, 12, 19)
        assertTrue(afterLoad.days.single { it.date == runDay }.trimp!! < beforeLoad.days.single { it.date == runDay }.trimp!!)
        assertNotEquals(beforeEfforts.keys, afterEfforts.keys)
        assertTrue(afterHalves.firstSeconds < beforeHalves.firstSeconds)
    }

    @Test
    fun `a sync in one tenant never invalidates or leaks another tenant's cached analysis`() {
        val revision = DataRevision()
        val annaStream = stream(2698, 8012.5, hr = 150)
        val woutStream = stream(2698, 7000.0, hr = 160)
        val repo = MutableRepo(
            revision,
            mapOf("anna" to listOf(activity()), "wout" to listOf(activity())),
            mapOf("anna" to mapOf(42L to annaStream), "wout" to mapOf(42L to woutStream)),
        )
        val services = services(repo, revision)

        val annaBefore = TenantContext.asTenant("anna") { services.best.streamEfforts(42) }
        val woutBefore = TenantContext.asTenant("wout") { services.best.streamEfforts(42) }
        assertTrue(annaBefore != woutBefore)
        val woutReadsBefore = repo.streamReads["wout"]!!

        val edited = activity().copy(distance = 3000f, movingTime = 1000, elapsedTime = 1000, averageSpeed = 3f)
        TenantContext.asTenant("anna") {
            SyncStravaDataImpl(Api(edited, stream(1000, 3000.0)), tokens, repo).execute()
        }

        // Anna sees the fresh analysis; Wout keeps his own result and his cache entry was not evicted or overwritten.
        val annaAfter = TenantContext.asTenant("anna") { services.best.streamEfforts(42) }
        val woutAfter = TenantContext.asTenant("wout") { services.best.streamEfforts(42) }
        assertTrue(annaAfter != annaBefore)
        assertEquals(woutBefore, woutAfter)
        assertEquals(woutReadsBefore, repo.streamReads["wout"], "a write in another tenant must not evict this tenant's cache")
        assertNotEquals(TenantContext.asTenant("anna") { revision.current() }, TenantContext.asTenant("wout") { revision.current() })
    }
}
