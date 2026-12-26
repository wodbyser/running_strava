package com.running.analysis

import com.running.coach.AdviceConfidence
import com.running.coach.AdviceReason
import com.running.coach.AdviceTone
import com.running.coach.DailyAdvice
import com.running.coach.ReasonTone
import com.running.strava.analysis.Format

/** One line under "Waarom deze aanbeveling?". [css] marks the tone so the stylesheet can colour it. */
data class AdviceReasonView(val title: String, val detail: String, val css: String)

/** Everything the Vandaag page shows. All Dutch text and formatting lives here, never in the template. */
data class DailyAdvicePage(
    val dateLong: String,
    val dateShort: String,
    val kind: String,
    val duration: String?,
    val distance: String?,
    val lead: String,
    val alternative: String?,
    /** Compact alternative for the dashboard: type plus duration/distance when known. */
    val alternativeShort: String?,
    /** `hero-ok`, `hero-warn`, `hero-alert` or `hero-na`, the classes the stylesheet already knows. */
    val css: String,
    val confidenceText: String,
    val confidenceCss: String,
    val ruleText: String,
    val reasons: List<AdviceReasonView>,
    val planned: String,
    val plannedCss: String,
    val recommended: String,
    val done: String,
    val doneCss: String,
    val planDiffers: Boolean,
    val goal: String?,
    val goalDays: String?,
    val warnings: List<String>,
    val method: List<String>,
)

/** Turns one [DailyAdvice] into the page. No threshold and no verdict is added here. */
object DailyAdvicePageBuilder {

    fun build(advice: DailyAdvice): DailyAdvicePage = DailyAdvicePage(
        dateLong = PerfDates.dayLong(advice.date),
        dateShort = PerfDates.day(advice.date),
        kind = kind(advice),
        duration = advice.durationText,
        distance = advice.distanceText,
        lead = advice.lead,
        alternative = advice.alternative?.text,
        alternativeShort = advice.alternative?.summary,
        css = css(advice.tone),
        confidenceText = confidence(advice.confidence),
        confidenceCss = confidenceCss(advice.confidence),
        ruleText = ruleText(advice.rule),
        reasons = advice.reasons.map { AdviceReasonView(it.title, it.detail, reasonCss(it)) },
        planned = planned(advice),
        plannedCss = if (advice.plan == null) "tone-none" else "",
        recommended = recommended(advice),
        done = done(advice),
        doneCss = if (advice.done.isEmpty()) "tone-none" else "",
        planDiffers = advice.planDiffers,
        goal = advice.goal?.let { goalName(it.name, it.distanceMeters) },
        goalDays = advice.daysToGoal?.let { days(it) },
        warnings = advice.warnings,
        method = METHOD,
    )

    private fun css(tone: AdviceTone) = when (tone) {
        AdviceTone.OK -> "hero-ok"
        AdviceTone.ATTENTION -> "hero-warn"
        AdviceTone.URGENT -> "hero-alert"
        AdviceTone.UNKNOWN -> "hero-na"
    }

    private fun confidence(c: AdviceConfidence) = when (c) {
        AdviceConfidence.NORMAL -> "De app heeft genoeg gegevens voor dit advies."
        AdviceConfidence.CAUTION -> "Voorzichtig advies: een meting ontbreekt of een deel van je gegevens pleit tegen de training."
        AdviceConfidence.INSUFFICIENT -> "Nog te weinig gegevens voor een onderbouwd advies."
    }

    private fun confidenceCss(c: AdviceConfidence) = when (c) {
        AdviceConfidence.NORMAL -> ""
        AdviceConfidence.CAUTION -> "badge-est"
        AdviceConfidence.INSUFFICIENT -> "badge-est"
    }

    private fun reasonCss(r: AdviceReason) = when (r.tone) {
        ReasonTone.KEY -> "tone-key"
        ReasonTone.SUPPORT -> "tone-good"
        ReasonTone.CAUTION -> "tone-bad"
        ReasonTone.INFO -> "tone-none"
    }

    /** The rule that decided, in the owner's words. It is the short answer to "waarom deze en niet iets anders?". */
    internal fun ruleText(rule: String) = when (rule) {
        "training_al_gedaan" -> "Je training van vandaag is al binnen."
        "pijn" -> "Een klacht in je pijnjournaal weegt zwaarder dan je planning."
        "opbouw" -> "De app heeft nog te weinig geschiedenis om je te vergelijken."
        "wedstrijddag" -> "Vandaag is het wedstrijddag."
        "herstel" -> "Je herstel vraagt vandaag rust."
        "na_onderbreking" -> "Je bouwt weer op na een onderbreking."
        "wedstrijdweek", "wedstrijdweek_rust" -> "Je wedstrijd komt dichterbij, dus de prikkels gaan omlaag."
        "plan", "plan_rust" -> "Je volgt je eigen weekplanning."
        "plan_aangepast" -> "Je planning past niet bij je herstel van vandaag."
        "rustig_bij_hoog" -> "Je belasting of je vermoeidheidssignalen vragen een rustige dag."
        "rustig_bij_frequentie" -> "Je liep deze week al vaker dan gewoonlijk."
        "lange_duurloop_vrij" -> "De lange duurloop is aan de beurt en past vandaag."
        "kwaliteit_vrij" -> "Een kwaliteitstraining past vandaag."
        "rustig_vrij" -> "Er is vandaag geen zware prikkel nodig."
        else -> "De app koos deze training uit je eigen gegevens."
    }

