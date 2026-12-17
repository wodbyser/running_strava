package com.running.analysis

import com.running.strava.analysis.terrain.OsmPoint
import com.running.strava.analysis.terrain.OsmTerrain
import com.running.strava.analysis.terrain.OsmTerrainAssessment
import com.running.strava.analysis.terrain.OsmWay
import com.running.strava.analysis.terrain.OsmWaySource
import com.running.strava.analysis.terrain.StoredTerrain
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.analysis.terrain.TerrainClassification
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainReview
import com.running.strava.analysis.terrain.TerrainReviewCandidate
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.analysis.terrain.TerrainSuggestion
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service

/** Result of an explicit OSM route check: the gate outcome, whether it was stored and the classification shown. */
data class RouteTerrainResult(
    val assessment: OsmTerrainAssessment,
    val classification: TerrainClassification,
    val stored: Boolean,
)

/**
 * The one service around the central terrain classification (plan 2.3): reads the stored manual/automatic value,
 * writes manual confirmations and stores an OSM result only when its reliability gate passed. No page compares
 * against its own thresholds or Strava metadata.
 */
@Service
class TerrainService(
    private val activityRepository: ActivityRepository,
    private val osmWays: OsmWaySource? = null,
) {
    fun classify(a: Activity): TerrainClassification = TerrainClassifier.resolve(a)

    fun classify(a: Activity, osm: OsmTerrainAssessment?): TerrainClassification = TerrainClassifier.resolve(a, osm)

    fun terrainOf(a: Activity): Terrain = classify(a).terrain

    fun technicalityOf(a: Activity): Technicality = classify(a).technicality

    /** A manual choice always wins and clears any automatic value; null terrain is rejected so it cannot erase a class. */
    fun setManual(id: Long, terrain: Terrain, technicality: Technicality = Technicality.UNKNOWN): Boolean =
        activityRepository.updateTerrain(id, terrain, technicality, TerrainSource.MANUAL, TerrainConfidence.HIGH, true)

    fun setManualMany(ids: Collection<Long>, terrain: Terrain, technicality: Technicality = Technicality.UNKNOWN): Int =
        ids.distinct().count { setManual(it, terrain, technicality) }

    /** Confirms the current automatic classification as-is (e.g. Strava TrailRun); the manual flag then protects it. */
    fun confirm(id: Long): Boolean {
        val a = activityRepository.findById(id) ?: return false
        val c = classify(a)
        return setManual(id, c.terrain, c.technicality)
    }

    fun confirmMany(ids: Collection<Long>): Int = ids.distinct().count { confirm(it) }

    /** Removes a manual choice and returns to the derived classification (Strava/title suggestion). */
    fun resetToAutomatic(id: Long): Boolean =
        activityRepository.updateTerrain(id, null, null, null, null, false)

    fun reviewCandidates(activities: List<Activity>): List<TerrainReviewCandidate> = TerrainReview.candidates(activities)

    fun unknownCandidates(activities: List<Activity>): List<TerrainReviewCandidate> = TerrainReview.unknown(activities)

    /** Suggestion from the recorded GPS route and map data, never stored here. */
    fun osmAssessment(a: Activity, ways: OsmWaySource? = osmWays): OsmTerrainAssessment? {
        val source = ways ?: return null
        val stream = activityRepository.findStreams(a.id) ?: return null
        val route = OsmTerrain.sample(stream.latlng ?: return null)
        if (route.isEmpty()) return null
        return OsmTerrain.assess(route, source.waysNear(route))
    }

    /**
     * Explicit "check route" action. A reliable OSM result is stored automatically; an unreliable one stays a
     * suggestion (the classification remains UNKNOWN unless a manual or Strava value already exists).
     */
    fun detectFromRoute(a: Activity, ways: OsmWaySource? = osmWays): RouteTerrainResult? {
        val assessment = osmAssessment(a, ways) ?: return null
        val c = TerrainClassifier.resolve(a, assessment)
        val stored = assessment.reliable && c.source == TerrainSource.OSM && !a.terrainConfirmed && c.terrain != Terrain.UNKNOWN
        if (stored) {
            activityRepository.updateTerrain(a.id, c.terrain, c.technicality, TerrainSource.OSM, c.confidence, false)
        }
        return RouteTerrainResult(assessment, c, stored)
    }

    companion object {
        /** Short explanation for a suggestion that did not become a classification. */
        fun suggestionText(s: TerrainSuggestion?): String? = s?.let { "Suggestie: ${it.terrain.full} — ${it.reason}." }
    }
}
