package com.running.analysis

import com.running.evidence.EffectDirection
import com.running.evidence.Evidence
import com.running.patterns.Comparability
import com.running.patterns.PatternFinding
import com.running.patterns.PatternKey
import com.running.patterns.PatternReport
import com.running.patterns.PatternUnit
import com.running.strava.analysis.Format
import java.util.Locale

/** One detected pattern as the page shows it. The numbers stay in [PatternFinding]; only the wording is built here. */
data class PatternCard(
    val key: String,
    val title: String,
    val evidence: String,
    val tone: Tone,
    val conclusion: String,
    val detail: String,
    val periods: String,
    /** Why the two periods are comparable; null when there was no comparison at all. */
    val comparability: String?,
    val caveat: String?,
    val link: String,
    val linkText: String,
    val triggered: Boolean,
)

/** A steady run for the efficiency chart: metres per heartbeat, coloured by period. */
data class PatternChartPoint(val x: String, val y: Double, val id: Long, val t: String, val recent: Boolean)

data class PatternPage(
    val headline: String,
    val sub: String,
    val cards: List<PatternCard>,
    val strong: Int,
    val indications: Int,
    /** A measured change under the practical threshold: not "no difference", not a detected pattern either. */
    val belowThreshold: Int,
    val neutral: Int,
    val notJudged: Int,
    val chart: List<PatternChartPoint>,
)

object PatternText {
    const val INTRO =
        "Welke veranderingen zitten er echt in je training? De app zoekt zes patronen in je historiek en bewaakt daarbij " +
            "eerst de vergelijkbaarheid: alleen trainingen met ongeveer dezelfde hartslag of hetzelfde tempo, afstand, " +
            "terrein en temperatuur tellen mee. Onderaan staan alle begrippen in gewone taal."
}

/** Plain-language explanations for the terms on the pattern page. */
object PatternGlossary {
    private val list = listOf(
        Term(
            "patroon", "Patroon",
            "Een verandering die over meerdere vergelijkbare trainingen terugkomt, niet één goede of slechte dag. " +
                "De app zoekt naar sneller lopen bij dezelfde hartslag, een lagere hartslag bij hetzelfde tempo, sneller herstel na " +
                "intervallen, betere lange runs, volume zonder vooruitgang en betere prestaties na rust.",
            page = "/patterns",
        ),
        Term(
            "vergelijkbaar", "Vergelijkbaar",
            "Twee periodes mogen alleen vergeleken worden als de trainingen op elkaar lijken: dezelfde hartslag of hetzelfde tempo, " +
                "ongeveer dezelfde afstand, hetzelfde soort terrein en hooguit 5 graden temperatuurverschil. Anders zou de app een " +
                "verschil in omstandigheden als een verandering in conditie kunnen zien. Als dat niet klopt, zegt de pagina waarom er " +
                "geen oordeel is.",
            page = "/patterns",
        ),
        Term(
            "bewijs", "Sterk bewijs, indicatie, klein verschil, geen verschil",
            "Sterk bewijs: het verschil is groter dan de drempel, groter dan de normale schommeling tussen je trainingen én statistisch " +
                "aangetoond met genoeg trainingen aan beide kanten. Indicatie: er lijkt een verschil, maar er is nog te weinig data of te " +
                "veel schommeling. Klein verschil: de toets laat een verschil zien, maar het blijft onder de drempel van dat patroon " +
                "(3 % voor efficiëntie, 2 bpm voor hartslag bij hetzelfde tempo, 1 bpm voor hartslagherstel, 2 procentpunt voor de lange " +
                "duurloop); dat is meetbaar, maar geen verandering die ertoe doet. Geen verschil aangetoond: de data ondersteunen geen " +
                "betekenisvolle verandering; dat is geen bewijs dat er niets veranderde. Onvoldoende data: er zijn te weinig vergelijkbare " +
                "trainingen.",
            page = "/patterns",
        ),
        Term(
            "efficientie", "Efficiëntie (EF)",
            "Hoeveel meter je aflegt per hartslag tijdens het stabiele deel van een rustige run. Loop je even snel met een lagere " +
                "hartslag, of sneller met dezelfde hartslag, dan stijgt je efficiëntie. De pagina toont haar als meter per hartslag.",
            page = "/patterns",
        ),
        Term(
            "hrr", "Hartslagherstel (HRR)",
            "Hoeveel je hartslag in de eerste minuut na een interval zakt. Een grotere daling wijst op een sneller herstel. " +
                "Het is een benadering uit inspanningstests; de app vergelijkt alleen trainingen met dezelfde opbouw en hetzelfde " +
                "herstelprotocol (staan, wandelen of joggen).",
            page = "/patterns",
        ),
        Term(
            "correctie", "Correctie voor meerdere patronen (Holm)",
            "De app toetst zes patronen tegelijk. Hoe meer kansen je test, hoe groter de kans dat één daarvan toevallig 'significant' " +
                "lijkt. Daarom corrigeert de app de p-waarden voor het aantal testen (Holm). Een patroon dat die correctie niet doorstaat, " +
                "blijft als indicatie staan en wordt nooit sterk bewijs.",
            page = "/patterns",
        ),
    )
    val all: List<Term> = list
    val terms: Map<String, Term> = list.associateBy { it.key }
}

