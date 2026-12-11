package com.running.strava.domain

import com.running.strava.analysis.HrZones
import java.time.ZonedDateTime

/**
 * What is normal for THIS runner, so that "hard" is judged against the runner and not against fixed pace or HR limits.
 * [typicalRunSpeedMs]: median average speed of the runner's runs (m/s). [maxHr]: the one max-HR policy ([HrZones.resolveMaxHr]).
 * Either can be null; a baseline with neither is [usable] = false and ignored.
 */
data class PersonalBaseline(val typicalRunSpeedMs: Double?, val maxHr: Int?) {
    val usable get() = typicalRunSpeedMs != null || maxHr != null

    companion object {
        /** Median rep speed must be at least this much of the typical run speed (an interval rep is faster than the runner's usual run). */
        const val MIN_REP_SPEED_RATIO = 1.05

        /** Or the median peak HR of the reps must reach this share of max HR (hill reps, little speed contrast). */
        const val MIN_REP_PEAK_HR_SHARE = 0.85

        /** Runs under this distance say little about the usual speed. */
        const val MIN_RUN_METERS = 3000f

        private const val RACE = 1

        fun from(runs: List<Activity>, garminMaxHr: Int?, now: ZonedDateTime, manualMaxHr: Int? = null): PersonalBaseline? {
            val speeds = runs
                .filter { it.workoutType != RACE && it.distance >= MIN_RUN_METERS && it.movingTime > 0 }
                .map { it.distance.toDouble() / it.movingTime }
                .sorted()
            val typical = if (speeds.size >= 5) speeds[speeds.size / 2] else null
            val maxHr = HrZones.resolveMaxHr(runs, garminMaxHr, now, manualMaxHr)?.maxHr
            return PersonalBaseline(typical, maxHr).takeIf { it.usable }
        }
    }
}
