package com.running.frontend

import com.running.analysis.PlanGlossary
import com.running.analysis.PlanPageBuilder
import com.running.analysis.PlanService
import com.running.analysis.PlanText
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
        model.addAttribute("title", "Plan bewerken")
        model.addAttribute("intro", PlanText.INTRO)
        model.addAttribute("safety", PlanText.SAFETY)
        model.addAttribute("v", view)
        model.addAttribute("g", PlanGlossary.terms)
        model.addAttribute("glossary", PlanGlossary.forPage("/plan"))
        model.addAttribute("rangeInvalid", !week.isNullOrBlank() && requested == null)
        // The plan form shows the save result at the #dagen anchor instead of at the top of the page.
        model.addAttribute("hideFlash", true)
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
        @RequestParam(name = "form", required = false) forms: List<String>?,
        @RequestParam(name = "steps", required = false) steps: List<String>?,
        @RequestParam(name = "blockRepeat", required = false) blockRepeat: List<String>?,
        @RequestParam(name = "paceFast", required = false) paceFast: List<String>?,
        @RequestParam(name = "paceSlow", required = false) paceSlow: List<String>?,
        ra: RedirectAttributes,
    ): String {
        val start = parseDate(week)?.with(java.time.DayOfWeek.MONDAY) ?: service.weekStart(null)
        val redirect = "redirect:/plan?week=$start#dagen"
        val rows = dates.orEmpty().mapIndexedNotNull { i, rawDate ->
            val date = parseDate(rawDate) ?: return@mapIndexedNotNull null
            PlanService.PlanDayInput(
                date = date,
                kind = kinds?.getOrNull(i),
                distance = kms?.getOrNull(i),
                note = notes?.getOrNull(i),
                form = forms?.getOrNull(i),
                steps = steps?.getOrNull(i),
                blockRepeat = blockRepeat?.getOrNull(i),
                paceFast = paceFast?.getOrNull(i),
                paceSlow = paceSlow?.getOrNull(i),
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
            append("Plan opgeslagen")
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
