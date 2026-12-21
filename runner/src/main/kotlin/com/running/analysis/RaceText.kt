package com.running.analysis

import com.running.race.RaceWindows

object RaceText {
    const val INTRO = "Welke tijd kan ik nu lopen, is mijn doel realistisch en hoe loop ik het best? Alles komt uit je eigen wedstrijden en trainingen, met altijd " +
        "de ankers en een bandbreedte erbij. Klik op een ? voor uitleg bij een begrip."
    const val INTRO_HISTORY = "Wat gebeurde er bij je vorige wedstrijden? Wat voorspelde de app, wat liep je echt, en welke gegevens liggen ernaast? " +
        "Dit zijn er maar enkele, dus de pagina somt ze op en trekt pas conclusies vanaf een minimum aantal wedstrijden."
    const val PREP_INTRO = "Volg één doelwedstrijd van vandaag tot de start. Je ziet je huidige voorspelling, je doel en of de voorspelling echt " +
        "sneller wordt, naast je eerdere wedstrijden, je training, je belasting en je herstel."
    const val PREP_PROMISE = "De app geeft geen trainingsschema en belooft geen prestatieverbetering. Ze laat zien wat je gegevens op dit moment " +
        "zeggen en wat er in je eigen geschiedenis gebeurde; wat je daarmee doet, beslis je zelf."
    val SAFETY = RecoveryText.SAFETY
    const val PREDICTION_NOTE = com.running.race.Prediction.NOTE
    const val ASSOCIATION = "Verband, geen oorzaak."
    const val COURSE_NOTE = "Parcours en wind zitten niet in dit plan."
    const val CALM_NOTE = "De rustige start is een keuze van de app: onderzoek ondersteunt een gelijkmatig tempo of een iets rustigere start bij loopwedstrijden. De 2 % is geen bewezen waarde."
    const val CANDIDATE_NOTE = "Ruwe zoekregel op de naam, een hoge gemiddelde hartslag of een snel tempo. Jij beslist of het een wedstrijd was. Markeer ze op Strava als wedstrijd; markeringen op activiteiten ouder dan 30 dagen komen pas binnen na 'Markeringen opnieuw ophalen'."

    /**
     * The one main error figure: how much faster or slower the own races were than predicted. It is recalculated afterwards
     * with today's rules; the figure frozen before each race is shown apart as "Vooraf vastgelegd".
     */
    fun recomputedHeadline(acc: com.running.race.AccuracySummary): String {
        val median = acc.medianErrorPct
        if (!acc.enough || median == null) {
            return "Nog te weinig wedstrijden om te meten hoe goed de voorspelling voor jou klopt (n = ${acc.n}, minstens ${acc.needed} nodig)."
        }
        val how = when {
            kotlin.math.abs(median) < 0.05 -> "ongeveer even snel als voorspeld"
            median < 0 -> "${RaceFmt.d1(kotlin.math.abs(median))} % sneller dan voorspeld"
            else -> "${RaceFmt.d1(median)} % trager dan voorspeld"
        }
        return "Meestal liep je $how (mediaan van ${acc.n} wedstrijden, achteraf herberekend met de regels van vandaag)."
    }

    /** One sentence about the predictions frozen before each race (race-v3). */
    fun loggedLine(s: com.running.race.LoggedSummary): String {
        val first = s.firstLogDate
        return when {
            s.n > 0 -> "Vooraf vastgelegd: bij ${s.n} ${if (s.n == 1) "wedstrijd" else "wedstrijden"} zat de voorspelling van vóór de wedstrijd gemiddeld " +
                "${RaceFmt.d1(s.maePct)} % ernaast (mediaan ${RaceFmt.pct(s.medianErrorPct)}), ${s.withinRange} keer binnen de bandbreedte. Dit is de eerlijkste meting: niets is achteraf herberekend."
            first != null -> "Sinds ${PerfDates.day(first)} legt de app elke dag je voorspelling vast. Na je volgende wedstrijd zie je hoe goed de voorspelling van vóór die wedstrijd was."
            else -> "Vanaf vandaag legt de app elke dag je voorspelling vast. Na je volgende wedstrijd zie je hoe goed de voorspelling van vóór die wedstrijd was."
        }
    }
}

/** Every adjustable period of the race pages, with the default shown as the current value (docs/ui-guidelines.md section 6). */
object RaceWindowSettings {
    val SPECS: List<WindowSpec> = listOf(
        WindowSpec("anchor", "Ankers uit de laatste", "dagen", 30, 730, 180),
        WindowSpec("chart", "Grafiek toont de laatste", "weken", 12, 156, 52),
        WindowSpec("trend", "Vergelijk met", "weken geleden", 2, 26, 8),
        WindowSpec("specific", "Doeltempo en langste run: laatste", "weken", 2, 26, 6),
        WindowSpec("weekcheck", "Wedstrijdweek vanaf", "dagen ervoor", 3, 14, 7),
        WindowSpec("taper7", "Taper, korte periode", "dagen", 3, 14, 7),
        WindowSpec("taper14", "Taper, lange periode", "dagen", 7, 28, 14),
        WindowSpec("retro", "Voorbereiding: laatste", "weken voor de wedstrijd", 4, 26, 8),
        WindowSpec("progress", "Evolutie naar je doel: laatste", "dagen", 14, 350, 90),
    )
    val SPEC_BY_KEY: Map<String, WindowSpec> = SPECS.associateBy { it.key }

