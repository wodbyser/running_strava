package com.running.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * The daily advice snapshot: captured shortly after a start-up or deploy (the app may only run briefly per day) and
 * optionally on a schedule. Capture itself is idempotent per date, so a restart on the same day writes nothing.
 */
@ConfigurationProperties(prefix = "daily.snapshot")
data class DailySnapshotProperties(
    val enabled: Boolean = true,
    val cron: String = "0 5 7 * * *",
    val startup: Startup = Startup(),
) {
    data class Startup(
        val enabled: Boolean = true,
        val delay: Duration = Duration.ofSeconds(10),
    ) {
        init {
            require(!delay.isNegative) { "The daily snapshot start-up delay cannot be negative" }
        }
    }
}
