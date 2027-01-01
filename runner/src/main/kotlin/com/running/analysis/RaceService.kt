package com.running.analysis

import com.running.tenant.TenantJobRunner
import com.running.tenant.TenantKey
import com.running.config.GarminProperties
import com.running.garmin.recovery.DeviationBand
import com.running.garmin.recovery.ReadinessKind
import com.running.garmin.recovery.RecoveryReport
import com.running.garmin.spi.GarminRepository
import com.running.load.DailyLoad
import com.running.load.ReadinessType
import com.running.load.SignalKey
import com.running.load.TypeReadiness
import com.running.race.*
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.BestEffortFinder
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.WeeklyVolume
import com.running.strava.analysis.isRun
import com.running.strava.analysis.performance.CriticalSpeed
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.analysis.terrain.TerrainGap
import com.running.strava.domain.Activity
import com.running.strava.domain.SessionClassifier
import com.running.strava.spi.ActivityRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/** One distance: the Riegel prediction, its range, the critical speed time beside it (5 km and shorter) and the anchors behind it. */
data class DistanceForecast(
    val distanceMeters: Double,
    val standard: Boolean,
    val prediction: RacePrediction?,
    val rangeLowSeconds: Double?,
    val rangeHighSeconds: Double?,
    val rangeBasis: RangeBasis,
    /** Own errors behind the range (0 when it is only the anchor spread). */
    val rangeN: Int,
    val criticalSpeedSeconds: Double?,
    /** The model that produced the point estimate (race-v4). */
    val model: RaceModel,
    /** Most recent race in the anchor window, for the freshness line. */
    val lastRaceDate: LocalDate?,
    /** Usable anchors that are races. */
    val raceAnchorCount: Int,
)

data class PlanView(
    val targetSeconds: Double,
    val basis: String,
    val distanceMeters: Double,
    val even: List<Split>,
    val calm: List<Split>,
    val calmMeters: Double,
    val calmPct: Double,
)

data class GoalView(
    val goal: RaceGoal,
    val daysToGo: Long,
    val past: Boolean,
    val forecast: DistanceForecast?,
    val feasibility: Feasibility?,
    val matchedRace: RaceRun?,
)

data class PacingRow(
    val id: Long,
    val date: LocalDate,
    val name: String,
    val distanceMeters: Double,
    val halves: Halves,
    /** Terrain-aware reading of the completed race; null while the setting is off. [TerrainPlan.available] says whether it could be used. */
    val terrain: TerrainPlan? = null,
)

/** What the daily recommendation needs from the race analysis: the next goal and the shared condition verdict. */
data class RaceAdvice(val goal: RaceGoal?, val daysToGo: Long?, val condition: RPart)

data class PacingView(val summary: Pacing.Summary, val rows: List<PacingRow>, val terrainAware: Boolean = false)

data class WeekCheckComponent(val kind: String, val label: String, val value: Double?, val median: Double?, val deviation: Double?, val band: String?)

data class WeekCheckDay(val date: LocalDate, val withData: Int, val deviating: Int, val strong: Int, val names: List<String>)

data class RaceWeekView(
    val goal: RaceGoal,
    val daysToGo: Long,
    val recoveryDate: LocalDate?,
    val components: List<WeekCheckComponent>,
    val days: List<WeekCheckDay>,
    val sleepTargetShortfallMinutes: Double?,
    val loadPct: Double?,
    val signalsActive: Int?,
    val signalNames: List<String>,
    val daysSinceHard: Int?,
)

