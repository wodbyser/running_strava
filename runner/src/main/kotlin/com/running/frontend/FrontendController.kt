package com.running.frontend

import com.running.analysis.RunComparisonPage
import com.running.strava.analysis.performance.RunComparison
import com.running.strava.analysis.performance.TerrainClass
import com.running.analysis.AiAnalysisService
import com.running.analysis.DashboardInput
import com.running.analysis.DashboardPageBuilder
import com.running.analysis.DashZone
import com.running.analysis.PainService
import com.running.analysis.PerformanceService
import java.util.Locale
import com.running.analysis.BestEffortService
import com.running.analysis.CompareGlossary
import com.running.analysis.ComparisonPage
import com.running.analysis.DailyAdvicePageBuilder
import com.running.analysis.DailyRecommendationService
import com.running.analysis.LoadGlossary
import com.running.analysis.LoadPageBuilder
import com.running.analysis.LoadService
import com.running.analysis.NextTrainingParams
import com.running.analysis.PerfDates
import com.running.analysis.PeriodComparisonService
import com.running.analysis.PerformanceGlossary
import com.running.analysis.PagePromptService
import com.running.analysis.PhysiologyOverrides
import com.running.analysis.PromptPage
import com.running.analysis.SessionKindService
import com.running.analysis.TerrainPageBuilder
import com.running.analysis.TerrainService
import com.running.analysis.TrainingRatingGlossary
import com.running.analysis.TrainingRatingPageBuilder
import com.running.analysis.WeeklyPlanningService
import com.running.analysis.TrainingRatingService
import com.running.coach.WeeklyMode
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.analysis.PersonalBaselines
import com.running.strava.domain.LapClassifier
import com.running.strava.domain.LapKind
import com.running.strava.domain.SessionClassifier
import com.running.strava.domain.SessionType
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.Cadence
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.Format
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.isRun
import com.running.strava.analysis.speedMs
import com.running.race.PredictionLogRepository
import com.running.race.RaceGoalRepository
import com.running.strava.adapter.StravaRun
import com.running.strava.adapter.StravaSyncCoordinator
import com.running.strava.spi.ActivityRepository
import com.running.strava.spi.StravaTokenRepository
import com.running.strava.usecase.backfill.BackfillLapsData
import com.running.strava.usecase.backfill.BackfillStreamsData
import com.running.strava.usecase.fetch.FetchAllHistoricalData
import com.running.strava.usecase.fetch.FetchRemainingData
import com.running.strava.usecase.sync.SyncStravaData
import com.running.weather.Wind
import com.running.weather.WeatherText
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import jakarta.servlet.http.HttpSession
import kotlin.math.roundToInt
import java.time.LocalDate
import java.time.ZonedDateTime

