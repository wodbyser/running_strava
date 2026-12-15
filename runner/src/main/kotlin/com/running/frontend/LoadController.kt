package com.running.frontend

import com.running.analysis.LoadGlossary
import com.running.analysis.LoadOverview
import com.running.analysis.LoadPageBuilder
import com.running.analysis.LoadResponse
import com.running.analysis.LoadResponsePageBuilder
import com.running.analysis.LoadService
import com.running.analysis.LoadText
import com.running.analysis.LoadWindowSettings
import com.running.analysis.PainService
import com.running.load.LoadWindows
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.util.UriComponentsBuilder
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Read only pages. Everything is computed on demand from stored data; nothing is written. */
@Controller
class LoadController(
    private val service: LoadService,
    private val painService: PainService,
    private val markers: ChartMarkers,
) {

    data class LoadData(val overview: LoadOverview, val response: LoadResponse, val charts: Map<String, Any?>)

    @GetMapping("/load")
    fun overview(model: Model, @RequestParam params: Map<String, String>): String {
        // The period you look at (improvement plan 3.3) sets how many days the charts show. A "chart" window typed in by
        // hand under "Instellingen voor deze berekening" keeps winning, so one choice never silently undoes the other.
        val explicit = LoadWindowSettings.from(params)
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val w = windows(params, explicit, period)
        val o = service.overview(w)
        val pain = o.days.firstOrNull()?.let { painService.between(it.date, o.today) }.orEmpty()
        model.addAttribute("title", "Belasting")
        model.addAttribute("intro", LoadText.INTRO)
        model.addAttribute("safety", LoadText.SAFETY)
        model.addAttribute("p", LoadPageBuilder.build(o, pain))
        model.addAttribute("g", LoadGlossary.terms)
        model.addAttribute("glossary", LoadGlossary.forPage("/load"))
        windowModel(model, w, "/load")
        // Hidden fields of every form: what the user chose by hand, plus the period, never the days derived from it.
        val keep = LoadWindowSettings.changed(explicit).filterKeys { it != "chart" || !params["chart"].isNullOrBlank() }
            .mapValues { it.value.toString() } + listOfNotNull(
            params["period"]?.takeIf { it.isNotBlank() }?.let { "period" to period },
            params["from"]?.takeIf { it.isNotBlank() }?.let { "from" to it },
            params["till"]?.takeIf { it.isNotBlank() }?.let { "till" to it },
        )
        model.addAttribute("keep", keep)
        model.addAttribute("periodKeep", keep.filterKeys { it !in setOf("period", "from", "till") })
        model.addAttribute("windowsChanged", keep.keys.any { it !in setOf("period", "from", "till") })
        model.addAttribute("periodValue", period)
        model.addAttribute("periodFrom", params["from"]?.takeIf { it.isNotBlank() })
        model.addAttribute("periodTill", params["till"]?.takeIf { it.isNotBlank() })
        model.addAttribute("raceMarkers", markers.races())
        model.addAttribute("painMarkers", markers.pain())
        model.addAttribute("otherPage", url("/load/response", w))
        model.addAttribute("version", o.algorithmVersion)
        return "load"
    }

    @GetMapping("/load/response")
    fun response(model: Model, @RequestParam params: Map<String, String>): String {
        val w = LoadWindowSettings.from(params)
        val r = service.response(w)
        model.addAttribute("title", "Reactie op training")
        model.addAttribute("intro", LoadText.INTRO_RESPONSE)
        model.addAttribute("safety", LoadText.SAFETY)
        model.addAttribute("p", LoadResponsePageBuilder.build(r))
        model.addAttribute("g", LoadGlossary.terms)
        model.addAttribute("glossary", LoadGlossary.forPage("/load/response"))
        windowModel(model, w, "/load/response")
        model.addAttribute("otherPage", url("/load", w))
        model.addAttribute("version", r.algorithmVersion)
        return "load-response"
    }

    @GetMapping("/load/data")
    @ResponseBody
    fun data(@RequestParam params: Map<String, String>): LoadData {
        val (o, r) = service.both(windows(params, LoadWindowSettings.from(params), null))
        val pain = o.days.firstOrNull()?.let { painService.between(it.date, o.today) }.orEmpty()
        return LoadData(o, r, LoadPageBuilder.charts(o, pain))
    }

    /** The calculation windows for this request: the period sets the chart window unless the user typed `chart`. */
    private fun windows(params: Map<String, String>, explicit: LoadWindows, periodValue: String?): LoadWindows {
        val period = periodValue ?: PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val chartSpec = LoadWindowSettings.SPEC_BY_KEY.getValue("chart")
        val range = PeriodChoice.range(period, params["from"], params["till"])
        val periodDays = range.from?.let { (ChronoUnit.DAYS.between(it, LocalDate.now()) + 1).toInt() } ?: chartSpec.max
        return if (params["chart"].isNullOrBlank()) explicit.copy(chartDays = periodDays.coerceIn(chartSpec.min, chartSpec.max)) else explicit
    }

    private fun windowModel(model: Model, w: LoadWindows, path: String) {
        val changed = LoadWindowSettings.changed(w)
        model.addAttribute("spec", LoadWindowSettings.SPEC_BY_KEY)
        model.addAttribute("wv", LoadWindowSettings.values(w))
        model.addAttribute("keep", changed.mapValues { it.value.toString() })
        model.addAttribute("windowsChanged", changed.isNotEmpty())
        model.addAttribute("resetUrl", path)
        model.addAttribute("formAction", path)
    }

    private fun url(path: String, w: LoadWindows): String {
        val b = UriComponentsBuilder.fromPath(path)
        LoadWindowSettings.changed(w).forEach { (k, v) -> b.queryParam(k, v) }
        return b.encode().build().toUriString()
    }

    private companion object {
        /** The charts always showed about half a year; that stays the starting point. */
        const val DEFAULT_PERIOD = "6m"
    }
}