data class RaceOverview(
    val algorithmVersion: String,
    val today: LocalDate,
    val windows: RaceWindows,
    val runCount: Int,
    val raceCount: Int,
    val maxHr: Int?,
    val anchors: List<RaceAnchor>,
    val forecasts: List<DistanceForecast>,
    /** The recency/exponent choice for today, with the walk-forward comparison behind it (race-v4). */
    val modelChoice: ModelChoice,
    val model: RaceModel,
    val paceViolations: List<Pair<Double, Double>>,
    val outcomes: List<RaceOutcome>,
    val accuracy: AccuracySummary,
    val weekly: List<WeekPrediction>,
    val goals: List<GoalView>,
    val focus: GoalView?,
    val plan: PlanView?,
    val pacing: PacingView,
    val fitness: ReadinessBlock,
    val recovery: TypeReadiness?,
    val specificSeconds: Double?,
    /** Load of the last 7 days against the average week of the 28 days before (improvement plan 2.6). */
    val loadPct: Double?,
    val daysSinceHard: Int?,
    /** How the prediction for the focus goal distance evolved, and whether it really got faster. */
    val evolution: GoalEvolution?,
    val raceWeek: RaceWeekView?,
    val raceWeekHiddenDays: Long?,
    val candidates: List<Candidate>,
    val logged: List<LoggedOutcome>,
    val loggedSummary: LoggedSummary,
)

data class TaperRow(val outcome: RaceOutcome, val taper: TaperResult)

data class RaceHistoryReport(
    val algorithmVersion: String,
    val today: LocalDate,
    val windows: RaceWindows,
    val outcomes: List<RaceOutcome>,
    val accuracy: AccuracySummary,
    val postRaces: List<PostRace>,
    val taper: List<TaperRow>,
    val taperSummary: Taper.Summary,
    val prep: List<PrepRow>,
    val groups: PrepGroups?,
    val pacing: PacingView,
    val logged: List<LoggedOutcome>,
    val loggedSummary: LoggedSummary,
)

/**
 * Loads activities, streams and Garmin rows, runs the pure race analysis and returns the overview. Everything is computed on demand, nothing
 * is stored except the goals. Logs counts and the algorithm version only: no times, heart rates, recovery values, names or goals.
 */
