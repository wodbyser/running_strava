package com.running.strava.analysis.terrain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class OsmPoint(val lat: Double, val lon: Double)

/** One OSM way with the tags that say something about the surface and its geometry to link route points to it. */
data class OsmWay(
    val id: Long = 0,
    val highway: String? = null,
    val surface: String? = null,
    val tracktype: String? = null,
    val geometry: List<OsmPoint> = emptyList(),
)

enum class OsmSurfaceKind { PAVED, UNPAVED, UNKNOWN }

/**
 * Turns OSM tags into a surface kind, using only information that is actually present:
 * - an explicit `surface` tag wins;
 * - without `surface`, `tracktype` grade1 (solid) counts as hard/paved and grade2..5 as unpaved;
 * - without either, the kind is UNKNOWN. `highway=path` does not mean unpaved and a missing surface does not mean
 *   asphalt. Those points count as "matched but unknown" and lower the coverage instead of being guessed.
 */
object OsmSurface {
    private val PAVED = setOf(
        "paved", "asphalt", "chipseal", "concrete", "concrete:lanes", "concrete:plates", "concrete:plates,concrete",
        "paving_stones", "sett", "cobblestone", "unhewn_cobblestone", "wood", "metal", "tartan", "rubber",
        "paving_stones:30", "paving_stones:20",
    )
    private val UNPAVED = setOf(
        "unpaved", "ground", "dirt", "earth", "mud", "sand", "grass", "grass_paver", "gravel", "fine_gravel",
        "pebblestone", "compacted", "woodchips", "rock", "stone", "clay", "shells", "snow", "ice", "cobblestone:flattened",
    )

    fun of(way: OsmWay): OsmSurfaceKind {
        val surface = way.surface?.trim()?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        if (surface.isNotEmpty()) {
            if (surface in PAVED) return OsmSurfaceKind.PAVED
            if (surface in UNPAVED) return OsmSurfaceKind.UNPAVED
            // An unknown surface value is not guessed.
            if (surface != "unknown") return OsmSurfaceKind.UNKNOWN
        }
        return when (way.tracktype?.trim()?.lowercase()) {
            "grade1" -> OsmSurfaceKind.PAVED
            "grade2", "grade3", "grade4", "grade5" -> OsmSurfaceKind.UNPAVED
            else -> OsmSurfaceKind.UNKNOWN
        }
    }
}

/**
 * Result of comparing the GPS route with OSM ways. Only a [reliable] result may become an automatic classification;
 * an unreliable one never yields a definitive terrain (see [TerrainClassifier]).
 */
data class OsmTerrainAssessment(
    val terrain: Terrain,
    val reliable: Boolean,
    val confidence: TerrainConfidence,
    /** Share of route samples that matched a way with a known surface. */
    val surfaceCoverage: Double,
    /** Share of route samples that matched any highway way within the radius. */
    val routeCoverage: Double,
    /** Among samples with a known surface: share unpaved. */
    val unpavedShare: Double,
    val sampleCount: Int,
    val reasons: List<String>,
)

/**
 * GPS route against OpenStreetMap ways. The result is a reliability-gated classification: automatic derivation is
 * allowed only when enough route points link to nearby ways, enough of those ways carry surface information, and the
 * share clearly points at one terrain class.
 *
 * Limits are conservative on purpose (the audit requirement): missing map data or a route that cannot be linked
 * reliably produces UNKNOWN, never an unfounded ROAD/TRAIL. Height or elevation gain is never used here.
 */
object OsmTerrain {
    /** A route point further than this from every highway way is not linked to the map. */
    const val MAX_LINK_METERS = 25.0
    /** Minimum number of sampled route points before the map data may say anything. */
    const val MIN_SAMPLES = 8
    /** At least this share of route points must link to a highway way. */
    const val MIN_ROUTE_COVERAGE = 0.80
    /** At least this share of route points must link to a way with a known surface/tracktype. */
    const val MIN_SURFACE_COVERAGE = 0.80
    /** From this unpaved share the terrain is TRAIL; at or below the road threshold it is ROAD. */
    const val TRAIL_UNPAVED_SHARE = 0.75
    const val ROAD_UNPAVED_SHARE = 0.25
    /** For HIGH confidence both coverages must reach this. */
    const val HIGH_COVERAGE = 0.95
    const val VERSION = "osm-v1"

