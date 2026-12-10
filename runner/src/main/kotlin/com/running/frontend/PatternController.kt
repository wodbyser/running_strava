package com.running.frontend

import com.running.analysis.PatternGlossary
import com.running.analysis.PatternPageBuilder
import com.running.analysis.PatternService
import com.running.analysis.PatternText
import com.running.analysis.PatternWindows
import com.running.analysis.PerformanceText
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam

/** Read-only pattern page: which changes in training are actually supported by comparable runs. Computed on demand. */
@Controller
class PatternController(private val service: PatternService) {

    @GetMapping("/patterns")
    fun patterns(model: Model, @RequestParam params: Map<String, String>): String {
        val w = PatternWindows.from(params)
        val report = service.report(w.days)
        model.addAttribute("title", "Patronen")
        model.addAttribute("intro", PatternText.INTRO)
        model.addAttribute("safety", PerformanceText.SAFETY)
        model.addAttribute("p", PatternPageBuilder.build(report))
        model.addAttribute("w", w)
        model.addAttribute("wv", w.values)
        model.addAttribute("spec", PatternWindows.SPEC_BY_KEY)
        model.addAttribute("keep", emptyMap<String, String>())
        model.addAttribute("formAction", "/patterns")
        model.addAttribute("windowsChanged", w.changed.isNotEmpty())
        model.addAttribute("resetUrl", "/patterns")
        model.addAttribute("g", PatternGlossary.terms)
        model.addAttribute("glossary", PatternGlossary.all)
        model.addAttribute("version", report.version)
        return "patterns"
    }
}
