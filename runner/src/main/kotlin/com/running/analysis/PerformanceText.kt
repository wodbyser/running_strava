package com.running.analysis

import com.running.evidence.Conclusions
import com.running.evidence.Evidence
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.Format
import com.running.strava.analysis.performance.*
import com.running.strava.domain.SessionType
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Visual tone of a value. Only used where a direction is stated as favourable or not; never a medical verdict. */
enum class Tone(val css: String) {
    GOOD("tone-good"),
    BAD("tone-bad"),
    NEUTRAL("tone-neutral"),
    UNCERTAIN("tone-uncertain"),
    NONE("tone-none"),
}

/** Badge for the kind of number: gemeten / berekend / app-schatting / onbeschikbaar. */
enum class Kind(val text: String, val css: String, val help: String) {
    MEASURED("gemeten", "badge-calc", "Rechtstreeks gemeten door je horloge of Garmin."),
    CALCULATED("berekend", "badge-calc", "Met een vaste formule berekend uit je gemeten data."),
    ESTIMATE("app-schatting", "badge-est", "Een model of herkenning van de app, met meer onzekerheid."),
    UNAVAILABLE("onbeschikbaar", "badge-calc", "Niet te berekenen met de data die er is."),
}

data class Tile(
    val label: String,
    val value: String,
    val sub: String? = null,
    val tip: String? = null,
    val tone: Tone = Tone.NEUTRAL,
    val estimate: Boolean = false,
)

/** Dutch date formats without dots or ISO notation: "26 okt 2026", "okt 2026", "26 okt". */
object PerfDates {
    private val MONTHS = listOf("jan", "feb", "mrt", "apr", "mei", "jun", "jul", "aug", "sep", "okt", "nov", "dec")
    private val LONG_MONTHS = listOf("januari", "februari", "maart", "april", "mei", "juni", "juli", "augustus", "september", "oktober", "november", "december")
    private val DAYS = listOf("maandag", "dinsdag", "woensdag", "donderdag", "vrijdag", "zaterdag", "zondag")
    private val TIME = DateTimeFormatter.ofPattern("H:mm", Locale.ROOT)

    fun day(d: LocalDate) = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year}"
    fun dayTime(dt: LocalDateTime) = "${day(dt.toLocalDate())} ${dt.toLocalTime().format(TIME)}"
    fun dayShort(d: LocalDate) = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]}"
    fun dayLong(d: LocalDate) = "${DAYS[d.dayOfWeek.value - 1]} ${d.dayOfMonth} ${LONG_MONTHS[d.monthValue - 1]} ${d.year}"
    /** The long day without the year, for a header that already says today ("zaterdag 12 december"). */
    fun dayLongNoYear(d: LocalDate) = "${DAYS[d.dayOfWeek.value - 1]} ${d.dayOfMonth} ${LONG_MONTHS[d.monthValue - 1]}"
    fun month(ym: YearMonth) = "${MONTHS[ym.monthValue - 1]} ${ym.year}"
    /** Full month name with year, lowercase: "december 2026". */
    fun monthLong(ym: YearMonth) = "${LONG_MONTHS[ym.monthValue - 1]} ${ym.year}"
    fun month(iso: String) = runCatching { month(YearMonth.parse(iso)) }.getOrDefault(iso)
    fun weekOf(iso: String) = runCatching { "week van " + day(LocalDate.parse(iso)) }.getOrDefault(iso)
    fun shortIso(iso: String) = runCatching { dayShort(LocalDate.parse(iso)) }.getOrDefault(iso)
    /** Range as "3 okt – 30 okt 2026"; one day stays one day, and the shared year is only written once. */
    fun range(from: LocalDate, to: LocalDate) = when {
        from == to -> day(from)
        from.year == to.year -> "${dayShort(from)} – ${day(to)}"
        else -> "${day(from)} – ${day(to)}"
    }
}

object PerformanceText {
    const val ASSOCIATION = "Verband, geen oorzaak. Temperatuur, terrein, slaap, vermoeidheid en hartslagband beïnvloeden deze waarden."
    const val SAFETY = "Geen medische beoordeling. Pijn of klachten wegen zwaarder dan elke score."
    const val INTRO = "Hoe evolueert je loopconditie? Deze pagina zoekt trends in je Strava-data over weken en maanden, niet in één run. " +
        "Klik op een ? voor uitleg bij een begrip."

    fun f(v: Double?, d: Int = 1) = Format.decimal(v, d)
    fun pct(v: Double?) = Format.percent(v, 1, signed = true)

    /** Missing is never a zero or a dash (improvement plan 3.6): a tile says "geen meting", its sub says why. */
    const val NO_MEASUREMENT = "geen meting"
    fun nv(text: String?): String = if (text.isNullOrBlank() || text == "-" || text == "–") NO_MEASUREMENT else text
    fun pace(speed: Double?) = Format.pace(speed)

    /** EF in metres per heartbeat: (m/s) / (beats/min) x 60. Easier to read than 0.0209. */
    fun efMetres(ef: Double?) = Format.efMetres(ef, 2)

    fun statusText(s: EfVerdict.Status) = when (s) {
        EfVerdict.Status.IMPROVED -> "sterk bewijs: verbeterd"
        EfVerdict.Status.DECLINED -> "sterk bewijs: verslechterd"
        EfVerdict.Status.BELOW_THRESHOLD -> "klein verschil, onder de drempel"
        EfVerdict.Status.STABLE -> "geen verschil aangetoond"
        EfVerdict.Status.UNCERTAIN -> "indicatie"
        EfVerdict.Status.INSUFFICIENT_DATA -> "onvoldoende data"
    }

    /** Names the EF family and states the Holm correction, shown once above the EF comparisons and in their explanation. */
    fun efCorrectionNote(correctedOver: Int): String {
        val tests = when (correctedOver) {
            0 -> "Op dit moment is er nog geen toetsbare vergelijking."
            1 -> "Dat is nu 1 toets."
            else -> "Dat zijn nu $correctedOver toetsen."
        }
        return "De Holm-correctie geldt voor alle EF-vergelijkingen op deze pagina samen: de zichtbare zonegroep- en " +
            "periodetrends onder Efficiëntie en de EF-indicator in de Conditietrend. $tests Een verschil dat die " +
            "correctie niet doorstaat, zakt van sterk bewijs naar een indicatie of 'geen verschil aangetoond'; richting " +
            "en geschat verschil blijven staan."
    }

    fun statusTone(s: EfVerdict.Status) = when (s) {
        EfVerdict.Status.IMPROVED -> Tone.GOOD
        EfVerdict.Status.DECLINED -> Tone.BAD
        EfVerdict.Status.BELOW_THRESHOLD -> Tone.NEUTRAL
        EfVerdict.Status.STABLE -> Tone.NEUTRAL
        EfVerdict.Status.UNCERTAIN -> Tone.UNCERTAIN
        EfVerdict.Status.INSUFFICIENT_DATA -> Tone.NONE
    }

