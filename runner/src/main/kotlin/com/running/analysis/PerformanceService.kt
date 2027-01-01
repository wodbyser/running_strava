package com.running.analysis

import com.running.strava.analysis.ActivitySurface
import com.running.strava.analysis.Format

import com.running.tenant.TenantKey
import com.running.config.GarminProperties
import com.running.garmin.spi.GarminRepository
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.MaxHrChoice
import com.running.strava.analysis.isRun
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainClassifier
import com.running.strava.analysis.terrain.TerrainConfidence
import com.running.strava.analysis.terrain.TerrainSource
import com.running.strava.analysis.WeeklyVolume
import com.running.strava.analysis.performance.*
import com.running.strava.domain.Activity
import com.running.strava.domain.Lap
import com.running.strava.domain.PersonalBaseline
import com.running.strava.domain.SessionClassifier
import com.running.strava.domain.SessionType
import com.running.strava.domain.WorkoutStructure
import com.running.strava.spi.ActivityRepository
import com.running.weather.Weather
import com.running.weather.Wind
import com.running.weather.WindEffect
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap

/** Everything derived from one run. Small on purpose (no raw samples), so it can be cached per activity. */
data class RunAnalysis(
    val id: Long,
    val date: LocalDate,
    val name: String,
    val distanceMeters: Double,
    val movingSeconds: Int,
    val avgHr: Double?,
    val sessionType: SessionType,
    val isTrainer: Boolean,
    val workoutType: Int?,
    val hasStream: Boolean,
    val coverage: Double,
    val validSeconds: Double,
    val medianIntervalSeconds: Double?,
    val histogram: HrHistogram?,
    val steadyFailure: SteadyFailure?,
    val ef: EfRun?,
    /** Spread of the 5-minute block paces in % (the shared evenness definition). */
    val evennessPct: Double?,
    val drift: DriftAnalysis.Result?,
    val durability: DurabilityProfile.Run?,
    val thirds: LongRun.Thirds?,
    val gap: GradeAdjusted.Result?,
    val efforts: List<CriticalSpeed.Effort>,
    val intervals: IntervalPerformance.Session?,
    /**
     * External weather temperature at the start (Open-Meteo), in °C. This is the only temperature used to compare
     * runs (comparable runs, run comparison, deviations, patterns, EF trends); null when weather is missing, so
     * temperature stays unknown. Never filled from the watch sensor stream.
     */
    val tempC: Double?,
    /** Median of the Strava temperature stream (sensor on the watch), single-run display only, never compared. */
    val sensorTempC: Double? = null,
    val elevationPerKm: Double,
    val terrain: TerrainClass,
    val watts: Double?,
    val measuredPower: Boolean,
    @get:com.fasterxml.jackson.annotation.JsonIgnore val startLat: Double?,
    @get:com.fasterxml.jackson.annotation.JsonIgnore val startLon: Double?,
    /** Shared elevation assessment; only computed while terrain-aware analysis is on, null otherwise. */
    val elevation: ElevationAssessment? = null,
    /** Central terrain classification (plan 2.3); UNKNOWN is never silently ROAD. */
    val surface: Terrain = Terrain.UNKNOWN,
    val technicality: Technicality = Technicality.UNKNOWN,
    val terrainSource: TerrainSource = TerrainSource.NONE,
    val terrainConfidence: TerrainConfidence = TerrainConfidence.NONE,
    val terrainConfirmed: Boolean = false,
    /**
     * Type for the interval filter on the run page: rep size ("1000 m", "3:00") or tempo block ("tempo:5000")
     * with "mixed" for differing sizes; null outside interval and tempo sessions.
     */
    val intervalType: String? = null,
    /** Hourly weather at start location/time (external model), null when absent or on a treadmill. */
    val weather: Weather? = null,
    /** App-estimated wind effect on this run's GPS route (positive effect = headwind slowed the run). */
    val windEffect: WindEffect? = null,
) {
    val steady: Boolean get() = steadyFailure == null

    /** True for trail or mixed terrain; only a caution signal, never the classification itself. */
    val trail: Boolean get() = surface == Terrain.TRAIL || surface == Terrain.MIXED

    /** Technical ground blocks terrain-aware GAP-EF independently of the elevation quality gate. */
    val technicalGround: Boolean get() = com.running.strava.analysis.terrain.TerrainGap.blocksGap(surface, technicality)
}

data class DriftRow(val id: Long, val date: LocalDate, val minutes: Double, val drift: DriftAnalysis.Result, val tempC: Double?, val name: String = "")
data class LongRunRow(val id: Long, val date: LocalDate, val minutes: Double, val thirds: LongRun.Thirds, val name: String = "")
data class DurabilityRow(val id: Long, val date: LocalDate, val run: DurabilityProfile.Run, val stratum: Stratum?, val name: String = "", val minutes: Double = 0.0)
data class IntervalRow(val id: Long, val date: LocalDate, val session: IntervalPerformance.Session, val name: String = "")
/** EF of the steady window of one run, for the scatter chart. */
data class EfPoint(val id: Long, val date: LocalDate, val ef: Double, val stratum: Stratum, val name: String = "")
data class RecentRun(val a: RunAnalysis)

data class CsView(
    val outcome: CriticalSpeed.Outcome,
    val hrAtCs: Double?,
    val hrAnchors: Int,
    val validation: CriticalSpeed.Validation,
    val garminLtHr: Int?,
    val garminSport: String?,
    val quality: CriticalSpeed.Quality,
) {
    /** Only a fit that passed the walk-forward check may be used in pace zones and analyses. */
    val usable: Boolean get() = quality.usable
    val usableOutcome: CriticalSpeed.Outcome? get() = if (usable) outcome else null
}