/** Builds the pattern page: conclusion first, then the six cards, then the method. */
object PatternPageBuilder {
    private val ROOT = Locale.ROOT

    fun build(r: PatternReport): PatternPage {
        val cards = r.findings.map { card(it) }
        val strong = r.findings.count { it.detected && it.evidence == Evidence.STRONG }
        val indications = r.findings.count { it.detected && it.evidence == Evidence.INDICATION }
        val small = r.findings.count { it.evidence == Evidence.BELOW_THRESHOLD }
        val neutral = r.findings.count { it.evidence == Evidence.NO_DIFFERENCE }
        val notJudged = r.findings.count { it.evidence == Evidence.INSUFFICIENT }
        val headline = when {
            strong == 1 -> "De app vond één duidelijke verandering in je training."
            strong > 1 -> "De app vond $strong duidelijke veranderingen in je training."
            indications == 1 -> "De app ziet één indicatie van een verandering, nog geen sterk bewijs."
            indications > 1 -> "De app ziet $indications indicaties van een verandering, nog geen sterk bewijs."
            // A measured change under the threshold must not read as "nothing changed".
            small > 0 -> "De app zag alleen verschillen die kleiner zijn dan de drempel die ertoe doet."
            neutral > 0 -> if (notJudged > 0) {
                "Geen betekenisvolle verandering aangetoond waar de app genoeg vergelijkbare trainingen had; " +
                    "voor de andere patronen was er te weinig bruikbare data."
            } else {
                "Geen betekenisvolle verandering aangetoond in de laatste ${r.windowDays} dagen."
            }
            else -> "Nog te weinig vergelijkbare trainingen om patronen te beoordelen."
        }
        val sub = "De app vergelijkt de laatste ${r.windowDays} dagen met de ${r.windowDays} dagen ervoor. " +
            "Eerst controleert ze of de trainingen vergelijkbaar zijn; pas dan volgt een oordeel. " +
            "De zes patronen worden samen gecorrigeerd, zodat toeval minder snel als patroon doorgaat."
        return PatternPage(
            headline = headline,
            sub = sub,
            cards = cards,
            strong = strong,
            indications = indications,
            belowThreshold = small,
            neutral = neutral,
            notJudged = notJudged,
            chart = r.points.map { PatternChartPoint(it.date.toString(), it.efMetres, it.activityId, PerfDates.day(it.date), it.inRecent) },
        )
    }

    private fun card(f: PatternFinding): PatternCard = PatternCard(
        key = f.key.name.lowercase(),
        title = f.key.title,
        evidence = evidenceText(f),
        tone = tone(f),
        conclusion = conclusion(f),
        detail = detail(f),
        periods = periods(f),
        comparability = if (f.hasVerdict) comparability(f) else null,
        caveat = caveat(f),
        link = link(f.key),
        linkText = linkText(f.key),
        triggered = f.detected,
    )

    private fun evidenceText(f: PatternFinding): String = when {
        f.evidence == Evidence.INSUFFICIENT || f.comparability == Comparability.NOT_COMPARABLE -> "Geen oordeel"
        else -> f.evidence.label
    }

