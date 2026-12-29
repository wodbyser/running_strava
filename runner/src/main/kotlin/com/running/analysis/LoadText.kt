package com.running.analysis

import com.running.load.DayCoverage
import com.running.load.SessionClass
import kotlin.math.roundToInt

/** Plain-language explanations for the hard terms on the load pages. Easy words are not explained (docs/ui-guidelines.md). */
object LoadGlossary {
    private const val P = "/load"
    private const val R = "/load/response"

    private val list = listOf(
        Term(
            "belasting", "Belasting (TRIMP)",
            "Een getal voor hoe zwaar een training voor je lichaam was. De app rekent het uit met de hartslag van elke seconde (de formule van Banister): " +
                "hoe dichter je hartslag bij je maximum ligt en hoe langer dat duurt, hoe meer punten. 60 minuten rustig lopen is ongeveer 70 punten, " +
                "60 minuten bijna op je maximum meer dan 200. De punten zijn een schatting van de app en hebben geen eenheid. " +
                "De coëfficiënt in de formule (standaard 1,92, de waarde voor mannen) is instelbaar. De app toont onderaan ook welke waarde het best " +
                "bij je eigen Garmin-trainingen past, maar gebruikt die niet vanzelf: Garmin's belasting is zelf een schatting. " +
                "Alleen vergelijken met je eigen cijfers is zinvol, niet met die van iemand anders.",
            P,
        ),
        Term(
            "eigen-norm", "Eigen norm",
            "Wat gewoon is voor jou: de middelste waarde van je eigen laatste weken, met een marge eromheen. Een week is 'hoog voor jou' als die duidelijk boven " +
                "wat je de laatste maanden gewoon was ligt. Dat zegt niets over goed of slecht, alleen over afstand tot je eigen gewoonte.",
            P,
        ),
        Term(
            "week-vergelijking", "7 dagen tegen je gemiddelde week daarvoor",
            "De belasting van de laatste 7 dagen, vergeleken met je gemiddelde week van de 4 weken daarvóór. Die twee periodes overlappen niet: " +
                "anders zou een zware week haar eigen referentie optillen en het verschil altijd kleiner lijken. Het is een gewone vergelijking. " +
                "De app toont geen 'veilige zone': er is geen bewezen grens waarboven training gevaarlijk wordt, en de bekende verhouding tussen korte en lange belasting " +
                "voorspelt blessures niet betrouwbaar.",
            P,
        ),
        Term(
            "componenten", "Soorten belasting",
            "Dezelfde belasting kan op vier manieren ontstaan: cardiovasculair (uit je hartslag, de TRIMP), mechanisch (afstand, tempo en hoogtemeters), " +
                "intensiteit (tijd in zone 4 en 5) en duur (totale looptijd). Veel rustige kilometers geven vooral mechanische belasting, korte intervallen vooral " +
                "cardiovasculaire en intensieve belasting. De mechanische punten zijn een schatting met een eigen eenheid (1 punt is ongeveer 1 vlakke kilometer op je " +
                "rustige tempo): de app kan kracht op je benen niet meten en voorspelt er geen blessure mee.",
            P,
        ),
        Term(
            "monotonie", "Monotonie en belastingsdruk",
            "Monotonie zegt hoe gelijkmatig je week was: het gemiddelde van je dagelijkse belasting gedeeld door de spreiding ervan. Elke dag evenveel trainen geeft een hoog getal, " +
                "harde en rustige dagen afwisselen een laag getal. Belastingsdruk is de weekbelasting maal de monotonie. " +
                "De app vergelijkt alleen met je eigen weken, niet met grenzen uit de literatuur.",
            P,
        ),
        Term(
            "tegensignaal", "Tegensignaal",
            "Iets in je gegevens dat pleit tegen een bepaald soort training vandaag, bijvoorbeeld herstelwaarden die afwijken of een harde training van gisteren. " +
                "Geen tegensignalen betekent niet dat je klaar bent om te trainen: pijn, ziekte en je eigen gevoel wegen zwaarder.",
            P,
        ),
        Term(
            "vermoeidheidssignalen", "Vermoeidheidssignalen",
            "Zes losse controles die elk een eigen regel hebben: HRV aanhoudend lager, rusthartslag aanhoudend hoger, slaaptekort, lagere efficiëntie, hoge belasting en hoge monotonie (de regels staan in de tabel). Ze worden niet tot één score samengevoegd. " +
                "Een signaal is 'actief' als jouw cijfers van vandaag afwijken van je eigen norm; 0 actief betekent dat niets afwijkt. Een signaal zonder data telt niet mee. " +
                "De app telt hoeveel er tegelijk actief zijn en laat zien hoe vaak dat de afgelopen 12 maanden voorkwam. Dat is geen kans op iets.",
            P,
        ),
        Term(
            "model", "Fitheid-vermoeidheidsmodel",
            "Een model uit de sportwetenschap met een eenvoudig idee: elke training doet twee dingen. Op lange termijn (weken) maakt ze je fitter, op korte termijn (dagen) maakt ze je moe. " +
                "Fit zijn en moe zijn werken tegen elkaar: je loopt het best als je veel opgebouwd hebt en weinig moe bent. " +
                "De app probeert dus uit je belasting te voorspellen hoe efficiënt je loopt (meter per hartslag). " +
                "De app toont de curve alleen als het model je efficiëntie in het verleden duidelijk beter voorspelde dan de simpele gok 'zoals de laatste 4 weken'. " +
                "Een getal voor 'vorm' toont de app nooit.",
            P,
        ),
        Term(
            "korte-lange", "Korte- en lange-termijnbelasting",
            "Twee voortschrijdende gemiddelden van je dagelijkse belasting: één die snel reageert (ongeveer 7 dagen) en één die traag reageert (ongeveer 6 weken). " +
                "Ze zijn de invoer van het model en worden hier alleen als gewone samenvatting getoond.",
            P,
        ),
        Term(
            "referentie", "Hartslagreferentie",
            "De vaste maximum- en rusthartslag waarmee elke training wordt omgerekend. Per waarde kiest de app één bron: een handmatige waarde op de fysiologie-pagina wint van een Garmin-instelling, en die wint van een schatting of mediaan uit je gegevens. " +
                "De app gebruikt de huidige referentie voor al je runs, zodat oude trainingen vergelijkbaar blijven, ook als je instelling verandert. Hoe de Garmin die waarden bepaalt is niet bekend.",
            P,
        ),
        Term(
            "marge", "Onzekerheidsmarge",
            "Een verschil is maar echt als het groter is dan het toeval. De app berekent daarom een marge (een zogeheten bootstrap-interval, 95 %). " +
                "Zit het getal 0 in die marge, dan is er geen betekenisvol verschil aangetoond (dat is niet hetzelfde als bewijs dat er niets veranderde). Hoe minder trainingen, hoe breder de marge. " +
                "Blijft het verschil zelf onder de drempel maar reikt de marge erboven, dan zegt de app 'klein verschil, onder de drempel': meetbaar, maar een betekenisvol verschil is niet uit te sluiten.",
            R,
        ),
        Term(
            "losstaand", "Losstaande training",
            "Een training zonder andere zware training in de dagen ervoor en erna. Alleen zulke trainingen gebruikt de app voor reactie en hersteltijd, " +
                "omdat een tweede zware training het effect van de eerste zou vervuilen.",
            R,
        ),
        Term(
            "hersteltijd", "Hersteltijd (jouw eigen)",
            "Na hoeveel ochtenden je HRV en rusthartslag na zo'n training gemiddeld weer binnen je eigen norm zijn. " +
                "Dit is jouw eigen patroon uit je geschiedenis, niet de 'hersteltijd' van Garmin en geen voorschrift.",
            R,
        ),
        Term(
            "rustweek", "Rustweek",
            "Een volledige week met hooguit 70 % van de belasting van de 3 weken ervoor, nadat die weken normaal waren. Een week zonder run telt niet: dat is een onderbreking. " +
                "De app herkent rustweken automatisch; controleer of ze overeenkomen met wat jij weet.",
            R,
        ),
        Term(
            "onderbreking", "Onderbreking",
            "Minstens 14 dagen zonder run, of twee weken na elkaar met minder dan 30 % van je gewone belasting. De oorzaak (blessure, ziekte, vakantie) kent de app niet.",
            R,
        ),
        Term(
            "eigen-niveau", "Efficiëntie tegenover je eigen niveau",
            "De efficiëntie (meter per hartslag) van een stabiele run als percentage verschil met je mediaan van de 90 dagen ervoor: +2 % betekent 2 % efficiënter dan gewoonlijk, -2 % betekent 2 % minder efficiënt. Zo verdwijnt de trage verandering van je conditie en blijft het effect van die dag over.",
            R,
        ),
        Term(
            "verband", "Verband, geen oorzaak",
            "Dat twee dingen samen voorkomen betekent niet dat het ene het andere veroorzaakt. Slaap, ziekte, stress, weer en andere trainingen spelen mee. " +
                "De app toont wat je geschiedenis laat zien, geen advies over hoeveel je moet trainen.",
            R,
        ),
        Term(
            "bewijs", "Sterk bewijs, indicatie, klein verschil of onvoldoende data",
            "De app oordeelt pas 'sterk bewijs' als er genoeg metingen zijn, het verschil groot genoeg is om ertoe te doen én een statistische toets (Welch t-test) " +
                "het verschil bevestigt. Zijn er te weinig metingen of is de spreiding te groot, dan blijft het bij 'indicatie'. 'Klein verschil, onder de drempel' betekent " +
                "dat de toets wel een verschil laat zien, maar dat het kleiner is dan de drempel die de app als betekenisvol beschouwt (0,5 SD voor de ochtendwaarden, " +
                "3 % voor de efficiëntie): dat is geen verbetering en geen achteruitgang. 'Geen verschil' betekent dat de data geen verschil laten zien dat boven het toeval " +
                "uitkomt, niet dat er zeker geen verschil is. Alleen als een equivalentietoets aantoont dat een waarde binnen je band blijft, " +
                "zegt de app dat je weer binnen je norm bent. Bij veel vergelijkingen tegelijk corrigeert de app voor toeval (Holm).",
            R,
        ),
    )