    fun arrow(d: Direction) = when (d) {
        Direction.HIGHER -> "↑"
        Direction.LOWER -> "↓"
        Direction.BELOW_THRESHOLD -> "→"
        Direction.STABLE -> "→"
        Direction.UNCERTAIN -> "?"
        Direction.INSUFFICIENT -> "–"
    }

    fun typeText(t: SessionType) = when (t) {
        SessionType.RACE -> "wedstrijd"
        SessionType.INTERVAL -> "interval"
        SessionType.TEMPO -> "tempo"
        SessionType.STRIDES -> "strides"
        SessionType.STEADY -> "rustig"
        SessionType.WALK -> "wandelen"
    }

    /** Signed value with a tone: [goodWhenHigher] decides which sign is favourable; inside ±[neutral] it is neutral. */
    fun toneOf(v: Double?, goodWhenHigher: Boolean, neutral: Double): Tone = when {
        v == null -> Tone.NONE
        abs(v) <= neutral -> Tone.NEUTRAL
        (v > 0) == goodWhenHigher -> Tone.GOOD
        else -> Tone.BAD
    }
}

// ---------------------------------------------------------------- overview view model

data class FitnessCard(
    val key: String,
    val title: String,
    val anchor: String,
    val arrow: String,
    val direction: String,
    val verdict: String,
    val tone: Tone,
    val meaning: String,
    val detail: String,
)

data class FitnessHero(val headline: String, val sub: String, val tone: Tone, val cards: List<FitnessCard>)

data class EfCompare(
    val stratum: String,
    val windowDays: Int,
    val recentPeriod: String,
    val earlierPeriod: String,
    val nRecent: Int,
    val nEarlier: Int,
    val efRecent: String,
    val efEarlier: String,
    val change: String,
    val paceRecent: String,
    val paceEarlier: String,
    val hrRecent: String,
    val hrEarlier: String,
    val verdict: String,
    val tone: Tone,
    val explanation: String,
)

data class EfSection(
    val compares: List<EfCompare>,
    val missingNote: String?,
    val shortDays: Int,
    val longDays: Int,
    val noZones: Boolean,
    val correctionNote: String,
)

data class DriftTableRow(val id: Long, val date: String, val name: String, val minutes: String, val drift: String, val driftTone: Tone, val decoupling: String, val decouplingTone: Tone, val gapDecoupling: String)

data class DriftSection(val tiles: List<Tile>, val summary: String, val rows: List<DriftTableRow>, val hasUnavailableDrift: Boolean)

data class ZoneShare(val zone: Int, val pct: Double, val minutes: String, val range: String)

data class ZoneSection(
    val available: Boolean,
    val note: String,
    val sourceText: String,
    val recentShares: List<ZoneShare>,
    val recentLabel: String,
    val rows: List<List<String>>,
)

data class CsSection(val available: Boolean, val reason: String?, val tiles: List<Tile>, val anchors: List<List<String>>, val validation: String)

data class ConsistencyRow(val label: String, val tip: String?, val shortWindow: String, val longWindow: String)

data class ConsistencySection(val available: Boolean, val message: String?, val rows: List<ConsistencyRow>, val gaps: List<String>, val shortWeeks: Int, val longWeeks: Int)

data class DurabilityTableRow(val id: Long, val date: String, val name: String, val minutes: String, val baseline: String, val at60: String, val tone: Tone, val end: String)

data class DurabilitySection(val tiles: List<Tile>, val summary: String, val rows: List<DurabilityTableRow>)

data class LongRunTableRow(
    val id: Long, val date: String, val name: String, val minutes: String,
    val pace: String, val paceTone: Tone, val hr: String, val ef: String, val efTone: Tone,
    val cadence: String, val slower: String, val terrainOk: Boolean,
)

data class LongRunSection(val tiles: List<Tile>, val summary: String, val rows: List<LongRunTableRow>)

data class RepBar(val height: Int, val pace: String)

data class IntervalTableRow(
    val id: Long, val date: String, val name: String, val signature: String, val type: String, val reps: Int, val avgPace: String,
    val bars: List<RepBar>, val fade: String, val fadeTone: Tone, val spread: String, val hrRise: String,
)

data class IntervalGroup(val signature: String, val sessions: Int, val first: String, val last: String, val trend: String, val tone: Tone)

data class IntervalSection(val groups: List<IntervalGroup>, val rows: List<IntervalTableRow>)

data class FunnelStep(val label: String, val count: Int, val pct: Double, val tip: String?, val note: String)

data class CoverageSection(val steps: List<FunnelStep>, val reasons: List<FunnelStep>, val zoneNote: String, val maxHr: String, val version: String)

data class RecentRow(val id: Long, val date: String, val name: String, val type: String, val steady: Boolean, val reason: String?, val coverage: String)

data class PerformancePage(
    val fitness: FitnessHero,
    val ef: EfSection,
    val zones: ZoneSection,
    val drift: DriftSection,
    val cs: CsSection,
    val consistency: ConsistencySection,
    val durability: DurabilitySection,
    val longRuns: LongRunSection,
    val intervals: IntervalSection,
    val hrr: List<Tile>,
    val hrrNote: String,
    val power: List<Tile>,
    val powerNote: String,
    val coverage: CoverageSection,
    val recent: List<RecentRow>,
    val charts: Map<String, Any?>,
)

/** Builds the overview page model: plain-language texts, tones and chart data from a [PerformanceReport]. */
object PerformancePageBuilder {
    private const val NO_DATA = "Onvoldoende data voor een samenvatting"

    /** Missing is never a dash here either: one word, the same as in [PerformanceText.nv]. */
    private fun nv(text: String?) = PerformanceText.nv(text)

    fun build(r: PerformanceReport): PerformancePage {
        val charts = linkedMapOf<String, Any?>()
        val ef = ef(r, charts)
        val zones = zones(r, charts)
        val drift = drift(r, charts)
        val consistency = consistency(r, charts)
        val durability = durability(r, charts)
        val longRuns = longRuns(r, charts)
        val intervals = intervals(r, charts)
        intensity(r, charts)
        val (hrr, hrrNote) = hrr(r)
        val (power, powerNote) = power(r)
        return PerformancePage(
            fitness = fitness(r), ef = ef, zones = zones, drift = drift, cs = cs(r), consistency = consistency,
            durability = durability, longRuns = longRuns, intervals = intervals, hrr = hrr, hrrNote = hrrNote,
            power = power, powerNote = powerNote, coverage = coverage(r),
            recent = r.recent.take(20).map { a ->
                RecentRow(
                    a.a.id, PerfDates.day(a.a.date), a.a.name, PerformanceText.typeText(a.a.sessionType), a.a.steady, a.a.steadyFailure?.text,
                    if (a.a.hasStream) Format.percent(a.a.coverage * 100, 0) else "geen detaildata",
                )
            },
            charts = charts,
        )
    }

