package com.running.strava

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.analysis.Fixtures.run
import com.running.analysis.TerrainSettings
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.db.ActivityRepositoryImpl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.context.annotation.Import
import java.time.ZonedDateTime

/**
 * A default surface applies only to a newly stored run without any other source. Existing rows (including legacy
 * UNKNOWN ones) are never rewritten, and a later change of the default does not touch earlier activities.
 */
@DataJpaTest(properties = ["spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"])
@Import(ActivityRepositoryImpl::class, ObjectMapper::class, TerrainSettings::class)
class TerrainDefaultDbTest @Autowired constructor(
    private val repo: ActivityRepositoryImpl,
    private val settings: TerrainSettings,
) {

    private fun activity(
        id: Long,
        name: String = "Ochtendloop",
        sportType: String = "Run",
        terrain: Terrain? = null,
        technicality: Technicality? = null,
        source: TerrainSource? = null,
        confidence: TerrainConfidence? = null,
        confirmed: Boolean = false,
    ) = run(
        id = id,
        start = ZonedDateTime.parse("2026-10-20T08:00:00Z"),
        distance = 10000.0,
        time = 3000,
        type = "Run",
        terrain = terrain,
        technicality = technicality,
        terrainSource = source,
        terrainConfidence = confidence,
        terrainConfirmed = confirmed,
    ).copy(name = name, sportType = sportType)

    private fun synced(a: com.running.strava.domain.Activity) = a.copy(
        terrain = null,
        technicality = null,
        terrainSource = null,
        terrainConfidence = null,
        terrainConfirmed = false,
    )

    @Test
    fun `a new run gets the stored road non-technical default while a legacy unknown run stays untouched`() {
        // Legacy row: created before this feature, so reset it to null to simulate an old database row.
        repo.save(activity(1))
        repo.updateTerrain(1, null, null, null, null, false)

        repo.save(activity(2))
        repo.save(activity(3))
        repo.save(activity(4, name = "Nieuwe trail", sportType = "TrailRun"))
        repo.save(activity(5, terrain = Terrain.MIXED, technicality = Technicality.UNKNOWN, source = TerrainSource.OSM, confidence = TerrainConfidence.HIGH))

        val legacy = repo.findById(1)!!
        assertEquals(null, legacy.terrain)
        assertEquals(null, legacy.terrainSource)
        val fresh = repo.findById(2)!!
        assertEquals(Terrain.ROAD, fresh.terrain)
        assertEquals(Technicality.NON_TECHNICAL, fresh.technicality)
        assertEquals(TerrainSource.NONE, fresh.terrainSource, "stored as NONE; the existing DB check constraint has no DEFAULT")
        assertEquals(TerrainConfidence.LOW, fresh.terrainConfidence)
        assertEquals(false, fresh.terrainConfirmed)
        val classified = TerrainClassifier.resolve(fresh)
        assertEquals(Terrain.ROAD, classified.terrain)
        assertEquals(TerrainSource.DEFAULT, classified.source, "classification reports the stored standard choice")

        // A Strava TrailRun keeps its explicit metadata instead of being pre-set to road.
        val trail = repo.findById(4)!!
        assertEquals(null, trail.terrain)
        assertEquals(Terrain.TRAIL, TerrainClassifier.resolve(trail).terrain)
        assertEquals(TerrainSource.STRAVA, TerrainClassifier.resolve(trail).source)

        // An existing classification is never replaced by the default.
        val mixed = repo.findById(5)!!
        assertEquals(Terrain.MIXED, mixed.terrain)
        assertEquals(TerrainSource.OSM, mixed.terrainSource)
    }

    @Test
    fun `changing the default only affects runs inserted afterwards and sync keeps the stored choice`() {
        repo.save(activity(10))
        val first = repo.findById(10)!!
        assertEquals(Terrain.ROAD, first.terrain)

        repo.save(synced(activity(10)).copy(name = "Gesynchroniseerd"))
        val synced = repo.findById(10)!!
        assertEquals("Gesynchroniseerd", synced.name)
        assertEquals(Terrain.ROAD, synced.terrain)
        assertEquals(TerrainSource.NONE, synced.terrainSource)
        assertEquals(TerrainSource.DEFAULT, TerrainClassifier.resolve(synced).source)

        settings.setDefaultTerrain(Terrain.TRAIL)
        repo.save(activity(11))
        val second = repo.findById(11)!!
        assertEquals(Terrain.TRAIL, second.terrain)
        assertEquals(Technicality.NON_TECHNICAL, second.technicality)
        assertEquals(TerrainSource.NONE, second.terrainSource)
        assertEquals(TerrainSource.DEFAULT, TerrainClassifier.resolve(second).source)
        assertEquals(Terrain.ROAD, repo.findById(10)!!.terrain, "an earlier activity keeps its own stored default")

        settings.setDefaultTerrain(null)
        repo.save(activity(12))
        val third = repo.findById(12)!!
        assertEquals(null, third.terrain)
        assertEquals(Terrain.UNKNOWN, TerrainClassifier.resolve(third).terrain)

        // A sync of an unknown legacy row still does not acquire a default later.
        repo.save(synced(activity(13)))
        // id 13 is new, so it has no default after choosing none; save an explicit null to mirror a legacy row.
        repo.updateTerrain(13, null, null, null, null, false)
        repo.save(synced(activity(13)).copy(name = "Oud en onbekend"))
        assertEquals(null, repo.findById(13)!!.terrain)
        assertTrue(repo.findById(13)!!.terrainConfirmed == false)
    }
}
