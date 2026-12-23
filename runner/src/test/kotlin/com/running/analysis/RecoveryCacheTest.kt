package com.running.analysis

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.running.config.GarminProperties
import com.running.garmin.domain.GarminBodyBatteryDay
import com.running.garmin.domain.GarminBodyBatterySample
import com.running.garmin.domain.GarminHrvDay
import com.running.garmin.domain.GarminRestingHrDay
import com.running.garmin.domain.GarminSleepDay
import com.running.garmin.domain.GarminStressDay
import com.running.garmin.recovery.PeriodKind
import com.running.garmin.recovery.RecoveryWindows
import com.running.garmin.spi.GarminRepository
import com.running.tenant.TenantContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference

/**
 * Recovery reports and period reports are cached per tenant, day, windows, settings and data revision; a write
 * recomputes, and without a [DataRevision] the service keeps computing directly (matching the other analysis caches).
 */
class RecoveryCacheTest {
    private val day = LocalDate.of(2026, 1, 15)
    private val clock = Clock.fixed(Instant.parse("2026-01-16T10:00:00Z"), ZoneOffset.UTC)

    private class CountingRepo : GarminRepository by mock(GarminRepository::class.java) {
        var reads = 0
            private set

        override fun findHrv(from: LocalDate, to: LocalDate): List<GarminHrvDay> = emptyList<GarminHrvDay>().also { reads++ }
        override fun findSleep(from: LocalDate, to: LocalDate): List<GarminSleepDay> = emptyList<GarminSleepDay>().also { reads++ }
        override fun findRestingHr(from: LocalDate, to: LocalDate): List<GarminRestingHrDay> = emptyList<GarminRestingHrDay>().also { reads++ }
        override fun findBodyBattery(from: LocalDate, to: LocalDate): List<GarminBodyBatteryDay> = emptyList<GarminBodyBatteryDay>().also { reads++ }
        override fun findBodyBatterySamples(fromMs: Long, toMs: Long): List<GarminBodyBatterySample> = emptyList<GarminBodyBatterySample>().also { reads++ }
        override fun findStress(from: LocalDate, to: LocalDate): List<GarminStressDay> = emptyList<GarminStressDay>().also { reads++ }
    }

    private fun tokens(): PhysiologyOverrides {
        val m = mock(PhysiologyOverrides::class.java)
        `when`(m.restingHr()).thenReturn(null)
        return m
    }

    private fun service(
        repo: GarminRepository = CountingRepo(),
        clock: Clock = this.clock,
        revision: DataRevision? = null,
        properties: GarminProperties = GarminProperties(),
    ) = RecoveryService(repo, tokens(), properties, clock, revision)

    private class MutableClock(
        initial: Instant,
        private val current: AtomicReference<Instant> = AtomicReference(initial),
        private val zone: ZoneId = ZoneOffset.UTC,
    ) : Clock() {
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = MutableClock(current.get(), current, zone)
        override fun instant(): Instant = current.get()
        fun advance(duration: Duration) {
            current.updateAndGet { it.plus(duration) }
        }
    }

