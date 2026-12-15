package com.running.analysis

import com.running.explain.DeviationReport
import com.running.explain.Explanation
import com.running.explain.RunExplanation

/** One explanation as a page shows it: which factor, and the sentence that says what the app found. */
data class ExplanationLine(val factor: String, val text: String)

/** One deviating training on the overview. Newest first. */
data class DeviationRow(
    val id: Long,
    val date: String,
    val name: String,
    val headline: String,
    val deviationText: String,
    /** "2 vastgesteld · 1 mogelijk", already in plain Dutch. */
    val counts: String,
    val badge: String,
    val tone: Tone,
)

/** Trainingen die de app niet kon beoordelen, met de reden en hoeveel het er zijn. */
data class UnjudgedRow(val reason: String, val count: Int)

data class DeviationPage(
    val headline: String,
    val sub: String,
    val deviating: Int,
    val withConfirmed: Int,
    val possibleOnly: Int,
    val unexplained: Int,
    val normal: Int,
    val rows: List<DeviationRow>,
    val notJudged: List<UnjudgedRow>,
)

/** The "why" block of one run page. Empty lists are meaningful: that bucket simply had nothing to say. */
data class RunWhyView(
    val judged: Boolean,
    val deviating: Boolean,
    val headline: String,
    val scope: String,
    val deviations: List<ExplanationLine>,
    val confirmed: List<ExplanationLine>,
    val possible: List<ExplanationLine>,
    val undetermined: List<ExplanationLine>,
)

object DeviationText {
    const val TITLE = "Afdwijkende trainingen"
    const val INTRO =
        "Sommige trainingen wijken af van wat je gewoonlijk doet: een lagere efficiëntie, een hogere hartslag bij hetzelfde tempo, " +
            "een onverwacht trager tempo of minder constante intervallen. Deze pagina zoekt per afwijkende training wat de app " +
            "daarvan kan verklaren en wat ze niet kan weten. Een verklaring is geen excuus en geen diagnose."
    const val SAFETY = "Geen medische beoordeling. Pijn of klachten wegen zwaarder dan elke verklaring."
    const val ASSOCIATION =
        "Verband, geen oorzaak. De app kijkt naar terrein, ondergrond, temperatuur, belasting, acute trainingsbelasting, " +
            "herstel en je eigen eerdere trainingen; slaapkwaliteit, stress, voeding en een opkomende verkoudheid ziet ze niet."
    const val EMPTY_BODY =
        "Geen van de trainingen in deze periode wijkt sterk genoeg af van je gebruikelijke prestaties om een verklaring te vragen."

    const val METHOD =
        "De app vergelijkt een training altijd met je eigen eerdere trainingen, nooit met iemand anders en nooit met de toekomst. " +
            "Voor efficiëntie kijkt ze naar runs met ongeveer dezelfde hartslag (binnen 5 bpm), voor hartslag bij hetzelfde tempo " +
            "naar runs met ongeveer hetzelfde tempo (binnen 3 %), en voor tempo naar trainingen van hetzelfde type en ongeveer " +
            "dezelfde afstand. Een verschil telt pas als het groter is dan 3 % (efficiëntie en tempo), 2 bpm (hartslag) of " +
            "2 procentpunt (intervalconsistentie) en er minstens vijf vergelijkbare trainingen zijn. Bij intervallen zijn dat " +
            "minstens drie trainingen met dezelfde opbouw. Voor afwijkende herstelwaarden kijkt de app tot drie ochtenden " +
            "verder en gebruikt ze de bestaande trainingsbelasting (wedstrijd, interval, tempo, lange duurloop of hoge belasting) " +
            "om te beoordelen of een inspanning kort ervoor fysiologisch kan meespelen. Met echte start- en wektijden geldt " +
            "tot 36 uur als acute reactie en tot 72 uur als mogelijk langer effect. Een verband in je eigen historiek wordt " +
            "alleen genoemd als er genoeg vergelijkbare eerdere trainingen zijn; het blijft een verband, geen bewezen oorzaak."
}

