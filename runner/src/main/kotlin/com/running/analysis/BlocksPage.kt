package com.running.analysis

import com.running.load.BlockCompare
import com.running.load.BlockMetric
import com.running.load.BlockStats
import com.running.load.SessionClass
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.Format
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Reading order of the "Blokken vergelijken" page: choose the blocks, conclusion first, then charts, then the folded
 * table. Two blocks are put next to each other, never scored: more load is not "better" and the app does not say so.
 * All text and number formatting lives here.
 */
object BlocksPage {
    const val NOTE = "Verband, geen oorzaak. Wat je in een blok deed, is niet de enige reden dat je herstel of conditie anders was: " +
        "slaap, ziekte, werk, het weer en de periode van het jaar spelen ook mee."

    /** Under this change in % two amounts are called "about the same". */
    private const val SAME_PCT = 5.0

    data class Row(val label: String, val a: String, val b: String, val diff: String, val groupStart: Boolean = false, val note: String? = null)

    data class Tile(val label: String, val a: String, val b: String, val sub: String)

    /** One block as the picker and the hero show it: when it was, what it held, and which race it leads to. */
    data class Head(
        val range: String,
        val role: String,
        val facts: String,
        val raceName: String?,
        val raceLine: String?,
        val raceId: Long?,
    )

    /** One training type in the mix of a block, as a stacked bar plus a row in the legend table. */
    data class MixRow(val label: String, val css: String, val runs: Int, val km: String, val pct: Double)

    /** Both blocks on one line of the mix table, so a type that only one block had stays visible. */
    data class MixCompareRow(val label: String, val css: String, val a: String, val b: String)

    /** A plain-Dutch observation that stands on its own; no judgement, only what the two blocks differ in. */
    data class Insight(val label: String, val text: String)

    /** The one-line verdict per subject (recovery, condition), shown right under the headline. */
    data class Line(val label: String, val text: String)

    data class RaceText(val name: String, val line: String, val id: Long)

    data class Pick(
        val id: Long,
        val name: String,
        val date: String,
        val meta: String,
        val block: String,
        val linkA: String,
        val linkB: String,
        val isA: Boolean,
        val isB: Boolean,
    )

    /** "Vergelijk met nu": the same number of weeks up to yesterday, offered as a pick for either block. */
    data class NowPick(
        val range: String,
        val weeks: Int,
        val linkA: String,
        val linkB: String,
        val isA: Boolean,
        val isB: Boolean,
    )

    data class Chart(
        val weeks: List<String>,
        /** First day of each week, for block A and B: the table shows them so the reader can check the alignment. */
        val weekStartA: List<String?>,
        val weekStartB: List<String?>,
        val kmA: List<Double?>,
        val kmB: List<Double?>,
        val loadA: List<Double?>,
        val loadB: List<Double?>,
        val hrvA: List<Double?>,
        val hrvB: List<Double?>,
        val restingHrA: List<Double?>,
        val restingHrB: List<Double?>,
        val sleepA: List<Double?>,
        val sleepB: List<Double?>,
        val batteryA: List<Double?>,
        val batteryB: List<Double?>,
        /** The efficiency of the easy runs per week, in metres per heartbeat (EF × 60). */
        val easyEfA: List<Double?>,
        val easyEfB: List<Double?>,
        /** Easy pace in seconds per kilometre; the chart draws speed, so a higher point is faster. */
        val easyPaceA: List<Double?>,
        val easyPaceB: List<Double?>,
        val easyHrA: List<Double?>,
        val easyHrB: List<Double?>,
        val intervalEfA: List<Double?>,
        val intervalEfB: List<Double?>,
    )

    data class View(
        val headline: String,
        val lines: List<Line>,
        val insights: List<Insight>,
        val headA: Head,
        val headB: Head,
        val rangeA: String,
        val rangeB: String,
        val raceA: RaceText?,
        val raceB: RaceText?,
        val tiles: List<Tile>,
        val rows: List<Row>,
        val mixA: List<MixRow>,
        val mixB: List<MixRow>,
        val mixCompare: List<MixCompareRow>,
        val chart: Chart,
        val hasWeeks: Boolean,
        val hasLoad: Boolean,
        val hasRecovery: Boolean,
        val hasSleep: Boolean,
        val hasPerf: Boolean,
        val notes: List<String>,
    )

