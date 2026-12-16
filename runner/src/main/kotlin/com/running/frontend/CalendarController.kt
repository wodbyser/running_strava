package com.running.frontend

import com.running.analysis.CalendarPageBuilder
import com.running.analysis.CalendarService
import com.running.analysis.PlanGlossary
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.LocalDate
import java.time.YearMonth

/**
 * The month view over the weekly plan and the runs (improvement plan 2.5). Read only: it reuses the plan rows,
 * the load analysis and the daily advisor, writes nothing and never moves a missed session. Editing stays on /plan.
 */
@Controller
class CalendarController(
    private val service: CalendarService,
) {
    @GetMapping("/calendar")
    fun month(
        model: Model,
        @RequestParam(name = "month", required = false) month: String?,
        @RequestParam(name = "day", required = false) day: String?,
    ): String {
        val requested = parseMonth(month)
        val calendar = service.month(requested)
        val requestedDay = parseDate(day)
        val selected = requestedDay?.takeIf { d -> calendar.day(d)?.inMonth == true }
            ?: calendar.day(calendar.today)?.takeIf { it.inMonth }?.date
        model.addAttribute("title", "Maand")
        model.addAttribute("v", CalendarPageBuilder.build(calendar, selected))
        model.addAttribute("g", PlanGlossary.terms)
        model.addAttribute("glossary", PlanGlossary.forPage("/calendar"))
        model.addAttribute("rangeInvalid", !month.isNullOrBlank() && requested == null)
        return "calendar"
    }

    private fun parseMonth(value: String?): YearMonth? =
        value?.takeIf { it.isNotBlank() }?.let { runCatching { YearMonth.parse(it.trim()) }.getOrNull() }

    private fun parseDate(value: String?): LocalDate? =
        value?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }
}
