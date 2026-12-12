package com.running.garmin.scheduler

import com.running.config.GarminProperties
import com.running.garmin.adapter.GarminStartOutcome
import com.running.garmin.adapter.GarminSyncCoordinator
import com.running.garmin.spi.GarminSyncStatusRepository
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
import java.time.Duration
import java.time.Instant

/** Not created at all when `garmin.enabled=false`. */
@Component
@ConditionalOnProperty(prefix = "garmin", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class GarminSyncScheduler(
    private val coordinator: GarminSyncCoordinator,
    private val statusRepository: GarminSyncStatusRepository,
    private val properties: GarminProperties,
    private val tenantJobs: ObjectProvider<TenantJobRunner>,
) {

    private val log = LoggerFactory.getLogger(GarminSyncScheduler::class.java)

    @Scheduled(cron = "\${garmin.sync.cron:0 30 6 * * *}")
    fun syncGarmin() = tenantJobs.runPerTenant("garmin-sync") { syncOnce() }

    /** After every start-up or deploy: one sync in the background, so the recovery pages are never stale until 06:30. */
    @EventListener(ApplicationReadyEvent::class)
    fun syncAtStartup() {
        val startup = properties.sync.startup
        if (!startup.enabled) return
        runAfterStartup("garmin-startup-sync", startup.delay, log) {
            tenantJobs.runPerTenant("garmin-startup-sync") { syncOnce(startup.minInterval) }
        }
    }

    private fun syncOnce(minInterval: Duration = Duration.ZERO) {
        if (syncedWithin(minInterval)) {
            log.info("Garmin synced less than {} ago, skipping start-up sync", minInterval)
            return
        }
        when (coordinator.startSync(async = false)) {
            GarminStartOutcome.NOT_CONFIGURED -> log.warn("Garmin API key not configured, skipping scheduled sync")
            GarminStartOutcome.BUSY -> log.info("Garmin sync already running, skipping scheduled sync")
            GarminStartOutcome.DISABLED, GarminStartOutcome.STARTED -> Unit
        }
    }

    /** A crash loop restarts the app every few seconds; that must not cost the daily Garmin budget. */
    private fun syncedWithin(minInterval: Duration): Boolean {
        if (minInterval.isZero) return false
        return runCatching {
            val last = statusRepository.get().lastSuccessAt ?: return false
            last.plus(minInterval).isAfter(Instant.now())
        }.getOrDefault(false)
    }
}
