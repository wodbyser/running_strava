package com.running.frontend

import com.running.analysis.PerfDates
import com.running.analysis.PlanGlossary
import com.running.analysis.PlanPageBuilder
import com.running.analysis.PlanService
import com.running.analysis.PlanText
import com.running.plan.PlanTargetPace
import com.running.plan.PlannedKind
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.LocalDate

/**
 * Weekly plan: the only place on this page that writes is the plan itself (POST). Everything else is computed on
 * demand from the stored plan and the training history.
 */
@Controller
class PlanController(
    private val service: PlanService,
) {
    @GetMapping("/plan")
    fun plan(
        model: Model,
        @RequestParam(name = "week", required = false) week: String?,
    ): String {
        val requested = parseDate(week)
        val report = service.week(requested)
        val view = PlanPageBuilder.build(report)
        model.addAttribute("title", "Weekplanning")
        model.addAttribute("intro", PlanText.INTRO)
        model.addAttribute("safety", PlanText.SAFETY)
        model.addAttribute("v", view)
        model.addAttribute("g", PlanGlossary.terms)
        model.addAttribute("glossary", PlanGlossary.forPage("/plan"))
        model.addAttribute("rangeInvalid", !week.isNullOrBlank() && requested == null)
        return "plan"
    }

    @PostMapping("/plan/save")
    fun save(
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "date", required = false) dates: List<String>?,
        @RequestParam(name = "kind", required = false) kinds: List<String>?,
        @RequestParam(name = "km", required = false) kms: List<String>?,
        @RequestParam(name = "pace", required = false) paces: List<String>?,
        @RequestParam(name = "note", required = false) notes: List<String>?,
        ra: RedirectAttributes,
    ): String {
        val start = parseDate(week)?.with(java.time.DayOfWeek.MONDAY) ?: service.weekStart(null)
        val redirect = "redirect:/plan?week=$start#dagen"
        val unknownKind = (dates?.indices ?: IntRange.EMPTY).any { i ->
            val raw = kinds?.getOrNull(i)?.trim()
            !raw.isNullOrEmpty() && PlannedKind.parse(raw) == null
        }
        if (unknownKind) {
            ra.addFlashAttribute("flashMessage", "Een van de gekozen trainingstypes begrijp ik niet. Kies een type uit de lijst.")
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }

        val rows = dates.orEmpty().mapIndexedNotNull { i, rawDate ->
            val date = parseDate(rawDate) ?: return@mapIndexedNotNull null
            val rawKm = kms?.getOrNull(i)?.trim().orEmpty()
            val rawPace = paces?.getOrNull(i)?.trim().orEmpty()
            PlanService.PlanRow(
                date = date,
                kind = PlannedKind.parse(kinds?.getOrNull(i)),
                distanceKm = rawKm.replace(',', '.').toDoubleOrNull(),
                rawDistance = rawKm,
                note = notes?.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() }?.take(200),
                targetPaceSecondsPerKm = PlanTargetPace.parse(rawPace),
                rawTargetPace = rawPace,
            )
        }

        val result = service.saveWeek(start, rows)
        if (result.errors.isNotEmpty()) {
            ra.addFlashAttribute("flashMessage", result.errors.first())
            ra.addFlashAttribute("flashType", "error")
            ra.addFlashAttribute("flashErrors", result.errors.drop(1).take(5))
            return redirect
        }
        val message = buildString {
            append("Weekplanning opgeslagen")
            if (result.saved > 0) append(": ${result.saved} ${if (result.saved == 1) "dag" else "dagen"} gepland")
            if (result.removed > 0) {
                append(if (result.saved > 0) ", " else ": ")
                append("${result.removed} ${if (result.removed == 1) "dag" else "dagen"} leeggemaakt")
            }
            append(".")
        }
        ra.addFlashAttribute("flashMessage", message)
        ra.addFlashAttribute("flashType", "success")
        return redirect
    }

    private fun parseDate(value: String?): LocalDate? =
        value?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }
}
