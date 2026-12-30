package com.running.analysis

import com.running.settings.db.AppSettingEntity
import com.running.settings.db.AppSettingJpaRepository
import com.running.strava.analysis.terrain.Terrain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

/** The terrain-aware switch requires an explicit acknowledgement that GAP-EF is unvalidated (audit §2.1). */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:settings_terrain;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
class SettingsTerrainControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val rows: AppSettingJpaRepository,
    private val terrain: TerrainSettings,
) {
    @BeforeEach
    fun clean() {
        rows.deleteAll()
        terrain.setEnabled(false)
        terrain.setDefaultTerrain(Terrain.ROAD)
        rows.deleteAll()
    }

    @Test
    fun `the switch starts off, requires an explicit acknowledgement, shows the caveat and can be turned off again`() {
        val off = mvc.perform(get("/settings")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(off.contains("Staat uit"))
        assertTrue(off.contains("niet gevalideerd tegen een onafhankelijke hoogtebron"))
        assertTrue(off.contains("name=\"acknowledged\""))
        assertFalse(terrain.enabled())

        // The toggle without confirmation does not enable anything and explains why.
        val refused = mvc.perform(post("/settings/terrain").param("enabled", "true"))
            .andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/settings")).andReturn()
        assertTrue(refused.flashMap.containsKey("flashMessage"))
        assertFalse(terrain.enabled())
        assertTrue(rows.findAll().isEmpty())

        mvc.perform(post("/settings/terrain").param("enabled", "true").param("acknowledged", "true"))
            .andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/settings"))
        assertTrue(terrain.enabled())
        assertEqualsValue(TerrainSettings.UNVALIDATED_ACK_KEY, rows)

        val on = mvc.perform(get("/settings")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(on.contains("Staat aan (niet gevalideerd)"))
        assertTrue(on.contains("niet gevalideerd tegen een onafhankelijke hoogtebron"))

        mvc.perform(post("/settings/terrain").param("enabled", "false"))
            .andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/settings"))
        assertFalse(terrain.enabled())
        assertTrue(rows.findAll().isEmpty())
    }

    @Test
    fun `the default for new activities starts as road, can be changed or removed and refuses an invalid value`() {
        val initial = mvc.perform(get("/settings")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(initial.contains("Standaard voor nieuwe trainingen"))
        assertTrue(initial.contains("<option value=\"ROAD\" selected=\"selected\">"))
        assertEquals(Terrain.ROAD, terrain.defaultTerrain())

        mvc.perform(post("/settings/terrain/default").param("value", "TRAIL"))
            .andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/settings"))
        assertEquals(Terrain.TRAIL, terrain.defaultTerrain())
        assertEquals("TRAIL", rows.findById(TerrainSettings.DEFAULT_TERRAIN_KEY).orElseThrow().value)

        val refused = mvc.perform(post("/settings/terrain/default").param("value", "UNKNOWN"))
            .andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/settings")).andReturn()
        assertTrue(refused.flashMap.containsKey("flashMessage"))
        assertEquals(Terrain.TRAIL, terrain.defaultTerrain(), "an invalid choice leaves the stored default unchanged")

        mvc.perform(post("/settings/terrain/default").param("value", ""))
            .andExpect(status().is3xxRedirection).andExpect(redirectedUrl("/settings"))
        assertEquals(null, terrain.defaultTerrain())
        val cleared = mvc.perform(get("/settings")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(cleared.contains("<option value=\"\" selected=\"selected\">"))
    }

    @Test
    fun `a legacy stored on row without acknowledgement is shown as off and stays inactive`() {
        rows.save(AppSettingEntity(TerrainSettings.ENABLED_KEY, "true", Instant.parse("2026-12-17T11:06:54Z")))
        assertFalse(terrain.enabled())
        val page = mvc.perform(get("/settings")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(page.contains("Staat uit"))
        assertFalse(page.contains("Staat aan"))
    }

    private fun assertEqualsValue(key: String, repo: AppSettingJpaRepository) {
        assertTrue(repo.findById(key).orElse(null)?.value == com.running.strava.analysis.performance.ElevationGate.VERSION)
    }
}
