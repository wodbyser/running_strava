package com.running.analysis

import com.running.tenant.TenantKey
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Version of the stored training data of the current tenant (IMP-01).
 *
 * Every write to activities, laps, streams, Garmin rows, physiology overrides, terrain settings or race goals bumps
 * the revision for that tenant. Every derived-result cache includes the revision in its key, so an edit/crop on
 * Strava is never served from a cache filled before the sync. Listeners clear the superseded entries per tenant,
 * so a sync does not let the maps grow forever. Tenant isolation comes from [TenantKey]: bumping tenant A never
 * changes tenant B's revision or evicts tenant B's entries.
 */
@Component
class DataRevision {
    private val revisions = ConcurrentHashMap<TenantKey<Unit>, AtomicLong>()
    private val listeners = CopyOnWriteArrayList<(String?) -> Unit>()

    /** The current revision for the tenant of this thread (single-user mode uses the null tenant). */
    fun current(): Long = revisions[TenantKey.of(Unit)]?.get() ?: 0L

    /** Registers a cache-clearing callback, called with the tenant whose data changed. */
    fun register(listener: (String?) -> Unit) {
        listeners += listener
    }

    /** Marks the stored data of the current tenant as changed and clears its derived caches. */
    fun bump() {
        val key = TenantKey.of(Unit)
        revisions.computeIfAbsent(key) { AtomicLong() }.incrementAndGet()
        PersonalBaselines.evict(key.tenant)
        listeners.forEach { it(key.tenant) }
    }
}