    // ------------------------------------------------------------ 1. fitness

    private val anchors = mapOf("ef" to "ef", "cs" to "cs", "drift" to "drift", "durability" to "durability")
    private val tips = mapOf("ef" to "ef", "cs" to "cs", "drift" to "drift", "durability" to "duurzaamheid")

    private fun fitness(r: PerformanceReport): FitnessHero {
        val s = r.fitness
        val cards = s.indicators.map { i ->
            val tone = when (i.isFavourable) {
                true -> Tone.GOOD
                false -> Tone.BAD
                null -> when (i.direction) {
                    Direction.BELOW_THRESHOLD -> Tone.NEUTRAL
                    Direction.STABLE -> Tone.NEUTRAL
                    Direction.UNCERTAIN -> Tone.UNCERTAIN
                    else -> Tone.NONE
                }
            }
            val verdict = when (i.isFavourable) {
                true -> "gunstige richting"
                false -> "ongunstige richting"
                null -> when (i.direction) {
                    Direction.BELOW_THRESHOLD -> "wel een klein verschil, maar onder de drempel"
                    Direction.STABLE -> "geen betekenisvolle verandering aangetoond"
                    Direction.UNCERTAIN -> "indicatie, nog niet sterk genoeg"
                    else -> "nog te weinig runs"
                }
            }
            FitnessCard(tips[i.key] ?: i.key, i.title, anchors[i.key] ?: i.key, PerformanceText.arrow(i.direction), i.direction.text, verdict, tone, i.meaning, i.detail)
        }
        val n = s.indicators.size
        val headline = when {
            !s.hasSummary -> "Nog te weinig data voor een conditietrend"
            s.favourable > 0 && s.unfavourable == 0 -> "Gunstige richting: ${s.favourable} van $n indicatoren, geen enkele ongunstig"
            s.unfavourable > 0 && s.favourable == 0 -> "Ongunstige richting: ${s.unfavourable} van $n indicatoren, geen enkele gunstig"
            s.favourable > 0 -> "Gemengd beeld: ${s.favourable} gunstig, ${s.unfavourable} ongunstig"
            else -> "Geen enkele indicator met een betekenisvolle verandering"
        }
        val tone = when {
            !s.hasSummary -> Tone.NONE
            s.favourable > 0 && s.unfavourable == 0 -> Tone.GOOD
            s.unfavourable > 0 && s.favourable == 0 -> Tone.BAD
            else -> Tone.NEUTRAL
        }
        val d = r.windows.trendDays
        val sub = "Laatste $d dagen tegenover de $d dagen daarvoor. " + fitnessSummaryCounts(s) +
            if (s.hasSummary) "" else " ${s.text}"
        return FitnessHero(headline, sub, tone, cards)
    }

    /** The five evidence classes of the condition trend, so the counts always add up to the number of indicators. */
    fun fitnessSummaryCounts(s: FitnessView.Summary): String =
        "${s.favourable + s.unfavourable} met sterk bewijs, ${s.belowThreshold} met een klein verschil onder de drempel, " +
            "${s.stable} zonder verschil, ${s.uncertain} met een indicatie, ${s.insufficient} met te weinig data."

    // ------------------------------------------------------------ 2. aerobic efficiency

