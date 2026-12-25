package com.running.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "garmin")
data class GarminProperties(
    val enabled: Boolean = true,
    val apiKey: String = "",
    val baseUrl: String = "https://personal.connectapi.garmin.com",
    val storeRawPayloads: Boolean = true,
    val timeout: Duration = Duration.ofSeconds(30),
    val activityPageSize: Int = 100,
    val sync: Sync = Sync(),
    val backfill: Backfill = Backfill(),
    val retry: Retry = Retry(),
    val recovery: Recovery = Recovery(),
    val performance: Performance = Performance(),
    val load: Load = Load(),
    val race: Race = Race(),
) {
    init {
        require(!timeout.isZero && !timeout.isNegative) { "garmin.timeout must be greater than 0" }
        require(backfill.defaultDays >= 1) { "garmin.backfill.default-days must be at least 1" }
        require(recovery.sleepTargetMinutes in 1..1440) { "garmin.recovery.sleep-target-minutes must be between 1 and 1440" }
        require(retry.maxAttempts >= 1 && retry.delays.isNotEmpty()) { "garmin.retry needs max-attempts >= 1 and at least one delay" }
    }

    data class Sync(
        val cron: String = "0 30 6 * * *",
        val overlapDays: Int = 3,
        val startup: StartupSync = StartupSync(),
    )

    data class Backfill(
        val defaultDays: Int = 730,
        val chunkDays: Int = 7,
        val pause: Duration = Duration.ofSeconds(2),
    )

    /** Phase 3 thresholds: PROPOSAL values from the design, UNVERIFIED. Defaults live in [PerformanceConfig]. */
    data class Performance(
        val zoneSet: String = "garmin",
        val warmupMinutes: Int = 10,
        val minSteadyWindowMinutes: Int = 30,
        val speedCvLimit: Double = 0.10,
        val elevationLimitMPerKm: Double = 15.0,
        val minRunsTrend: Int = 5,
        val minRunsDrift: Int = 5,
        val minRunsDurability: Int = 5,
        val minLongRunsList: Int = 3,
        val minLongRunsTrend: Int = 5,
        val minIntervalSessions: Int = 3,
        val minHrrMeasurements: Int = 10,
        val minPowerRuns: Int = 5,
        val minConsistencyWeeks: Int = 8,
        /** Use minute 20-30 as durability baseline when reliable (validated on the owner's history, see docs §1.10). */
        val durabilityLateBaseline: Boolean = true,
    ) {
        fun toConfig() = com.running.strava.analysis.performance.PerformanceConfig(
            warmupMinutes = warmupMinutes, minSteadyWindowMinutes = minSteadyWindowMinutes, speedCvLimit = speedCvLimit,
            elevationLimitMPerKm = elevationLimitMPerKm, minRunsTrend = minRunsTrend, minRunsDrift = minRunsDrift,
            minRunsDurability = minRunsDurability, minLongRunsList = minLongRunsList, minLongRunsTrend = minLongRunsTrend,
            minIntervalSessions = minIntervalSessions, minHrrMeasurements = minHrrMeasurements, minPowerRuns = minPowerRuns,
            minConsistencyWeeks = minConsistencyWeeks, durabilityLateBaseline = durabilityLateBaseline,
        )
    }

    /** Phase 4 thresholds: PROPOSAL values from the design (section 2.5), UNVERIFIED. Defaults live in [LoadConfig]. */
    data class Load(
        val trimpCoefficient: Double = 1.92,
        val includeOtherSports: Boolean = true,
        val minHrCoverage: Double = 0.80,
        val minHardShare: Double = 0.20,
        val minIsolated: Int = 8,
        val minRestDays: Int = 15,
        val minDeloadSummary: Int = 3,
        val minForecastHistory: Int = 120,
        val minFatigueRuns: Int = 30,
        val minFatigueGroup: Int = 8,
        val minBlocks: Int = 12,
        val minWeeksFrequency: Int = 6,
        val minLongRunsGroup: Int = 5,
        val minDetrainingSummary: Int = 3,
        val minAdaptationWeeks: Int = 52,
        val modelMinDays: Int = 180,
        val modelMinPoints: Int = 30,
        val modelGain: Double = 0.10,
        /** Fill the per-activity caches in the background right after the app started (owner decision 2026-10-31). */
        val warmUp: Boolean = true,
    ) {
        fun toConfig() = com.running.load.LoadConfig(
            trimpB = trimpCoefficient, minHrCoverage = minHrCoverage, includeOtherSports = includeOtherSports,
            minHardShare = minHardShare,
            minIsolated = minIsolated, minRestDays = minRestDays, minDeloadSummary = minDeloadSummary,
            minForecastHistory = minForecastHistory, minFatigueRuns = minFatigueRuns, minFatigueGroup = minFatigueGroup,
            minBlocks = minBlocks, minWeeksFrequency = minWeeksFrequency, minLongRunsGroup = minLongRunsGroup,
            minDetrainingSummary = minDetrainingSummary, minAdaptationWeeks = minAdaptationWeeks,
            modelMinDays = modelMinDays, modelMinPoints = modelMinPoints, modelGain = modelGain,
        )
    }

    /** Phase 5 thresholds: PROPOSAL values from the design (section 2.6), UNVERIFIED. Defaults live in [RaceConfig]. */
    data class Race(
        val minOwnErrorRaces: Int = 5,
        val minTaperRaces: Int = 6,
        val minGroupRaces: Int = 4,
        val minPacingRaces: Int = 3,
        val minFeasibilityWeeks: Int = 26,
        val calmStartPct: Double = 2.0,
        val specificityMinutes: Int = 20,
        val longestRunShare: Double = 0.75,
        val rangeTrimPct: Double = 10.0,
        val recencyTimeConstantDays: Double = 42.0,
        val minModelRaces: Int = 6,
        val minPersonalRaces: Int = 5,
        val minExponentPairs: Int = 3,
        val minExponentSpan: Double = 1.8,
        val exponentTimeConstantDays: Double = 120.0,
        val exponentShrinkPairs: Double = 2.0,
        val personalGainPct: Double = 2.0,
        val exponentProfileDays: Int = 365,
        val rangeBandRatio: Double = 1.5,
        val minBandErrors: Int = 3,
        val rangeWidenPctPerDoubling: Double = 1.0,
        val logMaxAgeDays: Int = 14,
        /** Progress of the goal race (improvement plan 2.6): minimum frozen points, span and weekly points. */
        val progressMinPoints: Int = 5,
        val progressMinDays: Int = 14,
        val progressMinWeeks: Int = 6,
        /** Daily freeze of the predictions (read by `@Scheduled`, "-" switches it off). */
        val logCron: String = "0 0 7 * * *",
        /** Fill the per-activity caches in the background right after the app started (same rule as the load pages). */
        val warmUp: Boolean = true,
    ) {
        fun toConfig() = com.running.race.RaceConfig(
            minOwnErrorRaces = minOwnErrorRaces, minTaperRaces = minTaperRaces, minGroupRaces = minGroupRaces, minPacingRaces = minPacingRaces,
            minFeasibilityWeeks = minFeasibilityWeeks, calmStartPct = calmStartPct, specificityMinutes = specificityMinutes, longestRunShare = longestRunShare,
            rangeTrimPct = rangeTrimPct, recencyTimeConstantDays = recencyTimeConstantDays, minModelRaces = minModelRaces,
            minPersonalRaces = minPersonalRaces, minExponentPairs = minExponentPairs, minExponentSpan = minExponentSpan,
            exponentTimeConstantDays = exponentTimeConstantDays, exponentShrinkPairs = exponentShrinkPairs, personalGainPct = personalGainPct,
            exponentProfileDays = exponentProfileDays, rangeBandRatio = rangeBandRatio,
            minBandErrors = minBandErrors, rangeWidenPctPerDoubling = rangeWidenPctPerDoubling, logMaxAgeDays = logMaxAgeDays,
            progressMinPoints = progressMinPoints, progressMinDays = progressMinDays, progressMinWeeks = progressMinWeeks,
        )
    }

    /** Owner decision 2026-10-25: target 7 h 30 total sleep per night. */
    data class Recovery(val sleepTargetMinutes: Int = 450)

    data class Retry(
        val maxAttempts: Int = 3,
        val delays: List<Duration> = listOf(Duration.ofSeconds(1), Duration.ofSeconds(4)),
    )

    val configured: Boolean get() = apiKey.isNotBlank()

    /** The key must never reach a log line. */
    override fun toString(): String = "GarminProperties(enabled=$enabled, baseUrl=$baseUrl, apiKeyPresent=$configured)"
}
