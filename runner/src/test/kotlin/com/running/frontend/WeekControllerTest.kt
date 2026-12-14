package com.running.frontend

import com.running.coach.WeeklyPlanner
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

/** Renders the weekly planner and writes only the owner's own plan and the "kan niet"-markering. */
@SpringBootTest(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:weekpage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "garmin.api-key=",
    ],
)
@AutoConfigureMockMvc
class WeekControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val plans: PlanRepository,
) {
    private val monday = LocalDate.of(2099, 1, 5)

    @BeforeEach
    @AfterEach
    fun clean() {
        (0L..20L).forEach { plans.delete(monday.plusDays(it)) }
    }

    private fun page(query: String = "") = mvc.perform(get("/week$query")).andExpect(status().isOk)
        .andReturn().response.contentAsString

    @Test
    fun `the page shows the conclusion first, one card per day and no half-rendered template`() {
        val html = page("?week=$monday")

        // The shared conclusion card (improvement plan 3.4) carries the heading id on every page.
        assertTrue(html.contains("id=\"h-conclusion\""))
        assertTrue(html.indexOf("id=\"conclusie\"") < html.indexOf("id=\"dagen\""))
        assertTrue(html.contains("id=\"dagen\""))
        assertTrue(html.contains("id=\"h-modus\""))
        assertTrue(html.contains("Mijn plan volgen"))
        assertTrue(html.contains("Aanbevolen week"))
        assertTrue(html.contains("14 dagen"))
        // Seven day cards, each with its own what-if form.
        assertEquals(7, Regex("""action="/week/what-if"""").findAll(html).count())
        assertTrue(!html.contains("\${"))
    }

    @Test
    fun `an unreadable week still renders with a message instead of an error`() {
        val html = page("?week=niet-een-datum")

        assertTrue(html.contains("Die week begrijp ik niet"))
        assertTrue(html.contains("id=\"dagen\""))
    }

    @Test
    fun `fifteen days still renders fourteen`() {
        val html = page("?week=$monday&days=99")
        assertEquals(14, Regex("""action="/week/what-if"""").findAll(html).count())
        assertTrue(html.contains("De komende twee weken"))
    }

    @Test
    fun `saving a day writes the owner's plan through the existing plan storage`() {
        mvc.perform(
            post("/week/plan")
                .param("week", monday.toString())
                .param("date", monday.plusDays(2).toString())
                .param("kind", "TEMPO")
                .param("km", "8"),
        ).andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/week?week=$monday&days=7&mode=OPTIMIZE_PLAN#dagen"))
            .andExpect(flash().attribute("flashType", "success"))

        val saved = plans.findBetween(monday, monday.plusDays(6)).associateBy { it.date }
        assertEquals(PlannedKind.TEMPO, saved.getValue(monday.plusDays(2)).kind)
        assertEquals(8.0, saved.getValue(monday.plusDays(2)).distanceKm!!, 0.001)
    }

    @Test
    fun `a kan-niet day is stored as a rest row with the shared note and can be undone`() {
        mvc.perform(
            post("/week/unavailable")
                .param("week", monday.toString())
                .param("date", monday.plusDays(3).toString())
                .param("value", "true"),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "success"))

        val saved = plans.findBetween(monday, monday.plusDays(6)).associateBy { it.date }
        val row = saved.getValue(monday.plusDays(3))
        assertEquals(PlannedKind.REST, row.kind)
        assertEquals(WeeklyPlanner.UNAVAILABLE_NOTE, row.note)
        assertNull(row.distanceKm)

        mvc.perform(
            post("/week/unavailable")
                .param("week", monday.toString())
                .param("date", monday.plusDays(3).toString())
                .param("value", "false"),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "success"))

        assertTrue(plans.findBetween(monday, monday.plusDays(6)).none { it.date == monday.plusDays(3) })
    }

    @Test
    fun `a what-if is a query parameter and never a database write`() {
        val thursday = monday.plusDays(3)
        mvc.perform(
            post("/week/what-if")
                .param("week", monday.toString())
                .param("date", thursday.toString())
                .param("kind", "REST"),
        ).andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/week?week=$monday&days=7&mode=OPTIMIZE_PLAN&whatIfDate=$thursday&whatIfKind=REST"))

        assertTrue(plans.findBetween(monday, monday.plusDays(6)).isEmpty())

        val html = page("?week=$monday&whatIfDate=$thursday&whatIfKind=REST")
        assertTrue(html.contains("id=\"h-watals\""))
        assertTrue(html.contains("Wis de wat-als-vraag"))
        assertTrue(plans.findBetween(monday, monday.plusDays(6)).isEmpty())
    }

    @Test
    fun `the ai page renders the prompt and offers a download`() {
        val html = mvc.perform(get("/week/prompt?week=$monday")).andExpect(status().isOk)
            .andReturn().response.contentAsString

        assertTrue(html.contains("id=\"aiPrompt\""))
        // Without any run in the database the prompt honestly says there is no data; it never invents a week.
        assertTrue(html.contains("Geen trainingsdata"))
        assertTrue(html.contains("/week/prompt/download"))
    }
}
