package com.running.frontend

import com.running.analysis.DailySnapshotService
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Renders the real history page: empty state, a stored snapshot with provenance and the date error states. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:historypage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class HistoryControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val snapshots: DailySnapshotService,
) {

    private fun page(url: String) = mvc.perform(get(url)).andExpect(status().isOk).andReturn().response.contentAsString

    @Test
    fun `an empty history explains that no day has been saved and never backfills`() {
        val out = page("/history")
        assertTrue(out.contains("Nog geen dagadvies bewaard"), out.take(600))
        assertTrue(out.contains("vult die dagen niet achteraf in"))
        assertTrue(out.contains("Dagadvies-historiek"))
    }

    @Test
    fun `a stored snapshot renders its advice, comparison and provenance labels`() {
        val result = snapshots.captureToday()
        assertTrue(result.snapshot != null, "capture failed: ${result.message}")

        val out = page("/history")
        assertTrue(out.contains("Bewaard"), out.take(600))
        assertTrue(out.contains("Gepland, aanbevolen en gedaan op deze dag"))
        assertTrue(out.contains("Waarop het advies rustte"))
        assertTrue(out.contains("Geen pijnmelding in je pijnjournaal"))
        assertTrue(out.contains("onbeschikbaar"))
        assertTrue(out.contains("app-schatting"))
        assertTrue(out.contains("daily-advisor-v1"))
        assertTrue(out.contains("load-v3"))
        assertTrue(out.contains("1 snapshot"))
        assertFalse(out.contains("1 snapshots"))
        assertTrue(out.contains("Niets gepland"))
        assertTrue(out.contains("Nog niets"))
    }

    @Test
    fun `a missing or invalid date is reported without writing anything`() {
        snapshots.captureToday()
        val before = snapshots.history()

        val missing = page("/history?date=2020-01-01")
        assertTrue(missing.contains("is geen snapshot bewaard"), missing.take(600))
        assertTrue(missing.contains("vult die dag niet aan"))

        val invalid = page("/history?date=not-a-date")
        assertTrue(invalid.contains("Die datum begrijp ik niet"))

        assertTrue(snapshots.history() == before)
    }
}