    private fun ef(r: PerformanceReport, charts: MutableMap<String, Any?>): EfSection {
        val today = r.today
        val shortDays = r.efWindows.first()
        val longDays = r.efWindows.last()
        val withData = r.efTrends.filter { it.nA + it.nB > 0 }
        val compares = withData.sortedWith(compareBy({ it.stratum.ordinal }, { it.windowDays })).map { t ->
            val recentFrom = today.minusDays(t.windowDays.toLong() - 1)
            val earlierTo = today.minusDays(t.windowDays.toLong())
            val earlierFrom = today.minusDays(2L * t.windowDays - 1)
            val change = t.changePct
            val rawP = t.pValue
            val adjustedP = t.pAdjusted
            val lostAfterHolm = !t.tempCapped && rawP != null && adjustedP != null &&
                rawP < Conclusions.ALPHA && adjustedP >= Conclusions.ALPHA
            val holmNote = if (lostAfterHolm) when {
                t.status == EfVerdict.Status.STABLE && !t.equivalent ->
                    " Na de Holm-correctie voor de EF-vergelijkingen op deze pagina blijft er geen aantoonbaar verschil over."
                t.status == EfVerdict.Status.UNCERTAIN ->
                    " Na de Holm-correctie voor de EF-vergelijkingen op deze pagina is dit verschil niet meer significant: het blijft een indicatie."
                else -> ""
            } else ""
            val explanation0 = when (t.status) {
                EfVerdict.Status.INSUFFICIENT_DATA -> "Te weinig runs voor een oordeel: minstens ${EfVerdict.MIN_EASY_RUNS} stabiele runs per periode nodig " +
                    "(nu ${t.nEarlierText()} ervoor en ${t.nB} recent)."
                EfVerdict.Status.STABLE -> if (t.equivalent)
                    "Aangetoond binnen de band: je efficiëntie veranderde minder dan ${EfVerdict.THRESHOLD_PCT.toInt()} %, en een equivalentietoets bevestigt dat het verschil binnen die band blijft."
                else "Geen verschil aangetoond: je efficiëntie veranderde minder dan ${EfVerdict.THRESHOLD_PCT.toInt()} %. Dat is geen bewijs dat er niets veranderde; daarvoor is de equivalentietoets niet gehaald."
                EfVerdict.Status.BELOW_THRESHOLD -> "Klein verschil: je efficiëntie veranderde met ${PerformanceText.pct(change)}, " +
                    "minder dan de drempel van ${EfVerdict.THRESHOLD_PCT.toInt()} %. De statistische toets laat het verschil wel zien, " +
                    "maar het is te klein om het 'verbeterd' of 'verslechterd' te noemen. De onzekerheid is bovendien te groot om te " +
                    "bevestigen dat je binnen de band bleef."
                EfVerdict.Status.UNCERTAIN -> "Indicatie: er is een verschil van ${PerformanceText.pct(change)}, maar nog niet genoeg bewijs om het 'verbeterd' of 'verslechterd' te noemen." +
                    (if (t.evidence == Evidence.INDICATION && !lostAfterHolm) " Daarvoor zijn minstens ${Conclusions.STRONG_MIN_PER_SIDE} runs per periode en een significante Welch t-test nodig." else "") +
                    if (t.tempCapped) " Bovendien verschilde de temperatuur meer dan 8 °C tussen beide periodes." else ""
                EfVerdict.Status.IMPROVED -> "Sterk bewijs: je legde recent ${PerformanceText.f(change)} % meer afstand af per hartslag dan ervoor: gunstig."
                EfVerdict.Status.DECLINED -> "Sterk bewijs: je legde recent ${PerformanceText.f(change?.let { -it })} % minder afstand af per hartslag dan ervoor: ongunstig."
            } + holmNote
            val cohort = t.cohort
            val terrainCohortNote = when {
                cohort == null -> ""
                t.excludedOtherTerrain > 0 ->
                    " Vergeleken binnen terreinklasse ${cohort.full} (${cohort.label}); ${t.excludedOtherTerrain} runs uit een andere terreinklasse deden niet mee."
                cohort != com.running.strava.analysis.terrain.Terrain.ROAD ->
                    " Vergeleken binnen terreinklasse ${cohort.full} (${cohort.label})."
                else -> ""
            }
            val explanation = (if (t.fallbackReason == com.running.strava.analysis.performance.TerrainComparison.FEATURE_OFF) explanation0
            else explanation0 + " " + com.running.strava.analysis.performance.TerrainComparison.describe(
                com.running.strava.analysis.performance.TerrainComparison.Selection(
                    t.metric, true, t.eligibleOrdinaryA + t.eligibleOrdinaryB, t.eligibleGapA + t.eligibleGapB,
                    t.nA + t.nB, t.mixedAvailability, t.fallbackReason,
                ),
                "stabiele runs",
            )) + terrainCohortNote
            EfCompare(
                stratum = t.stratum.text, windowDays = t.windowDays,
                recentPeriod = PerfDates.range(recentFrom, today), earlierPeriod = PerfDates.range(earlierFrom, earlierTo),
                nRecent = t.nB, nEarlier = t.nA,
                efRecent = PerformanceText.efMetres(t.medianEfB), efEarlier = PerformanceText.efMetres(t.medianEfA),
                change = PerformanceText.pct(change),
                paceRecent = PerformanceText.pace(t.medianSpeedB), paceEarlier = PerformanceText.pace(t.medianSpeedA),
                hrRecent = Format.hr(t.medianHrB), hrEarlier = Format.hr(t.medianHrA),
                verdict = PerformanceText.statusText(t.status), tone = PerformanceText.statusTone(t.status), explanation = explanation,
            )
        }
        val missing = Stratum.entries.filter { s -> withData.none { it.stratum == s } }
        val missingNote = if (r.zoneSet == null || missing.isEmpty()) null else {
            val counts = missing.joinToString(" en ") { "${it.text}: ${r.steadyPerStratum[it] ?: 0}" }
            "Waarom geen vergelijking voor ${missing.joinToString(" en ") { it.text }}? Een stabiele run is per definitie een rustige duurloop " +
                "(geen interval, tempo of wedstrijd en een gemiddelde hartslag onder 85 % van je max). Bij zulke runs ligt je gemiddelde hartslag " +
                "bijna altijd in zone 1-2, dus er zijn (bijna) geen stabiele runs in de hogere zonegroepen. Aantal stabiele runs ooit: $counts. " +
                "Je harde trainingen worden opgevolgd bij intervallen en kritische snelheid."
        }

        // Chart: every steady run of the zone groups with data as a dot, plus the monthly median as a line.
        val strata = Stratum.entries.filter { s -> r.efPoints.any { it.stratum == s } }
        charts["efPoints"] = strata.map { s ->
            mapOf(
                "label" to s.text,
                "points" to r.efPoints.filter { it.stratum == s }.sortedBy { it.date }.map {
                    mapOf("x" to it.date.toString(), "y" to round2(it.ef * 60), "id" to it.id, "t" to PerfDates.day(it.date), "name" to it.name)
                },
                "monthly" to r.efMonthly.filter { it.stratum == s && it.medianEf != null }.map {
                    mapOf("x" to "${it.month}-15", "y" to round2(it.medianEf!! * 60), "n" to it.runs, "t" to PerfDates.month(it.month))
                },
            )
        }
        return EfSection(compares, missingNote, shortDays, longDays, r.zoneSet == null, PerformanceText.efCorrectionNote(r.efCorrectedOver))
    }

    private fun EfTrend.nEarlierText() = nA.toString()

    // ------------------------------------------------------------ 3. zones per week

    private fun zones(r: PerformanceReport, charts: MutableMap<String, Any?>): ZoneSection {
        val set = r.zoneSet ?: return ZoneSection(false, r.zoneNote, "", emptyList(), "", emptyList())
        val ranges = (0 until 5).map { i -> if (i == 4) "vanaf ${set.floors[4]} bpm" else if (i == 0) "tot ${set.floors[1] - 1} bpm" else "${set.floors[i]}-${set.floors[i + 1] - 1} bpm" }
        val last4 = r.weeks.takeLast(4)
        val totals = (0 until 5).map { z -> last4.sumOf { it.minutes[z] } }
        val sum = totals.sum()
        fun zonePct(w: PeriodZones, z: Int) = if (w.totalMinutes > 0) w.minutes[z] / w.totalMinutes * 100 else 0.0
        val shares = (0 until 5).map { z -> ZoneShare(z + 1, if (sum > 0) totals[z] / sum * 100 else 0.0, Format.decimal(totals[z], 0, unit = "min"), ranges[z]) }
        charts["zoneLabels"] = r.weeks.map { PerfDates.shortIso(it.label) }
        charts["zoneStarts"] = r.weeks.map { it.label }
        charts["zoneTitles"] = r.weeks.map { PerfDates.weekOf(it.label) + " (${it.runs} runs)" }
        charts["zoneSeries"] = (0 until 5).map { z -> r.weeks.map { round1(it.minutes[z]) } }
        charts["zonePctSeries"] = (0 until 5).map { z -> r.weeks.map { round1(zonePct(it, z)) } }
        charts["zoneRanges"] = ranges
        return ZoneSection(
            available = true,
            note = r.zoneNote,
            sourceText = if (set.source == ZoneSource.GARMIN) "Garmin-zones" else "app-zones (schatting)",
            recentShares = shares,
            recentLabel = if (last4.isEmpty()) "" else "Laatste 4 weken met data (${PerfDates.dayShort(LocalDate.parse(last4.first().label))} – ${PerfDates.day(LocalDate.parse(last4.last().label).plusDays(6))}), ${Format.decimal(sum, 0, unit = "minuten")}",
            rows = r.weeks.reversed().map { w ->
                listOf(PerfDates.weekOf(w.label), w.runs.toString(), Format.decimal(w.totalMinutes, 0)) +
                    (0 until 5).map { z -> "${Format.percent(zonePct(w, z), 0)} · ${Format.decimal(w.minutes[z], 0, unit = "min")}" }
            },
        )
    }