    fun value(w: RaceWindows, key: String): Int = when (key) {
        "anchor" -> w.anchorDays
        "chart" -> w.chartWeeks
        "trend" -> w.trendWeeks
        "specific" -> w.specificWeeks
        "weekcheck" -> w.weekCheckDays
        "taper7" -> w.taperShortDays
        "taper14" -> w.taperLongDays
        "retro" -> w.retroWeeks
        "progress" -> w.progressDays
        else -> throw IllegalArgumentException("unknown window $key")
    }

    fun values(w: RaceWindows): Map<String, Int> = SPECS.associate { it.key to value(w, it.key) }

    fun changed(w: RaceWindows): Map<String, Int> = SPECS.filter { value(w, it.key) != it.default }.associate { it.key to value(w, it.key) }

    fun from(params: Map<String, String?>): RaceWindows {
        fun v(key: String): Int {
            val spec = SPEC_BY_KEY.getValue(key)
            return params[key]?.trim()?.toIntOrNull()?.coerceIn(spec.min, spec.max) ?: spec.default
        }
        return RaceWindows(
            anchorDays = v("anchor"), chartWeeks = v("chart"), trendWeeks = v("trend"), specificWeeks = v("specific"), weekCheckDays = v("weekcheck"),
            taperShortDays = v("taper7"), taperLongDays = maxOf(v("taper14"), v("taper7")), retroWeeks = v("retro"), progressDays = v("progress"),
        )
    }
}

object RaceGlossary {
    private const val P = "/race"
    private const val H = "/race/history"

    private val list = listOf(
        Term(
            "riegel", "Riegel-voorspelling",
            "Een bekende formule: tijd op de nieuwe afstand = je tijd × (nieuwe afstand ÷ afstand van het anker)^1,06. Ze gaat uit van een volle inspanning en van gelijke training voor elke afstand. " +
                "De app rekent dit uit voor elk anker en neemt de middelste waarde. Zijn er genoeg eigen wegwedstrijden over een breed afstandsbereik, dan toetst de app eerst of een eigen exponent " +
                "(tussen 1,06 en 1,12) en extra gewicht voor recentere ankers echt beter voorspellen; alleen dan gebruikt ze die. Voor de marathon is de formule vaak te optimistisch.",
            P,
        ),
        Term(
            "anker", "Anker",
            "Een inspanning waarop een voorspelling steunt: een wedstrijd, het snelste stuk van een standaardafstand (1, 5, 10 km, halve marathon, marathon) binnen een run, of een harde, gelijkmatige run. " +
                "Intervalreeksen zijn nooit een anker. Trailwedstrijden ook niet, en een wedstrijd telt niet ook nog eens mee als snelste stuk van zichzelf. " +
                "Alleen ankers van de gekozen periode tellen, en voor een wedstrijd alleen ankers van vóór die dag.",
            P,
        ),
        Term(
            "bandbreedte", "Bandbreedte",
            "Het bereik waarbinnen je tijd waarschijnlijk valt. Met genoeg eigen wedstrijden komt het per afstand uit de afwijkingen van je eerdere voorspellingen bij wedstrijden van ongeveer die afstand, " +
                "zonder de 10 % meest extreme aan elke kant, zodat één uitschieter het niet bepaalt. Zijn er voor die afstand minder dan drie zulke wedstrijden, dan verbreedt de app de band voor het verschil in afstand. " +
                "De voorspelde tijd valt er altijd binnen. Met minder dan vijf wedstrijden in totaal is het enkel de spreiding tussen je ankers, en dat is een zwakkere maat.",
            P,
        ),
        Term(
            "kritische-snelheid", "Kritische snelheid (tweede methode)",
            "Een model uit je snelste inspanningen van 3 tot 30 minuten. De app toont het als tweede getal naast Riegel, alleen voor 5 km en korter, en alleen als het model past én de voorspellingsfout klein genoeg is. De twee worden nooit gemiddeld.",
            P,
        ),
        Term(
            "plafond", "Plafond",
            "Je laatste wedstrijd op dezelfde of een langere afstand, omgerekend naar de gevraagde afstand (Riegel). De voorspelling mag nooit trager zijn dan dat plafond, wel sneller. " +
                "Zonder wedstrijd van de laatste periode op die afstand of langer is er geen plafond. Het gebruikt echte wedstrijdtijden, terwijl de kritische snelheid uit trainingen komt.",
            P,
        ),
        Term(
            "negatieve-split", "Negatieve split",
            "De tweede helft van een wedstrijd sneller lopen dan de eerste. 'Positief' betekent de tweede helft trager. De app toont hoe jij vroeger liep.",
            P,
        ),
        Term(
            "taper", "Taper",
            "Minder trainen in de dagen voor een wedstrijd. De app toont je belasting van de laatste dagen als percentage van je gemiddelde week daarvoor. Er is geen 'beste taper'.",
            H,
        ),
        Term(
            "belasting", "Belasting",
            "Een getal voor hoe zwaar een training was, uit je hartslag (zie de pagina Belasting). Alleen vergelijken met je eigen cijfers is zinvol.",
            H,
        ),
        Term(
            "eigen-norm", "Eigen norm",
            "Wat gewoon is voor jou: de middelste waarde van je eigen laatste weken. Een waarde buiten je norm is niet goed of slecht, alleen anders dan je gewoonte.",
            P,
        ),
    )

    val terms: Map<String, Term> = list.associateBy { it.key }
    fun forPage(page: String): List<Term> {
        // The preparation page explains the same terms as the prediction page.
        val p = if (page == "/race/prep") P else page
        return list.filter { it.page == p || it.key == "eigen-norm" && p == H }.sortedBy { it.title.lowercase() }
    }
}
