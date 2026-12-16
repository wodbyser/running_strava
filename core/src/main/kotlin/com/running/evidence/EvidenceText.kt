package com.running.evidence

/**
 * The one wording that goes with each evidence class, so every page says the same thing about a difference under the
 * practical threshold. A page passes the threshold pre-formatted in the unit it shows ("3 %", "0,5 SD", "1 bpm");
 * without one, the sentence falls back to plain words instead of inventing a number.
 *
 * The classification itself lives in [Conclusions]; this object only writes it out.
 */
object EvidenceText {
    private const val THRESHOLD_FALLBACK = "de drempel die de app als betekenisvol beschouwt"

    /** One sentence: what this class means for the difference, with the threshold when the page knows it. */
    fun meaning(e: Evidence, threshold: String? = null): String {
        val t = threshold ?: THRESHOLD_FALLBACK
        return when (e) {
            Evidence.STRONG -> "Het verschil is groter dan $t en statistisch bevestigd met genoeg metingen."
            Evidence.INDICATION -> "Het verschil haalt $t, maar is nog niet statistisch bevestigd: te weinig metingen of te veel spreiding."
            Evidence.BELOW_THRESHOLD ->
                "Er is wel een verschil meetbaar, maar het blijft onder $t. Dat is geen verbetering en geen achteruitgang; " +
                    "de data sluiten een betekenisvol verschil ook niet uit."
            Evidence.NO_DIFFERENCE -> "De data laten geen verschil zien dat boven het toeval uitkomt. Dat is geen bewijs dat er niets veranderde."
            Evidence.INSUFFICIENT -> "Er zijn te weinig metingen om iets te zeggen."
        }
    }

    /**
     * True when the uncertainty interval [low]..[high] of an estimate reaches across the practical [threshold]: the
     * app cannot rule out a difference that does matter, even though the estimate itself stays below it. Null when the
     * interval or the threshold is unknown.
     */
    fun intervalCrossesThreshold(low: Double?, high: Double?, threshold: Double?): Boolean? {
        if (low == null || high == null || threshold == null || threshold <= 0.0) return null
        return low <= -threshold || high >= threshold
    }
}