    // ------------------------------------------------------------ 4. drift

    private fun drift(r: PerformanceReport, charts: MutableMap<String, Any?>): DriftSection {
        // Same population for drift and decoupling: only runs where the pace of both halves was equal.
        val ok = r.driftRows.filter { it.drift.driftAvailable }
        val medDrift = Stats.median(ok.map { it.drift.driftPct })
        val medDec = Stats.median(ok.map { it.drift.decouplingPct })
        val tiles = listOf(
            Tile("Mediaan hartslagdrift", nv(medDrift?.let { Format.percent(it, 1) }), "over ${ok.size} runs met gelijk tempo", "drift"),
            Tile("Mediaan ontkoppeling", nv(medDec?.let { Format.percent(it, 1) }), "over ${ok.size} van ${r.driftRows.size} stabiele runs", "ontkoppeling"),
            Tile("Runs onder 5 % ontkoppeling", nv(if (ok.isEmpty()) "-" else "${ok.count { it.drift.decouplingPct < 5.0 }} van ${ok.size}"), "vuistregel, niet gevalideerd", "ontkoppeling"),
        )
        val chrono = r.driftRows.sortedBy { it.date }
        charts["driftLabels"] = chrono.map { PerfDates.dayShort(it.date) }
        charts["driftDates"] = chrono.map { it.date.toString() }
        charts["driftIds"] = chrono.map { it.id }
        charts["driftNames"] = chrono.map { it.name }
        charts["driftTitles"] = chrono.map { PerfDates.day(it.date) + " · " + it.name }
        charts["driftValues"] = chrono.map { if (it.drift.driftAvailable) round1(it.drift.driftPct) else null }
        charts["decouplingValues"] = chrono.map { round1(it.drift.decouplingPct) }
        val summary = if (r.driftRows.isEmpty()) "$NO_DATA: nog geen stabiele runs in de laatste ${r.windows.driftDays} dagen." else r.driftSummary
        return DriftSection(
            tiles, summary,
            r.driftRows.map { d ->
                DriftTableRow(
                    d.id, PerfDates.day(d.date), d.name, Format.decimal(d.minutes, 0, unit = "min"),
                    if (d.drift.driftAvailable) "${PerformanceText.pct(d.drift.driftPct)} (${Format.decimal(d.drift.driftBpm, 0, signed = true, unit = "bpm")})" else "– *",
                    if (d.drift.driftAvailable) Tone.NEUTRAL else Tone.NONE,
                    PerformanceText.pct(d.drift.decouplingPct), if (d.drift.decouplingPct > DECOUPLING_RULE) Tone.UNCERTAIN else Tone.NEUTRAL,
                    PerformanceText.pct(d.drift.gapDecouplingPct),
                )
            },
            r.driftRows.any { !it.drift.driftAvailable },
        )
    }

    // ------------------------------------------------------------ 5. critical speed

    private fun cs(r: PerformanceReport): CsSection {
        val c = r.cs
        val v = c.validation
        val anchorsList = when (val o = c.outcome) { is CriticalSpeed.Outcome.Ok -> o.fit.anchors; is CriticalSpeed.Outcome.Abstain -> o.anchors }
        val anchors = anchorsList.sortedBy { it.distanceMeters }.map {
            listOf(Format.km(it.distanceMeters, 0), Format.duration(it.seconds), Format.pace(it.distanceMeters / it.seconds), PerfDates.day(it.date) + if (it.isRace) " (wedstrijd)" else "", it.activityId.toString())
        }
        val measured = when {
            v.n == 0 || v.medianAbsErrorPct == null ->
                "Controle achteraf kon nog niet: er zijn te weinig eerdere snelste stukken om mee te voorspellen (n = ${v.n})."
            else ->
                "Controle achteraf: met de data van toen voorspelde dit model je latere snelste tijden mediaan " +
                    "${Format.percent(v.medianAbsErrorPct, 2)} naast de werkelijke tijd" +
                    (v.meanAbsErrorPct?.let { " (gemiddeld ${Format.percent(it, 1)})" } ?: "") +
                    " (${v.n} voorspellingen; grens ${Format.percent(CriticalSpeed.MAX_WALK_FORWARD_MEDIAN_PCT, 1)})."
        }
        val spread = when {
            c.quality.anchors == 0 -> "Er zijn nog geen snelste stukken in de gekozen periode."
            c.outcome is CriticalSpeed.Outcome.Ok -> "De schatting steunt op ${c.quality.anchors} inspanningen over ${c.quality.distances} afstanden; " +
                "het langste stuk duurt ${Format.decimal(c.quality.durationRatio, 1)} keer zo lang als het kortste."
            else -> "Er zijn ${c.quality.anchors} snelste stukken over ${c.quality.distances} afstanden; " +
                "het langste duurt ${Format.decimal(c.quality.durationRatio, 1)} keer zo lang als het kortste."
        }
        val reliability = when {
            c.outcome !is CriticalSpeed.Outcome.Ok -> ""
            c.usable -> "Daarmee is de schatting betrouwbaar genoeg voor tempozones en analyses."
            else -> "Daarom wordt deze schatting niet gebruikt voor tempozones of analyses."
        }
        val validation = listOf(measured, spread, reliability).filter { it.isNotBlank() }.joinToString(" ")
        val errorTile = Tile(
            "Voorspellingsfout",
            v.medianAbsErrorPct?.let { Format.percent(it, 2) } ?: PerformanceText.NO_MEASUREMENT,
            when {
                v.n == 0 -> "nog geen eerdere voorspellingen"
                v.measured -> "mediaan over ${v.n} eerdere voorspellingen; grens ${Format.percent(CriticalSpeed.MAX_WALK_FORWARD_MEDIAN_PCT, 1)}"
                else -> "${v.n} eerdere voorspellingen; minstens ${CriticalSpeed.MIN_WALK_FORWARD_PREDICTIONS} nodig"
            },
            "voorspellingsfout",
            tone = when {
                v.passes -> Tone.NEUTRAL
                v.n == 0 -> Tone.NONE
                else -> Tone.UNCERTAIN
            },
            estimate = true,
        )
        val garmin = Tile("Garmin lactaatdrempel", nv(c.garminLtHr?.let { "$it bpm" }), "Garmin-schatting, los van de app-schatting", null)
        return when (val o = c.outcome) {
            is CriticalSpeed.Outcome.Ok -> {
                val fit = o.fit
                val reason = if (c.usable) null else "De schatting is onvoldoende betrouwbaar om te gebruiken: ${c.quality.reason}. De waarden hieronder zijn indicatief."
                CsSection(
                    c.usable, reason,
                    listOf(
                        Tile("Kritische snelheid", Format.paceFromSeconds(fit.csSecondsPerKm), "marge ${Format.paceFromSeconds(1000 / fit.csRangeMs.second, false)} – ${Format.paceFromSeconds(1000 / fit.csRangeMs.first, false)} /km", "cs", estimate = true),
                        Tile("Reserve boven dat tempo (D′)", Format.decimal(fit.dPrimeMeters, 0, unit = "m"), "grootteorde", "d-prime", estimate = true),
                        Tile("Hartslag bij dat tempo", nv(c.hrAtCs?.let { Format.hr(it) }), if (c.hrAtCs != null) "mediaan over ${c.hrAnchors} snelste stukken van 10-30 min" else "geen snelste stukken van 10-30 min", null),
                        errorTile,
                        garmin,
                        Tile("Pasvorm (R²)", Format.decimal(fit.r2, 3), "${c.quality.anchors} ankers over ${c.quality.distances} afstanden; R² alleen is niet genoeg", "anker"),
                    ),
                    anchors, validation,
                )
            }
            is CriticalSpeed.Outcome.Abstain -> CsSection(false, "Geen schatting mogelijk: ${o.reason}. Er zijn minstens 3 snelste stukken (bv. 1, 3 en 5 km) uit de laatste ${r.windows.csDays} dagen nodig, waarvan het langste minstens twee keer zo lang duurt als het kortste.", listOf(errorTile, garmin), anchors, validation)
        }
    }

