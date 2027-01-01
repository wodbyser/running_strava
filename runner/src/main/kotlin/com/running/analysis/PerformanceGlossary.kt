package com.running.analysis

import com.running.strava.analysis.TrainingAssessment

/** One explained term. Shown behind a "?" next to the term and in the full list at the bottom of the page. */
data class Term(val key: String, val title: String, val text: String, val page: String = "/performance")

/** Plain-language explanations for every term on the performance pages. */
object PerformanceGlossary {
    private val list = listOf(
        Term(
            "stabiele-run", "Stabiele run",
            "Een rustige duurloop die betrouwbaar genoeg is om met andere runs te vergelijken. Voorwaarden: geen interval, tempo of wedstrijd; " +
                "gemiddelde hartslag onder 85 % van je max; na de opwarming (eerste 10 minuten) minstens 30 minuten aan een gelijkmatig tempo; " +
                "hooguit 15 hoogtemeter per km; en minstens 90 % hartslagdekking. Alleen zulke runs gebruikt de app voor efficiëntie, drift en duurzaamheid.",
        ),
        Term(
            "ef", "Aerobe efficiëntie (EF)",
            "Hoeveel meter je aflegt per hartslag. 1,25 m betekent: elke hartslag brengt je gemiddeld 1,25 meter vooruit. " +
                "Loop je even snel met een lagere hartslag, of sneller met dezelfde hartslag, dan stijgt de EF. Een stijgende EF over weken wijst op een " +
                "sterkere aerobe basis. De app meet de EF alleen over het stabiele deel van een stabiele run (na de eerste 10 minuten).",
        ),
        Term(
            "zonegroep", "Zonegroep",
            "Runs worden alleen vergeleken met runs met een gelijkaardige gemiddelde hartslag: zone 1-2 (rustig), zone 3 (matig) of zone 4 en hoger (zwaar). " +
                "Bij een hogere hartslag loop je ook sneller, dus een EF uit zone 3 is niet te vergelijken met een EF uit zone 1-2.",
        ),
        Term(
            "periodes", "Periode tegenover periode",
            "De app vergelijkt de laatste X dagen (recent) met de X dagen daarvoor (ervoor). " +
                "'9 ervoor, 4 recent' betekent: 9 stabiele runs in de vorige periode en 4 in de recente periode. " +
                "Pas vanaf 5 runs in elke periode geeft de app een oordeel. Je kunt de lengte van de periodes per onderdeel aanpassen.",
        ),
        Term(
            "oordeel", "Sterk bewijs, indicatie, klein verschil, onvoldoende data",
            "Sterk bewijs: het verschil is groter dan de drempel (3 % voor EF), groter dan de normale schommeling tussen je runs én " +
                "statistisch aangetoond met een Welch t-test, met genoeg runs aan beide kanten. Indicatie: er lijkt een verschil, maar " +
                "er zijn te weinig runs of te veel schommeling om het 'aangetoond' te noemen. Klein verschil, onder de drempel: de toets " +
                "laat wel een verschil zien, maar het blijft onder de 3 %; de app noemt dat geen verbetering of verslechtering. Geen " +
                "verschil aangetoond: de verandering blijft binnen de band en de toets toont niets aan; dat is geen bewijs dat er niets " +
                "veranderde. Onvoldoende data: te weinig runs in een van beide periodes. Alle drempels zijn voorstellen van de app, niet " +
                "wetenschappelijk vastgelegd.",
        ),
        Term(
            "gap", "GAP (hellingsgecorrigeerd tempo)",
            "GAP staat voor Grade Adjusted Pace: het tempo dat je met dezelfde inspanning op vlak terrein zou lopen. Bergop kost meer energie, " +
                "dus daar is je GAP sneller dan je echte tempo; bergaf omgekeerd. Op vlak terrein zijn tempo en GAP bijna gelijk. " +
                "De app berekent dit zelf uit de hellingsdata (formule van Minetti, 2002); het is niet de GAP die Strava toont.",
        ),
        Term(
            "drift", "Hartslagdrift",
            "Hoeveel hoger je hartslag in de tweede helft van het stabiele deel lag dan in de eerste helft. Alleen berekend als je tempo in beide helften " +
                "gelijk bleef (binnen 5 %); anders zegt een hogere hartslag niets. Een kleine drift is normaal; warmte, vochttekort, vermoeidheid of een " +
                "minder sterke basis maken ze groter. Lager is gunstiger.",
        ),
        Term(
            "ontkoppeling", "Ontkoppeling (aerobic decoupling)",
            "Hoeveel minder meter per hartslag (EF) je in de tweede helft had dan in de eerste helft. Kijkt naar tempo én hartslag samen, dus werkt ook als " +
                "je tempo iets veranderde. Positief = in de tweede helft minder efficiënt. Coaches gebruiken vaak 5 % als vuistregel voor een goed " +
                "opgebouwde duurbasis; die grens is niet wetenschappelijk gevalideerd. Lager is gunstiger.",
        ),
        Term(
            "stroomdata", "Stroomdata (detailmetingen)",
            "De meetreeksen die Strava per run bewaart: elke seconde (of om de paar seconden) de tijd, afstand, hartslag, hoogte en cadans. " +
                "Zonder stroomdata kent de app alleen de totalen (afstand, tijd, gemiddelde hartslag) en kan ze niet zien wat er tijdens de run gebeurde. " +
                "Stroomdata worden apart opgehaald; oudere runs en handmatig ingevoerde runs hebben ze vaak niet.",
        ),
        Term(
            "hartslagdekking", "Hartslagdekking",
            "Welk deel van je bewegingstijd bruikbare hartslagmetingen heeft. Metingen vallen weg bij stilstand, bij gaten van meer dan 30 seconden, " +
                "bij onmogelijke waarden (onder 40 of boven 230 bpm) en als de hartslag lang op één waarde blijft hangen (sensoruitval). " +
                "Onder 90 % gebruikt de app de run niet voor hartslaganalyses.",
        ),
        Term(
            "zones", "Hartslagzones",
            "Vijf hartslagzones, van zone 1 (heel rustig) tot zone 5 (maximaal). De app gebruikt je Garmin-zones als die er zijn, anders een schatting " +
                "op basis van je geschatte maximale hartslag. Je huidige zones worden ook op oude runs toegepast, omdat de app niet weet wanneer je ze wijzigde.",
        ),
        Term(
            "intensiteit", "Makkelijk, matig, zwaar",
            "Een groepering van de tijd in zones: makkelijk = zone 1-2, matig = zone 3, zwaar = zone 4-5. Veel lopers trainen het grootste deel rustig " +
                "en een klein deel zwaar. De app legt geen ideale verdeling op.",
        ),
        Term(
            "mediaan", "Mediaan",
            "De middelste waarde als je alle waarden sorteert. Eén uitschieter (een slechte dag, een haperende hartslagband) verschuift de mediaan nauwelijks, " +
                "een gemiddelde wel. Daarom gebruikt de app vaak de mediaan.",
        ),
        Term(
            "cs", "Kritische snelheid",
            "Een schatting van het hoogste tempo dat je lang kunt volhouden, ongeveer het tempo van een wedstrijd van 30 tot 60 minuten. " +
                "Berekend uit je snelste 1, 3, 5 en 10 km van de gekozen periode, standaard de laatste 90 dagen (stukken van 3 tot 30 minuten). Het is geen lactaatdrempel. " +
                "Liep je die stukken niet voluit, dan ligt je echte kritische snelheid hoger.",
        ),
        Term(
            "d-prime", "D′ (reserve boven kritische snelheid)",
            "Hoeveel meter je sneller dan je kritische snelheid kunt lopen voor je leeg bent, bijvoorbeeld bij een eindsprint of een korte rep. " +
                "Een schatting die sterk schommelt; gebruik ze als grootteorde.",
        ),
        Term(
            "voorspellingsfout", "Voorspellingsfout van de kritische snelheid",
            "De app toetst de schatting achteraf: ze voorspelt elke latere snelste inspanning met alleen de gegevens van vóór die dag. " +
                "De voorspellingsfout is het verschil tussen die voorspelling en je werkelijke tijd, in procent. " +
                "De mediaan is maatgevend: één uitschieter vertekent het gemiddelde. Een kleine fout (mediaan hooguit " +
                "${com.running.strava.analysis.Format.decimal(com.running.strava.analysis.performance.CriticalSpeed.MAX_WALK_FORWARD_MEDIAN_PCT, 0)} %) " +
                "betekent dat de schatting bruikbaar is voor analyses; een grote fout of te weinig eerdere inspanningen betekent dat ze niet gebruikt wordt. " +
                "Een hoge R² alleen is daarvoor geen bewijs.",
        ),
        Term(
            "anker", "Anker",
            "Een snelste stuk over een vaste afstand (1, 3, 5 of 10 km) uit de gekozen periode (standaard 90 dagen). De app trekt een rechte lijn door deze punten " +
                "(afstand tegenover tijd); de helling van die lijn is je kritische snelheid. Een hoge R² alleen zegt weinig: de app toetst ook achteraf of het model " +
                "je latere tijden echt goed voorspelt (zie 'Voorspellingsfout van de kritische snelheid').",
        ),
        Term(
            "duurzaamheid", "Duurzaamheid",
            "Hoe goed je efficiëntie overeind blijft naarmate een lange run vordert. Na de opwarming wordt de run in blokken van 10 minuten verdeeld. " +
                "Het basisblok is minuut 20-30 wanneer de run lang genoeg is (minstens 75 minuten) en de hartslag betrouwbaar is; anders minuut 10-20. " +
                "Per blok berekent de app de EF als % van dat basisblok: 100 % = even efficiënt, 95 % = 5 % minder meter per hartslag. " +
                "Te korte runs of runs met te veel ontbrekende hartslag krijgen geen duurzaamheidscijfer; de app zegt dan waarom.",
        ),
        Term(
            "lange-run", "Lange run",
            "Een run die op Strava als lange duurloop gemarkeerd is, of die minstens 75 minuten duurt én 1,5 keer langer is dan je gewone run " +
                "(mediaan van de laatste 90 dagen). De app vergelijkt het laatste derde met het eerste derde (na de eerste 10 minuten).",
        ),
        Term(
            "opbouw", "Opbouw",
            "Het herkende schema van een intervaltraining, bv. 4 x 1000 m of 6 x 3:00. Alleen trainingen met dezelfde opbouw worden met elkaar vergeleken. " +
                "'Gemengd' betekent reps van verschillende lengte (bv. een piramide); die worden niet vergeleken.",
        ),
        Term(
            "verval", "Verval over de reps",
            "De trend van het reptempo over alle vergelijkbare reps samen, niet het verschil tussen de eerste en de laatste rep. " +
                "De app neemt de mediaan van de hellingen tussen elk paar reps, zodat één uitschieter het beeld niet bepaalt. " +
                "Positief = je werd trager (je zakte weg). Negatief = je liep sneller naar het einde toe.",
        ),
        Term(
            "spreiding", "Variatie (CV)",
            "De variatiecoëfficiënt van de reptempo's: standaardafwijking gedeeld door het gemiddelde tempo. " +
                "De app gebruikt per intervaltype eigen grenzen: korte snelheid (tot 2,5 % gelijk, tot 5 % aandachtspunt), " +
                "middellange intervallen (1,5 / 3 %) en lange tempo-intervallen (1,25 / 2,5 %). " +
                "Reps van een andere lengte (warming-up, cooling-down of onvolledig) tellen niet mee.",
        ),
        Term(
            "hr-stijging", "Hartslagverloop",
            "De trend van de gemiddelde hartslag over alle vergelijkbare reps, niet het verschil tussen de eerste en de laatste rep. " +
                "Een stijging is normaal: je hart werkt harder naarmate je vermoeider wordt. De app beoordeelt die apart van een tempoverval, " +
                "want bij korte reps loopt de hartslag achter op de inspanning.",
        ),
        Term(
            "hrr", "Hartslagherstel (HRR60)",
            "Hoeveel je hartslag daalt in de 60 seconden na het einde van een rep. De hartslag aan het einde is het gemiddelde van de laatste 30 seconden van de rep, " +
                "niet alleen de laatste 15 seconden; de piek in die 30 seconden bepaalt of de rep zwaar genoeg was. Een snellere daling gaat samen met een betere fitheid, " +
                "maar hangt sterk af van wat je in de rust doet; daarom worden stilstaan, wandelen en joggen apart gehouden. Metingen bij kou (<5 °C) worden aangeduid, " +
                "want kou kan je hartslag en het herstel drukken. Een negatieve waarde betekent dat je hartslag nog steeg (bij korte reps loopt de hartslag achter op de inspanning).",
        ),
        Term(
            "schommeling", "Schommeling weekafstand",
            "Hoeveel je wekelijkse kilometers van week tot week verschillen (standaardafwijking gedeeld door het gemiddelde). Rond 20 % = vrij constant; " +
                "50 % of meer = sterk wisselend, bv. door rustweken, pauzes of een wedstrijdperiode.",
        ),
        Term(
            "vermogen", "Loopvermogen",
            "Het vermogen in watt dat je horloge of voetsensor schat. Watt per hartslag: hoeveel vermogen je levert per hartslag (hoger = efficiënter). " +
                "Snelheid per watt: hoeveel snelheid je uit elke watt haalt. Alleen runs waarvan het apparaat zelf vermogen meet, tellen mee.",
        ),
        Term(
            "terrein", "Terreinklasse",
            "Op basis van de hoogtemeters per km: vlak (minder dan 5 m/km), glooiend (5 tot 15 m/km) of heuvelachtig (meer dan 15 m/km). " +
                "Bij ruizige hoogtedata gebruikt de app de opgeschoonde meting uit de hoogtestroom in plaats van het ruwe Strava-getal.",
        ),
        Term(
            "weer", "Weer en wind",
            "Het weer is een uurwaarde op het startpunt en startuur uit een extern weermodel (Open-Meteo), niet van een sensor aan de loper " +
                "en niet per plek langs de route. Het windeffect is een app-schatting: de windrichting en -snelheid worden per GPS-segment " +
                "langs je route gelegd en omgerekend naar een temponadeel of -voordeel. De formule telt alleen de tegenwindcomponent; " +
                "zijwind en windstoten worden niet in het tempoverschil verwerkt. De formule is een voorstel van de app, niet wetenschappelijk " +
                "gevalideerd. De app geeft daarom een betrouwbaarheid (redelijk, beperkt of laag): weinig of korte GPS-segmenten, een rechte " +
                "lijn van start naar einde, zijwind, windstoten of een lange training op één uurwaarde maken de schatting beperkt of onzeker. " +
                "Per interval krijgt elke rep een eigen schatting uit de GPS-route van die rep; het gemeten tempo en het windgecorrigeerde " +
                "tempo staan altijd apart.",
        ),
        Term(
            "ondergrond", "Ondergrond",
            "Waar je liep: weg, trail, gemengd of onbekend. De app gebruikt eerst je handmatige keuze, dan Strava sport_type TrailRun, " +
                "dan alleen betrouwbare kaartgegevens (OSM), en voor een nieuwe training zonder eigen bron je standaardkeuze uit Instellingen. " +
                "Los daarvan staat de technische moeilijkheid; die bepaalt of GAP mag. " +
                "Een gewone Strava Run betekent niet automatisch weg; een standaardkeuze is geen meting.",
        ),
        Term(
            "sessietype", "Sessietype",
            "De app herkent het soort training uit je rondes (laps): rustig, tempo, interval, strides of wedstrijd. Een herkenning, geen zekerheid; " +
                "markeer wedstrijden en lange duurlopen in Strava voor het beste resultaat.",
        ),
        Term(
            "soort", "Berekend, gemeten, app-schatting",
            "Gemeten: rechtstreeks door je horloge of Garmin vastgelegd. Berekend: uit je gemeten data afgeleid met een vaste formule. " +
                "App-schatting: een model of herkenning van de app, met meer onzekerheid (gestreepte rand).",
        ),
    )

