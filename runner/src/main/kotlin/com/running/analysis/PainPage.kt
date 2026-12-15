package com.running.analysis

import com.running.pain.PainAnalysis
import com.running.pain.PainEntry
import com.running.pain.PainSpot
import com.running.pain.PainSummary
import com.running.pain.PainTrend
import com.running.pain.PainWeek
import com.running.pain.PainWhen
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class PainHero(
    val css: String,
    val headline: String,
    val sub: String,
    val lines: List<String>,
    val facts: List<Pair<String, String>>,
    val method: List<String>,
)

data class PainTile(val label: String, val value: String, val sub: String, val css: String, val tip: String?)

data class PainRow(
    val id: Long,
    val dateText: String,
    val dateLong: String,
    val spot: String,
    val severity: Int,
    val severityText: String,
    val severityCss: String,
    val trendText: String,
    val trendCss: String,
    val whenText: String,
    val weekText: String,
    val weekAboveUsual: Boolean,
    val recoveryText: String,
    val recoveryDeviating: Boolean,
    val note: String,
    val checkText: String?,
)

data class PainPage(
    val hero: PainHero,
    val tiles: List<PainTile>,
    val rows: List<PainRow>,
    val chart: Map<String, Any?>,
    val periodLabel: String,
    val emptyText: String,
    val olderText: String?,
    val legend: String,
    val spots: List<Pair<String, String>>,
    val trends: List<Pair<String, String>>,
    val whens: List<Pair<String, String>>,
    val todayIso: String,
)

/** Turns one pain report into everything the template needs. All Dutch text and formatting lives here. */
object PainPageBuilder {
    private const val RECENT_DAYS = 14L

    private fun f(v: Double?, d: Int = 1) = if (v == null) "-" else "%.${d}f".format(Locale.ROOT, v)
    private fun n0(v: Double?) = if (v == null) "-" else v.roundToInt().toString()
    private fun hours(seconds: Int) = "%.1f u".format(Locale.ROOT, seconds / 3600.0)
    private fun signedPct(v: Double?) = if (v == null) "-" else "${if (v >= 0) "+" else "-"}${abs(v).roundToInt()} %"

    private fun spotCounts(s: PainSummary) = s.spots.joinToString(", ") { (spot, n) -> "${spot.label} $n keer" }

    private fun loadSentence(w: PainWeek?, last: PainEntry): String {
        if (w == null) return "Voor de week voor je laatste log is geen belastingdata beschikbaar."
        val km = w.km ?: return "Voor de 7 dagen voor je laatste log is de trainingsdata niet volledig: je eerste training in de app valt later."
        val seconds = w.seconds ?: return "Voor de 7 dagen voor je laatste log is de trainingsdata niet volledig: je eerste training in de app valt later."
        val hard = w.hardMinutes
        val impact = buildString {
            append("In de 7 dagen voor je laatste log liep je ${f(km)} km in ${hours(seconds)}")
            if (hard != null && hard > 0) append(" (waarvan ${n0(hard)} minuten in zone 4 en 5)")
            append(". ")
        }
        val compare = when {
            w.hasLoad && w.isAboveUsual ->
                "Je belasting was ${signedPct(w.differencePct)} tegenover je gebruikelijke week."
            w.hasLoad && (w.differencePct ?: 0.0) <= -PainWeek.SPIKE_PCT ->
                "Je belasting was ${signedPct(w.differencePct)} tegenover je gebruikelijke week."
            w.hasLoad -> "Je belasting lag ongeveer op je gebruikelijke week."
            w.load != null -> "Je belasting was ${n0(w.load)} punten; er zijn nog te weinig volledige weken om je gebruikelijke week te bepalen."
            else -> "De belasting van die week is niet volledig bekend (er ontbreekt een dag met hartslag), dus een vergelijking met je gewone week blijft weg."
        }
        val spotNote = if (last.spot.nearBone) " Dat is hoeveel je liep, geen meting van de kracht op je botten." else ""
        return impact + compare + spotNote
    }

