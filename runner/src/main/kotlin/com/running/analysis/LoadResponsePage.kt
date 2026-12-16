package com.running.analysis

import com.running.evidence.Conclusions
import com.running.evidence.Evidence
import com.running.evidence.EvidenceStats
import com.running.evidence.EvidenceText
import com.running.load.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class ResponseRow(val cells: List<String>, val css: String = "")
data class ResponseTable(val head: List<String>, val rows: List<ResponseRow>)

data class ResponseSection(
    val lead: String,
    val note: String? = null,
    val table: ResponseTable? = null,
    val lines: List<String> = emptyList(),
)

data class ResponsePage(
    val findings: List<String>,
    val headline: String,
    val reaction: ResponseSection,
    val recoveryTime: ResponseSection,
    val rest: ResponseSection,
    val deload: ResponseSection,
    val longRuns: ResponseSection,
    val fatigue: ResponseSection,
    val frequency: ResponseSection,
    val effect: ResponseSection,
    val detraining: ResponseSection,
    val periodLine: String,
    val charts: Map<String, Any?>,
)

object LoadResponsePageBuilder {
    private const val MIN_PLOT_N = 3

    // Dutch notation (comma, not dot) and never a dash for a value that was not measured (improvement plan 3.6).
    private val NL: Locale = Locale.forLanguageTag("nl-BE")
    private fun f(v: Double?, d: Int = 1) = if (v == null) PerformanceText.NO_MEASUREMENT else "%.${d}f".format(NL, v)
    private fun s(v: Double?, d: Int = 1) = if (v == null) PerformanceText.NO_MEASUREMENT else "%+.${d}f".format(NL, v)

    private val ordinal = mapOf(1 to "eerste", 2 to "tweede", 3 to "derde", 4 to "vierde", 5 to "vijfde")
    private fun morning(k: Int) = "${ordinal[k] ?: "${k}e"} ochtend"

    private fun direction(z: Double, lowerWord: String = "lager", higherWord: String = "hoger") = if (z < 0) lowerWord else higherWord

    /** Compact class label for a table cell; "no difference" stays silent and is explained in the section note. */
    private fun classLabel(e: Evidence) = when (e) {
        Evidence.STRONG -> " · sterk bewijs"
        Evidence.INDICATION -> " · indicatie"
        Evidence.BELOW_THRESHOLD -> " · klein verschil, onder de drempel"
        Evidence.INSUFFICIENT -> " · onvoldoende data"
        Evidence.NO_DIFFERENCE -> ""
    }

    private const val NO_LABEL_NOTE =
        " Staat er geen label bij een getal, dan is er geen betekenisvolle verandering aangetoond; dat is niet hetzelfde als bewijs dat er niets veranderde. " +
            "'Klein verschil, onder de drempel' betekent: er is wel een verschil meetbaar, maar het blijft onder de drempel die de app als betekenisvol " +
            "beschouwt (0,5 SD voor de ochtendwaarden, 3 % voor de efficiëntie). Dat is geen verbetering en geen achteruitgang."

    /** "−4.5 ms (z −1.35)" with the evidence class. */
    private fun cell(st: MorningStat, unit: String) = when {
        st.evidence == Evidence.INSUFFICIENT && st.n == 0 -> "geen data"
        st.evidence == Evidence.INSUFFICIENT -> "n = ${st.n}: onvoldoende data"
        else -> "${s(st.medianDiff)} $unit (${s(st.medianZ, 2)} SD) · n = ${st.n}${classLabel(st.evidence)}"
    }

    fun build(r: LoadResponse): ResponsePage {
        val findings = findings(r)
        val headline = if (findings.isEmpty()) "Geen bevinding die de correctie doorstaat" else "De sterkste bevindingen uit je geschiedenis"
        val period = listOfNotNull(
            r.firstGarminDay?.let { "Garmin-herstelwaarden zijn er vanaf ${PerfDates.day(it)}; reacties daarvoor kunnen niet berekend worden." }
                ?: "Er zijn nog geen Garmin-herstelwaarden, dus geen reacties te berekenen.",
            LoadText.dataQuality(r.dataCoverage),
        ).joinToString(" ")
        return ResponsePage(
            findings, headline, reaction(r), recoveryTime(r), rest(r), deload(r), longRuns(r), fatigue(r), frequency(r), effect(r), detraining(r), period, charts(r),
        )
    }

