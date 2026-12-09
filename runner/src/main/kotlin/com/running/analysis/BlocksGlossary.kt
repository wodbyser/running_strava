package com.running.analysis

/** Plain-language explanations for the hard terms on the blocks page. Easy words are not explained (docs/ui-guidelines.md). */
object BlocksGlossary {
    val all: List<Term> = listOf(
        Term(
            "blok", "Trainingsblok",
            "Een periode van enkele weken die je als één stuk training bekijkt, bijvoorbeeld de weken vóór een wedstrijd of de laatste weken tot vandaag. " +
                "De app zet twee blokken naast elkaar en vergelijkt wat je deed, niet wat je had moeten doen. " +
                "Een blok telt minstens 14 dagen en hoogstens een jaar.",
            "/blocks",
        ),
        Term(
            "belasting", "Belasting (TRIMP)",
            "Een getal voor hoe zwaar je trainingen samen waren. De app rekent het uit met je hartslag: hoe dichter bij je maximum en hoe langer, " +
                "hoe meer punten. Alleen je eigen cijfers zijn vergelijkbaar, niet die van iemand anders.",
            "/load",
        ),
        Term(
            "mix", "Trainingsmix",
            "De verdeling van je kilometers over de soorten trainingen: rustig, lange duurloop, tempo, interval en wedstrijd. " +
                "De app herkent het type uit je rondes en je tempo. Zo zie je of een blok vooral uit rustige kilometers of uit sneller werk bestond.",
            "/blocks",
        ),
        Term(
            "ef", "Efficiëntie (meter per hartslag)",
            "Hoeveel meter je per hartslag aflegt bij rustige lopen. Loop je even snel met een lagere hartslag, of sneller met dezelfde hartslag, " +
                "dan stijgt de efficiëntie. Het is een trend, geen conditiemeting: terrein, warmte en vermoeidheid spelen mee.",
            "/compare",
        ),
        Term(
            "herstel", "HRV en rusthartslag",
            "HRV (hartslagvariatie) en rusthartslag meet je horloge 's nachts en bij het opstaan. Een hogere HRV en een lagere rusthartslag horen " +
                "gemiddeld bij beter herstel, maar het zijn vooral je eigen schommelingen die tellen, niet de absolute waarde.",
            "/recovery",
        ),
        Term(
            "verband", "Verband, geen oorzaak",
            "De cijfers laten zien wat samenviel, niet wat het veroorzaakte. Slaap, ziekte, werk, het weer en de tijd van het jaar beïnvloeden " +
                "je herstel en conditie net zo goed als je training.",
            "/blocks",
        ),
    )
}