    private fun recoverySentence(w: PainWeek?): String {
        val r = w?.recovery ?: return "Voor die week zijn er geen Garmin-herstelwaarden om te vergelijken."
        if (r.available == 1) {
            return if (r.deviating == 0) "Op de enige ochtend met een meting in die week lagen je herstelwaarden binnen je eigen norm."
            else "Op de enige ochtend met een meting in die week weken je herstelwaarden af van je eigen norm."
        }
        return if (r.deviating == 0) {
            "In ${r.available} van de 7 ochtenden voor je log lagen je herstelwaarden binnen je eigen norm."
        } else {
            "In ${r.available} van de 7 ochtenden voor je log weken je herstelwaarden op ${r.deviating} " +
                "${if (r.deviating == 1) "ochtend" else "ochtenden"} af van je eigen norm" +
                (if (r.strong) ", waarvan minstens één sterk." else ".")
        }
    }

    private fun caution(entries: List<PainEntry>): String? {
        if (entries.isEmpty()) return null
        val spots = entries.map { it.spot }.distinct().joinToString(", ") { it.label }
        val walking = entries.any { it.whenItHurts == PainWhen.REST || it.whenItHurts == PainWhen.WALKING }
        val bone = entries.any { it.spot.nearBone }
        val reason = when {
            walking && bone -> "Je logde pijn in rust of bij het stappen, op een plek waar een bot of pees zit ($spots)."
            walking -> "Je logde pijn in rust of bij het stappen."
            bone -> "Je logde pijn op een plek waar een bot of pees zit ($spots)."
            else -> return null
        }
        return "$reason Dat is een reden om het door een arts of fysiotherapeut te laten bekijken; de app kan niet beoordelen wat er aan de hand is."
    }

    private fun hero(r: PainReport): PainHero {
        val s = r.summary
        val facts = mutableListOf<Pair<String, String>>()
        s.last?.let { facts += "Laatste log" to PerfDates.day(it) }
        r.entries.maxByOrNull { it.severity }?.let { facts += "Hoogste" to "${it.severity} van 10 (${it.spot.label})" }
        facts += "Logs in deze periode" to "${s.entries}"
        facts += "Plekken" to "${s.spots.size}"

        if (s.entries == 0) {
            val sub = if (r.totalEntries == 0) {
                "Log een plek, hoe erg het is (0 tot 10) en of het beter wordt. Dan zet de app je klacht naast je belasting en je herstel."
            } else {
                "Je laatste log valt buiten deze periode" + (r.lastEver?.let { " (${PerfDates.day(it)})" } ?: "") +
                    ". Kies een langere periode om hem terug te zien."
            }
            return PainHero(
                css = "hero-na",
                headline = if (r.totalEntries == 0) "Nog geen pijn gelogd" else "Geen pijn gelogd in deze periode",
                sub = sub,
                lines = listOf(
                    "Je hoeft niet elke dag te loggen: één regel per moment dat het opvalt is genoeg.",
                    PainText.RULE,
                    "De app beschrijft wat je logde en wat je in de dagen ervoor deed. Ze voorspelt geen blessure en geeft geen diagnose.",
                ),
                facts = facts,
                method = PainText.METHOD,
            )
        }

        val last = s.lastEntry!!
        val recent = (s.daysSinceLast ?: Long.MAX_VALUE) <= RECENT_DAYS
        val lines = mutableListOf<String>()
        lines += "In deze periode staan ${s.entries} ${if (s.entries == 1) "log" else "logs"} op ${s.days} " +
            "${if (s.days == 1) "dag" else "dagen"}: ${spotCounts(s)}."

        val previous = s.previousSameSpot
        val change = s.change
        if (previous != null && change != null) {
            lines += when {
                change == 0 -> "Je laatste ${last.spot.label}log is ${last.severity} van 10, net als de keer ervoor (${PerfDates.day(previous.date)})."
                else -> {
                    val direction = if (change > 0) "hoger" else "lager"
                    val amount = abs(change)
                    "Je laatste ${last.spot.label}log is ${last.severity} van 10, $amount ${if (amount == 1) "punt" else "punten"} " +
                        "$direction dan de keer ervoor (${previous.severity} van 10 op ${PerfDates.day(previous.date)})."
                }
            }
        } else {
            lines += "Dit is de eerste keer in deze periode dat je je ${last.spot.label} logt, dus er is nog geen vorige waarde om mee te vergelijken."
        }
        last.trend?.let { lines += "Je gaf bij die log zelf aan: ${it.label}." }

        lines += loadSentence(r.contexts[last.id], last)
        lines += recoverySentence(r.contexts[last.id])
        caution(s.toCheck)?.let { lines += it }
        lines += "Pijn staat boven je herstelcijfer: een goede ochtend of een lichte week maakt de pijn niet minder."

        val css = when {
            !recent -> ""
            last.worthChecking || last.severity >= 7 || last.trend == PainTrend.WORSE -> "hero-alert"
            else -> "hero-warn"
        }
        val sub = if (recent) {
            "Dit is wat je zelf opschreef. Daaronder staat wat je in de week ervoor deed en hoe je herstel er die week uitzag."
        } else {
            "Je laatste log is van ${PerfDates.day(last.date)}, ${s.daysSinceLast} dagen geleden. Sindsdien staat er niets nieuws in je log."
        }
        return PainHero(css, "Laatste log: ${last.spot.label}, ${last.severity} van 10", sub, lines, facts, PainText.METHOD)
    }