    // ------------------------------------------------------------------ findings

    private data class Finding(val pValue: Double?, val strength: Double, val strong: Boolean, val text: String)

    /**
     * The headline findings. Every response cell the page shows is one family; Holm's correction over that whole
     * family decides which ones may be called strong evidence. A raw p < 0.05 is not enough: with tens of cells
     * something looks significant by chance alone. Only findings that are also strong by effect size and margin
     * survive. Effect size and n are in the sentence, so the reader can judge the size.
     *
     * The block effect and the adaptation lag were already corrected inside their own section (Holm over the three
     * training types, permutation p for the lag), so they do not enter this family a second time.
     */
    private fun findings(r: LoadResponse): List<String> {
        val family = mutableListOf<Finding>()
        for (c in r.classes) for (m in c.metrics) for (st in m.mornings) {
            val z = st.medianZ ?: continue
            if (st.n < MIN_PLOT_N) continue
            family += Finding(st.pValue, abs(z) * sqrt(st.n.toDouble()), st.evidence == Evidence.STRONG,
                "Sterk bewijs: na ${c.cls.label.lowercase()}-trainingen lag je ${m.metric.label} de ${morning(st.morning)} gemiddeld " +
                    "${f(abs(st.medianDiff ?: 0.0))} ${m.metric.unit} ${direction(z)} dan je norm " +
                    "(n = ${st.n}, effect ${s(st.effectD, 2)} SD, marge ${s(st.lowZ)} tot ${s(st.highZ)} SD). Verband, geen oorzaak.")
        }
        for (g in r.rest) for (c in g.changes) {
            val ch = c.medianChange ?: continue
            if (g.kind == DayKind.EASY) continue
            family += Finding(c.pValue, abs(ch) * 0.5 + 1, c.evidence == Evidence.STRONG,
                "Sterk bewijs: na een dag in de categorie '${g.kind.label.lowercase()}' veranderde je ${c.metric.label} gemiddeld " +
                    "${s(ch)} ${c.metric.unit} tot de volgende ochtend (n = ${c.n}). Verband, geen oorzaak.")
        }
        for (g in r.longRuns) for (m in g.metrics) {
            val st = m.mornings.firstOrNull() ?: continue
            val z = st.medianZ ?: continue
            if (st.n < MIN_PLOT_N) continue
            family += Finding(st.pValue, abs(z) * sqrt(st.n.toDouble()), st.evidence == Evidence.STRONG,
                "Sterk bewijs: na lange duurlopen van ${g.label} lag je ${m.metric.label} de ${morning(st.morning)} gemiddeld " +
                    "${direction(z)} dan je norm (n = ${st.n}, effect ${s(st.effectD, 2)} SD). Verband, geen oorzaak.")
        }
        for (g in r.fatigue.byLoad + r.fatigue.byReadiness) {
            val med = g.median ?: continue
            family += Finding(g.pValue, abs(med), g.evidence == Evidence.STRONG,
                "Sterk bewijs: stabiele runs bij '${g.label.lowercase()}' waren gemiddeld ${f(abs(med))} % " +
                    "${if (med < 0) "minder" else "meer"} efficiënt dan je eigen niveau (n = ${g.n}, effect ${f(abs(g.effectG ?: 0.0), 2)}). Verband, geen oorzaak.")
        }
        val adjusted = EvidenceStats.holm(family.map { it.pValue })
        val corrected = family.indices
            .filter { adjusted[it] != null && adjusted[it]!! < Conclusions.ALPHA && family[it].strong }
            .map { Finding(adjusted[it], family[it].strength, true, family[it].text) }
        val own = mutableListOf<Finding>()
        for (e in r.blocks.effects) {
            val rho = e.rho ?: continue
            val pAdj = e.pAdjusted ?: continue
            if (e.evidence != Evidence.STRONG || e.confounded) continue
            own += Finding(pAdj, abs(rho) * sqrt(e.n.toDouble()), true,
                "Sterk bewijs: blokken van 4 weken met een groter aandeel ${e.cls.label.lowercase()} werden vaker gevolgd door een " +
                    "${if (rho > 0) "betere" else "mindere"} efficiëntie in het blok erna (partiële rangcorrelatie ${f(rho, 2)}, n = ${e.n} blokken). Verband, geen oorzaak.")
        }
        val lag = r.lag
        lag.bestCorrelation?.let { rho ->
            if (lag.found) own += Finding(lag.pValue, abs(rho) * sqrt(lag.weeksUsed.toDouble()), true,
                "Sterk bewijs: een verandering in je belasting ging samen met een verandering in je efficiëntie ${lag.bestLag} weken later " +
                    "(correlatie ${f(rho, 2)}, ${lag.weeksUsed} weken). Verband, geen oorzaak.")
        }
        return (corrected + own)
            .sortedWith(compareBy({ it.pValue ?: 1.0 }, { -it.strength }))
            .take(3)
            .map { it.text }
    }

