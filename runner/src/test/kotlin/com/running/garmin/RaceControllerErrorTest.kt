package com.running.garmin

import com.running.analysis.RaceService
import com.running.race.RaceWindows
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** A failure while building a race page is a designed state: head and tabs stay, nothing internal is shown, a retry link is offered. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:raceerror;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "garmin.api-key=",
    "garmin.load.warm-up=false", "garmin.race.warm-up=false",
])
@AutoConfigureMockMvc
class RaceControllerErrorTest @Autowired constructor(private val mvc: MockMvc) {
    @MockitoBean
    lateinit var service: RaceService

    @Test
    fun `a failing page shows a clear error state with a retry link and no internals`() {
        `when`(service.overview(any(RaceWindows::class.java) ?: RaceWindows.DEFAULT, any<Long?>())).thenThrow(IllegalStateException("secret internal detail"))
        `when`(service.history(any(RaceWindows::class.java) ?: RaceWindows.DEFAULT)).thenThrow(IllegalStateException("secret internal detail"))
        listOf("/race" to "Voorspelling en pacing", "/race/prep" to "Voorbereiding", "/race/history" to "Terugblik").forEach { (path, tab) ->
            val html = mvc.perform(get(path)).andExpect(status().isOk).andReturn().response.contentAsString
            assertTrue(html.contains("De wedstrijdgegevens konden niet worden geladen"), path)
            assertTrue(html.contains("Opnieuw proberen"), path)
            assertTrue(html.contains(tab), path)
            assertFalse(html.contains("secret internal detail"), path)
        }
    }
}
