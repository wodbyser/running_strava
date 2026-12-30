package com.running.strava.analysis.terrain

import com.running.strava.analysis.performance.ComparisonMetric
import com.running.strava.analysis.performance.ElevationAssessment
import com.running.strava.analysis.performance.ElevationQuality
import com.running.strava.analysis.performance.MetricObservation
import com.running.strava.analysis.performance.TerrainComparison
import com.running.strava.domain.Activity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

class TerrainClassificationTest {

    private fun activity(
        id: Long = 1,
        name: String = "Ochtendloop",
        type: String = "Run",
        sportType: String? = "Run",
        terrain: Terrain? = null,
        technicality: Technicality? = null,
        source: TerrainSource? = null,
        confidence: TerrainConfidence? = null,
        confirmed: Boolean = false,
    ) = Activity(
        id = id, name = name, distance = 10000f, movingTime = 3000, elapsedTime = 3000, totalElevationGain = 0f,
        type = type, sportType = sportType, startDate = ZonedDateTime.parse("2026-10-30T08:00:00Z"),
        timezone = "(GMT+01:00) Europe/Brussels", averageSpeed = 3.33f, maxSpeed = 5f, averageHeartrate = 145f,
        maxHeartrate = 170f, averageCadence = 84f, averageWatts = null, maxWatts = null, weightedAverageWatts = null,
        kilojoules = null, deviceWatts = null, description = null, calories = null, sufferScore = null,
        hasHeartrate = true, elevHigh = null, elevLow = null, gearId = null, startLatlng = null, endLatlng = null,
        isTrainer = false, isCommute = false, isManual = false, isFlagged = false, workoutType = 0,
        originalStartDate = null, laps = null, splits = null, bestEfforts = null,
        terrain = terrain, technicality = technicality, terrainSource = source, terrainConfidence = confidence,
        terrainConfirmed = confirmed,
    )

    private fun route(count: Int = 20, lat: Double = 50.0, lonStart: Double = 4.0): List<OsmPoint> =
        (0 until count).map { OsmPoint(lat, lonStart + it * 0.0002) }

    private fun way(
        lat: Double,
        lonStart: Double = 4.0,
        count: Int = 20,
        surface: String?,
        tracktype: String? = null,
        highway: String = "footway",
    ) = OsmWay(
        id = (lat * 1000).toLong(),
        highway = highway,
        surface = surface,
        tracktype = tracktype,
        geometry = listOf(OsmPoint(lat, lonStart - 0.001), OsmPoint(lat, lonStart + (count - 1) * 0.0002 + 0.001)),
    )

    @Test
    fun `a plain Run manually marked TRAIL is TRAIL and keeps that choice`() {
        val plain = activity(type = "Run", sportType = "Run")
        assertEquals(Terrain.UNKNOWN, TerrainClassifier.classify(plain).terrain, "a plain Run is never ROAD by itself")
        val c = TerrainClassifier.classify(plain, TerrainOverride(Terrain.TRAIL, Technicality.NON_TECHNICAL))
        assertEquals(Terrain.TRAIL, c.terrain)
        assertEquals(Technicality.NON_TECHNICAL, c.technicality)
        assertEquals(TerrainSource.MANUAL, c.source)
        assertTrue(c.confirmed)
        // A stored manual choice wins even when an explicit OSM road result is passed later.
        val stored = activity(
            terrain = Terrain.TRAIL, technicality = Technicality.NON_TECHNICAL,
            source = TerrainSource.MANUAL, confidence = TerrainConfidence.HIGH, confirmed = true,
        )
        val road = OsmTerrain.assess(route(), listOf(way(50.0, surface = "asphalt")))
        assertTrue(road.reliable)
        assertEquals(Terrain.ROAD, road.terrain)
        assertEquals(Terrain.TRAIL, TerrainClassifier.resolve(stored, road).terrain)
    }

