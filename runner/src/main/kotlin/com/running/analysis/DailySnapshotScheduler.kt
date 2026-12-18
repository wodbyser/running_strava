package com.running.analysis

import com.running.coach.SnapshotCaptureStatus
import com.running.config.DailySnapshotProperties
import com.running.scheduler.runAfterStartup
import com.running.tenant.TenantJobRunner
import com.running.tenant.runPerTenant
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Captures the Daily Advisor's snapshot shortly after every start-up or deploy (the app may only run briefly per day,
 * so a fixed clock time rarely fires) and optionally on the configured cron. The service is idempotent per date and
 * catches its own failures, so a restart, a duplicate or a broken store never breaks start-up or the scheduler.
 * Not created at all when `daily.snapshot.enabled=false`.
 */
@Component
@ConditionalOnProperty(prefix = "daily.snapshot", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class DailySnapshotScheduler(
    private val service: DailySnapshotService,
    private val properties: DailySnapshotProperties,
    private val tenantJobs: ObjectProvider<TenantJobRunner>,
) {

    private val log = LoggerFactory.getLogger(DailySnapshotScheduler::class.java)

    @Scheduled(cron = "\${daily.snapshot.cron:0 5 7 * * *}")
    fun captureScheduled() = tenantJobs.runPerTenant("daily-snapshot") { captureOnce("schedule") }

    @EventListener(ApplicationReadyEvent::class)
    fun captureAtStartup() {
        val startup = properties.startup
        if (!startup.enabled) return
        runAfterStartup("daily-snapshot-startup", startup.delay, log) {
            tenantJobs.runPerTenant("daily-snapshot-startup") { captureOnce("startup") }
        }
    }

    private fun captureOnce(trigger: String) {
        val result = service.captureToday()
        when (result.status) {
            SnapshotCaptureStatus.CREATED ->
                log.info("Daily snapshot captured on {} for {}", trigger, result.snapshot?.date)
            SnapshotCaptureStatus.ALREADY_EXISTS ->
                log.info("Daily snapshot for {} already exists, nothing written on {}", result.snapshot?.date, trigger)
            SnapshotCaptureStatus.FAILED ->
                log.warn("Daily snapshot capture on {} failed: {}", trigger, result.message)
        }
    }
}
