package com.running.analysis

import com.running.garmin.domain.GarminHeartRateZones
import com.running.physiology.ManualValue
import com.running.physiology.Physiology
import com.running.physiology.PhysiologyParameter
import com.running.physiology.PhysiologyRepository
import com.running.physiology.PhysiologyZones
import com.running.physiology.ZoneMethod
import com.running.strava.analysis.MaxHrChoice
import com.running.strava.analysis.MaxHrSource
import com.running.strava.analysis.performance.HrZoneSet
import com.running.tenant.TenantContext
import com.running.tenant.TenantKey
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * The values the owner set himself, read by every page that needs a physiological parameter (improvement plan 2.4).
 * One central read point, so an override really travels to every analysis instead of only to the page where it was
 * typed. A short cache keeps a page that asks several times from hitting the database each time; a write clears it.
 */
@Component
class PhysiologyOverrides(
    private val repository: PhysiologyRepository,
    private val dataRevision: DataRevision? = null,
) {
    private data class Entry(val at: Long, val values: Map<PhysiologyParameter, ManualValue>, val zoneMethod: ZoneMethod?)

    private val cache = ConcurrentHashMap<TenantKey<Unit>, Entry>()

    private fun read(): Entry {
        val key = TenantKey.of(Unit)
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { now - it.at < TTL_MILLIS }?.let { return it }
        val entry = Entry(now, repository.findAll().associateBy { it.parameter }, repository.zoneMethod())
        cache[key] = entry
        return entry
    }

    fun maxHr(): Int? = read().values[PhysiologyParameter.MAX_HR]?.value
        ?.takeIf { Physiology.isValid(PhysiologyParameter.MAX_HR, it) }?.roundToInt()

    fun restingHr(): Int? = read().values[PhysiologyParameter.RESTING_HR]?.value
        ?.takeIf { Physiology.isValid(PhysiologyParameter.RESTING_HR, it) }?.roundToInt()

    fun lactateThresholdHr(): Int? = read().values[PhysiologyParameter.LACTATE_THRESHOLD_HR]?.value
        ?.takeIf { Physiology.isValid(PhysiologyParameter.LACTATE_THRESHOLD_HR, it) }?.roundToInt()

    fun manualValue(parameter: PhysiologyParameter): ManualValue? = read().values[parameter]

    fun zoneMethod(): ZoneMethod? = read().zoneMethod

    /**
     * The zone set the analyses should use, given the resolved max HR and rest HR and Garmin's stored zones. A manual
     * max HR makes the automatic choice follow that value instead of Garmin's floors, so an override really moves the
     * zones. An explicit preference on the physiology page wins over the automatic choice.
     */
    fun hrZoneSet(
        garminRows: List<GarminHeartRateZones>,
        maxHrChoice: MaxHrChoice?,
        restingHr: Int?,
    ): HrZoneSet? = PhysiologyZones.hrSet(
        zoneMethod(),
        garminRows,
        maxHrChoice?.maxHr,
        restingHr,
        maxHrChoice?.source == MaxHrSource.MANUAL_SETTING,
    )

    /** Saves a validated override and clears every cache that could still hold the old value. */
    fun save(parameter: PhysiologyParameter, value: Double, at: Instant = Instant.now()): ManualValue {
        require(Physiology.isValid(parameter, value)) { "value outside the accepted range for $parameter" }
        val saved = repository.save(parameter, value, at)
        evict()
        dataRevision?.bump()
        return saved
    }

    fun reset(parameter: PhysiologyParameter) {
        repository.delete(parameter)
        evict()
        dataRevision?.bump()
    }

    fun saveZoneMethod(method: ZoneMethod?) {
        repository.saveZoneMethod(method)
        evict()
        dataRevision?.bump()
    }

    /** Forgets the cached reads of the current tenant. */
    fun evict() {
        val tenant = TenantContext.current()
        cache.keys.removeIf { it.tenant == tenant }
        PersonalBaselines.evict(tenant)
    }

    private fun Double.roundToInt(): Int = kotlin.math.round(this).toInt()

    private companion object {
        const val TTL_MILLIS = 60_000L
    }
}
