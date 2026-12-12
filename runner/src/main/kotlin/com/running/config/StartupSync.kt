package com.running.config

import java.time.Duration

/**
 * One sync in the background shortly after a start-up or deploy, for Strava and for Garmin, so nobody has to press the
 * sync button after a restart (owner request 2026-12-12).
 */
data class StartupSync(
    val enabled: Boolean = true,
    /** Time between the app being ready and the sync, so the first pages are served without waiting for the API. */
    val delay: Duration = Duration.ofSeconds(10),
    /** A restart shortly after a sync is skipped: a crash loop must not exhaust the Strava or Garmin budget. */
    val minInterval: Duration = Duration.ofMinutes(10),
) {
    init {
        require(!delay.isNegative) { "The start-up sync delay cannot be negative" }
        require(!minInterval.isNegative) { "The start-up sync minimum interval cannot be negative" }
    }
}
