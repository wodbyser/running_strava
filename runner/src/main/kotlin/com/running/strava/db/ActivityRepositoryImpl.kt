package com.running.strava.db

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.analysis.TerrainSettings
import com.running.strava.analysis.isRun
import com.running.strava.analysis.terrain.StoredTerrain
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainPersistence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.domain.Activity
import com.running.strava.domain.BestEffort
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.strava.domain.SyncStatus
import com.running.strava.spi.ActivityRepository
import com.running.weather.Weather
import com.running.weather.WeatherCondition
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

interface ActivityJpaRepository : JpaRepository<ActivityEntity, Long> {
    @Query("SELECT a.id FROM ActivityEntity a")
    fun findAllIds(): List<Long>

    /** Unmarked rows with streams are legacy rows: assume their detail was fetched, so no mass refetch on deploy. */
    @Query("SELECT a.id FROM ActivityEntity a WHERE a.detailFetchedAt IS NULL AND a.id NOT IN (SELECT s.activityId FROM ActivityStreamEntity s)")
    fun findIdsMissingDetail(): List<Long>

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE ActivityEntity a SET a.detailFetchedAt = :at WHERE a.id = :id")
    fun markDetailFetched(@Param("id") id: Long, @Param("at") at: ZonedDateTime)
}
interface ActivityStreamJpaRepository : JpaRepository<ActivityStreamEntity, Long> {
    @Query("SELECT s.activityId FROM ActivityStreamEntity s")
    fun findAllActivityIds(): List<Long>
}
interface LapJpaRepository : JpaRepository<LapEntity, Long> {
    fun findByActivityIdOrderByLapIndexAsc(activityId: Long): List<LapEntity>
    fun findByActivityIdInOrderByActivityIdAscLapIndexAsc(activityIds: Collection<Long>): List<LapEntity>
    fun deleteByActivityId(activityId: Long)
}
interface SyncStatusJpaRepository : JpaRepository<SyncStatusEntity, Long>

