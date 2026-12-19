package com.running.analysis

import com.running.garmin.spi.GarminRepository
import com.running.strava.analysis.isRun
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.domain.Activity
import com.running.strava.domain.SessionClassifier
import com.running.strava.domain.SessionType
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service

/**
 * The kind of session per activity (wedstrijd, interval, tempo, rustig, ...), recognised from the laps the same way as
 * on the Prestaties and Trainingen vergelijken pages. A list can be filtered and counted by it, and one run keeps one
 * verdict on every page because the laps and the runner's own baseline are loaded once here.
 *
 * The training list also offers "Trail" in that same filter. That is the terrain of the run ([trailIds]), not a
 * session type, and it is matched on its own.
 */
@Service
class SessionKindService(
    private val activityRepository: ActivityRepository,
    private val garminRepository: GarminRepository,
    private val overrides: PhysiologyOverrides? = null,
) {
    /** One choice of a "Soort training" filter: the value in the URL, the Dutch label and how many activities it holds. */
    data class Option(val value: String, val label: String, val count: Int, val title: String? = null)

    companion object {
        /** Filter value for trail runs; it sits in the same select as the session types but is not one. */
        const val TRAIL = "trail"
    }

    /**
     * Session type per run, keyed by activity id. Other sports (a ride, a swim) have no session type and stay out of
     * the map; the page shows them when no kind is chosen.
     */
    fun kinds(activities: List<Activity>): Map<Long, SessionType> {
        val runs = activities.filter { it.isRun() }
        if (runs.isEmpty()) return emptyMap()
        val laps = activityRepository.findLapsForActivities(runs.map { it.id })
        val baseline = PersonalBaselines.of(activityRepository, garminRepository, overrides)
        return runs.associate { a ->
            a.id to SessionClassifier.classify(laps[a.id].orEmpty(), a.workoutType, TerrainClass.elevationPerKm(a), a, baseline)
        }
    }

    /** The filter choices for the kinds that occur in [kinds], with their counts; kinds that do not occur are left out. */
    fun options(kinds: Collection<SessionType>): List<Option> {
        val counts = kinds.groupingBy { it }.eachCount()
        return SessionType.entries.mapNotNull { t ->
            counts[t]?.let { Option(t.name.lowercase(), RunComparisonPage.typeLabel(t), it) }
        }
    }

    /** The kind with this URL value, or null when the value is unknown (then nothing is filtered). */
    fun parse(value: String?): SessionType? =
        value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?.let { v -> SessionType.entries.firstOrNull { it.name.lowercase() == v } }

    /**
     * Ids of the runs with trail terrain, from the one central terrain verdict ([TerrainClassifier], where a manual
     * label always wins). Trail is not a session type: it is the ground of the run, so the laps never decide it.
     */
    fun trailIds(activities: List<Activity>): Set<Long> =
        activities.filter { it.isRun() && TerrainClassifier.resolve(it).terrain == Terrain.TRAIL }.map { it.id }.toSet()

    /** The trail choice for a filter holding [count] trail runs, or null when the list has none. */
    fun trailOption(count: Int): Option? =
        count.takeIf { it > 0 }?.let {
            Option(TRAIL, Terrain.TRAIL.label, it, "Trail: je terreinlabel (${Terrain.TRAIL.full.lowercase()})")
        }

    /** True when the "Soort training" value asks for trail runs instead of a session type. */
    fun isTrail(value: String?): Boolean = value?.trim()?.equals(TRAIL, ignoreCase = true) == true
}
