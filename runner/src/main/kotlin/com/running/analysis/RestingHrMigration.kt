package com.running.analysis

import com.running.physiology.Physiology
import com.running.physiology.PhysiologyParameter
import com.running.scheduler.runAfterStartup
import com.running.strava.db.StravaTokenRepositoryImpl
import com.running.tenant.TenantJobRunner
import com.running.tenant.runPerTenant
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * One-time move of the resting HR that `/coach/rhr` used to store into the manual physiology override (improvement
 * plan 3.2). After this, Physiology is the only input place and the only source: neither PhysiologyService nor
 * LoadService reads `strava_tokens` for it any more. An existing override always wins and is never overwritten.
 */
@Component
class RestingHrMigration(
    private val tokens: StravaTokenRepositoryImpl,
    private val overrides: PhysiologyOverrides,
    private val tenantJobs: ObjectProvider<TenantJobRunner>,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener(ApplicationReadyEvent::class)
    fun onReady() = runAfterStartup("resting-hr-migration", Duration.ofSeconds(10), log) {
        tenantJobs.runPerTenant("resting-hr-migration") {
            val legacy = tokens.getRestingHr() ?: return@runPerTenant
            if (overrides.manualValue(PhysiologyParameter.RESTING_HR) != null) return@runPerTenant
            if (!Physiology.isValid(PhysiologyParameter.RESTING_HR, legacy.toDouble())) return@runPerTenant
            overrides.save(PhysiologyParameter.RESTING_HR, legacy.toDouble())
            log.info("Migrated the old profile resting HR into the manual physiology override")
        }
    }
}