@Repository
class ActivityRepositoryImpl(
    private val activityJpaRepository: ActivityJpaRepository,
    private val streamJpaRepository: ActivityStreamJpaRepository,
    private val lapJpaRepository: LapJpaRepository,
    private val syncStatusJpaRepository: SyncStatusJpaRepository,
    private val mapper: ObjectMapper,
    private val dataRevision: com.running.analysis.DataRevision? = null,
    private val terrainSettings: TerrainSettings? = null,
) : ActivityRepository {

    override fun save(activity: Activity) {
        val existing = activityJpaRepository.findById(activity.id).orElse(null)
        activityJpaRepository.save(toEntity(activity, existing))
        activity.laps?.let { saveLaps(activity.id, it) }
        dataRevision?.bump()
    }

    override fun saveAll(activities: List<Activity>) {
        // Summary lists from Strava carry no best efforts: never overwrite ones stored from a detail fetch.
        // The same goes for device_name, which only the detail call carries.
        val existing = activityJpaRepository.findAllById(activities.map { it.id }).associateBy { it.id }
        activityJpaRepository.saveAll(activities.map { toEntity(it, existing[it.id]) })
        activities.forEach { activity -> activity.laps?.let { saveLaps(activity.id, it) } }
        if (activities.isNotEmpty()) dataRevision?.bump()
    }

    override fun updateTerrain(
        activityId: Long,
        terrain: Terrain?,
        technicality: Technicality?,
        source: TerrainSource?,
        confidence: TerrainConfidence?,
        confirmed: Boolean,
    ): Boolean {
        val entity = activityJpaRepository.findById(activityId).orElse(null) ?: return false
        entity.terrain = terrain
        entity.technicality = technicality
        entity.terrainSource = source
        entity.terrainConfidence = confidence
        entity.terrainConfirmed = confirmed
        activityJpaRepository.save(entity)
        dataRevision?.bump()
        return true
    }

    override fun updateWeather(activityId: Long, weather: Weather?): Boolean {
        val entity = activityJpaRepository.findById(activityId).orElse(null) ?: return false
        applyWeather(entity, weather)
        activityJpaRepository.save(entity)
        dataRevision?.bump()
        return true
    }

    @Transactional
    override fun updateWeatherBatch(weatherByActivityId: Map<Long, Weather>): Int {
        if (weatherByActivityId.isEmpty()) return 0
        val entities = activityJpaRepository.findAllById(weatherByActivityId.keys).associateBy { it.id }
        val updated = weatherByActivityId.mapNotNull { (id, weather) -> entities[id]?.let { entity ->
            applyWeather(entity, weather)
            entity
        } }
        if (updated.isNotEmpty()) {
            activityJpaRepository.saveAll(updated)
            dataRevision?.bump()
        }
        return updated.size
    }

    private fun applyWeather(entity: ActivityEntity, weather: Weather?) {
        entity.weatherTemperatureC = weather?.temperatureC
        entity.weatherApparentC = weather?.apparentTemperatureC
        entity.weatherHumidityPct = weather?.humidityPct
        entity.weatherPrecipitationMm = weather?.precipitationMm
        entity.weatherWindSpeedKmh = weather?.windSpeedKmh
        entity.weatherWindDirectionDeg = weather?.windDirectionDeg
        entity.weatherWindGustKmh = weather?.windGustKmh
        entity.weatherCondition = weather?.condition?.name
        entity.weatherSource = weather?.source
    }

    override fun saveStreams(activityId: Long, streams: ActivityStream) {
        streamJpaRepository.save(ActivityStreamEntity(
            activityId = activityId,
            time = toJson(streams.time),
            distance = toJson(streams.distance),
            latlng = toJson(streams.latlng),
            altitude = toJson(streams.altitude),
            heartrate = toJson(streams.heartrate),
            cadence = toJson(streams.cadence),
            velocitySmooth = toJson(streams.velocitySmooth),
            gradeSmooth = toJson(streams.gradeSmooth),
            temp = toJson(streams.temp),
        ))
        dataRevision?.bump()
    }

    override fun saveLaps(activityId: Long, laps: List<Lap>) {
        lapJpaRepository.deleteByActivityId(activityId)
        lapJpaRepository.saveAll(laps.map { toLapEntity(activityId, it) })
        dataRevision?.bump()
    }

    override fun findLaps(activityId: Long): List<Lap> {
        return lapJpaRepository.findByActivityIdOrderByLapIndexAsc(activityId).map { toDomainLap(it) }
    }

    override fun findLapsForActivities(activityIds: Collection<Long>): Map<Long, List<Lap>> {
        if (activityIds.isEmpty()) return emptyMap()
        return lapJpaRepository.findByActivityIdInOrderByActivityIdAscLapIndexAsc(activityIds)
            .groupBy({ it.activityId }, { toDomainLap(it) })
    }

    override fun findAllIds(): Set<Long> {
        return activityJpaRepository.findAllIds().toSet()
    }

    override fun findIdsWithStreams(): Set<Long> = streamJpaRepository.findAllActivityIds().toSet()

    override fun findIdsMissingDetail(): Set<Long> = activityJpaRepository.findIdsMissingDetail().toSet()

    override fun markDetailFetched(activityId: Long, at: ZonedDateTime) {
        activityJpaRepository.markDetailFetched(activityId, at)
        dataRevision?.bump()
    }

    override fun findStreams(activityId: Long): ActivityStream? {
        return streamJpaRepository.findById(activityId)
            .map { toDomainStream(it) }
            .orElse(null)
    }

    override fun findById(id: Long): Activity? {
        return activityJpaRepository.findById(id).map { toDomain(it) }.orElse(null)
    }

    override fun findAll(after: ZonedDateTime?): List<Activity> {
        val entities = if (after != null) {
            activityJpaRepository.findAll().filter { it.startDate.isAfter(after) }
        } else {
            activityJpaRepository.findAll()
        }
        return entities.map { toDomain(it) }
    }

    override fun findLatestActivityTimestamp(): ZonedDateTime? {
        return activityJpaRepository.findAll()
            .maxByOrNull { it.startDate }
            ?.startDate
    }

    override fun getSyncStatus(): SyncStatus {
        val entity = syncStatusJpaRepository.findById(1).orElse(SyncStatusEntity())
        return SyncStatus(
            lastSyncAt = entity.lastSyncAt,
            lastActivityId = entity.lastActivityId,
            activitiesCount = entity.activitiesCount,
            isSyncing = entity.isSyncing,
        )
    }

    override fun updateSyncStatus(lastActivityId: Long?, lastSyncAt: ZonedDateTime) {
        val entity = syncStatusJpaRepository.findById(1).orElse(SyncStatusEntity())
        entity.lastSyncAt = lastSyncAt
        entity.lastActivityId = lastActivityId
        entity.activitiesCount = activityJpaRepository.count().toInt()
        syncStatusJpaRepository.save(entity)
    }

    private fun toEntity(activity: Activity, existing: ActivityEntity? = null): ActivityEntity {
        val incomingTerrain = StoredTerrain.of(activity)
        val existingTerrain = existing?.let {
            StoredTerrain(it.terrain, it.technicality, it.terrainSource, it.terrainConfidence, it.terrainConfirmed == true)
        }
        val merged = TerrainPersistence.merge(incomingTerrain, existingTerrain)
        // Only a newly inserted run without any terrain gets the stored default. Existing rows (including legacy
        // UNKNOWN ones) are never rewritten, and explicit Strava TrailRun metadata is never pre-empted by it.
        val terrain = if (
            existing == null && merged.terrain == null && activity.isRun() && !TerrainClassifier.stravaTrail(activity)
        ) {
            terrainSettings?.newActivityTerrain() ?: merged
        } else {
            merged
        }
        val weather = activity.weather ?: existing?.let { weatherOf(it) }
        return ActivityEntity(
        id = activity.id,
        name = activity.name,
        distance = activity.distance,
        movingTime = activity.movingTime,
        elapsedTime = activity.elapsedTime,
        totalElevationGain = activity.totalElevationGain,
        type = activity.type,
        sportType = activity.sportType,
        startDate = activity.startDate,
        timezone = activity.timezone,
        averageSpeed = activity.averageSpeed,
        maxSpeed = activity.maxSpeed,
        averageHeartrate = activity.averageHeartrate,
        maxHeartrate = activity.maxHeartrate,
        averageCadence = activity.averageCadence,
        averageWatts = activity.averageWatts,
        maxWatts = activity.maxWatts,
        weightedAverageWatts = activity.weightedAverageWatts,
        kilojoules = activity.kilojoules,
        deviceWatts = activity.deviceWatts,
        description = activity.description,
        calories = activity.calories,
        sufferScore = activity.sufferScore,
        hasHeartrate = activity.hasHeartrate,
        elevHigh = activity.elevHigh,
        elevLow = activity.elevLow,
        gearId = activity.gearId,
        startLatlng = toJson(activity.startLatlng),
        endLatlng = toJson(activity.endLatlng),
        isTrainer = activity.isTrainer,
        isCommute = activity.isCommute,
        isManual = activity.isManual,
        isFlagged = activity.isFlagged,
        workoutType = activity.workoutType,
        bestEffortsJson = activity.bestEfforts?.let { toJson(it) } ?: existing?.bestEffortsJson,
        detailFetchedAt = existing?.detailFetchedAt,
        externalId = activity.externalId ?: existing?.externalId,
        deviceName = activity.deviceName ?: existing?.deviceName,
        source = activity.source ?: existing?.source,
        terrain = terrain.terrain,
        technicality = terrain.technicality,
        terrainSource = terrain.source,
        terrainConfidence = terrain.confidence,
        terrainConfirmed = terrain.confirmed,
        weatherTemperatureC = weather?.temperatureC,
        weatherApparentC = weather?.apparentTemperatureC,
        weatherHumidityPct = weather?.humidityPct,
        weatherPrecipitationMm = weather?.precipitationMm,
        weatherWindSpeedKmh = weather?.windSpeedKmh,
        weatherWindDirectionDeg = weather?.windDirectionDeg,
        weatherWindGustKmh = weather?.windGustKmh,
        weatherCondition = weather?.condition?.name,
        weatherSource = weather?.source,
    )
    }

    private fun weatherOf(entity: ActivityEntity): Weather? {
        val temp = entity.weatherTemperatureC ?: return null
        val condition = entity.weatherCondition?.let { name ->
            runCatching { WeatherCondition.valueOf(name) }.getOrDefault(WeatherCondition.UNKNOWN)
        } ?: WeatherCondition.UNKNOWN
        return Weather(
            temperatureC = temp,
            apparentTemperatureC = entity.weatherApparentC,
            humidityPct = entity.weatherHumidityPct,
            precipitationMm = entity.weatherPrecipitationMm,
            windSpeedKmh = entity.weatherWindSpeedKmh,
            windDirectionDeg = entity.weatherWindDirectionDeg,
            windGustKmh = entity.weatherWindGustKmh,
            condition = condition,
            source = entity.weatherSource ?: "OPEN_METEO",
        )
    }

    private fun toDomain(entity: ActivityEntity) = Activity(
        id = entity.id,
        name = entity.name,
        distance = entity.distance,
        movingTime = entity.movingTime,
        elapsedTime = entity.elapsedTime,
        totalElevationGain = entity.totalElevationGain,
        type = entity.type,
        sportType = entity.sportType,
        startDate = entity.startDate,
        timezone = entity.timezone,
        averageSpeed = entity.averageSpeed,
        maxSpeed = entity.maxSpeed,
        averageHeartrate = entity.averageHeartrate,
        maxHeartrate = entity.maxHeartrate,
        averageCadence = entity.averageCadence,
        averageWatts = entity.averageWatts,
        maxWatts = entity.maxWatts,
        weightedAverageWatts = entity.weightedAverageWatts,
        kilojoules = entity.kilojoules,
        deviceWatts = entity.deviceWatts,
        description = entity.description,
        calories = entity.calories,
        sufferScore = entity.sufferScore,
        hasHeartrate = entity.hasHeartrate,
        elevHigh = entity.elevHigh,
        elevLow = entity.elevLow,
        gearId = entity.gearId,
        startLatlng = fromJson(entity.startLatlng),
        endLatlng = fromJson(entity.endLatlng),
        isTrainer = entity.isTrainer,
        isCommute = entity.isCommute,
        isManual = entity.isManual,
        isFlagged = entity.isFlagged,
        workoutType = entity.workoutType,
        originalStartDate = null,
        laps = null,
        splits = null,
        bestEfforts = entity.bestEffortsJson?.let { json ->
            runCatching { fromJson<BestEffort>(json) }.getOrNull()
        },
        externalId = entity.externalId,
        deviceName = entity.deviceName,
        source = entity.source,
        terrain = entity.terrain,
        technicality = entity.technicality,
        terrainSource = entity.terrainSource,
        terrainConfidence = entity.terrainConfidence,
        terrainConfirmed = entity.terrainConfirmed == true,
        weather = weatherOf(entity),
    )

    private fun toDomainStream(entity: ActivityStreamEntity) = ActivityStream(
        time = fromJson(entity.time),
        distance = fromJson(entity.distance),
        latlng = entity.latlng?.let { mapper.readValue(it, mapper.typeFactory.constructCollectionType(List::class.java, List::class.java)) as? List<List<Double>> },
        altitude = fromJson(entity.altitude),
        heartrate = fromJson(entity.heartrate),
        cadence = fromJson(entity.cadence),
        velocitySmooth = fromJson(entity.velocitySmooth),
        gradeSmooth = fromJson(entity.gradeSmooth),
        temp = fromJson(entity.temp),
    )

    private fun toLapEntity(activityId: Long, lap: Lap) = LapEntity(
        id = lap.id,
        activityId = activityId,
        name = lap.name,
        elapsedTime = lap.elapsedTime,
        movingTime = lap.movingTime,
        startDate = lap.startDate,
        startIndex = lap.startIndex,
        endIndex = lap.endIndex,
        distance = lap.distance,
        averageSpeed = lap.averageSpeed,
        maxSpeed = lap.maxSpeed,
        averageHeartrate = lap.averageHeartrate,
        maxHeartrate = lap.maxHeartrate,
        averageCadence = lap.averageCadence,
        lapIndex = lap.lapIndex,
        split = lap.split,
    )

    private fun toDomainLap(entity: LapEntity) = Lap(
        id = entity.id,
        name = entity.name,
        elapsedTime = entity.elapsedTime,
        movingTime = entity.movingTime,
        startDate = entity.startDate,
        startIndex = entity.startIndex,
        endIndex = entity.endIndex,
        distance = entity.distance,
        averageSpeed = entity.averageSpeed,
        maxSpeed = entity.maxSpeed,
        averageHeartrate = entity.averageHeartrate,
        maxHeartrate = entity.maxHeartrate,
        averageCadence = entity.averageCadence,
        lapIndex = entity.lapIndex,
        split = entity.split,
    )

    private fun toJson(value: Any?): String? {
        if (value == null) return null
        return mapper.writeValueAsString(value)
    }

    private inline fun <reified T> fromJson(json: String?): List<T>? {
        if (json == null) return null
        return mapper.readValue(json, mapper.typeFactory.constructCollectionType(List::class.java, T::class.java))
    }
}
