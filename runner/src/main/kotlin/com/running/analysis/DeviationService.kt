package com.running.analysis

import com.running.explain.AcuteLoadAssessor
import com.running.explain.DeviationContext
import com.running.explain.DeviationDetector
import com.running.explain.DeviationInterval
import com.running.explain.DeviationLoad
import com.running.explain.DeviationReport
import com.running.explain.DeviationRun
import com.running.explain.ExplainConfig
import com.running.explain.RunExplanation
import com.running.explain.SurfaceClass
import com.running.load.ClassRecovery
import com.running.load.ClassResponse
import com.running.load.DailyLoad
import com.running.load.LoadConfig
import com.running.load.LoadSession
import com.running.load.LoadWindows
import com.running.load.MorningAfter
import com.running.load.MorningAfterAnalysis
import com.running.load.RecoverySeries
import com.running.load.ResponseAnalyzer
import com.running.load.Rolling
import com.running.load.toSessionClass
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.performance.Stats
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import com.running.weather.WeatherText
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
    private val terrain: TerrainSettings? = null,
) {
    /** The explanation of one training against the owner's own earlier runs. Null when the run does not exist. */
    fun explain(id: Long): RunExplanation? {
        val analyses = performanceService.allAnalyses()
        val target = analyses.firstOrNull { it.id == id } ?: return null
        val activities = activityRepository.findAll().associateBy { it.id }
        val runs = analyses.map { deviationRun(it, activities[it.id]) }
        val run = runs.first { it.activityId == id }
        val snapshot = loadService.snapshot()
        val contexts = contexts(runs, activities, snapshot)
        return DeviationDetector.explain(run, runs, contexts[run.activityId] ?: DeviationContext(), config)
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
        val contexts = contexts(runs, activities, snapshot)
        return DeviationDetector.report(runs, contexts, today, days, config)
    }

    /**
     * The ids of the trainings the app found deviating, for the ring on a chart point (improvement plan 3.3).
     * One report for the whole history, so a chart page does not ask for one explanation per point.
     */
    fun deviatingIds(days: Int = HISTORY_DAYS): Set<Long> =
        report(days).runs.filter { it.explained }.map { it.activityId }.toSet()

    private fun deviationRun(r: RunAnalysis, activity: Activity?): DeviationRun = DeviationRun(
        // Only a switched-on, acknowledged terrain setting and a HIGH-quality elevation assessment may confirm a
        // terrain cause; the ordinary GAP values stay available for the existing pace/EF calculations and displays.
        terrainConfirmable = terrain?.enabled() == true && r.elevation?.gapCompatible == true,
        activityId = r.id,
        date = r.date,
        name = r.name,
        sessionType = r.sessionType,
        surface = SurfaceClass.of(r.surface, r.isTrainer),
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
        windSpeedKmh = r.windEffect?.windSpeedKmh,
        windFromDeg = r.windEffect?.windFromDeg,
        windHeadwindKmh = r.windEffect?.headwindKmh,
        windPaceEffectSecondsPerKm = r.windEffect?.paceEffectSecondsPerKm,
        windConfidence = r.windEffect?.confidence,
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
                repWindNote = WeatherText.repWindSummary(s.repWind),
                repWindVaries = s.repWind?.variesAcrossReps == true,
            )
        },
        eligible = true,
    )

    /**
     * One context per run. The load sessions and recovery history are shared inputs; the recovery mornings are assigned
     * to the training they belong to (the latest relevant training in the window, otherwise the latest training), so a
     * deviating morning is never counted twice and a multi-day reaction stays attached to the right training.
     */
    private fun contexts(
        runs: List<DeviationRun>,
        activities: Map<Long, Activity>,
        snapshot: LoadSnapshot,
    ): Map<Long, DeviationContext> {
        val loads = buildLoads(snapshot.sessions, snapshot.hardIds, runs, activities)
        val (history, times) = recoveryHistory(snapshot)
        val recovery = recoveryByRun(runs, snapshot, loads)
        val daily = DailyLoad.trimpMap(snapshot.days)
        return runs.associate { run ->
            val date = run.date
            // The short window is a load total, so every day must be known; the baseline ends where the short window
            // starts. Sharing a day would let a heavy week raise its own reference and hide the excess it explains.
            val acute = Rolling.completeWindow(daily, date.minusDays(1), 7)
            val chronic = Rolling.baselineBefore(daily, date.minusDays(1), 7, 28)
            val hard = snapshot.sessions
                .filter {
                    it.id in snapshot.hardIds && it.date.isBefore(date) &&
                        !it.date.isBefore(date.minusDays(LOOKBACK_DAYS.toLong()))
                }
                .maxByOrNull { it.date }
            val before = MorningAfterAnalysis.after(snapshot.series, date.minusDays(1), snapshot.today)
            run.activityId to DeviationContext(
                hardDaysBefore = hard?.let { ChronoUnit.DAYS.between(it.date, date).toInt() },
                hardName = hard?.name?.takeIf { it.isNotBlank() },
                acuteWeeklyLoad = acute.sum,
                usualWeeklyLoad = chronic.perWeek,
                loadKnown = loads.isNotEmpty(),
                recoveryKnown = snapshot.series.hasAnyData(),
                morningBefore = before.takeIf { it.hasData },
                recoveryAfter = recovery[run.activityId].orEmpty(),
                acuteLoad = loads,
                recoveryHistory = history,
                recoveryTimes = times,
            )
        }
    }

    /** Reuses the existing LoadSession/TRIMP/HardSessions output; runs missing from the load (no HR reference) stay known. */
    private fun buildLoads(
        sessions: List<LoadSession>,
        hardIds: Set<Long>,
        runs: List<DeviationRun>,
        activities: Map<Long, Activity>,
    ): List<DeviationLoad> {
        val byId = sessions.associateBy { it.id }
        val fromLoad = sessions.map { s ->
            val activity = activities[s.id]
            DeviationLoad(
                activityId = s.id,
                date = s.date,
                name = s.name,
                cls = s.cls,
                isRun = s.isRun,
                movingSeconds = s.movingSeconds,
                distanceMeters = s.distanceMeters,
                startedAt = activity?.let { ActivityTime.local(it).toLocalDateTime() },
                sport = s.sport,
                avgHr = activity?.averageHeartrate?.toDouble(),
                trimp = s.trimp,
                hard = s.id in hardIds,
            )
        }
        val missingRuns = runs.filter { it.eligible && it.activityId !in byId }.map { r ->
            val cls = r.sessionType.toSessionClass()
            val activity = activities[r.activityId]
            DeviationLoad(
                activityId = r.activityId,
                date = r.date,
                name = r.name,
                cls = cls,
                isRun = true,
                movingSeconds = r.movingSeconds,
                distanceMeters = r.distanceMeters,
                startedAt = activity?.let { ActivityTime.local(it).toLocalDateTime() },
                sport = "Run",
                avgHr = r.avgHr,
                trimp = null,
                hard = cls.hardByClass,
            )
        }
        return fromLoad + missingRuns
    }

    /**
     * Assigns every recovery morning with data to the training that happened before it: the latest *relevant*
     * training in the load window when there is one, otherwise the latest training. This makes a multi-morning
     * recovery reaction attach to the heavy session that plausibly caused it and avoids duplicate deviations.
     */
    private fun recoveryByRun(
        runs: List<DeviationRun>,
        snapshot: LoadSnapshot,
        loads: List<DeviationLoad>,
    ): Map<Long, List<MorningAfter>> {
        val series = snapshot.series
        if (!series.hasAnyData()) return emptyMap()
        val today = snapshot.today
        val byMorning = sortedMapOf<LocalDate, MutableList<DeviationRun>>()
        for (run in runs.filter { it.eligible }) {
            for (offset in 1..config.recoveryMornings) {
                val morning = run.date.plusDays(offset.toLong())
                if (morning.isAfter(today)) continue
                byMorning.getOrPut(morning) { mutableListOf() } += run
            }
        }
        val out = HashMap<Long, MutableList<MorningAfter>>()
        for ((morningDate, candidates) in byMorning) {
            val probe = MorningAfterAnalysis.after(series, morningDate.minusDays(1), today)
            if (!probe.hasData) continue
            val baseline = AcuteLoadAssessor.baseline(loads, morningDate, config)
            val links = AcuteLoadAssessor.links(loads, probe, baseline, config)
            val candidateIds = candidates.map { it.activityId }.toSet()
            val latestRelevant = links
                .filter { it.load.activityId in candidateIds }
                .mapNotNull { link -> candidates.firstOrNull { it.activityId == link.load.activityId } }
                .maxWithOrNull(compareBy<DeviationRun> { it.date }.thenBy { it.activityId })
            val anchor = latestRelevant
                ?: candidates.maxWithOrNull(compareBy<DeviationRun> { it.date }.thenBy { it.activityId })
                ?: continue
            val offset = ChronoUnit.DAYS.between(anchor.date, morningDate).toInt()
            if (offset !in 1..config.recoveryMornings) continue
            val after = MorningAfterAnalysis.after(series, anchor.date, today, offset)
            if (after.hasData) out.getOrPut(anchor.activityId) { mutableListOf() } += after
        }
        return out
    }

    /**
     * Uses the existing ResponseAnalyzer over all stored history (not the 180-day performance baseline) so the
     * personal-history part of the explanation is the same calculation as Reactie op training.
     */
    private fun recoveryHistory(snapshot: LoadSnapshot): Pair<List<ClassResponse>, List<ClassRecovery>> {
        if (snapshot.sessions.isEmpty() || !snapshot.series.hasAnyData()) {
            return emptyList<ClassResponse>() to emptyList()
        }
        val status = snapshot.days.associate { it.date to it.status }
        val analyzer = ResponseAnalyzer(snapshot.series, snapshot.sessions, LoadConfig.DEFAULT, LoadWindows.DEFAULT, status)
        return analyzer.byClass() to analyzer.recoveryTimes()
    }

    private fun RecoverySeries.hasAnyData(): Boolean =
        hrv.isNotEmpty() || restingHr.isNotEmpty() || sleepMinutes.isNotEmpty() || bodyBatteryWake.isNotEmpty()

    companion object {
        /** How far back a hard training can still play a role in the performance explanation. */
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
