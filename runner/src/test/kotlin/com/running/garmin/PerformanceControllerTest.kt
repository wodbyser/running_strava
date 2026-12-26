package com.running.garmin

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Full context with an empty H2 database, no key, no network. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:performancepage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "garmin.api-key=",
])
@AutoConfigureMockMvc
class PerformanceControllerTest @Autowired constructor(private val mvc: MockMvc) {

    @Test
    fun `run comparison page renders without data and explains how to choose`() {
        val html = mvc.perform(get("/compare-runs").param("ids", "1,2,x")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Trainingen vergelijken"))
        assertTrue(html.contains("Kies 2 tot 20 trainingen"))
        assertTrue(html.contains("Nog geen loopsessies"))
        assertTrue(html.contains("href=\"/compare-runs\""))
    }

    @Test
    fun `overview renders without any data and shows the safety line and abstain texts`() {
        val html = mvc.perform(get("/performance")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Geen medische beoordeling."))
        assertTrue(html.contains("performance-v2"))
        assertTrue(html.contains("Verband, geen oorzaak."))
        assertTrue(html.contains("Onvoldoende data voor een samenvatting"))
        assertTrue(html.contains("href=\"/performance\""))
        assertTrue(html.contains("Nog te weinig data voor een conditietrend"))
        assertTrue(html.contains("id=\"begrippen\""))
        assertTrue(html.contains("Voorspellingsfout"))
        assertTrue(html.contains("Controle achteraf kon nog niet"))
        // Conditietrend first, then speed and efficiency, holding it, how you train, and the data behind it.
        // (Intensiteit is conditional and absent without data, so it is not part of this contract.)
        val order = listOf(
            "id=\"fitness\"", "id=\"ef\"", "id=\"cs\"", "id=\"intervals\"", "id=\"drift\"", "id=\"durability\"", "id=\"longruns\"",
            "id=\"zones\"", "id=\"consistency\"", "id=\"power\"", "id=\"data\"", "id=\"recent\"", "id=\"begrippen\"",
        ).map { html.indexOf(it) }
        assertTrue(order.all { it > 0 } && order == order.sorted(), order.toString())
    }

    @Test
    fun `comparison windows are configurable and clamped`() {
        val html = mvc.perform(get("/performance").param("short", "14").param("long", "60")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("value=\"14\""))
        assertTrue(html.contains("value=\"60\""))
        val other = mvc.perform(get("/performance").param("drift", "30").param("short", "14")).andExpect(status().isOk).andReturn().response.contentAsString
        // The drift form keeps the chosen EF period as a hidden field, and the other way around.
        assertTrue(other.contains("type=\"hidden\" name=\"short\" value=\"14\""))
        assertTrue(other.contains("type=\"hidden\" name=\"drift\" value=\"30\""))
        assertTrue(other.contains("Alle periodes terug naar standaard"))
        mvc.perform(get("/performance/data").param("short", "1").param("long", "9999"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.efWindows[0]").value(7))
            .andExpect(jsonPath("$.efWindows[1]").value(365))
    }

    @Test
    fun `the window hint follows the chosen period, not the static fallback`() {
        val html = mvc.perform(get("/performance")).andExpect(status().isOk).andReturn().response.contentAsString
        // Under the page's default "Alles" period the trend window is 365 days; that is the period default.
        assertTrue(
            Regex("""id="w-fitness-trend"[^>]*value="365".*?<span class="field-hint">\(standaard\)</span>""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(html),
            "Alles default trend should show (standaard), not (standaard 90)",
        )
        // A hand-adjusted window names the default of the chosen period, so it can be reset to that value.
        val custom = mvc.perform(get("/performance").param("period", "4w").param("trend", "60"))
            .andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(
            Regex("""id="w-fitness-trend"[^>]*value="60".*?<span class="field-hint">\(standaard 28\)</span>""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(custom),
            "Adjusted trend under 4 weken should name that period's default 28",
        )
    }

    @Test
    fun `json renders and exposes no key, token or coordinates`() {
        val json = mvc.perform(get("/performance/data"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.algorithmVersion").value("performance-v2"))
            .andReturn().response.contentAsString
        listOf("apiKey", "api-key", "token", "bearer", "Authorization", "startLat").forEach { assertFalse(json.contains(it, ignoreCase = true), it) }
    }

    @Test
    fun `unknown run is a 404 and the pages are GET only`() {
        mvc.perform(get("/performance/run/1")).andExpect(status().isNotFound)
        mvc.perform(post("/performance")).andExpect(status().isMethodNotAllowed)
        mvc.perform(post("/performance/data")).andExpect(status().isMethodNotAllowed)
    }
}
