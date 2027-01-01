package com.running.weather

import com.running.config.WeatherProperties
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
 * Fetches missing weather for stored activities after start-up and on a quiet night-time cron. Runs per tenant in
 * multi-user mode; idempotent because it only touches activities with `weather == null`. Network failures are caught
 * and logged and never break start-up.
 */
@Component
@ConditionalOnProperty(
    prefix = "weather",
    name = ["enabled", "backfill.enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
class WeatherBackfillScheduler(
    private val service: WeatherBackfillService,
    private val properties: WeatherProperties,
    private val tenantJobs: ObjectProvider<TenantJobRunner>,
) {
    private val log = LoggerFactory.getLogger(WeatherBackfillScheduler::class.java)

    @Scheduled(cron = "\${weather.backfill.cron:0 45 4 * * *}")
    fun scheduled() = tenantJobs.runPerTenant("weather-backfill") { runOnce("schedule") }

    @EventListener(ApplicationReadyEvent::class)
    fun atStartup() {
        if (!properties.backfill.startup.enabled) return
        runAfterStartup("weather-backfill-startup", properties.backfill.startup.delay, log) {
            tenantJobs.runPerTenant("weather-backfill-startup") { runOnce("startup") }
        }
    }

    private fun runOnce(trigger: String) {
        val updated = runCatching { service.backfillMissing() }.onFailure {
            log.warn("Weather backfill on {} failed: {}", trigger, it.message)
        }.getOrNull() ?: return
        if (updated > 0) log.info("Weather backfilled for {} activities on {}", updated, trigger)
    }
}
