package com.running.frontend

import com.running.analysis.CoachService
import com.running.analysis.PhysiologyOverrides
import com.running.analysis.PhysiologyPageBuilder
import com.running.analysis.PhysiologyService
import com.running.physiology.Physiology
import com.running.physiology.PhysiologyParameter
import com.running.physiology.ZoneMethod
import com.running.plan.PlanTargetPace
import com.running.strava.analysis.isRun
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import kotlin.math.roundToInt

/**
 * The physiological parameters (improvement plan 2.4): max HR, resting HR, lactate-threshold HR and critical speed,
 * each with its source, date, reliability and a manual override. The override is the point of the page: a wrong
 * automatic value must be correctable in one place, and every analysis asks the same policy.
 */
@Controller
class PhysiologyController(
    private val service: PhysiologyService,
    private val overrides: PhysiologyOverrides,
    private val activityRepository: ActivityRepository,
    private val coachService: CoachService,
) {
    @GetMapping("/physiology")
    fun page(model: Model): String {
        val snapshot = service.snapshot()
        model.addAttribute("title", "Profiel en zones")
        model.addAttribute("p", PhysiologyPageBuilder.build(snapshot))
        val runs = activityRepository.findAll().filter { it.isRun() }
        if (runs.isNotEmpty()) model.addAttribute("runnerProfile", coachService.runnerProfile(runs))
        return "physiology"
    }

    @PostMapping("/physiology/override")
    fun override(
        @RequestParam(name = "parameter", required = false) rawParameter: String?,
        @RequestParam(name = "value", required = false) rawValue: String?,
        ra: RedirectAttributes,
    ): String {
        val parameter = PhysiologyParameter.entries.firstOrNull { it.name == rawParameter?.trim()?.uppercase() }
            ?: return error(ra, "De parameter is niet bekend.")
        val value = parse(parameter, rawValue)
        if (value == null || !Physiology.isValid(parameter, value)) {
            return error(
                ra,
                "Vul voor ${parameter.label.lowercase()} een waarde in tussen ${Physiology.rangeText(parameter)}.",
            )
        }
        val saved = overrides.save(parameter, value)
        ra.addFlashAttribute(
            "flashMessage",
            "${parameter.label} handmatig ingesteld op ${display(parameter, saved.value)}. " + effect(parameter),
        )
        ra.addFlashAttribute("flashType", "success")
        return "redirect:/physiology#" + anchor(parameter)
    }

    @PostMapping("/physiology/reset")
    fun reset(
        @RequestParam(name = "parameter", required = false) rawParameter: String?,
        ra: RedirectAttributes,
    ): String {
        val parameter = PhysiologyParameter.entries.firstOrNull { it.name == rawParameter?.trim()?.uppercase() }
            ?: return error(ra, "De parameter is niet bekend.")
        overrides.reset(parameter)
        ra.addFlashAttribute("flashMessage", "${parameter.label} valt weer terug op Garmin of de schatting van de app.")
        ra.addFlashAttribute("flashType", "success")
        return "redirect:/physiology#" + anchor(parameter)
    }

    @PostMapping("/physiology/zones")
    fun zones(
        @RequestParam(name = "method", required = false) rawMethod: String?,
        ra: RedirectAttributes,
    ): String {
        val method = ZoneMethod.parse(rawMethod) ?: return error(ra, "De keuze voor de hartslagzones is niet bekend.")
        overrides.saveZoneMethod(method)
        ra.addFlashAttribute("flashMessage", "Hartslagzones ingesteld op: ${method.shortLabel.lowercase()}.")
        ra.addFlashAttribute("flashType", "success")
        return "redirect:/physiology#hartslagzones"
    }

    private fun parse(parameter: PhysiologyParameter, raw: String?): Double? {
        val text = raw?.trim()?.replace(',', '.')?.takeIf { it.isNotEmpty() } ?: return null
        return when (parameter) {
            PhysiologyParameter.CRITICAL_SPEED -> PlanTargetPace.parse(text)?.let { Physiology.metersPerSecond(it) }
            else -> text.toDoubleOrNull()?.roundToInt()?.toDouble()
        }
    }

    private fun display(parameter: PhysiologyParameter, value: Double): String = when (parameter) {
        PhysiologyParameter.CRITICAL_SPEED ->
            Physiology.paceText(Physiology.secondsPerKm(value))?.plus(" /km") ?: "-"
        else -> "${value.roundToInt()} bpm"
    }

    /** Says exactly what changes, so the page never promises more than it does. */
    private fun effect(parameter: PhysiologyParameter): String = when (parameter) {
        PhysiologyParameter.MAX_HR -> "De app gebruikt deze waarde nu in je zones, je belasting en elke analyse."
        PhysiologyParameter.RESTING_HR -> "De app gebruikt deze waarde nu in je zones en op de belastingpagina."
        PhysiologyParameter.LACTATE_THRESHOLD_HR -> "De app gebruikt deze waarde nu op de prestaties- en wedstrijdpagina."
        PhysiologyParameter.CRITICAL_SPEED -> "De tempozones op deze pagina volgen nu deze waarde."
    }

    private fun anchor(parameter: PhysiologyParameter) = parameter.name.lowercase().replace('_', '-')

    private fun error(ra: RedirectAttributes, message: String): String {
        ra.addFlashAttribute("flashMessage", message)
        ra.addFlashAttribute("flashType", "error")
        return "redirect:/physiology"
    }
}