    private fun tiles(r: PainReport): List<PainTile> {
        val s = r.summary
        val last = s.lastEntry
        val highest = r.entries.maxByOrNull { it.severity }
        val change = s.change
        return listOf(
            PainTile(
                "Laatste log",
                last?.let { "${it.severity} / 10" } ?: PerformanceText.NO_MEASUREMENT,
                last?.let { "${it.spot.label} · ${PerfDates.day(it.date)}" } ?: "nog niets gelogd",
                last?.let { PainText.severityTone(it.severity) } ?: "tone-none",
                "pijnschaal",
            ),
            PainTile(
                "Hoogste in deze periode",
                highest?.let { "${it.severity} / 10" } ?: PerformanceText.NO_MEASUREMENT,
                highest?.let { "${it.spot.label} · ${PerfDates.day(it.date)}" } ?: "nog niets gelogd",
                highest?.let { PainText.severityTone(it.severity) } ?: "tone-none",
                null,
            ),
            PainTile(
                "Dagen met pijn",
                "${s.days}",
                "van de laatste ${r.windowDays} dagen",
                "tone-none",
                null,
            ),
            PainTile(
                "Verandering",
                when {
                    change == null -> PerformanceText.NO_MEASUREMENT
                    change == 0 -> "gelijk"
                    change > 0 -> "+$change"
                    else -> "$change"
                },
                when {
                    change == null -> "nog geen tweede log van dezelfde plek"
                    change == 0 -> "net als de vorige log van dezelfde plek"
                    else -> "tegenover de vorige log van dezelfde plek"
                },
                when {
                    change == null || change == 0 -> "tone-none"
                    change > 0 -> "tone-bad"
                    else -> "tone-good"
                },
                "verloop",
            ),
        )
    }

    private fun weekText(w: PainWeek?): String {
        if (w == null) return "geen data"
        val bits = mutableListOf<String>()
        w.km?.let { bits += "${f(it)} km" }
        w.seconds?.let { bits += hours(it) }
        w.hardMinutes?.takeIf { it > 0 }?.let { bits += "${n0(it)} min hard" }
        bits += when {
            w.hasLoad -> "belasting ${signedPct(w.differencePct)} t.o.v. je gewone week"
            w.load != null -> "belasting ${n0(w.load)} punten, nog geen gewone week om mee te vergelijken"
            else -> "belasting van die week niet volledig bekend"
        }
        return bits.joinToString(" · ")
    }

    private fun recoveryText(w: PainWeek?): String {
        val r = w?.recovery ?: return "geen Garmin-hersteldata"
        return when {
            r.available == 1 && r.deviating == 0 -> "binnen je norm (1 ochtend)"
            r.available == 1 -> "buiten je norm (1 ochtend)"
            r.deviating == 0 -> "binnen je norm (${r.available} ochtenden)"
            else -> "${r.deviating} van ${r.available} ochtenden buiten je norm" + (if (r.strong) " (sterk)" else "")
        }
    }

