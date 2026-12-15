package com.running.frontend

/**
 * Errors reach the owner in the voice of the app (improvement plan 3.6): what happened and what can be done about it,
 * in plain Dutch, without HTTP codes, exception names or stack traces. The raw text stays in the log.
 */
object FlashText {

    /**
     * Turns the technical detail lines of a sync into sentences a runner understands. Unknown lines become one
     * neutral sentence (a long technical string is never shown); duplicates disappear.
     */
    fun friendly(errors: List<String>): List<String> = errors.map(::one).filter { it.isNotBlank() }.distinct().take(20)

    private fun one(raw: String): String {
        val text = raw.trim()
        val activity = Regex("""(?:Activity|Activiteit)\s+(\d+)""").find(text)?.groupValues?.get(1)
        return when {
            text.contains("rate limit", ignoreCase = true) || text.contains("429") ->
                "Strava gaf even geen data meer: de limiet is bereikt. Probeer het over 15 minuten opnieuw; wat al binnen is, blijft staan."
            text.contains("401") || text.contains("unauthorized", ignoreCase = true) ||
                text.contains("forbidden", ignoreCase = true) ->
                "Strava heeft de koppeling geweigerd. Koppel Strava opnieuw in Instellingen; je bewaarde gegevens blijven staan."
            text.contains("timeout", ignoreCase = true) || text.contains("timed out", ignoreCase = true) ->
                "Een opvraag bij Strava duurde te lang. Probeer het zo opnieuw; de rest volgt bij de volgende sync."
            activity != null ->
                "Training $activity kon niet opgehaald worden. Bij de volgende sync probeert de app het opnieuw."
            text.contains("Page ", ignoreCase = true) || text.contains("pagina", ignoreCase = true) ->
                "Een pagina met trainingen kon niet opgehaald worden. Bij de volgende sync probeert de app het opnieuw."
            else ->
                "Een onderdeel kon niet opgehaald worden. Bij de volgende sync probeert de app het opnieuw."
        }
    }

    /** The result of a sync: what came in, in the words a runner uses, never "streams". */
    fun synced(newActivities: Int, updated: Int, withDetail: Int, failed: Int): String = buildString {
        append("Bijgewerkt: $newActivities nieuw")
        if (updated > 0) append(", $updated aangepast op Strava")
        if (withDetail > 0) append(", $withDetail met detailmetingen")
        append('.')
        appendFailures(failed)
    }

    fun fetchedAll(activities: Int, failed: Int): String = buildString {
        append("Alles opgehaald: $activities trainingen.")
        appendFailures(failed)
    }

    fun fetchedRemaining(newActivities: Int, withDetail: Int, failed: Int): String = buildString {
        append("Aangevuld: $newActivities nieuwe trainingen")
        if (withDetail > 0) append(" en $withDetail met detailmetingen")
        append('.')
        appendFailures(failed)
    }

    fun lapsChecked(checked: Int, updated: Int, skipped: Int, failed: Int): String = buildString {
        append("Rondes gecontroleerd: $checked trainingen, $updated aangevuld, $skipped waren al in orde.")
        appendFailures(failed)
    }

    /** What is left, and what to do about it — never just a count of "fouten". */
    private fun StringBuilder.appendFailures(failed: Int) {
        if (failed > 0) {
            append(" $failed kon de app niet ophalen; bij de volgende sync probeert hij het opnieuw.")
        }
    }
}
