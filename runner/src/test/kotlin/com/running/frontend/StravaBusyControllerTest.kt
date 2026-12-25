package com.running.frontend

import com.running.strava.adapter.StravaRun
import com.running.strava.adapter.StravaSyncCoordinator
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Full context with an empty H2 database, no key, no network. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:stravabusy;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "garmin.api-key=",
    "garmin.load.warm-up=false", "garmin.race.warm-up=false",
])
@AutoConfigureMockMvc
class StravaBusyControllerTest @Autowired constructor(
    private val mvc: MockMvc,
    private val coordinator: StravaSyncCoordinator,
) {
    @Test
    fun `every manual Strava endpoint answers busy while the tenant already has a Strava run`() {
        val endpoints = listOf(
            "/sync" to "/",
            "/fetch-all" to "/",
            "/fetch-remaining" to "/",
            "/backfill-streams" to "/",
            "/backfill-laps" to "/",
            "/race/strava-recheck" to "/race#kandidaten",
        )
        for ((path, redirect) in endpoints) {
            val outcome = coordinator.run {
                mvc.perform(post(path))
                    .andExpect(status().is3xxRedirection)
                    .andExpect(redirectedUrl(redirect))
                    .andExpect(flash().attribute("flashType", "warning"))
                    .andReturn()
            }
            assertTrue(outcome is StravaRun.Done, "request for $path did not run")
            val flash = (outcome as StravaRun.Done).result.flashMap["flashMessage"] as String
            assertTrue(flash.contains("Strava is al bezig"), "$path: $flash")
        }
    }
}
