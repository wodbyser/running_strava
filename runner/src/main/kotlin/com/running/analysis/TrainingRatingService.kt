package com.running.analysis

import com.running.garmin.recovery.BodyBatteryAnalysis
import com.running.garmin.spi.GarminRepository
import com.running.load.MorningAfter
import com.running.load.MorningAfterAnalysis
import com.running.load.RecoverySeries
import com.running.plan.PlanRepository
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.EfficiencyComparison
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.TrainingAssessment
import com.running.strava.analysis.isRun
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Loads one training with its laps and the runs around it, and hands them to the pure [TrainingAssessment].
 *
 * The laps of the surrounding runs are needed to recognise earlier hard sessions for the load context. They are
 * loaded in one query for the window that matters instead of for the whole history. The deeper analysis (plan,
 * comparable efficiency, the next morning) is only built for one training at a time: the comparison page asks for
 * many trainings and only needs the execution verdict.
 */
@Service
class TrainingRatingService(
    private val activityRepository: ActivityRepository,
    private val garminRepository: GarminRepository? = null,
    private val planRepository: PlanRepository? = null,
    private val sessionKindService: SessionKindService? = null,
    private val overrides: PhysiologyOverrides? = null,
) {

    data class Rated(val activity: Activity, val assessment: TrainingAssessment.Result)

    fun assess(activityId: Long): Rated? {
        val activity = activityRepository.findById(activityId) ?: return null
        val allRuns = activityRepository.findAll().filter { it.isRun() }
        return assess(activity, allRuns, maxHr(allRuns), deep = true)
    }

    /** Several trainings at once, reading the run history only once. Unknown ids are left out. */
    fun assessMany(activityIds: List<Long>): Map<Long, Rated> {
        val allRuns = activityRepository.findAll().filter { it.isRun() }
        val maxHr = maxHr(allRuns)
        return activityIds.distinct().mapNotNull { id ->
            val activity = allRuns.firstOrNull { it.id == id } ?: activityRepository.findById(id) ?: return@mapNotNull null
            id to assess(activity, allRuns, maxHr, deep = false)
        }.toMap()
    }

    /** The one max-HR policy, so the rating's HR percentages match every other page. */
    private fun maxHr(allRuns: List<Activity>): Int? =
        HrZones.resolveMaxHr(allRuns, garminRepository?.findHeartRateZones().orEmpty(), ZonedDateTime.now(), overrides?.maxHr())?.maxHr

    private fun assess(activity: Activity, allRuns: List<Activity>, maxHr: Int?, deep: Boolean): Rated {
        val laps = activityRepository.findLaps(activity.id)
        val date = ActivityTime.localDate(activity)
        val windowStart = date.minusDays((TrainingAssessment.LOAD_DAYS + TrainingAssessment.LOAD_COMPARE_DAYS).toLong())
        val contextRuns = allRuns.filter {
            val d = ActivityTime.localDate(it)
            !d.isBefore(windowStart) && !d.isAfter(date)
        }
        val lapsById = activityRepository.findLapsForActivities(contextRuns.map { it.id })
        val context = contextRuns.map { TrainingAssessment.ContextRun(it, lapsById[it.id].orEmpty()) }
        val extra = if (deep) extra(activity, allRuns) else TrainingAssessment.ExtraContext()
        val stream = activityRepository.findStreams(activity.id)
        return Rated(activity, TrainingAssessment.assess(activity, laps, allRuns, context, maxHr, extra, stream = stream))
    }

    private fun extra(activity: Activity, allRuns: List<Activity>): TrainingAssessment.ExtraContext {
        val date = ActivityTime.localDate(activity)
        val plan = planRepository?.findBetween(date, date)?.firstOrNull()
        return TrainingAssessment.ExtraContext(
            plan = plan,
            efSamples = efficiencySamples(activity, allRuns, date),
            morning = morningAfter(activity, date),
        )
    }

    /**
     * Comparable runs for the EF comparison. Only runs in the same distance band are classified (that needs their
     * laps), so the page does not pay for the whole history when the training is an outlier.
     */
    private fun efficiencySamples(activity: Activity, allRuns: List<Activity>, date: LocalDate): List<EfficiencyComparison.RunEf> {
        val kinds = sessionKindService ?: return emptyList()
        val from = date.minusDays(EfficiencyComparison.WINDOW_DAYS)
        val candidates = allRuns.filter { run ->
            run.id != activity.id &&
                !ActivityTime.localDate(run).isAfter(date) &&
                !ActivityTime.localDate(run).isBefore(from) &&
                run.averageHeartrate != null &&
                run.distance > 0 &&
                activity.distance > 0 &&
                run.distance / activity.distance in EfficiencyComparison.MIN_DISTANCE_RATIO..EfficiencyComparison.MAX_DISTANCE_RATIO &&
                run.isTrainer == activity.isTrainer
        }
        if (candidates.isEmpty()) return emptyList()
        val types = kinds.kinds(candidates)
        return candidates.mapNotNull { run ->
            val type = types[run.id] ?: return@mapNotNull null
            val hr = run.averageHeartrate?.toDouble() ?: return@mapNotNull null
            EfficiencyComparison.RunEf(
                activityId = run.id,
                date = ActivityTime.localDate(run),
                sessionType = type,
                distanceMeters = run.distance.toDouble(),
                movingSeconds = run.movingTime,
                avgHr = hr,
                elevationPerKm = TerrainClass.elevationPerKm(run),
                isTrainer = run.isTrainer,
                eligible = !run.isManual && !run.isFlagged,
                surface = TerrainClassifier.resolve(run).terrain,
            )
        }
    }

    /**
     * The Garmin values of the morning after the training, judged against the norm before the training. Only the
     * window that the 28-day norm needs is read. A training from today has no next morning yet.
     */
    private fun morningAfter(activity: Activity, date: LocalDate): MorningAfter? {
        val repo = garminRepository ?: return null
        val today = LocalDate.now(ActivityTime.zoneOf(activity.timezone))
        if (date.plusDays(1).isAfter(today)) return null
        val from = date.minusDays(MorningAfterAnalysis.NORM_DAYS + 10L)
        val to = date.plusDays(1)
        val hrv = repo.findHrv(from, to)
        val sleep = repo.findSleep(from, to)
        val resting = repo.findRestingHr(from, to)
        val battery = repo.findBodyBattery(from, to)
        val samples = repo.findBodyBatterySamples(
            from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            to.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        val wake = BodyBatteryAnalysis.wakeLevels(samples, sleep)
        val series = RecoverySeries(
            hrv = hrv.mapNotNull { r -> r.lastNightAvg?.let { r.calendarDate to it.toDouble() } }.toMap(),
            restingHr = resting.mapNotNull { r -> r.restingHr?.let { r.calendarDate to it.toDouble() } }.toMap(),
            sleepMinutes = sleep.mapNotNull { r -> r.sleepTimeSeconds?.let { r.calendarDate to it / 60.0 } }.toMap(),
            bodyBatteryWake = wake.mapValues { it.value.toDouble() },
            hrvBalancedLow = hrv.mapNotNull { r -> r.baselineBalancedLow?.let { r.calendarDate to it } }.toMap(),
            hrvBalancedUpper = hrv.mapNotNull { r -> r.baselineBalancedUpper?.let { r.calendarDate to it } }.toMap(),
        )
        return MorningAfterAnalysis.after(series, date, today)
    }
}
