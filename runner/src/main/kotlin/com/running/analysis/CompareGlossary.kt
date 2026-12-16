package com.running.analysis

/**
 * Terms for the "Periodes vergelijken" page. Separate from [PerformanceGlossary] because this page pools
 * whole easy runs (not only the stable part) and compares two chosen periods instead of trailing windows.
 */
object CompareGlossary {
    private val list = listOf(
        Term(
            "ef", "Aerobe efficiëntie (EF)",
            "Hoeveel meter je per hartslag aflegt, berekend over de hele rustige loop. 1.25 m betekent: elke hartslag brengt je " +
                "gemiddeld 1,25 meter vooruit. Loop je sneller bij dezelfde hartslag, dan stijgt de EF. Terrein, warmte, " +
                "vermoeidheid en de kwaliteit van je hartslagband beïnvloeden het cijfer.",
        ),
        Term(
            "periodes", "Twee periodes naast elkaar",
            "Periode A is standaard 8 tot 6 maanden geleden en periode B de laatste 2 maanden; je kiest zelf de datums. " +
                "De app vergelijkt rustige weglopen met hartslag en intervalsessies met hartslag uit beide periodes.",
        ),
        Term(
            "oordeel", "Sterk bewijs, indicatie, klein verschil of onvoldoende data",
            "De app geeft pas een oordeel vanaf 5 rustige lopen of 3 intervalsessies met hartslag per periode. Het verschil moet " +
                "groter zijn dan 3 % én groter dan de normale schommeling tussen je trainingen, en een statistische toets moet het " +
                "bevestigen: dan pas heet het 'sterk bewijs'. Zijn er te weinig trainingen of schommelen ze te veel, dan blijft het bij " +
                "een 'indicatie'. 'Klein verschil, onder de drempel' betekent dat de toets een verschil laat zien dat kleiner is dan 3 %: " +
                "meetbaar, maar geen verbetering of verslechtering. 'Geen verschil aangetoond' betekent dat de data geen verschil laten zien " +
                "dat boven het toeval uitkomt; dat is geen bewijs dat er niets veranderde. Alleen een equivalentietoets mag zeggen dat je " +
                "binnen de band bleef. Alle drempels zijn voorstellen van de app, niet wetenschappelijk vastgelegd.",
        ),
        // Reuse the existing explanation of how the app recognises a session type.
        PerformanceGlossary.terms.getValue("sessietype"),
    )

    val terms: Map<String, Term> = list.associateBy { it.key }
}
