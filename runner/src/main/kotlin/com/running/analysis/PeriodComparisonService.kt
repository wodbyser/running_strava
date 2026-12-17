package com.running.analysis

import com.running.garmin.spi.GarminRepository
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.performance.ComparisonMetric
import com.running.strava.analysis.performance.MetricObservation
import com.running.strava.analysis.performance.TerrainComparison
import com.running.strava.analysis.ActivityTime
import java.time.ZonedDateTime
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.EfficiencyFactor
import com.running.strava.analysis.EfficiencyFactor.Sample
import com.running.strava.analysis.Format
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.RUN_TYPES
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.domain.Activity
import com.running.strava.domain.Lap
import com.running.strava.domain.LapClassifier
import com.running.strava.domain.SessionClassifier
import com.running.strava.domain.SessionType
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/**
 * Compares two training periods on "Efficiency Factor" (EF = speed / heart rate, metres per heartbeat), for
 * easy runs and for interval reps separately.
 *
 * EF is a trend PROXY (TrainingPeaks), sensitive to terrain, heat, fatigue and HR-strap quality. Therefore:
 * - EF is pooled as total distance / total heartbeats over items that have BOTH speed and HR;
 * - "easy" = sessions where the app detected no structure (not races, tempo, strides or intervals), road runs
 *   only (no trail, no treadmill);
 * - interval EF uses only reps of >= 30 s from sessions typed INTERVAL;
 * - the verdict needs a minimum number of sessions and a difference larger than the spread between sessions.
 */