    private fun rows(r: PainReport): List<PainRow> = r.entries.map { entry ->
        val w = r.contexts[entry.id]
        PainRow(
            id = entry.id,
            dateText = PerfDates.day(entry.date),
            dateLong = PerfDates.dayLong(entry.date),
            spot = entry.spot.label,
            severity = entry.severity,
            severityText = "${entry.severity} van 10",
            severityCss = PainText.severityTone(entry.severity),
            trendText = entry.trend?.label ?: PerformanceText.NO_MEASUREMENT,
            trendCss = PainText.trendTone(entry),
            whenText = entry.whenItHurts?.label ?: PerformanceText.NO_MEASUREMENT,
            weekText = weekText(w),
            weekAboveUsual = w?.isAboveUsual == true,
            recoveryText = recoveryText(w),
            recoveryDeviating = (w?.recovery?.deviating ?: 0) > 0,
            note = entry.note.orEmpty(),
            checkText = if (entry.worthChecking) "laat nakijken" else null,
        )
    }

    private fun chart(r: PainReport): Map<String, Any?> {
        val dates = generateSequence(r.from) { it.plusDays(1) }.takeWhile { !it.isAfter(r.to) }.toList()
        val byDay = r.days.associateBy { it.date }
        return mapOf(
            "labels" to dates.map { it.toString() },
            "load" to dates.map { r.loadByDay[it]?.trimp },
            "severity" to dates.map { byDay[it]?.maxSeverity },
            "count" to dates.map { byDay[it]?.entries?.size ?: 0 },
            "names" to dates.map { date ->
                byDay[date]?.entries?.joinToString("; ") { e ->
                    "${e.spot.label} ${e.severity} van 10" + (e.trend?.let { t -> " (${t.label})" } ?: "")
                }.orEmpty()
            },
            "today" to r.today.toString(),
        )
    }

    fun build(r: PainReport): PainPage {
        val emptyText = when {
            r.totalEntries == 0 -> "Je hebt nog geen pijn gelogd."
            r.entries.isEmpty() -> "In deze periode staat geen log."
            else -> ""
        }
        val older = r.totalEntries - r.entries.size
        return PainPage(
            hero = hero(r),
            tiles = tiles(r),
            rows = rows(r),
            chart = chart(r),
            periodLabel = PerfDates.range(r.from, r.to),
            emptyText = emptyText,
            olderText = if (older > 0) {
                "Er ${if (older == 1) "staat" else "staan"} nog $older ${if (older == 1) "log" else "logs"} van vóór deze periode. " +
                    "Vergroot de periode om ze te zien."
            } else {
                null
            },
            legend = "Blauw: je belasting per dag. De stippen zijn je logs: hoger is meer pijn (0 tot 10), donkerder is meer pijn. " +
                "Klik op een dag om je trainingen te zien.",
            spots = PainSpot.entries.map { it.name to it.label },
            trends = PainTrend.entries.map { it.name to it.label },
            whens = PainWhen.entries.map { it.name to it.label },
            todayIso = r.today.toString(),
        )
    }

    /** The short line under the pain strip on the Belasting page. Null when nothing was logged in that period. */
    fun stripSummary(entries: List<PainEntry>): String? {
        if (entries.isEmpty()) return null
        val s = PainAnalysis.summary(entries, entries.maxOf { it.date })
        val last = s.lastEntry!!
        return "${s.entries} ${if (s.entries == 1) "log" else "logs"} op ${s.days} ${if (s.days == 1) "dag" else "dagen"}, " +
            "laatst ${last.spot.label} ${last.severity} van 10 (${PerfDates.day(last.date)})."
    }

    /** One line for the Belasting hero: pain always outranks a good recovery score. */
    fun loadHeroLine(entries: List<PainEntry>, today: java.time.LocalDate): String? {
        val recent = PainAnalysis.recent(entries, today, RECENT_DAYS.toInt())
        if (recent.isEmpty()) return null
        val last = recent.maxBy { it.date }
        val worst = recent.maxBy { it.severity }
        val spots = recent.map { it.spot }.distinct().joinToString(", ") { it.label }
        return "Pijn: je logde ${recent.size} ${if (recent.size == 1) "keer" else "keer"} pijn in de laatste $RECENT_DAYS dagen " +
            "($spots; laatste ${last.spot.label} ${last.severity} van 10 op ${PerfDates.day(last.date)}, hoogste ${worst.severity} van 10). " +
            "Pijn weegt zwaarder dan je herstelcijfer: de cijfers hierboven zeggen daar niets over."
    }
}
