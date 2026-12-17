package com.running.analysis

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.running.strava.analysis.terrain.OsmPoint
import com.running.strava.analysis.terrain.OsmWay
import com.running.strava.analysis.terrain.OsmWaySource
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * Fetches OSM highway ways around a recorded route from Overpass (plan 2.3 source D). Only called on an explicit user
 * action; a network failure returns no ways, which the reliability gate turns into UNKNOWN, never a guess.
 */
@Component
class OverpassOsmWaySource(
    private val mapper: ObjectMapper,
    @Value("\${app.osm.overpass-url:https://overpass-api.de/api/interpreter}") private val endpoint: String = "https://overpass-api.de/api/interpreter",
) : OsmWaySource {
    private val log = LoggerFactory.getLogger(javaClass)
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    override fun waysNear(points: List<OsmPoint>): List<OsmWay> {
        if (points.isEmpty()) return emptyList()
        val pad = 0.0005
        val south = points.minOf { it.lat } - pad
        val west = points.minOf { it.lon } - pad
        val north = points.maxOf { it.lat } + pad
        val east = points.maxOf { it.lon } + pad
        val query = "[out:json][timeout:15];way[\"highway\"]($south,$west,$north,$east);out tags geom;"
        val body = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
        return try {
            val request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("User-Agent", "RunningCoach/1.0 terrain-check")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() !in 200..299) {
                log.warn("Overpass returned {} for terrain check", response.statusCode())
                return emptyList()
            }
            parse(mapper.readTree(response.body()))
        } catch (e: Exception) {
            log.warn("Overpass terrain check failed: {}", e.message)
            emptyList()
        }
    }

    /** Parses Overpass JSON into ways; malformed elements are skipped, never guessed. */
    fun parse(root: JsonNode): List<OsmWay> = root.path("elements").mapNotNull { el ->
        if (el.path("type").asText() != "way") return@mapNotNull null
        val tags = el.path("tags")
        val geometry = el.path("geometry").mapNotNull { p ->
            if (!p.has("lat") || !p.has("lon")) null else OsmPoint(p.path("lat").asDouble(), p.path("lon").asDouble())
        }
        OsmWay(
            id = el.path("id").asLong(),
            highway = tags.path("highway").asText(null),
            surface = tags.path("surface").asText(null),
            tracktype = tags.path("tracktype").asText(null),
            geometry = geometry,
        )
    }
}
