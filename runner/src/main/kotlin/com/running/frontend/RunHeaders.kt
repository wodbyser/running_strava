package com.running.frontend

import com.running.analysis.PerfDates
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.Format
import com.running.strava.analysis.speedMs
import com.running.strava.domain.Activity
import java.util.Locale

/**
 * The one header for the three pages that show a single training (improvement plan 3.2): Overzicht, Analyse and
 * Beoordeling are the same training, so they look the same and the user sees one page with three tabs.
 * Analyse appears only when the run has detail measurements, Beoordeling only for a run; a ride has Overzicht alone.
 */
data class RunHeader(
    val id: Long,
    val name: String,
    val date: String,
    val type: String,
    val typeClass: String,
    val facts: List<Pair<String, String>>,
    val analyse: Boolean,
    val rate: Boolean,
    val active: String,
    /** Only when the training is in Strava; null keeps the action out of the header. */
    val stravaUrl: String?,
)

object RunHeaders {
    const val OVERVIEW = "overview"
    const val ANALYSE = "analyse"
    const val RATE = "rate"

    fun of(a: Activity, active: String, analyse: Boolean, rate: Boolean, withFacts: Boolean = true, stravaUrl: String? = null): RunHeader {
        val facts = if (!withFacts) emptyList() else buildList {
            if (a.distance > 0) add("Afstand" to "%.2f km".format(Locale.ROOT, a.distance / 1000))
            if (a.averageSpeed > 0) add("Tempo" to Format.pace(a.speedMs()))
            if (a.movingTime > 0) add("Duur" to Format.duration(a.movingTime))
            a.averageHeartrate?.let { add("Gem. HR" to Format.hr(it)) }
        }
        return RunHeader(
            id = a.id,
            name = a.name,
            date = PerfDates.day(ActivityTime.localDate(a)),
            type = displayType(a.type),
            typeClass = typeClass(a.type),
            facts = facts,
            analyse = analyse,
            rate = rate,
            active = active,
            stravaUrl = stravaUrl,
        )
    }

    fun displayType(type: String): String = when (type) {
        "Run" -> "Loop"
        "TrailRun" -> "Trail"
        "VirtualRun" -> "Virtueel"
        "Ride" -> "Fiets"
        "VirtualRide" -> "Virtueel"
        "Swim" -> "Zwem"
        "Walk" -> "Wandeling"
        "Hike" -> "Wandeltocht"
        "WeightTraining" -> "Kracht"
        "EBikeRide" -> "E-bike"
        else -> type
    }

    fun typeClass(type: String): String = when (type) {
        "Run", "TrailRun", "VirtualRun" -> "run"
        "Ride", "VirtualRide" -> "ride"
        "Swim" -> "swim"
        else -> "other"
    }
}