    @Test
    fun `Strava TrailRun is TRAIL without an override while type stays Run`() {
        val a = activity(type = "Run", sportType = "TrailRun")
        val c = TerrainClassifier.resolve(a)
        assertEquals(Terrain.TRAIL, c.terrain)
        assertEquals(TerrainSource.STRAVA, c.source)
        assertEquals(TerrainConfidence.HIGH, c.confidence)
        assertEquals(Technicality.UNKNOWN, c.technicality)
        assertFalse(c.confirmed)
        // sport_type is authoritative: a legacy type TrailRun with sport_type Run is not explicit trail metadata.
        assertFalse(TerrainClassifier.stravaTrail(activity(type = "TrailRun", sportType = "Run")))
        // Legacy rows without sport_type keep the old explicit Strava type as metadata, also over a stored OSM value.
        assertTrue(TerrainClassifier.stravaTrail(activity(type = "TrailRun", sportType = null)))
        val legacy = activity(
            type = "TrailRun", sportType = null, terrain = Terrain.ROAD, technicality = Technicality.UNKNOWN,
            source = TerrainSource.OSM, confidence = TerrainConfidence.HIGH, confirmed = false,
        )
        assertEquals(Terrain.TRAIL, TerrainClassifier.resolve(legacy).terrain)
        assertEquals(TerrainSource.STRAVA, TerrainClassifier.resolve(legacy).source)
    }

    @Test
    fun `a title with trail is only a suggestion and never a classification`() {
        val a = activity(name = "Kluisbos trail")
        val c = TerrainClassifier.resolve(a)
        assertEquals(Terrain.UNKNOWN, c.terrain)
        assertEquals(Technicality.UNKNOWN, c.technicality)
        assertEquals(TerrainSource.NONE, c.source)
        assertFalse(c.confirmed)
        assertEquals(Terrain.TRAIL, c.suggestion?.terrain)
        assertFalse(c.suggestion?.binding == true)
        assertEquals("naam bevat \"trail\"", c.suggestion?.reason)
        // Word boundary: "trainer" is not a trail hint.
        assertNull(TerrainClassifier.titleHint("Interval op de trainer"))
        assertNotNull(TerrainClassifier.titleHint("Bosloop in het bos"))
        assertNotNull(TerrainClassifier.titleHint("Zondag trailrun"))
    }

    @Test
    fun `a plain Run without trail information is UNKNOWN, never silently ROAD`() {
        val c = TerrainClassifier.resolve(activity(name = "Duurloop", type = "Run", sportType = "Run"))
        assertEquals(Terrain.UNKNOWN, c.terrain)
        assertEquals(TerrainSource.NONE, c.source)
        assertEquals(TerrainConfidence.NONE, c.confidence)
        assertNull(c.suggestion)
        assertFalse(TerrainCohort.compatible(c.terrain, Terrain.ROAD))
        assertFalse(TerrainGap.blocksGap(Terrain.UNKNOWN, Technicality.UNKNOWN))
    }

    @Test
    fun `a title hint puts a run on the review list without reclassifying it`() {
        val runs = listOf(activity(1, "Kluisbos trail"), activity(2, "Duurloop"))
        val review = TerrainReview.candidates(runs)
        assertEquals(listOf(1L), review.map { it.activity.id })
        assertTrue(review.single().titleHint)
        assertTrue(review.single().reasons.any { it.contains("naam bevat \"trail\"") })
        assertTrue(review.single().reasons.any { it.contains("onbekend") })
        // Confirmed by hand: no longer a review candidate and never silently changed.
        val confirmed = runs.first().copy(
            terrain = Terrain.TRAIL, technicality = Technicality.UNKNOWN,
            terrainSource = TerrainSource.MANUAL, terrainConfirmed = true,
        )
        assertTrue(TerrainReview.candidates(listOf(confirmed)).isEmpty())
        assertEquals(listOf(2L), TerrainReview.unknown(listOf(confirmed, runs[1])).map { it.activity.id })
    }

