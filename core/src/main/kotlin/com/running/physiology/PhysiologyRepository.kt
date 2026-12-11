package com.running.physiology

/**
 * Storage for the values the owner overrides (improvement plan 2.4). One row per parameter: the latest manual value
 * wins and there is no history, because the page only shows the current value and its date. Implemented in `runner`
 * by a JPA entity; `core` stays free of Spring.
 */
interface PhysiologyRepository {
    fun findAll(): List<ManualValue>

    fun find(parameter: PhysiologyParameter): ManualValue?

    fun save(parameter: PhysiologyParameter, value: Double, updatedAt: java.time.Instant): ManualValue

    fun delete(parameter: PhysiologyParameter)

    /** The owner's choice for how the HR zones are built; null means automatic. */
    fun zoneMethod(): ZoneMethod?

    fun saveZoneMethod(method: ZoneMethod?)
}
