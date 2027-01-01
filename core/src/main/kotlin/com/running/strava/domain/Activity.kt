package com.running.strava.domain

import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.weather.Weather
import java.time.ZonedDateTime

data class Activity(
    val id: Long,
    val name: String,
    val distance: Float,
    val movingTime: Int,
    val elapsedTime: Int,
    val totalElevationGain: Float,
    val type: String,
    val sportType: String?,
    val startDate: ZonedDateTime,
    val timezone: String,
    val averageSpeed: Float,
    val maxSpeed: Float,
    val averageHeartrate: Float?,
    val maxHeartrate: Float?,
    val averageCadence: Float?,
    val averageWatts: Float?,
    val maxWatts: Float?,
    val weightedAverageWatts: Int?,
    val kilojoules: Float?,
    val deviceWatts: Boolean?,
    val description: String?,
    val calories: Float?,
    val sufferScore: Int?,
    val hasHeartrate: Boolean,
    val elevHigh: Float?,
    val elevLow: Float?,
    val gearId: String?,
    val startLatlng: List<Double>?,
    val endLatlng: List<Double>?,
    val isTrainer: Boolean,
    val isCommute: Boolean,
    val isManual: Boolean,
    val isFlagged: Boolean,
    val workoutType: Int?,
    val originalStartDate: ZonedDateTime?,
    val laps: List<Lap>?,
    val splits: List<Split>?,
    val bestEfforts: List<BestEffort>?,
    /** Strava `external_id` (origin file or service). Used only for the Garmin match dry run. */
    val externalId: String? = null,
    val deviceName: String? = null,
    /** Provenance: null or `STRAVA` for Strava rows, `GARMIN` for rows projected from Garmin (multi-user, GARMIN mode). */
    val source: String? = null,
    /**
     * Terrain classification stored for this activity (plan 2.3). A manual choice sets [terrainConfirmed] and is never
     * overwritten by a Strava sync or automatic detection. Derived values are resolved by the central classifier.
     */
    val terrain: Terrain? = null,
    val technicality: Technicality? = null,
    val terrainSource: TerrainSource? = null,
    val terrainConfidence: TerrainConfidence? = null,
    val terrainConfirmed: Boolean = false,
    /** Hourly weather at the start location/time (Open-Meteo), null when it was never fetched or had no data. */
    val weather: Weather? = null,
)

data class Lap(
    val id: Long,
    val name: String?,
    val elapsedTime: Int,
    val movingTime: Int,
    val startDate: ZonedDateTime,
    val startIndex: Int,
    val endIndex: Int,
    val distance: Float,
    val averageSpeed: Float,
    val maxSpeed: Float,
    val averageHeartrate: Float?,
    val maxHeartrate: Float?,
    val averageCadence: Float?,
    val lapIndex: Int,
    val split: Int,
)

data class Split(
    val distance: Float,
    val elapsedTime: Int,
    val movingTime: Int,
    val averageSpeed: Float,
    val averageHeartrate: Float?,
    val averageCadence: Float?,
    val averageGradeAdjustedSpeed: Float?,
    val paceZone: Int?,
    val splits: Int,
)

data class BestEffort(
    val id: Long,
    val name: String,
    val elapsedTime: Int,
    val movingTime: Int,
    val distance: Float,
    val startDate: ZonedDateTime,
    val startIndex: Int,
    val endIndex: Int,
    val isUserBestEffort: Boolean?,
)
