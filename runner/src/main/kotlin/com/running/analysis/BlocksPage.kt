package com.running.analysis

import com.running.load.BlockMetric
import com.running.load.BlockStats
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.Format
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Reading order of the "Blokken vergelijken" page: conclusion first, then charts, then the folded table. Two blocks are put next to
 * each other, never scored: more load is not "better" and the app does not say so. All text and number formatting lives here.
 */
object BlocksPage {
    const val NOTE = "Verband, geen oorzaak. Wat je in een blok deed, is niet de enige reden dat je herstel of conditie anders was: " +
        "slaap, ziekte, werk, het weer en de periode van het jaar spelen ook mee."

    /** Under this change in % two amounts are called "about the same". */
    private const val SAME_PCT = 5.0

    data class Row(val label: String, val a: String, val b: String, val diff: String, val groupStart: Boolean = false, val note: String? = null)

    data class Tile(val label: String, val a: String, val b: String, val diff: String, val unit: String)

    data class RaceText(val name: String, val line: String, val id: Long)

    data class Pick(val id: Long, val name: String, val date: String, val meta: String, val linkA: String, val linkB: String)

    data class Chart(
        val weeks: List<String>,
        val kmA: List<Double?>,
        val kmB: List<Double?>,
        val loadA: List<Double?>,
        val loadB: List<Double?>,
        val hrvA: List<Double?>,
        val hrvB: List<Double?>,
        val restingHrA: List<Double?>,
        val restingHrB: List<Double?>,
    )

    data class View(
        val headline: String,
        val lines: List<String>,
        val rangeA: String,
        val rangeB: String,
        val raceA: RaceText?,
        val raceB: RaceText?,
        val tiles: List<Tile>,
        val rows: List<Row>,
        val chart: Chart,
        val hasWeeks: Boolean,
        val hasLoad: Boolean,
        val hasRecovery: Boolean,
        val notes: List<String>,
    )

    fun of(r: BlockResult): View {
        val a = r.a
        val b = r.b
        val chart = chart(a, b)
        return View(
            headline = headline(a, b),
            lines = lines(r),
            rangeA = range(a),
            rangeB = range(b),
            raceA = r.raceA?.let(::raceText),
            raceB = r.raceB?.let(::raceText),
            tiles = tiles(r),
            rows = rows(r),
            chart = chart,
            hasWeeks = chart.weeks.isNotEmpty(),
            hasLoad = a.loadPerWeek != null || b.loadPerWeek != null,
            hasRecovery = listOf(a, b).any { it.hrv.median != null || it.restingHr.median != null },
            notes = notes(r),
        )
    }

    private fun range(s: BlockStats) = "${PerfDates.range(s.from, s.till)} (${s.days} dagen)"

    private fun raceText(r: BlockRace) =
        RaceText(r.name, "${PerfDates.day(r.date)}: ${Format.km(r.distanceMeters, 1)} in ${Format.duration(r.movingSeconds)}", r.id)

    // ---------------------------------------------------------------- conclusion

    private fun pctChange(a: Double?, b: Double?): Double? = if (a == null || b == null || a <= 0.0) null else (b / a - 1) * 100

    private fun amount(pct: Double?, noun: String): String? = when {
        pct == null -> null
        abs(pct) < SAME_PCT -> "ongeveer evenveel $noun (${signed(pct)})"
        pct > 0 -> "${pct.roundToInt()} % meer $noun"
        else -> "${abs(pct).roundToInt()} % minder $noun"
    }

    private fun signed(pct: Double) = "%+.0f %%".format(java.util.Locale.ROOT, pct)

    private fun headline(a: BlockStats, b: BlockStats): String {
        val km = amount(pctChange(a.kmPerWeek, b.kmPerWeek), "kilometer per week")
        val load = amount(pctChange(a.loadPerWeek, b.loadPerWeek), "belasting")
        val parts = listOfNotNull(km, load)
        return if (parts.isEmpty()) "Twee blokken naast elkaar" else "Blok B had ${parts.joinToString(" en ")} dan blok A"
    }

    private fun lines(r: BlockResult): List<String> {
        val a = r.a
        val b = r.b
        val out = mutableListOf<String>()
        val hrv = diff(a.hrv.median, b.hrv.median, "ms", 0)
        val rhr = diff(a.restingHr.median, b.restingHr.median, "bpm", 0)
        if (hrv != null || rhr != null) {
            out += "Herstel: " + listOfNotNull(
                hrv?.let { "HRV $it" },
                rhr?.let { "rusthartslag $it" },
            ).joinToString(", ") + " (gemiddelde ochtend, blok B tegenover blok A)."
        }
        val easy = r.fitness.easyVerdict
        out += "Conditie: " + when (easy.status) {
            EfVerdict.Status.IMPROVED -> "rustige lopen waren in blok B efficiënter bij dezelfde hartslag (${PerformanceText.pct(easy.changePct)})."
            EfVerdict.Status.DECLINED -> "rustige lopen waren in blok B minder efficiënt bij dezelfde hartslag (${PerformanceText.pct(easy.changePct)})."
            EfVerdict.Status.STABLE -> "de efficiëntie van rustige lopen bleef gelijk."
            EfVerdict.Status.UNCERTAIN -> "het verschil in efficiëntie is niet eenduidig."
            EfVerdict.Status.INSUFFICIENT_DATA -> "te weinig rustige lopen met hartslag voor een oordeel."
        }
        out += NOTE
        return out
    }

