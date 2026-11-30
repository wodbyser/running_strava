package com.running.analysis

import com.running.plan.PlanRepository
import com.running.plan.PlannedKind
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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

/** Renders and writes the real weekly plan page against an in-memory database. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:planpage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
class PlanControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val plans: PlanRepository,
) {
    private val monday = LocalDate.of(2099, 1, 5)

    @BeforeEach
    @AfterEach
    fun clean() {
        (0L..6L).forEach { plans.delete(monday.plusDays(it)) }
    }

    @Test
    fun `an empty week invites the owner to plan it`() {
        val html = mvc.perform(get("/plan?week=$monday")).andExpect(status().isOk)
            .andReturn().response.contentAsString

        assertTrue(html.contains("Nog geen plan voor deze week"))
        assertTrue(html.contains("id=\"dagen\""))
        assertTrue(html.contains("Week opslaan"))
        assertTrue(html.contains("Rustdag"))
        assertTrue(!html.contains("\${"))
    }

    @Test
    fun `saving a week stores the plan and a rest day keeps no distance`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString(), monday.plusDays(1).toString())
                .param("kind", "INTERVAL", "REST")
                .param("km", "10", "5")
                .param("note", "6 x 800", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/plan?week=$monday#dagen"))
            .andExpect(flash().attribute("flashType", "success"))

        val saved = plans.findBetween(monday, monday.plusDays(6)).associateBy { it.date }
        assertEquals(PlannedKind.INTERVAL, saved.getValue(monday).kind)
        assertEquals(10.0, saved.getValue(monday).distanceKm!!, 0.001)
        assertEquals("6 x 800", saved.getValue(monday).note)
        assertEquals(PlannedKind.REST, saved.getValue(monday.plusDays(1)).kind)
        assertNull(saved.getValue(monday.plusDays(1)).distanceKm)

        val html = mvc.perform(get("/plan?week=$monday")).andExpect(status().isOk)
            .andReturn().response.contentAsString
        assertTrue(html.contains("selected=\"selected\""))
        assertTrue(html.contains("value=\"6 x 800\""))
        assertTrue(html.contains("rustdag"))
    }

    @Test
    fun `an impossible distance is refused and nothing is saved`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString())
                .param("kind", "EASY")
                .param("km", "999")
                .param("note", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
            .andExpect(flash().attribute("flashMessage", "De afstand van 5 jan moet tussen 0,1 en 200 km liggen."))

        assertTrue(plans.findBetween(monday, monday.plusDays(6)).isEmpty())
    }

    @Test
    fun `a blank type clears the day`() {
        plans.upsert(monday, PlannedKind.EASY, 8.0, null)

        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString())
                .param("kind", "")
                .param("km", "")
                .param("note", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "success"))

        assertTrue(plans.findBetween(monday, monday.plusDays(6)).isEmpty())
    }

    @Test
    fun `a date outside the chosen week is ignored`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.plusDays(8).toString())
                .param("kind", "EASY")
                .param("km", "8")
                .param("note", ""),
        ).andExpect(status().is3xxRedirection)

        assertTrue(plans.findBetween(monday.minusDays(1), monday.plusDays(20)).isEmpty())
    }
}