    // ------------------------------------------------------------------ #5

    private fun reaction(r: LoadResponse): ResponseSection {
        val head = listOf("Soort training", "Losstaande trainingen") + ResponseMetric.entries.map { it.label + " (" + it.unit + ")" }
        val rows = r.classes.map { c ->
            ResponseRow(
                listOf(c.cls.label, "${c.isolated} van ${c.sessions}${if (c.enough) "" else " (te weinig)"}") +
                    c.metrics.map { m -> m.mornings.joinToString(" | ") { st -> if (st.n == 0) "-" else "${s(st.medianDiff)} (n ${st.n})${classLabel(st.evidence)}" } },
            )
        }
        return ResponseSection(
            "Hoe liggen je HRV, rusthartslag, slaap en Body Battery in de ochtenden ná een training, vergeleken met je eigen norm van de ${r.windows.normDays} dagen voor die training? " +
                "Gebruikt worden alleen losstaande trainingen en de ${r.windows.followUpMornings} ochtenden erna. Dag, rustdag en eigen norm worden altijd gelijk behandeld.",
            "Een verschil telt alleen als een Welch t-test (met de juiste vrijheidsgraden) significant is én de onzekerheidsmarge 0 niet bevat. " +
                "Daarvoor zijn minstens ${LoadConfig.DEFAULT.minIsolated} losstaande trainingen nodig; met minder zegt de app 'onvoldoende data'. Het verschil is in de eenheid van de waarde, tussen haakjes het aantal trainingen met een meting. " +
                "Per soort training staan de ochtenden 1, 2, 3 achter elkaar.$NO_LABEL_NOTE ${LoadText.ASSOCIATION}",
            ResponseTable(head, rows),
        )
    }

    private fun recoveryTime(r: LoadResponse): ResponseSection {
        val rows = r.recoveryTimes.map { c ->
            val t = c.time
            val text = when (t) {
                is RecoveryTime.Insufficient -> "onvoldoende data (${t.n} losstaande trainingen met beide metingen, minstens ${t.needed} nodig voor een equivalentietoets)"
                RecoveryTime.NoDeviation -> "aangetoond binnen je norm: al de eerste ochtend"
                is RecoveryTime.Mornings -> "aangetoond binnen je norm na ${t.mornings} ochtenden"
                is RecoveryTime.Longer -> "langer dan ${t.horizon} ochtenden, of niet meetbaar (de reeks wisselt te veel of ligt structureel naast je norm)"
            }
            ResponseRow(listOf(c.cls.label, text))
        }
        return ResponseSection(
            "Na hoeveel ochtenden zijn je HRV en rusthartslag na een training weer binnen je eigen norm? Dit is jouw eigen patroon, niet de 'hersteltijd' van Garmin en geen voorschrift.",
            "Regel: een equivalentietoets (TOST, marge ±0,5 SD) moet aantonen dat zowel HRV als rusthartslag binnen je norm liggen, op twee ochtenden na elkaar. " +
                "Daarvoor zijn minstens ${LoadConfig.DEFAULT.minRecoveryEquivalence} losstaande trainingen met beide metingen nodig. " +
                "Geen bewijs voor een afwijking is niet hetzelfde als hersteld: bij te weinig metingen zegt de app daarom 'onvoldoende data' in plaats van 'terug binnen je norm'. " +
                "Een resultaat als 'langer dan ${r.windows.recoveryHorizon} ochtenden' kan ook betekenen dat je reeks structureel iets naast je norm ligt, ook na rustige trainingen.",
            ResponseTable(listOf("Soort training", "Jouw hersteltijd"), rows),
        )
    }

    // ------------------------------------------------------------------ #13

