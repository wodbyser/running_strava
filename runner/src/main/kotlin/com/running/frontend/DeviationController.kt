package com.running.frontend

import com.running.analysis.DeviationGlossary
import com.running.analysis.DeviationPageBuilder
import com.running.analysis.DeviationService
import com.running.analysis.DeviationText
import com.running.analysis.DeviationWindow
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam

/** Read-only page: which recent trainings deviate, and what the app can and cannot say about why. Computed on demand. */
@Controller
class DeviationController(private val service: DeviationService) {

    @GetMapping("/deviations")
    fun deviations(model: Model, @RequestParam params: Map<String, String>): String {
        val w = DeviationWindow.from(params)
        val report = service.report(w.days)
        model.addAttribute("title", DeviationText.TITLE)
        model.addAttribute("intro", DeviationText.INTRO)
        model.addAttribute("safety", DeviationText.SAFETY)
        model.addAttribute("association", DeviationText.ASSOCIATION)
        model.addAttribute("method", DeviationText.METHOD)
        model.addAttribute("p", DeviationPageBuilder.build(report))
        model.addAttribute("g", DeviationGlossary.terms)
        model.addAttribute("glossary", DeviationGlossary.all)
        model.addAttribute("w", w)
        model.addAttribute("wv", w.values)
        model.addAttribute("spec", DeviationWindow.SPEC_BY_KEY)
        model.addAttribute("keep", emptyMap<String, String>())
        model.addAttribute("formAction", "/deviations")
        model.addAttribute("version", report.version)
        return "deviations"
    }
}
