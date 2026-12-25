package com.running.strava

import com.running.analysis.FakeActivityRepository
import com.running.strava.adapter.StravaRun
import com.running.strava.adapter.StravaSyncCoordinator
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.StravaToken
import com.running.strava.spi.StravaApiClient
import com.running.strava.spi.StravaTokenRepository
import com.running.strava.usecase.sync.SyncStravaData
import com.running.strava.usecase.sync.impl.SyncStravaDataImpl
import com.running.tenant.TenantContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class StravaSyncCoordinatorTest {
    private val token = StravaToken("access", "refresh", Long.MAX_VALUE, 1L)
    private val tokens = object : StravaTokenRepository {
        override fun save(token: StravaToken) = Unit
        override fun get() = token
        override fun delete() = Unit
    }

    private class BlockingApi(private val entered: CountDownLatch, private val release: CountDownLatch) : StravaApiClient {
        val listCalls = AtomicInteger()
        override fun exchangeToken(code: String) = error("not used")
        override fun refreshToken(refreshToken: String) = error("not used")
        override fun getAthleteActivities(token: StravaToken, page: Int, perPage: Int, after: Long?): List<Activity> {
            listCalls.incrementAndGet()
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS), "the test did not release the API call")
            return emptyList()
        }
        override fun getActivity(token: StravaToken, activityId: Long) = error("not used")
        override fun getActivityStreams(token: StravaToken, activityId: Long) = error("not used")
    }

    @Test
    fun `a second sync for the same tenant is busy and makes no Strava call`() {
        val coordinator = StravaSyncCoordinator()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val api = BlockingApi(entered, release)
        val sync = SyncStravaDataImpl(api, tokens, FakeActivityRepository(emptyList()))
        var first: StravaRun<SyncStravaData.SyncResult>? = null
        val worker = thread { first = TenantContext.asTenant("wout") { coordinator.run { sync.execute() } } }
        assertTrue(entered.await(5, TimeUnit.SECONDS), "the first sync did not reach the API")

        val second = TenantContext.asTenant("wout") { coordinator.run { sync.execute() } }
        assertEquals(StravaRun.Busy, second)
        assertEquals(1, api.listCalls.get(), "the busy trigger must not call Strava")

        release.countDown()
        worker.join(5000)
        assertTrue(first is StravaRun.Done, "the first sync did not finish: $first")
        assertEquals(1, api.listCalls.get())
        assertEquals(StravaRun.Done(42), TenantContext.asTenant("wout") { coordinator.run { 42 } }, "the flag is released")
    }

    @Test
    fun `another tenant can run while the first tenant is busy`() {
        val coordinator = StravaSyncCoordinator()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = thread {
            TenantContext.asTenant("a") {
                coordinator.run {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    1
                }
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertEquals(StravaRun.Done(2), TenantContext.asTenant("b") { coordinator.run { 2 } })
        release.countDown()
        worker.join(5000)
    }

    @Test
    fun `a failing run releases the flag`() {
        val coordinator = StravaSyncCoordinator()
        assertThrows(IllegalStateException::class.java) {
            TenantContext.asTenant("a") { coordinator.run { error("boom") } }
        }
        assertEquals(StravaRun.Done(7), TenantContext.asTenant("a") { coordinator.run { 7 } })
    }
}
