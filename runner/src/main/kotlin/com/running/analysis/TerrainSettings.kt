package com.running.analysis

import com.running.settings.db.AppSettingEntity
import com.running.settings.db.AppSettingJpaRepository
import com.running.tenant.TenantKey
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * `terrainAwarePerformanceEnabled` and the per-activity "Ignore elevation correction" override, kept in the
 * existing `app_settings` key/value table of the current database (the owner's or the tenant's). Default is off.
 * Nothing here touches activities, streams or EF; both are derived-analysis preferences. A write clears the cache and
 * bumps [revision], which is part of every derived-result cache key.
 */
@Component
class TerrainSettings(private val repository: AppSettingJpaRepository) {
    private data class Entry(val at: Long, val enabled: Boolean, val ignored: Set<Long>)

    private val cache = ConcurrentHashMap<TenantKey<Unit>, Entry>()

    private fun read(): Entry {
        val key = TenantKey.of(Unit)
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { now - it.at < TTL_MILLIS }?.let { return it }
        val rows = repository.findAll()
        val enabled = rows.firstOrNull { it.key == ENABLED_KEY }?.value == "true"
        val ignored = rows.filter { it.key.startsWith(IGNORE_PREFIX) }.mapNotNull { it.key.removePrefix(IGNORE_PREFIX).toLongOrNull() }.toSet()
        return Entry(now, enabled, ignored).also { cache[key] = it }
    }

    /** True only when the user switched terrain-aware analysis on. Every failure to read means off. */
    fun enabled(): Boolean = runCatching { read().enabled }.getOrDefault(false)

    fun setEnabled(on: Boolean) {
        if (on) repository.save(AppSettingEntity(ENABLED_KEY, "true", Instant.now()))
        else if (repository.existsById(ENABLED_KEY)) repository.deleteById(ENABLED_KEY)
        cache.remove(TenantKey.of(Unit))
    }

    fun ignored(activityId: Long): Boolean = runCatching { activityId in read().ignored }.getOrDefault(false)

    fun ignoredIds(): Set<Long> = runCatching { read().ignored }.getOrDefault(emptySet())

    fun setIgnored(activityId: Long, ignore: Boolean) {
        val key = IGNORE_PREFIX + activityId
        if (ignore) repository.save(AppSettingEntity(key, "true", Instant.now()))
        else if (repository.existsById(key)) repository.deleteById(key)
        cache.remove(TenantKey.of(Unit))
    }

    /** Part of every cache key of a derived result: a flag or override change makes older entries unreachable. */
    fun cacheSignature(activityId: Long): String =
        if (!enabled()) "off" else "on" + if (ignored(activityId)) "-ign" else ""

    companion object {
        const val ENABLED_KEY = "terrain_aware_performance"
        const val IGNORE_PREFIX = "ignore_elevation:"
        private const val TTL_MILLIS = 30_000L
    }
}