@Service
class RaceService(
    private val activityRepository: ActivityRepository,
    private val garminRepository: GarminRepository,
    private val bestEffortService: BestEffortService,
    private val performanceService: PerformanceService,
    private val loadService: LoadService,
    private val recoveryService: RecoveryService,
    private val goalRepository: RaceGoalRepository,
    private val predictionLog: PredictionLogRepository,
    private val properties: GarminProperties,
    private val clock: Clock,
    private val overrides: PhysiologyOverrides? = null,
    private val terrain: TerrainSettings? = null,
    private val terrainService: TerrainService? = null,
    private val dataRevision: DataRevision? = null,
) {
    init {
        dataRevision?.register { tenant -> evict(tenant) }
    }

    private val log = LoggerFactory.getLogger(javaClass)
    private fun terrainBlocked(a: Activity): Boolean {
        val c = terrainService?.classify(a) ?: TerrainClassifier.resolve(a)
        return TerrainGap.blocksGap(c)
    }
    private val config: RaceConfig get() = properties.race.toConfig()
    private val halvesCache = ConcurrentHashMap<TenantKey<Pair<Long, Long>>, Halves>()

    private data class OverviewKey(val today: LocalDate, val windows: RaceWindows, val focusGoalId: Long?, val revision: Long)
    private val overviewCache = ConcurrentHashMap<TenantKey<OverviewKey>, RaceOverview>()

    /** Forgets everything cached for one tenant (reset, delete, data change). */
    fun evict(tenant: String?) {
        halvesCache.keys.removeIf { it.tenant == tenant }
        overviewCache.keys.removeIf { it.tenant == tenant }
    }

    fun today(): LocalDate = LocalDate.now(clock.withZone(ZONE))

    private class Base(
        val today: LocalDate,
        val activities: List<Activity>,
        val runs: List<RaceRun>,
        val maxHr: Int?,
    )

    /** Only found results are cached: a stream that is not downloaded yet may arrive later. */
    private fun halves(a: Activity): Halves? {
        val key = TenantKey.of(a.id to (dataRevision?.current() ?: 0L))
        return halvesCache[key] ?: activityRepository.findStreams(a.id)?.let { Pacing.halves(it.time, it.distance) }?.also { halvesCache[key] = it }
    }

    /**
     * Pacing of completed races. With terrain-aware analysis on, each race also gets an equal-effort reading from its own
     * recorded elevation, but only when the shared gate found no errors, the slope effect is material and it is no trail;
     * the flat halves stay as they are.
     */
    private fun pacingView(races: List<RaceOutcome>, cfg: RaceConfig): PacingView {
        val on = terrain?.enabled() == true
        val rows = races.map { o ->
            val plan = if (on) {
                val blocked = activityRepository.findById(o.race.id)?.let(::terrainBlocked) == true
                TerrainPacing.plan(o.race.distanceMeters, o.race.movingSeconds.toDouble(), activityRepository.findStreams(o.race.id), terrain?.ignored(o.race.id) == true, blocked)
            } else null
            PacingRow(o.race.id, o.race.date, o.race.name, o.race.distanceMeters, o.race.halves!!, plan)
        }.sortedByDescending { it.date }
        return PacingView(Pacing.summary(races.map { it.race.halves!! }, cfg), rows, on)
    }

    private fun base(): Base {
        val today = today()
        val acts = activityRepository.findAll().filter { it.isRun() && !it.isFlagged && !it.isManual }.sortedBy { it.startDate }
        val laps = activityRepository.findLapsForActivities(acts.map { it.id })
        val maxHr = HrZones.resolveMaxHr(acts, garminRepository.findHeartRateZones(), java.time.ZonedDateTime.now(clock), overrides?.maxHr())?.maxHr
        val baseline = PersonalBaselines.of(activityRepository, garminRepository, overrides)
        val runs = acts.map { a ->
            val elev = TerrainClass.elevationPerKm(a)
            RaceRun(
                id = a.id, date = ActivityTime.localDate(a), startEpochSeconds = a.startDate.toEpochSecond(), name = a.name,
                distanceMeters = a.distance.toDouble(), movingSeconds = a.movingTime, elapsedSeconds = a.elapsedTime,
                avgHr = a.averageHeartrate?.toDouble(), workoutType = a.workoutType, isTrainer = a.isTrainer, elevationPerKm = elev,
                sessionType = SessionClassifier.classify(laps[a.id].orEmpty(), a.workoutType, elev, a, baseline),
                efforts = if (a.isTrainer) emptyMap() else BestEffortFinder.STANDARD_DISTANCES.mapNotNull { (_, m) -> bestEffortService.effort(a, m)?.let { m to it.seconds } }.toMap(),
                halves = if (a.workoutType == Races.RACE) halves(a) else null,
            )
        }
        return Base(today, acts, runs, maxHr)
    }

    private fun garminLtHr(): Int? =
        overrides?.lactateThresholdHr()
            ?: garminRepository.findHeartRateZones().firstOrNull { it.sport.equals("RUNNING", true) && it.lactateThresholdHr != null }?.lactateThresholdHr

    fun goals(): List<RaceGoal> = goalRepository.findAll()

    /**
     * The light version of the race analysis for the daily recommendation: the next goal and the condition verdict, and
     * nothing that needs the full forecast. Uses the same [RaceReadiness.condition] rule as the race page.
     */
    fun advice(performance: PerformanceReport? = null): RaceAdvice {
        val today = today()
        val goal = goalRepository.findAll().filter { !it.date.isBefore(today) }.minByOrNull { it.date }
        val fit = (performance ?: performanceService.report()).fitness
        return RaceAdvice(
            goal,
            goal?.let { ChronoUnit.DAYS.between(today, it.date) },
            RaceReadiness.condition(fit.favourable, fit.unfavourable, fit.indicators.size - fit.insufficient),
        )
    }

    // ------------------------------------------------------------------ overview

    fun overview(w: RaceWindows = RaceWindows.DEFAULT, focusGoalId: Long? = null): RaceOverview {
        val revision = dataRevision ?: return computeOverview(w, focusGoalId)
        val key = TenantKey.of(OverviewKey(today(), w, focusGoalId, revision.current()))
        overviewCache[key]?.let { return it }
        return computeOverview(w, focusGoalId).also { overviewCache[key] = it }
    }

    private fun computeOverview(w: RaceWindows, focusGoalId: Long?): RaceOverview {
        val started = System.nanoTime()
        val b = base()
        val cfg = config
        val today = b.today
        val perf = performanceService.report()
        val snapshot = loadService.snapshot(perf = perf)
        val goals = goalRepository.findAll()

        val outcomes = Accuracy.outcomes(b.runs, w.anchorDays, b.maxHr, cfg)
        val accuracy = Accuracy.summary(outcomes, cfg)
        val anchors = Anchors.collect(b.runs, today.plusDays(1), w.anchorDays, b.maxHr)
        val choice = RaceModelFitter.choose(b.runs, today.plusDays(1), w.anchorDays, b.maxHr, cfg)
        val model = choice.model

        // A goal picked on the preparation page wins, also when it is already past (to compare it with the race).
        val focusGoal = focusGoalId?.let { id -> goals.firstOrNull { it.id == id } }
            ?: goals.filter { !it.date.isBefore(today) }.minByOrNull { it.date }
        val distances = distances(goals, today, focusGoal?.distanceMeters)
        val forecasts = distances.map { forecast(it, anchors, outcomes, perf.cs.usableOutcome, model, cfg) }
        if (w == RaceWindows.DEFAULT) record(today, forecasts)
        val violations = Prediction.paceViolations(forecasts.mapNotNull { it.prediction }.filter { it.targetMeters in Prediction.STANDARD })

        val horizonWeeks = maxOf(w.chartWeeks, 52, (w.progressDays + 6) / 7)
        val firstMonday = WeeklyVolume.weekStart(today).minusWeeks(horizonWeeks.toLong())
        val weekly = Prediction.weekly(b.runs, firstMonday, WeeklyVolume.weekStart(today), distances, w.anchorDays, b.maxHr, cfg)
        val logged = logged(b, cfg)

        val goalViews = goals.map { g ->
            val past = g.date.isBefore(today)
            val f = if (past) null else forecasts.firstOrNull { it.distanceMeters == g.distanceMeters }
                ?: forecast(g.distanceMeters, anchors, outcomes, perf.cs.usableOutcome, model, cfg)
            val daysToGo = ChronoUnit.DAYS.between(today, g.date)
            val target = g.targetSeconds
            val feas = if (f?.prediction != null && target != null && f.rangeLowSeconds != null && f.rangeHighSeconds != null) {
                GoalFeasibility.evaluate(
                    target.toDouble(), g.distanceMeters, f.prediction.rawSeconds, f.rangeLowSeconds, f.rangeHighSeconds, daysToGo,
                    weekly.map { it.seconds[g.distanceMeters] }, cfg,
                )
            } else null
            GoalView(g, daysToGo, past, f, feas, Races.match(g, b.runs, cfg))
        }
        val focus = goalViews.firstOrNull { it.goal.id == focusGoal?.id }

        val plan = focus?.let { f ->
            val target = f.goal.targetSeconds?.toDouble() ?: f.forecast?.prediction?.seconds
            if (target == null) null else PlanView(
                target, if (f.goal.targetSeconds != null) "je doeltijd" else "het midden van je voorspelling", f.goal.distanceMeters,
                PacePlan.even(target, f.goal.distanceMeters), PacePlan.calmStart(target, f.goal.distanceMeters, cfg.calmStartPct),
                PacePlan.calmMeters(f.goal.distanceMeters), cfg.calmStartPct,
            )
        }

        val racesWithHalves = outcomes.filter { !it.trail && it.race.halves != null }
        val pacing = pacingView(racesWithHalves, cfg)

        // fitness block (#50)
        val refDistance = focus?.goal?.distanceMeters ?: 5000.0
        val now = Prediction.predict(refDistance, anchors, model)?.rawSeconds
        val beforeDate = today.minusWeeks(w.trendWeeks.toLong())
        val beforeModel = RaceModelFitter.choose(b.runs, beforeDate, w.anchorDays, b.maxHr, cfg).model
        val before = Prediction.predict(refDistance, Anchors.collect(b.runs, beforeDate, w.anchorDays, b.maxHr), beforeModel)?.rawSeconds
        val goalSpeed = focus?.goal?.targetSeconds?.let { focus.goal.distanceMeters / it }
        val specificSeconds = goalSpeed?.let { specific(b, today, w.specificWeeks, it, cfg) }
        val longest = b.runs.filter { !it.date.isBefore(today.minusWeeks(w.specificWeeks.toLong())) && !it.date.isAfter(today) }.maxOfOrNull { it.distanceMeters }
        val lastAnchor = anchors.filter { (refDistance / it.distanceMeters) in 0.4..2.5 }.maxOfOrNull { it.date }
        val fit = perf.fitness
        val fitness = RaceReadiness.fitness(
            FitnessInput(
                now, before, w.trendWeeks, fit.favourable, fit.unfavourable, fit.indicators.size - fit.insufficient, specificSeconds, w.specificWeeks,
                focus?.goal?.distanceMeters, longest, lastAnchor?.let { ChronoUnit.DAYS.between(it, today).toInt() },
            ),
            cfg, hasGoal = focus?.goal?.targetSeconds != null,
        )
        val recovery = snapshot.overview.readiness?.types?.firstOrNull { it.type == ReadinessType.RACE }

        val raceWeek = focus?.let { raceWeek(it, w, snapshot) }
        val hiddenDays = if (focus != null && raceWeek == null) focus.daysToGo else null
        val evolution = focus?.let {
            RaceProgress.build(it.goal, logged.rows, weekly, today, today.minusDays(w.progressDays.toLong()), cfg)
        }
        val daily = DailyLoad.trimpMap(snapshot.days.filter { it.date != today })

        val overview = RaceOverview(
            RaceAlgorithm.VERSION, today, w, b.runs.size, outcomes.size, b.maxHr, anchors, forecasts, choice, model, violations, outcomes, accuracy, weekly,
            goalViews, focus, plan, pacing, fitness, recovery, specificSeconds, RaceWeek.loadPct(daily, today),
            snapshot.overview.readiness?.daysSinceHard, evolution, raceWeek, hiddenDays, Candidates.find(b.runs),
            logged.outcomes, logged.summary,
        )
        log.info(
            "Race overview {}: runs={} races={} anchors={} goals={} predictions={} ms={}", RaceAlgorithm.VERSION, b.runs.size, outcomes.size,
            anchors.size, goals.size, forecasts.count { it.prediction != null }, (System.nanoTime() - started) / 1_000_000,
        )
        return overview
    }

    // ------------------------------------------------------------------ forecasts and the prediction log

    private fun distances(goals: List<RaceGoal>, today: LocalDate, focusMeters: Double? = null): List<Double> =
        (Prediction.STANDARD + goals.filter { !it.date.isBefore(today) }.map { it.distanceMeters } + listOfNotNull(focusMeters)).distinct().sorted()

    private fun forecast(
        distance: Double,
        anchors: List<RaceAnchor>,
        outcomes: List<RaceOutcome>,
        cs: CriticalSpeed.Outcome?,
        model: RaceModel,
        cfg: RaceConfig,
    ): DistanceForecast {
        val p = Prediction.predict(distance, anchors, model)
        val range = p?.let { Accuracy.distanceRange(distance, it.rawSeconds, outcomes, anchors, cfg, model) }
        val lastRace = anchors.filter { it.kind == AnchorKind.RACE }.maxOfOrNull { it.date }
        return DistanceForecast(
            distance, distance in Prediction.STANDARD, p,
            range?.lowSeconds ?: p?.lowSeconds,
            range?.highSeconds ?: p?.highSeconds,
            range?.basis ?: RangeBasis.ANCHOR_SPREAD, range?.n ?: 0,
            Prediction.criticalSpeedSeconds(distance, cs), model, lastRace, p?.raceAnchorCount ?: 0,
        )
    }

    /** Freezes today's predictions (default periods only). A storage problem never breaks the page. */
    private fun record(today: LocalDate, forecasts: List<DistanceForecast>) {
        val rows = PredictionLog.entries(today, forecasts.mapNotNull { f -> f.prediction?.let { Triple(it, f.rangeLowSeconds, f.rangeHighSeconds) } })
        if (rows.isEmpty()) return
        try {
            predictionLog.record(rows)
        } catch (e: Exception) {
            log.warn("Race prediction log not written: {}", e.javaClass.simpleName)
        }
    }

    private data class LoggedData(val outcomes: List<LoggedOutcome>, val summary: LoggedSummary, val rows: List<LoggedPrediction>)

    private fun logged(b: Base, cfg: RaceConfig): LoggedData {
        val rows = try { predictionLog.findAll() } catch (e: Exception) { log.warn("Race prediction log not read: {}", e.javaClass.simpleName); emptyList() }
        val outcomes = PredictionLog.outcomes(b.runs, rows, cfg)
        return LoggedData(outcomes, PredictionLog.summary(outcomes, rows), rows)
    }

    /** Daily freeze, also when nobody opens the page. Same numbers as `/race` with the default periods. Returns the number of rows written. */
    @Scheduled(cron = "\${garmin.race.log-cron:0 0 7 * * *}")
    fun recordTodayScheduled() {
        val jobs = tenantJobs
        if (jobs == null) recordToday() else jobs.runAll("race-log") { recordToday() }
    }

    /** Set only when multi-user is on: jobs then run once per tenant, owner first. */
    @Autowired(required = false)
    var tenantJobs: TenantJobRunner? = null

    fun recordToday(): Int {
        val b = base()
        val cfg = config
        val w = RaceWindows.DEFAULT
        val outcomes = Accuracy.outcomes(b.runs, w.anchorDays, b.maxHr, cfg)
        val anchors = Anchors.collect(b.runs, b.today.plusDays(1), w.anchorDays, b.maxHr)
        val model = RaceModelFitter.choose(b.runs, b.today.plusDays(1), w.anchorDays, b.maxHr, cfg).model
        val forecasts = distances(goalRepository.findAll(), b.today).map { forecast(it, anchors, outcomes, null, model, cfg) }
        record(b.today, forecasts)
        val n = forecasts.count { it.prediction != null }
        log.info("Race prediction log {}: distances={}", RaceAlgorithm.VERSION, n)
        return n
    }

    private fun specific(b: Base, today: LocalDate, weeks: Int, goalSpeedMs: Double, cfg: RaceConfig): Double {
        val from = today.minusWeeks(weeks.toLong())
        return b.activities.filter { ActivityTime.localDate(it).let { d -> !d.isBefore(from) && !d.isAfter(today) } && !it.isTrainer }.sumOf { a ->
            activityRepository.findStreams(a.id)?.let { Specificity.secondsAtOrFaster(it.time, it.distance, goalSpeedMs, cfg.paceTolerancePct) } ?: 0.0
        }
    }

    private fun dutch(k: ReadinessKind) = when (k) {
        ReadinessKind.HRV -> "HRV"
        ReadinessKind.RESTING_HR -> "rusthartslag"
        ReadinessKind.SLEEP -> "slaap"
        ReadinessKind.BODY_BATTERY -> "Body Battery"
    }

    private fun raceWeek(focus: GoalView, w: RaceWindows, snapshot: LoadSnapshot): RaceWeekView? {
        val today = snapshot.today
        if (!RaceWeek.visible(focus.goal.date, today, w.weekCheckDays)) return null
        val (recDate, _) = recoveryService.defaultDate()
        val report: RecoveryReport? = runCatching { recoveryService.report(recDate) }.getOrNull()
        val components = report?.readiness?.components.orEmpty().map {
            WeekCheckComponent(it.kind.name, dutch(it.kind), it.value, it.median, it.deviation, it.band?.name)
        }
        val from = focus.goal.date.minusDays(w.weekCheckDays.toLong())
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.mapNotNull { d ->
            val r = runCatching { recoveryService.report(d) }.getOrNull() ?: return@mapNotNull null
            val s = r.readiness.summary
            WeekCheckDay(d, s.componentsWithData, s.deviating.size, s.deviating.count { it.band == DeviationBand.STRONG }, s.deviating.map { dutch(it.kind) })
        }.toList()
        val daily = DailyLoad.trimpMap(snapshot.days.filter { it.date != today })
        val signals = snapshot.overview.signals?.set
        return RaceWeekView(
            focus.goal, focus.daysToGo, report?.date, components, days, snapshot.overview.readiness?.sleepShortfall, RaceWeek.loadPct(daily, today),
            signals?.takeIf { it.withData >= 3 }?.active, signals?.signals?.filter { it.active == true }?.map { it.key.label }.orEmpty(),
            snapshot.overview.readiness?.daysSinceHard,
        )
    }

    // ------------------------------------------------------------------ history

    private fun recoveryMorning(date: LocalDate): String? {
        val report = runCatching { recoveryService.report(date) }.getOrNull() ?: return null
        val s = report.readiness.summary
        return when {
            !s.available -> "te weinig herstelwaarden die ochtend om een samenvatting te geven"
            s.deviating.isEmpty() -> "alle herstelwaarden binnen je norm"
            else -> recoveryMorningSummary(s.deviating.size, s.componentsWithData, s.deviating.map { dutch(it.kind) })
        }
    }

    fun history(w: RaceWindows = RaceWindows.DEFAULT): RaceHistoryReport {
        val started = System.nanoTime()
        val b = base()
        val cfg = config
        val snapshot = loadService.snapshot()
        val daily = DailyLoad.trimpMap(snapshot.days.filter { it.date != b.today })
        val outcomes = Accuracy.outcomes(b.runs, w.anchorDays, b.maxHr, cfg)
        val accuracy = Accuracy.summary(outcomes, cfg)
        val lt = garminLtHr()

        val taper = outcomes.filter { !it.trail }.map { TaperRow(it, Taper.compute(daily, it.race.date, w.taperShortDays, w.taperLongDays)) }
        val taperSummary = Taper.summary(taper.mapNotNull { t ->
            val x = t.taper.load7Pct
            val y = t.outcome.errorPct
            if (x != null && y != null) x to y else null
        }, cfg)

        val post = outcomes.sortedByDescending { it.race.startEpochSeconds }.map { o ->
            val anchors = Anchors.collect(b.runs, o.race.date, w.anchorDays, b.maxHr).filter { a ->
                o.race.distanceMeters > 0 && (o.race.distanceMeters / a.distanceMeters) in 0.4..2.5
            }
            PostRaceAnalysis.analyze(PostRaceContext(o, b.runs, anchors, Taper.compute(daily, o.race.date, w.taperShortDays, w.taperLongDays), recoveryMorning(o.race.date), lt))
        }

        val prep = Retrospective.rows(outcomes, snapshot.sessions, daily, w.retroWeeks, w.taperShortDays, w.taperLongDays)
        val racesWithHalves = outcomes.filter { !it.trail && it.race.halves != null }
        val pacing = pacingView(racesWithHalves, cfg)
        val logged = logged(b, cfg)
        log.info("Race history {}: races={} predicted={} ms={}", RaceAlgorithm.VERSION, outcomes.size, outcomes.count { it.errorPct != null }, (System.nanoTime() - started) / 1_000_000)
        return RaceHistoryReport(RaceAlgorithm.VERSION, b.today, w, outcomes, accuracy, post, taper, taperSummary, prep, Retrospective.groups(prep, cfg), pacing, logged.outcomes, logged.summary)
    }

    /** Fills the per-activity caches right after start-up (best efforts, halves) so the first request is fast. Never fails the app. */
    @EventListener(ApplicationReadyEvent::class)
    fun warmUpInBackground() {
        if (!properties.race.warmUp) return
        val job = {
            if (warmUp()) runCatching { recordToday() }.onFailure { log.warn("Race prediction log at start-up failed: {}", it.javaClass.simpleName) }
            Unit
        }
        Thread({ tenantJobs?.runAll("race-warmup", job) ?: job() }, "race-warmup").apply { isDaemon = true; start() }
    }

    fun warmUp(): Boolean = try {
        base()
        true
    } catch (e: Exception) {
        log.warn("Race warm-up failed: {}", e.javaClass.simpleName)
        false
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Brussels")
    }
}

/** The recovery line of a race recap: one deviating value takes a singular verb, the count stays "van N herstelwaarden". */
internal fun recoveryMorningSummary(deviating: Int, componentsWithData: Int, names: List<String>): String =
    "$deviating van $componentsWithData herstelwaarden ${if (deviating == 1) "wijkt" else "wijken"} af van je norm " +
        "(${names.joinToString(", ")})"