    @Test
    fun `a reliable map result classifies a route, but a title that contradicts the map is UNKNOWN with a suggestion`() {
        val unpaved = OsmTerrain.assess(route(), listOf(way(50.0, surface = "gravel")))
        assertTrue(unpaved.reliable)
        val c = TerrainClassifier.classify(activity(), osm = unpaved)
        assertEquals(Terrain.TRAIL, c.terrain)
        assertEquals(TerrainSource.OSM, c.source)
        assertEquals(TerrainConfidence.HIGH, c.confidence)

        val paved = OsmTerrain.assess(route(), listOf(way(50.0, surface = "asphalt")))
        assertTrue(paved.reliable)
        assertEquals(Terrain.ROAD, paved.terrain)
        val conflict = TerrainClassifier.classify(activity(name = "Bosloop trailrun"), osm = paved)
        assertEquals(Terrain.UNKNOWN, conflict.terrain, "a title hint never overrides reliable map data into a classification")
        assertEquals(TerrainSource.NONE, conflict.source)
        assertEquals(Terrain.ROAD, conflict.suggestion?.terrain)
        assertFalse(conflict.suggestion?.binding == true)
        assertTrue(conflict.suggestion?.reason.orEmpty().contains("controleer"))
    }

    @Test
    fun `a flat forest road is TRAIL but NON_TECHNICAL and then does not block GAP by terrain alone`() {
        val forestRoad = TerrainClassifier.classify(activity(), TerrainOverride(Terrain.TRAIL, Technicality.NON_TECHNICAL))
        assertEquals(Terrain.TRAIL, forestRoad.terrain)
        assertEquals(Technicality.NON_TECHNICAL, forestRoad.technicality)
        assertFalse(TerrainGap.blocksGap(forestRoad))
        assertFalse(TerrainGap.technicalOrUnknown(forestRoad))

        // Technical difficulty is separate and never inferred from the terrain class.
        val unknownTech = TerrainClassifier.classify(activity(), TerrainOverride(Terrain.TRAIL, Technicality.UNKNOWN))
        assertTrue(TerrainGap.blocksGap(unknownTech))
        val technical = TerrainClassifier.classify(activity(), TerrainOverride(Terrain.TRAIL, Technicality.TECHNICAL))
        assertTrue(TerrainGap.blocksGap(technical))
    }

    @Test
    fun `a mixed route is MIXED and never compared with ROAD or TRAIL`() {
        val points = route(10, lat = 50.0) + route(10, lat = 50.01)
        val ways = listOf(
            way(50.0, surface = "asphalt"),
            way(50.01, surface = "gravel"),
        )
        val mixed = OsmTerrain.assess(points, ways)
        assertTrue(mixed.reliable)
        assertEquals(Terrain.MIXED, mixed.terrain)
        assertEquals(0.5, mixed.unpavedShare, 1e-9)
        val c = TerrainClassifier.classify(activity(), osm = mixed)
        assertEquals(Terrain.MIXED, c.terrain)
        assertEquals(TerrainSource.OSM, c.source)
        assertEquals(TerrainConfidence.HIGH, c.confidence)
        assertTrue(TerrainGap.blocksGap(c), "MIXED with unknown technicality must not be treated as NON_TECHNICAL")
        for (other in Terrain.entries) {
            if (other != Terrain.MIXED) assertFalse(TerrainCohort.compatible(Terrain.MIXED, other))
        }
        assertTrue(TerrainCohort.compatible(Terrain.MIXED, Terrain.MIXED))
        val nonTechnical = TerrainClassifier.classify(activity(), TerrainOverride(Terrain.MIXED, Technicality.NON_TECHNICAL))
        assertFalse(TerrainGap.blocksGap(nonTechnical))
    }

