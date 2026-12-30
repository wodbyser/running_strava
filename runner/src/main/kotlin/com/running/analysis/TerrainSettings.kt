package com.running.analysis

import com.running.settings.db.AppSettingEntity
import com.running.settings.db.AppSettingJpaRepository
import com.running.strava.analysis.performance.ElevationGate
import com.running.strava.analysis.terrain.StoredTerrain
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.tenant.TenantKey
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * `terrainAwarePerformanceEnabled` and the per-activity "Ignore elevation correction" override, kept in the
 * existing `app_settings` key/value table of the current database (the owner's or the tenant's).
 *
 * GAP-EF is not validated against an independent elevation source, so turning the switch on requires an explicit
 * acknowledgement for the current [ElevationGate.VERSION]. A legacy `terrain_aware_performance = true` row without
 * that acknowledgement stays off until the user confirms it in the UI (audit 17 Dec 2026 §2.1). Default is off.
 * Nothing here touches activities, streams or EF; both are derived-analysis preferences. A write clears the cache
 * and bumps [revision] through [cacheSignature], which is part of every derived-result cache key.
 */
@Component
class TerrainSettings(
    private val repository: AppSettingJpaRepository,
    private val dataRevision: DataRevision? = null,
) {
    private data class Entry(val at: Long, val enabled: Boolean, val ignored: Set<Long>, val defaultTerrain: Terrain?)

    private val cache = ConcurrentHashMap<TenantKey<Unit>, Entry>()

    private fun read(): Entry {
        val key = TenantKey.of(Unit)
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { now - it.at < TTL_MILLIS }?.let { return it }
        val rows = repository.findAll()
        val requested = rows.firstOrNull { it.key == ENABLED_KEY }?.value == "true"
        val acknowledged = rows.firstOrNull { it.key == UNVALIDATED_ACK_KEY }?.value == ElevationGate.VERSION
        val enabled = requested && acknowledged
        val ignored = rows.filter { it.key.startsWith(IGNORE_PREFIX) }.mapNotNull { it.key.removePrefix(IGNORE_PREFIX).toLongOrNull() }.toSet()
        val defaultTerrain = when (val stored = rows.firstOrNull { it.key == DEFAULT_TERRAIN_KEY }?.value) {
            null -> Terrain.ROAD // new installs start with road/non-technical for new activities
            DEFAULT_TERRAIN_NONE -> null
            else -> Terrain.entries.firstOrNull { it.name.equals(stored, ignoreCase = true) && it != Terrain.UNKNOWN }
        }
        return Entry(now, enabled, ignored, defaultTerrain).also { cache[key] = it }
    }

    /**
     * Default terrain for a newly stored run (not a measurement). Existing activities are never changed by this
     * setting; only an activity inserted after the choice gets the stored default. Absent means road/non-technical.
     */
    fun defaultTerrain(): Terrain? = runCatching { read().defaultTerrain }.getOrNull()

    /** The stored default fields for a new activity row, or null when the owner chose no default. */
    fun newActivityTerrain(): StoredTerrain? = defaultTerrain()?.let {
        StoredTerrain(
            terrain = it,
            technicality = Technicality.NON_TECHNICAL,
            // NONE + a terrain is how the classifier recognises a stored default; the database check constraint on
            // terrain_source predates TerrainSource.DEFAULT and is not extended by ddl-auto update.
            source = TerrainSource.NONE,
            confidence = TerrainConfidence.LOW,
            confirmed = false,
        )
    }

    /** Saves the default for future activities only; null stores an explicit "no default". Existing rows stay. */
    fun setDefaultTerrain(terrain: Terrain?) {
        val value = terrain?.takeIf { it != Terrain.UNKNOWN }?.name ?: DEFAULT_TERRAIN_NONE
        repository.save(AppSettingEntity(DEFAULT_TERRAIN_KEY, value, Instant.now()))
        cache.remove(TenantKey.of(Unit))
        dataRevision?.bump()
    }

    /**
     * True only when the user switched terrain-aware analysis on AND explicitly acknowledged that GAP-EF is not
     * validated against an independent elevation source for the current gate version. Every failure means off.
     */
    fun enabled(): Boolean = runCatching { read().enabled }.getOrDefault(false)

    /**
     * Switching off removes both rows (no trace). Switching on requires [acknowledgeUnvalidated] and stores the
     * acknowledgement for the current gate version; without it nothing changes.
     */
    fun setEnabled(on: Boolean, acknowledgeUnvalidated: Boolean = false) {
        if (on && !acknowledgeUnvalidated) {
            throw IllegalArgumentException("Enabling terrain-aware analysis requires explicit acknowledgement that GAP-EF is unvalidated")
        }
        if (on) {
            val now = Instant.now()
            repository.save(AppSettingEntity(ENABLED_KEY, "true", now))
            repository.save(AppSettingEntity(UNVALIDATED_ACK_KEY, ElevationGate.VERSION, now))
        } else {
            listOf(ENABLED_KEY, UNVALIDATED_ACK_KEY).forEach { if (repository.existsById(it)) repository.deleteById(it) }
        }
        cache.remove(TenantKey.of(Unit))
        dataRevision?.bump()
    }

    fun ignored(activityId: Long): Boolean = runCatching { activityId in read().ignored }.getOrDefault(false)

    fun ignoredIds(): Set<Long> = runCatching { read().ignored }.getOrDefault(emptySet())

    fun setIgnored(activityId: Long, ignore: Boolean) {
        val key = IGNORE_PREFIX + activityId
        if (ignore) repository.save(AppSettingEntity(key, "true", Instant.now()))
        else if (repository.existsById(key)) repository.deleteById(key)
        cache.remove(TenantKey.of(Unit))
        dataRevision?.bump()
    }

    /** Part of every cache key of a derived result: a flag or override change makes older entries unreachable. */
    fun cacheSignature(activityId: Long): String =
        if (!enabled()) "off" else "on" + if (ignored(activityId)) "-ign" else ""

    companion object {
        const val ENABLED_KEY = "terrain_aware_performance"
        const val UNVALIDATED_ACK_KEY = "terrain_aware_performance_unvalidated_ack"
        const val IGNORE_PREFIX = "ignore_elevation:"
        const val DEFAULT_TERRAIN_KEY = "default_terrain_for_new_activities"
        const val DEFAULT_TERRAIN_NONE = "NONE"
        private const val TTL_MILLIS = 30_000L
    }
}
