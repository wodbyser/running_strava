package com.running.tenant

import com.running.config.StartupSync
import com.running.config.StravaProperties
import com.running.strava.adapter.BackfillGate
import com.running.strava.adapter.StravaRateBudget
import com.running.strava.adapter.StravaSyncCoordinator
import com.running.strava.domain.StravaToken
import com.running.strava.domain.SyncStatus
import com.running.strava.scheduler.StravaSyncScheduler
import com.running.strava.spi.ActivityRepository
import com.running.strava.spi.StravaTokenRepository
import com.running.strava.usecase.backfill.BackfillLapsData
import com.running.strava.usecase.backfill.BackfillStreamsData
import com.running.strava.usecase.fetch.FetchRemainingData
import com.running.strava.usecase.sync.SyncStravaData
import com.running.analysis.FakeActivityRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class StravaSchedulerGuardTest {
    private val registry = TenantRegistry {
        listOf(Tenant("wout", "running", true), Tenant("unset", "running_u_unset", false), Tenant("garmin", "running_u_garmin", false), Tenant("both", "running_u_both", false), Tenant("fresh", "running_u_fresh", false))
    }.also { it.reload() }
    private val settings = DataModeTest.MapSettings()
    private val modes = TenantModes(registry, settings).also {
        it.complete("garmin", DataMode.GARMIN)
        it.complete("both", DataMode.BOTH)
        it.complete("fresh", DataMode.STRAVA)
    }
    private val synced = mutableListOf<String>()
    private val queued = mutableListOf<Runnable>()
    private var latch: CountDownLatch? = null
    private val sync = object : SyncStravaData {
        override fun execute() = SyncStravaData.SyncResult(0, 0, 0, emptyList()).also {
            synced += TenantContext.current()!!
            latch?.countDown()
        }
        override fun executeFull() = execute()
    }
    private val token = object : StravaTokenRepository {
        override fun save(token: StravaToken) = Unit
        override fun get() = StravaToken("a", "r", 0, 1)
        override fun delete() = Unit
    }
    private val backfill = TenantBackfill(
        BackfillGate(), StravaRateBudget(),
        object : FetchRemainingData { override fun execute() = error("not run in this test") },
        object : BackfillStreamsData { override fun execute() = error("not run in this test") },
        object : BackfillLapsData { override fun execute() = error("not run in this test") },
        FakeActivityRepository(emptyList()), settings, modes, Executor { queued += it }, StravaSyncCoordinator(),
    )

    private fun scheduler(
        startup: StartupSync = StartupSync(enabled = false),
        lastSync: ZonedDateTime? = null,
        coordinator: StravaSyncCoordinator = StravaSyncCoordinator(),
    ): StravaSyncScheduler {
        val beans = DefaultListableBeanFactory()
        beans.registerSingleton("runner", TenantJobRunner(registry, Duration.ZERO))
        beans.registerSingleton("guard", DataModeGuard(modes))
        beans.registerSingleton("backfill", backfill)
        val repository = object : ActivityRepository by FakeActivityRepository(emptyList()) {
            override fun getSyncStatus() = SyncStatus(lastSync, null, 0, false)
        }
        return StravaSyncScheduler(
            sync, token, repository, StravaProperties(sync = StravaProperties.Sync(startup = startup)),
            beans.getBeanProvider(TenantJobRunner::class.java), beans.getBeanProvider(DataModeGuard::class.java),
            beans.getBeanProvider(TenantBackfill::class.java), coordinator,
        )
    }

    @Test
    fun `the nightly sync skips tenants that are not set up for Strava and leaves a pending first fetch to the paced backfill`() {
        settings.values.clear()
        TenantContext.asTenant("fresh") { settings.put(TenantBackfill.PENDING, "true") }
        scheduler().syncNewActivities()
        assertEquals(listOf("wout", "both"), synced, "owner first; unset and garmin-only tenants make no Strava call; the pending one is not synced unpaced")
        assertEquals(1, queued.size, "the pending first fetch is queued instead")
        assertTrue(modes.mode("fresh").usesStrava)
    }

    @Test
    fun `a start-up syncs the Strava tenants in the background`() {
        latch = CountDownLatch(3)
        scheduler(startup = StartupSync(delay = Duration.ZERO)).syncAtStartup()
        assertTrue(latch!!.await(5, TimeUnit.SECONDS), "the start-up sync did not finish")
        assertEquals(listOf("wout", "both", "fresh"), synced, "owner first, only tenants that use Strava, without pressing a button")
    }

    @Test
    fun `a start-up right after a sync does no second call`() {
        scheduler(startup = StartupSync(delay = Duration.ZERO, minInterval = Duration.ofMinutes(10)), lastSync = ZonedDateTime.now())
            .syncAtStartup()
        Thread.sleep(300)
        assertTrue(synced.isEmpty(), "a restart shortly after a sync must not spend Strava calls")
    }

    @Test
    fun `start-up sync off means no call`() {
        scheduler(startup = StartupSync(enabled = false, delay = Duration.ZERO)).syncAtStartup()
        Thread.sleep(300)
        assertTrue(synced.isEmpty())
    }

    @Test
    fun `the nightly sync skips a tenant that already has a Strava operation running`() {
        val coordinator = StravaSyncCoordinator()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Thread {
            TenantContext.asTenant("wout") {
                coordinator.run {
                    held.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
        }.also { it.start() }
        assertTrue(held.await(5, TimeUnit.SECONDS))
        scheduler(coordinator = coordinator).syncNewActivities()
        assertEquals(listOf("both", "fresh"), synced, "the busy owner is skipped without a second call; other tenants still sync")
        release.countDown()
        worker.join(5000)
    }

    @Test
    fun `the start-up sync skips a tenant that already has a Strava operation running`() {
        val coordinator = StravaSyncCoordinator()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Thread {
            TenantContext.asTenant("wout") {
                coordinator.run {
                    held.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
        }.also { it.start() }
        assertTrue(held.await(5, TimeUnit.SECONDS))
        latch = CountDownLatch(2)
        scheduler(startup = StartupSync(delay = Duration.ZERO), coordinator = coordinator).syncAtStartup()
        assertTrue(latch!!.await(5, TimeUnit.SECONDS), "the other tenants did not finish their start-up sync")
        assertEquals(listOf("both", "fresh"), synced)
        release.countDown()
        worker.join(5000)
    }
}
