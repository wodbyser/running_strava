package com.running.strava.db

import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainPersistence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.analysis.terrain.StoredTerrain
import jakarta.persistence.*
import java.time.ZonedDateTime

@Entity
@Table(name = "activities")
class ActivityEntity(
    @Id
    var id: Long = 0,
    var name: String = "",
    var distance: Float = 0f,
    @Column(name = "moving_time")
    var movingTime: Int = 0,
    @Column(name = "elapsed_time")
    var elapsedTime: Int = 0,
    @Column(name = "total_elevation_gain")
    var totalElevationGain: Float = 0f,
    var type: String = "",
    @Column(name = "sport_type")
    var sportType: String? = null,
    @Column(name = "start_date", columnDefinition = "TIMESTAMP WITH TIME ZONE")
    var startDate: ZonedDateTime = ZonedDateTime.now(),
    var timezone: String = "",
    @Column(name = "average_speed")
    var averageSpeed: Float = 0f,
    @Column(name = "max_speed")
    var maxSpeed: Float = 0f,
    @Column(name = "average_heartrate")
    var averageHeartrate: Float? = null,
    @Column(name = "max_heartrate")
    var maxHeartrate: Float? = null,
    @Column(name = "average_cadence")
    var averageCadence: Float? = null,
    @Column(name = "average_watts")
    var averageWatts: Float? = null,
    @Column(name = "max_watts")
    var maxWatts: Float? = null,
    @Column(name = "weighted_average_watts")
    var weightedAverageWatts: Int? = null,
    var kilojoules: Float? = null,
    @Column(name = "device_watts")
    var deviceWatts: Boolean? = null,
    @Column(columnDefinition = "TEXT")
    var description: String? = null,
    var calories: Float? = null,
    @Column(name = "suffer_score")
    var sufferScore: Int? = null,
    @Column(name = "has_heartrate")
    var hasHeartrate: Boolean = false,
    @Column(name = "elev_high")
    var elevHigh: Float? = null,
    @Column(name = "elev_low")
    var elevLow: Float? = null,
    @Column(name = "gear_id")
    var gearId: String? = null,
    @Column(name = "start_latlng")
    var startLatlng: String? = null,
    @Column(name = "end_latlng")
    var endLatlng: String? = null,
    @Column(name = "is_trainer")
    var isTrainer: Boolean = false,
    @Column(name = "is_commute")
    var isCommute: Boolean = false,
    @Column(name = "is_manual")
    var isManual: Boolean = false,
    @Column(name = "is_flagged")
    var isFlagged: Boolean = false,
    @Column(name = "workout_type")
    var workoutType: Int? = null,
    /** Strava best efforts (JSON), only present for activities fetched with details after this column existed. */
    @Column(name = "best_efforts_json", columnDefinition = "TEXT")
    var bestEffortsJson: String? = null,
    /** Set after a successful Strava detail fetch. Null on legacy rows and on rows whose detail call failed. */
    @Column(name = "detail_fetched_at", columnDefinition = "TIMESTAMP WITH TIME ZONE")
    var detailFetchedAt: ZonedDateTime? = null,
    /** Strava `external_id`. Additive, nullable. Used by the Garmin match dry run. */
    @Column(name = "external_id")
    var externalId: String? = null,
    @Column(name = "device_name")
    var deviceName: String? = null,
    /** Provenance. Additive, nullable on purpose: null means STRAVA, the owner's existing rows are never rewritten. */
    @Column(name = "source", length = 16)
    var source: String? = null,
    /** Terrain classification (plan 2.3). Additive, nullable; a manual confirmation is preserved by sync. */
    @Enumerated(EnumType.STRING)
    @Column(name = "terrain", length = 16)
    var terrain: Terrain? = null,
    @Enumerated(EnumType.STRING)
    @Column(name = "technicality", length = 24)
    var technicality: Technicality? = null,
    @Enumerated(EnumType.STRING)
    @Column(name = "terrain_source", length = 16)
    var terrainSource: TerrainSource? = null,
    @Enumerated(EnumType.STRING)
    @Column(name = "terrain_confidence", length = 16)
    var terrainConfidence: TerrainConfidence? = null,
    @Column(name = "terrain_confirmed")
    var terrainConfirmed: Boolean? = false,
    /** Weather at the start location/time (Open-Meteo). Additive, nullable; summary sync never overwrites them. */
    @Column(name = "weather_temperature_c")
    var weatherTemperatureC: Double? = null,
    @Column(name = "weather_apparent_c")
    var weatherApparentC: Double? = null,
    @Column(name = "weather_humidity_pct")
    var weatherHumidityPct: Double? = null,
    @Column(name = "weather_precipitation_mm")
    var weatherPrecipitationMm: Double? = null,
    @Column(name = "weather_wind_speed_kmh")
    var weatherWindSpeedKmh: Double? = null,
    @Column(name = "weather_wind_direction_deg")
    var weatherWindDirectionDeg: Double? = null,
    @Column(name = "weather_wind_gust_kmh")
    var weatherWindGustKmh: Double? = null,
    @Column(name = "weather_condition", length = 24)
    var weatherCondition: String? = null,
    @Column(name = "weather_source", length = 24)
    var weatherSource: String? = null,
)