    private fun rest(r: LoadResponse): ResponseSection {
        val head = listOf("Soort dag", "Dagen") + RestDays.METRICS.map { "Verandering ${it.label}" } + listOf("Slaap de nacht erna")
        val rows = r.rest.map { g ->
            ResponseRow(
                listOf("${g.kind.label}${if (g.withOtherActivity > 0) " (${g.withOtherActivity} met andere activiteit)" else ""}", g.days.toString()) +
                    g.changes.map { c -> if (c.n == 0) "geen data" else if (c.evidence == Evidence.INSUFFICIENT) "n = ${c.n}: onvoldoende data" else "${s(c.medianChange)} ${c.metric.unit} · n = ${c.n}${classLabel(c.evidence)}" } +
                    listOf(g.medianSleepMinutes?.let { "${(it / 60).toInt()}:${"%02d".format((it % 60).toInt())} u" } ?: PerformanceText.NO_MEASUREMENT),
            )
        }
        return ResponseSection(
            "Wat verandert er in je ochtendwaarden over de nacht ná een rustdag, vergeleken met de nacht na een rustige run of een zware training? " +
                "Een rustdag is een dag zonder run waarvan de app weet dat je niet liep (de watch was om); een dag zonder gegevens telt niet als rustdag. " +
                "Wandelen of een andere sport mag, die dagen zijn gemarkeerd.",
            "Verschil = ochtend erna min de ochtend zelf. Minstens ${LoadConfig.DEFAULT.minRestDays} dagen met beide metingen per groep, anders onvoldoende data. De slaap van de nacht erna staat erbij zodat je ziet of een groep gewoon langer sliep.$NO_LABEL_NOTE ${LoadText.ASSOCIATION}",
            ResponseTable(head, rows),
        )
    }

    // ------------------------------------------------------------------ #14

    private fun deload(r: LoadResponse): ResponseSection {
        val d = r.deload
        val rows = d.weeks.map { w ->
            val ch = w.changes.joinToString("\n") { c -> "${c.metric.label}: ${if (c.changeZ == null) "geen data" else s(c.changeZ, 1) + " SD"}" }
            val ef = if (w.efChange != null) "${s(w.efChange)} procentpunt\n${w.efBeforeN} runs ervoor, ${w.efAfterN} erna" else "te weinig runs\n${w.efBeforeN} ervoor, ${w.efAfterN} erna (minstens ${Deload.EF_MIN_PER_SIDE} per kant)"
            ResponseRow(listOf(PerfDates.weekOf(w.weekStart.toString()), "${f(w.pctOfPrior, 0)} % van de 3 weken ervoor", ch, ef))
        }
        val lines = mutableListOf<String>()
        d.summary?.let { sm ->
            lines += "Mediaan over ${sm.n} rustweken: ${sm.medianChange.entries.joinToString("; ") { (m, v) -> "${m.label} ${if (v == null) "-" else s(v, 1) + " SD"}" }}." +
                (sm.medianEfChange?.let { " Efficiëntie ${s(it)} procentpunt (n = ${sm.efN})." } ?: "")
        } ?: run { lines += "Een samenvatting vraagt minstens ${d.needed} rustweken (nu ${d.weeks.size}); de weken staan hieronder apart." }
        return ResponseSection(
            "Hielp een rustweek? De app zoekt weken met hooguit ${d.thresholdPct} % van de belasting van de 3 weken ervoor en kijkt naar je herstel in de laatste 3 dagen van die week en je efficiëntie in de 14 dagen erna.",
            "Gedetecteerde weken staan hieronder: kloppen ze met wat jij weet? Een week zonder run telt niet als rustweek (dat is een onderbreking). ${LoadText.ASSOCIATION}",
            ResponseTable(listOf("Week", "Belasting", "Herstelwaarden de laatste 3 dagen (SD tegenover je norm)", "Efficiëntie erna tegenover 4 weken ervoor"), rows),
            lines,
        )
    }

    // ------------------------------------------------------------------ #45

    private fun efCell(pct: Double, n: Int): String {
        val dir = when {
            abs(pct) < 0.05 -> "even efficiënt in het laatste derde"
            pct > 0 -> "efficiënter in het laatste derde"
            else -> "minder efficiënt in het laatste derde"
        }
        val runs = if (n == 1) "1 run" else "$n runs"
        val few = if (n < LoadConfig.DEFAULT.minLongRunsGroup) ", te weinig voor een oordeel" else ""
        return "${s(pct)} %: $dir ($runs$few)"
    }