    // ------------------------------------------------------------ 6. intensity (charts only)

    private fun intensity(r: PerformanceReport, charts: MutableMap<String, Any?>) {
        val months = r.months
        charts["intLabels"] = months.map { PerfDates.month(it.label) }
        charts["intMonths"] = months.map { it.label }
        charts["intRuns"] = months.map { it.runs }
        charts["intEasy"] = months.map { round1(it.easyPct) }
        charts["intModerate"] = months.map { round1(it.moderatePct) }
        charts["intHard"] = months.map { round1(it.hardPct) }
        charts["mixLabels"] = r.mix4Weeks.map { PerfDates.shortIso(it.label) }
        charts["mixStarts"] = r.mix4Weeks.map { it.label }
        charts["mixTitles"] = r.mix4Weeks.map { m -> runCatching { val d = LocalDate.parse(m.label); PerfDates.range(d, d.plusDays(27)) }.getOrDefault(m.label) }
        charts["mixSeries"] = SessionType.entries.reversed().map { t -> mapOf("label" to PerformanceText.typeText(t), "type" to t.name, "data" to r.mix4Weeks.map { it.counts[t] ?: 0 }) }
    }

    // ------------------------------------------------------------ 7. consistency

    private fun consistency(r: PerformanceReport, charts: MutableMap<String, Any?>): ConsistencySection {
        val c = r.consistency
        if (!c.enough) return ConsistencySection(false, "Nog te weinig geschiedenis: ${c.message}.", emptyList(), emptyList(), 0, 0)
        val a = c.shortWindow!!
        val b = c.longWindow!!
        fun pctOf(v: Double) = Format.percent(v * 100, 0)
        fun weeksWithRun(w: Consistency.Window) = "${Math.round(w.shareWeeksWithRun * w.weeks)} van ${w.weeks} (${pctOf(w.shareWeeksWithRun)})"
        val rows = listOf(
            ConsistencyRow("Runs in totaal", null, "${a.runs}", "${b.runs}"),
            ConsistencyRow("Runs per week (mediaan)", "mediaan", PerformanceText.f(a.medianRunsPerWeek), PerformanceText.f(b.medianRunsPerWeek)),
            ConsistencyRow("Kilometer per week (mediaan)", "mediaan", PerformanceText.f(a.medianWeeklyKm) + " km", PerformanceText.f(b.medianWeeklyKm) + " km"),
            ConsistencyRow("Weken waarin je liep", null, weeksWithRun(a), weeksWithRun(b)),
            ConsistencyRow("Langste reeks weken op rij met een run", null, "${a.longestStreakWeeks} weken", "${b.longestStreakWeeks} weken"),
            ConsistencyRow("Langste pauze tussen twee runs", null, a.longestGapDays?.let { "$it dagen" } ?: PerformanceText.NO_MEASUREMENT, b.longestGapDays?.let { "$it dagen" } ?: PerformanceText.NO_MEASUREMENT),
            ConsistencyRow("Pauzes van een week of langer", null, "${a.gaps7Plus.size}", "${b.gaps7Plus.size}"),
            ConsistencyRow("Schommeling weekafstand", "schommeling", a.weeklyDistanceCv?.let { pctOf(it) } ?: PerformanceText.NO_MEASUREMENT, b.weeklyDistanceCv?.let { pctOf(it) } ?: PerformanceText.NO_MEASUREMENT),
        )
        charts["weekLabels"] = c.weeks.map { PerfDates.dayShort(it.start) }
        charts["weekStarts"] = c.weeks.map { it.start.toString() }
        charts["weekTitles"] = c.weeks.map { "week van " + PerfDates.day(it.start) }
        charts["weekKm"] = c.weeks.map { round1(it.km) }
        charts["weekRuns"] = c.weeks.map { it.runs }
        return ConsistencySection(
            true, null, rows,
            b.gaps7Plus.map { "${PerfDates.day(it.from)} tot ${PerfDates.day(it.to)}: ${it.days} dagen zonder run" },
            a.weeks, b.weeks,
        )
    }

    // ------------------------------------------------------------ 8. durability

