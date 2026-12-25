package com.running.strava.scheduler

import com.running.config.StravaProperties
import com.running.scheduler.runAfterStartup
import com.running.strava.adapter.StravaRun
import com.running.strava.adapter.StravaSyncCoordinator
import com.running.strava.spi.ActivityRepository
import com.running.strava.spi.StravaTokenRepository
import com.running.strava.usecase.sync.SyncStravaData
import com.running.tenant.DataModeGuard
import com.running.tenant.TenantBackfill
import com.running.tenant.TenantContext
import com.running.tenant.TenantJobRunner
import com.running.tenant.runPerTenant
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

@Component
class StravaSyncScheduler(
    private val syncStravaData: SyncStravaData,
    private val tokenRepository: StravaTokenRepository,
    private val activityRepository: ActivityRepository,
    private val properties: StravaProperties,
    private val tenantJobs: ObjectProvider<TenantJobRunner>,
    private val modeGuard: ObjectProvider<DataModeGuard>,
    private val backfill: ObjectProvider<TenantBackfill>,
    private val stravaRuns: StravaSyncCoordinator,
) {

    private val log = LoggerFactory.getLogger(StravaSyncScheduler::class.java)

    @Scheduled(cron = "\${strava.sync.cron:0 0 6 * * *}")
    fun syncNewActivities() = tenantJobs.runPerTenant("strava-sync") { syncOnce() }

    /** After every start-up or deploy: one sync in the background, so the pages are never stale until 06:00. */
    @EventListener(ApplicationReadyEvent::class)
    fun syncAtStartup() {
        val startup = properties.sync.startup
        if (!startup.enabled) return
        runAfterStartup("strava-startup-sync", startup.delay, log) {
            tenantJobs.runPerTenant("strava-startup-sync") { syncOnce(startup.minInterval) }
        }
    }

    private fun syncOnce(minInterval: Duration = Duration.ZERO) {
        modeGuard.ifAvailable?.let {
            if (!it.stravaAllowed(TenantContext.current())) {
                log.info("Tenant is not set up for Strava, skipping scheduled sync")
                return
            }
        }
        // A tenant's first full fetch is paced by the shared read budget; the plain sync would fetch everything unpaced.
        backfill.ifAvailable?.let {
            if (it.pending()) {
                it.enqueue()
                return
            }
        }
        if (tokenRepository.get() == null) {
            log.info("No Strava token configured, skipping scheduled sync")
            return
        }
        if (syncedWithin(minInterval)) {
            log.info("Strava synced less than {} ago, skipping start-up sync", minInterval)
            return
        }

        log.info("Starting scheduled Strava sync...")
        val result = when (val run = stravaRuns.run { syncStravaData.execute() }) {
            StravaRun.Busy -> {
                log.info("Scheduled Strava sync skipped: another Strava operation is already running for this tenant")
                return
            }
            is StravaRun.Done -> run.result
        }
        log.info("Scheduled sync complete: {} fetched, {} new, {} streams",
            result.activitiesFetched, result.newActivities, result.streamsFetched)

        if (result.errors.isNotEmpty()) {
            log.warn("Sync had {} errors: {}", result.errors.size, result.errors.joinToString("; "))
        }
    }

    /** A crash loop restarts the app every few seconds; that must not cost the daily Strava budget. */
    private fun syncedWithin(minInterval: Duration): Boolean {
        if (minInterval.isZero) return false
        return runCatching {
            val last = activityRepository.getSyncStatus().lastSyncAt?.toInstant() ?: return false
            last.plus(minInterval).isAfter(Instant.now())
        }.getOrDefault(false)
    }
}
