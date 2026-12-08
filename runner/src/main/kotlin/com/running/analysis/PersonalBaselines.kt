package com.running.analysis

import com.running.garmin.spi.GarminRepository
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.isRun
import com.running.strava.spi.ActivityRepository
import com.running.strava.domain.PersonalBaseline
import com.running.tenant.TenantKey
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * The runner's own baseline for the session classifier, shared by every page so that one run gets one verdict.
 * Cached per tenant for a few minutes: it is a median over hundreds of runs and does not move per request.
 */
object PersonalBaselines {
    private const val TTL_MILLIS = 5 * 60 * 1000L
    private data class Entry(val at: Long, val baseline: PersonalBaseline?)
    private val cache = ConcurrentHashMap<TenantKey<Unit>, Entry>()

    fun of(activityRepository: ActivityRepository, garminRepository: GarminRepository?): PersonalBaseline? {
        val key = TenantKey.of(Unit)
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { now - it.at < TTL_MILLIS }?.let { return it.baseline }
        val runs = activityRepository.findAll().filter { it.isRun() }
        val garminMaxHr = garminRepository?.let { HrZones.garminSetting(it.findHeartRateZones())?.maxHr }
        val baseline = PersonalBaseline.from(runs, garminMaxHr, ZonedDateTime.now())
        // Without Garmin access the max HR is only an estimate: use it, but never let it replace the Garmin-based value.
        if (garminRepository != null) cache[key] = Entry(now, baseline)
        return baseline
    }
}
