package com.running.strava.analysis

import com.running.strava.domain.Activity

/** One definition of the Strava activity kind. Strava keeps `type` = "Run" for trail runs; only `sport_type` says "TrailRun". */
object ActivitySurface {
    fun stravaType(a: Activity): String = a.sportType?.takeIf { it.isNotBlank() } ?: a.type

    fun isTrail(a: Activity): Boolean = stravaType(a) == "TrailRun"
}