    val terms: Map<String, Term> = list.associateBy { it.key }
    fun forPage(page: String): List<Term> = list.filter { it.page == page }.sortedBy { it.title.lowercase() }
}

object LoadText {
    const val INTRO = "Hoeveel heb je getraind, hoe zwaar was dat voor jou en hoe staat je lichaam er nu voor? Deze pagina zet je belasting, je herstel en je " +
        "vermoeidheidssignalen naast elkaar, steeds vergeleken met je eigen geschiedenis. Klik op een ? voor uitleg bij een begrip."
    const val INTRO_RESPONSE = "Hoe reageerde je lichaam in de ochtenden na een training, een rustdag of een rustweek? Alles komt uit je eigen geschiedenis, met altijd het " +
        "aantal trainingen erbij. Waar er te weinig data is, zegt de pagina dat. De pagina wordt opnieuw berekend elke keer je ze opent of herlaadt, " +
        "met de data van dat moment: nieuwe runs en Garmin-data komen binnen via de dagelijkse synchronisatie (06:00) of je eigen synchronisatie."
    val SAFETY = RecoveryText.SAFETY +
        " Trainingsbelasting is geen rechtstreekse blessurevoorspelling: de app kent je blessureverleden, je techniek en het herstel per spier niet."
    const val ASSOCIATION = "Verband, geen oorzaak. Slaap, ziekte, stress, warmte en andere trainingen beïnvloeden deze waarden."
    const val COLOUR_LEGEND = "Kleur betekent afstand tot je eigen norm, niet goed of slecht."