@Service
class PeriodComparisonService(
    private val activityRepository: ActivityRepository,
    private val garminRepository: GarminRepository? = null,
    private val overrides: PhysiologyOverrides? = null,
    private val terrain: TerrainSettings? = null,
    elevation: ElevationAssessments? = null,
    private val terrainService: TerrainService? = null,
) {
    private val elevation: ElevationAssessments? = elevation ?: terrain?.let { ElevationAssessments(activityRepository, it) }

    private fun terrainOf(a: Activity): Terrain = terrainService?.terrainOf(a) ?: TerrainClassifier.resolve(a).terrain

    data class PeriodStats(
        val label: String,
        val from: LocalDate?,
        val till: LocalDate?,
        val activityCount: Int,
        val totalDistanceKm: Double,
        val totalTimeHours: Double,
        /** Easy/steady road runs WITH heart rate (the EF population). */
        val easyRunCount: Int,
        val easyRunsWithoutHr: Int,
        val excludedRaces: Int,
        val excludedTempo: Int,
        val excludedStrides: Int,
        val excludedTrailOrTreadmill: Int,
        /** Steady road runs with average HR >= 85 % of estimated max HR (e.g. a race not tagged on Strava). */
        val excludedHardEfforts: Int,
        val easyAvgPace: String,
        /** The same average pace in seconds per km, for charts and tables. */
        val easyPaceSeconds: Double?,
        val easyAvgHr: Double?,
        val easyEf: Double?,
        val easyEfSd: Double?,
        /** Interval sessions with HR on the reps. */
        val intervalSessionCount: Int,
        val intervalRepCount: Int,
        val intervalAvgRepSeconds: Double?,
        val intervalAvgPace: String,
        /** The same average rep pace in seconds per km, for charts and tables. */
        val intervalPaceSeconds: Double?,
        val intervalAvgHr: Double?,
        val intervalEf: Double?,
        val intervalEfSd: Double?,
    ) {
        val easyEfText get() = EfficiencyFactor.format(easyEf)
        val intervalEfText get() = EfficiencyFactor.format(intervalEf)
        val easyAvgHrText get() = Format.hr(easyAvgHr)
        val intervalAvgHrText get() = Format.hr(intervalAvgHr)
    }

    data class MonthlyPoint(
        val month: String,
        val easyEf: Double?,
        val intervalEf: Double?,
        val easyRunCount: Int,
        val intervalRepCount: Int,
        val intervalSessionCount: Int,
        /** The trainings behind the easy / interval points, so a chart click can open exactly those. */
        val easyRunIds: List<Long> = emptyList(),
        val intervalSessionIds: List<Long> = emptyList(),
    )

    data class ComparisonResult(
        val periodA: PeriodStats,
        val periodB: PeriodStats,
        val easyEfChangePct: Double?,
        val intervalEfChangePct: Double?,
        val easyVerdict: EfVerdict.Result,
        val intervalVerdict: EfVerdict.Result,
        val verdict: String,
        val monthlyTrend: List<MonthlyPoint>,
        /** The easy runs and interval reps behind the numbers of period A, with their day, for a chart per week. */
        val easySamplesA: List<EfficiencyFactor.DatedSample> = emptyList(),
        val intervalSamplesA: List<EfficiencyFactor.DatedSample> = emptyList(),
        /** The same for period B. */
        val easySamplesB: List<EfficiencyFactor.DatedSample> = emptyList(),
        val intervalSamplesB: List<EfficiencyFactor.DatedSample> = emptyList(),
        /** Metric of the easy-run verdict, chosen once for both periods (interval EF is always the ordinary EF of the reps). */
        val easySelection: TerrainComparison.Selection = TerrainComparison.select(emptyList(), false),
        val terrainNote: String = TerrainComparison.describe(easySelection, "rustige lopen"),
    )

    /** Per-period classification result, kept internal so the verdict can use per-session values. */
    private data class Classified(
        val stats: PeriodStats,
        val easyPerRunEf: List<Double>,
        val intervalPerSessionEf: List<Double>,
        val easyRunIds: List<Long> = emptyList(),
        val intervalSessionIds: List<Long> = emptyList(),
        val easySamples: List<EfficiencyFactor.DatedSample> = emptyList(),
        val intervalSamples: List<EfficiencyFactor.DatedSample> = emptyList(),
        /** Ordinary EF, GAP-EF and elevation quality of each easy run; GAP only filled while terrain-aware is on. */
        val easyObservations: List<MetricObservation> = emptyList(),
        /** GAP sample per easy run: the same summary distance, time and HR as the ordinary sample, only scaled by the terrain factor from the stream. */
        val easyGapSamples: List<Sample?> = emptyList(),
    )

    fun compare(rangeA: DateRange, rangeB: DateRange, labelA: String = "Periode A", labelB: String = "Periode B"): ComparisonResult {
        val allRuns = activityRepository.findAll().filter { it.type in RUN_TYPES }
        val lapsByActivity = activityRepository.findLapsForActivities(allRuns.map { it.id })

        val maxHr = estimateMaxHr(allRuns)
        val a = classify(allRuns.filter { rangeA.contains(it) }, lapsByActivity, rangeA, labelA, maxHr, terrain?.enabled() == true)
        val b = classify(allRuns.filter { rangeB.contains(it) }, lapsByActivity, rangeB, labelB, maxHr, terrain?.enabled() == true)

        val terrainOn = terrain?.enabled() == true
        val selection = TerrainComparison.select(a.easyObservations + b.easyObservations, terrainOn)
        val gap = selection.metric == ComparisonMetric.GAP_EF
        fun gapEf(c: Classified) = c.easyGapSamples.filterNotNull().let { EfficiencyFactor.pooled(it) }
        fun gapPerRun(c: Classified) = c.easyObservations.mapNotNull { it.gapEf }
        val easyA = if (gap) gapEf(a) else a.stats.easyEf
        val easyB = if (gap) gapEf(b) else b.stats.easyEf
        val easy = EfVerdict.evaluate(
            easyA, easyB, if (gap) gapPerRun(a) else a.easyPerRunEf, if (gap) gapPerRun(b) else b.easyPerRunEf, EfVerdict.MIN_EASY_RUNS,
        )
        val statsA = if (gap) a.stats.copy(easyEf = easyA, easyEfSd = EfVerdict.sd(gapPerRun(a))) else a.stats
        val statsB = if (gap) b.stats.copy(easyEf = easyB, easyEfSd = EfVerdict.sd(gapPerRun(b))) else b.stats
        val interval = EfVerdict.evaluate(a.stats.intervalEf, b.stats.intervalEf, a.intervalPerSessionEf, b.intervalPerSessionEf, EfVerdict.MIN_INTERVAL_SESSIONS)

        return ComparisonResult(
            periodA = statsA,
            periodB = statsB,
            easyEfChangePct = easy.changePct,
            intervalEfChangePct = interval.changePct,
            easyVerdict = easy,
            intervalVerdict = interval,
            verdict = buildVerdict(easy, interval, a.stats, b.stats) +
                if (terrainOn) " " + TerrainComparison.describe(selection, "rustige lopen") + " Intervallen blijven op gewone EF." else "",
            monthlyTrend = buildMonthlyTrend(allRuns, lapsByActivity, maxHr),
            easySamplesA = a.easySamples,
            intervalSamplesA = a.intervalSamples,
            easySamplesB = b.easySamples,
            intervalSamplesB = b.intervalSamples,
            easySelection = selection,
            terrainNote = TerrainComparison.describe(selection, "rustige lopen"),
        )
    }

    fun buildMonthlyTrend(runs: List<Activity>): List<MonthlyPoint> =
        // Max HR from ALL stored runs (not just the filtered ones), so it matches the coach page.
        buildMonthlyTrend(
            runs, activityRepository.findLapsForActivities(runs.map { it.id }),
            estimateMaxHr(activityRepository.findAll().filter { it.type in RUN_TYPES }),
        )

    /**
     * Max HR through the one policy ([HrZones.resolveMaxHr]): Garmin's setting when it exists, the p95 estimate
     * otherwise. Used only to keep hard efforts out of the "easy" EF population.
     */
    private fun estimateMaxHr(runs: List<Activity>): Int? =
        HrZones.resolveMaxHr(runs, garminRepository?.findHeartRateZones().orEmpty(), ZonedDateTime.now(), overrides?.maxHr())?.maxHr

    private fun buildMonthlyTrend(runs: List<Activity>, lapsByActivity: Map<Long, List<Lap>>, maxHr: Int?): List<MonthlyPoint> =
        runs.groupBy { YearMonth.from(ActivityTime.localDate(it)) }.toSortedMap().map { (month, monthRuns) ->
            val c = classify(monthRuns, lapsByActivity, DateRange.ALL, month.toString(), maxHr, false)
            MonthlyPoint(
                month = month.toString(),
                easyEf = c.stats.easyEf,
                intervalEf = c.stats.intervalEf,
                easyRunCount = c.stats.easyRunCount,
                intervalRepCount = c.stats.intervalRepCount,
                intervalSessionCount = c.stats.intervalSessionCount,
                easyRunIds = c.easyRunIds,
                intervalSessionIds = c.intervalSessionIds,
            )
        }

    private fun classify(runs: List<Activity>, lapsByActivity: Map<Long, List<Lap>>, range: DateRange, label: String, maxHr: Int?, withTerrain: Boolean): Classified {
        val baseline = PersonalBaselines.of(activityRepository, garminRepository, overrides)
        val types = runs.associateWith { SessionClassifier.classify(lapsByActivity[it.id].orEmpty(), it.workoutType, TerrainClass.elevationPerKm(it), it, baseline) }

        val steady = runs.filter { types[it] == SessionType.STEADY }
        // Only runs classified as ROAD form the road easy-run cohort; trail, mixed and unknown never slip into it.
        val roadSteady = steady.filter { terrainOf(it) == Terrain.ROAD && !it.isTrainer }
        // A steady run at race-like HR (e.g. a race not tagged as race on Strava) is not an easy run.
        val hardEfforts = roadSteady.filter { HrZones.isHardEffort(it.averageHeartrate, maxHr) }
        val easyWithHr = roadSteady.filter { it !in hardEfforts && (it.averageHeartrate ?: 0f) > 0f && it.movingTime > 0 && it.distance > 0 }
        val easyDated = easyWithHr.map {
            EfficiencyFactor.DatedSample(
                ActivityTime.localDate(it),
                Sample(it.distance.toDouble(), it.movingTime.toDouble(), it.averageHeartrate!!.toDouble()),
            )
        }
        val easySamples = easyDated.map { it.sample }
        val gapSamples = ArrayList<Sample?>()
        val observations = easyWithHr.mapIndexed { i, run ->
            val ordinary = EfficiencyFactor.pooled(listOf(easySamples[i]))
            val entry = if (withTerrain) elevation?.of(run) else null
            if (entry == null) {
                gapSamples += null
                return@mapIndexed MetricObservation(ordinary, null, null, Terrain.ROAD)
            }
            val gapSample = entry.gapDistanceFactor?.let { Sample(run.distance.toDouble() * it, run.movingTime.toDouble(), run.averageHeartrate!!.toDouble()) }
            gapSamples += gapSample
            MetricObservation(ordinary, gapSample?.let { EfficiencyFactor.pooled(listOf(it)) }, entry.assessment, Terrain.ROAD)
        }
        val easyPerRun = easySamples.mapNotNull { EfficiencyFactor.pooled(listOf(it)) }

        val intervalSessions = runs.filter { types[it] == SessionType.INTERVAL }
        // Contiguous rep laps (auto-lap) count as one rep.
        val repsPerSession = intervalSessions.associateWith { a -> LapClassifier.realReps(lapsByActivity[a.id].orEmpty(), a.workoutType, TerrainClass.elevationPerKm(a), baseline) }
        val repSamplesPerSession = repsPerSession.mapValues { (_, reps) ->
            EfficiencyFactor.usable(reps.map { Sample(it.distance.toDouble(), it.movingTime.toDouble(), it.averageHeartrate?.toDouble()) })
        }.filterValues { it.isNotEmpty() }
        val allRepSamples = repSamplesPerSession.values.flatten()
        val intervalPerSession = repSamplesPerSession.values.mapNotNull { EfficiencyFactor.pooled(it) }
        val easySpeed = EfficiencyFactor.avgSpeed(easySamples)
        val repSpeed = EfficiencyFactor.avgSpeed(allRepSamples)

        val stats = PeriodStats(
            label = label,
            from = range.from,
            till = range.till,
            activityCount = runs.size,
            totalDistanceKm = runs.sumOf { it.distance.toDouble() } / 1000,
            totalTimeHours = runs.sumOf { it.movingTime.toLong() } / 3600.0,
            easyRunCount = easyWithHr.size,
            easyRunsWithoutHr = roadSteady.size - hardEfforts.size - easyWithHr.size,
            excludedRaces = types.values.count { it == SessionType.RACE },
            excludedTempo = types.values.count { it == SessionType.TEMPO },
            excludedStrides = types.values.count { it == SessionType.STRIDES },
            excludedTrailOrTreadmill = steady.size - roadSteady.size,
            excludedHardEfforts = hardEfforts.size,
            easyAvgPace = Format.pace(easySpeed),
            easyPaceSeconds = easySpeed?.let { 1000.0 / it },
            easyAvgHr = EfficiencyFactor.avgHr(easySamples),
            easyEf = EfficiencyFactor.pooled(easySamples),
            easyEfSd = EfVerdict.sd(easyPerRun),
            intervalSessionCount = repSamplesPerSession.size,
            intervalRepCount = allRepSamples.size,
            intervalAvgRepSeconds = if (allRepSamples.isNotEmpty()) allRepSamples.sumOf { it.seconds } / allRepSamples.size else null,
            intervalAvgPace = Format.pace(repSpeed),
            intervalPaceSeconds = repSpeed?.let { 1000.0 / it },
            intervalAvgHr = EfficiencyFactor.avgHr(allRepSamples),
            intervalEf = EfficiencyFactor.pooled(allRepSamples),
            intervalEfSd = EfVerdict.sd(intervalPerSession),
        )
        return Classified(
            stats, easyPerRun, intervalPerSession, easyWithHr.map { it.id }, repSamplesPerSession.keys.map { it.id },
            easyDated,
            repSamplesPerSession.flatMap { (session, reps) ->
                val date = ActivityTime.localDate(session)
                reps.map { EfficiencyFactor.DatedSample(date, it) }
            },
            easyObservations = observations,
            easyGapSamples = gapSamples,
        )
    }

    private fun describe(kind: String, r: EfVerdict.Result, minN: Int): String {
        val pct = r.changePct?.let { Format.percent(it, 1, signed = true) }
        return when (r.status) {
            EfVerdict.Status.INSUFFICIENT_DATA ->
                "$kind: onvoldoende data voor een oordeel (${r.nA} vs ${r.nB} sessies met HR; minimum $minN per periode)" +
                    (pct?.let { ", ruwe verandering $it" } ?: "")
            EfVerdict.Status.STABLE -> "$kind: geen verschil aangetoond ($pct, binnen ±${EfVerdict.THRESHOLD_PCT.toInt()} %; dat is geen bewijs dat er niets veranderde)"
            EfVerdict.Status.BELOW_THRESHOLD -> "$kind: klein verschil onder de drempel ($pct, minder dan ±${EfVerdict.THRESHOLD_PCT.toInt()} %); meetbaar, maar geen verbetering of achteruitgang"
            EfVerdict.Status.UNCERTAIN -> "$kind: indicatie van een verschil ($pct), nog geen bewijs (te weinig sessies of te veel spreiding voor een significante Welch t-test)"
            EfVerdict.Status.IMPROVED -> "$kind: sterk bewijs voor verbetering ($pct)"
            EfVerdict.Status.DECLINED -> "$kind: sterk bewijs voor achteruitgang ($pct)"
        }
    }

    private fun buildVerdict(easy: EfVerdict.Result, interval: EfVerdict.Result, a: PeriodStats, b: PeriodStats): String {
        val parts = mutableListOf(
            describe("Rustige lopen", easy, EfVerdict.MIN_EASY_RUNS),
            describe("Intervallen", interval, EfVerdict.MIN_INTERVAL_SESSIONS),
        )
        val repA = a.intervalAvgRepSeconds
        val repB = b.intervalAvgRepSeconds
        if (repA != null && repB != null && abs(repA - repB) / maxOf(repA, repB) > 0.2) {
            parts += "Let op: de gemiddelde repduur verschilt sterk (${Format.decimal(repA, 0, unit = "s")} vs ${Format.decimal(repB, 0, unit = "s")}); " +
                "interval-EF hangt af van de replengte, dus die vergelijking is weinig betrouwbaar"
        }
        return "Indicatie van de app (EF is gevoelig voor terrein, warmte, vermoeidheid en HR-meting). " + parts.joinToString(". ") + "."
    }
}
