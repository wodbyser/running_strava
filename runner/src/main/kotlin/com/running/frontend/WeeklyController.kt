package com.running.frontend

import com.running.analysis.AiAnalysisService
import com.running.analysis.PerfDates
import com.running.analysis.PlanService
import com.running.analysis.WeeklyPageBuilder
import com.running.analysis.WeeklyPlanningService
import com.running.coach.WhatIf
import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlan
import com.running.coach.WeeklyPlanner
import com.running.plan.PlannedKind
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * The weekly planner (improvement plan 2.8). The page computes everything on demand: the deterministic week comes from
 * [WeeklyPlanningService] and the daily advisor inside it. Only the owner's own plan and the "kan niet"-markering are
 * written, through the existing plan storage. A what-if is a pure query parameter and writes nothing.
 */
@Controller
class WeeklyController(
    private val service: WeeklyPlanningService,
    private val planService: PlanService,
    private val aiAnalysisService: AiAnalysisService,
) {
    @GetMapping("/week")
    fun week(
        model: Model,
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "days", required = false) days: String?,
        @RequestParam(name = "mode", required = false) mode: String?,
        @RequestParam(name = "whatIfDate", required = false) whatIfDate: String?,
        @RequestParam(name = "whatIfKind", required = false) whatIfKind: String?,
        @RequestParam(name = "whatIfKm", required = false) whatIfKm: String?,
    ): String {
        val requested = parseDate(week)
        val start = service.weekStart(requested)
        val count = parseDays(days)
        val weeklyMode = parseMode(mode)
        val whatIf = parseWhatIf(whatIfDate, whatIfKind, whatIfKm)
        val base = service.plan(start, count, weeklyMode, null)
        val plan = if (whatIf == null) base else service.plan(start, count, weeklyMode, whatIf)
        model.addAttribute("title", "Week")
        model.addAttribute("v", WeeklyPageBuilder.build(plan, whatIf, if (whatIf == null) null else base))
        model.addAttribute("kinds", PlannedKind.entries)
        model.addAttribute("whatIfKind", whatIf?.kind?.name)
        model.addAttribute("rangeInvalid", !week.isNullOrBlank() && requested == null)
        return "week"
    }

    @GetMapping("/week/data")
    @ResponseBody
    fun data(
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "days", required = false) days: String?,
        @RequestParam(name = "mode", required = false) mode: String?,
        @RequestParam(name = "whatIfDate", required = false) whatIfDate: String?,
        @RequestParam(name = "whatIfKind", required = false) whatIfKind: String?,
        @RequestParam(name = "whatIfKm", required = false) whatIfKm: String?,
    ): WeeklyPlan {
        val start = service.weekStart(parseDate(week))
        return service.plan(start, parseDays(days), parseMode(mode), parseWhatIf(whatIfDate, whatIfKind, whatIfKm))
    }

    @PostMapping("/week/what-if")
    fun whatIf(
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "days", required = false) days: String?,
        @RequestParam(name = "mode", required = false) mode: String?,
        @RequestParam(name = "date", required = false) date: String?,
        @RequestParam(name = "kind", required = false) kind: String?,
        @RequestParam(name = "km", required = false) km: String?,
        ra: RedirectAttributes,
    ): String {
        val start = service.weekStart(parseDate(week))
        val count = parseDays(days)
        val weeklyMode = parseMode(mode)
        val redirect = "redirect:/week?" + viewQuery(start, count, weeklyMode)
        val day = parseDate(date)
        val parsed = PlannedKind.parse(kind)
        if (day == null || parsed == null) {
            ra.addFlashAttribute("flashMessage", "Kies een dag en een trainingstype voor de wat-als-vraag.")
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }
        val distance = parseKm(km)
        return "$redirect&whatIfDate=$day&whatIfKind=${parsed.name}" + (distance?.let { "&whatIfKm=$it" } ?: "")
    }

    @PostMapping("/week/unavailable")
    fun unavailable(
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "days", required = false) days: String?,
        @RequestParam(name = "mode", required = false) mode: String?,
        @RequestParam(name = "date", required = false) date: String?,
        @RequestParam(name = "value", required = false) value: String?,
        ra: RedirectAttributes,
    ): String {
        val start = service.weekStart(parseDate(week))
        val count = parseDays(days)
        val weeklyMode = parseMode(mode)
        val redirect = "redirect:/week?" + viewQuery(start, count, weeklyMode) + "#dagen"
        val day = parseDate(date)
        if (day == null) {
            ra.addFlashAttribute("flashMessage", "Die dag begrijp ik niet.")
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }
        val on = value == "true"
        val existing = planService.plansBetween(day, day).firstOrNull()
        if (!on && existing?.note != WeeklyPlanner.UNAVAILABLE_NOTE) {
            ra.addFlashAttribute("flashMessage", "Die dag stond niet als \"kan niet\" gemarkeerd.")
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }
        val weekStart = day.with(DayOfWeek.MONDAY)
        val result = if (on) {
            planService.saveWeek(
                weekStart,
                listOf(
                    PlanService.PlanRow(
                        date = day,
                        kind = PlannedKind.REST,
                        distanceKm = null,
                        rawDistance = "",
                        note = WeeklyPlanner.UNAVAILABLE_NOTE,
                    ),
                ),
            )
        } else {
            planService.saveWeek(
                weekStart,
                listOf(PlanService.PlanRow(day, null, null, "", null)),
            )
        }
        if (result.errors.isNotEmpty()) {
            ra.addFlashAttribute("flashMessage", result.errors.first())
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }
        ra.addFlashAttribute(
            "flashMessage",
            if (on) "Genoteerd: je kunt op ${PerfDates.dayLong(day)} niet lopen."
            else "De dag is weer beschikbaar.",
        )
        ra.addFlashAttribute("flashType", "success")
        return redirect
    }

    @PostMapping("/week/plan")
    fun save(
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "days", required = false) days: String?,
        @RequestParam(name = "mode", required = false) mode: String?,
        @RequestParam(name = "date", required = false) date: String?,
        @RequestParam(name = "kind", required = false) kind: String?,
        @RequestParam(name = "km", required = false) km: String?,
        ra: RedirectAttributes,
    ): String {
        val start = service.weekStart(parseDate(week))
        val count = parseDays(days)
        val weeklyMode = parseMode(mode)
        val redirect = "redirect:/week?" + viewQuery(start, count, weeklyMode) + "#dagen"
        val day = parseDate(date)
        val parsed = PlannedKind.parse(kind)
        if (day == null) {
            ra.addFlashAttribute("flashMessage", "Die dag begrijp ik niet.")
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }
        val rawKm = km?.trim().orEmpty()
        val distance = parseKm(rawKm)
        if (parsed != null && !parsed.isRest && rawKm.isNotBlank() && distance == null) {
            ra.addFlashAttribute("flashMessage", "De afstand van die dag begrijp ik niet.")
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }
        val result = planService.saveWeek(
            day.with(DayOfWeek.MONDAY),
            listOf(
                PlanService.PlanRow(
                    date = day,
                    kind = parsed,
                    distanceKm = if (parsed != null && !parsed.isRest) distance else null,
                    rawDistance = rawKm,
                    note = null,
                ),
            ),
        )
        if (result.errors.isNotEmpty()) {
            ra.addFlashAttribute("flashMessage", result.errors.first())
            ra.addFlashAttribute("flashType", "error")
            return redirect
        }
        ra.addFlashAttribute(
            "flashMessage",
            if (parsed == null) "De planning van die dag is leeggemaakt."
            else "Opgeslagen in je eigen planning: ${parsed.label.lowercase()}.",
        )
        ra.addFlashAttribute("flashType", "success")
        return redirect
    }

    @GetMapping("/week/prompt")
    fun prompt(
        model: Model,
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "days", required = false) days: String?,
        @RequestParam(name = "mode", required = false) mode: String?,
    ): String {
        val start = service.weekStart(parseDate(week))
        val plan = service.plan(start, parseDays(days), parseMode(mode), null)
        model.addAttribute("title", "Week - uitleg")
        model.addAttribute(
            "promptIntro",
            "Deze prompt bevat de week die de app al heeft bepaald, met de redenen per dag. De AI legt alleen uit " +
                "waarom deze verdeling past; ze mag de trainingen niet verzwaren of vervangen.",
        )
        model.addAttribute("prompt", aiAnalysisService.buildWeeklyPlanPrompt(plan))
        model.addAttribute("backUrl", "/week?week=$start&days=${parseDays(days)}&mode=${parseMode(mode).name}")
        model.addAttribute("downloadUrl", "/week/prompt/download?week=$start&days=${parseDays(days)}&mode=${parseMode(mode).name}")
        return "ai"
    }

    @GetMapping("/week/prompt/download")
    fun download(
        @RequestParam(name = "week", required = false) week: String?,
        @RequestParam(name = "days", required = false) days: String?,
        @RequestParam(name = "mode", required = false) mode: String?,
    ): ResponseEntity<ByteArray> {
        val start = service.weekStart(parseDate(week))
        val plan = service.plan(start, parseDays(days), parseMode(mode), null)
        val bytes = aiAnalysisService.buildWeeklyPlanPrompt(plan).toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"weekplanning.txt\"")
            .contentType(MediaType.TEXT_PLAIN)
            .body(bytes)
    }

    // ------------------------------------------------------------------ parameters

    private fun parseDate(value: String?): LocalDate? =
        value?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }

    private fun parseDays(value: String?): Int {
        val requested = value?.trim()?.toIntOrNull() ?: WeeklyPlanner.WEEK_DAYS
        return if (requested >= WeeklyPlanner.EXTENDED_DAYS) WeeklyPlanner.EXTENDED_DAYS else WeeklyPlanner.WEEK_DAYS
    }

    private fun parseMode(value: String?): WeeklyMode =
        WeeklyMode.entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: WeeklyMode.OPTIMIZE_PLAN

    private fun parseKm(value: String?): Double? =
        value?.trim()?.replace(',', '.')?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it in 0.1..200.0 }

    private fun parseWhatIf(date: String?, kind: String?, km: String?): WhatIf? {
        val day = parseDate(date) ?: return null
        val parsed = PlannedKind.parse(kind) ?: return null
        return WhatIf(day, parsed, parseKm(km))
    }

    private fun viewQuery(week: LocalDate, days: Int, mode: WeeklyMode): String =
        "week=$week&days=$days&mode=${mode.name}"
}