    fun className(c: SessionClass) = c.label

    /**
     * One plain sentence about how much of the period the analysis actually saw. An unknown day is not a rest day, so
     * the reader must be able to see how many days are known before trusting a load verdict.
     */
    fun dataQuality(c: DayCoverage): String {
        val pct = c.coveragePct?.roundToInt()
        val head = "Datakwaliteit, afgelopen ${c.days} dagen: ${c.knownDays} van ${c.days} dagen bekend" +
            (pct?.let { " ($it % dekking)" } ?: "") + "."
        val parts = buildList {
            if (c.trainingDays > 0) add("${c.trainingDays} met training")
            if (c.otherActivityDays > 0) add("${c.otherActivityDays} met een andere activiteit")
            if (c.restDays > 0) add("${c.restDays} bekende rustdag${if (c.restDays == 1) "" else "en"}")
            if (c.unknownDays > 0) add("${c.unknownDays} onbekend")
        }
        val body = if (parts.isEmpty()) "" else " Waarvan ${parts.joinToString(", ")}."
        val note = if (c.unknownDays == 0) {
            " Elke dag is bekend, dus de belastingsanalyse ziet de volledige periode."
        } else {
            " De belastingsanalyse rekent alleen met de ${c.knownDays} bekende dagen; een onbekende dag telt nooit als rust of als 0."
        }
        val noLoad = if (c.activityWithoutLoadDays > 0) {
            " ${c.activityWithoutLoadDays} dag${if (c.activityWithoutLoadDays == 1) "" else "en"} met een activiteit heeft geen belasting " +
                "(geen hartslag) en telt daarom niet mee in de belastingssom."
        } else ""
        return head + body + note + noLoad
    }
}
