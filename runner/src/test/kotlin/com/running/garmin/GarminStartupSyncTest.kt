package com.running.garmin

import com.running.config.GarminProperties
import com.running.config.StartupSync
import com.running.garmin.adapter.GarminSyncCoordinator
import com.running.garmin.domain.GarminRunKind
import com.running.garmin.domain.GarminSyncResult
import com.running.garmin.domain.GarminSyncStatus
import com.running.garmin.scheduler.GarminSyncScheduler
import com.running.garmin.spi.GarminSyncStatusRepository
import com.running.garmin.usecase.BackfillGarminData
import com.running.garmin.usecase.SyncGarminData
import com.running.tenant.TenantJobRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class GarminStartupSyncTest {

    private var syncs = 0
    private val latch = CountDownLatch(1)
    private val useCases = object : SyncGarminData, BackfillGarminData {
        override fun execute(): GarminSyncResult {
            syncs++
            latch.countDown()
            return GarminSyncResult(GarminRunKind.SYNC, LocalDate.EPOCH, LocalDate.EPOCH, Instant.EPOCH, Instant.EPOCH, emptyMap(), emptyMap(), emptyList(), false)
        }
        override fun execute(from: LocalDate?, to: LocalDate?): GarminSyncResult = error("not run in this test")
    }

    private class StatusRepo(private val status: GarminSyncStatus) : GarminSyncStatusRepository {
        override fun get() = status
        override fun save(status: GarminSyncStatus) = Unit
    }

    private fun scheduler(startup: StartupSync, lastSuccessAt: Instant? = null, apiKey: String = FAKE_KEY): GarminSyncScheduler {
        val properties = GarminProperties(apiKey = apiKey, sync = GarminProperties.Sync(startup = startup))
        val coordinator = GarminSyncCoordinator(properties, useCases, useCases, Executor { error("the start-up sync runs on its own thread") })
        return GarminSyncScheduler(
            coordinator, StatusRepo(GarminSyncStatus.EMPTY.copy(lastSuccessAt = lastSuccessAt)), properties,
            DefaultListableBeanFactory().getBeanProvider(TenantJobRunner::class.java),
        )
    }

    @Test
    fun `a start-up syncs Garmin in the background`() {
        scheduler(StartupSync(delay = Duration.ZERO)).syncAtStartup()
        assertTrue(latch.await(5, TimeUnit.SECONDS), "the start-up sync did not finish")
        assertEquals(1, syncs)
    }

    @Test
    fun `a start-up right after a sync does no second call`() {
        scheduler(StartupSync(delay = Duration.ZERO, minInterval = Duration.ofMinutes(10)), lastSuccessAt = Instant.now()).syncAtStartup()
        Thread.sleep(300)
        assertEquals(0, syncs, "a restart shortly after a sync must not spend Garmin calls")
    }

    @Test
    fun `start-up sync off means no call`() {
        scheduler(StartupSync(enabled = false, delay = Duration.ZERO)).syncAtStartup()
        Thread.sleep(300)
        assertEquals(0, syncs)
    }
}