    private fun longRuns(r: LoadResponse): ResponseSection {
        val rows = r.longRuns.map { g ->
            val hrv = g.metrics.first { it.metric == ResponseMetric.HRV }.mornings.first()
            val rhr = g.metrics.first { it.metric == ResponseMetric.RESTING_HR }.mornings.first()
            ResponseRow(listOf(
                g.label, "${g.isolated} van ${g.runs}${if (g.enough) "" else " (te weinig)"}",
                cell(hrv, "ms"), cell(rhr, "bpm"),
                g.efChangePct?.takeIf { g.efN > 0 }?.let { efCell(it, g.efN) } ?: PerformanceText.NO_MEASUREMENT,
            ))
        }
        val total = r.longRuns.sumOf { it.runs }
        val isolated = r.longRuns.sumOf { it.isolated }
        val lines = listOf(
            "Waarom zie je maar weinig? Je hebt $total lange duurlopen van minstens 75 minuten. Daarvan staan er $isolated los (zonder andere harde training in de ${r.windows.isolationDays} dagen ervoor en de ${r.windows.followUpMornings} dagen erna). " +
                "Alleen die tellen mee, want anders weet je niet of de reactie van de lange duurloop komt. Daarna valt er nog af wat geen HRV- of rusthartslagmeting had op de ochtend erna.",
            "Een staaf in de grafiek verschijnt pas bij minstens $MIN_PLOT_N ochtenden met meting. Een groep krijgt pas een oordeel bij minstens ${LoadConfig.DEFAULT.minLongRunsGroup} losstaande lange duurlopen " +
                "(in de tabel staat 'te weinig' als dat niet haalbaar is). Een ontbrekende staaf betekent dus 'te weinig data', geen 0. Een staaf van +0,0 betekent dat de gemiddelde afwijking nul was; of dat 'geen verschil' is, hangt van de marge en het aantal metingen af (zie de tabel).$NO_LABEL_NOTE",
        )
        return ResponseSection(
            "Hoe reageert je lichaam na een lange duurloop van 75 tot 90, 90 tot 105, 105 tot 120 of meer dan 120 minuten? De app kiest geen 'beste lengte'.",
            "Eerste ochtend na de run, losstaande lange duurlopen, minstens ${LoadConfig.DEFAULT.minLongRunsGroup} per groep. De efficiëntieverandering vergelijkt hoe efficiënt (meter per hartslag) je liep in het laatste derde van de lange duurloop met het eerste derde. Zo zie je hoeveel je naar het einde toe inzakt: +3 % betekent dat je aan het einde 3 % efficiënter liep dan aan het begin, -3 % dat je 3 % minder efficiënt liep (meer vermoeid). Het getal is de middelste waarde over de losstaande lange duurlopen in die groep; 'runs' is hoeveel er meetellen. ${LoadText.ASSOCIATION}",
            ResponseTable(listOf("Lengte", "Losstaande lange duurlopen", "HRV eerste ochtend", "Rusthartslag eerste ochtend", "Efficiëntie: laatste derde tegenover eerste derde van de run"), rows),
            lines,
        )
    }

    // ------------------------------------------------------------------ #31

