package com.running.frontend

import com.running.analysis.PerformanceGlossary
import com.running.analysis.PerformancePageBuilder
import com.running.analysis.PerformanceReport
import com.running.analysis.PerformanceService
import com.running.analysis.PerformanceText
import com.running.analysis.PerformanceWindows
import com.running.analysis.PeriodComparisonService
import com.running.analysis.PainService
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
    private val painService: PainService,
) {

    @GetMapping("/performance")
    fun overview(model: Model, @RequestParam params: Map<String, String>): String {
        val zones = params["zones"]?.takeIf { it.isNotBlank() }
        // The period you are looking at (improvement plan 3.3) is one choice above the page and sets every calculation
        // window. A section adjusted by hand keeps its own value; those live in the folded "Instellingen".
        val period = params["period"]?.takeIf { it.isNotBlank() } ?: "all"
        val periodRange = PeriodChoice.range(period, params["from"], params["till"])
        val periodDays = periodRange.let {
            val from = it.from ?: java.time.LocalDate.now().minusYears(10)
            val till = it.till ?: java.time.LocalDate.now()
            (java.time.temporal.ChronoUnit.DAYS.between(from, till) + 1).toInt().coerceIn(1, 3650)
        }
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
        model.addAttribute("raceMarkers", activityRepository.findAll()
            .filter { it.isRun() && it.workoutType == 1 }
            .map { mapOf("date" to ActivityTime.localDate(it).toString(), "label" to it.name) })
        model.addAttribute("painMarkers", painService.between(java.time.LocalDate.now().minusYears(5), java.time.LocalDate.now())
            .map { mapOf("date" to it.date.toString(), "value" to it.severity, "id" to it.id) })
        // "Rustig en intervallen per maand" (improvement plan 3.1): the evolution chart that used to live on the
        // dashboard. It follows the page's own viewing period, and the switch in front of it compares with the
        // period of the same length just before it (3.3).
        val today = java.time.LocalDate.now()
        val evoWindow = periodRange ?: DateRange(today.minusDays(w.evolutionDays.toLong()), today)
        val evoRuns = activityRepository.findAll().filter { it.isRun() && evoWindow.contains(it) }
        val evo = comparison.buildMonthlyTrend(evoRuns)
        model.addAttribute("evoPeriodText", period?.let { PeriodChoice.describe(it, params["from"], params["till"]) })
        model.addAttribute("evoMonths", evo.map { it.month })
        model.addAttribute("evoEasyEf", evo.map { it.easyEf })
        model.addAttribute("evoIntervalEf", evo.map { it.intervalEf })
        model.addAttribute("evoEasyRunCount", evo.map { it.easyRunCount })
        model.addAttribute("evoIntervalRepCount", evo.map { it.intervalRepCount })
        model.addAttribute("evoIntervalSessionCount", evo.map { it.intervalSessionCount })
        model.addAttribute("evoEasyIds", evo.map { it.easyRunIds })
        model.addAttribute("evoIntervalIds", evo.map { it.intervalSessionIds })
        // The same-length period before this one, for the grey comparison line.
        val evoDays = if (evoWindow.from == null) periodDays.toLong()
            else (java.time.temporal.ChronoUnit.DAYS.between(evoWindow.from, evoWindow.till ?: today) + 1).coerceAtLeast(1)
        val evoStart = evoWindow.from ?: today.minusDays(evoDays - 1)
        val prevWindow = DateRange(evoStart.minusDays(evoDays), evoStart.minusDays(1))
        val prev = comparison.buildMonthlyTrend(activityRepository.findAll().filter { it.isRun() && prevWindow.contains(it) })
        model.addAttribute("evoPrevEasyEf", prev.map { it.easyEf })
        model.addAttribute("evoPrevIntervalEf", prev.map { it.intervalEf })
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
    ): String {
        val d = days?.trim()?.toIntOrNull()?.coerceIn(PerformanceService.MIN_TYPICAL_DAYS, PerformanceService.MAX_TYPICAL_DAYS)
            ?: PerformanceService.DEFAULT_TYPICAL_DAYS
        val sort = cmpSort?.let { runCatching { CmpSort.valueOf(it.uppercase()) }.getOrNull() } ?: CmpSort.SIMILARITY
        val r = service.runReport(id, zones, d) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Run niet gevonden")
        model.addAttribute("title", "Analyse")
        model.addAttribute("safety", PerformanceText.SAFETY)
        model.addAttribute("association", PerformanceText.ASSOCIATION)
        model.addAttribute("a", r.run)
        activityRepository.findById(id)?.let { activity ->
            model.addAttribute(
                "runHeader",
                RunHeaders.of(activity, RunHeaders.ANALYSE, analyse = true, rate = activity.isRun()),
            )
        }
        model.addAttribute("v", RunPageBuilder.build(r, sort, service::sportOf))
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
        ).toMap()
        model.addAttribute("cmpSortUrls", CmpSort.entries.associate { s ->
            s.name.lowercase() to (runUrl(id, keep + ("cmpSort" to s.name.lowercase())) + "#h-cmp")
        })
        return "performance-run"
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
    fun data(@RequestParam params: Map<String, String>): PerformanceReport =
        service.report(params["zones"]?.takeIf { it.isNotBlank() }, PerformanceWindows.from(params))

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