    @Test
    fun `a warm report reuses the computed result and logs once`() {
        val logger = LoggerFactory.getLogger(RecoveryService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        val oldLevel = logger.level
        logger.addAppender(appender)
        logger.level = Level.DEBUG
        try {
            val revision = DataRevision()
            val repo = CountingRepo()
            val service = service(repo, revision = revision)
            val first = service.report(day)
            val readsAfterFirst = repo.reads
            val second = service.report(day)
            assertSame(first, second)
            assertEquals(readsAfterFirst, repo.reads)
            assertEquals(1, appender.list.count { it.formattedMessage.contains("Recovery computed") })
        } finally {
            logger.detachAppender(appender)
            logger.level = oldLevel
        }
    }

    @Test
    fun `a changed day, windows, today or revision gets a fresh report`() {
        val revision = DataRevision()
        val repo = CountingRepo()
        val mutableClock = MutableClock(Instant.parse("2026-01-16T10:00:00Z"))
        val service = service(repo, mutableClock, revision)
        val base = service.report(day)
        val readsAfterBase = repo.reads

        val otherDay = service.report(day.minusDays(1))
        assertNotSame(base, otherDay)
        assertTrue(repo.reads > readsAfterBase)

        val readsAfterDay = repo.reads
        val otherWindows = service.report(day, RecoveryWindows.DEFAULT.copy(normDays = 20))
        assertNotSame(base, otherWindows)
        assertTrue(repo.reads > readsAfterDay)

        val readsAfterWindows = repo.reads
        mutableClock.advance(Duration.ofDays(1))
        val nextToday = service.report(day)
        assertNotSame(base, nextToday)
        assertTrue(repo.reads > readsAfterWindows)

        val readsAfterToday = repo.reads
        revision.bump()
        val afterBump = service.report(day)
        assertNotSame(nextToday, afterBump)
        assertTrue(repo.reads > readsAfterToday)
    }

    @Test
    fun `period reports are cached per kind, end date, windows and revision`() {
        val revision = DataRevision()
        val repo = CountingRepo()
        val service = service(repo, revision = revision)
        val week = service.periodReport(PeriodKind.WEEK, day)
        val readsAfterWeek = repo.reads
        assertSame(week, service.periodReport(PeriodKind.WEEK, day))
        assertEquals(readsAfterWeek, repo.reads)

        val month = service.periodReport(PeriodKind.MONTH, day)
        assertNotSame(week, month)
        assertTrue(repo.reads > readsAfterWeek)

        val readsAfterMonth = repo.reads
        val otherDay = service.periodReport(PeriodKind.WEEK, day.minusDays(1))
        assertNotSame(week, otherDay)
        assertTrue(repo.reads > readsAfterMonth)

        val readsAfterDay = repo.reads
        val otherWindows = service.periodReport(PeriodKind.WEEK, day, RecoveryWindows.DEFAULT.copy(normDays = 20))
        assertNotSame(week, otherWindows)
        assertTrue(repo.reads > readsAfterDay)

        val readsAfterWindows = repo.reads
        revision.bump()
        val afterBump = service.periodReport(PeriodKind.WEEK, day)
        assertNotSame(week, afterBump)
        assertTrue(repo.reads > readsAfterWindows)
    }

    @Test
    fun `caches stay isolated per tenant and eviction only clears that tenant`() {
        val revision = DataRevision()
        val repo = CountingRepo()
        val service = service(repo, revision = revision)
        val anna = TenantContext.asTenant("anna") { service.report(day) }
        val wout = TenantContext.asTenant("wout") { service.report(day) }
        assertNotSame(anna, wout)

        val reads = repo.reads
        assertSame(anna, TenantContext.asTenant("anna") { service.report(day) })
        assertSame(wout, TenantContext.asTenant("wout") { service.report(day) })
        assertEquals(reads, repo.reads)

        TenantContext.asTenant("wout") { revision.bump() }
        assertSame(anna, TenantContext.asTenant("anna") { service.report(day) })
        val woutAfter = TenantContext.asTenant("wout") { service.report(day) }
        assertNotSame(wout, woutAfter)

        val readsBeforeEvict = repo.reads
        service.evict("anna")
        assertSame(woutAfter, TenantContext.asTenant("wout") { service.report(day) })
        assertEquals(readsBeforeEvict, repo.reads)
        assertNotSame(anna, TenantContext.asTenant("anna") { service.report(day) })
        assertTrue(repo.reads > readsBeforeEvict)
    }

    @Test
    fun `a changed sleep target gets a fresh report`() {
        val revision = DataRevision()
        val repo = CountingRepo()
        val default = service(repo, revision = revision)
        val base = default.report(day)
        assertSame(base, default.report(day))

        val other = RecoveryService(
            repo, tokens(), GarminProperties(recovery = GarminProperties.Recovery(sleepTargetMinutes = 480)), clock, revision,
        )
        val changed = other.report(day)
        assertNotSame(base, changed)
    }

    @Test
    fun `without a data revision the service keeps computing directly`() {
        val repo = CountingRepo()
        val service = service(repo)
        val first = service.report(day)
        val readsAfterFirst = repo.reads
        val second = service.report(day)
        assertNotSame(first, second)
        assertTrue(repo.reads > readsAfterFirst)
    }
}