/** Plain-language explanations for the terms on the explanation pages. */
object DeviationGlossary {
    private val list = listOf(
        Term(
            "afwijking", "Afwijking",
            "Een training die duidelijk anders uitviel dan je gewoonte: minder meter per hartslag, een hogere hartslag bij hetzelfde " +
                "tempo, een trager tempo, minder constante intervallen of afwijkende herstelwaarden de ochtend erna. Eén training is " +
                "een signaal, geen bewijs dat je conditie veranderde.",
            page = "/deviations",
        ),
        Term(
            "vastgesteld", "Vastgesteld",
            "De app kan de factor meten én controleren of die de afwijking verklaart. Bijvoorbeeld: je liep heuvels, en op " +
                "hellingsgecorrigeerd tempo verdwijnt het verschil. Dan is het hoogteverschil een vastgestelde verklaring, niet " +
                "zomaar een vermoeden.",
            page = "/deviations",
        ),
        Term(
            "mogelijk", "Mogelijk",
            "De app ziet een factor die kan meespelen, maar kan niet bewijzen dat die de afwijking veroorzaakt. Bijvoorbeeld: het " +
                "was warmer dan gewoonlijk, of je deed twee dagen ervoor een zware training. Dat is een verband, geen oorzaak.",
            page = "/deviations",
        ),
        Term(
            "niet-te-bepalen", "Niet te bepalen",
            "Wat de app niet kan weten: slaapkwaliteit, stress, voeding, een opkomende verkoudheid, een blessure of een training " +
                "zonder seconde-data. De pagina zegt dat eerlijk in plaats van een oorzaak te verzinnen.",
            page = "/deviations",
        ),
        Term(
            "acute-trainingsbelasting", "Acute trainingsbelasting",
            "Een wedstrijd, intensieve interval- of tempotraining, lange duurloop of andere zware inspanning kort " +
                "voorafgaand aan afwijkende herstelwaarden. De app koppelt die alleen als mogelijke verklaring wanneer de " +
                "belasting relevant is en de timing past bij een acute reactie of een langer aanhoudend hersteleffect. " +
                "Dat blijft een verband: de training bewijst niet dat ze de afwijking veroorzaakte.",
            page = "/deviations",
        ),
        Term(
            "gap", "Hellingsgecorrigeerd tempo (GAP)",
            "Je tempo alsof je op vlakke grond liep: heuvels omhoog tellen zwaarder, omlaag lichter. Zo kan de app zien of een " +
                "trager tempo door het terrein komt of niet.",
            page = "/deviations",
        ),
        Term(
            "efficientie", "Efficiëntie (EF)",
            "Hoeveel meter je per hartslag aflegt tijdens het stabiele deel van een rustige run. Lager dan je gewoonte betekent " +
                "dat je meer inspanning nodig had voor hetzelfde tempo.",
            page = "/deviations",
        ),
    )
    val all: List<Term> = list
    val terms: Map<String, Term> = list.associateBy { it.key }
}

/** Builds both the overview and the block on one run page. The numbers stay in `core`; only the wording is built here. */
object DeviationPageBuilder {

    fun build(r: DeviationReport): DeviationPage {
        val rows = r.runs.map { row(it) }
        val headline = when {
            r.deviatingRuns == 0 -> "Geen sterk afwijkende training in de laatste ${r.windowDays} dagen."
            r.withConfirmed > 0 && r.withConfirmed == r.deviatingRuns ->
                "Alle ${r.deviatingRuns} afwijkende trainingen hebben een vastgestelde verklaring."
            r.withConfirmed > 0 ->
                "Van de ${r.deviatingRuns} afwijkende trainingen heeft de app er ${r.withConfirmed} met een vastgestelde verklaring."
            r.possibleOnly > 0 ->
                "De app vond ${r.deviatingRuns} afwijkende trainingen. Daarvan zijn er ${r.possibleOnly} met een mogelijke verklaring, " +
                    "zonder dat de app ze kan vaststellen."
            else -> "De app vond ${r.deviatingRuns} afwijkende trainingen, maar geen factor die ze verklaart."
        }
        val sub = "De app beoordeelde ${r.runsInWindow} trainingen uit de laatste ${r.windowDays} dagen tegen je eigen eerdere " +
            "trainingen. ${r.normalRuns} daarvan weken niet sterk af."
        return DeviationPage(
            headline = headline,
            sub = sub,
            deviating = r.deviatingRuns,
            withConfirmed = r.withConfirmed,
            possibleOnly = r.possibleOnly,
            unexplained = r.unexplained,
            normal = r.normalRuns,
            rows = rows,
            notJudged = r.notJudged.entries.sortedByDescending { it.value }.map { UnjudgedRow(it.key, it.value) },
        )
    }

    fun why(e: RunExplanation): RunWhyView = RunWhyView(
        judged = e.judged,
        deviating = e.deviating,
        headline = e.headline,
        scope = e.scope,
        deviations = e.deviations.map { ExplanationLine(it.kind.title, it.text) },
        confirmed = lines(e.confirmed),
        possible = lines(e.possible),
        undetermined = lines(e.undetermined),
    )

    private fun lines(list: List<Explanation>): List<ExplanationLine> = list.map { ExplanationLine(it.factor.label, it.text) }

    private fun row(e: RunExplanation): DeviationRow {
        val verdict = when {
            e.confirmed.isNotEmpty() -> "vastgesteld" to Tone.NEUTRAL
            e.possible.isNotEmpty() -> "mogelijk" to Tone.UNCERTAIN
            else -> "geen verklaring" to Tone.NONE
        }
        val primary = e.primary
        val counts = listOfNotNull(
            e.confirmed.size.takeIf { it > 0 }?.let { "$it vastgesteld" },
            e.possible.size.takeIf { it > 0 }?.let { "$it mogelijk" },
            e.undetermined.size.takeIf { it > 0 }?.let { "$it niet te bepalen" },
        ).joinToString(" · ")
        return DeviationRow(
            id = e.activityId,
            date = PerfDates.day(e.date),
            name = e.name,
            headline = e.headline,
            deviationText = primary?.text.orEmpty(),
            counts = counts,
            badge = verdict.first,
            tone = verdict.second,
        )
    }
}
