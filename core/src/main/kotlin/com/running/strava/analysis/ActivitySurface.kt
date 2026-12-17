package com.running.strava.analysis

import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.domain.Activity

/**
 * One definition of the Strava activity kind. Strava keeps `type` = "Run" for trail runs; only `sport_type` says
 * "TrailRun". Terrain classification itself lives in [TerrainClassifier]; this only exposes the raw Strava kind.
 */
object ActivitySurface {
    fun stravaType(a: Activity): String = a.sportType?.takeIf { it.isNotBlank() } ?: a.type

    /**
     * Explicit trail metadata from Strava only. For the full terrain classification (manual override, OSM, title
     * suggestion) ask the central classifier instead.
     */
    fun isTrail(a: Activity): Boolean = TerrainClassifier.stravaTrail(a)
}
