package com.running.analysis

import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.Format
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainClassification
import com.running.strava.analysis.terrain.TerrainReviewCandidate

/** One row of the terrain review page: what the app thinks, why it asks, and the controls to confirm or change it. */
data class TerrainRow(
    val id: Long,
    val name: String,
    val date: String,
    val distance: String,
    val reasoning: List<String>,
    val classification: String,
    val terrain: String,
    val technicality: String,
    val confirmed: Boolean,
    val source: String,
    val suggestion: String?,
)

data class TerrainOption(val value: String, val label: String)

/** View model for the terrain review and classification page. No page invents its own terrain rule. */
data class TerrainPage(
    val review: List<TerrainRow>,
    val unknown: List<TerrainRow>,
    val confirmedCount: Int,
    val trailCount: Int,
    val roadCount: Int,
    val mixedCount: Int,
    val unknownCount: Int,
    val osmHint: String,
) {
    val isEmpty: Boolean get() = review.isEmpty() && unknown.isEmpty()
}

object TerrainPageBuilder {
    val TERRAIN_OPTIONS: List<TerrainOption> = listOf(
        TerrainOption(Terrain.ROAD.name, Terrain.ROAD.full),
        TerrainOption(Terrain.TRAIL.name, Terrain.TRAIL.full),
        TerrainOption(Terrain.MIXED.name, Terrain.MIXED.full),
        TerrainOption(Terrain.UNKNOWN.name, Terrain.UNKNOWN.full),
    )
    val TECHNICALITY_OPTIONS: List<TerrainOption> = listOf(
        TerrainOption(Technicality.UNKNOWN.name, Technicality.UNKNOWN.label),
        TerrainOption(Technicality.NON_TECHNICAL.name, Technicality.NON_TECHNICAL.label),
        TerrainOption(Technicality.TECHNICAL.name, Technicality.TECHNICAL.label),
    )

    fun row(c: TerrainReviewCandidate): TerrainRow {
        val a = c.activity
        return row(a.id, a.name, ActivityTime.localDate(a), a.distance, c.reasons, c.classification)
    }

    fun row(
        id: Long,
        name: String,
        date: java.time.LocalDate,
        distanceMeters: Float,
        reasons: List<String>,
        c: TerrainClassification,
    ) = TerrainRow(
        id = id,
        name = name,
        date = PerfDates.day(date),
        distance = Format.km(distanceMeters.toDouble()),
        reasoning = reasons,
        classification = c.describe(),
        terrain = c.terrain.name,
        technicality = c.technicality.name,
        confirmed = c.confirmed,
        source = c.source.label,
        suggestion = c.suggestion?.let { "${it.terrain.full} — ${it.reason}" },
    )

    fun build(
        review: List<TerrainReviewCandidate>,
        unknown: List<TerrainReviewCandidate>,
        all: List<com.running.strava.domain.Activity>,
        classify: (com.running.strava.domain.Activity) -> TerrainClassification,
    ): TerrainPage {
        val classes = all.associate { it.id to classify(it) }
        val counts = classes.values.groupingBy { it.terrain }.eachCount()
        return TerrainPage(
            review = review.map(::row),
            unknown = unknown.map(::row),
            confirmedCount = classes.values.count { it.confirmed },
            trailCount = counts[Terrain.TRAIL] ?: 0,
            roadCount = counts[Terrain.ROAD] ?: 0,
            mixedCount = counts[Terrain.MIXED] ?: 0,
            unknownCount = counts[Terrain.UNKNOWN] ?: 0,
            osmHint = "Een route controleren met OpenStreetMap geeft alleen een automatische classificatie wanneer de GPS-route " +
                "betrouwbaar aan kaartwegen gekoppeld kan worden (minstens 80 % route- en ondergronddekking). " +
                "Anders blijft de classificatie onbekend en zie je alleen een suggestie. Hoogtemeters worden hierbij nooit gebruikt.",
        )
    }
}
