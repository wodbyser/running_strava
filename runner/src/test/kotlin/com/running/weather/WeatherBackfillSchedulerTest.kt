package com.running.weather

import com.running.config.WeatherProperties
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

class WeatherBackfillSchedulerTest {
    @Configuration
    class TestConfig {
        @Bean fun activityRepository(): ActivityRepository = mock(ActivityRepository::class.java)
        @Bean fun weatherProvider(): WeatherProvider = mock(WeatherProvider::class.java)
        @Bean fun weatherProperties(): WeatherProperties = WeatherProperties()
    }

    private val runner = ApplicationContextRunner()
        .withUserConfiguration(TestConfig::class.java, WeatherBackfillService::class.java, WeatherBackfillScheduler::class.java)

    @Test
    fun `disabling weather does not break startup and removes backfill`() {
        runner.withPropertyValues("weather.enabled=false").run { context ->
            assertNull(context.startupFailure)
            assertFalse(context.containsBean("weatherBackfillService"))
            assertFalse(context.containsBean("weatherBackfillScheduler"))
        }
    }

    @Test
    fun `backfill is present when weather and backfill are enabled`() {
        runner.run { context ->
            assertNull(context.startupFailure)
            assertTrue(context.containsBean("weatherBackfillService"))
            assertTrue(context.containsBean("weatherBackfillScheduler"))
        }
    }

    @Test
    fun `backfill is absent when backfill is disabled`() {
        runner.withPropertyValues("weather.backfill.enabled=false").run { context ->
            assertNull(context.startupFailure)
            assertTrue(context.containsBean("weatherBackfillService"))
            assertFalse(context.containsBean("weatherBackfillScheduler"))
        }
    }
}
