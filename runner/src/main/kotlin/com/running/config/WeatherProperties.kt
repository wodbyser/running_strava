package com.running.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "weather")
data class WeatherProperties(
    val enabled: Boolean = true,
    val timeout: Duration = Duration.ofSeconds(10),
    val backfill: Backfill = Backfill(),
) {
    init {
        require(!timeout.isZero && !timeout.isNegative) { "weather.timeout must be greater than 0" }
    }

    data class Backfill(
        val enabled: Boolean = true,
        val cron: String = "0 45 4 * * *",
        val startup: Startup = Startup(),
    ) {
        data class Startup(
            val enabled: Boolean = true,
            val delay: Duration = Duration.ofSeconds(60),
        ) {
            init {
                require(!delay.isNegative) { "The weather backfill start-up delay cannot be negative" }
            }
        }
    }
}