    private fun fatigue(r: LoadResponse): ResponseSection {
        val fa = r.fatigue
        if (!fa.enough) {
            return ResponseSection("Ben je minder efficiënt op stabiele runs als je al veel belasting achter de rug hebt of je herstelwaarden afwijken?", null, null, listOf("Onvoldoende data: ${fa.reason}."))
        }
        fun row(g: FatigueGroup) = ResponseRow(listOf(g.label, g.n.toString(), if (g.evidence == Evidence.INSUFFICIENT) "onvoldoende data" else "${s(g.median)} %", if (g.low != null) "${s(g.low)} tot ${s(g.high)} %" else "-", fatigueVerdict(g)))
        val rows = (fa.byLoad + fa.byReadiness).map(::row)
        return ResponseSection(
            "Hoe efficiënt je liep (meter per hartslag) op je stabiele runs, vergeleken met wat gewoon is voor jou in de 90 dagen ervoor. Een plus betekent efficiënter dan je eigen niveau (meer meters per hartslag), een min minder efficiënt. 0 % is precies je eigen niveau. " +
                "De runs zijn gegroepeerd naar de belasting van de 3 dagen ervoor en naar hoeveel herstelwaarden die ochtend afweken. 'Geen verschil aangetoond' betekent dat de data geen betekenisvolle verandering laten zien, niet dat er bewezen geen verschil is. " +
                "'Klein verschil, onder de drempel' betekent dat er wel een verschil meetbaar is, maar kleiner dan de ${f(FatigueAdjusted.MEANINGFUL_PCT, 0)} % die de app als betekenisvol beschouwt; de marge ernaast zegt of een betekenisvol verschil uit te sluiten is.",
            "${fa.n} stabiele runs, minstens ${LoadConfig.DEFAULT.minFatigueGroup} per groep. Het verschil telt pas als de Welch t-test significant is; de marge is het bootstrap-interval (95 %). " +
                "De app rekent geen 'moeheidsvrije efficiëntie' uit: de groepen zijn de correctie. ${LoadText.ASSOCIATION}",
            ResponseTable(listOf("Groep", "Runs", "Verschil met je eigen niveau (+ efficiënter, - minder efficiënt)", "Onzekerheidsmarge", "Oordeel"), rows),
        )
    }

    /**
     * The verdict cell of the fatigue table. A difference under the threshold is only informative together with its
     * uncertainty: a margin that reaches across the threshold means a meaningful difference cannot be ruled out.
     */
    private fun fatigueVerdict(g: FatigueGroup): String {
        if (g.evidence != Evidence.BELOW_THRESHOLD) return g.evidence.short
        val t = FatigueAdjusted.MEANINGFUL_PCT
        val band = when (EvidenceText.intervalCrossesThreshold(g.low, g.high, t)) {
            true -> "de marge reikt tot boven de drempel van ${f(t, 0)} %, dus een betekenisvol verschil is niet uit te sluiten"
            false -> "de marge blijft onder de drempel van ${f(t, 0)} %"
            null -> "zonder marge is niet te zeggen of een betekenisvol verschil uitgesloten is"
        }
        return "${g.evidence.short} · $band"
    }

    // ------------------------------------------------------------------ #44

    private fun frequency(r: LoadResponse): ResponseSection {
        val fr = r.frequency
        val rows = fr.groups.map { g ->
            ResponseRow(listOf(g.label, "${g.weeks}${if (g.enough) "" else " (te weinig)"}", f(g.medianTrimp, 0), f(g.medianKm, 1), s(g.medianHrvZ, 2), s(g.medianRestingHrZ, 2)))
        }
        val lines = mutableListOf<String>()
        if (fr.frequencyTracksVolume) lines += "Let op: weken met meer runs hadden ook meer kilometers. Frequentie en volume zijn hier niet uit elkaar te halen."
        return ResponseSection(
            "Hoe zagen je ochtendwaarden eruit in de week ná een week met 1 tot 2, 3, 4 of meer runs? De app berekent geen 'optimale' frequentie.",
            "Groepen met minder dan ${LoadConfig.DEFAULT.minWeeksFrequency} weken worden samengevoegd. HRV en rusthartslag zijn in SD tegenover je eigen norm (mediaan van de ochtenden van de week erna). ${LoadText.ASSOCIATION}",
            ResponseTable(listOf("Runs per week", "Weken", "Belasting per week (mediaan)", "Km per week (mediaan)", "HRV (SD)", "Rusthartslag (SD)"), rows),
            lines,
        )
    }

    // ------------------------------------------------------------------ #43 and #48