    fun of(r: BlockResult): View {
        val a = r.a
        val b = r.b
        val chart = chart(r)
        // A stays the earlier block when the two are swapped the other way round, so the role labels never lie.
        val aFirst = !a.from.isAfter(b.from)
        return View(
            headline = headline(a, b),
            lines = lines(r),
            insights = insights(r),
            headA = head(a, r.raceA, if (aFirst) "vroeger" else "recenter"),
            headB = head(b, r.raceB, if (aFirst) "recenter" else "vroeger"),
            rangeA = range(a),
            rangeB = range(b),
            raceA = r.raceA?.let(::raceText),
            raceB = r.raceB?.let(::raceText),
            tiles = tiles(r),
            rows = rows(r),
            mixA = mix(a),
            mixB = mix(b),
            mixCompare = mixCompare(a, b),
            chart = chart,
            hasWeeks = chart.weeks.isNotEmpty(),
            hasLoad = a.loadPerWeek != null || b.loadPerWeek != null,
            hasRecovery = listOf(a, b).any { it.hrv.median != null || it.restingHr.median != null },
            hasSleep = listOf(a, b).any { it.sleepMinutes.median != null || it.bodyBattery.median != null },
            hasPerf = (chart.easyEfA + chart.easyEfB + chart.intervalEfA + chart.intervalEfB).any { it != null },
            notes = notes(r),
        )
    }

