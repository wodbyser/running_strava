package com.running.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.net.http.HttpClient
import java.time.Duration

class WeatherClientTimeoutTest {
    @Test
    fun `weather client gets the configured connect and read timeouts`() {
        val timeout = Duration.ofSeconds(7)
        val factory = WeatherConfig().weatherRequestFactory(WeatherProperties(timeout = timeout))

        val httpClient = readField<HttpClient>(factory, "httpClient")
        assertEquals(timeout, httpClient.connectTimeout().orElseThrow())
        assertEquals(timeout, readField<Duration>(factory, "readTimeout"))
    }

    @Test
    fun `weather timeout must be positive`() {
        assertThrows(IllegalArgumentException::class.java) {
            WeatherProperties(timeout = Duration.ZERO)
        }
    }

    private inline fun <reified T> readField(target: Any, name: String): T {
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(target) as T
    }
}
