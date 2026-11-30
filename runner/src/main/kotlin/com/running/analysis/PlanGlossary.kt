package com.running.analysis

/** Plain-language explanations for the weekly plan. */
object PlanGlossary {
    private const val P = "/plan"

    val terms: Map<String, Term> = listOf(
        Term(
            "geplande-belasting",
            "Geplande belasting",
            "Een schatting van hoe zwaar je geplande week wordt, in dezelfde punten als op de pagina Belasting. " +
                "Per soort training (rustig, lang, tempo, interval, wedstrijd) kijkt de app naar jouw vergelijkbare trainingen " +
                "van de laatste 6 maanden: hoeveel punten je per kilometer kreeg. Dat gemiddelde past ze toe op het aantal " +
                "kilometers dat je plant. Zijn er minder dan 3 vergelijkbare trainingen, dan blijft de schatting weg. " +
                "Het is dus geen meting en geen voorspelling van je herstel.",
            P,
        ),
        Term(
            "gewone-week",
            "Je gewone week",
            "Het gemiddelde van je laatste 4 afgeronde weken vóór de gekozen week. De app gebruikt alleen weken waarvan " +
                "ze de belasting kent. Ontbreken er te veel weken, dan zegt ze 'te weinig om te vergelijken' in plaats van " +
                "een getal te verzinnen. 'Zwaarder' of 'lichter' gaat alleen over afstand tot je eigen gewoonte, niet over " +
                "goed of slecht.",
            P,
        ),
        Term(
            "gepland-gedaan",
            "Gepland tegen gedaan",
            "Per dag vergelijkt de app je plan met de trainingen die je echt deed. 'Gedaan' betekent dat het soort training " +
                "overeenkomt: een rustige duurloop, lange duurloop, tempo, interval of wedstrijd. Een andere training telt als " +
                "'andere training', niet als gemist. Een dag zonder plan met een training is een 'extra training'. " +
                "De vergelijking kijkt niet naar tempo of hartslag binnen de training.",
            P,
        ),
    ).associateBy { it.key }

    fun forPage(page: String): List<Term> = terms.values.map { it.copy(page = page) }
}