@Entity
@Table(name = "activity_streams")
class ActivityStreamEntity(
    @Id
    @Column(name = "activity_id")
    var activityId: Long = 0,
    @Column(columnDefinition = "TEXT")
    var time: String? = null,
    @Column(columnDefinition = "TEXT")
    var distance: String? = null,
    @Column(columnDefinition = "TEXT")
    var latlng: String? = null,
    @Column(columnDefinition = "TEXT")
    var altitude: String? = null,
    @Column(columnDefinition = "TEXT")
    var heartrate: String? = null,
    @Column(columnDefinition = "TEXT")
    var cadence: String? = null,
    @Column(name = "velocity_smooth", columnDefinition = "TEXT")
    var velocitySmooth: String? = null,
    @Column(name = "grade_smooth", columnDefinition = "TEXT")
    var gradeSmooth: String? = null,
    @Column(columnDefinition = "TEXT")
    var temp: String? = null,
)

@Entity
@Table(name = "activity_laps")
class LapEntity(
    @Id
    var id: Long = 0,
    @Column(name = "activity_id")
    var activityId: Long = 0,
    var name: String? = null,
    @Column(name = "elapsed_time")
    var elapsedTime: Int = 0,
    @Column(name = "moving_time")
    var movingTime: Int = 0,
    @Column(name = "start_date", columnDefinition = "TIMESTAMP WITH TIME ZONE")
    var startDate: ZonedDateTime = ZonedDateTime.now(),
    @Column(name = "start_index")
    var startIndex: Int = 0,
    @Column(name = "end_index")
    var endIndex: Int = 0,
    var distance: Float = 0f,
    @Column(name = "average_speed")
    var averageSpeed: Float = 0f,
    @Column(name = "max_speed")
    var maxSpeed: Float = 0f,
    @Column(name = "average_heartrate")
    var averageHeartrate: Float? = null,
    @Column(name = "max_heartrate")
    var maxHeartrate: Float? = null,
    @Column(name = "average_cadence")
    var averageCadence: Float? = null,
    @Column(name = "lap_index")
    var lapIndex: Int = 0,
    var split: Int = 0,
)

@Entity
@Table(name = "sync_status")
class SyncStatusEntity(
    @Id
    var id: Long = 1,
    @Column(name = "last_sync_at", columnDefinition = "TIMESTAMP WITH TIME ZONE")
    var lastSyncAt: ZonedDateTime? = null,
    @Column(name = "last_activity_id")
    var lastActivityId: Long? = null,
    @Column(name = "activities_count")
    var activitiesCount: Int = 0,
    @Column(name = "is_syncing")
    var isSyncing: Boolean = false,
)
