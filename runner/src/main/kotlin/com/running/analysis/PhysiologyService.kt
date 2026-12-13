package com.running.analysis

import com.running.garmin.spi.GarminRepository
import com.running.physiology.ParameterValue
import com.running.physiology.Physiology
import com.running.physiology.PhysiologyParameter
import com.running.physiology.PhysiologyZones
import com.running.physiology.ZoneMethod
import com.running.strava.analysis.isRun
import com.running.strava.analysis.performance.CriticalSpeed
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Everything the physiology page shows, resolved once. */
data class PhysiologySnapshot(
    val maxHr: ParameterValue?,
    val restingHr: ParameterValue?,
    val lactateThresholdHr: ParameterValue?,
    val criticalSpeed: ParameterValue?,
    val criticalSpeedReason: String?,
    val hrZones: com.running.physiology.HrZoneView?,
    val paceZones: com.running.physiology.PaceZoneView?,
    val zoneMethod: ZoneMethod?,
    val today: LocalDate,
) {
    fun values(): List<ParameterValue?> = listOf(maxHr, restingHr, lactateThresholdHr, criticalSpeed)

    fun value(parameter: PhysiologyParameter): ParameterValue? = when (parameter) {
        PhysiologyParameter.MAX_HR -> maxHr
        PhysiologyParameter.RESTING_HR -> restingHr
        PhysiologyParameter.LACTATE_THRESHOLD_HR -> lactateThresholdHr
        PhysiologyParameter.CRITICAL_SPEED -> criticalSpeed
    }
}

/**
 * Reads the four physiological parameters on demand and resolves them through one policy (improvement plan 2.4).
 * Manual overrides live in [PhysiologyOverrides] and win everywhere; this service only adds the Garmin sources and
 * the app's own estimates for the page itself. Nothing is cached here: the underlying per-run analyses are.
 */
@Service
class PhysiologyService(
    private val activityRepository: ActivityRepository,
    private val garminRepository: GarminRepository,
    private val overrides: PhysiologyOverrides,
    private val performanceService: PerformanceService,
    private val clock: Clock,
) {
    private val zone = ZoneId.of("Europe/Brussels")

    fun today(): LocalDate = LocalDate.now(clock.withZone(zone))

    fun snapshot(): PhysiologySnapshot {
        val today = today()
        val now = ZonedDateTime.now(clock)
        val runs = activityRepository.findAll().filter { it.isRun() }
        val garminRows = garminRepository.findHeartRateZones()

        val maxHr = Physiology.maxHr(runs, garminRows, overrides.manualValue(PhysiologyParameter.MAX_HR), now, zone)
        val restingHr = Physiology.restingHr(
            garminRows,
            garminRepository.findRestingHr(today.minusDays(28), today)
                .mapNotNull { day -> day.restingHr?.let { day.calendarDate to it } },
            overrides.manualValue(PhysiologyParameter.RESTING_HR),
            // The old resting HR of /coach/rhr is migrated once into the manual override; the token table is no
            // longer a second source here (improvement plan 3.2).
            null,
            today,
            zone,
        )
        val lthr = Physiology.lactateThresholdHr(garminRows, overrides.manualValue(PhysiologyParameter.LACTATE_THRESHOLD_HR), zone)

        // Only compute the (cached) critical-speed analysis when there is no manual value: a manual override is
        // already the answer, and the page should not walk every stream just to hide it.
        val manualCs = overrides.manualValue(PhysiologyParameter.CRITICAL_SPEED)
        val assessment: CriticalSpeed.Assessment? =
            if (manualCs == null) runCatching { performanceService.criticalSpeedAssessment() }.getOrNull() else null
        val criticalSpeed = Physiology.criticalSpeed(assessment, manualCs, zone)
        val reason = assessment?.quality?.reason

        val method = overrides.zoneMethod()
        val hrZones = PhysiologyZones.hr(
            preference = method,
            garminRows = garminRows,
            maxHr = maxHr,
            restingHr = restingHr,
            manualMaxHr = maxHr?.origin == com.running.physiology.ParameterOrigin.MANUAL,
        )
        val paceZones = PhysiologyZones.pace(criticalSpeed)
        return PhysiologySnapshot(maxHr, restingHr, lthr, criticalSpeed, reason, hrZones, paceZones, method, today)
    }
}