    private fun effect(r: LoadResponse): ResponseSection {
        val b = r.blocks
        val rows = b.effects.map { e ->
            val rho = e.rho
            val pAdj = e.pAdjusted
            val verdict = when {
                e.confounded -> "niet te scheiden van je totale belasting; de app zegt hier niets"
                rho == null || pAdj == null -> "te weinig blokken om iets te zeggen"
                e.evidence == Evidence.STRONG && rho > 0 -> "sterk bewijs: meer ${e.cls.label.lowercase()} hing samen met een betere efficiëntie erna"
                e.evidence == Evidence.STRONG -> "sterk bewijs: meer ${e.cls.label.lowercase()} hing samen met een slechtere efficiëntie erna"
                e.evidence == Evidence.INDICATION -> "indicatie voor een verband; nog niet sterk genoeg na correctie voor meervoudig toetsen"
                else -> "geen verband aangetoond"
            }
            ResponseRow(listOf(
                e.cls.label, e.n.toString(), if (rho == null) "-" else f(rho, 2),
                if (pAdj == null) "-" else "${(pAdj * 100).roundToInt()} %", verdict,
            ))
        }
        val lines = mutableListOf<String>()
        lines += if (!b.enough) "Onvoldoende data: ${b.usable} bruikbare blokken van 4 weken, minstens ${b.needed} nodig. Zolang dat zo is staat hier 'onvoldoende data'."
        else "Vergeleken zijn ${b.usable} blokken van 4 weken, elk met het blok erna."
        val found = b.effects.filter { it.evidence == Evidence.STRONG && !it.confounded }
        if (b.enough) {
            lines += if (found.isEmpty()) "Conclusie: geen enkel verband overleeft de correctie voor meervoudig toetsen. Dat betekent niet dat training niet werkt, maar dat je eigen data dit niet aantoont."
            else "Conclusie: sterk bewijs voor een verband bij ${found.joinToString(", ") { it.cls.label.lowercase() }}. Zie de tabel voor de richting."
        }
        val l = r.lag
        lines += when {
            !l.enough -> "Vertraging: ${l.reason}."
            l.found -> "Vertraging: een verandering in je belasting werd gevolgd door een verandering in je efficiëntie ongeveer ${l.bestLag} weken later. De correlatie is ${f(l.bestCorrelation, 2)}" +
                " (0 = geen verband, ${if ((l.bestCorrelation ?: 0.0) >= 0) "positief: meer belasting ging samen met hogere efficiëntie later" else "negatief: meer belasting ging samen met lagere efficiëntie later"}). " +
                "Dat is sterker dan toeval zou geven: in 2000 willekeurig door elkaar geschudde reeksen bleef de sterkste correlatie in 95 % van de gevallen onder ${f(l.threshold, 2)}. Gebaseerd op ${l.weeksUsed} weken."
            else -> "Vertraging: geen meetbare vertraging aangetoond. De sterkste correlatie (${f(l.bestCorrelation, 2)}) bleef onder wat toeval ook kan geven (${f(l.threshold, 2)}), over ${l.weeksUsed} weken."
        }
        return ResponseSection(
            "Welk soort training ging samen met een betere efficiëntie, en hoeveel weken later zie je dat? De app vergelijkt blokken van 4 weken met meer of minder interval, tempo en lange duurlopen " +
                "met hoe je efficiëntie (meter per hartslag) in het blok erna veranderde. Daarnaast kijkt ze of een verandering in belasting pas na een aantal weken in je efficiëntie zichtbaar wordt.",
            "Verband (partiële rangcorrelatie) loopt van -1 tot 1: 0 is geen verband, hoe verder van 0 hoe sterker. De efficiëntie van het blok zelf wordt eruit gehaald, zodat een blok dat toevallig al goed liep niet automatisch als 'voorspellend' telt. " +
                "De drie soorten training worden samen gecorrigeerd (Holm): 'Kans dat het toeval is' is die gecorrigeerde kans. Onder 5 % noemt de app het sterk bewijs; daarboven hooguit een indicatie. ${LoadText.ASSOCIATION}",
            ResponseTable(listOf("Soort training", "Blokken", "Verband met verandering erna", "Kans dat het toeval is (gecorrigeerd)", "Oordeel"), rows),
            lines,
        )
    }

    // ------------------------------------------------------------------ #47

