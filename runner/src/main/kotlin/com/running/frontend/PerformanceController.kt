package com.running.frontend

import com.running.analysis.PerformanceGlossary
import com.running.analysis.PerformancePageBuilder
import com.running.analysis.PerformanceReport
import com.running.analysis.PerformanceService
import com.running.analysis.PerformanceText
import com.running.analysis.PerformanceWindows
import com.running.analysis.PeriodComparisonService
import com.running.analysis.CmpSort
import com.running.analysis.DeviationPageBuilder
import com.running.analysis.DeviationService
import com.running.analysis.RunPageBuilder
import com.running.strava.analysis.DateRange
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
) {

    @GetMapping("/performance")
    fun overview(model: Model, @RequestParam params: Map<String, String>): String {
        val zones = params["zones"]?.takeIf { it.isNotBlank() }
        // A click on the Conditie tile on the dashboard carries its period along. Then the evolution chart shows
        // exactly that window, instead of its own one-year default (improvement plan 3.1).
        val periodFromDashboard = params["period"]?.takeIf { it.isNotBlank() && !params.containsKey("evo") }
        val evoRange = periodFromDashboard?.let { PeriodChoice.range(it, params["from"], params["till"]) }
        val evoDays = evoRange?.let {
            val from = it.from ?: java.time.LocalDate.now().minusYears(3)
            val till = it.till ?: java.time.LocalDate.now()
            (java.time.temporal.ChronoUnit.DAYS.between(from, till) + 1).toInt().coerceIn(7, 1095)
        }
        val w = PerformanceWindows.from(params).let { if (evoDays != null) it.copy(evolutionDays = evoDays) else it }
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
        // Hidden fields per period form: every other choice the user made, so changing one period keeps the rest.
        val keep = w.changed.mapValues { it.value.toString() } + (zones?.let { mapOf("zones" to it) } ?: emptyMap())
        model.addAttribute("keep", keep)
        model.addAttribute("windowsChanged", w.changed.isNotEmpty())
        model.addAttribute("resetUrl", url(zones?.let { mapOf("zones" to it) } ?: emptyMap()))
        model.addAttribute("zoneUrls", listOf("" to "Standaard", "garmin" to "Garmin", "app" to "App-schatting").map { (k, label) ->
            Triple(k, label, url(w.changed.mapValues { it.value.toString() } + if (k.isEmpty()) emptyMap() else mapOf("zones" to k)))
        })
        // "Rustig en intervallen per maand" (improvement plan 3.1): the evolution chart that used to live on the
        // dashboard. It follows this page's own window, or the dashboard period when the user came from a tile.
        val today = java.time.LocalDate.now()
        val evoWindow = evoRange ?: DateRange(today.minusDays(w.evolutionDays.toLong()), today)
        val evo = comparison.buildMonthlyTrend(activityRepository.findAll().filter { it.isRun() && evoWindow.contains(it) })
        model.addAttribute("evoFromDashboard", periodFromDashboard != null)
        model.addAttribute("evoPeriodText", periodFromDashboard?.let { PeriodChoice.describe(it, params["from"], params["till"]) })
        model.addAttribute("evoMonths", evo.map { it.month })
        model.addAttribute("evoEasyEf", evo.map { it.easyEf })
        model.addAttribute("evoIntervalEf", evo.map { it.intervalEf })
        model.addAttribute("evoEasyRunCount", evo.map { it.easyRunCount })
        model.addAttribute("evoIntervalRepCount", evo.map { it.intervalRepCount })
        model.addAttribute("evoIntervalSessionCount", evo.map { it.intervalSessionCount })
        model.addAttribute("evoEasyIds", evo.map { it.easyRunIds })
        model.addAttribute("evoIntervalIds", evo.map { it.intervalSessionIds })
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
