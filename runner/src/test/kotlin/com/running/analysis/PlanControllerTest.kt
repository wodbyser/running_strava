package com.running.analysis

import com.running.plan.PlanRepository
import com.running.plan.PlannedForm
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
    fun `an interval day stores its form, repetitions, pause and pace band`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString())
                .param("kind", "INTERVAL")
                .param("km", "10")
                .param("note", "")
                .param("form", "INTERVAL_SHORT")
                .param("steps", "6|800|3:50|4:10|90")
                .param("blockRepeat", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "success"))

        val plan = plans.findBetween(monday, monday.plusDays(6)).single()
        assertEquals(PlannedKind.INTERVAL, plan.kind)
        assertEquals(PlannedForm.INTERVAL_SHORT, plan.form)
        val step = plan.steps.single()
        assertEquals(6, step.reps)
        assertEquals(800.0, step.meters, 0.001)
        assertEquals(90, step.recoverySeconds)
        assertEquals(230.0, step.paceFast!!, 0.001)
        assertEquals(250.0, step.paceSlow!!, 0.001)
        assertTrue(plan.hasPaceBand)

        val html = mvc.perform(get("/plan?week=$monday")).andExpect(status().isOk)
            .andReturn().response.contentAsString
        assertTrue(html.contains("10,0 km · korte intervallen"))
        assertTrue(html.contains("6 × 800 m aan 3:50–4:10/km, pauze 90 s"))
        assertTrue(html.contains("value=\"INTERVAL_SHORT\""))
        assertTrue(html.contains("selected=\"selected\""))
        assertTrue(html.contains("value=\"6|800|3:50|4:10|90\""))
    }

    @Test
    fun `a pyramid and an alternating block are stored step by step and shown again`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString(), monday.plusDays(2).toString())
                .param("kind", "INTERVAL", "INTERVAL")
                .param("km", "", "")
                .param("note", "", "")
                .param("form", "INTERVAL_LADDER", "INTERVAL_MIXED")
                .param("steps", "1|400|3:45|3:50|60;1|800|3:55|4:00|90;1|1200|4:05|4:10|;1|800|3:55|4:00|90;1|400|3:45|3:50|", "1|400|3:45|3:50|60;1|800|3:55|4:00|90")
                .param("blockRepeat", "", "4")
                .param("paceFast", "", "")
                .param("paceSlow", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "success"))

        val saved = plans.findBetween(monday, monday.plusDays(6)).associateBy { it.date }
        val pyramid = saved.getValue(monday)
        assertEquals(5, pyramid.steps.size)
        assertEquals(1200.0, pyramid.steps[2].meters, 0.001)
        assertEquals(3.6, pyramid.plannedDistanceKm!!, 0.001)
        val mixed = saved.getValue(monday.plusDays(2))
        assertEquals(4, mixed.blockRepeat)
        assertEquals(8, mixed.plannedReps.size)
        assertEquals(4.8, mixed.plannedDistanceKm!!, 0.001)

        val html = mvc.perform(get("/plan?week=$monday")).andExpect(status().isOk)
            .andReturn().response.contentAsString
        assertTrue(html.contains("4 × (400 m aan 3:45–3:50/km, pauze 60 s + 800 m aan 3:55–4:00/km, pauze 90 s)"))
        assertTrue(html.contains("value=\"4\""))
    }

    @Test
    fun `a long run stores its form and blocks and shows the progression`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString())
                .param("kind", "LONG")
                .param("km", "24")
                .param("note", "24 km progressieve lange loop")
                .param("form", "LONG_PROGRESSIVE")
                .param("steps", "1|6000|||;1|6000|4:45|4:45|;1|6000|4:35|4:35|;1|5000|4:15|4:15|;1|1000|||")
                .param("blockRepeat", "")
                .param("paceFast", "")
                .param("paceSlow", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "success"))

        val plan = plans.findBetween(monday, monday.plusDays(6)).single()
        assertEquals(PlannedKind.LONG, plan.kind)
        assertEquals(PlannedForm.LONG_PROGRESSIVE, plan.form)
        assertEquals(5, plan.steps.size)
        assertEquals(6000.0, plan.steps[0].meters, 0.001)
        assertEquals(285.0, plan.steps[1].paceFast!!, 0.001)
        assertNull(plan.paceFast)
        assertNull(plan.paceSlow)

        val html = mvc.perform(get("/plan?week=$monday")).andExpect(status().isOk)
            .andReturn().response.contentAsString
        assertTrue(html.contains("24,0 km · progressieve lange duurloop"))
        assertTrue(html.contains("6 km + 6 km aan 4:45/km + 6 km aan 4:35/km + 5 km aan 4:15/km + 1 km"))
        assertTrue(html.contains("value=\"LONG_PROGRESSIVE\""))
        assertTrue(html.contains("value=\"1|6000|||;1|6000|4:45||;1|6000|4:35||;1|5000|4:15||;1|1000|||\""))
    }

    @Test
    fun `a long-run block may be longer than twenty kilometres but is still validated as a block`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString(), monday.plusDays(1).toString())
                .param("kind", "LONG", "LONG")
                .param("km", "24", "24")
                .param("note", "", "")
                .param("form", "LONG_BLOCKS", "LONG_BLOCKS")
                .param("steps", "1|3000|||;1|18000|4:35|4:35|;1|3000|||", "1|10|||")
                .param("blockRepeat", "", "")
                .param("paceFast", "", "")
                .param("paceSlow", "", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
            .andExpect(
                flash().attribute(
                    "flashMessage",
                    "Blok 1 van 6 jan: de afstand moet tussen 50 m en 50 km liggen.",
                ),
            )

        assertTrue(plans.findBetween(monday, monday.plusDays(6)).isEmpty())
    }

    @Test
    fun `a step with an impossible distance is refused with the step number`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString())
                .param("kind", "INTERVAL")
                .param("km", "")
                .param("note", "")
                .param("steps", "6|400|3:50|3:55|90;1|5|||")
                .param("blockRepeat", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
            .andExpect(flash().attribute("flashMessage", "Stap 2 van 5 jan: de afstand moet tussen 50 m en 20 km liggen."))
        assertTrue(plans.findBetween(monday, monday.plusDays(6)).isEmpty())
    }

    @Test
    fun `a single pace field is stored as one target, not as a band`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString())
                .param("kind", "TEMPO")
                .param("km", "8")
                .param("note", "")
                .param("form", "TEMPO_CONTINUOUS")
                .param("steps", "")
                .param("paceFast", "4:30")
                .param("paceSlow", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "success"))

        val plan = plans.findBetween(monday, monday.plusDays(6)).single()
        assertEquals(270.0, plan.targetPaceSecondsPerKm!!, 0.001)
        assertEquals(false, plan.hasPaceBand)
    }

    @Test
    fun `an impossible number of repetitions is refused and nothing is saved`() {
        mvc.perform(
            post("/plan/save")
                .param("week", monday.toString())
                .param("date", monday.toString())
                .param("kind", "INTERVAL")
                .param("form", "INTERVAL_SHORT")
                .param("steps", "99|400|||")
                .param("km", "10")
                .param("note", ""),
        ).andExpect(status().is3xxRedirection)
            .andExpect(flash().attribute("flashType", "error"))
            .andExpect(
                flash().attribute(
                    "flashMessage",
                    "Stap 1 van 5 jan: het aantal herhalingen moet tussen 1 en 50 liggen.",
                ),
            )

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