data class PerformanceReport(
    val algorithmVersion: String,
    val today: LocalDate,
    val runCount: Int,
    val runsWithStream: Int,
    val runsWithHr: Int,
    val steadyCount: Int,
    val failureCounts: Map<String, Int>,
    val zoneSet: HrZoneSet?,
    val zoneNote: String,
    val maxHr: Int?,
    val consistency: Consistency.Result,
    val efTrends: List<EfTrend>,
    /** The two comparison windows (days) used for [efTrends], shortest first. */
    val efWindows: List<Int>,
    /** Number of EF trend tests in the family that was corrected together with Holm. */
    val efCorrectedOver: Int,
    /** Every period used on the overview, as chosen by the user (defaults otherwise). */
    val windows: PerformanceWindows,
    val efMonthly: List<EfMonth>,
    val efPoints: List<EfPoint>,
    /** Steady runs (all time) per HR stratum: explains why some strata never have a trend. */
    val steadyPerStratum: Map<Stratum, Int>,
    val driftRows: List<DriftRow>,
    val driftSummary: String,
    val fitness: FitnessView.Summary,
    val cs: CsView,
    val weeks: List<PeriodZones>,
    val months: List<PeriodZones>,
    val mixWeeks: List<SessionMix>,
    val mix4Weeks: List<SessionMix>,
    val durabilityRows: List<DurabilityRow>,
    val durabilitySummary: String,
    /** Steady runs without a durability result, grouped by the reason (te kort, geen betrouwbaar basisblok, ...). */
    val durabilitySkipped: Map<String, Int>,
    val longRuns: List<LongRunRow>,
    val longRunSummary: String,
    val intervals: List<IntervalRow>,
    val signatureGroups: Map<String, List<IntervalRow>>,
    val hrr: List<HeartRateRecovery.Summary>,
    val hrrN: Int,
    val power: PowerEfficiency.Result,
    val recent: List<RecentRun>,
)

/** Your own medians over steady runs of the last [days] days, as context for one run (no norm, no verdict). */
data class TypicalValues(
    val days: Int,
    val n: Int,
    val efSameStratum: Double?,
    val nEf: Int,
    val driftPct: Double?,
    val decouplingPct: Double?,
    val efChangeAt60Pct: Double?,
    val nDurability: Int,
)

data class RunReport(
    val run: RunAnalysis,
    val zoneSet: HrZoneSet?,
    val zoneSeconds: List<Double>?,
    val comparable: ComparableRuns.Result,
    val zoneNote: String,
    val reference: RunProfile? = null,
    val typical: TypicalValues? = null,
    /** Strava names of the comparable runs, by activity id. */
    val names: Map<Long, String> = emptyMap(),
    /** Interval-type keys of the runs on the page (including this one), by activity id. */
    val intervalTypes: Map<Long, String> = emptyMap(),
)

/** The analysis of a few chosen runs, for the side-by-side comparison. */
data class RunSet(
    val runs: List<RunAnalysis>,
    val zoneSet: HrZoneSet?,
    val zoneNote: String,
    /** Seconds per heart rate zone, by run id; only runs with enough heart rate data. */
    val zoneSeconds: Map<Long, List<Double>>,
)