    private fun tone(f: PatternFinding): Tone {
        if (f.evidence == Evidence.INSUFFICIENT || f.comparability == Comparability.NOT_COMPARABLE) return Tone.NONE
        if (f.evidence == Evidence.INDICATION) return Tone.UNCERTAIN
        // Neither "no difference shown" nor a difference under the threshold is good or bad news.
        if (!f.evidence.relevant) return Tone.NEUTRAL
        val favourable = when (f.key) {
            PatternKey.EFFICIENCY, PatternKey.AFTER_REST, PatternKey.INTERVAL_RECOVERY, PatternKey.LONG_RUN -> f.direction == EffectDirection.HIGHER
            PatternKey.HR_AT_SPEED -> f.direction == EffectDirection.LOWER
            // A detected volume-without-gain pattern is a warning, never a positive.
            PatternKey.VOLUME_WITHOUT_GAIN -> false
        }
        return if (favourable) Tone.GOOD else Tone.BAD
    }

    private fun conclusion(f: PatternFinding): String {
        if (f.comparability == Comparability.NOT_COMPARABLE || f.evidence == Evidence.INSUFFICIENT) {
            return "Geen oordeel: " + (f.reason ?: "te weinig of niet-vergelijkbare data") + "."
        }
        if (f.evidence == Evidence.NO_DIFFERENCE) {
            val volume = f.changePct
            return when (f.key) {
                PatternKey.VOLUME_WITHOUT_GAIN -> when {
                    volume == null -> "Geen ongunstig volume-patroon gevonden."
                    volume <= -10.0 -> "Je volume daalde met ${zero(volume)} %; dit patroon kijkt alleen naar een stijging zonder vooruitgang."
                    volume >= 10.0 -> "Je volume steeg, maar er is geen ongunstig effect op je efficiëntie aangetoond."
                    else -> "Je volume bleef ongeveer gelijk, dus dit patroon is niet van toepassing."
                }
                else -> "Geen betekenisvolle verandering aangetoond tussen de twee periodes."
            }
        }
        val sentence = when (f.key) {
            PatternKey.EFFICIENCY -> when (f.direction) {
                EffectDirection.HIGHER -> "je liep ${one(f.changePct)} % sneller bij ongeveer dezelfde hartslag."
                EffectDirection.LOWER -> "je liep ${one(f.changePct)} % trager bij ongeveer dezelfde hartslag."
                else -> "je tempo bij dezelfde hartslag veranderde niet duidelijk."
            }
            PatternKey.HR_AT_SPEED -> when (f.direction) {
                EffectDirection.HIGHER -> "je hartslag lag ${one(f.changeAbs)} bpm hoger bij ongeveer hetzelfde tempo."
                EffectDirection.LOWER -> "je hartslag lag ${one(f.changeAbs)} bpm lager bij ongeveer hetzelfde tempo."
                else -> "je hartslag bij hetzelfde tempo veranderde niet duidelijk."
            }
            PatternKey.INTERVAL_RECOVERY -> when (f.direction) {
                EffectDirection.HIGHER -> "je hartslag zakte ${one(f.changeAbs)} bpm meer in de minuut na een interval."
                EffectDirection.LOWER -> "je hartslag zakte ${one(f.changeAbs)} bpm minder in de minuut na een interval."
                else -> "je herstel na een interval veranderde niet duidelijk."
            }
            PatternKey.LONG_RUN -> when (f.direction) {
                EffectDirection.HIGHER -> "je efficiëntie in de laatste derde van lange runs lag ${one(f.changeAbs)} procentpunt hoger dan ervoor."
                EffectDirection.LOWER -> "je efficiëntie in de laatste derde van lange runs lag ${one(f.changeAbs)} procentpunt lager dan ervoor."
                else -> "je duurvermogen in lange runs veranderde niet duidelijk."
            }
            PatternKey.VOLUME_WITHOUT_GAIN -> when (f.direction) {
                EffectDirection.LOWER ->
                    "je volume steeg met ${zero(f.changePct)} %, maar je efficiëntie op vergelijkbare rustige runs daalde met ${one(f.performanceChangePct)} %."
                else ->
                    "je volume steeg met ${zero(f.changePct)} %, maar je efficiëntie op vergelijkbare rustige runs verbeterde niet aantoonbaar."
            }
            PatternKey.AFTER_REST -> when (f.direction) {
                EffectDirection.HIGHER -> "na minstens twee rustdagen liep je ${one(f.changePct)} % sneller bij dezelfde hartslag dan na een trainingsdag."
                EffectDirection.LOWER -> "na minstens twee rustdagen liep je ${one(f.changePct)} % trager bij dezelfde hartslag dan na een trainingsdag."
                else -> "rust vooraf maakte je tempo bij dezelfde hartslag niet duidelijk anders."
            }
        }
        val threshold = when (f.unit) {
            PatternUnit.PERCENT, PatternUnit.KM_PER_WEEK -> f.meaningfulPct?.let { "${one(it)} %" }
            PatternUnit.BPM -> f.meaningful?.let { "${one(it)} bpm" }
            PatternUnit.PERCENT_POINT -> f.meaningful?.let { "${one(it)} procentpunt" }
        }
        return when (f.evidence) {
            // A measured change under the threshold must not read as a verdict on the runner's form.
            Evidence.BELOW_THRESHOLD -> "Klein verschil: $sentence Dat blijft onder de drempel van " +
                (threshold ?: "wat de app als betekenisvol beschouwt") +
                ", dus de app noemt het geen verbetering of achteruitgang; een betekenisvol verschil is met deze data ook niet uit te sluiten."
            Evidence.INDICATION -> "Indicatie: $sentence"
            else -> sentence.replaceFirstChar { it.uppercase() }
        }
    }

