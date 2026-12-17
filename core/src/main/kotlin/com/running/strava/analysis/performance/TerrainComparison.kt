package com.running.strava.analysis.performance

import com.running.strava.analysis.terrain.Terrain

/** Which efficiency metric one comparison uses. Chosen once per cohort, never per run. */
enum class ComparisonMetric(val text: String) {
    ORDINARY_EF("gewone EF"),
    GAP_EF("GAP-EF"),
}

/**
 * One included observation for the shared metric policy: the ordinary EF, the GAP-EF and the elevation
 * assessment of the same run/session. All three belong to the same observation: EF and GAP-EF are never
 * counted as two independent pieces of evidence.
 */
data class MetricObservation(
    val ordinaryEf: Double?,
    val gapEf: Double?,
    val assessment: ElevationAssessment?,
    /** Terrain cohort of the observation; a mixed cohort never uses GAP-EF. */
    val surface: Terrain = Terrain.UNKNOWN,
)

/**
 * The one cohort-level metric policy used by [EfIndex.trend], `PeriodComparisonService` and `RunComparisonService`.
 *
 * - Only when terrain-aware performance is explicitly enabled may GAP-EF be considered.
 * - GAP-EF is used only when every included observation is HIGH quality (not ignored) with a GAP value and at least one
 *   of them has a material elevation effect; an all-flat cohort stays on ordinary EF.
 * - Otherwise the whole cohort falls back to ordinary EF over the same eligible baseline. Low-quality runs are
 *   never silently dropped to obtain a favourable GAP result.
 * - Mixed elevation availability is a data-quality description, not permission to mix metric values.
 */
object TerrainComparison {
    const val FEATURE_OFF = "feature_off"
    const val MIXED = "mixed_elevation_availability"
    const val NO_RUNS = "no_runs"
    const val UNKNOWN = "elevation_unknown"
    const val LIMITED = "elevation_limited"
    const val UNRELIABLE = "elevation_unreliable"
    const val NOT_ELIGIBLE = "elevation_not_eligible"
    const val MIXED_TERRAIN = "mixed_terrain_classes"
    const val TRAIL = ElevationGate.TRAIL
    const val WHOLE_RUN = "whole_run_ordinary"

    data class Selection(
        val metric: ComparisonMetric,
        val terrainAware: Boolean,
        val eligibleOrdinary: Int,
        val eligibleGap: Int,
        val total: Int,
        val mixedAvailability: Boolean,
        val fallbackReason: String?,
    )

    fun select(observations: List<MetricObservation>, terrainAware: Boolean): Selection {
        val total = observations.size
        val ordinary = observations.count { it.ordinaryEf != null && it.ordinaryEf.isFinite() }
        val gapObs = observations.filter { it.gapEf != null && it.gapEf.isFinite() }
        val eligibleGap = gapObs.count { it.assessment?.gapCompatible == true }
        val someGap = eligibleGap > 0
        val materialGap = gapObs.any { it.assessment?.usableForDecision == true }
        val mixed = total > 0 && someGap && eligibleGap < total
        val mixedTerrain = observations.map { it.surface }.distinct().size > 1

        if (!terrainAware) {
            return Selection(ComparisonMetric.ORDINARY_EF, false, ordinary, eligibleGap, total, mixed, FEATURE_OFF)
        }
        if (mixedTerrain) {
            return Selection(ComparisonMetric.ORDINARY_EF, true, ordinary, eligibleGap, total, mixed, MIXED_TERRAIN)
        }
        if (total > 0 && ordinary == total && eligibleGap == total && !materialGap) {
            return Selection(ComparisonMetric.ORDINARY_EF, true, ordinary, eligibleGap, total, false, NOT_ELIGIBLE)
        }
        if (total > 0 && ordinary == total && eligibleGap == total) {
            return Selection(ComparisonMetric.GAP_EF, true, ordinary, eligibleGap, total, false, null)
        }
        val reason = when {
            total == 0 -> NO_RUNS
            observations.any { it.assessment?.reasons?.contains(ElevationGate.TRAIL) == true } -> TRAIL
            eligibleGap == 0 -> dominantReason(observations)
            mixed -> MIXED
            else -> MIXED
        }
        return Selection(ComparisonMetric.ORDINARY_EF, true, ordinary, eligibleGap, total, mixed, reason)
    }

