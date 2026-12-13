package com.running.analysis

import com.running.pain.PainRepository
import com.running.pain.PainSpot
import com.running.pain.PainTrend
import com.running.pain.PainWhen
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate

/** Renders and writes the real pain journal against an in-memory database, and checks the load page picks it up. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:painpage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=", "garmin.load.warm-up=false",
])
@AutoConfigureMockMvc
class PainControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val pain: PainRepository,
) {
    private val today: LocalDate = LocalDate.now()

    @BeforeEach
    @AfterEach
    fun clean() {
        pain.findAll().forEach { pain.delete(it.id) }
    }

    @Test
    fun `an empty journal says nothing was logged and explains the rules`() {
        val html = mvc.perform(get("/pain")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Geen medische beoordeling."))
        assertTrue(html.contains("Nog geen pijn gelogd"))
        assertTrue(html.contains("id=\"begrippen\""))
        assertTrue(html.contains("Pijn weegt zwaarder dan een goed herstelcijfer."))
        assertTrue(html.contains("class=\"tabs\""))
        assertTrue(html.contains("href=\"/pain\"") && html.contains(">Klachten<"))
        assertTrue(!html.contains("\${"))
    }

    @Test
    fun `logging pain stores it and shows it in the journal, the hero and the load page`() {
        mvc.perform(
            post("/pain/log")
                .param("date", today.toString())
                .param("spot", "SHIN")
                .param("severity", "6")
                .param("trend", "WORSE")
                .param("when", "RUNNING")
                .param("note", "zeurend aan de binnenkant"),
        ).andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/pain?days=90#log"))
            .andExpect(flash().attribute("flashType", "success"))

        val saved = pain.findAll().single()
        assertEquals(PainSpot.SHIN, saved.spot)
        assertEquals(6, saved.severity)
        assertEquals(PainTrend.WORSE, saved.trend)
        assertEquals(PainWhen.RUNNING, saved.whenItHurts)

        val html = mvc.perform(get("/pain")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(html.contains("Laatste log: scheen, 6 van 10"))
        assertTrue(html.contains("wordt erger"))
        assertTrue(html.contains("zeurend aan de binnenkant"))
        assertTrue(html.contains("6 van 10"))

        val load = mvc.perform(get("/load")).andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue(load.contains("Je pijnlog:"))
        assertTrue(load.contains("laatst scheen 6 van 10"))
        assertTrue(load.contains("Pijn weegt zwaarder dan je herstelcijfer"))
        assertTrue(load.contains("Stip op de belasting: je pijnlog (0 tot 10)"))
    }

    @Test
    fun `pain at rest on a bone spot is flagged for a professional, not diagnosed`() {
        mvc.perform(
            post("/pain/log")
                .param("date", today.toString())
                .param("spot", "SHIN")
                .param("severity", "5")
                .param("when", "REST"),
        ).andExpect(status().is3xxRedirection)

        val html = mvc.perform(get("/pain")).andReturn().response.contentAsString
        assertTrue(html.contains("laat nakijken"))
        assertTrue(html.contains("arts of fysiotherapeut"))
        assertTrue(html.contains("de app kan niet beoordelen wat er aan de hand is"))
    }

    @Test
    fun `an impossible severity or a future date is refused and nothing is saved`() {
        mvc.perform(post("/pain/log").param("date", today.toString()).param("spot", "SHIN").param("severity", "11"))
            .andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
        assertTrue(pain.findAll().isEmpty())

        mvc.perform(
            post("/pain/log").param("date", today.plusDays(1).toString()).param("spot", "SHIN").param("severity", "4"),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
        assertTrue(pain.findAll().isEmpty())
    }

    @Test
    fun `a missing spot or unclear choice is refused`() {
        mvc.perform(post("/pain/log").param("date", today.toString()).param("severity", "4"))
            .andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
        mvc.perform(
            post("/pain/log").param("date", today.toString()).param("spot", "SHIN").param("severity", "4")
                .param("trend", "MISSCHIEN"),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
        assertTrue(pain.findAll().isEmpty())
    }

    @Test
    fun `a log can be deleted`() {
        mvc.perform(post("/pain/log").param("date", today.toString()).param("spot", "KNEE").param("severity", "3"))
            .andExpect(status().is3xxRedirection)
        val id = pain.findAll().single().id

        mvc.perform(post("/pain/$id/delete"))
            .andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/pain?days=90#logs"))
            .andExpect(flash().attribute("flashType", "success"))

        assertTrue(pain.findAll().isEmpty())
    }

    @Test
    fun `the pain page is read only on GET`() {
        mvc.perform(post("/pain")).andExpect(status().isMethodNotAllowed)
    }
}
