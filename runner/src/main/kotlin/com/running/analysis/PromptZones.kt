package com.running.analysis

import com.running.physiology.ZoneMethod

/** Shared "Zones die de app gebruikt" block for every prompt that needs HR or pace zones. */
object PromptZones {
    fun block(zones: PhysiologySnapshot?): String {
        if (zones == null) return "- Zones onbekend: de fysiologie kon niet gelezen worden.\n"
        val hr = zones.hrZones
        val pace = zones.paceZones
        return buildString {
            if (hr == null) {
                appendLine("- Hartslagzones: onbekend (geen max. hartslag of Garmin-zones).")
            } else {
                // Garmin's own zone settings are not an app estimate; app-built HR zones and pace zones are.
                val tag = if (hr.method == ZoneMethod.GARMIN) "" else " ${AiAnalysisService.TAG_ESTIMATE}"
                appendLine("- Hartslagzones$tag (${hr.methodLabel}, bron: ${hr.source}):")
                hr.rows.forEach { appendLine("  ${it.name}: ${it.range}") }
                hr.note?.takeIf { it.isNotBlank() }?.let { appendLine("  Let op: $it") }
            }
            if (pace == null) {
                appendLine("- Tempozones: onbekend (geen bruikbare kritische snelheid).")
            } else {
                appendLine("- Tempozones ${AiAnalysisService.TAG_ESTIMATE} (bron: ${pace.source}):")
                pace.rows.forEach { appendLine("  ${it.name}: ${it.range} (${it.pct})") }
                pace.note?.takeIf { it.isNotBlank() }?.let { appendLine("  Let op: $it") }
            }
        }
    }
}
