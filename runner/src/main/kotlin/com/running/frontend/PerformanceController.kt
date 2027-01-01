package com.running.frontend

import com.running.analysis.PerformanceGlossary
import com.running.analysis.ElevationAssessments
import com.running.analysis.ElevationText
import com.running.analysis.TerrainPageBuilder
import com.running.analysis.TerrainSettings
import com.running.analysis.TerrainService
import com.running.strava.analysis.terrain.TerrainGap
import org.springframework.web.bind.annotation.PostMapping
import com.running.analysis.PerformancePageBuilder
import com.running.analysis.PerformanceReport
import com.fasterxml.jackson.annotation.JsonUnwrapped
import com.running.analysis.PerformanceService
import com.running.analysis.PerformanceText
import com.running.analysis.PerformanceWindows
import com.running.analysis.PeriodComparisonService
import com.running.analysis.CmpSort
import com.running.analysis.DeviationPageBuilder
import com.running.analysis.DeviationService
import com.running.analysis.RunPageBuilder
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.isRun
import com.running.strava.analysis.performance.RunComparison
import com.running.strava.spi.ActivityRepository
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.util.UriComponentsBuilder

/** Read only pages. Everything is computed on demand from stored Strava data; nothing is written. */
@Controller
class PerformanceController(
    private val service: PerformanceService,
    private val deviations: DeviationService,
    private val comparison: PeriodComparisonService,
    private val activityRepository: ActivityRepository,
    private val markers: ChartMarkers,
    private val terrain: TerrainSettings,
    private val elevation: ElevationAssessments,
    private val terrainService: TerrainService,
    private val caps: com.running.tenant.web.TenantCapabilities,
) {

    data class PerformanceData(
        @get:JsonUnwrapped val report: PerformanceReport,
        val charts: Map<String, Any?>,
        val evo: Map<String, Any?>,
    )

    private data class PeriodSelection(val period: String, val range: DateRange, val days: Int)

    private fun select(params: Map<String, String>): PeriodSelection {
        val period = params["period"]?.takeIf { it.isNotBlank() } ?: "all"
        val range = PeriodChoice.range(period, params["from"], params["till"])
        val today = java.time.LocalDate.now()
        val from = range.from ?: today.minusYears(10)
        val till = range.till ?: today
        val days = java.time.temporal.ChronoUnit.DAYS.between(from, till).toInt().coerceIn(1, 3650)
        return PeriodSelection(period, range, days)
    }

    @GetMapping("/performance")
    fun overview(model: Model, @RequestParam params: Map<String, String>): String {
        val zones = params["zones"]?.takeIf { it.isNotBlank() }
        // The period you are looking at (improvement plan 3.3) is one choice above the page and sets every calculation
        // window. A section adjusted by hand keeps its own value; those live in the folded "Instellingen".
        val sel = select(params)
        val period = sel.period
        val periodRange = sel.range
        val periodDays = sel.days
        val baseWindows = PerformanceWindows.forPeriod(periodDays)
        val w = PerformanceWindows.from(params, baseWindows)
        val r = service.report(zones, w)
        model.addAttribute("title", "Prestaties")
        model.addAttribute("intro", PerformanceText.INTRO)
        model.addAttribute("safety", PerformanceText.SAFETY)
        model.addAttribute("association", PerformanceText.ASSOCIATION)
        model.addAttribute("p", PerformancePageBuilder.build(r))
        model.addAttribute("g", PerformanceGlossary.terms)
        model.addAttribute("glossary", PerformanceGlossary.all)
        model.addAttribute("zonesParam", zones ?: "")
        model.addAttribute("w", w)
        model.addAttribute("wv", w.values)
        // The period's own default per window: the hint in every form says "standaard" against this, not against
        // the static fallback, so the default Alles view does not show 365 days with "(standaard 90)".
        model.addAttribute("wBase", baseWindows.values)
        model.addAttribute("spec", PerformanceWindows.SPEC_BY_KEY)
        // The shared period filter (fragments :: rangeFilter) at the top of the page.
        model.addAttribute("periodValue", PeriodChoice.normalize(period))
        model.addAttribute("periodFrom", params["from"]?.takeIf { it.isNotBlank() })
        model.addAttribute("periodTill", params["till"]?.takeIf { it.isNotBlank() })
        model.addAttribute("periodText", PeriodChoice.describe(period, params["from"], params["till"]))
        // Hidden fields per period form: every other choice the user made, so changing one period keeps the rest.
        val periodKeep = buildMap {
            put("period", PeriodChoice.normalize(period))
            params["from"]?.takeIf { it.isNotBlank() }?.let { put("from", it) }
            params["till"]?.takeIf { it.isNotBlank() }?.let { put("till", it) }
        }
        val changed = w.changedAgainst(baseWindows)
        val keep = changed.mapValues { it.value.toString() } + (zones?.let { mapOf("zones" to it) } ?: emptyMap()) + periodKeep
        model.addAttribute("keep", keep)
        model.addAttribute("windowsChanged", changed.isNotEmpty())
        model.addAttribute("resetUrl", url((zones?.let { mapOf("zones" to it) } ?: emptyMap()) + periodKeep))
        model.addAttribute("zoneUrls", listOf("" to "Standaard", "garmin" to "Garmin", "app" to "App-schatting").map { (k, label) ->
            Triple(k, label, url(changed.mapValues { it.value.toString() } + periodKeep + if (k.isEmpty()) emptyMap() else mapOf("zones" to k)))
        })
        // The runs the app found deviating: their chart point gets a ring and opens the explanation (3.3).
        model.addAttribute("deviatingIds", deviations.deviatingIds())
        // Shared markers on every time axis (improvement plan 3.3): the races you marked on Strava and the pain you
        // logged. The same two lists feed the same plugin on every chart, so they never drift apart per page.
        model.addAttribute("raceMarkers", markers.races())
        model.addAttribute("painMarkers", markers.pain())
        // "Rustig en intervallen per maand" (improvement plan 3.1): the evolution chart that used to live on the
        // dashboard. It follows the page's own viewing period, and the switch in front of it compares with the
        // period of the same length just before it (3.3).
        model.addAttribute("evo", evo(periodRange, periodDays))
        model.addAttribute("version", r.algorithmVersion)
        return "performance"
    }

    @GetMapping("/performance/run/{id}")
    fun run(
        model: Model,
        @PathVariable id: Long,
        @RequestParam(required = false) zones: String?,
        @RequestParam(required = false) days: String?,
        @RequestParam(required = false) cmpSort: String?,
        @RequestParam(required = false) wind: Boolean?,
    ): String {
        val showWind = wind == true
        val d = days?.trim()?.toIntOrNull()?.coerceIn(PerformanceService.MIN_TYPICAL_DAYS, PerformanceService.MAX_TYPICAL_DAYS)
            ?: PerformanceService.DEFAULT_TYPICAL_DAYS
        val sort = cmpSort?.let { runCatching { CmpSort.valueOf(it.uppercase()) }.getOrNull() } ?: CmpSort.SIMILARITY
        val r = service.runReport(id, zones, d) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Run niet gevonden")
        model.addAttribute("title", "Analyse")
        model.addAttribute("safety", PerformanceText.SAFETY)
        model.addAttribute("association", PerformanceText.ASSOCIATION)
        model.addAttribute("a", r.run)
        val activity = activityRepository.findById(id)
        activity?.let { a ->
            model.addAttribute(
                "runHeader",
                RunHeaders.of(
                    a, RunHeaders.ANALYSE, analyse = true, rate = a.isRun(),
                    stravaUrl = if (caps.stravaUsed()) "https://www.strava.com/activities/${a.id}" else null,
                ),
            )
            model.addAttribute("terrainClassification", terrainService.classify(a))
            model.addAttribute("terrainOptions", TerrainPageBuilder.TERRAIN_OPTIONS)
            model.addAttribute("technicalityOptions", TerrainPageBuilder.TECHNICALITY_OPTIONS)
        }
        val page = RunPageBuilder.build(r, sort, service::sportOf, showWind)
        model.addAttribute("v", page)
        model.addAttribute("cmpHasEf", page.cmpRows.any { it.ef != PerformanceText.NO_MEASUREMENT })
        model.addAttribute("cmpHasDrift", page.cmpRows.any { it.drift != PerformanceText.NO_MEASUREMENT })
        model.addAttribute("cmpTooFew", page.cmpRows.size in 1..2)
        val elev = if (terrain.enabled()) activity?.let {
            ElevationText.view(
                id, elevation.of(it).assessment, terrain.ignored(id), true,
                TerrainGap.blocksGap(terrainService.classify(it)),
            )
        } else null
        model.addAttribute("elev", elev)
        model.addAttribute("why", deviations.explain(id)?.takeIf { it.deviating }?.let(DeviationPageBuilder::why))
        model.addAttribute("g", PerformanceGlossary.terms)
        model.addAttribute("cmp", r.comparable)
        model.addAttribute("maxRuns", RunComparison.MAX_RUNS)
        model.addAttribute("days", d)
        model.addAttribute("defaultDays", PerformanceService.DEFAULT_TYPICAL_DAYS)
        model.addAttribute("minDays", PerformanceService.MIN_TYPICAL_DAYS)
        model.addAttribute("maxDays", PerformanceService.MAX_TYPICAL_DAYS)
        model.addAttribute("zonesParam", zones ?: "")
        val keep = listOfNotNull(
            zones?.takeIf { it.isNotBlank() }?.let { "zones" to it },
            days?.takeIf { it.isNotBlank() && it.trim().toIntOrNull() != null }?.let { "days" to it },
            "true".takeIf { showWind }?.let { "wind" to it },
        ).toMap()
        model.addAttribute("cmpSortUrls", CmpSort.entries.associate { s ->
            s.name.lowercase() to (runUrl(id, keep + ("cmpSort" to s.name.lowercase())) + "#h-cmp")
        })
        return "performance-run"
    }

    /** The "Ignore elevation correction" override of one run. Only a preference: the run's data and ordinary EF are untouched. */
    @PostMapping("/performance/run/{id}/elevation-ignore")
    fun ignoreElevation(@PathVariable id: Long, @RequestParam(defaultValue = "true") ignore: Boolean): String {
        activityRepository.findById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Run niet gevonden")
        terrain.setIgnored(id, ignore)
        return "redirect:/performance/run/$id#h-elev"
    }

    /**
     * Only the explanation card of one training, for the panel next to a deviating chart point (improvement plan 3.3).
     * The same fragment and the same analysis as the analysis page: this route adds no new reasoning.
     */
    @GetMapping("/performance/run/{id}/why")
    fun why(@PathVariable id: Long, model: Model): String {
        val explanation = deviations.explain(id)?.takeIf { it.deviating }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Deze training wijkt niet af of bestaat niet")
        model.addAttribute("why", DeviationPageBuilder.why(explanation))
        model.addAttribute("runId", id)
        return "why-run"
    }

    @GetMapping("/performance/data")
    @ResponseBody
    fun data(@RequestParam params: Map<String, String>): PerformanceData {
        val sel = select(params)
        val baseWindows = PerformanceWindows.forPeriod(sel.days)
        val w = PerformanceWindows.from(params, baseWindows)
        val report = service.report(params["zones"]?.takeIf { it.isNotBlank() }, w)
        val periodRange = sel.range
        return PerformanceData(report, PerformancePageBuilder.build(report).charts, evo(periodRange, sel.days))
    }

    /** The evolution chart and the same-length period before it, for one viewing period. */
    private fun evo(periodRange: DateRange, periodDays: Int): Map<String, Any?> {
        val today = java.time.LocalDate.now()
        val evoWindow = periodRange
        val evoRuns = activityRepository.findAll().filter { it.isRun() && evoWindow.contains(it) }
        val evo = comparison.buildMonthlyTrend(evoRuns)
        val evoDays = if (evoWindow.from == null) periodDays.toLong()
            else (java.time.temporal.ChronoUnit.DAYS.between(evoWindow.from, evoWindow.till ?: today) + 1).coerceAtLeast(1)
        val evoStart = evoWindow.from ?: today.minusDays(evoDays - 1)
        val prevWindow = DateRange(evoStart.minusDays(evoDays), evoStart.minusDays(1))
        val prev = comparison.buildMonthlyTrend(activityRepository.findAll().filter { it.isRun() && prevWindow.contains(it) })
        return linkedMapOf(
            "months" to evo.map { it.month },
            "easyEf" to evo.map { it.easyEf },
            "intervalEf" to evo.map { it.intervalEf },
            "easyRunCount" to evo.map { it.easyRunCount },
            "intervalRepCount" to evo.map { it.intervalRepCount },
            "intervalSessionCount" to evo.map { it.intervalSessionCount },
            "easyIds" to evo.map { it.easyRunIds },
            "intervalIds" to evo.map { it.intervalSessionIds },
            "prevEasyEf" to prev.map { it.easyEf },
            "prevIntervalEf" to prev.map { it.intervalEf },
        )
    }

    private fun runUrl(id: Long, params: Map<String, String>): String {
        val b = UriComponentsBuilder.fromPath("/performance/run/$id")
        params.forEach { (k, v) -> b.queryParam(k, v) }
        return b.encode().build().toUriString()
    }

    private fun url(params: Map<String, String>): String {
        val b = UriComponentsBuilder.fromPath("/performance")
        params.forEach { (k, v) -> b.queryParam(k, v) }
        return b.encode().build().toUriString()
    }
}