    val terms: Map<String, Term> = list.associateBy { it.key }
    val all: List<Term> = list.sortedBy { it.title.lowercase() }
}

/** The few terms on the Herstel page that really need an explanation. */
object RecoveryGlossary {
    private const val PAGE = "/recovery"
    private val list = listOf(
        Term(
            "hrv", "HRV (hartslagvariabiliteit)",
            "Hoeveel de tijd tussen twee hartslagen varieert, gemeten tijdens je slaap. Het is een heel persoonlijke waarde: vergelijk ze alleen met " +
                "je eigen cijfers, niet met die van anderen. De app legt je HRV naast Garmins balansbereik van die nacht: binnen dat bereik is je HRV " +
                "zoals gewoonlijk voor jou, erbuiten wijkt ze af. Een waarde die dagenlang onder je bereik ligt, kan samengaan met vermoeidheid, ziekte, " +
                "stress of alcohol, maar is op zich geen goed of slecht teken.", PAGE,
        ),
        Term(
            "body-battery", "Body Battery",
            "Een getal van 0 tot 100 waarmee Garmin je energievoorraad schat, uit je hartslag, HRV, stress en slaap. 's Nachts laadt het op, " +
                "overdag loopt het leeg. Een schatting van Garmin, geen meting.", PAGE,
        ),
        Term(
            "stress", "Stress (Garmin)",
            "Garmin schat je stressniveau (0 tot 100) uit je hartslag en HRV op momenten dat je stilzit. Ook koffie, een training of ziek zijn " +
                "verhogen het; het meet dus niet alleen mentale stress.", PAGE,
        ),
        Term(
            "rusthartslag", "Rusthartslag",
            "Je hartslag in rust, zoals Garmin die 's nachts meet. De app vergelijkt hem met je eigen mediaan van de dagen ervoor. " +
                "Alleen een waarde boven die norm telt als afwijkend: een lagere rusthartslag is juist geen signaal.", PAGE,
        ),
        Term(
            "eigen-norm", "Eigen norm",
            "Wat normaal is voor jou: de mediaan van je eigen waarden over de dagen vóór de getoonde dag (standaard 28, aan te passen bovenaan de pagina). De groene band in de grafieken toont " +
                "dat normale bereik. Zo word je met jezelf vergeleken, niet met een tabel. HRV is de uitzondering: daarvoor geldt Garmins eigen balansbereik, dat Garmin zelf aanpast. " +
                "Bij rusthartslag en stress telt alleen de bovenkant van de band: lager is geen afwijking. Bij slaapduur en Body Battery telt alleen de onderkant: hoger is geen afwijking.", PAGE,
        ),
        Term(
            "sd", "SD (afwijking)",
            "Hoe ver een waarde van je eigen norm ligt, gemeten in je gewone schommeling van dag tot dag. 0 = precies je norm, onder 1,5 = binnen je " +
                "norm, 1,5 tot 2,5 = afwijkend, vanaf 2,5 = sterk afwijkend. Eén uitschieter in je geschiedenis verandert deze maat nauwelijks. " +
                "Bij HRV staat er geen SD maar een afstand tot Garmins bereik, met dezelfde twee stappen. Bij rusthartslag en stress telt alleen een afwijking omhoog, " +
                "bij slaapduur en Body Battery alleen een afwijking omlaag.", PAGE,
        ),
        Term(
            "slaaptekort", "Slaaptekort",
            "Hoeveel je de laatste 7 nachten samen korter sliep dan je doel. Een lange nacht maakt een korte nacht niet goed; die som staat apart als " +
                "netto saldo (alle nachten samen tegenover je doel).", PAGE,
        ),
        Term(
            "slaapfasen", "Slaapfasen en slaapcycli",
            "Een slaapcyclus duurt ongeveer 90 tot 110 minuten; een nacht heeft meestal 4 tot 6 cycli. Diepe slaap zit vooral in de eerste helft van de nacht, " +
                "REM vooral later. Garmin schat de fasen en levert de totalen per nacht, geen losse cycli. Gebruikelijk bij volwassenen: diep 15–20 %, licht 45–55 %, " +
                "REM 20–25 %, wakker in bed 5 % of minder. De analyse in de slaapkaart geeft een indicatieve score op basis van deze ranges en je eigen 28-daagse norm; " +
                "geen medische maat.", PAGE,
        ),
    )

    val terms: Map<String, Term> = list.associateBy { it.key }
    val all: List<Term> = list
}
