package com.running.strava.spi

import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.strava.domain.SyncStatus
import java.time.ZonedDateTime

interface ActivityRepository {
    fun save(activity: Activity)
    fun saveAll(activities: List<Activity>)
    fun saveStreams(activityId: Long, streams: ActivityStream)
    fun saveLaps(activityId: Long, laps: List<Lap>)
    fun findById(id: Long): Activity?
    fun findStreams(activityId: Long): ActivityStream?

    /**
     * Stores only the terrain fields of one activity (plan 2.3), leaving every Strava/Garmin field and stream untouched.
     * Null terrain clears an automatic value; a manual confirmation passes confirmed = true.
     */
    fun updateTerrain(
        activityId: Long,
        terrain: Terrain?,
        technicality: Technicality?,
        source: TerrainSource?,
        confidence: TerrainConfidence?,
        confirmed: Boolean,
    ): Boolean = false

    /**
     * Stores only the weather fields of one activity (Open-Meteo hourly data), leaving every Strava/Garmin field and
     * stream untouched. A later Strava summary sync never clears them.
     */
    fun updateWeather(activityId: Long, weather: com.running.weather.Weather?): Boolean = false

    /**
     * Stores only the weather fields of several activities (backfill), leaving every Strava/Garmin field and stream
     * untouched, and bumps the data revision once at the end instead of once per activity.
     */
    fun updateWeatherBatch(weatherByActivityId: Map<Long, com.running.weather.Weather>): Int =
        weatherByActivityId.count { (id, weather) -> updateWeather(id, weather) }

    /** Ids of activities that have stored streams. Adapters should override this with a query that skips the stream data. */
    fun findIdsWithStreams(): Set<Long> = findAllIds().filter { findStreams(it) != null }.toSet()

    /**
     * Ids whose Strava detail call has not completed successfully. Adapters should override this with a query.
     * Legacy rows (no marker yet) that already have streams are assumed complete and excluded, so introducing this
     * column does not trigger a refetch of the whole history. New rows are marked only after a successful detail call.
     */
    fun findIdsMissingDetail(): Set<Long> = emptySet()
    fun markDetailFetched(activityId: Long, at: ZonedDateTime) {}
    fun findLaps(activityId: Long): List<Lap>
    fun findLapsForActivities(activityIds: Collection<Long>): Map<Long, List<Lap>>
    fun findAll(after: ZonedDateTime? = null): List<Activity>
    fun findAllIds(): Set<Long>
    fun findLatestActivityTimestamp(): ZonedDateTime?
    fun getSyncStatus(): SyncStatus
    fun updateSyncStatus(lastActivityId: Long?, lastSyncAt: ZonedDateTime)
}
