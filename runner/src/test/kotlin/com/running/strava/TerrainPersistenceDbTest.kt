package com.running.strava

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.analysis.Fixtures.run
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.db.ActivityRepositoryImpl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.context.annotation.Import
import java.time.ZonedDateTime

/**
 * Manual terrain choices are stored in the activity row and must survive a later Strava sync, which sends no terrain
 * fields at all. Only an explicit new manual save (or a reset) may change them.
 */
@DataJpaTest(properties = ["spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"])
@Import(ActivityRepositoryImpl::class, ObjectMapper::class)
class TerrainPersistenceDbTest @Autowired constructor(private val repo: ActivityRepositoryImpl) {

    private fun activity(id: Long = 42, name: String = "Ochtendloop") = run(
        id = id,
        start = ZonedDateTime.parse("2026-10-20T08:00:00Z"),
        distance = 10000.0,
        time = 3000,
        type = "Run",
        terrain = null,
        technicality = null,
        terrainSource = null,
        terrainConfidence = null,
        terrainConfirmed = false,
    ).copy(name = name)

    private fun synced(a: com.running.strava.domain.Activity) = a.copy(
        terrain = null,
        technicality = null,
        terrainSource = null,
        terrainConfidence = null,
        terrainConfirmed = false,
    )

    @Test
    fun `a manual classification survives a later sync that carries no terrain fields`() {
        repo.save(activity())
        assertTrue(repo.updateTerrain(42, Terrain.TRAIL, Technicality.NON_TECHNICAL, TerrainSource.MANUAL, TerrainConfidence.HIGH, true))

        repo.save(synced(activity()).copy(name = "Nieuwe naam")) // summary sync: Strava fields change, terrain fields are empty
        val back = repo.findById(42)!!
        assertEquals("Nieuwe naam", back.name)
        assertEquals(Terrain.TRAIL, back.terrain)
        assertEquals(Technicality.NON_TECHNICAL, back.technicality)
        assertEquals(TerrainSource.MANUAL, back.terrainSource)
        assertEquals(TerrainConfidence.HIGH, back.terrainConfidence)
        assertTrue(back.terrainConfirmed)
    }

    @Test
    fun `an automatic OSM result also survives a sync, while a manual save or reset replaces it`() {
        repo.save(activity())
        repo.updateTerrain(42, Terrain.TRAIL, Technicality.UNKNOWN, TerrainSource.OSM, TerrainConfidence.HIGH, false)
        repo.save(synced(activity()).copy(name = "Na sync"))
        val stored = repo.findById(42)!!
        assertEquals(Terrain.TRAIL, stored.terrain)
        assertEquals(TerrainSource.OSM, stored.terrainSource)
        assertFalse(stored.terrainConfirmed)

        // An explicit manual choice replaces the automatic value.
        repo.updateTerrain(42, Terrain.ROAD, Technicality.NON_TECHNICAL, TerrainSource.MANUAL, TerrainConfidence.HIGH, true)
        assertEquals(Terrain.ROAD, repo.findById(42)!!.terrain)
        assertTrue(repo.findById(42)!!.terrainConfirmed)

        // Reset clears the manual lock so the derived classification applies again.
        repo.updateTerrain(42, null, null, null, null, false)
        val reset = repo.findById(42)!!
        assertEquals(null, reset.terrain)
        assertFalse(reset.terrainConfirmed)
    }
}
