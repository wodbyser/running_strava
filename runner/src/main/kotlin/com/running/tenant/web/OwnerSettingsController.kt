package com.running.tenant.web

import com.running.analysis.TerrainPageBuilder
import com.running.analysis.TerrainSettings
import com.running.garmin.web.GarminSyncView
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.spi.StravaTokenRepository
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes

/**
 * Instellingen for the single-user app (multi-user flag off). There is no tenant settings page in that mode, but the
 * sync buttons and "Meer opties" moved off the dashboard to Instellingen, block "Gegevens" (improvement plan 3.1).
 * The Garmin key comes from the environment here, so this page has no key form; the layout banner explains an
 * expired key.
 */
@Controller
@ConditionalOnProperty(value = ["app.multi-user.enabled"], havingValue = "false", matchIfMissing = true)
class OwnerSettingsController(
    private val caps: TenantCapabilities,
    private val tokens: StravaTokenRepository,
    private val garminSync: GarminSyncView,
    private val terrain: TerrainSettings,
) {

    @GetMapping("/settings")
    fun settings(model: Model): String {
        val mode = caps.mode()
        val hasToken = mode.usesStrava && tokens.get() != null
        model.addAttribute("title", "Instellingen")
        model.addAttribute("username", "eigenaar")
        model.addAttribute("modeLabel", mode.label())
        model.addAttribute("usesStrava", mode.usesStrava)
        model.addAttribute("usesGarmin", mode.usesGarmin)
        model.addAttribute("stravaLinked", hasToken)
        model.addAttribute("hasToken", hasToken)
        model.addAttribute("stravaUsed", mode.usesStrava)
        model.addAttribute("garminLast4", null)
        model.addAttribute("garminSyncLine", garminSync.line())
        model.addAttribute("garminSyncPossible", garminSync.possible)
        model.addAttribute("garminSyncRunning", garminSync.running)
        model.addAttribute("terrainAware", terrain.enabled())
        model.addAttribute("defaultTerrain", terrain.defaultTerrain()?.name ?: "")
        model.addAttribute("defaultTerrainOptions", TerrainPageBuilder.TERRAIN_OPTIONS.filter { it.value != Terrain.UNKNOWN.name })
        return "settings-owner"
    }

    @PostMapping("/settings/terrain/default")
    fun defaultTerrain(@RequestParam(defaultValue = "") value: String, ra: RedirectAttributes): String {
        val chosen = Terrain.entries.firstOrNull { it.name.equals(value.trim(), true) && it != Terrain.UNKNOWN }
        if (value.isNotBlank() && chosen == null) {
            ra.addFlashAttribute("flashMessage", "Kies een geldige standaardondergrond.")
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/settings"
        }
        terrain.setDefaultTerrain(chosen)
        ra.addFlashAttribute(
            "flashMessage",
            if (chosen == null) "Nieuwe trainingen krijgen geen standaardondergrond meer. Bestaande trainingen blijven ongewijzigd."
            else "Nieuwe trainingen krijgen standaard ${chosen.full} (niet technisch). Bestaande trainingen blijven ongewijzigd.",
        )
        ra.addFlashAttribute("flashType", "success")
        return "redirect:/settings"
    }

    @PostMapping("/settings/terrain")
    fun terrain(
        @RequestParam(defaultValue = "false") enabled: Boolean,
        @RequestParam(defaultValue = "false") acknowledged: Boolean,
        ra: RedirectAttributes,
    ): String {
        if (enabled && !acknowledged) {
            ra.addFlashAttribute(
                "flashMessage",
                "Terreinbewuste prestaties staan nog uit: bevestig eerst dat GAP-EF niet gevalideerd is tegen een onafhankelijke hoogtebron.",
            )
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/settings"
        }
        terrain.setEnabled(enabled, acknowledgeUnvalidated = acknowledged)
        return "redirect:/settings"
    }
}