    private fun detail(f: PatternFinding): String = when (f.key) {
        PatternKey.EFFICIENCY ->
            pairEf(f) + "${f.nA} tegenover ${f.nB} " + (if (f.hasVerdict) "vergelijkbare rustige runs." else "rustige runs.")
        PatternKey.HR_AT_SPEED ->
            pairBpm(f) + "${f.nA} tegenover ${f.nB} runs" + (if (f.hasVerdict) " bij ongeveer hetzelfde tempo." else ".")
        PatternKey.INTERVAL_RECOVERY ->
            pairBpm(f, " (hoger is sneller herstel)") +
                "${f.nA} tegenover ${f.nB} intervaltrainingen" +
                (if (f.comparability == Comparability.COMPARABLE) " met dezelfde opbouw." else ".")
        PatternKey.LONG_RUN ->
            (if (f.meanA != null && f.meanB != null) {
                "Efficiëntie in de laatste derde: ${signedPct(f.meanA)} → ${signedPct(f.meanB)}. "
            } else "") + "${f.nA} tegenover ${f.nB} lange runs."
        PatternKey.VOLUME_WITHOUT_GAIN ->
            "Volume: ${km(f.volumeA)} → ${km(f.volumeB)} per week. Efficiëntie op rustige runs: " +
                (f.performanceChangePct?.let { signedPct(it) } ?: "te weinig vergelijkbare runs") + "."
        PatternKey.AFTER_REST ->
            pairPace(f) + "${f.nA} runs na een trainingsdag tegenover ${f.nB} na minstens twee rustdagen."
    }

    /** The two averages as one sentence, or nothing when there is no comparison (then only the sample sizes show). */
    private fun pairPace(f: PatternFinding): String {
        val a = f.meanA ?: return ""
        val b = f.meanB ?: return ""
        return "Gemiddeld tempo: ${Format.pace(a)} → ${Format.pace(b)}. "
    }

    private fun pairBpm(f: PatternFinding, note: String = ""): String {
        val a = f.meanA ?: return ""
        val b = f.meanB ?: return ""
        return "Gemiddelde hartslag: ${bpm(a)} → ${bpm(b)}$note. "
    }

    /** Efficiency in metres per heartbeat, the same unit as the performance page. */
    private fun pairEf(f: PatternFinding): String {
        val a = f.meanA ?: return ""
        val b = f.meanB ?: return ""
        return "Efficiëntie: ${two(a)} → ${two(b)} m per hartslag. "
    }

