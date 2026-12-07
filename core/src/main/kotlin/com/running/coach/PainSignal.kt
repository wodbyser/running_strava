package com.running.coach

import com.running.pain.PainEntry
import com.running.pain.PainTrend
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * What the pain journal says about today's training, in one place. The daily advice never reads the journal itself: it
 * asks this, so the same threshold is used everywhere and no page invents its own.
 *
 * The journal describes what was logged. It never diagnoses, and it never says a run is safe: it can only say that a
 * logged complaint is a reason to hold back.
 */
object PainSignal {
    /** Rows older than this no longer say anything about today. */
    const val WINDOW_DAYS = 14

    /** From this score the complaint outranks a training plan on its own. */
    const val ALERT_SEVERITY = 7

    /** Below this score a recent complaint is only a note, not a reason to change the advice. */
    const val NOTE_SEVERITY = 4

    data class Result(
        val alert: String?,
        val severity: Int?,
        val note: String?,
        /** The entry that produced [alert] or [note], newest first when several qualify. */
        val entry: PainEntry?,
    ) {
        val hasAlert: Boolean get() = alert != null
    }

    fun of(entries: List<PainEntry>, today: LocalDate): Result {
        val recent = entries
            .filter { !it.date.isAfter(today) && !it.date.isBefore(today.minusDays(WINDOW_DAYS.toLong())) }
            .sortedByDescending { it.date }
        val worst = recent.maxWithOrNull(compareBy<PainEntry> { it.severity }.thenBy { it.date })
            ?: return Result(null, null, null, null)
        val text = describe(worst, today)
        return when {
            worst.worthChecking || worst.severity >= ALERT_SEVERITY ->
                Result("$text Dat is een reden om vandaag niet hard te trainen.", worst.severity, null, worst)
            worst.severity >= NOTE_SEVERITY ->
                Result(null, worst.severity, "$text Houd het in het oog tijdens en na de training.", worst)
            else -> Result(null, worst.severity, null, worst)
        }
    }

    private fun describe(e: PainEntry, today: LocalDate): String {
        val days = ChronoUnit.DAYS.between(e.date, today)
        val when_ = when {
            days == 0L -> "Vandaag"
            days == 1L -> "Gisteren"
            else -> "$days dagen geleden"
        }
        val trend = when (e.trend) {
            PainTrend.BETTER -> ", en het gaat beter"
            PainTrend.WORSE -> ", en het wordt erger"
            PainTrend.SAME -> ", en het blijft gelijk"
            null -> ""
        }
        val where = e.whenItHurts?.let { " (${it.label})" }.orEmpty()
        val note = e.note?.takeIf { it.isNotBlank() }?.let { " Notitie: $it" }.orEmpty()
        return "$when_ logde je ${e.spot.label} met een score van ${e.severity} op 10$trend$where.$note"
    }
}
