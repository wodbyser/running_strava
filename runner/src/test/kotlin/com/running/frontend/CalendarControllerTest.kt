package com.running.frontend

import com.running.plan.PlanRepository
import com.running.plan.PlannedKind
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate

@SpringBootTest(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:calendarpage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "garmin.api-key=",
    ],
)
@AutoConfigureMockMvc
class CalendarControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val plans: PlanRepository,
) {
    private val first = LocalDate.of(2099, 2, 1)

    @BeforeEach
    @AfterEach
    fun clean() {
        (0L..40L).forEach { plans.delete(first.minusDays(7).plusDays(it)) }
    }

    private fun page(query: String) = mvc.perform(get("/calendar$query")).andExpect(status().isOk)
        .andReturn().response.contentAsString

    @Test
    fun `an empty month renders complete weeks with navigation and no unresolved template`() {
        val html = page("?month=2099-02")

        assertTrue(html.contains("id=\"h-conclusion\""))
        assertTrue(html.contains("februari 2099"))
        assertTrue(html.contains("/calendar?month=2099-01"))
        assertTrue(html.contains("/calendar?month=2099-03"))
        // 1 February 2099 is a Sunday: Monday 26 Jan to Sunday 1 March makes five rows of seven days.
        assertEquals(35, Regex("""class="cal-day[ "]""").findAll(html).count())
        assertEquals(7, Regex("""is-outside""").findAll(html).count())
        assertTrue(html.contains("Nog geen plan"))
        assertTrue(!html.contains("\${"))
    }

    @Test
    fun `a planned day links to its plan editor and the week page`() {
        plans.upsert(first.plusDays(3), PlannedKind.TEMPO, 8.0, null)
        val html = page("?month=2099-02&day=${first.plusDays(3)}")

        assertTrue(html.contains("id=\"dag-detail\""))
        assertTrue(html.contains("/plan?week=2099-02-02#dag-2099-02-04"))
        assertTrue(html.contains("/week?week="))
        assertTrue(html.contains("Gepland"))
        assertTrue(html.contains("Aanbevolen"))
    }

    @Test
    fun `an unreadable month still renders the current month with a message`() {
        val html = page("?month=geen-maand")
        assertTrue(html.contains("Die maand begrijp ik niet"))
        assertTrue(html.contains("id=\"h-conclusion\""))
    }

    @Test
    fun `a leap february has 29 days in its own rows`() {
        val html = page("?month=2096-02")
        val inMonth = Regex("""class="cal-day[ "][^"]*"""").findAll(html).count { !it.value.contains("is-outside") }
        assertEquals(29, inMonth)
    }
}
