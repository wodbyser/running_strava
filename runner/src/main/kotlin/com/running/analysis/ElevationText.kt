package com.running.analysis

import com.running.strava.analysis.performance.ElevationAssessment
import com.running.strava.analysis.performance.ElevationGate
import com.running.strava.analysis.performance.ElevationQuality

/** What the run page shows about the elevation data of one run: quality, plain-Dutch reasons and the override state. */
data class ElevationView(
    val id: Long,
    val qualityText: String,
    val quality: ElevationQuality,
    val reasons: List<String>,
    val ignored: Boolean,
    val terrainOn: Boolean,
    val usedForDecision: Boolean,
    val gapDeviationText: String?,
    val algorithmVersion: String,
    val terrainBlocked: Boolean = false,
) {
    val qualityNote get() = ElevationText.QUALITY_NOTE
    val trailNote get() = ElevationText.TRAIL_NOTE
}

object ElevationText {
    private val reasons = mapOf(
        "no_elevation_stream" to "geen detailmetingen",
        "no_time_stream" to "geen tijdstream",
        "no_distance_stream" to "geen afstandstream",
        "no_altitude_stream" to "geen hoogtestream",
        "no_grade_stream" to "geen hellingsstream",
        "too_few_samples" to "te weinig metingen",
        "missing_elevation_samples" to "ontbrekende hoogtemetingen",
        "partial_elevation_coverage" to "hoogte niet overal gemeten",
        "non_finite_elevation" to "ongeldige hoogtewaarden",
        "gps_gap" to "gat in de gps-registratie tijdens het lopen",
        "missing_samples" to "ontbrekende metingen",
        "altitude_spike" to "onrealistische sprong in de hoogte",
        "altitude_jump" to "grote sprongen in de hoogte",
        "altitude_oscillation" to "hoogte schommelt sterk (opgetelde stijging opgeblazen)",
        "noisy_elevation" to "hoogte is rumoerig",
        "smoothing_sensitive" to "stijging hangt sterk af van de gladstrijking",
        "extreme_grade" to "meer dan 5 % van de run steiler dan 25 %: buiten het bereik van de hellingsformule (geen meetfout)",
        ElevationGate.TRAIL to "technisch terrein (trail of gemengd zonder bevestigd niet-technisch) zit niet in de hellingscorrectie",
        "grade_elevation_mae" to "helling komt niet overeen met de hoogtestream",
        "grade_elevation_correlation" to "helling en hoogte volgen elkaar niet",
        "limited_grade_validation" to "helling kon maar beperkt gecontroleerd worden",
        "negligible_gap_effect" to "te vlak: de correctie is verwaarloosbaar",
        ElevationGate.MANUAL_IGNORE to "door jou uitgesloten van hoogtecorrectie",
    )

    const val QUALITY_NOTE = "\"Geen meetfouten gevonden\" betekent: geen ruis, sprongen of gaten gevonden. Of de hoogte zelf klopt, kan de app zonder onafhankelijke bron (kaart of parcoursprofiel) niet controleren."
    const val TRAIL_NOTE = "Technisch terrein (of trail/gemengd waarvan de technische moeilijkheid onbekend is) zit niet in de hellingscorrectie. Deze run telt daarom alleen met gewone EF."

    fun reason(code: String): String = reasons[code] ?: code

    fun view(id: Long, a: ElevationAssessment, ignored: Boolean, terrainOn: Boolean, terrainBlocked: Boolean = false) = ElevationView(
        id, a.quality.text, a.quality, a.reasons.map(::reason), ignored, terrainOn, a.usableForDecision,
        a.gapDeviationPct?.let { com.running.strava.analysis.Format.decimal(it, 1) + " %" }, a.algorithmVersion, terrainBlocked,
    )
}