    private fun notes(r: BlockResult): List<String> {
        val out = mutableListOf<String>()
        listOf("A" to r.a, "B" to r.b).forEach { (name, s) ->
            if (s.loadPerWeek == null) out += "Blok $name: de belasting is onbekend. Er is hartslag nodig en die is maar van ${s.knownLoadDays} van de ${s.days} dagen bekend."
            if (s.hrv.days == 0 && s.restingHr.days == 0) out += "Blok $name: geen Garmin-herstelgegevens in deze periode."
            if (s.days < 28) out += "Blok $name is korter dan 4 weken: een gemiddelde over weinig dagen schommelt sterk."
        }
        if (r.a.days != r.b.days) out += "De blokken zijn niet even lang (${r.a.days} en ${r.b.days} dagen). Totalen staan daarom ook per week."
        if (!r.a.till.isBefore(r.b.from) && !r.a.from.isAfter(r.b.till)) out += "De twee blokken overlappen elkaar."
        return out
    }

    // ---------------------------------------------------------------- numbers

    private fun num(v: Double?, d: Int = 1) = PerformanceText.f(v, d)

    private fun metric(m: BlockMetric, unit: String, d: Int = 0) = if (m.median == null) "-" else "${num(m.median, d)} $unit".trim()

    private fun diff(a: Double?, b: Double?, unit: String, d: Int = 1): String? =
        if (a == null || b == null) null else "%+.${d}f %s".format(java.util.Locale.ROOT, b - a, unit)

    private fun pctText(a: Double?, b: Double?): String = pctChange(a, b)?.let { "%+.0f %%".format(java.util.Locale.ROOT, it) } ?: "-"

    private fun absText(a: Double?, b: Double?, unit: String, d: Int = 1) = diff(a, b, unit, d) ?: "-"

    private fun tiles(r: BlockResult): List<Tile> {
        val a = r.a
        val b = r.b
        return buildList {
            add(Tile("Kilometer per week", num(a.kmPerWeek), num(b.kmPerWeek), pctText(a.kmPerWeek, b.kmPerWeek), "km"))
            add(Tile("Belasting per week", num(a.loadPerWeek, 0), num(b.loadPerWeek, 0), pctText(a.loadPerWeek, b.loadPerWeek), ""))
            add(Tile("HRV (nacht)", num(a.hrv.median, 0), num(b.hrv.median, 0), absText(a.hrv.median, b.hrv.median, "ms", 0), "ms"))
            add(Tile("Rusthartslag", num(a.restingHr.median, 0), num(b.restingHr.median, 0), absText(a.restingHr.median, b.restingHr.median, "bpm", 0), "bpm"))
            add(Tile("Efficiëntie rustig", num(r.fitness.periodA.easyEf?.times(60), 2), num(r.fitness.periodB.easyEf?.times(60), 2), PerformanceText.pct(r.fitness.easyEfChangePct), "m per hartslag"))
        }
    }