    fun assess(route: List<OsmPoint>, ways: List<OsmWay>, maxLinkMeters: Double = MAX_LINK_METERS): OsmTerrainAssessment {
        val reasons = ArrayList<String>()
        if (route.isEmpty()) {
            return OsmTerrainAssessment(Terrain.UNKNOWN, false, TerrainConfidence.NONE, 0.0, 0.0, 0.0, 0, listOf("no_gps_route"))
        }
        if (route.size < MIN_SAMPLES) reasons += "too_few_gps_points"
        if (ways.isEmpty()) {
            return OsmTerrainAssessment(Terrain.UNKNOWN, false, TerrainConfidence.NONE, 0.0, 0.0, 0.0, route.size, (reasons + "no_osm_ways").distinct())
        }
        val roadWays = ways.filter { !it.highway.isNullOrBlank() && it.geometry.size >= 2 }
        if (roadWays.isEmpty()) {
            return OsmTerrainAssessment(Terrain.UNKNOWN, false, TerrainConfidence.NONE, 0.0, 0.0, 0.0, route.size, (reasons + "no_osm_ways").distinct())
        }
        var linked = 0
        var known = 0
        var unpaved = 0
        for (p in route) {
            var best: OsmWay? = null
            var bestDist = Double.MAX_VALUE
            for (w in roadWays) {
                val d = distanceToPolylineMeters(p, w.geometry)
                if (d < bestDist) { bestDist = d; best = w }
            }
            if (best == null || bestDist > maxLinkMeters) continue
            linked++
            when (OsmSurface.of(best)) {
                OsmSurfaceKind.PAVED -> known++
                OsmSurfaceKind.UNPAVED -> { known++; unpaved++ }
                OsmSurfaceKind.UNKNOWN -> Unit
            }
        }
        val routeCoverage = linked.toDouble() / route.size
        val surfaceCoverage = known.toDouble() / route.size
        val unpavedShare = if (known > 0) unpaved.toDouble() / known else 0.0
        if (routeCoverage < MIN_ROUTE_COVERAGE) reasons += "route_not_matched"
        if (surfaceCoverage < MIN_SURFACE_COVERAGE) reasons += "missing_osm_surface"
        if (route.size < MIN_SAMPLES) {
            // already added
        }
        val reliable = "route_not_matched" !in reasons && "missing_osm_surface" !in reasons && "too_few_gps_points" !in reasons
        if (!reliable) {
            return OsmTerrainAssessment(Terrain.UNKNOWN, false, TerrainConfidence.LOW, surfaceCoverage, routeCoverage, unpavedShare, route.size, reasons)
        }
        val terrain = when {
            unpavedShare >= TRAIL_UNPAVED_SHARE -> Terrain.TRAIL
            unpavedShare <= ROAD_UNPAVED_SHARE -> Terrain.ROAD
            else -> Terrain.MIXED
        }
        val high = routeCoverage >= HIGH_COVERAGE && surfaceCoverage >= HIGH_COVERAGE
        val confidence = if (high) TerrainConfidence.HIGH else TerrainConfidence.MEDIUM
        val outcome = listOf("osm_" + terrain.name.lowercase())
        return OsmTerrainAssessment(terrain, true, confidence, surfaceCoverage, routeCoverage, unpavedShare, route.size, outcome)
    }

    /** Shortest distance from [point] to the segments of a way, in metres (equirectangular approximation). */
    fun distanceToPolylineMeters(point: OsmPoint, geometry: List<OsmPoint>): Double {
        if (geometry.isEmpty()) return Double.MAX_VALUE
        if (geometry.size == 1) return distanceMeters(point, geometry[0])
        var best = Double.MAX_VALUE
        for (i in 0 until geometry.size - 1) {
            best = minOf(best, distanceToSegmentMeters(point, geometry[i], geometry[i + 1]))
        }
        return best
    }

    private fun distanceToSegmentMeters(p: OsmPoint, a: OsmPoint, b: OsmPoint): Double {
        val latRad = Math.toRadians(p.lat)
        val kx = 111_320.0 * cos(latRad)
        val ky = 110_540.0
        val ax = (a.lon - p.lon) * kx
        val ay = (a.lat - p.lat) * ky
        val bx = (b.lon - p.lon) * kx
        val by = (b.lat - p.lat) * ky
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 <= 1e-9) return sqrt(ax * ax + ay * ay)
        val t = (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx
        val cy = ay + t * dy
        return sqrt(cx * cx + cy * cy)
    }

    private fun distanceMeters(a: OsmPoint, b: OsmPoint): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(a.lat)
        val p2 = Math.toRadians(b.lat)
        val dp = p2 - p1
        val dl = Math.toRadians(b.lon - a.lon)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Evenly spaced route samples (at most [max] points), so a long run is not dominated by one dense section. */
    fun sample(latlng: List<List<Double>>, max: Int = 40): List<OsmPoint> {
        val valid = latlng.mapNotNull { p ->
            val lat = p.getOrNull(0) ?: return@mapNotNull null
            val lon = p.getOrNull(1) ?: return@mapNotNull null
            if (lat.isNaN() || lon.isNaN() || abs(lat) > 90 || abs(lon) > 180 || (lat == 0.0 && lon == 0.0)) null
            else OsmPoint(lat, lon)
        }
        if (valid.size <= max) return valid
        val step = (valid.size - 1).toDouble() / (max - 1)
        return (0 until max).map { i ->
            val idx = Math.round(i * step).toInt().coerceIn(0, valid.size - 1)
            valid[idx]
        }
    }
}

/** Source of OSM ways around route points; always a suggestion unless the reliability gate in [OsmTerrain] passes. */
interface OsmWaySource {
    fun waysNear(points: List<OsmPoint>): List<OsmWay>
}