    private fun planned(a: DailyAdvice): String {
        val plan = a.plan ?: return "Niets gepland"
        val km = plan.distanceKm?.let { " (" + one(it) + " km)" }.orEmpty()
        val note = plan.note?.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
        return plan.kind.label + km + note
    }

    /** The day's state: once the training is in, say so instead of showing the closing rest as the day's advice. */
    private fun kind(a: DailyAdvice): String =
        if (a.rule == "training_al_gedaan") "Training voltooid" else a.kind.label

    private fun recommended(a: DailyAdvice): String {
        val parts = listOfNotNull(a.displayKind.label, a.distanceText, a.durationText)
        return parts.joinToString(" · ")
    }

    private fun done(a: DailyAdvice): String {
        if (a.done.isEmpty()) return "Nog niets"
        val km = a.done.sumOf { it.distanceMeters } / 1000.0
        val minutes = (a.done.sumOf { it.movingSeconds } / 60.0).toInt()
        val names = a.done.joinToString(", ") { it.name }
        return "$names · " + one(km) + " km · $minutes min"
    }

    private fun goalName(name: String?, meters: Double): String {
        val label = when {
            meters >= 42_000 -> "marathon"
            meters >= 21_000 -> "halve marathon"
            meters >= 1_000 -> one(meters / 1000.0) + " km"
            else -> Format.decimal(meters, 0, unit = "m")
        }
        return if (name.isNullOrBlank()) label else "$name ($label)"
    }

    private fun days(d: Long) = when {
        d == 0L -> "vandaag"
        d == 1L -> "morgen"
        d < 0 -> "geweest"
        else -> "over $d dagen"
    }

    private fun one(v: Double) = Format.decimal(v, 1)

    /** Shown under "Hoe komt dit advies tot stand?". No new rule, only the order that `DailyAdvisor` really uses. */
    private val METHOD = listOf(
        "De app kijkt in deze volgorde: is je training van vandaag al binnen, staat er een klacht in je pijnjournaal, " +
            "is er genoeg geschiedenis, is het wedstrijddag, vraagt je herstel om rust, kom je terug na een onderbreking, " +
            "is het wedstrijdweek, en pas daarna: je eigen planning of een vrije keuze.",
        "De controles per trainingsoort (rustig, lange duurloop, tempo, interval, wedstrijdtempo) komen uit dezelfde " +
            "berekening als op Belasting. Je herstel, je laatste harde training, je belasting, je slaap en de " +
            "vermoeidheidssignalen zitten daarin.",
        "Gepland, aanbevolen en gedaan zijn drie verschillende dingen. Ze hoeven niet overeen te komen, en een afwijking " +
            "is geen fout.",
        "Het alternatief is een lichtere variant van dezelfde training: bij een duurloop korter en zeer rustig, bij " +
            "kwaliteit een rustige duurloop, bij herstel rust. Rust, wedstrijd en pijn hebben geen alternatief.",
        "Ontbreekt een meting of een volledige week, dan zegt de app dat en wordt het advies voorzichtig. Ze vult geen " +
            "duur, afstand of herstelstatus in.",
        "Geen AI-model kiest de intensiteit. De app bepaalt de training; een AI-chatbot kan er alleen uitleg bij geven.",
    )

    /** The advice as a compact block for an AI prompt: the model may explain it, never change it. */
    fun promptBlock(advice: DailyAdvice): String = buildString {
        appendLine("<advies_van_de_app>")
        appendLine("Datum: ${PerfDates.dayLong(advice.date)}")
        appendLine("Aanbevolen training: ${advice.displayKind.label}")
        advice.distanceText?.let { appendLine("Afstand: $it") }
        advice.durationText?.let { appendLine("Duur: $it") }
        appendLine("Uitgelegd in één zin: ${advice.lead}")
        appendLine("Beslissende regel: ${ruleText(advice.rule)}")
        appendLine("Betrouwbaarheid: ${confidence(advice.confidence)}")
        appendLine("Waarom:")
        advice.reasons.forEach { appendLine("- ${it.title}: ${it.detail}") }
        advice.alternative?.let {
            appendLine("Alternatief bij vermoeidheid (ligt vast, niet wijzigen of uitbreiden): ${it.summary}")
            appendLine("  ${it.text}")
        }
        advice.plan?.let {
            val km = it.distanceKm?.let { d -> " (" + one(d) + " km)" }.orEmpty()
            appendLine("Gepland door de gebruiker: ${it.kind.label}$km")
        } ?: appendLine("Gepland door de gebruiker: niets")
        if (advice.done.isNotEmpty()) {
            appendLine("Al gedaan vandaag: " + advice.done.joinToString(", ") { it.name })
        }
        advice.goal?.let { g ->
            appendLine("Doel: ${goalName(g.name, g.distanceMeters)} op ${PerfDates.day(g.date)}")
        }
        advice.warnings.forEach { appendLine("Wat de app niet weet: $it") }
        appendLine("</advies_van_de_app>")
    }
}