    private fun dominantReason(observations: List<MetricObservation>): String {
        val assessments = observations.map { it.assessment }
        return when {
            assessments.all { it == null } -> UNKNOWN
            assessments.any { it?.quality == ElevationQuality.LOW } -> UNRELIABLE
            assessments.any { it?.quality == ElevationQuality.UNKNOWN || it == null } -> UNKNOWN
            assessments.any { it?.quality == ElevationQuality.MEDIUM } -> LIMITED
            assessments.any { it?.quality == ElevationQuality.HIGH && !it.eligibleForGap } -> NOT_ELIGIBLE
            else -> UNKNOWN
        }
    }

    private fun Double.isFinite(): Boolean = !isNaN() && !isInfinite()

    /** Short Dutch description for the page, shared so all three comparisons use the same wording. */
    fun describe(selection: Selection, unit: String = "runs"): String {
        val counts = "${selection.eligibleGap} van ${selection.total} $unit geschikt voor GAP-EF, ${selection.eligibleOrdinary} voor gewone EF"
        return when {
            selection.metric == ComparisonMetric.GAP_EF ->
                "Gerekend met GAP-EF (hellingsgecorrigeerd; in de hoogte van alle ${selection.total} $unit zijn geen meetfouten gevonden, wat niet bewijst dat ze exact klopt): $counts."
            !selection.terrainAware && selection.mixedAvailability ->
                "Gerekend met gewone EF; terreinbewuste prestaties staan uit. Gemengde beschikbaarheid van hoogtedata: $counts."
            !selection.terrainAware ->
                "Gerekend met gewone EF; terreinbewuste prestaties staan uit."
            selection.fallbackReason == MIXED_TERRAIN ->
                "Teruggevallen op gewone EF: de runs komen uit verschillende terreinklassen (weg, trail, gemengd of onbekend) en worden niet door elkaar vergeleken: $counts. Onvoldoende vergelijkbare ondergrond voor een terreinoordeel."
            selection.fallbackReason == TRAIL ->
                "Teruggevallen op gewone EF: er zit een trailrun bij. Technisch terrein (ondergrond, klauteren, afdalen op paden) zit niet in de hellingscorrectie: $counts."
            selection.mixedAvailability ->
                "Teruggevallen op gewone EF wegens gemengde beschikbaarheid van hoogtedata: $counts. Niet volledig terreingecorrigeerd."
            selection.fallbackReason == NOT_ELIGIBLE ->
                "Teruggevallen op gewone EF: geen meetfouten gevonden in de hoogte, maar de correctie is niet bruikbaar (vlak, te klein effect of handmatig genegeerd): $counts."
            selection.fallbackReason == LIMITED ->
                "Teruggevallen op gewone EF: mogelijke meetfouten in de hoogtedata; $counts."
            selection.fallbackReason == UNRELIABLE ->
                "Teruggevallen op gewone EF: hoogtedata niet bruikbaar voor hellingscorrectie (meetfouten of te steil voor de formule); $counts."
            selection.fallbackReason == WHOLE_RUN ->
                "Gewone EF over de hele run: er is geen stabiel deel, dus geen hellingscorrectie."
            selection.fallbackReason == NO_RUNS ->
                "Onvoldoende gegevens: geen runs in een bekende terreinklasse om te vergelijken."
            else ->
                "Teruggevallen op gewone EF: hoogtedata ontbreekt of is niet te beoordelen; $counts."
        }
    }
}