    private fun rows(r: BlockResult): List<Row> {
        val a = r.a
        val b = r.b
        val fa = r.fitness.periodA
        val fb = r.fitness.periodB
        return listOf(
            Row("Trainingen", a.runs.toString(), b.runs.toString(), "%+d".format(b.runs - a.runs), groupStart = true),
            Row("Kilometer totaal", num(a.km), num(b.km), absText(a.km, b.km, "km")),
            Row("Kilometer per week", num(a.kmPerWeek), num(b.kmPerWeek), pctText(a.kmPerWeek, b.kmPerWeek)),
            Row("Uren lopen", num(a.hours), num(b.hours), absText(a.hours, b.hours, "u")),
            Row("Langste run", num(a.longestRunKm).let { if (it == "-") it else "$it km" }, num(b.longestRunKm).let { if (it == "-") it else "$it km" }, absText(a.longestRunKm, b.longestRunKm, "km")),
            Row("Lange duurlopen", a.longRuns.toString(), b.longRuns.toString(), "%+d".format(b.longRuns - a.longRuns)),
            Row("Zware trainingen", a.hardSessions.toString(), b.hardSessions.toString(), "%+d".format(b.hardSessions - a.hardSessions),
                note = "Tempo, interval, wedstrijd, of zwaarder dan 90 % van je eigen recente trainingen."),
            Row("Dagen zonder run", a.restDays.toString(), b.restDays.toString(), "%+d".format(b.restDays - a.restDays)),
            Row("Belasting per week", num(a.loadPerWeek, 0), num(b.loadPerWeek, 0), pctText(a.loadPerWeek, b.loadPerWeek), groupStart = true,
                note = "Hartslaggebaseerd (TRIMP), eigen berekening van de app."),
            Row("HRV (nachtgemiddelde)", metric(a.hrv, "ms"), metric(b.hrv, "ms"), absText(a.hrv.median, b.hrv.median, "ms", 0), groupStart = true,
                note = "Mediaan van de ochtenden. Bekend op ${a.hrv.days} en ${b.hrv.days} ochtenden."),
            Row("Rusthartslag", metric(a.restingHr, "bpm"), metric(b.restingHr, "bpm"), absText(a.restingHr.median, b.restingHr.median, "bpm", 0),
                note = "Bekend op ${a.restingHr.days} en ${b.restingHr.days} ochtenden."),
            Row("Slaap", sleep(a.sleepMinutes), sleep(b.sleepMinutes), absText(a.sleepMinutes.median?.div(60), b.sleepMinutes.median?.div(60), "u", 1),
                note = "Bekend op ${a.sleepMinutes.days} en ${b.sleepMinutes.days} nachten."),
            Row("Body Battery bij opstaan", metric(a.bodyBattery, ""), metric(b.bodyBattery, ""), absText(a.bodyBattery.median, b.bodyBattery.median, "", 0),
                note = "Bekend op ${a.bodyBattery.days} en ${b.bodyBattery.days} ochtenden."),
            Row("Efficiëntie rustige lopen", PerformanceText.efMetres(fa.easyEf), PerformanceText.efMetres(fb.easyEf), PerformanceText.pct(r.fitness.easyEfChangePct), groupStart = true,
                note = "Meter per hartslag. Op ${fa.easyRunCount} en ${fb.easyRunCount} rustige lopen met hartslag."),
            Row("Tempo rustige lopen", fa.easyAvgPace, fb.easyAvgPace, absText(fa.easyPaceSeconds, fb.easyPaceSeconds, "s/km", 0), note = "Plus is trager."),
            Row("Hartslag rustige lopen", Format.hr(fa.easyAvgHr), Format.hr(fb.easyAvgHr), absText(fa.easyAvgHr, fb.easyAvgHr, "bpm", 0)),
            Row("Efficiëntie intervallen", PerformanceText.efMetres(fa.intervalEf), PerformanceText.efMetres(fb.intervalEf), PerformanceText.pct(r.fitness.intervalEfChangePct),
                note = "Op ${fa.intervalSessionCount} en ${fb.intervalSessionCount} intervaltrainingen met hartslag."),
        )
    }

    private fun sleep(m: BlockMetric): String {
        val minutes = m.median?.roundToInt() ?: return "-"
        return "${minutes / 60} u ${"%02d".format(minutes % 60)}"
    }

    // ---------------------------------------------------------------- charts

    private fun chart(a: BlockStats, b: BlockStats): Chart {
        val n = maxOf(a.weeks.size, b.weeks.size)
        fun <T> col(s: BlockStats, f: (com.running.load.BlockWeek) -> T?): List<T?> = (0 until n).map { i -> s.weeks.getOrNull(i)?.let(f) }
        return Chart(
            weeks = (1..n).map { "Week $it" },
            kmA = col(a) { it.km }, kmB = col(b) { it.km },
            loadA = col(a) { it.trimp }, loadB = col(b) { it.trimp },
            hrvA = col(a) { it.hrv }, hrvB = col(b) { it.hrv },
            restingHrA = col(a) { it.restingHr }, restingHrB = col(b) { it.restingHr },
        )
    }

    // ---------------------------------------------------------------- race shortcuts

    fun picks(races: List<BlockRace>, weeks: Int, fromA: String, tillA: String, fromB: String, tillB: String): List<Pick> =
        races.sortedByDescending { it.date }.take(12).map { race ->
            val block = BlockService.before(race.date, weeks)
            fun link(a: Boolean) = if (a) url(block.from.toString(), block.till.toString(), fromB, tillB, weeks) else url(fromA, tillA, block.from.toString(), block.till.toString(), weeks)
            Pick(race.id, race.name, PerfDates.day(race.date), "${Format.km(race.distanceMeters, 1)} in ${Format.duration(race.movingSeconds)}", link(true), link(false))
        }

    fun url(fromA: String, tillA: String, fromB: String, tillB: String, weeks: Int) =
        "/blocks?fromA=$fromA&tillA=$tillA&fromB=$fromB&tillB=$tillB&weeks=$weeks"
}
