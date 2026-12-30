package com.running.frontend

import com.running.analysis.PerfDates
import com.running.analysis.TerrainPageBuilder
import com.running.analysis.TerrainService
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.Format
import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainReview
import com.running.strava.analysis.terrain.TerrainReviewCandidate
import com.running.strava.analysis.isRun
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes

/**
 * Terrain classification and historical review (plan 2.3). The page never reclassifies anything by itself: every
 * change is an explicit user action, and the underlying Strava/Garmin activity and stream data stay untouched.
 */
@Controller
class TerrainController(
    private val activityRepository: ActivityRepository,
    private val terrainService: TerrainService,
) {
    @GetMapping("/terrain")
    fun terrain(model: Model): String {
        val all = activityRepository.findAll()
        val runs = all.filter { it.isRun() }
        val review = terrainService.reviewCandidates(runs)
        val unknown = terrainService.unknownCandidates(runs)
        val page = TerrainPageBuilder.build(review, unknown, runs, terrainService::classify)
        model.addAttribute("title", "Terrein")
        model.addAttribute("v", page)
        model.addAttribute("terrainOptions", TerrainPageBuilder.TERRAIN_OPTIONS)
        model.addAttribute("technicalityOptions", TerrainPageBuilder.TECHNICALITY_OPTIONS)
        model.addAttribute("terrainCount", runs.size)
        return "terrain"
    }

    @PostMapping("/terrain/{id}")
    fun update(
        @PathVariable id: Long,
        @RequestParam(required = false) terrain: String?,
        @RequestParam(required = false) technicality: String?,
        @RequestParam(defaultValue = "save") action: String,
        @RequestParam(required = false) back: String?,
        ra: RedirectAttributes,
    ): String {
        val target = safeBack(back)
        val activity = activityRepository.findById(id)
        if (activity == null) {
            ra.addFlashAttribute("flashMessage", "Deze training bestaat niet.")
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/terrain"
        }
        val message = when (action) {
            "confirm" -> if (terrainService.confirm(id)) "Classificatie bevestigd en vergrendeld tegen automatische wijzigingen." else "Bevestigen lukte niet."
            "reset" -> if (terrainService.resetToAutomatic(id)) "Handmatige keuze verwijderd; de automatische classificatie geldt weer." else "Terugzetten lukte niet."
            else -> {
                val chosen = parseTerrain(terrain)
                if (chosen == null) {
                    "Kies een geldige terreinklasse."
                } else {
                    val tech = parseTechnicality(technicality)
                    if (terrainService.setManual(id, chosen, tech)) "Terrein opgeslagen als ${chosen.full} (${tech.label})." else "Opslaan lukte niet."
                }
            }
        }
        ra.addFlashAttribute("flashMessage", message)
        ra.addFlashAttribute("flashType", "success")
        return "redirect:$target"
    }

    /** Bulk classification of explicit user selections; never touches runs the user did not select. */
    @PostMapping("/terrain/bulk")
    fun bulk(
        @RequestParam(name = "ids", required = false) ids: List<String>?,
        @RequestParam(required = false) terrain: String?,
        @RequestParam(required = false) technicality: String?,
        @RequestParam(defaultValue = "save") action: String,
        ra: RedirectAttributes,
    ): String {
        val parsedIds = ids.orEmpty().mapNotNull { it.trim().toLongOrNull() }.distinct()
        if (parsedIds.isEmpty()) {
            ra.addFlashAttribute("flashMessage", "Selecteer minstens één training.")
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/terrain"
        }
        if (action == "confirm") {
            val n = terrainService.confirmMany(parsedIds)
            ra.addFlashAttribute("flashMessage", "${Format.plural(n, "classificatie", "classificaties")} bevestigd.")
            ra.addFlashAttribute("flashType", "success")
            return "redirect:/terrain"
        }
        val chosen = parseTerrain(terrain)
        if (chosen == null) {
            ra.addFlashAttribute("flashMessage", "Kies een geldige terreinklasse.")
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/terrain"
        }
        val tech = parseTechnicality(technicality)
        val n = terrainService.setManualMany(parsedIds, chosen, tech)
        ra.addFlashAttribute("flashMessage", "${Format.plural(n, "training", "trainingen")} ingesteld op ${chosen.full} (${tech.label}).")
        ra.addFlashAttribute("flashType", "success")
        return "redirect:/terrain"
    }

    /** Explicit user action: consult OSM for this recorded route. Unreliable map data never classifies automatically. */
    @PostMapping("/terrain/{id}/route")
    fun route(@PathVariable id: Long, @RequestParam(required = false) back: String?, ra: RedirectAttributes): String {
        val target = safeBack(back)
        val activity = activityRepository.findById(id)
        if (activity == null) {
            ra.addFlashAttribute("flashMessage", "Deze training bestaat niet.")
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/terrain"
        }
        val result = terrainService.detectFromRoute(activity)
        if (result == null) {
            ra.addFlashAttribute("flashMessage", "Geen GPS-route of routegegevens beschikbaar; de classificatie blijft ongewijzigd.")
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/terrain"
        }
        val a = result.assessment
        val detail = a.reasons.joinToString(", ")
        ra.addFlashAttribute("flashMessage", when {
            result.stored -> "Route betrouwbaar gekoppeld (${a.sampleCount} punten, route ${pct(a.routeCoverage)}, ondergrond ${pct(a.surfaceCoverage)}): automatisch ${result.classification.terrain.full}."
            result.classification.source == com.running.strava.analysis.terrain.TerrainSource.MANUAL ->
                "Je handmatige keuze blijft staan. Routecheck: ${result.classification.terrain.full} (${detail.ifEmpty { "geen onbetrouwbaarheid" }})."
            a.reliable -> "Route betrouwbaar, maar de classificatie blijft ${result.classification.terrain.label} (${result.classification.source.label})" +
                (result.classification.suggestion?.let { "; suggestie: ${it.terrain.full} (${it.reason})." } ?: ".")
            else -> "Route niet betrouwbaar genoeg voor automatische classificatie (${detail.ifEmpty { "onvoldoende dekking" }}). " +
                "Classificatie blijft ${result.classification.terrain.label}." +
                (result.classification.suggestion?.let { " Suggestie: ${it.terrain.full}." } ?: "")
        })
        ra.addFlashAttribute("flashType", if (result.stored) "success" else "warning")
        return "redirect:$target"
    }

    /** Only this app's terrain and activity pages can be a return target; never an external URL. */
    private fun safeBack(back: String?): String = when {
        back == "/terrain" -> "/terrain"
        back != null && Regex("^/activity/\\d+$").matches(back) -> back
        back != null && Regex("^/performance/run/\\d+$").matches(back) -> back
        back != null && Regex("^/rate-training/\\d+$").matches(back) -> back
        else -> "/terrain"
    }

    private fun pct(v: Double) = "${Math.round(v * 100)} %"

    private fun parseTerrain(v: String?): Terrain? = Terrain.entries.firstOrNull { it.name.equals(v?.trim(), true) }

    private fun parseTechnicality(v: String?): Technicality =
        Technicality.entries.firstOrNull { it.name.equals(v?.trim(), true) } ?: Technicality.UNKNOWN
}
