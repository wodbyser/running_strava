package com.running.analysis

import com.running.strava.analysis.performance.CleanRun
import com.running.strava.analysis.performance.ElevationAssessment
import com.running.strava.analysis.performance.ElevationGate
import com.running.strava.analysis.performance.GradeAdjusted
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import com.running.tenant.TenantKey
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

/**
 * The elevation assessment and the GAP distance factor of one run, read from its stream and cached per
 * (run, ignore override, trail, gate version). Only called while terrain-aware analysis is on; never modifies data.
 */
@Component
class ElevationAssessments(
    private val activityRepository: ActivityRepository,
    private val terrain: TerrainSettings,
    private val dataRevision: DataRevision? = null,
) {
    init {
        dataRevision?.register { tenant -> evict(tenant) }
    }

    data class Entry(val assessment: ElevationAssessment, val gapDistanceFactor: Double?)

    private val cache = ConcurrentHashMap<TenantKey<Triple<Long, Pair<Boolean, String>, String>>, Entry>()

    fun of(activity: Activity): Entry {
        val ignored = terrain.ignored(activity.id)
        val classification = TerrainClassifier.resolve(activity)
        // The classification is part of the key, so a manual terrain change invalidates the elevation decision.
        val ground = "${classification.terrain.name}:${classification.technicality.name}"
        val key = TenantKey.of(Triple(activity.id, ignored to ground, "${ElevationGate.VERSION}|${dataRevision?.current() ?: 0L}"))
        cache[key]?.let { return it }
        val stream = activityRepository.findStreams(activity.id)
        val factor = stream?.let { CleanRun.clean(it, activity.movingTime.toDouble()) }
            ?.let { GradeAdjusted.distanceFactor(it.samples, it.hasGrade) }
        val entry = Entry(
            ElevationGate.assess(stream, ignored, terrain = classification.terrain, technicality = classification.technicality),
            factor,
        )
        if (stream != null) cache[key] = entry
        return entry
    }

    /** Forgets everything cached for one tenant (reset, delete, data change). */
    fun evict(tenant: String?) {
        cache.keys.removeIf { it.tenant == tenant }
    }
}
