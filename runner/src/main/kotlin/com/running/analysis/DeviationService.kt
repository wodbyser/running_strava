package com.running.analysis

import com.running.explain.DeviationContext
import com.running.explain.DeviationDetector
import com.running.explain.DeviationInterval
import com.running.explain.DeviationReport
import com.running.explain.DeviationRun
import com.running.explain.ExplainConfig
import com.running.explain.RunExplanation
import com.running.explain.SurfaceClass
import com.running.load.DailyLoad
import com.running.load.MorningAfterAnalysis
import com.running.load.RecoverySeries
import com.running.load.Rolling
import com.running.strava.analysis.performance.Stats
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Fills the pure deviation detector with the per-run analyses and the load/recovery context that the app already has.
 * It adds no thresholds and no wording of its own: the verdicts and the three buckets live in `core` (`explain`).
 */
@Service
class DeviationService(
    private val performanceService: PerformanceService,
    private val loadService: LoadService,
    private val activityRepository: ActivityRepository,
) {
    /** The explanation of one training against the owner's own earlier runs. Null when the run does not exist. */
    fun explain(id: Long): RunExplanation? {
        val analyses = performanceService.allAnalyses()
        val target = analyses.firstOrNull { it.id == id } ?: return null
        val activities = activityRepository.findAll().associateBy { it.id }
        val runs = analyses.map { deviationRun(it, activities[it.id]) }
        val run = runs.first { it.activityId == id }
        val snapshot = loadService.snapshot()
        return DeviationDetector.explain(run, runs, context(snapshot.sessions, snapshot.days, snapshot.series, snapshot.hardIds, run.date, snapshot.today), config)
    }

    /**
     * Every deviating training of the last [days] days, newest first. The context is built once for all runs, so the
     * page does not ask the load service once per run.
     */
    fun report(days: Int = DeviationWindow.DEFAULT.days): DeviationReport {
        val analyses = performanceService.allAnalyses()
        val activities = activityRepository.findAll().associateBy { it.id }
        val runs = analyses.map { deviationRun(it, activities[it.id]) }
        val today = performanceService.today()
        val snapshot = loadService.snapshot()
        val contexts = runs.associate { run ->
            run.activityId to context(snapshot.sessions, snapshot.days, snapshot.series, snapshot.hardIds, run.date, today)
        }
        return DeviationDetector.report(runs, contexts, today, days, config)
    }

    /**
     * The ids of the trainings the app found deviating, for the ring on a chart point (improvement plan 3.3).
     * One report for the whole history, so a chart page does not ask for one explanation per point.
     */
    fun deviatingIds(days: Int = HISTORY_DAYS): Set<Long> =
        report(days).runs.filter { it.explained }.map { it.activityId }.toSet()

    private fun deviationRun(r: RunAnalysis, activity: Activity?): DeviationRun = DeviationRun(
        activityId = r.id,
        date = r.date,
        name = r.name,
        sessionType = r.sessionType,
        surface = SurfaceClass.of(activity?.type, r.isTrainer),
        distanceMeters = r.distanceMeters,
        movingSeconds = r.movingSeconds,
        elevationPerKm = r.elevationPerKm,
        terrain = r.terrain,
        avgHr = r.avgHr,
        tempC = r.tempC,
        hasStream = r.hasStream,
        hasHr = r.avgHr != null,
        hasGrade = r.ef?.efGap != null || r.gap?.available == true,
        steadyEf = r.ef?.ef,
        steadyEfGap = r.ef?.efGap,
        steadyHr = r.ef?.avgHr,
        steadySpeed = r.ef?.avgSpeed,
        steadySeconds = r.ef?.seconds,
        gapSpeed = r.gap?.takeIf { it.available }?.gapSpeed,
        evennessPct = r.evennessPct,
        interval = r.intervals?.let { s ->
            // Only a rep where the heart rate really fell is a recovery measurement; mixed protocols are never pooled.
            val measured = s.reps.mapNotNull { it.hrr }.filter { it.hrr60 > 0 }
            val oneProtocol = measured.isNotEmpty() && measured.map { it.protocol }.distinct().size == 1
            DeviationInterval(
                signature = s.signature,
                repCount = s.reps.size,
                comparableReps = s.comparableRepCount,
                repPaceCvPct = s.repPaceCvPct,
                fadePct = s.paceFadePct,
                hrr60 = if (oneProtocol) Stats.median(measured.map { it.hrr60 }) else null,
                hrrProtocol = if (oneProtocol) measured.first().protocol.text else null,
            )
        },
        eligible = true,
    )

    /** Load of the days before the run and the recovery of the morning before and after it. Gaps stay gaps. */
    private fun context(
        sessions: List<com.running.load.LoadSession>,
        days: List<com.running.load.DayLoad>,
        series: RecoverySeries,
        hardIds: Set<Long>,
        date: LocalDate,
        today: LocalDate,
    ): DeviationContext {
        val daily = DailyLoad.trimpMap(days)
        val acute = Rolling.window(daily, date.minusDays(1), 7)
        val chronic = Rolling.window(daily, date.minusDays(1), 28)
        val hard = sessions
            .filter { it.id in hardIds && it.date.isBefore(date) && !it.date.isBefore(date.minusDays(LOOKBACK_DAYS.toLong())) }
            .maxByOrNull { it.date }
        val before = MorningAfterAnalysis.after(series, date.minusDays(1), today)
        val after = MorningAfterAnalysis.after(series, date, today)
        return DeviationContext(
            hardDaysBefore = hard?.let { ChronoUnit.DAYS.between(it.date, date).toInt() },
            hardName = hard?.name?.takeIf { it.isNotBlank() },
            acuteWeeklyLoad = acute.sum,
            usualWeeklyLoad = chronic.perWeek,
            loadKnown = sessions.isNotEmpty(),
            recoveryKnown = series.hasAnyData(),
            morningBefore = before.takeIf { it.hasData },
            morningAfter = after.takeIf { it.hasData },
        )
    }

    private fun RecoverySeries.hasAnyData(): Boolean =
        hrv.isNotEmpty() || restingHr.isNotEmpty() || sleepMinutes.isNotEmpty() || bodyBatteryWake.isNotEmpty()

    companion object {
        /** How far back a hard training can still play a role in the explanation. */
        const val LOOKBACK_DAYS = 7
        /** How far back a chart point can carry a ring: the whole history the app holds. */
        const val HISTORY_DAYS = 3650
        /** The config shared by both pages; kept here so the whole app uses one set of thresholds. */
        val config = ExplainConfig()
    }
}

/** The adjustable window of the explanation page (the same kind of period form as the other analysis pages). */
data class DeviationWindow(val days: Int = 90) {
    val values: Map<String, Int> get() = mapOf("days" to days)
    val changed: Map<String, Int> get() = if (days == DEFAULT.days) emptyMap() else mapOf("days" to days)

    companion object {
        val DEFAULT = DeviationWindow()
        val SPEC = WindowSpec("days", "Verklaar de laatste", "dagen", 14, 365, 90)
        val SPEC_BY_KEY: Map<String, WindowSpec> = mapOf("days" to SPEC)

        fun from(params: Map<String, String?>): DeviationWindow =
            DeviationWindow(params["days"]?.trim()?.toIntOrNull()?.coerceIn(SPEC.min, SPEC.max) ?: SPEC.default)
    }
}