    @Test
    fun `missing or unreliable OSM data never classifies a route`() {
        // No ways at all.
        val noWays = OsmTerrain.assess(route(), emptyList())
        assertFalse(noWays.reliable)
        assertEquals(Terrain.UNKNOWN, noWays.terrain)
        assertTrue("no_osm_ways" in noWays.reasons)
        assertEquals(Terrain.UNKNOWN, TerrainClassifier.classify(activity(), osm = noWays).terrain)

        // Only paths without surface/tracktype: missing surface is not asphalt and path is not unpaved.
        val noSurface = OsmTerrain.assess(route(), listOf(way(50.0, surface = null, highway = "path")))
        assertFalse(noSurface.reliable)
        assertEquals(Terrain.UNKNOWN, noSurface.terrain)
        assertTrue("missing_osm_surface" in noSurface.reasons)
        assertEquals(OsmSurfaceKind.UNKNOWN, OsmSurface.of(OsmWay(highway = "path")))
        assertEquals(OsmSurfaceKind.PAVED, OsmSurface.of(OsmWay(surface = "asphalt")))
        assertEquals(OsmSurfaceKind.UNPAVED, OsmSurface.of(OsmWay(tracktype = "grade3")))
        assertEquals(OsmSurfaceKind.UNKNOWN, OsmSurface.of(OsmWay(surface = "onbekend-materiaal")))

        // Fewer than 8 GPS points cannot prove anything.
        val few = OsmTerrain.assess(route(5), listOf(way(50.0, surface = "asphalt")))
        assertFalse(few.reliable)
        assertEquals(Terrain.UNKNOWN, few.terrain)
        assertTrue("too_few_gps_points" in few.reasons)
    }

    @Test
    fun `a GPS route that cannot be linked to the map stays UNKNOWN`() {
        val points = route(20)
        val farAway = listOf(way(51.0, surface = "asphalt")) // ~110 km north
        val unmatched = OsmTerrain.assess(points, farAway)
        assertFalse(unmatched.reliable)
        assertEquals(Terrain.UNKNOWN, unmatched.terrain)
        assertTrue("route_not_matched" in unmatched.reasons)
        assertEquals(0.0, unmatched.routeCoverage, 1e-9)

        val half = listOf(way(50.0, lonStart = 4.0, count = 5, surface = "asphalt"))
        val partial = OsmTerrain.assess(points, half)
        assertFalse(partial.reliable)
        assertEquals(Terrain.UNKNOWN, partial.terrain)
        assertTrue("route_not_matched" in partial.reasons)
        assertTrue(partial.routeCoverage < OsmTerrain.MIN_ROUTE_COVERAGE)
    }

    @Test
    fun `a stored standard choice is respected but Strava TrailRun, manual and reliable OSM outrank it`() {
        val standard = activity(
            terrain = Terrain.ROAD, technicality = Technicality.NON_TECHNICAL,
            source = TerrainSource.NONE, confidence = TerrainConfidence.LOW, confirmed = false,
        )
        val c = TerrainClassifier.resolve(standard)
        assertEquals(Terrain.ROAD, c.terrain)
        assertEquals(TerrainSource.DEFAULT, c.source)
        assertFalse(c.confirmed)

        // Explicit Strava trail metadata outranks the stored standard choice.
        val trail = TerrainClassifier.resolve(standard.copy(type = "Run", sportType = "TrailRun"))
        assertEquals(Terrain.TRAIL, trail.terrain)
        assertEquals(TerrainSource.STRAVA, trail.source)

        // A manual choice outranks it too.
        val manual = TerrainClassifier.resolve(standard.copy(
            terrain = Terrain.TRAIL, technicality = Technicality.NON_TECHNICAL,
            terrainSource = TerrainSource.MANUAL, terrainConfidence = TerrainConfidence.HIGH, terrainConfirmed = true,
        ))
        assertEquals(Terrain.TRAIL, manual.terrain)
        assertEquals(TerrainSource.MANUAL, manual.source)

        // A reliable route check outranks the stored standard choice.
        val unpaved = OsmTerrain.assess(route(), listOf(way(50.0, surface = "gravel")))
        val osm = TerrainClassifier.resolve(standard, unpaved)
        assertEquals(Terrain.TRAIL, osm.terrain)
        assertEquals(TerrainSource.OSM, osm.source)
    }

