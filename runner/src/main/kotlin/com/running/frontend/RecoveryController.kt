package com.running.frontend

import com.running.analysis.PerfDates
import com.running.analysis.RecoveryGlossary
import com.running.analysis.RecoveryService
import com.running.analysis.RecoveryText
import com.running.analysis.RecoveryViewBuilder
import com.running.analysis.RecoveryWindowSettings
import org.springframework.web.util.UriComponentsBuilder
import com.running.config.GarminProperties
import com.running.garmin.adapter.GarminStartOutcome
import com.running.garmin.adapter.GarminSyncCoordinator
import com.running.garmin.recovery.PeriodAnalysis
import com.running.garmin.recovery.PeriodKind
import com.running.garmin.recovery.RecoveryWindows
import com.fasterxml.jackson.annotation.JsonUnwrapped
import com.running.garmin.recovery.RecoveryReport
import com.running.garmin.web.GarminSyncView
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Read only views, plus one POST that starts a Garmin sync (same coordinator and lock as `POST /garmin/sync`). */
@Controller
class RecoveryController(
    private val recoveryService: RecoveryService,
    private val properties: GarminProperties,
    private val coordinator: GarminSyncCoordinator,
    private val garminSync: GarminSyncView,
    private val markers: ChartMarkers,
) {

    data class RecoveryData(
        @get:JsonUnwrapped val report: RecoveryReport,
        val charts: Map<String, Any?>,
        val chartDays: Int,
    )

    /** The chart window follows the period of the day page unless the user typed a `chart` window by hand. */
    private fun windowsForDay(params: Map<String, String>, explicit: RecoveryWindows, day: LocalDate): RecoveryWindows {
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val chartSpec = RecoveryWindowSettings.SPEC_BY_KEY.getValue("chart")
        val periodFrom = PeriodChoice.range(period, params["from"], params["till"], day).from
        val periodDays = periodFrom?.let { (ChronoUnit.DAYS.between(it, day) + 1).toInt() } ?: chartSpec.max
        return if (params["chart"].isNullOrBlank()) explicit.copy(chartDays = periodDays.coerceIn(chartSpec.min, chartSpec.max)) else explicit
    }

    @GetMapping("/recovery")
    fun recovery(
        model: Model,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate?,
        @RequestParam(required = false, defaultValue = "day") view: String,
        @RequestParam(name = "garminSync", required = false) garminSyncState: String?,
        @RequestParam params: Map<String, String>,
    ): String {
        if (garminSyncState == "done") {
            val (msg, type) = garminSync.finishedMessage()
            model.addAttribute("flashMessage", msg)
            model.addAttribute("flashType", type)
        }
        // The period you look at (improvement plan 3.3) sets how many days the day charts show. A "chart" window typed in
        // by hand under "Instellingen voor deze berekening" keeps winning, so one choice never silently undoes the other.
        val explicit = RecoveryWindowSettings.from(params)
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val (defaultDay, fellBack) = recoveryService.defaultDate()
        val periodTill = params["till"]?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val day = date ?: periodTill?.takeIf { period == "custom" && !it.isAfter(recoveryService.today()) } ?: defaultDay
        val w = windowsForDay(params, explicit, day)
        val periodParams = listOfNotNull(
            params["period"]?.takeIf { it.isNotBlank() }?.let { "period" to period },
            params["from"]?.takeIf { it.isNotBlank() }?.let { "from" to it },
            params["till"]?.takeIf { it.isNotBlank() }?.let { "till" to it },
        ).toMap()
        val typed = RecoveryWindowSettings.changed(explicit).filterKeys { it != "chart" || !params["chart"].isNullOrBlank() }
            .mapValues { it.value.toString() }
        val changed = typed + periodParams
        val kind = when (view) { "week" -> PeriodKind.WEEK; "month" -> PeriodKind.MONTH; else -> null }
        model.addAttribute("title", "Herstel")
        val viewMode = view.takeIf { it == "week" || it == "month" } ?: "day"
        model.addAttribute("viewMode", viewMode)
        model.addAttribute("dateValue", day.toString())
        fun url(v: String, d: String?, windows: Map<String, String> = changed): String {
            val b = UriComponentsBuilder.fromPath("/recovery").queryParam("view", v)
            d?.let { b.queryParam("date", it) }
            windows.forEach { (k, x) -> b.queryParam(k, x) }
            return b.encode().build().toUriString()
        }
        model.addAttribute("viewUrls", listOf("day" to "Dag", "week" to "Week", "month" to "Maand").map { (k, l) -> Triple(k, l, url(k, day.toString())) })
        model.addAttribute("formAction", "/recovery")
        model.addAttribute("wv", RecoveryWindowSettings.values(w))
        model.addAttribute("spec", RecoveryWindowSettings.SPEC_BY_KEY)
        model.addAttribute("keep", changed + mapOf("view" to viewMode, "date" to day.toString()))
        model.addAttribute("windowKeep", changed)
        model.addAttribute("periodKeep", typed + mapOf("view" to viewMode, "date" to day.toString()))
        model.addAttribute("windowsChanged", typed.isNotEmpty())
        model.addAttribute("periodValue", period)
        model.addAttribute("periodFrom", params["from"]?.takeIf { it.isNotBlank() })
        model.addAttribute("periodTill", params["till"]?.takeIf { it.isNotBlank() })
        model.addAttribute("raceMarkers", markers.races())
        model.addAttribute("painMarkers", markers.pain())
        model.addAttribute("resetUrl", url(viewMode, day.toString(), emptyMap()))
        model.addAttribute("rw", w)
        model.addAttribute("syncLine", garminSync.line())
        model.addAttribute("garminSyncRunning", garminSync.running)
        model.addAttribute("syncPossible", garminSync.possible)
        model.addAttribute("fellBackNote", if (date == null && fellBack) "Voor vandaag zijn er nog geen Garmin-gegevens (de synchronisatie liep nog niet). Je ziet de laatste dag met data: ${PerfDates.dayLong(day)}." else null)
        model.addAttribute("legend", RecoveryText.ESTIMATE_LEGEND)
        model.addAttribute("safety", RecoveryText.SAFETY)
        model.addAttribute("g", RecoveryGlossary.terms)
        model.addAttribute("glossary", RecoveryGlossary.all)

        if (kind != null) {
            val period = recoveryService.periodReport(kind, day, w)
            model.addAttribute("period", RecoveryText.periodPage(period, properties.recovery.sleepTargetMinutes))
            model.addAttribute("v", RecoveryViewBuilder.period(period, properties.recovery.sleepTargetMinutes))
            // A week view is a window of 7 days, a month view of 30: step one whole window, also at the edges of the month.
            val step = PeriodAnalysis.windowDays(kind).toLong()
            model.addAttribute("prevUrl", url(viewMode, period.from.minusDays(1).toString()))
            val next = period.to.plusDays(step).coerceAtMost(recoveryService.today())
            model.addAttribute("nextUrl", next.takeIf { it.isAfter(period.to) }?.let { url(viewMode, it.toString()) })
            return "recovery"
        }

        val report = recoveryService.report(day, w)
        model.addAttribute("page", RecoveryText.page(report, properties.recovery.sleepTargetMinutes))
        model.addAttribute("v", RecoveryViewBuilder.day(report, properties.recovery.sleepTargetMinutes))
        model.addAttribute("prevUrl", url(viewMode, day.minusDays(1).toString()))
        model.addAttribute("nextUrl", day.plusDays(1).takeIf { !it.isAfter(recoveryService.today()) }?.let { url(viewMode, it.toString()) })
        return "recovery"
    }

    @GetMapping("/recovery/data")
    @ResponseBody
    fun data(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate?,
        @RequestParam params: Map<String, String>,
    ): RecoveryData {
        val explicit = RecoveryWindowSettings.from(params)
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val periodTill = params["till"]?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val day = date ?: periodTill?.takeIf { period == "custom" && !it.isAfter(recoveryService.today()) } ?: recoveryService.defaultDate().first
        val w = windowsForDay(params, explicit, day)
        val report = recoveryService.report(day, w)
        val view = RecoveryViewBuilder.day(report, properties.recovery.sleepTargetMinutes)
        return RecoveryData(report, view.charts, w.chartDays)
    }

    @PostMapping("/recovery/garmin-update")
    fun update(ra: RedirectAttributes, @RequestParam(required = false) back: String?): String {
        val (msg, type) = when (coordinator.startSync()) {
            GarminStartOutcome.STARTED -> "Garmin-synchronisatie gestart. De pagina ververst vanzelf als het klaar is." to "success"
            GarminStartOutcome.BUSY -> "Er loopt al een synchronisatie. Er is geen nieuwe gestart." to "warning"
            GarminStartOutcome.DISABLED -> "Garmin-synchronisatie staat uit in de instellingen." to "warning"
            GarminStartOutcome.NOT_CONFIGURED -> "Geen Garmin-sleutel ingesteld: er is niets gestart." to "error"
        }
        ra.addFlashAttribute("flashMessage", msg)
        ra.addFlashAttribute("flashType", type)
        return when (back) {
            "dashboard" -> "redirect:/"
            // The sync buttons moved from the dashboard to Instellingen, block "Gegevens" (improvement plan 3.1).
            "settings" -> "redirect:/settings"
            else -> "redirect:/recovery"
        }
    }

    private companion object {
        const val DEFAULT_PERIOD = "3m"
    }
}