/** Loads runs, streams and laps, runs the pure analysis, caches per-run results in memory. Logs counts only. */
@Service
class PerformanceService(
    private val activityRepository: ActivityRepository,
    private val garminRepository: GarminRepository,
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

    /** Terrain-aware analysis is permitted (setting on). Never true without the settings component. */
    fun terrainAware(): Boolean = terrain?.enabled() == true

    private val cache = ConcurrentHashMap<TenantKey<Triple<Long, Int?, String>>, RunAnalysis>()

    private data class ReportKey(val today: LocalDate, val zonePref: String?, val windows: PerformanceWindows, val revision: Long)
    private val reportCache = ConcurrentHashMap<TenantKey<ReportKey>, PerformanceReport>()

    /** Forgets everything cached for one tenant (reset, delete, data change). */
    fun evict(tenant: String?) {
        cache.keys.removeIf { it.tenant == tenant }
        reportCache.keys.removeIf { it.tenant == tenant }
    }
    private val config: PerformanceConfig get() = properties.performance.toConfig()

    fun today(): LocalDate = LocalDate.now(clock.withZone(ZONE))

    /**
     * Every eligible run with its per-run analysis (steady window, EF, intervals, long-run thirds), oldest first.
     * Read-only pages that combine several existing analyses (pattern detection) ask this instead of loading streams
     * themselves; every run stays cached, so a second page does not recompute it.
     */
    fun allAnalyses(): List<RunAnalysis> {
        val runs = eligibleRuns().sortedBy { it.startDate }
        if (runs.isEmpty()) return emptyList()
        val laps = activityRepository.findLapsForActivities(runs.map { it.id })
        val maxHr = HrZones.resolveMaxHr(runs, garminRepository.findHeartRateZones(), ZonedDateTime.now(clock), overrides?.maxHr())?.maxHr
        return runs.map { analyze(it, laps[it.id].orEmpty(), maxHr) }
    }

    /**
     * The validated critical-speed fit of the last 12 months, for the physiology page. Reuses the cached per-run
     * analyses, so opening that page never computes the streams a second time.
     */
    fun criticalSpeedAssessment(): CriticalSpeed.Assessment {
        val today = today()
        val since = today.minusMonths(12)
        val runs = eligibleRuns()
            .filter { !ActivityTime.localDate(it).isBefore(since) }
            .sortedBy { it.startDate }
        if (runs.isEmpty()) return CriticalSpeed.assess(emptyList(), today)
        val laps = activityRepository.findLapsForActivities(runs.map { it.id })
        val maxHr = HrZones.resolveMaxHr(runs, garminRepository.findHeartRateZones(), ZonedDateTime.now(clock), overrides?.maxHr())?.maxHr
        val efforts = runs.flatMap { analyze(it, laps[it.id].orEmpty(), maxHr).efforts }
        return CriticalSpeed.assess(efforts, today)
    }

    /**
     * Where a run took place, using the same three values as the compare-runs picker: trail and treadmill/virtual runs
     * are a different kind of running than the road. Used by the filters on both run lists.
     */
    fun sportOf(id: Long): String {
        val a = activityRepository.findById(id) ?: return Terrain.UNKNOWN.label
        if (a.isTrainer || ActivitySurface.stravaType(a) == "VirtualRun") return "loopband"
        return classify(a).terrain.label
    }

    private fun classify(a: Activity) = terrainService?.classify(a) ?: TerrainClassifier.resolve(a)

    private fun eligibleRuns(): List<Activity> = activityRepository.findAll().filter { it.isRun() && ComparableRuns.eligible(it) }

    private fun analyze(a: Activity, laps: List<Lap>, maxHr: Int?): RunAnalysis {
        val classification = classify(a)
        val classificationKey = "${classification.terrain.name}:${classification.technicality.name}:${classification.source.name}:${classification.confirmed}"
        val key = TenantKey.of(
            Triple(
                a.id,
                maxHr,
                PerformanceAlgorithm.VERSION + config.hashCode() + terrainSignature(a.id) + classificationKey +
                    "|rev=${dataRevision?.current() ?: 0L}",
            ),
        )
        cache[key]?.let { return it }
        val result = compute(a, laps, maxHr, classification)
        if (result.hasStream) cache[key] = result
        return result
    }

    private fun terrainSignature(id: Long): String =
        terrain?.cacheSignature(id)?.takeIf { it != "off" }?.let { "|${ElevationGate.VERSION}|$it" } ?: ""

    private fun compute(a: Activity, laps: List<Lap>, maxHr: Int?, classification: com.running.strava.analysis.terrain.TerrainClassification): RunAnalysis {
        // A race is run flat out from the first to the last metre: no warm-up or cool-down to skip.
        val cfg = if (a.workoutType == 1) config.copy(warmupMinutes = 0) else config
        val stream = activityRepository.findStreams(a.id)
        val terrainOn = terrainAware()
        val elevation = if (terrainOn) ElevationGate.assess(stream, terrain?.ignored(a.id) == true, terrain = classification.terrain, technicality = classification.technicality) else null
        val elevationPerKm = TerrainClass.elevationPerKm(a, stream, elevation)
        val baseline = PersonalBaselines.of(activityRepository, garminRepository, overrides)
        val type = SessionClassifier.classify(laps, a.workoutType, elevationPerKm, a, baseline)
        val cleaned = stream?.let { CleanRun.clean(it, a.movingTime.toDouble()) }
        val date = ActivityTime.localDate(a)
        val steadyRes = SteadyRun.evaluate(a, type, cleaned, maxHr, cfg, elevationPerKm)
        val failure = when {
            steadyRes.failure == SteadyFailure.NO_STREAM && stream != null -> SteadyFailure.NO_HR
            steadyRes.failure == null && a.isTrainer -> SteadyFailure.SESSION_TYPE
            else -> steadyRes.failure
        }
        val steady = failure == null
        val coverageOk = cleaned != null && cleaned.coverage >= cfg.minHrCoverage && cleaned.validSeconds >= 300
        // Comparisons between runs use only the external weather temperature at the start; without weather it stays
        // unknown. The watch's Strava temp stream is kept separately for single-run display only and never compared.
        val weather = a.weather?.takeUnless { a.isTrainer }
        val temp = weather?.temperatureC
        val sensorTemp = cleaned?.let { Series.medianTemp(it.samples) }
        val windEffect = if (a.isTrainer) null else Wind.routeEffect(a.weather, stream?.latlng, a.startLatlng, a.endLatlng, a.movingTime)
        val ef = if (steady && cleaned != null) {
            val w = steadyRes.window
            EfRun(a.id, date, Series.distance(w), steadyRes.windowSeconds, steadyRes.avgHr!!, steadyRes.ef!!,
                GradeAdjusted.efGap(w, cleaned.hasGrade), temp, elevationPerKm,
                elevationAssessment = elevation,
                gapDistanceMeters = if (terrainOn) GradeAdjusted.gapDistance(w, cleaned.hasGrade) else null,
                surface = classification.terrain)
        } else null
        val efforts = if (stream != null && !a.isTrainer) {
            CriticalSpeed.DISTANCES.mapNotNull { CriticalSpeed.effort(a.id, date, a.workoutType == 1, stream, it) }
        } else emptyList()
        val intervals = if (type == SessionType.INTERVAL) {
            IntervalPerformance.analyze(laps, a.workoutType, stream, maxHr, elevationPerKm, a, baseline, a.weather?.takeUnless { a.isTrainer })
        } else null
        val intervalType = when (type) {
            SessionType.INTERVAL -> IntervalPerformance.typeOf(intervals?.signature) ?: "mixed"
            SessionType.TEMPO -> tempoType(laps, a.workoutType, elevationPerKm, baseline)
            else -> null
        }
        return RunAnalysis(
            id = a.id, date = date, name = a.name, distanceMeters = a.distance.toDouble(), movingSeconds = a.movingTime,
            avgHr = a.averageHeartrate?.toDouble(), sessionType = type, isTrainer = a.isTrainer, workoutType = a.workoutType,
            hasStream = stream != null, coverage = cleaned?.coverage ?: 0.0, validSeconds = cleaned?.validSeconds ?: 0.0,
            medianIntervalSeconds = cleaned?.medianIntervalSeconds,
            histogram = if (coverageOk) ZoneDistribution.histogram(cleaned!!.samples) else null,
            steadyFailure = failure, ef = ef, evennessPct = steadyRes.paceSpreadPct,
            drift = if (steady) DriftAnalysis.analyze(steadyRes.window, cleaned!!.hasGrade) else null,
            durability = if (steady) DurabilityProfile.analyze(cleaned!!, cfg.warmupSeconds, cfg.minDurabilityMinutes * 60.0, cfg.durabilityLateBaseline) else null,
            thirds = if (coverageOk && cleaned!!.validSeconds >= LongRun.MIN_MINUTES * 60) LongRun.thirds(cleaned.samples, cfg.warmupSeconds) else null,
            gap = if (cleaned != null && !a.isTrainer && coverageOk) GradeAdjusted.assess(cleaned.samples, cleaned.hasGrade) else null,
            efforts = efforts,
            intervals = intervals,
            tempC = temp, sensorTempC = sensorTemp, elevationPerKm = elevationPerKm, terrain = TerrainClass.of(elevationPerKm),
            watts = a.averageWatts?.toDouble(), measuredPower = PowerEfficiency.hasMeasuredPower(a),
            startLat = a.startLatlng?.getOrNull(0), startLon = a.startLatlng?.getOrNull(1),
            elevation = elevation,
            surface = classification.terrain,
            technicality = classification.technicality,
            terrainSource = classification.source,
            terrainConfidence = classification.confidence,
            terrainConfirmed = classification.confirmed,
            intervalType = intervalType,
            weather = weather,
            windEffect = windEffect,
        )
    }

    /** Tempo block size ("tempo:5000") when all blocks have the same size, else "mixed"; null without tempo blocks. */
    private fun tempoType(laps: List<Lap>, workoutType: Int?, elevationPerKm: Double, baseline: PersonalBaseline?): String? {
        val blocks = WorkoutStructure.analyze(laps, workoutType, elevationPerKm, baseline)?.tempoBlocks.orEmpty()
        if (blocks.isEmpty()) return null
        val sizes = blocks.map { Math.round(it.distance / 50.0) * 50.0 }
        val first = sizes.first()
        val same = first > 0 && sizes.all { kotlin.math.abs(it - first) <= first * WorkoutStructure.SAME_SIZE_TOLERANCE }
        return if (same) "tempo:${first.toInt()}" else "mixed"
    }

    private fun zoneSet(pref: String?, choice: MaxHrChoice?): Pair<HrZoneSet?, String> {
        val rows = garminRepository.findHeartRateZones()
        val garmin = HrZoneSet.garmin(rows)
        val app = choice?.maxHr?.let { HrZoneSet.app(it) }
        val want = if (pref.equals("app", true)) "app" else if (pref.equals("garmin", true)) "garmin" else properties.performance.zoneSet
        val note = "Huidige zones toegepast op oude runs: de geschiedenis van je zone-instellingen is niet bekend. "
        // A manual max HR or a chosen zone method on the physiology page wins over the page default, but not over an
        // explicit "app"/"garmin" switch in the URL.
        val preferred = if (pref.isNullOrBlank()) {
            overrides?.hrZoneSet(rows, choice, overrides.restingHr() ?: HrZones.garminSetting(rows)?.restingHr)
        } else {
            null
        }
        return when {
            want == "app" && app != null -> app to (note + ZoneSource.APP.text + ".")
            preferred != null -> preferred to (note + preferred.source.text + ".")
            garmin != null && want != "app" -> garmin to (note + ZoneSource.GARMIN.text + ".")
            app != null -> app to (note + ZoneSource.APP.text + (if (want == "garmin") " (geen Garmin-zones beschikbaar)." else "."))
            else -> null to "Geen zones beschikbaar (geen Garmin-zones en geen hartslagdata voor een schatting van de max-HR)."
        }
    }

    fun report(zonePref: String? = null, w: PerformanceWindows = PerformanceWindows.DEFAULT): PerformanceReport {
        val today = today()
        val revision = dataRevision ?: return computeReport(zonePref, w, today)
        val key = TenantKey.of(ReportKey(today, zonePref, w, revision.current()))
        reportCache[key]?.let { return it }
        return computeReport(zonePref, w, today).also { reportCache[key] = it }
    }

    private fun computeReport(zonePref: String?, w: PerformanceWindows, today: LocalDate): PerformanceReport {
        val started = System.nanoTime()
        val cfg = config
        val terrainOn = terrainAware()
        val runs = eligibleRuns().sortedBy { it.startDate }
        val laps = activityRepository.findLapsForActivities(runs.map { it.id })
        val maxHrChoice = HrZones.resolveMaxHr(runs, garminRepository.findHeartRateZones(), ZonedDateTime.now(clock), overrides?.maxHr())
        val maxHr = maxHrChoice?.maxHr
        val all = runs.map { analyze(it, laps[it.id].orEmpty(), maxHr) }
        val (set, zoneNote) = zoneSet(zonePref, maxHrChoice)

        fun inLast(d: LocalDate, days: Long) = d.isAfter(today.minusDays(days)) && !d.isAfter(today)
        fun inPrev(d: LocalDate, days: Long) = d.isAfter(today.minusDays(2 * days)) && !d.isAfter(today.minusDays(days))

        val failures = all.filter { it.steadyFailure != null }.groupingBy { it.steadyFailure!!.text }.eachCount()
        val steadyRuns = all.filter { it.steady && it.ef != null }

        val efStrata = if (set != null) steadyRuns.map { it.ef!! to Stratum.of(it.ef.avgHr, set) } else emptyList()
        val windows = listOf(w.efShortDays, w.efLongDays).distinct().sorted()
        val rawTrends = mutableMapOf<Pair<Stratum, Int>, EfTrend>()
        fun rawTrend(s: Stratum, days: Int): EfTrend = rawTrends.getOrPut(s to days) {
            EfIndex.trend(efStrata, s, today, days, cfg, terrainOn)
        }
        val efTrendsRaw = if (set == null) emptyList() else Stratum.entries.flatMap { s -> windows.map { rawTrend(s, it) } }
        // The fitness view has its own window, independent of the EF section, and shows the stratum with the most runs.
        val fitnessRaw: EfTrend? = if (set == null) null else {
            Stratum.entries.map { rawTrend(it, w.trendDays) }.maxByOrNull { it.nA + it.nB }
        }
        // One family: every EF trend shown in the comparison cards plus the EF indicator of the condition trend. The
        // same trend shown in both places is one test, not two; Holm ignores comparisons without a p-value.
        val family = buildList {
            addAll(efTrendsRaw.filter { it.nA + it.nB > 0 })
            val f = fitnessRaw
            if (f != null && none { it.stratum == f.stratum && it.windowDays == f.windowDays }) add(f)
        }
        val familyCorrected = EfIndex.correct(family)
        val correctedByKey = familyCorrected.associateBy { it.stratum to it.windowDays }
        val efTrends = efTrendsRaw.map { correctedByKey[it.stratum to it.windowDays] ?: it }
        val efTrendsFitness = fitnessRaw?.let { f -> listOf(correctedByKey[f.stratum to f.windowDays] ?: f) } ?: emptyList()
        val efMonthly = EfIndex.monthly(efStrata)
        val efPoints = steadyRuns.zip(efStrata).map { (run, ef) -> EfPoint(ef.first.activityId, ef.first.date, ef.first.ef, ef.second, run.name) }
        val steadyPerStratum = Stratum.entries.associateWith { s -> efStrata.count { it.second == s } }

        val driftAll = steadyRuns.filter { it.drift != null }
        val driftRows = driftAll.filter { inLast(it.date, w.driftDays.toLong()) }
            .map { DriftRow(it.id, it.date, it.ef!!.windowMinutes, it.drift!!, it.tempC, it.name) }.sortedByDescending { it.date }
        // Drift and decoupling only mean something when both halves had the same pace (driftAvailable). Both medians
        // therefore use the same population: mixing in runs with a pace change would explain the decoupling by the pace.
        val driftOk = driftRows.filter { it.drift.driftAvailable }
        val driftMedian = Stats.median(driftOk.map { it.drift.driftPct })
        val decouplingMedian = Stats.median(driftOk.map { it.drift.decouplingPct })
        val driftSummary = if (driftOk.size >= cfg.minRunsDrift && driftMedian != null && decouplingMedian != null) {
            "Mediaan over ${driftOk.size} stabiele runs (${w.driftDays} dagen): drift ${Format.decimal(driftMedian, 1)} %, " +
                "ontkoppeling ${Format.decimal(decouplingMedian, 1)} %."
        } else "Onvoldoende data voor een samenvatting (n = ${driftOk.size} runs met bruikbare drift, minimum ${cfg.minRunsDrift})."

        // critical speed: a fit counts only when the walk-forward check passes (R2 alone is not enough)
        val efforts = all.flatMap { it.efforts }
        val csDays = w.csDays.toLong()
        val csAssessment = CriticalSpeed.assess(efforts, today, csDays)
        val prevAssessment = CriticalSpeed.assess(efforts, today.minusDays(w.trendDays.toLong()), csDays)
        val (hrCs, hrN) = (csAssessment.outcome as? CriticalSpeed.Outcome.Ok)?.let { CriticalSpeed.hrAtCs(it.fit) } ?: (null to 0)
        val garminRow = garminRepository.findHeartRateZones().firstOrNull { it.sport.equals("RUNNING", true) && it.lactateThresholdHr != null }
        val cs = CsView(
            csAssessment.outcome, hrCs, hrN, csAssessment.validation,
            overrides?.lactateThresholdHr() ?: garminRow?.lactateThresholdHr, garminRow?.sport,
            csAssessment.quality,
        )

        // zones
        val zoneRuns = all.filter { it.histogram != null }.map { ZoneRun(it.date, it.histogram!!, it.sessionType, it.distanceMeters) }
        val firstWeek = WeeklyVolume.weekStart(today).minusWeeks(w.zoneWeeks - 1L)
        val weeks = if (set != null) ZoneDistribution.byWeek(zoneRuns.filter { !it.date.isBefore(firstWeek) && !it.date.isAfter(today) }, set) else emptyList()
        val firstMonth = java.time.YearMonth.from(today).minusMonths(w.intensityMonths - 1L).atDay(1)
        val months = if (set != null) ZoneDistribution.byMonth(zoneRuns.filter { !it.date.isBefore(firstMonth) && !it.date.isAfter(today) }, set) else emptyList()
        val mixRuns = all.map { ZoneRun(it.date, emptyMap(), it.sessionType, it.distanceMeters) }
        val mixWeeks = ZoneDistribution.sessionMixByWeek(mixRuns).takeLast(12)
        val mix4 = ZoneDistribution.sessionMixBy4Weeks(mixRuns, today).takeLast((w.mixWeeks + 3) / 4)

        // durability, long runs
        val durRows = steadyRuns.filter { it.durability?.eligible == true }.map { r ->
            DurabilityRow(r.id, r.date, r.durability!!, set?.let { Stratum.of(r.ef!!.avgHr, it) }, r.name, r.validSeconds / 60)
        }.sortedByDescending { it.date }
        val durabilitySkipped = steadyRuns.filter { it.durability?.eligible != true }
            .groupingBy { it.durability?.skip?.text ?: "onbekend" }.eachCount()
        val dur60 = durRows.filter { it.run.efChangeAt60Pct != null }
        val durB = dur60.filter { inLast(it.date, w.durabilityDays.toLong()) }.map { it.run.efChangeAt60Pct!! }
        val baselines = durRows.mapNotNull { it.run.baseline }.distinct()
        val baselineText = when {
            baselines == listOf(DurabilityProfile.Baseline.LATE) -> "minuut 20-30"
            baselines == listOf(DurabilityProfile.Baseline.EARLY) -> "minuut 10-20"
            else -> "minuut 20-30 wanneer betrouwbaar, anders minuut 10-20"
        }
        val durSummary = if (durB.size >= cfg.minRunsDurability) "Mediaan EF-verandering op minuut 60 tegenover het basisblok ($baselineText): ${Format.decimal(Stats.median(durB), 1)} % (n = ${durB.size}, ${w.durabilityDays} dagen)."
        else "Onvoldoende data voor een samenvatting (n = ${durB.size} runs van minstens ${cfg.minDurabilityMinutes} min, minimum ${cfg.minRunsDurability})."

        // Long run definition: always against the median of the last 90 days, so the chosen window does not change which runs count.
        val recentRuns = all.filter { inLast(it.date, 90) }
        val medMoving = Stats.median(recentRuns.map { it.movingSeconds.toDouble() })
        val longRows = all.filter { it.thirds != null && LongRun.isLongRun(it.workoutType, it.movingSeconds, medMoving) }
            .map { LongRunRow(it.id, it.date, it.validSeconds / 60, it.thirds!!, it.name) }.sortedByDescending { it.date }
        val lrB = longRows.filter { inLast(it.date, w.longRunDays.toLong()) }
        val longSummary = if (lrB.size >= cfg.minLongRunsList) {
            val m = { f: (LongRun.Thirds) -> Double -> Format.decimal(Stats.median(lrB.map { f(it.thirds) }), 1) }
            "Mediaan over ${lrB.size} lange runs (${w.longRunDays} dagen): tempo ${m { it.speedChangePct }} %, HR ${m { it.hrChangeBpm }} bpm, EF ${m { it.efChangePct }} %." +
                if (lrB.size >= cfg.minLongRunsTrend) "" else " (een trend vraagt ${cfg.minLongRunsTrend} lange runs)"
        } else "Onvoldoende data voor een samenvatting (n = ${lrB.size} lange runs, minimum ${cfg.minLongRunsList})."

        // intervals and HRR
        val intervalRows = all.filter { it.intervals != null }.map { IntervalRow(it.id, it.date, it.intervals!!, it.name) }.sortedByDescending { it.date }
        val groups = intervalRows.filter { it.session.signature != null }.groupBy { it.session.signature!! }
        val hrrAll = intervalRows.filter { inLast(it.date, w.hrrDays.toLong()) }.flatMap { r -> r.session.reps.mapNotNull { it.hrr } }
        val medianInterval = Stats.median(all.mapNotNull { it.medianIntervalSeconds })
        val hrr = if (medianInterval != null && medianInterval > HeartRateRecovery.MAX_SAMPLE_INTERVAL_SECONDS) emptyList()
        else HeartRateRecovery.summarize(hrrAll, cfg.minHrrMeasurements)

        // power
        val steadyDates = steadyRuns.map { it.date }
        val powerRuns = steadyRuns.filter { it.measuredPower && it.watts != null }.map {
            PowerRun(it.id, it.date, it.movingSeconds.toDouble(), it.distanceMeters, it.avgHr ?: 0.0, it.watts!!)
        }.filter { it.avgHr > 0 }
        val power = PowerEfficiency.analyze(steadyDates, powerRuns, today, w.powerDays, cfg)

        // fitness view (#21)
        val fitness = FitnessView.summarize(fitnessIndicators(efTrendsFitness, csAssessment, prevAssessment, driftAll, dur60, today, cfg, w.trendDays))

        val consistency = Consistency.analyze(all.map { it.date to it.distanceMeters }, today, cfg.minConsistencyWeeks, w.consistencyShortWeeks, w.consistencyLongWeeks)

        val report = PerformanceReport(
            PerformanceAlgorithm.VERSION, today, all.size, all.count { it.hasStream }, all.count { it.histogram != null || (it.hasStream && it.steadyFailure != SteadyFailure.NO_HR) },
            steadyRuns.size, failures, set, zoneNote, maxHr, consistency, efTrends, windows, family.count { it.pValue != null }, w, efMonthly, efPoints, steadyPerStratum, driftRows, driftSummary, fitness, cs,
            weeks, months, mixWeeks, mix4, durRows, durSummary, durabilitySkipped, longRows, longSummary, intervalRows, groups, hrr, hrrAll.size, power,
            all.sortedByDescending { it.date }.take(40).map { RecentRun(it) },
        )
        log.info(
            "Performance computed {}: runs={} streams={} steady={} efforts={} intervalSessions={} cache={} ms={}",
            PerformanceAlgorithm.VERSION, all.size, report.runsWithStream, steadyRuns.size, efforts.size, intervalRows.size, cache.size,
            (System.nanoTime() - started) / 1_000_000,
        )
        return report
    }

    private fun fitnessIndicators(
        efTrends: List<EfTrend>,
        now: CriticalSpeed.Assessment,
        prev: CriticalSpeed.Assessment,
        driftAll: List<RunAnalysis>,
        dur60: List<DurabilityRow>,
        today: LocalDate,
        cfg: PerformanceConfig,
        days: Int,
    ): List<FitnessView.Indicator> {
        fun inLast(d: LocalDate) = d.isAfter(today.minusDays(days.toLong())) && !d.isAfter(today)
        fun inPrev(d: LocalDate) = d.isAfter(today.minusDays(2L * days)) && !d.isAfter(today.minusDays(days.toLong()))
        val ef90 = efTrends.filter { it.windowDays == days }.maxByOrNull { it.nA + it.nB }
        val a = if (ef90 != null) FitnessView.Indicator(
            "ef", "Aerobe efficiëntie (stabiele runs)", ef90.direction, FitnessView.Favourable.WHEN_HIGHER,
            "hogere EF = meer afstand per hartslag", ef90.nA, ef90.nB,
            (ef90.changePct?.let { "${Format.percent(it, 1, signed = true)} meter per hartslag; " } ?: "") +
                "${ef90.nB} runs recent, ${ef90.nA} ervoor (${ef90.stratum.text})",
        ) else FitnessView.Indicator("ef", "Aerobe efficiëntie (stabiele runs)", Direction.INSUFFICIENT, FitnessView.Favourable.WHEN_HIGHER, "hogere EF = meer afstand per hartslag", 0, 0, "geen hartslagzones beschikbaar")

        val nowFit = now.usableFit
        val prevFit = prev.usableFit
        val b = if (nowFit != null && prevFit != null) {
            val change = (nowFit.csMs - prevFit.csMs) / prevFit.csMs * 100
            val overlap = nowFit.csRangeMs.first <= prevFit.csRangeMs.second && prevFit.csRangeMs.first <= nowFit.csRangeMs.second
            val dir = when {
                // Under the threshold the change is measurable but too small to call a direction; never "no difference".
                kotlin.math.abs(change) <= EfVerdict.THRESHOLD_PCT -> Direction.BELOW_THRESHOLD
                overlap -> Direction.UNCERTAIN
                change > 0 -> Direction.HIGHER
                else -> Direction.LOWER
            }
            FitnessView.Indicator("cs", "Geschatte kritische snelheid", dir, FitnessView.Favourable.WHEN_HIGHER, "hogere snelheid = sneller bij een inspanning van 3 tot 30 minuten", 1, 1, "${Format.percent(change, 1, signed = true)} tegenover de schatting van $days dagen geleden")
        } else FitnessView.Indicator("cs", "Geschatte kritische snelheid", Direction.INSUFFICIENT, FitnessView.Favourable.WHEN_HIGHER, "hogere snelheid = sneller bij een inspanning van 3 tot 30 minuten", 0, 0, "nog geen twee betrouwbaar gevalideerde schattingen (nu en $days dagen geleden)")

        fun diff(label: String, key: String, fav: FitnessView.Favourable, meaning: String, unit: String, va: List<Double>, vb: List<Double>, min: Int, thr: Double): FitnessView.Indicator {
            val r = DifferenceTrend.evaluate(va, vb, min, thr)
            return FitnessView.Indicator(key, label, r.direction, fav, meaning, r.nA, r.nB,
                (r.difference?.let { "${Format.decimal(it, 1, signed = true)} $unit; " } ?: "") + "${r.nB} runs recent, ${r.nA} ervoor (minimum $min per periode)")
        }
        val c = diff("Hartslagdrift (stabiele runs)", "drift", FitnessView.Favourable.WHEN_LOWER, "lagere drift = minder HR-stijging", "procentpunt",
            driftAll.filter { inPrev(it.date) && it.drift!!.driftAvailable }.map { it.drift!!.driftPct },
            driftAll.filter { inLast(it.date) && it.drift!!.driftAvailable }.map { it.drift!!.driftPct }, cfg.minRunsDrift, 1.0)
        val d = diff("EF-verandering op minuut 60", "durability", FitnessView.Favourable.WHEN_HIGHER, "minder EF-verlies na een uur = steviger", "procentpunt",
            dur60.filter { inPrev(it.date) }.map { it.run.efChangeAt60Pct!! }, dur60.filter { inLast(it.date) }.map { it.run.efChangeAt60Pct!! }, cfg.minRunsDurability, EfVerdict.THRESHOLD_PCT)
        return listOf(a, b, c, d)
    }

    /**
     * The per-run analysis of a few chosen runs, in the given order, with the same max-HR estimate and zones as the
     * rest of the performance pages. Unknown ids and activities that are not runs are left out.
     */
    fun analyses(ids: List<Long>, zonePref: String? = null): RunSet {
        val runs = eligibleRuns()
        val targets = ids.distinct().mapNotNull { id -> runs.firstOrNull { it.id == id } ?: activityRepository.findById(id)?.takeIf { it.isRun() } }
        if (targets.isEmpty()) return RunSet(emptyList(), null, "", emptyMap())
        val laps = activityRepository.findLapsForActivities(targets.map { it.id })
        val maxHrChoice = HrZones.resolveMaxHr(runs.ifEmpty { targets }, garminRepository.findHeartRateZones(), ZonedDateTime.now(clock), overrides?.maxHr())
        val maxHr = maxHrChoice?.maxHr
        val (set, note) = zoneSet(zonePref, maxHrChoice)
        val analyses = targets.map { analyze(it, laps[it.id].orEmpty(), maxHr) }
        val zones = if (set == null) emptyMap() else analyses.filter { it.histogram != null }.associate { it.id to ZoneDistribution.seconds(it.histogram!!, set) }
        return RunSet(analyses, set, note, zones)
    }

    fun runReport(id: Long, zonePref: String? = null, typicalDays: Int = DEFAULT_TYPICAL_DAYS): RunReport? {
        val runs = eligibleRuns()
        val target = runs.firstOrNull { it.id == id } ?: activityRepository.findById(id)?.takeIf { it.isRun() } ?: return null
        val laps = activityRepository.findLapsForActivities((runs.map { it.id } + id).distinct())
        val maxHrChoice = HrZones.resolveMaxHr(runs.ifEmpty { listOf(target) }, garminRepository.findHeartRateZones(), ZonedDateTime.now(clock), overrides?.maxHr())
        val maxHr = maxHrChoice?.maxHr
        val (set, note) = zoneSet(zonePref, maxHrChoice)
        val analysis = analyze(target, laps[id].orEmpty(), maxHr)
        val zoneSeconds = if (set != null && analysis.histogram != null) ZoneDistribution.seconds(analysis.histogram, set) else null
        val analysed = (runs.filter { it.id != id } + target).distinctBy { it.id }.map { a -> a to analyze(a, laps[a.id].orEmpty(), maxHr) }
        val profiles = analysed.map { (a, r) -> profile(a, r, set, ComparableRuns.eligible(a)) }
        val ref = profiles.first { it.activityId == id }
        val comparable = ComparableRuns.find(ref, profiles)
        val wanted = comparable.matches.map { it.run.activityId }.toSet()
        val names = runs.filter { it.id in wanted }.associate { it.id to it.name }
        val types = analysed.mapNotNull { (a, r) -> r.intervalType?.let { a.id to it } }.toMap()
        return RunReport(analysis, set, zoneSeconds, comparable, note, ref, typical(runs, laps, maxHr, set, analysis, typicalDays), names, types)
    }

    private fun typical(runs: List<Activity>, laps: Map<Long, List<Lap>>, maxHr: Int?, set: HrZoneSet?, target: RunAnalysis, days: Int): TypicalValues {
        val today = today()
        val recent = runs.filter { it.id != target.id }.map { analyze(it, laps[it.id].orEmpty(), maxHr) }
            .filter { it.steady && it.ef != null && it.date.isAfter(today.minusDays(days.toLong())) && !it.date.isAfter(today) }
        val stratum = if (set != null && target.ef != null) Stratum.of(target.ef.avgHr, set) else null
        val sameStratum = if (stratum != null) recent.filter { Stratum.of(it.ef!!.avgHr, set!!) == stratum } else emptyList()
        val dur = recent.mapNotNull { it.durability?.takeIf { d -> d.eligible }?.efChangeAt60Pct }
        return TypicalValues(
            days = days,
            n = recent.size,
            efSameStratum = Stats.median(sameStratum.map { it.ef!!.ef }), nEf = sameStratum.size,
            driftPct = Stats.median(recent.mapNotNull { r -> r.drift?.takeIf { it.driftAvailable }?.driftPct }),
            decouplingPct = Stats.median(recent.mapNotNull { it.drift?.decouplingPct }),
            efChangeAt60Pct = Stats.median(dur), nDurability = dur.size,
        )
    }

    private fun profile(a: Activity, r: RunAnalysis, set: HrZoneSet?, eligible: Boolean) = RunProfile(
        activityId = a.id, date = r.date, sessionType = r.sessionType, isTrainer = a.isTrainer, distanceMeters = a.distance.toDouble(),
        movingSeconds = a.movingTime, terrain = r.terrain, elevationPerKm = r.elevationPerKm, hasHr = r.avgHr != null, avgHr = r.avgHr,
        zone = if (r.avgHr != null && set != null) set.zoneOf(Math.round(r.avgHr).toInt()) else null, tempC = r.tempC,
        startLat = r.startLat, startLon = r.startLon, eligible = eligible, gapSpeed = r.gap?.gapSpeed, efWindow = r.ef?.ef,
        driftPct = r.drift?.takeIf { it.driftAvailable }?.driftPct, surface = r.surface,
    )

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Brussels")
        const val DEFAULT_TYPICAL_DAYS = 90
        const val MIN_TYPICAL_DAYS = 14
        const val MAX_TYPICAL_DAYS = 730
        private val ZONE_ID = ZONE
    }
}
