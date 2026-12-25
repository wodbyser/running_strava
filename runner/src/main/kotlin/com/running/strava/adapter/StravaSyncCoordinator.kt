package com.running.strava.adapter

import com.running.tenant.TenantContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** The result of a guarded Strava run: the operation's result, or busy when this tenant already has one running. */
sealed interface StravaRun<out T> {
    data class Done<T>(val result: T) : StravaRun<T>
    data object Busy : StravaRun<Nothing>
}

/**
 * One Strava operation (sync, fetch, recheck or backfill) at a time per tenant. A second trigger for the same tenant
 * gets [StravaRun.Busy] and makes no Strava call or database write; another tenant keeps its own flag and can run
 * concurrently. The flag lives in memory, so a restart releases it naturally. Mirrors GarminSyncCoordinator.
 */
class StravaSyncCoordinator {
    private val running = ConcurrentHashMap<String, AtomicBoolean>()

    private fun flag(): AtomicBoolean = running.computeIfAbsent(TenantContext.current() ?: NO_TENANT) { AtomicBoolean(false) }

    val isRunning: Boolean get() = flag().get()

    fun <T> run(job: () -> T): StravaRun<T> {
        val flag = flag()
        if (!flag.compareAndSet(false, true)) return StravaRun.Busy
        return try {
            StravaRun.Done(job())
        } finally {
            flag.set(false)
        }
    }

    private companion object {
        const val NO_TENANT = ""
    }
}