    private fun detraining(r: LoadResponse): ResponseSection {
        val d = r.detraining
        val rows = d.episodes.reversed().map { e ->
            ResponseRow(listOf(
                PerfDates.range(e.start, e.end), "${e.days} dagen",
                if (e.efChange != null) "${s(e.efChange)} procentpunt (${e.efBeforeN} runs ervoor, ${e.efAfterN} erna)" else "te weinig runs (${e.efBeforeN} ervoor, ${e.efAfterN} erna)",
                if (e.restingHrBefore != null && e.restingHrEnd != null) "${f(e.restingHrBefore, 0)} → ${f(e.restingHrEnd, 0)} bpm" else "-",
                if (e.hrvBefore != null && e.hrvEnd != null) "${f(e.hrvBefore, 0)} → ${f(e.hrvEnd, 0)} ms" else "-",
            ))
        }
        val lines = mutableListOf<String>()
        lines += if (d.summaryEfChange != null) "Mediaan over ${d.usable} bruikbare onderbrekingen: ${s(d.summaryEfChange)} procentpunt efficiëntie."
        else "Een samenvatting vraagt minstens ${d.needed} bruikbare onderbrekingen (nu ${d.usable}); ze staan hieronder apart."
        lines += "De oorzaak (blessure, ziekte, vakantie) kent de app niet."
        return ResponseSection(
            "Wat gebeurde er met je efficiëntie en je ochtendwaarden na een onderbreking van minstens ${d.minDays} dagen?",
            "Efficiëntie: mediaan van de 28 dagen voor de onderbreking tegenover de 28 dagen erna (minstens 3 stabiele runs aan elke kant). Rusthartslag en HRV: de week voor tegenover de laatste week van de onderbreking. ${LoadText.ASSOCIATION}",
            ResponseTable(listOf("Periode", "Duur", "Efficiëntie erna tegenover ervoor", "Rusthartslag (week ervoor → einde)", "HRV (week ervoor → einde)"), rows),
            lines,
        )
    }

    // ------------------------------------------------------------------ charts

    private fun series(label: String, stats: List<MorningStat>, enough: Boolean, dashed: Boolean = false) = mapOf(
        "label" to label, "enough" to enough, "dashed" to dashed,
        // Fewer than 3 sessions say too little to plot (they stay in the table with their count).
        "z" to stats.map { if (it.n >= MIN_PLOT_N) it.medianZ else null }, "lo" to stats.map { if (it.n >= MIN_PLOT_N) it.lowZ else null },
        "hi" to stats.map { if (it.n >= MIN_PLOT_N) it.highZ else null },
        "n" to stats.map { it.n }, "diff" to stats.map { it.medianDiff }, "verdict" to stats.map { it.verdict.text },
        "evidence" to stats.map { it.evidence.short },
    )

    private fun charts(r: LoadResponse): Map<String, Any?> {
        val response = ResponseMetric.entries.map { m ->
            mapOf(
                "metric" to m.label, "unit" to m.unit,
                "series" to r.classes.map { c -> series(c.cls.label, c.metrics.first { it.metric == m }.mornings, c.enough) } +
                    (r.restReference.firstOrNull { it.metric == m }?.let { listOf(series("Rustdagen (referentie)", it.mornings, true, true)) } ?: emptyList()),
            )
        }
        val rest = RestDays.METRICS.map { m ->
            mapOf(
                "metric" to m.label, "unit" to m.unit,
                "labels" to r.rest.map { it.kind.label },
                "median" to r.rest.map { g -> g.changes.first { it.metric == m }.medianChange },
                "lo" to r.rest.map { g -> g.changes.first { it.metric == m }.low },
                "hi" to r.rest.map { g -> g.changes.first { it.metric == m }.high },
                "n" to r.rest.map { g -> g.changes.first { it.metric == m }.n },
                "verdict" to r.rest.map { g -> g.changes.first { it.metric == m }.verdict.text },
                "evidence" to r.rest.map { g -> g.changes.first { it.metric == m }.evidence.short },
            )
        }
        val long = mapOf(
            "labels" to r.longRuns.map { it.label },
            "n" to r.longRuns.map { it.isolated },
            "hrv" to r.longRuns.map { g -> g.metrics.first { it.metric == ResponseMetric.HRV }.mornings.first().let { if (it.n >= MIN_PLOT_N) it.medianDiff else null } },
            "rhr" to r.longRuns.map { g -> g.metrics.first { it.metric == ResponseMetric.RESTING_HR }.mornings.first().let { if (it.n >= MIN_PLOT_N) it.medianDiff else null } },
            "enough" to r.longRuns.map { it.enough },
        )
        val freq = mapOf(
            "labels" to r.frequency.groups.map { it.label }, "trimp" to r.frequency.groups.map { it.medianTrimp }, "km" to r.frequency.groups.map { it.medianKm },
            "weeks" to r.frequency.groups.map { it.weeks },
        )
        return mapOf("response" to response, "rest" to rest, "long" to long, "freq" to freq, "horizon" to r.windows.followUpMornings)
    }
}