@Controller
class FrontendController(
    private val activityRepository: ActivityRepository,
    private val tokenRepository: StravaTokenRepository,
    private val syncStravaData: SyncStravaData,
    private val fetchAllHistoricalData: FetchAllHistoricalData,
    private val fetchRemainingData: FetchRemainingData,
    private val backfillLapsData: BackfillLapsData,
    private val backfillStreamsData: BackfillStreamsData,
    private val aiAnalysisService: AiAnalysisService,
    private val periodComparisonService: PeriodComparisonService,
    private val bestEffortService: BestEffortService,
    private val loadService: LoadService,
    private val dailyRecommendationService: DailyRecommendationService,
    private val weeklyPlanningService: WeeklyPlanningService,
    private val trainingRatingService: TrainingRatingService,
    private val garminSync: com.running.garmin.web.GarminSyncView,
    private val garminRepository: com.running.garmin.spi.GarminRepository,
    private val sessionKindService: SessionKindService,
    private val performanceService: PerformanceService,
    private val painService: PainService,
    private val raceGoals: RaceGoalRepository,
    private val predictionLog: PredictionLogRepository,
    private val caps: com.running.tenant.web.TenantCapabilities,
    private val physiologyOverrides: PhysiologyOverrides,
    private val terrainService: TerrainService,
    private val stravaRuns: StravaSyncCoordinator,
    private val pagePrompts: PagePromptService,
) {
    /** Server-side mode guard for the manual Strava routes (design §9.2): a GARMIN-only account never reaches the Strava use cases. */
    private fun withoutStrava(ra: RedirectAttributes): String? {
        if (caps.stravaUsed()) return null
        ra.addFlashAttribute("flashMessage", "Je account gebruikt geen Strava, dus er is niets opgehaald.")
        ra.addFlashAttribute("flashType", "warning")
        return "redirect:/"
    }

    /** One Strava run at a time per tenant: a second click or tab waits instead of duplicating Strava calls. */
    private fun stravaBusy(ra: RedirectAttributes): String {
        ra.addFlashAttribute("flashMessage", "Strava is al bezig met een andere actie. Wacht tot die klaar is en probeer het opnieuw.")
        ra.addFlashAttribute("flashType", "warning")
        return "redirect:/"
    }


    @GetMapping("/")
    fun dashboard(
        model: Model,
        @RequestParam period: String? = null,
        @RequestParam from: String? = null,
        @RequestParam till: String? = null,
        @RequestParam(name = "garminSync", required = false) garminSyncState: String? = null,
        @RequestParam week: String? = null,
        session: HttpSession,
    ): String {
        val allActivities = activityRepository.findAll()
        val allRuns = allActivities.filter { it.type in runTypes }
        val hasToken = caps.stravaUsed() && tokenRepository.get() != null
        val syncStatus = activityRepository.getSyncStatus()

        // One period choice for the whole page (improvement plan 3.1). It survives a reload and a detour through
        // another page: the last choice is kept in the session until the owner picks another one.
        val hasParam = !period.isNullOrBlank()
        val chosen = if (hasParam) PeriodChoice.normalize(period) else (session.getAttribute("period.value") as? String) ?: PeriodChoice.DEFAULT
        val chosenFrom = if (hasParam) from else session.getAttribute("period.from") as? String
        val chosenTill = if (hasParam) till else session.getAttribute("period.till") as? String
        if (hasParam || session.getAttribute("period.value") == null) {
            session.setAttribute("period.value", chosen)
            session.setAttribute("period.from", chosenFrom)
            session.setAttribute("period.till", chosenTill)
        }
        val today = LocalDate.now()
        val range = PeriodChoice.range(chosen, chosenFrom, chosenTill, today)
        val periodQuery = PeriodChoice.query(chosen, chosenFrom, chosenTill)
        val runs = allRuns.filter { range.contains(it) }

        model.addAttribute("title", "Vandaag")
        model.addAttribute("hasToken", hasToken)
        model.addAttribute("stravaUsed", caps.stravaUsed())
        model.addAttribute("garminSyncLine", garminSync.line())
        model.addAttribute("garminSyncPossible", garminSync.possible)
        model.addAttribute("garminSyncRunning", garminSync.running)
        if (garminSyncState == "done") {
            val (msg, type) = garminSync.finishedMessage()
            model.addAttribute("flashMessage", msg)
            model.addAttribute("flashType", type)
        }
        model.addAttribute("hasData", allRuns.isNotEmpty())
        model.addAttribute("periodValue", chosen)
        model.addAttribute("periodFrom", chosenFrom ?: "")
        model.addAttribute("periodTill", chosenTill ?: "")

        if (allRuns.isEmpty()) return "dashboard"

        // One performance report, one snapshot and one basis for the day, the week and the status tiles.
        val performance = performanceService.report()
        val snapshot = loadService.snapshot(perf = performance)
        val basis = dailyRecommendationService.basis(snapshot, performance)
        val advice = dailyRecommendationService.advice(basis)
        val todayPage = DailyAdvicePageBuilder.build(advice)
        // The week strip has its own arrows: they move the strip, not the whole page (improvement plan 3.1).
        val requestedWeek = week?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val week = weeklyPlanningService.plan(snapshot, basis, requestedWeek, 7, WeeklyMode.OPTIMIZE_PLAN, null)
        val weekLink = "/week?week=${week.startDate}&days=7&mode=${WeeklyMode.OPTIMIZE_PLAN.name}"
        val thisMonday = today.with(java.time.DayOfWeek.MONDAY)
        val monthly = if (runs.isEmpty()) emptyList() else periodComparisonService.buildMonthlyTrend(runs)

        // The last run judge by the same training analysis as its page. Shallow: the card needs only the verdict.
        val lastActivity = allRuns.maxByOrNull { it.startDate }
        val rated = lastActivity?.let { trainingRatingService.assessMany(listOf(it.id))[it.id] }

        // Race: the next goal and the frozen predictions the race page logged for that distance.
        val goal = raceGoals.findAll().filter { !it.date.isBefore(today) }.minByOrNull { it.date }
        val predictions = if (goal == null) emptyList() else predictionLog.findAll().filter { kotlin.math.abs(it.distanceMeters - goal.distanceMeters) < 1.0 }

        val garminUsed = caps.mode().usesGarmin
        val hrvDays = snapshot.series.hrv.keys
        val garminTodayMissing = garminUsed && hrvDays.isNotEmpty() && today !in hrvDays &&
            hrvDays.max().isAfter(today.minusDays(7))

        val page = DashboardPageBuilder.build(
            DashboardInput(
                today = today,
                now = java.time.LocalTime.now(),
                periodLabel = PeriodChoice.label(chosen),
                periodDescription = PeriodChoice.describe(chosen, chosenFrom, chosenTill),
                range = range,
                runs = runs,
                todayPage = todayPage,
                advice = advice,
                snapshot = snapshot,
                week = week,
                weekOpenUrl = weekLink,
                weekPrevUrl = "/?week=${week.startDate.minusWeeks(1)}",
                weekNextUrl = if (week.startDate.isBefore(thisMonday)) "/?week=${week.startDate.plusWeeks(1)}" else null,
                fitness = performance.fitness,
                trendDays = performance.windows.trendDays,
                monthly = monthly,
                lastRun = rated,
                lastRunZones = lastActivity?.let { zoneShares(it.id) }.orEmpty(),
                goal = goal,
                predictions = predictions,
                lastSync = syncStatus.lastSyncAt,
                painRecent = painService.recent(today, 7),
                garminTodayMissing = garminTodayMissing,
                syncPossible = garminSync.possible,
                periodQuery = periodQuery,
            ),
        )
        model.addAttribute("d", page)
        return "dashboard"
    }

    /** The heart-rate zones of one run, as the shares of its measured seconds. Empty when there is no stream or no zone set. */
    private fun zoneShares(activityId: Long): List<DashZone> {
        val hr = activityRepository.findStreams(activityId)?.heartrate?.filter { it > 0 } ?: return emptyList()
        if (hr.isEmpty()) return emptyList()
        val garminRows = garminRepository.findHeartRateZones()
        val choice = HrZones.resolveMaxHr(activityRepository.findAll().filter { it.type in runTypes }, garminRows, ZonedDateTime.now(), physiologyOverrides.maxHr())
        val set = physiologyOverrides.hrZoneSet(garminRows, choice, physiologyOverrides.restingHr()) ?: return emptyList()
        val counts = IntArray(5)
        hr.forEach { counts[set.zoneOf(it) - 1]++ }
        val total = counts.sum().toDouble()
        return counts.mapIndexed { i, c ->
            val range = when (i) {
                0 -> "tot ${set.floors[1] - 1} bpm"
                4 -> "vanaf ${set.floors[4]} bpm"
                else -> "${set.floors[i]}–${set.floors[i + 1] - 1} bpm"
            }
            DashZone("Z${i + 1}", c / total * 100, "${(c / 60.0).roundToInt()} min", range)
        }
    }

    @GetMapping("/activities")
    fun activities(
        model: Model,
        @RequestParam period: String? = null,
        @RequestParam from: String? = null,
        @RequestParam till: String? = null,
        @RequestParam type: String? = "all",
        @RequestParam sort: String? = null,
        @RequestParam order: String? = null,
        @RequestParam(name = "q") search: String? = null,
        @RequestParam kind: String? = null,
        @RequestParam(name = "distanceMin") distanceMin: String? = null,
        @RequestParam(name = "distanceMax") distanceMax: String? = null,
        @RequestParam(name = "durationMin") durationMin: String? = null,
        @RequestParam(name = "durationMax") durationMax: String? = null,
        @RequestParam(name = "ids") ids: String? = null,
        @RequestParam(name = "label") label: String? = null,
    ): String {
        val allActivities = activityRepository.findAll()
        // `ids` (from a clicked chart point) selects exactly those trainings and bypasses the other filters.
        val idSet = ids?.split(',')?.mapNotNull { it.trim().toLongOrNull() }?.toSet()?.takeIf { it.isNotEmpty() }
        val candidates = if (idSet != null) {
            allActivities.filter { it.id in idSet }
        } else {
            filterBySearch(
                filterByDistanceAndDuration(filterActivities(allActivities, period, from, till, type), distanceMin, distanceMax, durationMin, durationMax),
                search,
            )
        }
        // The kind of session comes from the laps, exactly as on the Prestaties and Trainingen vergelijken pages.
        // Trail sits in the same filter but is the terrain of the run (manual label first), not a session kind.
        val kinds = if (idSet != null) emptyMap() else sessionKindService.kinds(candidates)
        val trailIds = sessionKindService.trailIds(candidates)
        val wantedKind = sessionKindService.parse(kind)
        val trailOnly = sessionKindService.isTrail(kind)
        val filtered = when {
            trailOnly -> candidates.filter { it.id in trailIds }
            wantedKind == null -> candidates
            else -> candidates.filter { kinds[it.id] == wantedKind }
        }

        val effectiveSort = sort ?: "date"
        val effectiveOrder = order ?: "desc"

        val comparator: Comparator<Activity> = when (effectiveSort) {
            "name" -> compareBy { it.name.lowercase() }
            "type" -> compareBy { it.type }
            "distance" -> compareBy { it.distance }
            "pace" -> compareBy { it.averageSpeed }
            "avgHr" -> compareBy<Activity> { it.averageHeartrate ?: 0f }
            "maxHr" -> compareBy { it.maxHeartrate ?: 0f }
            "cadence" -> compareBy { it.averageCadence ?: 0f }
            "elevation" -> compareBy { it.totalElevationGain }
            "duration" -> compareBy { it.movingTime }
            "sufferScore" -> compareBy<Activity> { it.sufferScore ?: 0 }
            else -> compareBy<Activity> { it.startDate }
        }

        val sorted = if (effectiveOrder == "asc") {
            filtered.sortedWith(comparator)
        } else {
            filtered.sortedWith(comparator.reversed())
        }

        model.addAttribute("activities", sorted.map { toActivityRow(it, kinds[it.id]) })
        model.addAttribute("total", sorted.size)
        model.addAttribute("title", "Trainingen")
        model.addAttribute("currentSort", effectiveSort)
        model.addAttribute("currentOrder", effectiveOrder)
        model.addAttribute("filterDistanceMin", distanceMin ?: "")
        model.addAttribute("filterDistanceMax", distanceMax ?: "")
        model.addAttribute("filterDurationMin", durationMin ?: "")
        model.addAttribute("filterDurationMax", durationMax ?: "")
        model.addAttribute("filterQuery", search?.trim().orEmpty())
        model.addAttribute("filterKind", if (trailOnly) SessionKindService.TRAIL else wantedKind?.name?.lowercase().orEmpty())
        model.addAttribute(
            "kindOptions",
            sessionKindService.options(kinds.values) + listOfNotNull(sessionKindService.trailOption(trailIds.size)),
        )
        // The help of the shared term, plus what Trail in this same filter means (terrain, not the laps).
        model.addAttribute(
            "sessionKindHelp",
            PerformanceGlossary.terms["sessietype"]?.let {
                it.copy(
                    text = it.text + " Trail in dezelfde filter komt uit het terrein van de training " +
                        "(je handmatige label of Strava TrailRun), niet uit je rondes.",
                )
            },
        )
        model.addAttribute("filterIds", idSet?.joinToString(","))
        model.addAttribute("filterLabel", label?.takeIf { it.isNotBlank() }?.take(120))
        model.addAttribute("maxRuns", RunComparison.MAX_RUNS)
        addFilterAttributes(model, period, from, till, type)
        return "activities"
    }

    @GetMapping("/activity/{id}")
    fun activityDetail(@PathVariable id: Long, model: Model): String {
        val activity = activityRepository.findById(id)
            ?: return "redirect:/activities"

        val a = activity
        model.addAttribute("stravaUsed", caps.stravaUsed())
        val stream = activityRepository.findStreams(a.id)
        val detail = mutableMapOf<String, Any>()
        detail["id"] = a.id
        detail["name"] = a.name
        detail["date"] = PerfDates.dayTime(ActivityTime.local(a).toLocalDateTime()) + " (lokale tijd)"
        detail["type"] = displayType(a.type)
        detail["typeClass"] = typeClass(a.type)
        detail["distance"] = Format.km(a.distance)
        detail["pace"] = Format.pace(a.speedMs())
        detail["duration"] = Format.duration(a.movingTime)
        detail["elapsed"] = Format.duration(a.elapsedTime)
        detail["avgHr"] = Format.hr(a.averageHeartrate)
        detail["maxHr"] = Format.hr(a.maxHeartrate)
        detail["cadence"] = Cadence.formatSpm(a.averageCadence, a.type)
        detail["isRun"] = a.isRun()
        detail["elevation"] = if (a.source == "GARMIN") "-" else Format.decimal(a.totalElevationGain.toDouble(), 0, unit = "m")
        // Fastest rolling 1 km from the GPS distance/time stream (elapsed time, GPS-jump filter); unavailable when
        // there is no reliable stream or the activity is shorter than 1 km.
        val fastestKm = bestEffortService.fastestKilometer(a.id)
        detail["fastestKm"] = fastestKm?.let { Format.paceFromSeconds(it) } ?: "Niet beschikbaar"
        // max_speed is m/s: fastest instantaneous pace (Strava, GPS-sensitive), kept as indicative secondary info.
        detail["maxSpeed"] = Format.pace(a.maxSpeed.toDouble())
        detail["avgWatts"] = a.averageWatts?.let { Format.decimal(it.toDouble(), 0, unit = "W") } ?: "-"
        detail["maxWatts"] = a.maxWatts?.let { Format.decimal(it.toDouble(), 0, unit = "W") } ?: "-"
        detail["calories"] = a.calories?.let { Format.decimal(it.toDouble(), 0) } ?: "-"
        detail["sufferScore"] = a.sufferScore?.toString() ?: "-"
        detail["description"] = a.description?.take(500) ?: "-"
        detail["stravaUrl"] = "https://www.strava.com/activities/${a.id}"
        val paceSecondsPerKm = if (a.distance > 0f && a.movingTime > 0) a.movingTime * 1000.0 / a.distance else null
        val windEffect = a.weather?.let { Wind.routeEffect(it, stream?.latlng, a.startLatlng, a.endLatlng, a.movingTime) }
        detail["weather"] = a.weather?.let { WeatherText.summary(it) } ?: ""
        detail["weatherSource"] = a.weather?.let { WeatherText.sourceNote(it) } ?: ""
        detail["windEffect"] = windEffect?.let { WeatherText.windEffect(it, paceSecondsPerKm) } ?: ""
        model.addAttribute("a", detail)
        model.addAttribute(
            "runHeader",
            RunHeaders.of(
                a,
                RunHeaders.OVERVIEW,
                analyse = caps.stravaUsed() && a.isRun(),
                rate = a.isRun(),
                stravaUrl = if (caps.stravaUsed()) "https://www.strava.com/activities/${a.id}" else null,
            ),
        )
        model.addAttribute("title", a.name)
        model.addAttribute("terrainClassification", terrainService.classify(a))
        model.addAttribute("terrainOptions", TerrainPageBuilder.TERRAIN_OPTIONS)
        model.addAttribute("technicalityOptions", TerrainPageBuilder.TECHNICALITY_OPTIONS)

        val laps = activityRepository.findLaps(a.id)
        val elevationPerKm = TerrainClass.elevationPerKm(a, stream)
        model.addAttribute("laps", buildLapRows(laps, a, elevationPerKm))
        model.addAttribute("hasLaps", laps.size > 1)
        model.addAttribute("sessionType", if (laps.size > 1 || a.workoutType == 1) sessionLabel(SessionClassifier.classify(laps, a.workoutType, elevationPerKm, a, PersonalBaselines.of(activityRepository, garminRepository, physiologyOverrides))) else null)

        return "activity"
    }

    @GetMapping("/activity/{id}/export")
    fun exportActivity(@PathVariable id: Long): ResponseEntity<ByteArray> {
        val activity = activityRepository.findById(id)
            ?: return ResponseEntity.notFound().build()
        val laps = activityRepository.findLaps(id)

        val csv = buildString {
            // pace as m:ss per km (the old column held seconds per km under a "min_per_km" header);
            // cadence in steps per minute (both feet); type is an automatic app classification.
            appendLine("lap,distance_m,moving_time_s,pace_min_per_km,avg_hr_bpm,max_hr_bpm,cadence_spm,type_auto")
            val labels = lapLabels(laps, activity)
            laps.forEachIndexed { i, lap ->
                appendLine(listOf(
                    lap.lapIndex,
                    "%.0f".format(Locale.ROOT, lap.distance),
                    lap.movingTime,
                    Format.pace(lap.speedMs(), unit = false),
                    lap.averageHeartrate?.let { Format.hr(it, unit = false) } ?: "",
                    lap.maxHeartrate?.let { Format.hr(it, unit = false) } ?: "",
                    Cadence.toSpm(lap.averageCadence, activity.type)?.let { "%.0f".format(Locale.ROOT, it) } ?: "",
                    labels[i],
                ).joinToString(","))
            }
        }

        val bytes = csv.toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"activity-${id}-intervals.csv\"")
            .contentType(MediaType.parseMediaType("text/csv"))
            .body(bytes)
    }

    data class LapRow(
        val index: Int,
        val distance: String,
        val duration: String,
        val pace: String,
        val avgHr: String,
        val maxHr: String,
        val cadence: String,
        val type: String,
    )

    private fun buildLapRows(laps: List<Lap>, activity: Activity, elevationPerKm: Double = TerrainClass.elevationPerKm(activity)): List<LapRow> {
        val labels = lapLabels(laps, activity, elevationPerKm)
        return laps.mapIndexed { i, lap ->
            LapRow(
                index = i + 1,
                distance = Format.decimal(lap.distance.toDouble(), 0, unit = "m"),
                duration = Format.duration(lap.movingTime),
                pace = Format.pace(lap.speedMs()),
                avgHr = Format.hr(lap.averageHeartrate, unit = false),
                maxHr = Format.hr(lap.maxHeartrate, unit = false),
                cadence = Cadence.formatSpm(lap.averageCadence, activity.type, unit = false),
                type = labels[i],
            )
        }
    }

    /** Automatic (heuristic) role per lap; "-" when there is only one lap. */
    private fun lapLabels(laps: List<Lap>, activity: Activity, elevationPerKm: Double = TerrainClass.elevationPerKm(activity)): List<String> {
        if (laps.size < 2) return laps.map { "-" }
        val kinds = LapClassifier.classify(laps, activity.workoutType, elevationPerKm, PersonalBaselines.of(activityRepository, garminRepository, physiologyOverrides))
        val race = activity.workoutType == 1
        return kinds.map { kind ->
            when {
                kind == LapKind.NOISE -> "ruis"
                race -> "wedstrijd"
                else -> lapKindLabel(kind)
            }
        }
    }

    private fun lapKindLabel(kind: LapKind): String = when (kind) {
        LapKind.REP -> "interval"
        LapKind.FLOAT -> "float/matig"
        LapKind.TEMPO -> "tempo"
        LapKind.EASY -> "rustig/herstel"
        LapKind.NOISE -> "ruis"
    }

    private fun sessionLabel(t: SessionType): String = when (t) {
        SessionType.RACE -> "wedstrijd (volgens Strava)"
        SessionType.INTERVAL -> "intervaltraining"
        SessionType.TEMPO -> "tempo-/progressieblok"
        SessionType.STRIDES -> "rustige loop met versnellingen"
        SessionType.STEADY -> "gelijkmatige loop (geen structuur herkend)"
        SessionType.WALK -> "wandeling of gemengd (wandelen met jogging)"
    }

    @GetMapping("/pbs")
    fun pbs(
        model: Model,
        @RequestParam period: String? = null,
        @RequestParam from: String? = null,
        @RequestParam till: String? = null,
        @RequestParam type: String? = "run",
    ): String {
        val allActivities = activityRepository.findAll()
        val filtered = filterActivities(allActivities, period, from, till, type)
        val runs = filtered.filter { it.type in runTypes }
        val pbs = bestEffortService.personalRecords(runs)
        model.addAttribute("pbs", pbs.records)
        model.addAttribute("pbInfo", pbs)
        model.addAttribute("title", "Records")
        addFilterAttributes(model, period, from, till, type)
        return "pbs"
    }

    @PostMapping("/sync")
    fun sync(ra: RedirectAttributes): String {
        withoutStrava(ra)?.let { return it }
        return when (val run = stravaRuns.run { syncStravaData.execute() }) {
            StravaRun.Busy -> stravaBusy(ra)
            is StravaRun.Done -> {
                val result = run.result
                val type = if (result.errors.isEmpty()) "success" else "warning"
                ra.addFlashAttribute("flashMessage",
                    FlashText.synced(result.newActivities, result.updatedActivities, result.streamsFetched, result.errors.size))
                ra.addFlashAttribute("flashType", type)
                ra.addFlashAttribute("flashErrors", FlashText.friendly(result.errors))
                "redirect:/"
            }
        }
    }

    @PostMapping("/fetch-all")
    fun fetchAll(ra: RedirectAttributes): String {
        withoutStrava(ra)?.let { return it }
        return when (val run = stravaRuns.run { fetchAllHistoricalData.execute() }) {
            StravaRun.Busy -> stravaBusy(ra)
            is StravaRun.Done -> {
                val result = run.result
                val type = if (result.errors.isEmpty()) "success" else "warning"
                ra.addFlashAttribute("flashMessage", FlashText.fetchedAll(result.activitiesFetched, result.errors.size))
                ra.addFlashAttribute("flashType", type)
                ra.addFlashAttribute("flashErrors", FlashText.friendly(result.errors))
                "redirect:/"
            }
        }
    }

    @PostMapping("/fetch-remaining")
    fun fetchRemaining(ra: RedirectAttributes): String {
        withoutStrava(ra)?.let { return it }
        return when (val run = stravaRuns.run { fetchRemainingData.execute() }) {
            StravaRun.Busy -> stravaBusy(ra)
            is StravaRun.Done -> {
                val result = run.result
                val type = if (result.errors.isEmpty()) "success" else "warning"
                ra.addFlashAttribute("flashMessage",
                    FlashText.fetchedRemaining(result.newActivities, result.streamsFetched, result.errors.size))
                ra.addFlashAttribute("flashType", type)
                ra.addFlashAttribute("flashErrors", FlashText.friendly(result.errors))
                "redirect:/"
            }
        }
    }

    @PostMapping("/backfill-streams")
    fun backfillStreams(ra: RedirectAttributes): String {
        withoutStrava(ra)?.let { return it }
        return when (val run = stravaRuns.run { backfillStreamsData.execute() }) {
            StravaRun.Busy -> stravaBusy(ra)
            is StravaRun.Done -> {
                val r = run.result
                val msg = when {
                    r.missing == 0 && r.errors.isEmpty() -> "Elke training heeft al detailmetingen; er viel niets aan te vullen."
                    r.rateLimited -> "Detailmetingen aangevuld voor ${r.fetched} van ${r.missing} trainingen. Strava gaf even geen " +
                        "data meer (limiet bereikt); klik over 15 minuten opnieuw voor de overige ${r.remaining}."
                    r.remaining == 0 -> "Detailmetingen aangevuld voor alle ${r.fetched} trainingen."
                    else -> "Detailmetingen aangevuld voor ${r.fetched} van ${r.missing} trainingen; ${r.remaining} lukte niet. " +
                        "Bij de volgende poging gaat de app daarmee verder."
                }
                ra.addFlashAttribute("flashMessage", msg)
                ra.addFlashAttribute("flashType", if (r.remaining == 0 && r.errors.isEmpty()) "success" else "warning")
                ra.addFlashAttribute("flashErrors", FlashText.friendly(r.errors))
                "redirect:/"
            }
        }
    }

    @PostMapping("/backfill-laps")
    fun backfillLaps(ra: RedirectAttributes): String {
        withoutStrava(ra)?.let { return it }
        return when (val run = stravaRuns.run { backfillLapsData.execute() }) {
            StravaRun.Busy -> stravaBusy(ra)
            is StravaRun.Done -> {
                val result = run.result
                val type = if (result.errors.isEmpty()) "success" else "warning"
                ra.addFlashAttribute("flashMessage",
                    FlashText.lapsChecked(result.checked, result.updated, result.skipped, result.errors.size))
                ra.addFlashAttribute("flashType", type)
                ra.addFlashAttribute("flashErrors", FlashText.friendly(result.errors))
                "redirect:/"
            }
        }
    }

    @GetMapping("/export")
    fun export(): ResponseEntity<ByteArray> {
        val activities = activityRepository.findAll().sortedBy { it.startDate }
        val json = buildString {
            appendLine("{")
            appendLine("  \"exportedAt\": \"${ZonedDateTime.now()}\",")
            appendLine("  \"totalActivities\": ${activities.size},")
            appendLine("  \"activities\": [")
            activities.forEachIndexed { i, a ->
                val streams = activityRepository.findStreams(a.id)
                val pace = Format.pace(a.speedMs(), unit = false).takeIf { it != "-" }
                appendLine("    {")
                appendLine("      \"id\": ${a.id},")
                appendLine("      \"name\": ${jsonStr(a.name)},")
                appendLine("      \"startDate\": ${jsonStr(a.startDate.toString())},")
                appendLine("      \"startDateLocal\": ${jsonStr(ActivityTime.local(a).toLocalDateTime().toString())},")
                appendLine("      \"type\": ${jsonStr(a.type)},")
                appendLine("      \"sportType\": ${jsonStr(a.sportType)},")
                appendLine("      \"timezone\": ${jsonStr(a.timezone)},")
                appendLine("      \"distanceKm\": ${"%.3f".format(Locale.ROOT, a.distance / 1000)},")
                appendLine("      \"movingTimeMin\": ${a.movingTime / 60},")
                appendLine("      \"elapsedTimeMin\": ${a.elapsedTime / 60},")
                appendLine("      \"averagePace\": ${jsonStr(pace)},")
                appendLine("      \"averageSpeedMs\": ${a.averageSpeed},")
                appendLine("      \"maxSpeedMs\": ${a.maxSpeed},")
                appendLine("      \"averageHeartrate\": ${a.averageHeartrate ?: "null"},")
                appendLine("      \"maxHeartrate\": ${a.maxHeartrate ?: "null"},")
                appendLine("      \"averageCadence\": ${a.averageCadence ?: "null"},")
                appendLine("      \"averageCadenceSpm\": ${Cadence.toSpm(a.averageCadence, a.type)?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "null"},")
                appendLine("      \"averageWatts\": ${a.averageWatts ?: "null"},")
                appendLine("      \"maxWatts\": ${a.maxWatts ?: "null"},")
                appendLine("      \"weightedAverageWatts\": ${a.weightedAverageWatts ?: "null"},")
                appendLine("      \"kilojoules\": ${a.kilojoules ?: "null"},")
                appendLine("      \"deviceWatts\": ${a.deviceWatts ?: "null"},")
                appendLine("      \"totalElevationGain\": ${a.totalElevationGain},")
                appendLine("      \"elevHigh\": ${a.elevHigh ?: "null"},")
                appendLine("      \"elevLow\": ${a.elevLow ?: "null"},")
                appendLine("      \"calories\": ${a.calories ?: "null"},")
                appendLine("      \"sufferScore\": ${a.sufferScore ?: "null"},")
                appendLine("      \"description\": ${jsonStr(a.description)},")
                appendLine("      \"gearId\": ${jsonStr(a.gearId)},")
                appendLine("      \"hasHeartrate\": ${a.hasHeartrate},")
                appendLine("      \"isTrainer\": ${a.isTrainer},")
                appendLine("      \"isCommute\": ${a.isCommute},")
                appendLine("      \"workoutType\": ${a.workoutType ?: "null"},")
                appendLaps(this, activityRepository.findLaps(a.id), a)
                appendStreams(this, streams)
                append("    }")
                if (i < activities.size - 1) appendLine(",") else appendLine()
            }
            appendLine("  ]")
            appendLine("}")
        }

        val bytes = json.toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"training-data.json\"")
            .contentType(MediaType.APPLICATION_JSON)
            .body(bytes)
    }

    @GetMapping("/ai")
    fun aiPrompt(model: Model, @RequestParam(name = "herstel", required = false, defaultValue = "false") herstel: Boolean): String {
        model.addAttribute("title", "Vraag AI")
        model.addAttribute("promptIntro", "Deze prompt bevat je recente historiek: de laatste ${AiAnalysisService.RECENT_COUNT} loopactiviteiten plus totalen en weekkilometers van de laatste ${AiAnalysisService.SUMMARY_WEEKS} weken.")
        model.addAttribute("prompt", aiAnalysisService.buildAiPrompt(herstel))
        model.addAttribute("includesRecovery", herstel)
        model.addAttribute("recoveryToggleUrl", if (herstel) "/ai" else "/ai?herstel=true")
        if (herstel) model.addAttribute("downloadUrl", "/ai/download?herstel=true")
        return "ai"
    }

    @GetMapping("/ai/download")
    fun aiPromptDownload(@RequestParam(name = "herstel", required = false, defaultValue = "false") herstel: Boolean): ResponseEntity<ByteArray> {
        val bytes = aiAnalysisService.buildAiPrompt(herstel).toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ai-prompt.txt\"")
            .contentType(MediaType.TEXT_PLAIN)
            .body(bytes)
    }

    @GetMapping("/next-training")
    fun nextTraining(
        model: Model,
        @RequestParam(name = "distanceKm") distanceKm: String? = null,
        @RequestParam(name = "trainingType") trainingType: String? = null,
        @RequestParam(name = "goalRace") goalRace: String? = null,
        @RequestParam(name = "raceDate") raceDate: String? = null,
        @RequestParam(name = "goalTime") goalTime: String? = null,
        @RequestParam(name = "trainingDate") trainingDate: String? = null,
        @RequestParam(name = "date") date: String? = null,
        @RequestParam(name = "notes") notes: String? = null,
    ): String {
        model.addAttribute("title", "Volgende training")
        model.addAttribute("distanceKm", distanceKm ?: "")
        model.addAttribute("trainingType", trainingType ?: "")
        val goal = aiAnalysisService.withNextGoal(NextTrainingParams(goalRace = goalRace, raceDate = raceDate, goalTime = goalTime))
        model.addAttribute("goalRace", goal.goalRace ?: "Geen specifieke doelwedstrijd")
        model.addAttribute("raceDate", goal.raceDate ?: "")
        model.addAttribute("goalTime", goal.goalTime ?: "")
        model.addAttribute("trainingDate", trainingDate ?: date ?: "")
        model.addAttribute("notes", notes ?: "")
        // The same card as on Belasting: what pleads for and against each kind of session today.
        val o = loadService.overview()
        model.addAttribute("todayTypes", LoadPageBuilder.types(o))
        model.addAttribute("todayNote", LoadPageBuilder.readinessNote(o))
        model.addAttribute("g", LoadGlossary.terms)
        return "next-training"
    }

    @GetMapping("/next-training/prompt")
    fun nextTrainingPrompt(
        model: Model,
        @RequestParam(name = "distanceKm") distanceKm: String? = null,
        @RequestParam(name = "trainingType") trainingType: String? = null,
        @RequestParam(name = "goalRace") goalRace: String? = null,
        @RequestParam(name = "raceDate") raceDate: String? = null,
        @RequestParam(name = "goalTime") goalTime: String? = null,
        @RequestParam(name = "trainingDate") trainingDate: String? = null,
        @RequestParam(name = "notes") notes: String? = null,
    ): String {
        model.addAttribute("title", "Volgende training-prompt")
        model.addAttribute("promptIntro", "Deze prompt bevat je recente historiek (laatste ${AiAnalysisService.RECENT_COUNT} loopactiviteiten, totalen van de laatste ${AiAnalysisService.SUMMARY_WEEKS} weken), indien ingevuld je eigen planning van de volgende ${AiAnalysisService.PLAN_LOOKAHEAD_DAYS} dagen (uit Plan bewerken) en de parameters die je invulde.")
        model.addAttribute("prompt", aiAnalysisService.buildNextTrainingPrompt(resolveNextTrainingParams(
            distanceKm, trainingType, goalRace, raceDate, goalTime, trainingDate, notes,
        )))
        model.addAttribute("backUrl", "/next-training")
        model.addAttribute("downloadUrl", buildNextTrainingQuery(
            "/next-training/prompt/download", distanceKm, trainingType, goalRace, raceDate, goalTime, trainingDate, notes,
        ))
        return "ai"
    }

    @GetMapping("/next-training/prompt/download")
    fun nextTrainingPromptDownload(
        @RequestParam(name = "distanceKm") distanceKm: String? = null,
        @RequestParam(name = "trainingType") trainingType: String? = null,
        @RequestParam(name = "goalRace") goalRace: String? = null,
        @RequestParam(name = "raceDate") raceDate: String? = null,
        @RequestParam(name = "goalTime") goalTime: String? = null,
        @RequestParam(name = "trainingDate") trainingDate: String? = null,
        @RequestParam(name = "notes") notes: String? = null,
    ): ResponseEntity<ByteArray> {
        val bytes = aiAnalysisService.buildNextTrainingPrompt(resolveNextTrainingParams(
            distanceKm, trainingType, goalRace, raceDate, goalTime, trainingDate, notes,
        )).toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"volgende-training-prompt.txt\"")
            .contentType(MediaType.TEXT_PLAIN)
            .body(bytes)
    }

    private fun buildNextTrainingQuery(
        path: String,
        distanceKm: String?,
        trainingType: String?,
        goalRace: String?,
        raceDate: String?,
        goalTime: String?,
        trainingDate: String?,
        notes: String?,
    ): String {
        val enc = { v: String -> java.net.URLEncoder.encode(v, "UTF-8") }
        val params = listOfNotNull(
            distanceKm?.takeIf { it.isNotBlank() }?.let { "distanceKm=${enc(it)}" },
            trainingType?.takeIf { it.isNotBlank() }?.let { "trainingType=${enc(it)}" },
            goalRace?.takeIf { it.isNotBlank() }?.let { "goalRace=${enc(it)}" },
            raceDate?.takeIf { it.isNotBlank() }?.let { "raceDate=${enc(it)}" },
            goalTime?.takeIf { it.isNotBlank() }?.let { "goalTime=${enc(it)}" },
            trainingDate?.takeIf { it.isNotBlank() }?.let { "trainingDate=${enc(it)}" },
            notes?.takeIf { it.isNotBlank() }?.let { "notes=${enc(it)}" },
        )
        return if (params.isEmpty()) path else "$path?${params.joinToString("&")}"
    }

    private fun resolveNextTrainingParams(
        distanceKm: String?,
        trainingType: String?,
        goalRace: String?,
        raceDate: String?,
        goalTime: String?,
        trainingDate: String?,
        notes: String?,
    ) = NextTrainingParams(
        distanceKm = distanceKm?.takeIf { it.isNotBlank() }?.replace(",", ".")?.toDoubleOrNull(),
        trainingType = trainingType,
        goalRace = goalRace,
        raceDate = raceDate,
        goalTime = goalTime,
        trainingDate = trainingDate,
        notes = notes,
    )

    /** The old second training list merged into /activities (improvement plan 3.2); the query string goes along. */
    @GetMapping("/rate-training")
    fun rateTraining(request: jakarta.servlet.http.HttpServletRequest): String =
        CoachController.redirect("/activities", request)

    /** The same full page context as the Vraag AI panel on the training page, also for old prompt links. */
    private fun activityPrompt(activityId: Long): String? =
        pagePrompts.build(PromptPage.ACTIVITY, mapOf("activityId" to activityId.toString()))?.text

    @GetMapping("/rate-training/prompt")
    fun rateTrainingPrompt(model: Model, @RequestParam activityId: Long): String {
        val prompt = activityPrompt(activityId)
            ?: return "redirect:/activities"
        model.addAttribute("title", "Training-beoordeling-prompt")
        model.addAttribute("promptIntro", "Deze prompt bevat de gekozen training met al haar rondes/laps, plus de context van deze trainingspagina (belasting, herstel, zones en vergelijkbare trainingen) en, indien ingevuld, je eigen planning van de volgende ${AiAnalysisService.PLAN_LOOKAHEAD_DAYS} dagen en je doelwedstrijden.")
        model.addAttribute("prompt", prompt)
        model.addAttribute("backUrl", "/activities")
        model.addAttribute("downloadUrl", "/rate-training/prompt/download?activityId=$activityId")
        return "ai"
    }

    @GetMapping("/rate-training/{activityId}")
    fun rateTrainingAssessment(model: Model, @PathVariable activityId: Long): String {
        val rated = trainingRatingService.assess(activityId) ?: return "redirect:/activities"
        val a = rated.activity
        val view = TrainingRatingPageBuilder.build(a, rated.assessment)
        model.addAttribute("title", "Beoordeling")
        model.addAttribute("v", view)
        model.addAttribute("activityId", a.id)
        model.addAttribute("activityName", a.name)
        model.addAttribute(
            "runHeader",
            RunHeaders.of(
                a, RunHeaders.RATE, analyse = caps.stravaUsed() && a.isRun(), rate = true,
                stravaUrl = if (caps.stravaUsed()) "https://www.strava.com/activities/${a.id}" else null,
            ),
        )
        model.addAttribute("terrainClassification", terrainService.classify(a))
        model.addAttribute("terrainOptions", TerrainPageBuilder.TERRAIN_OPTIONS)
        model.addAttribute("technicalityOptions", TerrainPageBuilder.TECHNICALITY_OPTIONS)
        model.addAttribute("repHasHr", view.repRows.any { it.hr != "-" })
        model.addAttribute("repHasMaxHr", view.repRows.any { it.maxHr != "-" })
        val glossary = TrainingRatingGlossary.all.map { it.copy(page = "/rate-training/${a.id}") }
        model.addAttribute("glossary", glossary)
        model.addAttribute("g", glossary.associateBy { it.key })
        return "rate-training-detail"
    }

    @GetMapping("/rate-training/prompt/download")
    fun rateTrainingPromptDownload(@RequestParam activityId: Long): ResponseEntity<ByteArray> {
        val prompt = activityPrompt(activityId)
            ?: return ResponseEntity.notFound().build()
        val bytes = prompt.toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"training-beoordeling-$activityId.txt\"")
            .contentType(MediaType.TEXT_PLAIN)
            .body(bytes)
    }

    @GetMapping("/compare")
    fun compare(
        model: Model,
        @RequestParam fromA: String? = null,
        @RequestParam tillA: String? = null,
        @RequestParam fromB: String? = null,
        @RequestParam tillB: String? = null,
    ): String {
        val (a, b) = resolveComparisonRanges(fromA, tillA, fromB, tillB)

        model.addAttribute("title", "Periodes vergelijken")
        model.addAttribute("fromA", a.from.toString())
        model.addAttribute("tillA", a.till.toString())
        model.addAttribute("fromB", b.from.toString())
        model.addAttribute("tillB", b.till.toString())

        val hasData = activityRepository.findAll().isNotEmpty()
        model.addAttribute("hasData", hasData)
        model.addAttribute("customPeriods", listOf(fromA, tillA, fromB, tillB).any { it != null })
        if (!hasData) return "compare"

        val result = periodComparisonService.compare(a, b, labelA = periodLabel("A", a), labelB = periodLabel("B", b))
        model.addAttribute("v", ComparisonPage.of(result))
        model.addAttribute("g", CompareGlossary.terms)
        model.addAttribute(
            "glossary",
            listOfNotNull(
                CompareGlossary.terms["ef"],
                CompareGlossary.terms["periodes"],
                CompareGlossary.terms["oordeel"],
                CompareGlossary.terms["sessietype"],
            ),
        )

        return "compare"
    }

    @GetMapping("/compare/prompt")
    fun comparePrompt(
        model: Model,
        @RequestParam fromA: String? = null,
        @RequestParam tillA: String? = null,
        @RequestParam fromB: String? = null,
        @RequestParam tillB: String? = null,
    ): String {
        val (a, b) = resolveComparisonRanges(fromA, tillA, fromB, tillB)
        model.addAttribute("title", "Vergelijk-prompt")
        model.addAttribute("promptIntro", "Deze prompt bevat de berekende statistieken van de twee gekozen periodes en de indicatie van de app.")
        model.addAttribute("prompt", aiAnalysisService.buildComparisonPrompt(a, b, periodLabel("A", a), periodLabel("B", b)))
        model.addAttribute("downloadUrl", "/compare/prompt/download?fromA=${a.from}&tillA=${a.till}&fromB=${b.from}&tillB=${b.till}")
        model.addAttribute("backUrl", "/compare")
        return "ai"
    }

    @GetMapping("/compare/prompt/download")
    fun comparePromptDownload(
        @RequestParam fromA: String? = null,
        @RequestParam tillA: String? = null,
        @RequestParam fromB: String? = null,
        @RequestParam tillB: String? = null,
    ): ResponseEntity<ByteArray> {
        val (a, b) = resolveComparisonRanges(fromA, tillA, fromB, tillB)
        val bytes = aiAnalysisService.buildComparisonPrompt(a, b, periodLabel("A", a), periodLabel("B", b)).toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"vergelijk-prompt.txt\"")
            .contentType(MediaType.TEXT_PLAIN)
            .body(bytes)
    }

    private fun periodLabel(name: String, r: DateRange): String {
        val from = r.from
        val till = r.till
        return when {
            from != null && till != null -> "Periode $name (${PerfDates.range(from, till)})"
            from != null -> "Periode $name (vanaf ${PerfDates.day(from)})"
            till != null -> "Periode $name (t/m ${PerfDates.day(till)})"
            else -> "Periode $name"
        }
    }

    /** Both bounds inclusive local dates ("t/m"). Defaults: A = 8 to 6 months ago, B = last 2 months. */
    private fun resolveComparisonRanges(fromA: String?, tillA: String?, fromB: String?, tillB: String?): Pair<DateRange, DateRange> {
        val today = LocalDate.now()
        val a = DateRange(parseDate(fromA) ?: today.minusMonths(8), parseDate(tillA) ?: today.minusMonths(6))
        val b = DateRange(parseDate(fromB) ?: today.minusMonths(2), parseDate(tillB) ?: today)
        return a to b
    }

    private fun jsonStr(value: Any?): String {
        return if (value == null) "null" else "\"${value.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")}\""
    }

    private fun appendLaps(sb: StringBuilder, laps: List<Lap>, activity: Activity) {
        if (laps.isEmpty()) {
            sb.appendLine("      \"laps\": [],")
            return
        }
        sb.appendLine("      \"laps\": [")
        val labels = lapLabels(laps, activity)
        laps.forEachIndexed { i, lap ->
            sb.appendLine("        {")
            sb.appendLine("          \"lapIndex\": ${lap.lapIndex},")
            sb.appendLine("          \"name\": ${jsonStr(lap.name)},")
            sb.appendLine("          \"distanceM\": ${lap.distance},")
            sb.appendLine("          \"movingTimeS\": ${lap.movingTime},")
            sb.appendLine("          \"averageSpeedMs\": ${lap.averageSpeed},")
            sb.appendLine("          \"averageHeartrate\": ${lap.averageHeartrate ?: "null"},")
            sb.appendLine("          \"maxHeartrate\": ${lap.maxHeartrate ?: "null"},")
            sb.appendLine("          \"averageCadence\": ${lap.averageCadence ?: "null"},")
            sb.appendLine("          \"typeAuto\": ${jsonStr(labels[i])}")
            sb.append("        }")
            if (i < laps.size - 1) sb.appendLine(",") else sb.appendLine()
        }
        sb.appendLine("      ],")
    }

    private fun appendStreams(sb: StringBuilder, streams: ActivityStream?) {
        if (streams == null) {
            sb.appendLine("      \"streams\": null")
            return
        }
        sb.appendLine("      \"streams\": {")
        sb.appendLine("        \"time\": ${toJsonArray(streams.time)},")
        sb.appendLine("        \"heartrate\": ${toJsonArray(streams.heartrate)},")
        sb.appendLine("        \"cadence\": ${toJsonArray(streams.cadence)},")
        sb.appendLine("        \"altitude\": ${toJsonArray(streams.altitude)},")
        sb.appendLine("        \"velocitySmooth\": ${toJsonArray(streams.velocitySmooth)},")
        sb.appendLine("        \"distance\": ${toJsonArray(streams.distance)},")
        sb.appendLine("        \"gradeSmooth\": ${toJsonArray(streams.gradeSmooth)},")
        sb.appendLine("        \"temp\": ${toJsonArray(streams.temp)}")
        sb.appendLine("      }")
    }

    private fun toJsonArray(list: List<*>?): String {
        if (list == null) return "null"
        return list.joinToString(",", "[", "]")
    }

    private data class ActivityRow(
        val id: Long,
        val name: String,
        val date: String,
        val type: String,
        val typeClass: String,
        /** The recognised kind of session ("interval", "rustig", ...); null for other sports than running. */
        val kind: String?,
        val distance: String,
        val pace: String,
        val avgHr: String,
        val maxHr: String?,
        val cadence: String?,
        val elevation: String?,
        val duration: String,
        val sufferScore: String?,
    )

    private fun toActivityRow(a: Activity, kind: SessionType? = null) = ActivityRow(
        id = a.id,
        name = a.name,
        date = PerfDates.day(ActivityTime.localDate(a)),
        type = displayType(a.type),
        typeClass = typeClass(a.type),
        kind = kind?.let { RunComparisonPage.typeLabel(it) },
        distance = Format.km(a.distance),
        pace = Format.pace(a.speedMs()),
        avgHr = Format.hr(a.averageHeartrate, unit = false),
        maxHr = a.maxHeartrate?.let { Format.hr(it, unit = false) },
        cadence = Cadence.toSpm(a.averageCadence, a.type)?.let { Format.decimal(it, 0) },
        elevation = Format.decimal(a.totalElevationGain.toDouble(), 0, unit = "m"),
        duration = Format.duration(a.movingTime),
        sufferScore = a.sufferScore?.toString(),
    )

    private fun displayType(type: String): String = when (type) {
        "Run" -> "Loop"
        "TrailRun" -> "Trail"
        "VirtualRun" -> "Virtueel"
        "Ride" -> "Fiets"
        "VirtualRide" -> "Virtueel"
        "Swim" -> "Zwem"
        "Walk" -> "Wandeling"
        "Hike" -> "Wandeltocht"
        "WeightTraining" -> "Kracht"
        "EBikeRide" -> "E-bike"
        else -> type
    }

    private fun typeClass(type: String): String = when (type) {
        "Run", "TrailRun", "VirtualRun" -> "run"
        "Ride", "VirtualRide" -> "ride"
        "Swim" -> "swim"
        else -> "other"
    }

    private fun addFilterAttributes(model: Model, period: String?, from: String?, till: String?, type: String?) {
        // The one shared period choice (improvement plan 3.1); an empty value means everything, and old values are
        // shown as the option they are mapped onto so the select never shows a different period than the data.
        model.addAttribute("filterPeriod", period?.takeIf { it.isNotBlank() }?.let { PeriodChoice.normalize(it) } ?: "all")
        model.addAttribute("filterFrom", from ?: "")
        model.addAttribute("filterTill", till ?: "")
        model.addAttribute("filterType", type ?: "")
    }

    private fun filterActivities(
        activities: List<Activity>,
        period: String?,
        from: String?,
        till: String?,
        type: String?,
    ): List<Activity> {
        var result = activities
        val effectiveType = type?.takeIf { it.isNotBlank() } ?: "all"
        result = when (effectiveType) {
            "all" -> result
            "run" -> result.filter { it.type in runTypes }
            "ride" -> result.filter { it.type in listOf("Ride", "VirtualRide") }
            "swim" -> result.filter { it.type == "Swim" }
            "other" -> result.filter { it.type !in listOf("Run", "TrailRun", "VirtualRun", "Ride", "VirtualRide", "Swim") }
            else -> result
        }
        val range = periodRange(period, from, till)
        return result.filter { range.contains(it) }
    }

    /** The shared period choice -> inclusive range of activity-local dates; an empty value means everything. */
    private fun periodRange(period: String?, from: String?, till: String?): DateRange {
        val v = period?.takeIf { it.isNotBlank() } ?: return DateRange.ALL
        return PeriodChoice.range(v, from, till)
    }

    private fun parseDate(v: String?): LocalDate? =
        v?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun filterByDistanceAndDuration(
        activities: List<Activity>,
        distanceMin: String?,
        distanceMax: String?,
        durationMin: String?,
        durationMax: String?,
    ): List<Activity> {
        var result = activities
        val distMin = distanceMin?.takeIf { it.isNotBlank() }?.toFloatOrNull()?.let { it * 1000 }
        val distMax = distanceMax?.takeIf { it.isNotBlank() }?.toFloatOrNull()?.let { it * 1000 }
        val durMin = durationMin?.takeIf { it.isNotBlank() }?.toIntOrNull()?.let { it * 60 }
        val durMax = durationMax?.takeIf { it.isNotBlank() }?.toIntOrNull()?.let { it * 60 }
        if (distMin != null) result = result.filter { it.distance >= distMin }
        if (distMax != null) result = result.filter { it.distance <= distMax }
        if (durMin != null) result = result.filter { it.movingTime >= durMin }
        if (durMax != null) result = result.filter { it.movingTime <= durMax }
        return result
    }

    /**
     * Free-text search on the run name or its date, like the choice list on Trainingen vergelijken. Every word must
     * occur in the name or the date ("interval", "9 dec", "2026-12-09"), case does not matter.
     */
    private fun filterBySearch(activities: List<Activity>, search: String?): List<Activity> {
        val words = search?.trim()?.lowercase()?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
        if (words.isEmpty()) return activities
        return activities.filter { a ->
            val day = ActivityTime.localDate(a)
            val haystack = (a.name + " " + PerfDates.day(day) + " " + PerfDates.dayShort(day) + " " + day).lowercase()
            words.all { haystack.contains(it) }
        }
    }

    companion object {
        val runTypes = listOf("Run", "TrailRun", "VirtualRun")
    }
}
