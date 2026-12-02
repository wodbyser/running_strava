package com.running.analysis

import com.running.pain.PainEntry

/** The one adjustable period of the pain page (docs/ui-guidelines.md section 6). Default: the last 90 days. */
object PainWindowSettings {
    val SPECS: List<WindowSpec> = listOf(
        WindowSpec("days", "Toon de laatste", "dagen", 14, 730, 90),
    )
    val SPEC_BY_KEY: Map<String, WindowSpec> = SPECS.associateBy { it.key }

    fun from(params: Map<String, String?>): Int {
        val spec = SPEC_BY_KEY.getValue("days")
        return params["days"]?.trim()?.toIntOrNull()?.coerceIn(spec.min, spec.max) ?: spec.default
    }

    fun values(days: Int): Map<String, Int> = mapOf("days" to days)

    fun changed(days: Int): Map<String, Int> = values(days).filter { (k, v) -> v != SPEC_BY_KEY.getValue(k).default }
}

/** Plain-language explanations for the pain journal. Easy words are not explained (docs/ui-guidelines.md). */
object PainGlossary {
    private const val P = "/pain"

    private val list = listOf(
        Term(
            "pijnschaal", "Pijn van 0 tot 10",
            "Hoeveel pijn je zelf op dat moment opschreef. 0 is geen pijn, 10 is zo erg als je het zelf kunt bedenken. " +
                "Er is geen meting en geen ijkpunt: het getal is alleen bruikbaar om jouw logs van verschillende dagen met elkaar te vergelijken.",
            P,
        ),
        Term(
            "verloop", "Verloop (beter, gelijk of erger)",
            "Wat jij op dat moment vond: gaat het beter, blijft het gelijk of wordt het erger? Dat is jouw indruk, geen meting. " +
                "De app vergelijkt daarnaast alleen het cijfer van je laatste log met je vorige log van dezelfde plek.",
            P,
        ),
        Term(
            "week-ervoor", "De week voor je log",
            "De 7 dagen vóór de dag die je logde. De app vergelijkt de belasting van die week met je gebruikelijke week: de middelste " +
                "waarde van de volledige weken daarvoor. Een week met een ontbrekende hartslagdag telt niet mee, want dan is de week " +
                "onbekend in plaats van laag. Het verschil is een gewone vergelijking en geen risicozone.",
            P,
        ),
        Term(
            "impact", "Impact: kilometers, uren en harde minuten",
            "Hoeveel je in de week voor je log liep en hoeveel minuten daarvan in zone 4 en 5 zaten. Dat is een beschrijving van je " +
                "training, geen meting van de kracht op je botten of gewrichten: de app meet geen botbelasting en geen stressfractuur.",
            P,
        ),
        Term(
            "nakijken", "Wanneer laat je het nakijken?",
            "Pijn die je ook voelt als je niet loopt, pijn bij het stappen, of pijn precies op een bot of pees (scheen, hiel, voet, " +
                "achillespees) is een reden om het door een arts of fysiotherapeut te laten bekijken. De app kan niet beoordelen wat " +
                "er aan de hand is en doet dat ook niet.",
            P,
        ),
        Term(
            "verband", "Verband, geen oorzaak",
            "Dat pijn en een zwaardere week samen voorkomen betekent niet dat de training de pijn veroorzaakte. Slaap, stress, " +
                "schoenen, ondergrond en toeval spelen mee. De app beschrijft wat er in je gegevens staat en voorspelt geen blessure.",
            P,
        ),
    )

    val terms: Map<String, Term> = list.associateBy { it.key }
    fun forPage(page: String): List<Term> = list.filter { it.page == page }.sortedBy { it.title.lowercase() }
}

object PainText {
    const val INTRO = "Schrijf op waar het pijn doet, hoeveel pijn het is (0 tot 10) en of het beter wordt. De app zet je log naast je " +
        "belasting en je herstel van de dagen ervoor, zodat je zelf kunt zien wat er samen viel. Ze beschrijft alleen wat je logde."
    const val SAFETY = "Geen medische beoordeling. De app stelt geen diagnose en voorspelt geen blessure. Bij pijn die blijft of erger wordt, " +
        "of bij pijn in rust of bij het stappen, is een arts of fysiotherapeut de juiste plek."
    const val RULE = "Pijn weegt zwaarder dan een goed herstelcijfer. Een ochtend met mooie HRV maakt de pijn die je logde niet minder; " +
        "de app telt je log daarom apart en nooit in een score."
    const val FORM_HELP = "Eén regel per moment dat het opvalt is genoeg; je hoeft niet elke dag te loggen. Log opnieuw als het verandert, " +
        "dan zie je of het beter wordt. Een typefout? Verwijder de regel en log opnieuw."

    val METHOD = listOf(
        "Elke regel is wat je zelf op die datum opschreef. De app verandert daar niets aan en telt de cijfers niet op tot een score.",
        "De week ervoor is de 7 dagen vóór je log. De belasting daarvan wordt vergeleken met je gebruikelijke week: de middelste waarde " +
            "van de volledige weken daarvoor. Zonder volledige weken blijft de vergelijking weg.",
        "De herstelwaarden in die week komen uit Garmin (HRV, rusthartslag, slaapduur en Body Battery) en worden met je eigen norm " +
            "vergeleken. Een ochtend telt alleen als er minstens 3 waarden gemeten zijn.",
        "De app koppelt nooit een conclusie aan een log. 'Je liep 40 % meer dan gewoon en logde twee keer scheenpijn' is een beschrijving " +
            "van twee dingen die samenvielen, geen oorzaak en geen voorspelling.",
        "Logs blijven bewaard zolang je ze niet verwijdert. De pagina rekent alles opnieuw bij elk bezoek, met de gegevens van dat moment.",
    )

    fun severityTone(severity: Int): String = when {
        severity >= 7 -> "tone-bad"
        severity >= 4 -> "tone-uncertain"
        severity > 0 -> "tone-neutral"
        else -> "tone-good"
    }

    fun trendTone(entry: PainEntry): String = when (entry.trend) {
        com.running.pain.PainTrend.WORSE -> "tone-bad"
        com.running.pain.PainTrend.BETTER -> "tone-good"
        else -> "tone-neutral"
    }
}
