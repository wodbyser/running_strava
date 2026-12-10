package com.running.frontend

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Renders the real pattern page: the template, the window form and the empty state all have to work without data. */
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:patternpage;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
    "garmin.api-key=",
])
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PatternControllerTest @Autowired constructor(private val mvc: MockMvc) {

    private fun page(url: String) = mvc.perform(get(url)).andExpect(status().isOk).andReturn().response.contentAsString

    @Test
    fun `page renders the six patterns and says there is not enough data`() {
        val out = page("/patterns")
        assertTrue(out.contains("Nog te weinig vergelijkbare trainingen om patronen te beoordelen"), out.take(400))
        listOf(
            "Sneller bij dezelfde hartslag", "Hartslag bij hetzelfde tempo", "Herstel na intervaltrainingen",
            "Duurloopprestaties", "Volume zonder vooruitgang", "Beter na rust",
        ).forEach { assertTrue(out.contains(it), "missing card: $it") }
        assertTrue(out.contains("Algoritmeversie"))
        assertTrue(out.contains("patterns-v1"))
    }

    @Test
    fun `an adjusted window is applied and can be reset`() {
        val out = page("/patterns?days=30")
        assertTrue(out.contains("Je bekijkt een aangepaste periode"))
        assertTrue(out.contains("value=\"30\""))
        assertTrue(out.contains("Terug naar standaard"))
    }

    @Test
    fun `an out-of-range window is clamped instead of trusted`() {
        val out = page("/patterns?days=5000")
        assertTrue(out.contains("value=\"365\""), "expected the maximum window")
    }
}
