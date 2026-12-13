package com.running.frontend

import com.running.analysis.PainGlossary
import com.running.analysis.PainPageBuilder
import com.running.analysis.PainService
import com.running.analysis.PainText
import com.running.analysis.PainWindowSettings
import com.running.analysis.PerfDates
import com.running.pain.PainSpot
import com.running.pain.PainTrend
import com.running.pain.PainWhen
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * The pain journal (#64). The page reads everything on demand; the only writes are one log and one delete, both POST.
 * Everything the app says about the days around a log stays descriptive: no diagnosis and no injury prediction.
 */
@Controller
class PainController(private val service: PainService) {

    @GetMapping("/pain")
    fun page(model: Model, @RequestParam params: Map<String, String>): String {
        // The period you look at (improvement plan 3.3) is the number of days the journal and the chart show. A "days"
        // value from an old link or from the log form still works and is shown as a custom period from that day on.
        val spec = PainWindowSettings.SPEC_BY_KEY.getValue("days")
        val today = LocalDate.now()
        val explicitDays = params["days"]?.trim()?.toIntOrNull()?.coerceIn(spec.min, spec.max)
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: if (explicitDays != null) "custom" else DEFAULT_PERIOD)
        val from = params["from"]?.takeIf { it.isNotBlank() }
            ?: if (explicitDays != null && params["period"].isNullOrBlank()) today.minusDays(explicitDays - 1L).toString() else null
        val range = PeriodChoice.range(period, from, null, today)
        val days = if (explicitDays != null && params["period"].isNullOrBlank()) explicitDays
        else (range.from?.let { ChronoUnit.DAYS.between(it, today) + 1 }?.toInt() ?: spec.max).coerceIn(spec.min, spec.max)
        val report = service.report(days)
        val changed = if (days != spec.default) mapOf("days" to days.toString()) else emptyMap()
        model.addAttribute("title", "Klachten")
        model.addAttribute("intro", PainText.INTRO)
        model.addAttribute("safety", PainText.SAFETY)
        model.addAttribute("rule", PainText.RULE)
        model.addAttribute("formHelp", PainText.FORM_HELP)
        model.addAttribute("p", PainPageBuilder.build(report))
        model.addAttribute("g", PainGlossary.terms)
        model.addAttribute("glossary", PainGlossary.forPage("/pain"))
        model.addAttribute("spec", PainWindowSettings.SPEC_BY_KEY)
        model.addAttribute("wv", PainWindowSettings.values(days))
        model.addAttribute("keep", changed)
        model.addAttribute("periodValue", period)
        model.addAttribute("periodFrom", from)
        model.addAttribute("periodTill", null)
        model.addAttribute("windowsChanged", false)
        model.addAttribute("resetUrl", "/pain")
        model.addAttribute("formAction", "/pain")
        return "pain"
    }

    @PostMapping("/pain/log")
    fun log(
        @RequestParam(name = "date", required = false) rawDate: String?,
        @RequestParam(name = "spot", required = false) rawSpot: String?,
        @RequestParam(name = "severity", required = false) rawSeverity: String?,
        @RequestParam(name = "trend", required = false) rawTrend: String?,
        @RequestParam(name = "when", required = false) rawWhen: String?,
        @RequestParam(name = "note", required = false) note: String?,
        @RequestParam(name = "days", required = false) rawDays: String?,
        ra: RedirectAttributes,
    ): String {
        val days = PainWindowSettings.from(mapOf("days" to rawDays))
        val redirect = "redirect:/pain?days=$days#log"
        val date = rawDate?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val spot = PainSpot.parse(rawSpot)
        val severity = rawSeverity?.trim()?.toIntOrNull()
        val trend = PainTrend.parse(rawTrend)
        val whenItHurts = PainWhen.parse(rawWhen)

        val errors = mutableListOf<String>()
        if (!rawTrend.isNullOrBlank() && trend == null) errors += "De keuze bij 'gaat het beter' begrijp ik niet."
        if (!rawWhen.isNullOrBlank() && whenItHurts == null) errors += "De keuze bij 'wanneer' begrijp ik niet."
        if (rawSeverity != null && rawSeverity.isNotBlank() && severity == null) {
            errors += "Vul de pijn in als een heel getal van 0 tot 10."
        }
        if (errors.isNotEmpty()) {
            return flashError(ra, redirect, errors)
        }

        val result = service.log(date, spot, severity, trend, whenItHurts, note)
        if (!result.ok) return flashError(ra, redirect, result.errors)

        val saved = result.entry!!
        ra.addFlashAttribute("flashMessage", "Pijn gelogd: ${saved.spot.label}, ${saved.severity} van 10 op ${PerfDates.day(saved.date)}.")
        ra.addFlashAttribute("flashType", "success")
        return redirect
    }

    @PostMapping("/pain/{id}/delete")
    fun delete(
        @PathVariable id: Long,
        @RequestParam(name = "days", required = false) rawDays: String?,
        ra: RedirectAttributes,
    ): String {
        val days = PainWindowSettings.from(mapOf("days" to rawDays))
        service.delete(id)
        ra.addFlashAttribute("flashMessage", "De log is verwijderd.")
        ra.addFlashAttribute("flashType", "success")
        return "redirect:/pain?days=$days#logs"
    }

    private fun flashError(ra: RedirectAttributes, redirect: String, errors: List<String>): String {
        val messages = errors.ifEmpty { listOf("De log kon niet worden opgeslagen.") }
        ra.addFlashAttribute("flashMessage", messages.first())
        ra.addFlashAttribute("flashType", "error")
        ra.addFlashAttribute("flashErrors", messages.drop(1).take(5))
        return redirect
    }

    private companion object {
        const val DEFAULT_PERIOD = "3m"
    }
}
