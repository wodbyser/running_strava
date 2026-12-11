package com.running.physiology.db

import com.running.physiology.ManualValue
import com.running.physiology.PhysiologyParameter
import com.running.physiology.PhysiologyRepository
import com.running.physiology.ZoneMethod
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant

/**
 * Additive table, created by `ddl-auto: update`: one row per physiological parameter the owner overrode by hand.
 * The value is in the parameter's own unit (bpm, or m/s for the critical speed). No history: the page shows the
 * current manual value and when it was set.
 */
@Entity
@Table(name = "physiology_override")
class PhysiologyOverrideEntity(
    @Id @Column(name = "parameter", length = 40) var parameter: String = "",
    @Column(name = "parameter_value", nullable = false) var value: Double = 0.0,
    @Column(name = "updated_at", nullable = false) var updatedAt: Instant = Instant.EPOCH,
)

/** One row per preference (currently only the HR-zone method). Kept apart from the numeric overrides. */
@Entity
@Table(name = "physiology_preference")
class PhysiologyPreferenceEntity(
    @Id @Column(name = "preference_key", length = 40) var key: String = "",
    @Column(name = "preference_value", length = 40) var value: String = "",
)

interface PhysiologyOverrideJpaRepository : JpaRepository<PhysiologyOverrideEntity, String>

interface PhysiologyPreferenceJpaRepository : JpaRepository<PhysiologyPreferenceEntity, String>

@Repository
class PhysiologyRepositoryImpl(
    private val overrides: PhysiologyOverrideJpaRepository,
    private val preferences: PhysiologyPreferenceJpaRepository,
) : PhysiologyRepository {

    override fun findAll(): List<ManualValue> = overrides.findAll().mapNotNull { it.toManual() }

    override fun find(parameter: PhysiologyParameter): ManualValue? =
        overrides.findById(parameter.name).map { it.toManual() }.orElse(null)

    override fun save(parameter: PhysiologyParameter, value: Double, updatedAt: Instant): ManualValue {
        val entity = overrides.findById(parameter.name).orElse(PhysiologyOverrideEntity(parameter.name))
        entity.value = value
        entity.updatedAt = updatedAt
        return overrides.save(entity).toManual()!!
    }

    override fun delete(parameter: PhysiologyParameter) {
        if (overrides.existsById(parameter.name)) overrides.deleteById(parameter.name)
    }

    override fun zoneMethod(): ZoneMethod? =
        preferences.findById(ZONE_METHOD).map { ZoneMethod.parse(it.value) }.orElse(null)

    override fun saveZoneMethod(method: ZoneMethod?) {
        if (method == null || method == ZoneMethod.AUTO) {
            if (preferences.existsById(ZONE_METHOD)) preferences.deleteById(ZONE_METHOD)
            return
        }
        val entity = preferences.findById(ZONE_METHOD).orElse(PhysiologyPreferenceEntity(ZONE_METHOD))
        entity.value = method.name
        preferences.save(entity)
    }

    private fun PhysiologyOverrideEntity.toManual(): ManualValue? {
        val kind = PhysiologyParameter.entries.firstOrNull { it.name == parameter } ?: return null
        return ManualValue(kind, value, updatedAt)
    }

    private companion object {
        const val ZONE_METHOD = "zone_method"
    }
}
