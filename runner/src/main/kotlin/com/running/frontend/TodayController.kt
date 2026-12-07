package com.running.frontend

import com.running.analysis.AiAnalysisService
import com.running.analysis.DailyAdvicePageBuilder
import com.running.analysis.DailyRecommendationService
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping

/**
 * The daily recommendation (improvement plan 2.1). Read only: everything is computed on demand from stored data, and
 * nothing is written. The deterministic advice comes from [DailyRecommendationService]; this controller only formats it
 * and offers the optional AI explanation of the same advice.
 */
@Controller
class TodayController(
    private val recommendation: DailyRecommendationService,
    private val aiAnalysisService: AiAnalysisService,
) {

    @GetMapping("/today")
    fun today(model: Model): String {
        val advice = recommendation.advice()
        model.addAttribute("title", "Vandaag")
        model.addAttribute("advice", advice)
        model.addAttribute("p", DailyAdvicePageBuilder.build(advice))
        return "today"
    }

    @GetMapping("/today/prompt")
    fun prompt(model: Model): String {
        val advice = recommendation.advice()
        model.addAttribute("title", "Vandaag - uitleg")
        model.addAttribute(
            "promptIntro",
            "Deze prompt bevat het advies van vandaag, de redenen erachter en je recente trainingshistoriek. " +
                "De app heeft de training al bepaald; de AI legt alleen uit waarom.",
        )
        model.addAttribute("prompt", aiAnalysisService.buildDailyAdvicePrompt(advice))
        model.addAttribute("backUrl", "/today")
        model.addAttribute("downloadUrl", "/today/prompt/download")
        return "ai"
    }

    @GetMapping("/today/prompt/download")
    fun download(): ResponseEntity<ByteArray> {
        val bytes = aiAnalysisService.buildDailyAdvicePrompt(recommendation.advice()).toByteArray()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"advies-vandaag.txt\"")
            .contentType(MediaType.TEXT_PLAIN)
            .body(bytes)
    }
}