    /** The picker needs a head before the comparison runs (empty state, or a block that is not valid yet). */
    fun head(
        s: BlockStats?,
        race: BlockRace?,
        role: String = "vroeger",
        fallbackFrom: java.time.LocalDate? = null,
        fallbackTill: java.time.LocalDate? = null,
    ): Head {
        if (s == null) {
            val range = if (fallbackFrom != null && fallbackTill != null) PerfDates.range(fallbackFrom, fallbackTill) else "-"
            return Head(range, role, "", null, null, null)
        }
        val weeks = s.days / 7
        val rest = s.days % 7
        val length = when {
            weeks == 0 -> "${s.days} dagen"
            rest == 0 -> "$weeks weken"
            rest == 1 -> "$weeks weken en 1 dag"
            else -> "$weeks weken en $rest dagen"
        }
        val runs = if (s.runs == 1) "1 training" else "${s.runs} trainingen"
        return Head(
            range = PerfDates.range(s.from, s.till),
            role = role,
            facts = "$length · $runs · ${num(s.km)} km",
            raceName = race?.name,
            raceLine = race?.let { "${PerfDates.day(it.date)} · ${Format.km(it.distanceMeters, 1)}" },
            raceId = race?.id,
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
        pct > 0 -> "${pct.roundToInt()}\u00A0% meer $noun"
        else -> "${abs(pct).roundToInt()}\u00A0% minder $noun"
    }

    private fun signed(pct: Double) = Format.percent(pct, 0, signed = true)

    private fun headline(a: BlockStats, b: BlockStats): String {
        val km = amount(pctChange(a.kmPerWeek, b.kmPerWeek), "kilometer per week")
        val load = amount(pctChange(a.loadPerWeek, b.loadPerWeek), "belasting")
        val parts = listOfNotNull(km, load)
        return if (parts.isEmpty()) "Twee blokken naast elkaar" else "Blok B had ${parts.joinToString(" en ")} dan blok A"
    }

    private fun lines(r: BlockResult): List<Line> {
        val a = r.a
        val b = r.b
        val out = mutableListOf<Line>()
        val hrv = diff(a.hrv.median, b.hrv.median, "ms", 1, trim = true)
        val rhr = diff(a.restingHr.median, b.restingHr.median, "bpm", 1, trim = true)
        if (hrv != null || rhr != null) {
            out += Line(
                "Herstel",
                listOfNotNull(hrv?.let { "HRV $it" }, rhr?.let { "rusthartslag $it" }).joinToString(", ") +
                    " (gemiddelde ochtend, blok B tegenover blok A).",
            )
        }
        val easy = r.fitness.easyVerdict
        out += Line(
            "Conditie",
            when (easy.status) {
                EfVerdict.Status.IMPROVED -> "Sterk bewijs: rustige lopen waren in blok B efficiënter bij dezelfde hartslag (${PerformanceText.pct(easy.changePct)})."
                EfVerdict.Status.DECLINED -> "Sterk bewijs: rustige lopen waren in blok B minder efficiënt bij dezelfde hartslag (${PerformanceText.pct(easy.changePct)})."
                EfVerdict.Status.STABLE -> "Geen verschil aangetoond in de efficiëntie van rustige lopen."
                EfVerdict.Status.BELOW_THRESHOLD ->
                    "Klein verschil in de efficiëntie van rustige lopen (${PerformanceText.pct(easy.changePct)}), onder de drempel van " +
                        "${EfVerdict.THRESHOLD_PCT.toInt()} %: meetbaar, maar geen verbetering of verslechtering."
                EfVerdict.Status.UNCERTAIN -> "Indicatie van een verschil in efficiëntie, maar nog niet genoeg bewijs."
                EfVerdict.Status.INSUFFICIENT_DATA -> "Te weinig rustige lopen met hartslag voor een oordeel."
            },
        )
        return out
    }

    /**
     * What stands out between the two blocks. Every line is neutral and says what changed, not what should have been
     * better; at most four lines, so the conclusion stays scannable.
     */
    private fun insights(r: BlockResult): List<Insight> {
        val a = r.a
        val b = r.b
        val out = mutableListOf<Insight>()

        pctChange(a.kmPerWeek, b.kmPerWeek)?.let { pct ->
            if (abs(pct) >= 10) out += Insight(
                "Omvang",
                "Je liep in blok B ${abs(pct).roundToInt()} % ${if (pct > 0) "meer" else "minder"} per week " +
                    "(${num(a.kmPerWeek)} → ${num(b.kmPerWeek)} km).",
            )
        }
        if (b.longRuns != a.longRuns) {
            val more = b.longRuns > a.longRuns
            out += Insight(
                "Duurlopen",
                "Blok B had ${abs(b.longRuns - a.longRuns)} lange ${if (abs(b.longRuns - a.longRuns) == 1) "duurloop" else "duurlopen"} " +
                    "${if (more) "meer" else "minder"} (${a.longRuns} tegenover ${b.longRuns}).",
            )
        }
        if (abs(b.hardSessions - a.hardSessions) >= 2) {
            out += Insight(
                "Zware trainingen",
                "In blok B stonden ${abs(b.hardSessions - a.hardSessions)} ${if (b.hardSessions > a.hardSessions) "meer" else "minder"} " +
                    "zware trainingen (${a.hardSessions} tegenover ${b.hardSessions}).",
            )
        }
        val easyA = share(a, SessionClass.EASY)
        val easyB = share(b, SessionClass.EASY)
        if (easyA != null && easyB != null && abs(easyB - easyA) >= 5) {
            out += Insight(
                "Rustig aandeel",
                "Het aandeel rustige kilometers was in blok B ${abs(easyB - easyA).roundToInt()} procentpunten " +
                    "${if (easyB > easyA) "hoger" else "lager"} (${easyA.roundToInt()} % tegenover ${easyB.roundToInt()} %).",
            )
        }
        val longestA = a.longestRunKm
        val longestB = b.longestRunKm
        if (longestA != null && longestB != null && abs(longestB - longestA) >= 3) {
            out += Insight(
                "Langste run",
                "De langste run was in blok B ${num(abs(longestB - longestA))} km ${if (longestB > longestA) "langer" else "korter"} " +
                    "(${num(longestA)} → ${num(longestB)} km).",
            )
        }
        buildUp(a, "A")?.let { out += Insight("Opbouw", it) }
        buildUp(b, "B")?.let { out += Insight("Opbouw", it) }
        return out.take(4)
    }

    /** Last week against the first week of the block, when both have a full week: says whether the block built up or tapered. */
    private fun buildUp(s: BlockStats, key: String): String? {
        if (s.weeks.size < 4) return null
        val first = s.weeks.first().km
        val last = s.weeks.last().km
        if (first <= 0.0) return null
        val pct = (last / first - 1) * 100
        if (abs(pct) < 20) return null
        return "In blok $key liep je in de laatste week ${abs(pct).roundToInt()} % ${if (pct > 0) "meer" else "minder"} " +
            "dan in de eerste (${num(first)} → ${num(last)} km)."
    }

    private fun share(s: BlockStats, cls: SessionClass): Double? {
        val total = s.mix.sumOf { it.km }
        if (total <= 0.0) return null
        val of = s.mix.firstOrNull { it.cls == cls }?.km ?: return 0.0
        return of / total * 100
    }

    private fun notes(r: BlockResult): List<String> {
        val out = mutableListOf<String>()
        listOf("A" to r.a, "B" to r.b).forEach { (name, s) ->
            if (s.loadPerWeek == null) out += "Blok $name: de belasting is onbekend. Er is hartslag nodig en die is maar van ${s.knownLoadDays} van de ${s.days} dagen bekend."
            if (s.hrv.days == 0 && s.restingHr.days == 0) out += "Blok $name: geen Garmin-herstelgegevens in deze periode."
            if (s.days < 28) out += "Blok $name is korter dan 4 weken: een gemiddelde over weinig dagen schommelt sterk."
            val rest = s.days % 7
            if (s.weeks.isNotEmpty() && rest > 0) {
                out += "Blok $name duurt ${s.days} dagen: de weekgrafiek toont de eerste ${s.weeks.size} hele weken. " +
                    (if (rest == 1) "De laatste dag telt alleen mee in de totalen." else "De laatste $rest dagen tellen alleen mee in de totalen.")
            }
        }
        if (r.a.days != r.b.days) out += "De blokken zijn niet even lang (${r.a.days} en ${r.b.days} dagen). Totalen staan daarom ook per week."
        if (!r.a.till.isBefore(r.b.from) && !r.a.from.isAfter(r.b.till)) out += "De twee blokken overlappen elkaar."
        return out
    }

    // ---------------------------------------------------------------- numbers

    private fun num(v: Double?, d: Int = 1) = PerformanceText.f(v, d)

    private fun metric(m: BlockMetric, unit: String, d: Int = 0, trim: Boolean = false) =
        if (m.median == null) "-" else "${Format.decimal(m.median, d, trim = trim)} $unit".trim()

    private fun diff(a: Double?, b: Double?, unit: String, d: Int = 1, trim: Boolean = false): String? =
        if (a == null || b == null) null else Format.decimal(b - a, d, signed = true, unit = unit, trim = trim)

    private fun pctText(a: Double?, b: Double?): String = pctChange(a, b)?.let { Format.percent(it, 0, signed = true) } ?: PerformanceText.NO_MEASUREMENT

    private fun absText(a: Double?, b: Double?, unit: String, d: Int = 1, trim: Boolean = false) =
        diff(a, b, unit, d, trim) ?: PerformanceText.NO_MEASUREMENT

    private fun tiles(r: BlockResult): List<Tile> {
        val a = r.a
        val b = r.b
        return buildList {
            add(Tile("Kilometer per week", num(a.kmPerWeek), num(b.kmPerWeek), pctText(a.kmPerWeek, b.kmPerWeek)))
            add(Tile("Belasting per week", num(a.loadPerWeek, 0), num(b.loadPerWeek, 0), pctText(a.loadPerWeek, b.loadPerWeek)))
            add(Tile("HRV (nacht)", Format.decimal(a.hrv.median, 1, trim = true), Format.decimal(b.hrv.median, 1, trim = true), absText(a.hrv.median, b.hrv.median, "ms", 1, trim = true)))
            add(Tile("Rusthartslag", Format.decimal(a.restingHr.median, 1, trim = true), Format.decimal(b.restingHr.median, 1, trim = true), absText(a.restingHr.median, b.restingHr.median, "bpm", 1, trim = true)))
            add(Tile("Efficiëntie rustig", PerformanceText.efMetres(r.fitness.periodA.easyEf), PerformanceText.efMetres(r.fitness.periodB.easyEf), PerformanceText.pct(r.fitness.easyEfChangePct)))
        }
    }

    private fun rows(r: BlockResult): List<Row> {
        val a = r.a
        val b = r.b
        val fa = r.fitness.periodA
        val fb = r.fitness.periodB
        return listOf(
            Row("Trainingen", a.runs.toString(), b.runs.toString(), Format.integer(b.runs - a.runs, signed = true), groupStart = true),
            Row("Kilometer totaal", num(a.km), num(b.km), absText(a.km, b.km, "km")),
            Row("Kilometer per week", num(a.kmPerWeek), num(b.kmPerWeek), pctText(a.kmPerWeek, b.kmPerWeek)),
            Row("Uren lopen", num(a.hours), num(b.hours), absText(a.hours, b.hours, "u")),
            Row("Langste run", num(a.longestRunKm).let { if (it == "-") it else "$it km" }, num(b.longestRunKm).let { if (it == "-") it else "$it km" }, absText(a.longestRunKm, b.longestRunKm, "km")),
            Row("Lange duurlopen", a.longRuns.toString(), b.longRuns.toString(), Format.integer(b.longRuns - a.longRuns, signed = true)),
            Row("Zware trainingen", a.hardSessions.toString(), b.hardSessions.toString(), Format.integer(b.hardSessions - a.hardSessions, signed = true),
                note = "Tempo, interval, wedstrijd, of zwaarder dan 90 % van je eigen recente trainingen."),
            Row("Dagen zonder run", a.restDays.toString(), b.restDays.toString(), Format.integer(b.restDays - a.restDays, signed = true)),
            Row("Belasting per week", num(a.loadPerWeek, 0), num(b.loadPerWeek, 0), pctText(a.loadPerWeek, b.loadPerWeek), groupStart = true,
                note = "Hartslaggebaseerd (TRIMP), eigen berekening van de app."),
            Row("HRV (nachtgemiddelde)", metric(a.hrv, "ms", 1, trim = true), metric(b.hrv, "ms", 1, trim = true), absText(a.hrv.median, b.hrv.median, "ms", 1, trim = true), groupStart = true,
                note = "Mediaan van de ochtenden. Bekend op ${a.hrv.days} en ${b.hrv.days} ochtenden."),
            Row("Rusthartslag", metric(a.restingHr, "bpm", 1, trim = true), metric(b.restingHr, "bpm", 1, trim = true), absText(a.restingHr.median, b.restingHr.median, "bpm", 1, trim = true),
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

    // ---------------------------------------------------------------- training mix

    private fun mix(s: BlockStats): List<MixRow> {
        val totalKm = s.mix.sumOf { it.km }
        return s.mix.map { m ->
            MixRow(
                label = m.cls.label,
                css = "mix-" + m.cls.name.lowercase(),
                runs = m.runs,
                km = num(m.km),
                pct = if (totalKm <= 0.0) 0.0 else m.km / totalKm * 100,
            )
        }
    }

    private fun mixCompare(a: BlockStats, b: BlockStats): List<MixCompareRow> =
        (a.mix.map { it.cls } + b.mix.map { it.cls }).distinct().sortedBy { it.ordinal }.map { cls ->
            fun cell(s: BlockStats): String {
                val m = s.mix.firstOrNull { it.cls == cls } ?: return "–"
                return "${m.runs} × · ${num(m.km)} km"
            }
            MixCompareRow(cls.label, "mix-" + cls.name.lowercase(), cell(a), cell(b))
        }

    // ---------------------------------------------------------------- charts

    private fun chart(r: BlockResult): Chart {
        val a = r.a
        val b = r.b
        val n = maxOf(a.weeks.size, b.weeks.size)
        fun <T> col(s: BlockStats, f: (com.running.load.BlockWeek) -> T?): List<T?> = (0 until n).map { i -> s.weeks.getOrNull(i)?.let(f) }
        fun hours(minutes: Double?) = minutes?.div(60)
        val perfA = BlockCompare.perfWeeks(a.from, a.till, r.fitness.easySamplesA, r.fitness.intervalSamplesA)
        val perfB = BlockCompare.perfWeeks(b.from, b.till, r.fitness.easySamplesB, r.fitness.intervalSamplesB)
        fun <T> perfCol(weeks: List<com.running.load.BlockPerfWeek>, f: (com.running.load.BlockPerfWeek) -> T?): List<T?> =
            (0 until n).map { i -> weeks.getOrNull(i)?.let(f) }
        // EF in metres per heartbeat, the same unit as the tiles and the table.
        fun metres(ef: Double?) = ef?.times(60)
        return Chart(
            weeks = (1..n).map { "Week $it" },
            weekStartA = col(a) { PerfDates.dayShort(it.start) },
            weekStartB = col(b) { PerfDates.dayShort(it.start) },
            kmA = col(a) { it.km }, kmB = col(b) { it.km },
            loadA = col(a) { it.trimp }, loadB = col(b) { it.trimp },
            hrvA = col(a) { it.hrv }, hrvB = col(b) { it.hrv },
            restingHrA = col(a) { it.restingHr }, restingHrB = col(b) { it.restingHr },
            sleepA = col(a) { hours(it.sleepMinutes) }, sleepB = col(b) { hours(it.sleepMinutes) },
            batteryA = col(a) { it.bodyBattery }, batteryB = col(b) { it.bodyBattery },
            easyEfA = perfCol(perfA) { metres(it.easyEf) }, easyEfB = perfCol(perfB) { metres(it.easyEf) },
            easyPaceA = perfCol(perfA) { it.easyPaceSeconds }, easyPaceB = perfCol(perfB) { it.easyPaceSeconds },
            easyHrA = perfCol(perfA) { it.easyHr }, easyHrB = perfCol(perfB) { it.easyHr },
            intervalEfA = perfCol(perfA) { metres(it.intervalEf) }, intervalEfB = perfCol(perfB) { metres(it.intervalEf) },
        )
    }

    // ---------------------------------------------------------------- race shortcuts

    /**
     * "Vergelijk met nu": the same [weeks] weeks up to yesterday. The page offers it next to the races, because a block
     * does not have to end on a race: the most recent weeks are compared just as well.
     */
    fun now(weeks: Int, today: java.time.LocalDate, fromA: String, tillA: String, fromB: String, tillB: String): NowPick {
        val r = BlockService.upToToday(today, weeks)
        val from = r.from.toString()
        val till = r.till.toString()
        return NowPick(
            range = PerfDates.range(r.from!!, r.till!!),
            weeks = weeks,
            linkA = url(from, till, fromB, tillB, weeks),
            linkB = url(fromA, tillA, from, till, weeks),
            isA = fromA == from && tillA == till,
            isB = fromB == from && tillB == till,
        )
    }

    fun picks(
        races: List<BlockRace>,
        weeks: Int,
        fromA: String,
        tillA: String,
        fromB: String,
        tillB: String,
    ): List<Pick> =
        races.sortedByDescending { it.date }.take(12).map { race ->
            val block = BlockService.before(race.date, weeks)
            val from = block.from.toString()
            val till = block.till.toString()
            fun link(a: Boolean) = if (a) url(from, till, fromB, tillB, weeks) else url(fromA, tillA, from, till, weeks)
            Pick(
                id = race.id,
                name = race.name,
                date = PerfDates.day(race.date),
                meta = "${Format.km(race.distanceMeters, 1)} in ${Format.duration(race.movingSeconds)}",
                block = PerfDates.range(block.from!!, block.till!!),
                linkA = link(true),
                linkB = link(false),
                // Marked by the block itself, not by "a race inside it": block B can be the weeks up to today.
                isA = from == fromA && till == tillA,
                isB = from == fromB && till == tillB,
            )
        }

    /** Every choice links back to the conclusion, so the effect of a new block is immediately visible. */
    fun url(fromA: String, tillA: String, fromB: String, tillB: String, weeks: Int) =
        "/blocks?fromA=$fromA&tillA=$tillA&fromB=$fromB&tillB=$tillB&weeks=$weeks#conclusie"
}