    private fun durability(r: PerformanceReport, charts: MutableMap<String, Any?>): DurabilitySection {
        val days = r.windows.durabilityDays
        val recent = r.durabilityRows.filter { it.date.isAfter(r.today.minusDays(days.toLong())) }
        val at60 = recent.mapNotNull { it.run.efChangeAt60Pct }
        val allAt60 = r.durabilityRows.mapNotNull { it.run.efChangeAt60Pct }
        val late = r.durabilityRows.count { it.run.baseline == DurabilityProfile.Baseline.LATE }
        val early = r.durabilityRows.size - late
        val skipped = r.durabilitySkipped.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.value} ${it.key}" }
        val skippedText = if (skipped.isEmpty()) "" else " Buiten de analyse: $skipped."
        val tiles = listOf(
            Tile("EF na een uur (mediaan, $days dagen)", nv(Stats.median(at60)?.let { Format.percent(100 + it, 0) }),
                if (at60.isEmpty()) "geen lange stabiele runs" else "${at60.size} runs; 100 % = even efficiënt als in het basisblok", "duurzaamheid",
                if (at60.size < MIN_DURABILITY_RUNS) Tone.NONE else lossTone(Stats.median(at60))),
            Tile("EF na een uur (mediaan, alle runs)", nv(Stats.median(allAt60)?.let { Format.percent(100 + it, 0) }), "${allAt60.size} runs", "duurzaamheid"),
            Tile(
                "Basisblok",
                nv(when {
                    r.durabilityRows.isEmpty() -> "-"
                    late > 0 && early == 0 -> "20-30 min"
                    late == 0 -> "10-20 min"
                    else -> "per run"
                }),
                when {
                    r.durabilityRows.isEmpty() -> "geen bruikbare lange stabiele runs"
                    else -> "$late van ${r.durabilityRows.size} op minuut 20-30; de rest op minuut 10-20"
                },
                "duurzaamheid",
            ),
        )
        val shown = r.durabilityRows.take(6).reversed()
        charts["durSeries"] = shown.map { d ->
            mapOf("label" to PerfDates.day(d.date), "id" to d.id,
                "points" to d.run.blocks.zip(d.run.efRelativePct).map { (b, p) -> mapOf("x" to Math.round(b.startMinute), "y" to round1(p)) })
        }
        return DurabilitySection(
            tiles,
            if (at60.size >= 1) r.durabilitySummary + skippedText
            else "$NO_DATA: geen stabiele runs van minstens 75 minuten in de laatste $days dagen.$skippedText",
            r.durabilityRows.take(20).map { d ->
                val last = d.run.efRelativePct.lastOrNull()
                DurabilityTableRow(
                    d.id, PerfDates.day(d.date), d.name, Format.decimal(d.minutes, 0, unit = "min"),
                    when (d.run.baseline) {
                        DurabilityProfile.Baseline.LATE -> "20-30 min"
                        DurabilityProfile.Baseline.EARLY -> "10-20 min"
                        null -> "-"
                    },
                    d.run.efChangeAt60Pct?.let { Format.percent(100 + it, 0) } ?: PerformanceText.NO_MEASUREMENT,
                    lossTone(d.run.efChangeAt60Pct),
                    last?.let { Format.percent(it, 0) } ?: PerformanceText.NO_MEASUREMENT,
                )
            },
        )
    }

    // ------------------------------------------------------------ 9. long runs

    private fun longRuns(r: PerformanceReport, charts: MutableMap<String, Any?>): LongRunSection {
        val days = r.windows.longRunDays
        val recent = r.longRuns.filter { it.date.isAfter(r.today.minusDays(days.toLong())) }
        fun med(f: (LongRun.Thirds) -> Double) = Stats.median(recent.map { f(it.thirds) })
        val tiles = listOf(
            Tile("Tempo laatste derde", nv(med { it.speedChangePct }?.let { speedText(it) }), "mediaan over ${recent.size} lange runs ($days dagen)", "lange-run"),
            Tile("Hartslag laatste derde", nv(med { it.hrChangeBpm }?.let { Format.decimal(it, 0, signed = true, unit = "bpm") }), "tegenover het eerste derde", null),
            Tile("Efficiëntie laatste derde", nv(med { it.efChangePct }?.let { PerformanceText.pct(it) }), "EF tegenover het eerste derde; dichter bij 0 = beter", "ef",
                if (recent.isEmpty()) Tone.NONE else lossTone(med { it.efChangePct }, 5.0)),
        )
        val chrono = r.longRuns.take(20).sortedBy { it.date }
        charts["lrLabels"] = chrono.map { PerfDates.dayShort(it.date) }
        charts["lrDates"] = chrono.map { it.date.toString() }
        charts["lrIds"] = chrono.map { it.id }
        charts["lrNames"] = chrono.map { it.name }
        charts["lrTitles"] = chrono.map { PerfDates.day(it.date) + " · " + it.name + " · " + Format.decimal(it.minutes, 0, unit = "min") }
        charts["lrEf"] = chrono.map { round1(it.thirds.efChangePct) }
        charts["lrHr"] = chrono.map { round1(it.thirds.hrChangeBpm) }
        return LongRunSection(
            tiles,
            if (recent.isEmpty()) "$NO_DATA: geen lange runs in de laatste $days dagen." else r.longRunSummary,
            r.longRuns.take(20).map { l ->
                val t = l.thirds
                LongRunTableRow(
                    l.id, PerfDates.day(l.date), l.name, Format.decimal(l.minutes, 0, unit = "min"),
                    speedText(t.speedChangePct), PerformanceText.toneOf(t.speedChangePct, true, 2.0),
                    Format.decimal(t.hrChangeBpm, 0, signed = true, unit = "bpm"),
                    PerformanceText.pct(t.efChangePct), if (t.terrainDiffers) Tone.NONE else lossTone(t.efChangePct, 5.0),
                    t.cadenceChangeSpm?.let { Format.decimal(it, 0, signed = true, unit = "spm") } ?: PerformanceText.NO_MEASUREMENT,
                    Format.percent(t.slowerShare * 100, 0), !t.terrainDiffers,
                )
            },
        )
    }

    private fun speedText(speedChangePct: Double) = when {
        abs(speedChangePct) < 0.5 -> "even snel"
        speedChangePct > 0 -> "${Format.percent(speedChangePct, 1)} sneller"
        else -> "${Format.percent(-speedChangePct, 1)} trager"
    }

    // ------------------------------------------------------------ 10. intervals

    private fun avgSpeed(s: IntervalPerformance.Session): Double? {
        val sec = s.reps.sumOf { it.seconds }
        return if (sec > 0) s.reps.sumOf { it.distanceMeters } / sec else null
    }

    private fun intervals(r: PerformanceReport, charts: MutableMap<String, Any?>): IntervalSection {
        val repeated = r.signatureGroups.filterValues { it.size >= 3 }.entries.sortedByDescending { it.value.maxOf { v -> v.date } }
        val groups = repeated.map { (sig, list) ->
            val chrono = list.sortedBy { it.date }
            val first = avgSpeed(chrono.first().session)
            val last = avgSpeed(chrono.last().session)
            val change = if (first != null && last != null) (last - first) / first * 100 else null
            IntervalGroup(
                sig, list.size, PerfDates.day(chrono.first().date), PerfDates.day(chrono.last().date),
                "eerste keer ${PerformanceText.pace(first)}, laatste keer ${PerformanceText.pace(last)}" + (change?.let { " (" + speedText(it) + ")" } ?: ""),
                PerformanceText.toneOf(change, true, 1.0),
            )
        }
        charts["intervalGroups"] = repeated.take(6).map { (sig, list) ->
            mapOf("label" to sig, "points" to list.sortedBy { it.date }.mapNotNull { row ->
                avgSpeed(row.session)?.let { mapOf("x" to row.date.toString(), "y" to Math.round(1000 / it), "t" to PerfDates.day(row.date) + " · " + row.name, "id" to row.id) }
            })
        }
        val rows = r.intervals.map { i ->
            val s = i.session
            val speeds = s.reps.map { it.speed }
            val lo = speeds.minOrNull() ?: 0.0
            val hi = speeds.maxOrNull() ?: 0.0
            IntervalTableRow(
                i.id, PerfDates.day(i.date), i.name, s.signature ?: "gemengd", s.type.label, s.reps.size, PerformanceText.pace(avgSpeed(s)),
                s.reps.map { rep -> RepBar(if (hi - lo < 1e-9) 100 else (35 + 65 * (rep.speed - lo) / (hi - lo)).toInt(), "rep ${rep.number}: ${Format.pace(rep.speed)}") },
                s.paceFadePct?.let { if (abs(it) < 0.5) "gelijk" else if (it > 0) "${Format.percent(it, 1)} trager" else "${Format.percent(-it, 1)} sneller" } ?: PerformanceText.NO_MEASUREMENT,
                when (val fade = s.paceFadePct) {
                    null -> Tone.NONE
                    else -> when {
                        fade > s.profile.paceFadeBadPct -> Tone.BAD
                        fade > s.profile.paceFadeAttentionPct -> Tone.UNCERTAIN
                        else -> Tone.GOOD
                    }
                },
                s.repPaceCvPct?.let { Format.percent(it, 1) } ?: PerformanceText.NO_MEASUREMENT,
                s.hrTrendBpm?.let { Format.decimal(it, 0, signed = true, unit = "bpm") } ?: PerformanceText.NO_MEASUREMENT,
            )
        }
        return IntervalSection(groups, rows)
    }

    // ------------------------------------------------------------ 11. HRR, 12. power

    private fun hrr(r: PerformanceReport): Pair<List<Tile>, String> {
        if (r.hrr.isEmpty()) return emptyList<Tile>() to "Niet beschikbaar: je hartslag wordt te weinig vaak opgeslagen (minder dan om de 5 seconden) om het herstel na 60 seconden te meten."
        val cold = r.hrr.sumOf { it.coldN }
        val tiles = r.hrr.map {
            Tile("Rust: ${it.protocol.text}", nv(if (it.enough) Format.decimal(it.medianHrr60, 0, unit = "bpm") else "-"),
                (if (it.enough) "mediane daling na 60 s, ${it.n} metingen" else "${it.n} metingen, minimum 10") +
                    if (it.coldN > 0) " (${it.coldN} bij kou)" else "", "hrr",
                if (it.enough) Tone.NEUTRAL else Tone.NONE)
        }
        return tiles to "Laatste ${r.windows.hrrDays} dagen, ${r.hrrN} bruikbare metingen na een rep; de hartslag is gemiddeld over de laatste 30 s van de rep." +
            if (cold > 0) " $cold metingen waren bij kou (<5 °C, horlogetemperatuur); kou kan je hartslag en herstel drukken." else ""
    }

    private fun power(r: PerformanceReport): Pair<List<Tile>, String> {
        val p = r.power
        val note = "${p.withPower} van ${p.eligible} stabiele runs (laatste ${2 * r.windows.powerDays} dagen) hebben vermogen gemeten door je apparaat."
        if (!p.available) return emptyList<Tile>() to "Niet beschikbaar: $note Er zijn minstens 70 % runs met gemeten vermogen nodig."
        return listOf(
            Tile("Watt per hartslag", "${PerformanceText.f(p.windowA.medianWattsPerBpm, 2)} → ${PerformanceText.f(p.windowB.medianWattsPerBpm, 2)}",
                "${PerformanceText.statusText(p.wattsPerBpmStatus)} (${PerformanceText.pct(p.wattsPerBpmChangePct)}); ${p.windowB.n} runs recent, ${p.windowA.n} ervoor", "vermogen", PerformanceText.statusTone(p.wattsPerBpmStatus)),
            Tile("Snelheid per watt", "${PerformanceText.f(p.windowA.medianSpeedPerWatt?.times(1000), 2)} → ${PerformanceText.f(p.windowB.medianSpeedPerWatt?.times(1000), 2)}",
                "mm/s per watt; ${PerformanceText.statusText(p.speedPerWattStatus)} (${PerformanceText.pct(p.speedPerWattChangePct)})", "vermogen", PerformanceText.statusTone(p.speedPerWattStatus)),
        ) to "$note Laatste ${r.windows.powerDays} dagen tegenover de ${r.windows.powerDays} dagen daarvoor."
    }

    // ------------------------------------------------------------ 13. coverage

    private fun coverage(r: PerformanceReport): CoverageSection {
        val total = r.runCount.coerceAtLeast(1).toDouble()
        val steps = listOf(
            FunnelStep("Al je runs", r.runCount, 100.0, null, "zonder handmatig ingevoerde en gemarkeerde runs"),
            FunnelStep("Met detailmetingen (stroomdata)", r.runsWithStream, r.runsWithStream / total * 100, "stroomdata", "nodig voor alles behalve regelmaat"),
            FunnelStep("Met bruikbare hartslag", r.runsWithHr, r.runsWithHr / total * 100, "hartslagdekking", "nodig voor zones, drift en efficiëntie"),
            FunnelStep("Stabiele runs", r.steadyCount, r.steadyCount / total * 100, "stabiele-run", "basis voor efficiëntie, drift en duurzaamheid"),
        )
        val failed = r.failureCounts.values.sum().coerceAtLeast(1).toDouble()
        val reasons = r.failureCounts.entries.sortedByDescending { it.value }.map { (k, v) ->
            FunnelStep(reasonText(k), v, v / failed * 100, null, "")
        }
        return CoverageSection(steps, reasons, r.zoneNote, r.maxHr?.let { "$it bpm" } ?: PerformanceText.NO_MEASUREMENT, r.algorithmVersion)
    }

    private fun reasonText(k: String) = when (k) {
        SteadyFailure.NO_STREAM.text -> "Geen detailmetingen (stroomdata)"
        SteadyFailure.NO_HR.text -> "Geen hartslag in de detailmetingen"
        else -> k.replaceFirstChar { it.uppercase() }
    }

    /** Neutral while the EF loss stays within [limit] %, amber beyond it. No green/red: a loss is not a diagnosis. */
    private fun lossTone(changePct: Double?, limit: Double = EfVerdict.THRESHOLD_PCT) = when {
        changePct == null -> Tone.NONE
        changePct < -limit -> Tone.UNCERTAIN
        else -> Tone.NEUTRAL
    }

    private const val DECOUPLING_RULE = 5.0
    private const val MIN_DURABILITY_RUNS = 5

    private fun round1(v: Double) = Math.round(v * 10) / 10.0
    private fun round2(v: Double) = Math.round(v * 100) / 100.0
}