    private fun two(v: Double): String = "%.2f".format(NL, v)

    private fun periods(f: PatternFinding): String =
        if (f.key == PatternKey.AFTER_REST) "Laatste ${f.windowB.days} dagen."
        else "Ervoor: ${PerfDates.range(f.windowA.from, f.windowA.to)} · Recent: ${PerfDates.range(f.windowB.from, f.windowB.to)}."

    private fun comparability(f: PatternFinding): String = when (f.comparability) {
        Comparability.COMPARABLE ->
            if (f.comparableOn.isEmpty()) "Vergelijkbaar."
            else "Vergelijkbaar op " + ordered(f.comparableOn).joinToString(", ") + "."
        Comparability.LIMITED -> "Beperkt vergelijkbaar: " + (f.reason ?: "niet alle kenmerken zijn gelijk") + "."
        Comparability.NOT_COMPARABLE -> "Niet vergeleken: " + (f.reason ?: "de periodes zijn niet vergelijkbaar") + "."
        Comparability.INSUFFICIENT -> "Geen oordeel: " + (f.reason ?: "te weinig data") + "."
    }

    /** A fixed order so the sentence reads the same on every card. */
    private val CHECK_ORDER = listOf(
        "hartslag", "tempo", "afstand", "terrein", "temperatuur",
        "dezelfde intervalopbouw", "hetzelfde herstelprotocol", "even lange periodes", "dezelfde rustige runs",
    )

    private fun ordered(checks: List<String>): List<String> =
        checks.sortedBy { CHECK_ORDER.indexOf(it).let { i -> if (i < 0) CHECK_ORDER.size else i } }

    private fun caveat(f: PatternFinding): String? {
        // Without a comparison there is nothing to qualify: the card already says why it has no verdict.
        if (!f.hasVerdict) return null
        val base = when (f.key) {
            PatternKey.INTERVAL_RECOVERY -> "Hartslagherstel is een benadering uit inspanningstests, geen meting van je conditie."
            PatternKey.VOLUME_WITHOUT_GAIN -> "Meer volume is niet automatisch beter of slechter; de app kijkt alleen of de efficiëntie meeging."
            PatternKey.AFTER_REST -> "Rust is alleen afgeleid uit het ontbreken van een opgeslagen run; een niet-gesynchroniseerde training ziet de app niet."
            PatternKey.LONG_RUN -> "De laatste derde van een lange run is geen wedstrijdprestatie."
            else -> "Verband, geen oorzaak. Slaap, temperatuur, terrein en vermoeidheid spelen mee."
        }
        return (listOf(base) + f.caveats).joinToString(" ")
    }

    private fun link(key: PatternKey): String = when (key) {
        PatternKey.INTERVAL_RECOVERY -> "/performance#intervals"
        PatternKey.VOLUME_WITHOUT_GAIN -> "/load"
        else -> "/performance"
    }

    private fun linkText(key: PatternKey): String = when (key) {
        PatternKey.INTERVAL_RECOVERY -> "Meer over intervallen en herstel"
        PatternKey.VOLUME_WITHOUT_GAIN -> "Meer over je belasting"
        else -> "Meer over je prestaties"
    }

    // Dutch notation: a comma for decimals, and an average heart rate never carries a "+" (it is not a change).
    private val NL: Locale = Locale.forLanguageTag("nl-BE")
    private fun one(v: Double?): String = if (v == null) PerformanceText.NO_MEASUREMENT else "%.1f".format(NL, kotlin.math.abs(v))
    private fun zero(v: Double?): String = if (v == null) PerformanceText.NO_MEASUREMENT else "%.0f".format(NL, kotlin.math.abs(v))
    private fun bpm(v: Double?): String = if (v == null) PerformanceText.NO_MEASUREMENT else "%.0f bpm".format(NL, v)
    private fun km(v: Double?): String = if (v == null) PerformanceText.NO_MEASUREMENT else "%.1f km".format(NL, v)
    private fun signedPct(v: Double?): String = if (v == null) PerformanceText.NO_MEASUREMENT else "%+.1f %%".format(NL, v)
}