    @Test
    fun `the four terrain cohorts are separate and dominant only summarises a group`() {
        for (a in Terrain.entries) for (b in Terrain.entries) {
            assertEquals(a == b, TerrainCohort.compatible(a, b), "$a vs $b")
        }
        assertEquals(Terrain.ROAD, TerrainCohort.dominant(listOf(Terrain.ROAD, Terrain.TRAIL, Terrain.ROAD)))
        assertEquals(Terrain.TRAIL, TerrainCohort.dominant(listOf(Terrain.UNKNOWN, Terrain.TRAIL)))
        assertEquals(Terrain.MIXED, TerrainCohort.dominant(listOf(Terrain.MIXED)))
        assertEquals(Terrain.UNKNOWN, TerrainCohort.dominant(listOf(Terrain.UNKNOWN)))
        assertNull(TerrainCohort.dominant(emptyList()))
    }

    @Test
    fun `a manual classification survives a later automatic sync without terrain fields`() {
        val manual = StoredTerrain(Terrain.TRAIL, Technicality.NON_TECHNICAL, TerrainSource.MANUAL, TerrainConfidence.HIGH, true)
        val synced = StoredTerrain(Terrain.ROAD, Technicality.NON_TECHNICAL, TerrainSource.OSM, TerrainConfidence.HIGH, false)
        assertEquals(manual, TerrainPersistence.merge(StoredTerrain.EMPTY, manual))
        assertEquals(manual, TerrainPersistence.merge(synced, manual))
        assertEquals(manual, TerrainPersistence.merge(StoredTerrain(Terrain.TRAIL, null, TerrainSource.STRAVA, null, false), manual))
        // A fresh explicit manual save replaces an old automatic value; a new explicit manual choice is accepted.
        val newManual = StoredTerrain(Terrain.ROAD, Technicality.NON_TECHNICAL, TerrainSource.MANUAL, TerrainConfidence.HIGH, true)
        assertEquals(newManual, TerrainPersistence.merge(synced, newManual))
        // Automatic results survive a sync that carries no terrain, but do not beat a manual choice.
        assertEquals(synced, TerrainPersistence.merge(StoredTerrain.EMPTY, synced))
        assertEquals(StoredTerrain.EMPTY, TerrainPersistence.merge(StoredTerrain.EMPTY, null))
    }

    @Test
    fun `GAP eligibility is decided separately from the terrain class`() {
        val high = ElevationAssessment(ElevationQuality.HIGH, true, emptyList(), 5.0)
        // Same HIGH elevation outcome, different terrain classes: only technicality/terrain-specific rules decide.
        assertFalse(TerrainGap.blocksGap(Terrain.ROAD, Technicality.UNKNOWN))
        assertFalse(TerrainGap.blocksGap(Terrain.TRAIL, Technicality.NON_TECHNICAL))
        assertTrue(TerrainGap.blocksGap(Terrain.TRAIL, Technicality.UNKNOWN))
        assertTrue(TerrainGap.blocksGap(Terrain.TRAIL, Technicality.TECHNICAL))
        assertTrue(TerrainGap.blocksGap(Terrain.MIXED, Technicality.UNKNOWN))
        assertTrue(TerrainGap.blocksGap(Terrain.MIXED, Technicality.TECHNICAL))
        assertTrue(TerrainGap.blocksGap(Terrain.ROAD, Technicality.TECHNICAL))
        assertTrue(TerrainGap.blocksGap(Terrain.UNKNOWN, Technicality.TECHNICAL))
        assertFalse(TerrainGap.blocksGap(Terrain.UNKNOWN, Technicality.UNKNOWN))

        // A mixed-terrain cohort never uses GAP-EF, even when every elevation assessment is HIGH and eligible.
        val obs = listOf(
            MetricObservation(0.02, 0.022, high, Terrain.ROAD),
            MetricObservation(0.02, 0.022, high, Terrain.TRAIL),
        )
        val selection = TerrainComparison.select(obs, terrainAware = true)
        assertEquals(ComparisonMetric.ORDINARY_EF, selection.metric)
        assertEquals(TerrainComparison.MIXED_TERRAIN, selection.fallbackReason)
        assertTrue(TerrainComparison.describe(selection).contains("verschillende terreinklassen"))
    }
}
