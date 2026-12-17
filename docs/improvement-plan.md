# Verbeterpunten voor Running Coach

> **Source of truth for active improvements.** This file is the only current list of improvements. The earlier
> reviews are frozen in [`archive/`](archive/README.md) (`archive/verbeterpunten.md`,
> `archive/improvement-proposals.md`); consult them only for detail on a specific item here.

## Wat er nog open is (bijgewerkt 16 december 2026)

Alles in dit document is gebouwd en gedocumenteerd, behalve deze punten. Elk statusblok hieronder zegt wat er wél
staat, wat ontbreekt en wat er moet gebeuren.

| Punt | Wat ontbreekt | Waar |
|---|---|---|
| GAP-gecorrigeerde EF in de vergelijkingen | Gebouwd achter de schakelaar "Terreinbewuste prestaties en wedstrijdpacing" (standaard uit), **niet gevalideerd**: de poort vindt meetfouten, maar kan niet aantonen dat de hoogte klopt (geen onafhankelijke hoogtebron). De schakelaar blijft uit | 1.6 |
| Trainingskalender | Gedaan (16 december 2026): maandkalender `/calendar` over dezelfde planrijen. Expliciet verplaatsen bestaat bewust niet (zie 2.5) | 2.5 |
| Hoogteverschillen in de wedstrijdpacing | Terreinbewuste lezing van afgelopen wedstrijden gebouwd (zelfde schakelaar), maar op de huidige historiek krijgt geen enkele wedstrijd ze (zie 1.6). Planning voor een toekomstige wedstrijd wacht op een parcoursprofiel, dat de app niet heeft | §4 |

De checklist in hoofdstuk 5 volgt dezelfde stand.

Ik heb beide documenten bekeken: de korte review en de technische versie
met concrete bestanden, regelnummers en voorgestelde oplossingen.

Mijn oordeel: **je Running Coach heeft meer baat bij betere
interpretatie van bestaande data dan bij nog meer berekeningen,
grafieken of AI-functionaliteit.**

De basis is namelijk al behoorlijk sterk. Je gebruikt onder andere
medianen/MAD, walk-forward-validatie, permutation tests en een bevroren
wedstrijdvoorspellingslog. Ik zou die fundamenten behouden.

Wat ik vooral zou verbeteren, zijn drie zaken:

1.  De app moet betrouwbaarder bepalen wat je trainingsdata werkelijk
    betekent.
2.  De app moet betere conclusies trekken en duidelijker aangeven
    hoeveel vertrouwen je daarin mag hebben.
3.  De frontend moet veel sneller antwoord geven op de vraag: *wat
    betekent dit voor mijn training vandaag en de komende dagen?*

Hieronder staat mijn eigen prioriteitenlijst. Ik maak bewust onderscheid
tussen veranderingen die de werking verbeteren en veranderingen die
vooral de presentatie verbeteren.

# 1. Mijn belangrijkste functionele verbeteringen

## 1.1. Maak ontbrekende data expliciet: rust is niet hetzelfde als onbekend

**Zeer hoge prioriteit --- Algoritme**

**Status: geïmplementeerd (2 december 2026).** Elke dag krijgt nu een expliciete `DayStatus` (`TRAINING`,
`OTHER_ACTIVITY`, `REST`, `UNKNOWN`) in `core/.../load/Load.kt`. `DailyLoad.build` kent die status toe op basis van
de sessies en van de dagen waarop de watch gedragen was (een Garmin-dagrij met een echte waarde voor HRV, slaap,
rusthartslag, Body Battery of stress). Bewijs vanaf de eerste Garmin-dag; daarvoor blijft de oude regel staan, zodat
een Garmin-sync die maar enkele maanden teruggaat de oudere geschiedenis niet onbekend maakt. Een andere sport en een
Garmin-only activiteit zijn nooit rust.

-   `REST` is een echte 0; `UNKNOWN` is `null` en telt nergens als 0.
-   Acute window: elke dag moet bekend zijn. Chronische average: som van de bekende dagen gedeeld door het aantal
    bekende dagen (`sumKnown / knownDays × 7`), niet meer door 28.
-   EWMA (fitness/vermoeidheid) houdt een onbekende dag op de vorige waarde in plaats van te laten zakken.
-   Deloaddetectie, trainingsonderbrekingen, reactie op trainingen en detraining slaan onbekende dagen over; een
    onbekende dag kan dus geen "rustweek" of "onderbreking" meer worden.
-   Datadekking staat op `/load` (hero + sectie "Hoe compleet is de data en wat telt mee?") en op `/load/response`:
    "Datakwaliteit, afgelopen 28 dagen: 24 van 28 dagen bekend (86 % dekking). Waarvan ... 4 onbekend. De
    belastingsanalyse rekent alleen met de 24 bekende dagen; een onbekende dag telt nooit als rust of als 0."
-   Algoritmeversie `load-v2` (inmiddels `load-v3`); core- en runner-tests groen, inclusief nieuwe tests voor de
    dagstatus, de dekking, de chronic-deler, de EWMA en de onderbrekingsdetectie.

**Gecontroleerd op echte data (16 december 2026):** in Postgres staan 728 Garmin-dagrijen van 19 december 2024 tot en
met 16 december 2026 zonder gaten. `/load` en `/load/response` tonen voor de laatste 28 dagen 28 van 28 dagen bekend
(100 % dekking: 17 met training, 4 met een andere activiteit en 7 bekende rustdagen) en de tijdlijn (met `chart=184`)
bevat geen onbekende dag. Omdat er op en na de eerste Garmin-dag geen `UNKNOWN`-dagen zijn, verandert er op de huidige
geschiedenis geen enkele dag of oordeel ten opzichte van de oude regel: de grijze dagen zijn afwezig en de chronische
deler is op elke dag gelijk. Vóór 19 december 2024 blijft de oude regel gelden.

Dit vind ik misschien wel de belangrijkste verbetering van de volledige
applicatie.

Momenteel kan een dag zonder geregistreerde training als rustdag worden
beschouwd. Maar er zijn verschillende mogelijkheden:

-   Je hebt bewust gerust.
-   Je hebt een training gedaan, maar die is niet gesynchroniseerd.
-   Je hebt je Garmin niet gedragen.
-   De Garmin-data is onvolledig.
-   Je hebt een andere sport gedaan.

Dat zijn statistisch totaal verschillende situaties.

**Mijn voorstel: introduceer een expliciete dagstatus.**

  Status             Betekenis                Effect op berekeningen
  ------------------ ------------------------ -------------------------
  `REST`             Bekende rustdag          Trainingsbelasting = 0
  `TRAINING`         Training geregistreerd   Werkelijke belasting
  `UNKNOWN`          Onvoldoende gegevens     Niet meetellen als nul
  `OTHER_ACTIVITY`   Andere activiteit        Afzonderlijk behandelen

Dit moet doorwerken in:

-   Acute en chronische belasting.
-   Fitness- en vermoeidheidsmodellen.
-   Deloaddetectie.
-   Trainingsonderbrekingen.
-   Reactie op trainingen.
-   Voorspellingen van detraining.

Ik zou bovendien een datadekking tonen, bijvoorbeeld:

**Datakwaliteit --- afgelopen 28 dagen**

-   24/28 bekende dagen --- 86% dekking.
-   4 dagen onbekend.
-   Belastingsanalyse gebaseerd op 24 bekende dagen. Vier dagen zijn
    niet geïnterpreteerd als rust.

Dit voorkomt dat je app conclusies trekt op basis van informatie die ze
eigenlijk niet heeft.

## 1.2. Maak alle statistische definities centraal

**Zeer hoge prioriteit --- Architectuur + algoritme**

**Status: geïmplementeerd (2 december 2026).** Elke definitie bestaat nu één keer in `core`; pagina's en services
vragen die laag en vergelijken niet meer met eigen drempels of kiezen niet meer zelf een bron. Er is geen
`RunningMetricsService` met exact die interface gekomen: de concepten staan bij hun eigen domein, met dezelfde
bedoeling.

| Concept | Eén bron | Gebruikers |
|---|---|---|
| Max HR | `HrZones.resolveMaxHr` (+ `garminSetting`): Garmin-instelling (hardlopen vóór standaard) wint, anders de p95-schatting over 12 maanden | Coach, Race, Performance, periodevergelijking, AI-prompt, Belasting (referentie én zoneset), Training beoordelen |
| HRV | `HrvClassifier`: Garmin's balanced range eerst, eigen mediaan als fallback; sustained 5 van 7 dagen | Herstel (dag en periode), Belasting (signalen en dagelijkse historie) |
| Gelijkmatigheid (duurloop) | `Evenness`: (traagste − snelste) / gemiddelde × 100; 8/15 %, minstens 3 segmenten | Training beoordelen, stabiele run, vergelijkingspagina, alle uitleg en glossaria |
| Intervaluitvoering | `IntervalAnalysis`: variatiecoëfficiënt van de reptempo's, robuuste fade (Theil-Sen) over alle vergelijkbare reps, hartslagverloop apart, grenzen per intervaltype (kort / VO2max / tempo), alleen de grootste groep reps van dezelfde lengte | Training beoordelen, Performance, runvergelijking, AI-prompt, alle uitleg en glossaria |
| Vergelijkbaarheid | `ComparableRuns.eligible` (geen handmatige of geflagde runs) plus één set marges (`MAX_DISTANCE_RATIO`, `TEMP_DIFF_C`) | Performance, "Vergelijkbare runs", vergelijkingspagina |
| EF | `EfficiencyFactor.pooled`, ook voor de hele-run-EF in de vergelijking; `EfVerdict` blijft de enige verdictengine | Performance, periodevergelijking, runvergelijking |
| Harde sessie | `SessionClass.hardByClass` / `toSessionClass` en `HardSession.isHard` (klasse, of TRIMP boven p90 van 180 dagen) | Belasting, load-context van Training beoordelen |
| Wedstrijdankers | `HrZones.isHardEffort` (85 % van max) | Coach, Race, periodevergelijking |

Beslissingen die hierbij horen:

-   **Max HR:** de Garmin-instelling is leidend waar ze bestaat; de p95-schatting is alleen de fallback. Zo gebruikt
    geen enkele pagina meer een andere maximale hartslag dan een andere.
-   **HRV:** de Garmin balanced range beslist op elke pagina, dus ook op Belasting. Dat breidt de beslissing van
    15 november 2026 (Herstel) uit; de eigen mediaan blijft de gedocumenteerde fallback voor oudere rijen zonder range.
-   **EF:** per run en gepoold blijven twee aggregaties van dezelfde EF; er is geen tweede verdict naast `EfVerdict`.
-   **Intervalanalyse (afwijking van §4):** voor duurlopen blijft de spreidingsmaat van `Evenness` leidend (3/6 %); de
    variatiecoëfficiënt wordt daar niet meer aan de gebruiker getoond. Voor intervallen is de CV juist teruggebracht
    (§1.9, 5 december 2026), maar op één plek: `IntervalAnalysis` bepaalt de CV, de robuuste fade, het hartslagverloop
    en de grenzen per intervaltype. De ratingpagina, de performancepagina en de runvergelijking vragen diezelfde
    berekening; geen enkele pagina heeft nog een eigen reptempo-drempel.
-   **Segmenten:** de rating gebruikt rondes, de stream-pagina's 5-minutenblokken. Formule en drempels zijn identiek;
    dat verschil staat expliciet in `Evenness` en in de uitleg op de pagina's.
-   **Bewijs:** `CentralDefinitionsTest` laat zien dat dezelfde HRV-nacht op Herstel en Belasting dezelfde band geeft,
    dat de evenness-drempels één set zijn en dat Garmin's max HR overal wint. `AGENTS.md` legt de regel vast; core- en
    runner-tests groen (851 tests, 0 failures).

Het instellingenscherm dat dit punt nog miste, is er sinds 11 december 2026: `/physiology` laat max HR, rusthartslag, de lactaatdrempel en de
kritische snelheid zien en overschrijven, met per waarde bron, datum, betrouwbaarheid en of ze automatisch of handmatig
is (zie 2.4). Elke pagina vraagt die waarde via `Physiology`. Er is hier dus niets meer open.

Een probleem dat ik in de review meerdere keren terugzie: dezelfde
eigenschap wordt op verschillende pagina's anders berekend.

Voorbeelden:

-   HRV wordt op Herstel anders beoordeeld dan op Belasting.
-   Een gelijkmatige training heeft twee verschillende definities.
-   Vergelijkbare trainingen worden niet op alle pagina's op dezelfde
    manier geselecteerd.
-   De ene pagina gebruikt een historische maximale hartslag, de andere
    de huidige.

Dit is een probleem dat je niet oplost door de teksten of frontend aan
te passen.

**Mijn voorstel: één centrale definitie per concept.**

Bijvoorbeeld:

``` kotlin
interface RunningMetricsService {
    fun calculateEfficiency(run: Run): EfficiencyResult
    fun calculateEvenness(run: Run): EvennessResult
    fun calculateComparableRuns(
        runs: List<Run>
    ): List<Run>
    fun classifyHrv(
        value: Double,
        baseline: HrvBaseline
    ): HrvClassification
}
```

De concrete implementatie mag uiteraard anders zijn, maar het principe
is belangrijk: pagina's mogen niet zelf opnieuw bepalen wat bijvoorbeeld
een afwijkende HRV of gelijkmatige training is.

Ik zou dit ook toepassen op:

-   Max HR.
-   Trainingsbelasting.
-   EF en GAP-EF.
-   Herstelclassificaties.
-   Wedstrijdankers.

Het resultaat: één berekening, één betekenis en overal dezelfde
conclusie.

## 1.3. Voeg betrouwbaarheid en onzekerheid toe aan conclusies

**Zeer hoge prioriteit --- Algoritme**

**Status: geïmplementeerd (3 december 2026; vijfde klasse 16 december 2026).** Er is één laag in `core` die alle
conclusies classificeert: `com.running.evidence` met `Evidence` (de vijf klassen), `Conclusions` (de regels),
`EvidenceStats` (de statistiek) en `EvidenceText` (de ene formulering per klasse). Geen enkele pagina of service
verzint nog een eigen drempel of vertrouwenswoord.

-   `EvidenceStats` rekent met een echte t-verdeling (onvolledige bètafunctie), dus de p-waarden zijn
    geen normaalbenadering. Welch t-test met Welch-Satterthwaite-vrijheidsgraden, Hedges' g (met
    kleine-steekproefcorrectie), TOST-equivalentietoets (twee groepen en één groep) en Holm-correctie.
-   `EfVerdict` (rustige lopen en intervallen, ook op `/performance` en `/compare`): sterk bewijs pas bij
    minstens 5 sessies per periode, een verschil van meer dan ±3 % én een significante Welch-toets.
    Drie tegen drie is dus altijd een indicatie, hoe strak de getallen ook lijken. Binnen de band is
    "geen verschil aangetoond"; alleen als de equivalentietoets de band bevestigt, zegt de pagina dat
    expliciet ("aangetoond binnen de band").
-   `DifferenceTrend` (ontkoppeling, hartslagdrift, duurzaamheid) gebruikt dezelfde laag op een absolute
    schaal. `Direction.STABLE` heet nu "geen verschil aangetoond" en `UNCERTAIN` "indicatie".
-   Reactie op trainingen: `MorningStat`, `RestChange` en `FatigueGroup` krijgen een `evidence`-klasse
    naast hun marge, met de p-waarde en (waar zinvol) Hedges' g. De tabellen en grafiektooltips tonen
    de klasse in plaats van "duidelijk verschil".
-   `/load/response` bevindingen: elke getoonde toets is kandidaat en Holm corrigeert over de hele
    familie (alle cellen, plus de blok- en vertragingsanalyse). Alleen wat de correctie doorstaat
    komt bovenaan; de kop zegt dan ook "De sterkste bevindingen" of "Geen bevinding die de correctie
    doorstaat".
-   `BlockEffect` (welk soort training voorspelt de efficiëntie erna) corrigeert de drie soorten samen
    met Holm en gebruikt een partiële rangcorrelatie (de efficiëntie van het blok zelf eruit), zodat
    regressie naar het gemiddelde geen "verband" meer oplevert. De vertragingsanalyse haalt haar
    p-waarde uit de permutatieverdeling van de sterkste correlatie.
-   "Terug binnen je norm" na een training: `RecoveryTime` gebruikt nu een equivalentietoets (TOST,
    marge ±0,5 SD) en eist minstens 15 losstaande trainingen met zowel HRV als rusthartslag
    (`minRecoveryEquivalence`). Geen bewijs voor een afwijking is niet genoeg; bij te weinig metingen
    zegt de pagina "onvoldoende data" en valt `SessionReadiness` terug op de vaste 2/3 dagen.
-   De taper-correlatie op de wedstrijdpagina krijgt dezelfde klassen en een permutatie-p.
-   Uitleg in gewone taal: het begrip "bewijs" staat in de begrippenlijst (sterk bewijs, indicatie, klein verschil
    onder de drempel, geen verschil, onvoldoende data, Holm, TOST). De waarschuwing "Verband, geen oorzaak." blijft.
-   De kop van `/compare` laat een indicatie niet meer verdwijnen achter een "geen verschil" aan de
    andere kant; de woordenlijst van `/performance` en `/compare` ("Gunstig, stabiel, onzeker") is
    herschreven naar de vier klassen, zodat de uitleg bij het cijfer hetzelfde zegt als de pagina.

**Vijfde klasse: een verschil onder de drempel (16 december 2026).** Een significante toets onder de
relevantiedrempel heette "geen verschil aangetoond", en dat was te streng: er ís een verschil, alleen te klein om
"verbeterd" of "verslechterd" te noemen. De statistiek is niet veranderd (Welch, Hedges' g, TOST, Holm en alle
minimum-aantallen en drempels blijven gelijk); alleen de classificatie en de tekst zijn uitgebreid. De regel in
`Conclusions.classify`, in deze volgorde:

1.  significant, op of boven de drempel, minstens 5 per kant en |g| ≥ 0,2 → **sterk bewijs**;
2.  op of boven de drempel zonder die steun → **indicatie**;
3.  bevestigt de equivalentietoets (TOST) dat het verschil binnen de band blijft → **geen verschil**, met
    `equivalent = true`; dat is de enige bevestigende "binnen je norm"-claim;
4.  significant, maar onder de drempel en zonder bevestigde band → **klein verschil, onder de drempel**
    (`Evidence.BELOW_THRESHOLD`): meetbaar, geen verbetering of achteruitgang, en een betekenisvol verschil is met
    deze data ook niet uit te sluiten;
5.  al het andere → **geen verschil aangetoond**: de data laten geen verschil zien dat boven het toeval uitkomt, en
    dat is geen bewijs dat er niets veranderde.

Een positieve puntschatting wordt dus nooit als verbetering gelezen, een niet-significante toets nooit als
gelijkwaardigheid. `Conclusion` draagt de drempel mee (`meaningful`, en `meaningfulPct` waar de pagina procenten
toont), zodat "onder de drempel" overal hetzelfde getal noemt. `EvidenceText` schrijft de vijf klassen één keer uit,
inclusief de vraag of de onzekerheidsmarge over de drempel heen reikt (`EvidenceText.intervalCrossesThreshold`).

Doorgetrokken naar de pagina's: `EfVerdict.Status.BELOW_THRESHOLD` (en dus `/performance`, `/compare`, `/blocks`),
`Direction.BELOW_THRESHOLD` (`DifferenceTrend` voor drift, ontkoppeling en duurzaamheid, plus de conditie-indicator),
de `FatigueGroup`-tabel en de ochtend- en herstelcellen op `/load/response`, de patronen op `/patterns`, de
AI-promptregel en de begrippenlijsten van `/load/response`, `/performance`, `/compare` en `/patterns`. Op
`/load/response` staat de marge erbij: reikt die over de drempel, dan zegt de cel dat een betekenisvol verschil niet
uit te sluiten is. `/deviations` is niet gewijzigd: die pagina toont alleen afwijkingen die de drempel al passeren.
Nieuwe tests in `ConclusionsTest` dekken +2,9 % met te weinig metingen (onvoldoende data), +2,9 % met genoeg
metingen (klein verschil), +3,5 % met te weinig metingen, een betekenisvol én bevestigd verschil (sterk bewijs), een
bevestigde band via TOST, ontbrekende waarnemingen, en het geval van 3 december 2026 (+2,9 %, marge +2,1 tot +4,5 %,
n = 70). `ModelsTest` en `SteadyAndDriftTest` zijn bijgewerkt: +2,5 % met vijf sessies heet nu "klein verschil"
(geen "geen verschil"), en een consistente +0,5 bij een drempel van 1,0 blijft "geen verschil" omdat de
equivalentietoets daar de band wél bevestigt. Core- en runner-tests groen.
-   Tests: nieuw `EvidenceStatsTest` en `ConclusionsTest` (t-verdeling, Hedges' g, Holm, TOST, de vier
    klassen, 3 tegen 3 = indicatie); `ModelsTest`, `ResponseTest` en `LoadControllerTest` bijgewerkt.
    Core- en runner-tests groen.

Gecontroleerd op de echte database: de oude commit (`fb6da83`) en de nieuwe code draaiden naast elkaar
tegen dezelfde Postgres, waarna de tekst van `/performance`, `/compare`, `/load/response`, `/blocks` en
`/race/history` regel per regel is vergeleken. De cijfers bleven gelijk, de oordelen niet: op `/compare`
werd "Intervallen sneller bij dezelfde hartslag" een indicatie, de hersteltijd vraagt nu 15 ochtenden in
plaats van 8, en de kop van `/load/response` toont na de Holm-correctie andere bevindingen (HRV na een
rustdag en na een zware training, en de vertraging van 2 weken). De visuele controle in een browser
(`ui-guidelines.md` §7) is op 16 december 2026 alsnog uitgevoerd op `/performance`, `/compare`, `/load/response`,
`/blocks` en `/race/history`, op 1280 en 375 px in licht en donker; de pagina's en oordelen renderen correct.

**Besluit (16 december 2026): een eigen woord, geen andere statistiek.** Op `/load/response` heette +2,1 %
efficiëntie bij "alle herstelwaarden binnen je norm" (marge +0,5 tot +3,4 %, n = 119) "geen verschil aangetoond",
omdat de app 3 % als grens voor "betekenisvol" gebruikt; bij de controle van 3 december 2026 was dat +2,9 % (marge
+2,1 tot +4,5 %, n = 70). Zo'n geval heeft nu een eigen klasse: **klein verschil, onder de drempel**. De puntschatting
en de marge blijven staan; de cel zegt erbij of een betekenisvol verschil met deze data uit te sluiten is (bij +2,1 tot
+4,5 % niet). Alleen wanneer de equivalentietoets de band bevestigt, zegt de app "aangetoond binnen de band". Zie de
uitwerking hierboven.

Ik vind dit een van de interessantste verbeteringen die je kunt maken.

Je app geeft momenteel op bepaalde plaatsen een conclusie zoals:

-   Verbeterd.
-   Verslechterd.
-   Afwijkend.
-   Duidelijk verband.
-   Terug binnen je norm.

Maar die conclusies kunnen gebaseerd zijn op heel weinig observaties.

Een voorbeeld:

Je hebt drie intervaltrainingen in periode A en drie in periode B. De
gemiddelde intervalprestatie stijgt met 2%.

Is je conditie verbeterd? Misschien. Maar drie trainingen zijn
onvoldoende om dat met zekerheid te stellen.

Ik zou een uniform classificatiesysteem introduceren:

  -----------------------------------------------------------------------
  Classificatie                       Betekenis
  ----------------------------------- -----------------------------------
  **Sterk bewijs --- Verbetering      Voldoende observaties en een
  aangetoond**                        robuust statistisch verschil.

  **Indicatie --- Mogelijke           Positieve trend, maar nog
  verbetering**                       onvoldoende bewijs.

  **Onvoldoende data --- Geen         Te weinig metingen of onvoldoende
  betrouwbare conclusie**             datakwaliteit.

  **Geen verschil --- Geen            De beschikbare data ondersteunt
  betekenisvolle verandering          geen duidelijke verandering.
  aangetoond**                        
  -----------------------------------------------------------------------

Belangrijk: geen statistisch significant verschil betekent niet
automatisch dat er geen verschil bestaat.

Ik zou hiervoor:

-   Welch t-test met correcte vrijheidsgraden gebruiken waar de aannames
    passen.
-   Minimale steekproefgroottes hanteren.
-   Effectgroottes tonen.
-   Multiple-testing-correctie toepassen bij grote groepen analyses.
-   Equivalence testing gebruiken wanneer je daadwerkelijk wilt
    besluiten dat iets terug binnen de norm is.

Vooral dat laatste vind ik belangrijk. Je mag niet besluiten dat iemand
hersteld is enkel omdat je geen afwijking meer kunt aantonen.

## 1.4. Verbeter het wedstrijdvoorspellingsmodel

**Status: geïmplementeerd (4 december 2026) als `race-v4`.** De vier punten zijn gebouwd, maar steeds achter een poort: alleen wat de
bestaande walk-forward-validatie op je eigen wegwedstrijden echt beter maakt, wordt gebruikt. De volledige onderbouwing, formules en
drempels staan in `docs/archive/garmin-phase-5-design.md` sectie 14.

**Wat de validatie zei** (11 wegwedstrijden, elke wedstrijd voorspeld uit alleen oudere ankers; gemiddelde absolute fout van de
tijdvoorspelling):

| Variant | Gemiddelde fout |
|---|---|
| race-v3 (gewone mediaan, vaste 1,06) | 6,15 % |
| alleen dubbele ankers eruit | 6,27 % |
| **recency, halfwaardetijd 42 dagen** | **5,01 %** |
| recency, halfwaardetijd 60 / 90 / 120 dagen | ~5,1 % |
| recency + persoonlijke exponent | 5,3 % |

-   **Recency** (`w = e^(−leeftijd/42)`, leeftijd in dagen) is de enige duidelijke winnaar en staat daarom aan. De app gebruikt hem alleen
    als hij op jouw eigen races opnieuw wint: minstens 6 wegwedstrijden en een strikt lagere fout dan de gewone mediaan. Op een kleine
    dataset blijft dus de gewone mediaan gelden.
-   **Dubbele ankers** zijn altijd weg: het beste stuk per standaardafstand komt alleen uit trainingen, dus een wedstrijd is nooit ook
    zijn eigen beste segment. Een langzamer trainingselement kan wel het tweede anker zijn. Dit is een correctheidfix, geen accuratesse-winst.
-   **Persoonlijke exponent** wordt alleen gefit bij minstens 5 wegwedstrijden in het laatste jaar, minstens 3 bruikbare paren over een
    afstandsverhouding van 1,5× en een spanne van 1,8×. Hij wordt recency-gewogen (halfwaardetijd 120 dagen), naar 1,06 geschaald en
    begrensd op 1,06–1,12, en pas gebruikt als hij walk-forward minstens 2 % beter is. Op jouw data nu: 4 wedstrijden in het laatste jaar
    (5 paren), dus **1,06 blijft**.
-   **Marges per afstand**: de eigen fouten van wedstrijden binnen 1,5× de doeldatum, 10 % trim per kant. Minder dan 3 vergelijkbare
    races: alle fouten, verbreed met 1 % per verdubbeling van het afstandsverschil. Minder dan 5 races in totaal: alleen de ankerspreiding,
    zoals in race-v3. De voorspelling valt altijd binnen de band.
-   **Wat je ziet**: onder elke tijd staat de basis van de band, het aantal eerdere wedstrijden, het aantal bruikbare ankers en hoeveel
    daarvan wedstrijden zijn, plus de recentste wedstrijd. Daaronder staat het model met de walk-forward-vergelijking ("op je 11 eerdere
    wegwedstrijden zat die methode gemiddeld 5,0 % ernaast, de gewone mediaan 6,1 %") en waarom de exponent wel of niet persoonlijk is.

**Wat het nu oplevert** (jouw data, 4 december 2026): 5 km 19:20 (16:50–19:30, 2 ankers, 0 wedstrijden), 10 km 40:15 (39:30–40:15,
4 ankers, 1 wedstrijd), halve marathon 1:29:00 (1:15:00–1:29:00, 3 ankers, 1 wedstrijd), marathon 3:06:00 (2:40:00–3:09:00, 2 ankers,
1 wedstrijd).

**Beperkingen, bewust niet verstopt:**

-   De steekproef is klein: 4 wedstrijden in de band 7–15 km, 5 in 15–30 km en geen in 30–50 km. De recency-winst is daarom in absolute
    zin zwak bewijs; de pagina toont de vergelijking in plaats van "beter model" te beweren.
-   De bandbreedte per afstand is **niet** walk-forward gevalideerd als accuratesseclaim. Ze verandert de betekenis van de band (eigen
    fouten op vergelijkbare afstanden in plaats van één gepoolde band); dat is een constructiekeuze, geen model dat op 11 races "beter" kan zijn.
-   5 km en marathon delen nog deels dezelfde verzamelde fouten, alleen gescheiden door de afstandsverbreding. Meer 5 km-wedstrijden en een
    eerste marathon zullen ze verder uit elkaar trekken. Open punt: een band die 2 vergelijkbare races gebruikt met een expliciete
    klein-steekproefverbreding.

**Technisch:** core `RaceModel`/`ModelChoice`/`RaceModelFitter` (`race/Model.kt`), recency in `RacePredictor`, `ageDays` en de-duplicatie in
`Anchors`, `Accuracy.distanceRange`/`RangeBasis`; runner past het model per referentiedatum toe (overzicht, grafiek, fitheid, historie,
dagelijkse log), `RacePage`/`race.html` tonen model en ankertellingen, glossary bijgewerkt, `garmin.race.*` uitgebreid. Algoritmeversie
`race-v4`; core- en runner-tests groen, inclusief nieuwe tests voor de-duplicatie, de gewogen mediaan, de exponentfit en de poorten, en de
band per afstand.

**Hoge prioriteit --- Algoritme**

Hier zou ik behoorlijk wat werk in investeren.

Je wedstrijdvoorspelling is een van de meest waardevolle onderdelen van
een Running Coach. Maar de huidige aanpak heeft een aantal beperkingen.

Ik zou vier zaken veranderen:

**1. Recency weighting**

Een wedstrijd van vorige week moet meer gewicht krijgen dan een
wedstrijd van zes maanden geleden.

Bijvoorbeeld:

\[ w = e\^{-age/42} \]

Hierbij is `age` het aantal dagen sinds de wedstrijd.

**2. Dubbele wedstrijdankers verwijderen**

Een wedstrijd mag niet zowel als wedstrijdresultaat als beste segment
van dezelfde training meetellen.

**3. Persoonlijke Riegel-exponent**

Momenteel gebruik je een vaste exponent van 1.06.

Maar iemand die relatief sterk is op korte afstanden heeft een ander
uithoudingsprofiel dan iemand die vooral sterk is op lange afstanden.

Ik zou bij voldoende wedstrijdresultaten een persoonlijke exponent
fitten. Bij onvoldoende data blijft de standaardrange van 1.06--1.12
behouden.

**4. Betere onzekerheidsmarges**

Een voorspelling voor 5 km en een voorspelling voor een marathon mogen
niet dezelfde foutmarge gebruiken.

Toon bovendien hoeveel bruikbare wedstrijdankers de voorspelling
ondersteunen.

Voorbeeld van een verbeterde wedstrijdvoorspelling --- illustratieve
waarden, geen berekening uit jouw wedstrijddata:

-   Geschatte 5 km: **19:15**
-   Voorspellingsrange: **18:55--19:40**
-   Onderliggende ankers: 5
-   Recentste wedstrijd: 12 dagen geleden
-   Model: persoonlijk gekalibreerd

Ik zou dit wel pas implementeren wanneer je het via je bestaande
walk-forward-validatie kunt aantonen dat het model daadwerkelijk beter
voorspelt. Een complexer model is niet automatisch een beter model.

## 1.5. Maak trainingsbelasting persoonlijker

**Middel-hoge prioriteit --- Algoritme**

**Status: geïmplementeerd (7 december 2026) als `load-v3`.** Alle zes voorstellen en de componentsplitsing zijn gebouwd, met
één afwijking: de acute/chronic-vergelijking gebruikt de niet-overlappende baseline en geen EWMA (onderbouwing hieronder).
De cijfers komen uit een analyse op de eigen database (620 activiteiten, 441 gekoppelde runs), vóór de implementatie.

**Max-HR-schatting.** Hier is niets aan de berekening veranderd, omdat ze al doet wat het voorstel vraagt: de schatting is de
p95 (nearest rank) van de runmaxima van de laatste 12 maanden, dus vanaf 20 runs kan de hoogste 5 % de schatting niet meer
zetten. Alleen de uitleg en de tests zijn aangescherpt (een test legt nu vast dat één uitschieter de zones niet meer kan
verschuiven). Op jouw data: p95 = 194 (196 over 12 maanden) en de Garmin-instelling 197 wint toch, dus je zones veranderen niet.
Een duurdere variant op de volgehouden max (≥ 10 s uit de streams) gaf p95 = 194 en verlaagde alleen de absolute top
(208 → 203): de p95 vangt een uitschieter dus al af, en daarom is die variant niet gebouwd.

**TRIMP-coëfficiënt.** De coëfficiënt blijft standaard 1,92 (en blijft instelbaar via `garmin.load.trimp-coefficient`). De app
fitt nu zelf, op de hartslag per seconde van je eigen runs, welke b het best bij je Garmin-belasting past (`TrimpCalibration`,
grid search 1,40-2,80 met een vrije schaal- en duurterm, minstens 30 runs met een Garmin-belasting) en toont de uitkomst op
`/load` als **suggestie**. Op jouw data (441 runs) loopt die fit tegen de bovengrens aan: Garmin weegt hoge intensiteit nog
sterker dan Banister met 1,92. De pagina zegt dat ook zo - een grens, geen waarde om over te nemen - want Garmin's formule is
onbekend en zijn belasting is zelf een schatting. Er wordt dus niets stil toegepast.

**Zware training.** Naast de klasse (tempo, interval, wedstrijd) en de p90-regel geldt nu: een training met een hoge belasting is
pas zwaar als minstens 20 % van de gemeten tijd in zone 4-5 lag (`minHardShare`). Zonder zonedata blijft de p90-regel alleen
gelden, want dan is niet te zien hoe de tijd is besteed. Op jouw data werden 64 runs door de p90-regel zwaar genoemd; 26 daarvan
hadden minder dan 20 % harde tijd (24 ervan ≥ 90 min met 0-14 % hard). De nieuwe regel houdt 38 zware trainingen over, en een
lange duurloop met een echt hard blok blijft zwaar.

**Acute tegen chronic.** De laatste 7 dagen worden vergeleken met de 4 weken die **vóór** die 7 dagen eindigen, zodat de twee
periodes geen dag delen. Een overlappende vergelijking telt de zware week in haar eigen referentie mee en maakt elk verschil
kleiner dan het is. Op de laatste dag: overlappend -10 %, EWMA (τ 7/28) -11 %, niet-overlappend -23 %. De EWMA is afgevallen
omdat hij bijna hetzelfde zegt als het overlappende venster: de chronische EWMA bevat de laatste week ook, dus erft hij dezelfde
vertekening. De niet-overlappende baseline antwoordt op de vraag die de pagina stelt ("hoe verhoudt deze week zich tot de weken
ervoor") en is daarom de hoofdlijn; de EWMA is niet gebouwd.

**Componentsplitsing.** `core/.../load/Components.kt` splitst de belasting in cardiovasculair (TRIMP), mechanisch (schatting uit
afstand, tempo en hoogtemeters), intensiteit (minuten in zone 4-5) en duur (looptijd), per instelbare periode en per week, met de
mediaan van je gewone weken als referentie. Mechanisch is overal expliciet een **schatting** genoemd: GPS en hartslag meten geen
kracht op de benen.

**Geen blessurevoorspelling.** Die zin staat nu in de methode-uitleg van `/load`, in `LoadText.SAFETY` en bij de weekvergelijking
in de pagina; de bestaande test die verbiedt dat er een blessurerisico-belofte op de pagina staat, blijft groen.

Je huidige belastingmodel is een nuttige basis, maar ik zou het verder
ontwikkelen.

Mijn voorstellen:

-   Gebruik een betrouwbaardere max-HR-schatting in plaats van één
    uitschieter.
-   Maak de TRIMP-parameter instelbaar of persoonlijk gekalibreerd.
-   Maak onderscheid tussen intervalbelasting en rustige duurbelasting.
-   Behandel lange rustige duurlopen niet automatisch als zware
    trainingen.
-   Gebruik een niet-overlappende baseline of EWMA voor de acute versus
    chronische belasting.
-   Maak expliciet dat trainingsbelasting geen rechtstreekse
    blessurevoorspelling is.

Een interessante toevoeging zou zijn om trainingsbelasting op te
splitsen in:

  -----------------------------------------------------------------------
  Component                           Wat meet het?
  ----------------------------------- -----------------------------------
  Cardiovasculair                     Hartslaggebaseerde belasting

  Mechanisch                          Afstand, tempo, hoogtemeters en
                                      looptijd als benaderingen

  Intensiteit                         Tijd in verschillende
                                      inspanningszones

  Duur                                Totale trainingsduur
  -----------------------------------------------------------------------

Zo kan de app bijvoorbeeld begrijpen dat twee trainingen met dezelfde
TRIMP toch een heel andere belasting kunnen vertegenwoordigen.

Let wel: mechanische belasting kun je niet rechtstreeks uit GPS en
hartslag meten. Noem dit dus een schatting.

### 1.6. GAP-gecorrigeerde efficiëntie daadwerkelijk gebruiken

**Hoge prioriteit — Algoritme**

**Status: gebouwd achter een schakelaar die standaard uit staat, niet gevalideerd (17 december 2026).** Instellingen
heeft de schakelaar "Terreinbewuste prestaties en wedstrijdpacing" (`app_settings`, sleutel `terrain_aware_performance`,
ook voor de eigenaar; geen nieuwe tabel). Standaard uit voor nieuwe en bestaande gebruikers. Uit betekent: geen enkele
hoogtestream wordt voor deze functie gelezen en alle pagina's rekenen zoals vóór de functie (getest; een bewaarde
basislijn-snapshot van de historiek bestaat niet). Het vinkje in hoofdstuk 5 blijft open tot de poort gevalideerd is.

-   **Eén poort** (`ElevationGate`, versie `elevation-v2`) met vier klassen en redencodes, uit hoogte-, afstand-, tijd-
    en hellingsstream: ontbrekende of niet-eindige waarden, opnamepauzes, gps-gaten, hoogtesprongen, schommeling (ruwe
    stijging tegenover 10 s-gladgestreken stijging), gevoeligheid voor de gladstrijking, afstemming van de
    hellingsstream op de hoogtestream, extreme hellingen. De klassen heten op de pagina's **"geen meetfouten gevonden"**
    (HIGH), "mogelijke meetfouten" (MEDIUM), "niet bruikbaar voor hellingscorrectie" (LOW) en "niet te beoordelen"
    (UNKNOWN). Alleen HIGH mag een oordeel of splitdoel bepalen; MEDIUM is informatie; LOW/UNKNOWN vallen terug. Een
    stream, een grote stijging of een barometer bewijst niets. Een vlakke run is HIGH maar niet "geschikt" (effect
    < 0,5 %): een GAP-cohort bestaat dus alleen als minstens één run een materieel effect heeft.
-   **HIGH is geen bewijs van juiste hoogte.** De poort vindt ruis, sprongen en gaten, geen systematische fout. Getest
    op 15 echte HIGH-runs met een vervormd profiel (hellingsstream opnieuw afgeleid uit de vervormde hoogte, zoals
    Strava dat doet): onderschatte klim (×0,5) 15/15 nog HIGH, constante verschuiving +40 m 14/15, langzame drift +25 m
    14/15, gladde nep-bult van 20 m 14/15, profiel 60 s verschoven 13/15, omgekeerd profiel 14/15; alleen een
    verdubbelde klim valt meestal af (4/15 HIGH). De controle "helling tegenover hoogte" is intern: Strava leidt
    `grade_smooth` af uit dezelfde hoogte (mediane correlatie 0,74). Daarvoor is een onafhankelijke bron nodig
    (kaarthoogte, parcoursprofiel of herhaalde routes).
-   **Opnamepauzes** (tijdsprong > 30 s met hoogstens 50 m afstand, typisch auto-pauze) hebben een eigen reden
    `recording_pause`, los van `gps_gap` (tijdsprong met afstandssprong, terugloop of onmogelijke snelheid). Beide
    blijven even streng (LOW): de hoogte tijdens een pauze is niet gemeten. Versoepelen wacht op bewijs.
-   **Trail**: één definitie (`ActivitySurface`, eerst Strava `sport_type`, dan `type`; Strava houdt `type` = "Run" ook
    voor trailruns, waardoor de oude controles op `type` nooit een trail vonden). Een trailrun houdt zijn gemeten
    hoogteklasse, maar is nooit geschikt voor een GAP-beslissing (reden `trail_technical_terrain`): een cohort met een
    trailrun valt in zijn geheel terug op gewone EF, de wedstrijdlezing slaat hem over, en de runpagina en de
    runvergelijking (voorbehoud "technisch terrein") zeggen dat technisch terrein niet in de hellingscorrectie zit.
    Geen aparte trailformule.
-   **Eén cohortregel** (`TerrainComparison.select`), gedeeld door `EfIndex.trend`, `PeriodComparisonService` en
    `RunComparisonService`: GAP-EF alleen als alle opgenomen runs HIGH zijn (niet genegeerd, geen trail) met een
    GAP-waarde; anders valt het hele cohort terug op gewone EF over dezelfde runs. Nooit een mengsel in één toets; geen
    run wordt weggelaten om een gunstig resultaat te krijgen. `EfVerdict`, bewijsklassen, drempels en toetsen zijn
    ongewijzigd. De pagina's tonen de gebruikte maat, de reden van terugval en het aantal geschikte runs. Intervallen
    en grafieken blijven op gewone EF.
-   **Eén bron per vergelijking.** EF en GAP-EF komen telkens uit dezelfde meting: in de trend en de runvergelijking
    uit hetzelfde stabiele venster, in de periodevergelijking uit de Strava-samenvatting (afstand, bewegingstijd,
    gemiddelde hartslag), waarbij GAP-EF alleen de terreinfactor uit de stream toevoegt (`GradeAdjusted.distanceFactor`).
    Een vlakke run heeft dus dezelfde EF en GAP-EF; een verschil is alleen terrein.
-   **Override** "Hoogtecorrectie negeren" per run (runpagina, blok Hoogtedata, alleen zichtbaar met de schakelaar aan):
    bewaard in `app_settings` (`ignore_elevation:<id>`), verwijderbaar, zichtbaar; kan alleen verlagen.
-   **Cache**: de beoordeling per run (`ElevationAssessments`) en de runanalyse hebben poortversie, override en trail
    in de sleutel; de periodevergelijking leest streams alleen met de schakelaar aan en nooit voor de maandtrend.
    Niets uit de ruwe data, afstand, tempo of EF wordt gewijzigd.
-   **Historiek (566 buitenruns met stream, poort `elevation-v2`, 17 december 2026):**

    | Groep | n | HIGH | MEDIUM | LOW | UNKNOWN | Geschikt voor GAP |
    |---|---|---|---|---|---|---|
    | Vlak (< 5 m/km) | 502 | 41 | 132 | 329 | 0 | 0 |
    | Glooiend (5–15 m/km) | 15 | 5 | 2 | 8 | 0 | 4 |
    | Heuvelachtig (> 15 m/km, ook ongemarkeerde trails) | 34 | 23 | 1 | 10 | 0 | 23 |
    | Trail (Strava TrailRun) | 1 | 0 | 0 | 1 | 0 | 0 |
    | Wedstrijden | 14 | 3 | 5 | 6 | 0 | 0 |

    De klassen zijn gelijk aan `elevation-v1` (72 / 140 / 354 / 0; 27 geschikt): de nieuwe regels zijn nergens soepeler.
    Redenen: gevoeligheid voor de gladstrijking 409, rumoerige hoogte 215, gps-gat 82, opnamepauze 10 (bij 2 runs de
    enige harde reden), extreme helling 11. De meeste "gaten" zijn dus geen auto-pauzes. 7 van de 27 geschikte runs
    hebben "trail" in de naam, maar zijn niet als trail gemarkeerd. Geen wedstrijd krijgt een terreinbewuste lezing: de 3
    HIGH-wedstrijden zijn vlak (`negligible_gap_effect`), de rest is MEDIUM of LOW. Omdat v2 nergens soepeler is dan v1,
    blijft de eerdere meting van v1 gelden: in de EF-trends (alle strata en vensters) zat in elk cohort minstens één
    run die niet HIGH was, dus geen oordeel veranderde.
-   **Drempels zijn voorlopig.** Ze zijn afgeleid uit de verdelingen van deze streams (geen referentie voor echte
    hoogte; alle runs zijn 1 Hz, dus resolutie onderscheidt niets; de hoogte is in stappen van 0,1 of 0,2 m
    opgeslagen; de Strava-samenvatting geeft ongeveer de helft van de stijging in de stream). Het toestel is bij 530 van
    de 566 runs onbekend, dus een barometer kan niet als signaal dienen. De poort is bewust streng en is niet
    versoepeld.
-   **Beperkingen die blijven:**
    -   Systematische fouten (onderschatting, drift, verschoven of omgekeerd profiel) zijn zonder onafhankelijke bron
        niet te zien (zie hierboven).
    -   Trails zijn alleen herkenbaar als Strava ze als TrailRun markeert. Op de historiek is dat 1 run, terwijl
        18 runs "trail" in de naam hebben; die tellen als gewone runs. Namen worden bewust niet gebruikt.
    -   Steile trails (> 5 % van de run steiler dan 25 %) zijn LOW omdat ze buiten het bereik van de formule vallen,
        niet omdat de meting fout is; de reden zegt dat nu.
    -   Herhaalroutes worden niet over meerdere runs vergeleken. Een verkenning op de historiek vond 41 routes met
        minstens 3 opnames (231 runs); het voorbeeld 8 m tegen 30 m bestaat (Strava-stijging 8, 8, 8, 8, 8, 11 … 32 m
        op dezelfde 7,3 km), maar die afwijker en de 4 andere waren al LOW en geen HIGH-run week af. De runs waar GAP
        ertoe doet (heuvels, trails) zijn bijna allemaal eenmalige routes, dus de opbrengst is klein. Voorstel voor
        later: alleen een melding "verschilt van je andere opnames op deze route", nooit een automatische verlaging.
    -   Op de huidige historiek zouden GAP-beslissingen bijna alleen heuvel- en trailruns betreffen, precies waar
        technisch terrein meespeelt; daarom blijft de schakelaar uit.

-   **Wat er is.** `GradeAdjusted` rekent GAP uit de hellingstream (Minetti, 2002) en `GradeAdjusted.efGap` geeft de
    efficiëntie op hellingsgecorrigeerd tempo. `EfRun.efGap` staat als eigen regel op de runpagina ("Efficiëntie op
    hellingsgecorrigeerd tempo"), met de melding wanneer de hellingsdata ontbreekt. In `core/.../explain/Deviations.kt`
    is GAP een echte verklaring: verdwijnt het verschil op GAP-EF of GAP-tempo, dan is het hoogteverschil
    **vastgesteld** in plaats van mogelijk. De runvergelijking toont GAP als eigen regel, maar telt hem niet apart mee
    omdat het dezelfde snelheid is.
-   **Wat er niet is.** `EfIndex.trend` (Prestaties, de conditietegel en de periodevergelijking) rekent met de gewone
    `ef` van het stabiele venster. `medianElevA`/`medianElevB` worden berekend en genoemd, maar bepalen het oordeel
    niet: twee periodes met een ander hoogteprofiel kunnen dus nog "verbeterd" of "verslechterd" geven.
    `PeriodComparisonService` en `RunComparisonService` geven `efWindow` (gewone EF) mee. Er is dus ook geen regel die
    zegt of een vergelijking op gewone EF of op GAP-EF rust; alleen de runpagina noemt beide naast elkaar.
-   **Waarom het niet is gedaan.** Terrein wordt nu aan de invoerkant beschermd: `ComparableRuns` sluit een andere
    terreinklasse uit en toetst hoogtemeters per km binnen 5, en `EfIndex` zet het oordeel op "indicatie" bij meer dan
    5 °C temperatuurverschil. Dat is een filter op de selectie, geen correctie van de meting: de trend over álle
    stabiele runs kent die twee filters niet.
-   **Wat er moet gebeuren.** `EfRun.efGap` als eerste bron in `EfIndex.trend`, met de gewone EF als fallback wanneer
    de hellingstream ontbreekt, dezelfde keuze in `PeriodComparisonService` en `RunComparisonService`, en één zin per
    pagina die zegt welke van de twee gebruikt is. Daarna op de echte historiek vergelijken hoeveel oordelen
    veranderen (de regel uit hoofdstuk 6: eerst vergelijken, dan pas standaard maken).

De applicatie berekent GAP (Grade Adjusted Pace), maar de belangrijkste prestatievergelijkingen moeten ook daadwerkelijk rekening houden met hoogteverschillen.

Gewone EF (Efficiency Factor) kan misleidend zijn wanneer trainingen met verschillende hoogteprofielen worden vergeleken.

Verbeteringen:

- Gebruik GAP-gecorrigeerde EF voor prestatievergelijkingen wanneer voldoende betrouwbare hoogtegegevens beschikbaar zijn.
- Behoud gewone EF als fallback wanneer GAP niet betrouwbaar berekend kan worden.
- Maak duidelijk wanneer een vergelijking op gewone EF of GAP-EF gebaseerd is.
- Gebruik dezelfde vergelijkingslogica op alle relevante pagina's.
- Voorkom dat een verschil in terrein ten onrechte als een verbetering of achteruitgang van de conditie wordt geïnterpreteerd.

### 1.7. Herstelclassificaties nauwkeuriger maken

**Hoge prioriteit — Algoritme**

De herstelanalyse moet niet alleen afwijkingen detecteren, maar ook voorkomen dat normale schommelingen te vaak als negatieve signalen worden beschouwd.

Verbeteringen:

- Herbekijk de huidige standaarddeviatiedrempel van 1 SD voor herstelmetingen.
- Onderzoek strengere drempels, bijvoorbeeld 1,5 SD voor afwijkingen en 2,5 SD voor sterke afwijkingen.
- Kalibreer deze drempels op basis van historische gegevens.
- Behandel hogere slaapduur en hogere Body Battery niet automatisch als negatieve afwijkingen.
- Maak onderscheid tussen een afwijkende individuele meting en meerdere gelijktijdige negatieve herstelindicatoren.
- Gebruik de bestaande centrale HRV-classificatie als enige bron voor HRV-beoordelingen.

Het doel is minder onnodige waarschuwingen en betrouwbaardere herstelconclusies.

**Status: geïmplementeerd (4 december 2026) als `recovery-v3`.** De drempels staan nu één keer in
`Baseline.DEVIATING_AT = 1.5` en `Baseline.STRONG_AT = 2.5` (robuuste SD); de oude 1 en 2 SD staan nergens meer
hardgecodeerd. Wat er is veranderd:

-   **Strengere drempels.** Onder 1,5 SD is binnen de norm, 1,5 tot 2,5 SD afwijkend, vanaf 2,5 SD sterk afwijkend. Bij HRV
    blijft Garmins balansbereik de norm (`HrvClassifier`), met dezelfde stappen: een halve bereikbreedte is één eenheid, dus
    vanaf een kwart van de bereikbreedte buiten het bereik afwijkend en vanaf drie kwart sterk afwijkend.
-   **Eenzijdige normen.** Rusthartslag telt alleen omhoog (beslissing 2026-11-16), net als stress. Slaapduur en Body
    Battery bij het ontwaken tellen nu alleen omlaag: een langere nacht of een hogere Body Battery is geen waarschuwing meer
    (`NormSide.LOWER_ONLY`, `ReadinessKind.side`).
-   **Eén meting tegenover meerdere.** `ReadinessAnalysis.fromComponents` kent het patroon `RecoveryPattern` toe: één
    afwijkende waarde is een gewone schommeling ("Licht afwijkend"), twee of meer of één sterke afwijking is een patroon
    ("Duidelijk afwijkend"). De Herstel-pagina, de Belasting-signalen en de wedstrijdweek gebruiken dezelfde telling via
    `ReadinessHistory`; geen enkele pagina telt nog zelf.
-   **Kalibratie op je eigen geschiedenis.** `ReadinessHistory.baseRate` telt over je eigen opgeslagen ochtenden (maximaal
    een jaar) hoeveel procent minstens één en hoeveel procent twee of meer waarden buiten de norm had. Dat staat als zin op
    de Herstel-pagina ("van de laatste N ochtenden had X % …"), zodat je ziet of een waarschuwing gewoon of uitzonderlijk is.
    De gekozen 1,5 en 2,5 SD zijn de voorgestelde waarden; met deze telling op je echte Garmin-geschiedenis zie je meteen of
    een gewone ochtend nog te vaak "duidelijk afwijkend" wordt. Het blijven app-schattingen zonder externe validatie.
-   **Teksten en tests.** De SD-uitleg, de HRV-methode, de woordenlijst, de spectrumkleuren (groen tot 1,5 SD) en de
    dagtabel gebruiken dezelfde constanten. Nieuwe tests dekken de bandgrenzen, de eenzijdige normen, het
    één-tegenover-meerdere-onderscheid en de kalibratietelling.

### 1.8. Critical Speed betrouwbaarder valideren

**Middel-hoge prioriteit — Algoritme**

**Status: geïmplementeerd (5 december 2026).** `CriticalSpeed.assess` is nu de enige productie-ingang: een fit telt alleen
wanneer de walk-forward-fout op minstens 3 eerdere inspanningen is gemeten en de mediaan hoogstens 3 % is. `fit` blijft de
geometrische kern (R², ankerbereik) en is intern. De kwaliteit weegt ook het aantal ankers, het aantal verschillende
afstanden en de duurverhouding. `/performance` toont de voorspellingsfout als tegel en in de controlezin, en zegt expliciet
wanneer de schatting onvoldoende betrouwbaar is. De wedstrijdvoorspelling (tweede methode voor 5 km en korter) en de
fitness-indicator gebruiken alleen `usableOutcome`/`usableFit`; een onbetrouwbare schatting bereikt die analyses niet.
Nieuwe core- en runner-tests dekken de drempels, de temporele controle en de poort. Op de echte database (5 december
2026) haalt de schatting de poort: 562 runs met stroomdata, 1441 inspanningen, 43 walk-forward-voorspellingen, mediaan
2,16 % (gemiddeld 3,38 %, grootste fout 13,9 %). In het voorjaar van 2026 lag de mediaan rond 3,0 tot 3,2 %, daar zou de
schatting dus niet meer voor analyses gebruikt worden. Dat is precies het onderscheid dat de poort moet maken. De pagina
is op echte data in de browser gecontroleerd, zowel in de normale periode (schatting bruikbaar) als in een periode waarin
de poort de schatting tegenhoudt (zichtbaar als indicatie, met de reden en zonder doorwerking naar de analyses).

De huidige kwaliteitscontrole van Critical Speed moet niet uitsluitend vertrouwen op R².

Een hoge R² garandeert niet dat de berekende Critical Speed ook daadwerkelijk goede voorspellingen oplevert.

Verbeteringen:

- Gebruik walk-forward prediction error als aanvullende kwaliteitscontrole.
- Toon de voorspellingsfout bij Critical Speed.
- Houd rekening met het aantal beschikbare inspanningen en de spreiding van de gebruikte afstanden.
- Toon wanneer onvoldoende betrouwbare gegevens beschikbaar zijn.
- Gebruik Critical Speed alleen voor tempozones en analyses wanneer de validatie voldoende betrouwbaar is.

Een complexer model is niet automatisch beter. De werkelijke voorspellingsfout moet bepalen of de berekening bruikbaar is.

### 1.9. Intervalanalyse verder verfijnen

**Middel-hoge prioriteit — Algoritme**

**Status: geïmplementeerd (5 december 2026).** Alle intervalcijfers komen nu uit één plek, `core/.../analysis/IntervalAnalysis.kt`,
die zowel de trainingsbeoordeling als de performancepagina en de runvergelijking gebruiken.

- De spreiding is de **variatiecoëfficiënt** van de reptempo's (steekproefstandaardafwijking / gemiddelde). De
  snelste-minus-traagste-spreiding blijft alleen als context staan.
- De **fade** is de trend over alle vergelijkbare reps (Theil-Sen: de mediaan van de hellingen tussen elk paar reps),
  niet het verschil tussen de eerste en de laatste rep. Eén uitschietende rep bepaalt het beeld dus niet meer.
- **Tempoverval en hartslagverloop** zijn twee aparte maten met elk hun eigen oordeel. Een gelijkblijvend tempo met
  oplopende hartslag is nu zichtbaar als hartslagverloop in plaats van als tempoverval.
- De **grenzen hangen af van het intervaltype** (korte snelheid, middellange intervallen/VO2max, lange
  tempo-intervallen). Bij korte reps wordt het hartslagverloop niet beoordeeld, omdat de hartslag achterloopt.
- **Opwarming, cooling-down, onvolledige reps en een tweede set van een andere lengte** tellen niet mee: alleen de
  grootste groep reps van dezelfde lengte (afstand of tijd) wordt vergeleken. De pagina zegt het wanneer er reps
  zijn uitgesloten.
- **Herstelpauzes** worden per rep gemeten. Worden de pauzes later duidelijk korter (minstens 15 % over de reeks), dan
  verzacht dat een tempoverval één stap; een echte vormdaling wordt nooit volledig verborgen.

De drempels zijn app-heuristieken (klasse D), geen gevalideerde wetenschap; ze staan met dezelfde woorden op de
ratingpagina, de performancepagina en in de woordenlijsten. Nieuwe tests in `IntervalAnalysisTest` dekken de CV, de
robuuste fade, het losse hartslagverloop, de typegrenzen, het uitsluiten van andere reps, de herstelverklaring en de
gevallen zonder oordeel. Core- en runner-tests groen.

De intervalanalyse moet beter kunnen beoordelen hoe consistent een training werd uitgevoerd.

Verbeteringen:

- Gebruik de variatiecoëfficiënt voor de spreiding tussen vergelijkbare intervallen.
- Bereken fade over meerdere vergelijkbare herhalingen in plaats van uitsluitend het eerste en laatste interval te vergelijken.
- Houd rekening met verschillen in intervalduur en herstelpauzes.
- Maak onderscheid tussen tempoverval en hartslagverloop.
- Sluit opwarmingsintervallen, cooling-down en onvolledige herhalingen correct uit.

De beoordeling moet rekening houden met het type intervaltraining. Een korte snelheidstraining mag niet op dezelfde manier beoordeeld worden als lange tempointervallen.

### 1.10. Duurzaamheid en hartslagherstel verbeteren

**Middel prioriteit — Algoritme**

**Status: geïmplementeerd (6 december 2026), algoritmeversie `performance-v2`.** De nieuwe berekeningen zijn eerst op de
eigen historiek vergeleken met de oude (zie "Validatie" hieronder) en daarna de standaard geworden. De oude
duurzaamheidsbasis blijft beschikbaar met `garmin.performance.durability-late-baseline: false`.

- **Duurzaamheid: basisblok minuut 20-30 in plaats van 10-20.** `DurabilityProfile` kiest minuut 20-30 wanneer dat blok
  minstens 90 % geldige tijd heeft en de hartslag betrouwbaar is (dekking minstens 90 %, hooguit 5 % weggevallen
  metingen). Anders valt de analyse terug op minuut 10-20 en zegt de pagina waarom. De drempel voor een bruikbare run
  blijft 75 minuten geldige tijd.
- **Hartslagherstel: de laatste 30 seconden in plaats van alleen de laatste 15.** De eindhartslag is nu het
  tijdsgewogen gemiddelde van de laatste 30 s van de rep. De piek (hoogste 5 s gemiddelde) in diezelfde 30 s bepaalt
  of de rep zwaar genoeg was (85 % van max-HR). Zo blijft een rep die vroeg in het venster piekte maar op het einde
  iets zakte, bruikbaar, zonder dat de oude piek de HRR opblaast.
- **Ontbrekende of onbetrouwbare hartslag.** Een meetvenster met minder dan 80 % dekking, een hartslag buiten
  40-230 bpm, een gat van meer dan 5 s of een hartslag die rond het rep-einde volledig vastloopt, levert geen HRR.
  Een run met te veel weggevallen hartslag gebruikt de vroege duurzaamheidsbasis. Runs bij een mediane temperatuur
  onder 5 °C worden aangeduid ("kou kan je hartslag en herstel drukken"), maar niet stilletjes weggegooid; de
  temperatuurstream ontbreekt voorlopig in de opgeslagen Strava-data, dus in de praktijk verschijnt die vlag alleen
  wanneer er temp-data is.
- **Duidelijk wanneer een run te kort is.** Een stabiele run onder 75 minuten krijgt een expliciete uitleg op de
  runpagina ("Deze run duurde 66 min (geldig gemeten); minimaal 75 min nodig ..."). De performancepagina telt de
  overgeslagen stabiele runs per reden ("Buiten de analyse: 183 te kort") en toont per run het gebruikte basisblok.
  De grafiek en de woordenlijst zeggen nu "percentage van het basisblok" in plaats van "van het begin".

**Validatie op de eigen historiek (6 december 2026, database `running`, 562 runs met stroomdata, 227 stabiele runs).**

- **Duurzaamheid:** 44 runs van minstens 75 minuten. 43 gebruiken minuut 20-30, 1 valt terug op minuut 10-20 omdat
  dat blok te onvolledig was. De mediane EF-verandering op minuut 60 gaat van **-3,34 % naar -1,27 %**; het
  mediaanverschil is **+1,36 procentpunt** en 8 van de 44 runs wisselen van teken rond 100 %. De correlatie met de
  bestaande analyse van het laatste tegenover het eerste derde van lange runs blijft nagenoeg gelijk
  (**0,51 → 0,50**), en de correlatie met de duur van de run blijft laag (0,07 → 0,04). De latere basis haalt dus
  vooral de vroege opwarmingsdaling weg, zonder de rangorde van runs om te gooien.
- **Hartslagherstel:** 406 oude metingen tegenover 418 nieuwe; 12 repen halen de zwaar-genoeg-drempel nu wel omdat
  de piek over 30 s in plaats van 15 s wordt bekeken. Voor de 406 gemeenschappelijke metingen daalt de mediane HRR60
  van **-1,79 naar -2,73 bpm** (mediaanverschil -1,05 bpm; overall -3,75 bpm) en verandert 21 keer het teken. De
  correlatie tussen oud en nieuw is **0,953**: de meting wordt systematisch ongeveer 1 bpm lager doordat de
  eindhartslag een gemiddelde is in plaats van een piek, maar de onderlinge volgorde van trainingen blijft bijna
  dezelfde. Er was geen temperatuurstream, dus de kou-vlag kwam niet voor in deze validatie.
- **Te korte runs:** 183 van de 227 stabiele runs zijn korter dan 75 minuten. Die werden voorheen stil overgeslagen;
  nu staan ze met reden in de samenvatting en op de runpagina.

De drempels (90 % dekking, 5 % dropout, 80 % meetvenster, 5 °C) zijn app-heuristieken zonder externe validatie. De
validatie hierboven is een vergelijking op één historiek, geen bewijs dat de nieuwe waarden "juister" zijn in
absolute zin; daarom blijft de oude basis als schakelaar beschikbaar en noemt de pagina altijd het gebruikte
basisblok.

Onderzoek enkele concrete verbeteringen aan bestaande berekeningen:

- Verschuif de baseline voor duurzaamheidsanalyses van minuut 10–20 naar minuut 20–30 wanneer de training voldoende lang is en de data betrouwbaar zijn.
- Gebruik bij hartslagherstel een representatievere meetperiode, bijvoorbeeld de laatste 30 seconden van de inspanning in plaats van uitsluitend de laatste 15 seconden.
- Houd rekening met ontbrekende of onbetrouwbare hartslagmetingen. (bv in winter is me hartslag vaak onbetrouwbaar en lager door de kou)
- Maak duidelijk wanneer een training te kort is voor een betrouwbare duurzaamheidsanalyse.

Valideer deze aanpassingen op historische trainingen voordat de nieuwe berekeningen standaard gebruikt worden.

# 2. Functionaliteiten die ik daadwerkelijk zou toevoegen

Dit zijn niet alleen reparaties aan bestaande berekeningen. Dit zijn
nieuwe mogelijkheden die de app nuttiger maken.

## 2.1. Een intelligente dagelijkse trainingsaanbeveling

**Mijn favoriete nieuwe functionaliteit**

Ik zou dit de centrale functionaliteit van de volledige app maken.

Momenteel heb je verschillende pagina's die afzonderlijk informatie
tonen over:

-   Belasting.
-   Herstel.
-   Wedstrijdvoorspelling.
-   Volgende training.
-   Trainingshistoriek.

Maar uiteindelijk wil je weten:

**Wat moet ik vandaag doen, en waarom?**

Ik zou een nieuwe `DailyRecommendationService` maken die informatie uit
deze onderdelen combineert.

Voorbeeld --- illustratief trainingsadvies:

**Vandaag --- woensdag**

**Rustige duurloop: 45--50 min**

Waarom deze aanbeveling?

-   Je recente trainingsbelasting ligt binnen je gebruikelijke bereik.
-   Je herstelmetingen geven geen sterke negatieve signalen.
-   Je hebt voldoende tijd sinds je laatste intensieve training.

Alternatief: bij vermoeidheid 30 minuten zeer rustig of rust nemen.

De aanbeveling moet rekening houden met:

1.  Je trainingsdoel en geplande wedstrijd.
2.  Je recente trainingsbelasting.
3.  Je herstelmetingen.
4.  Je laatste intensieve training.
5.  Je trainingsfrequentie en geplande weekstructuur.
6.  Eventuele recente trainingsonderbrekingen.
7. Je huidige conditie en prestatieontwikkeling.

Ik zou ook een onderscheid maken tussen:

-   Geplande training.
-   Aanbevolen training.
-   Uitgevoerde training.

Die drie hoeven niet altijd overeen te komen.

**Een belangrijk detail:** ik zou geen AI-model de trainingsintensiteit
laten verzinnen. Laat een deterministische trainingslogica de
aanbeveling bepalen. AI kan vervolgens uitleggen waarom die aanbeveling
gemaakt wordt.

**Gebouwd (7 december 2026).** De deterministische logica staat in `core`
(`com.running.coach.DailyAdvisor`, met de vaste volgorde: training al gedaan · pijn ·
te weinig geschiedenis · wedstrijddag · herstel · onderbreking · wedstrijdweek · eigen
planning · vrije keuze). `DailyRecommendationService` in de runner vult die met de
bestaande analyses van Belasting, Herstel, Wedstrijd, Weekplanning en het pijnjournaal,
zodat het advies nooit iets anders zegt dan die pagina's. De pagina staat op `/today` en
de conclusie staat bovenaan het dashboard. Gepland, aanbevolen en gedaan staan er naast
elkaar. De AI-uitleg (`/today/prompt`) krijgt het advies als vast blok mee en mag de
intensiteit niet veranderen.

**`/next-training` blijft bestaan (8 december 2026).** De oude pagina is bewust niet
vervangen door een redirect: `/today` beantwoordt "wat doe ik vandaag", terwijl
`/next-training` één zelf ingevulde training uit een extern schema (afstand, type,
doelwedstrijd, doeltijd) van tempo's en aanpak voorziet, met een eigen prompt
(`/next-training/prompt`). Beide pagina's blijven dus naast elkaar staan: één advies per
dag, plus het invulformulier voor een losse geplande training.

8 december 2026 improvements:
fixed alternative, cautious confidence and no invented durations

- The alternative is a structured AdviceAlternative derived from the advice
    itself: easy and long become a shorter, very easy run (or rest), quality
    becomes an easy run, a recovery run becomes rest, and rest, race day and
    pain have none. Duration and distance use the owner's own usual minutes
    and easy pace; unknown stays empty. It is shown on /today and compactly on
    the dashboard.
- Limited data makes a normal advice cautious: a missing recovery measurement
    or an incomplete 7-day load no longer passes as measured and fine. Known
    and fine measures do not become unknown because a third source is missing.
- A strongly reduced recovery asks for rest instead of a recovery run; two
    deviating values still ask for a recovery run.
- Race day and the race week also follow a race in the owner's own week plan,
    and the nearest race decides, so a second race does not start a second taper.
- The app no longer invents a duration or distance when the usual minutes or
    pace are unknown, and a quality session never follows a long run within two
    days.
- /next-training stays next to /today: the redirect is undone and the page,
    both prompt endpoints, NextTrainingParams, buildNextTrainingPrompt, the
    query helpers, the nav row and the capability row are back. /today answers
    "what do I do today"; /next-training advises one self-entered planned
    session.
- improvement-plan 2.1 records that both pages stay; ai-integration and
    multi-user-capabilities list /next-training again.

**Uitgevoerd (9 december 2026).** Onafhankelijke controle van de beslislogica, met alleen wijzigingen waar een
aantoonbaar probleem bestond:

- **Onderbrekingen.** De duur van de onderbreking en de runs daarna worden nu samen gebruikt. Na een korte
  onderbreking blijven de eerste drie runs rustig, na een lange onderbreking de eerste vier. Zo kan een lange
  duurloop of kwaliteitstraining niet terugkomen zodra er twee of drie rustige runs zijn gedaan. De eerste dag na
  een lange onderbreking blijft een herstelloop; de dagen erna een korte rustige duurloop. Er wordt geen
  trainingscapaciteit of belasting bij verzonnen.
- **Wedstrijdperiodisering.** Een wedstrijd in de eigen planning van volgende week (maandag/dinsdag) telt nu mee
  voor de wedstrijdweek. De dichtstbijzijnde wedstrijd blijft beslissen, dus geen dubbele taper. De laatste twee
  dagen voor een wedstrijd zijn rust, ook op de eerste dag terug na een onderbreking.
- **Herstel.** De centrale herstelanalyse en haar drempels zijn niet gewijzigd. Eén sterke afwijking blijft
  volledige rust geven, twee gewone afwijkingen een herstelloop, ontbrekende metingen blijven onbekend en
  voorzichtig.
- **Na een wedstrijd.** Er is geen aparte wedstrijdherstelberekening toegevoegd. De bestaande belasting- en
  herstelanalyse bepaalt het beeld; de vrije keuze laat een lange duurloop nu wel de eigen hersteltijd na een
  harde sessie of wedstrijd respecteren, net als kwaliteit al deed.
- **Planning en alternatief.** Een herstelloop of opbouwloop op een geplande rustdag wordt nu als afwijking
  getoond. Het alternatief blijft deterministisch van de hoofdaanbeveling afgeleid, gebruikt de eigen gewoontes en
  verzint geen duur of afstand. De AI-uitleg kan het alternatief niet wijzigen.
- **Tests.** Nieuwe tests dekken de opbouw na een onderbreking, de wedstrijd in volgende week, de rust vlak voor
  een wedstrijd, de eigen hersteltijd na een race en de afwijking op een geplande rustdag. `:core:test` (635) en
  `:runner:test` (394) slagen.
- **Historische controle.** Met de echte historiek (halve marathon 11 oktober, 15 dagen onderbreking, eerste runs
  26–28 oktober) zou de oude vrije keuze op 27 oktober een lange duurloop van 80–100 min aanraden; nu blijft dat
  een korte rustige opbouw van 25–40 min. De echte owner liep die dagen 6–7 km rustig. Op 9 december blijft de
  wedstrijd van 11 december (2 dagen) rust geven, zoals voorheen.
- **Bewust ongewijzigd.** De vaste grenzen 7 en 14 dagen, de pijnregel op de zwaarste recente log (de app kan niet
  weten dat pijn weg is zonder log), de regelvolgorde waarin herstel en opbouw vóór de eigen planning komen (een
  geplande rustdag kan dus nog door een herstelloop of opbouwloop worden overschreven; dat is nu wel zichtbaar als
  afwijking), en de centrale herstelanalyse.

**Aanvulling (9 december 2026): trainingsbelasting vóór een onderbreking.** De belasting vóór de pauze is
betrouwbaar beschikbaar via de bestaande analyse (`LoadSession.trimp`, `DayLoad` met `DayStatus`, de complete
`WeekRow` met `knownDays`; dezelfde definities als de pagina Belasting). Ze wordt bewust niet als actuele
belastbaarheid gebruikt. Na een korte onderbreking (7–13 dagen) geeft een zware en een beperkte periode vóór de
pauze hetzelfde voorzichtige advies (rustige duurloop 25–40 min); na een lange onderbreking (14 dagen of meer)
hetzelfde hersteladvies (20–30 min) en dezelfde opbouw. De duur van de pauze en de actuele herstel- en
belastinganalyse beslissen; historische belasting zou de opbouw alleen kunstmatig kunnen verruimen of vertragen.
Ontbreekt de belasting vóór de pauze, dan blijft de onderbrekingsregel gelden en wordt niets verzonnen. In de echte
historiek (tien onderbrekingen van 7 tot 57 dagen, van 1 tot 14 runs in de twee weken ervoor) kwam de owner na
zowel zware als beperkte periodes telkens terug met een korte rustige run. Er is dus geen aantoonbare betere
beslissing mogelijk: geen codewijziging, alleen tests die dit gedrag vastleggen en een verduidelijkende commentaar
bij de regel. `:core:test` (635) en `:runner:test` (398) slagen.

## 2.2. Automatische detectie van trainingspatronen

Je hebt al behoorlijk wat historische data. Daar zou ik meer mee doen.

Ik zou automatisch patronen detecteren zoals:

-   Je loopt sneller bij dezelfde hartslag.
-   Je hartslag ligt hoger bij dezelfde snelheid.
-   Je herstelt sneller na intervaltrainingen.
-   Je duurloopprestaties verbeteren.
-   Je trainingsvolume stijgt zonder overeenkomstige verbetering.
-   Je presteert beter na bepaalde rustperiodes.

Maar ik zou vooral de vergelijkbaarheid bewaken.

Bijvoorbeeld: een verbetering in loopefficiëntie van 4,2% over
vergelijkbare rustige trainingen. Dit is een illustratief voorbeeld,
geen analyse van echte data.

Je hebt de benodigde basis hiervoor al grotendeels. Het belangrijkste is
dat de app niet simpelweg meer statistieken berekent, maar relevante
veranderingen ontdekt.

**Status: geïmplementeerd (10 december 2026) als `patterns-v1`.** De zes patronen worden nu automatisch
gedetecteerd en op één pagina gezet: `/patterns` (lezen only, berekend op aanvraag, venster instelbaar van 28 tot
365 dagen, standaard 90 tegenover de 90 dagen ervoor).

- **Eerst vergelijkbaarheid, dan een cijfer.** De detector in `core` (`com.running.patterns.PatternDetector`) gebruikt
  de bestaande grens van `ComparableRuns` voor afstand (mediaan 0,8–1,25×) en temperatuur (5 °C), aangevuld met
  hooguit 5 bpm hartslagverschil (efficiëntie, na rust) of 3 % tempoverschil (hartslag bij hetzelfde tempo) en
  hetzelfde dominante terrein. Elke kaart zegt waarop de app écht vergeleek; ontbreekt een gegeven (temperatuur
  zit niet in de Strava-data), dan wordt die controle niet geclaimd. Wijkt er iets te veel af, dan geeft de kaart
  de reden en géén oordeel in plaats van een cijfer.
- **Daarna het bewijs.** Alle conclusies lopen door de ene bewijsdlaag (`Conclusions.compare` /
  `compareAbsolute`: Welch t-test plus de praktische drempel en, waar van toepassing, de equivalentietoets). De
  drempels staan één keer in `PatternConfig`: 3 % efficiëntie, 2 bpm hartslag, 1 bpm hartslagherstel, 2
  procentpunt lange runs, 10 % volume. De app toont dezelfde vijf klassen als de andere analysepagina's; een
  significant verschil onder de drempel zakt naar "klein verschil, onder de drempel" en een verschil dat de
  Holm-correctie niet overleeft naar "geen verschil aangetoond".
- **Zes patronen samen.** De p-waarden worden met Holm gecorrigeerd over de zes patronen. Een patroon dat die
  correctie niet doorstaat, zakt naar "indicatie" en wordt nooit sterk bewijs.
- **Herstel na intervallen** vergelijkt alleen trainingen met dezelfde intervalopbouw en hetzelfde
  herstelprotocol (staan, wandelen, joggen). Metingen waarvan de hartslag in de herstelminuut niet daalde, tellen
  niet mee: dat is geen herstelmeting. Dat staat ook als voorbehoud op de kaart.
- **Beter na rust** is afgeleid uit het ontbreken van een opgeslagen run: minstens twee volledige dagen zonder
  run tegenover een run op de dag na een training. De pagina zegt erbij dat een niet-gesynchroniseerde training
  onzichtbaar is.
- **Pagina.** Conclusie eerst (hoeveel duidelijke veranderingen, indicaties, geen verschil, onvoldoende data),
  daarna de zes kaarten met oordeel, cijfers, periode, vergelijkbaarheid en voorbehoud, en een grafiek met de
  efficiëntie per stabiele run (recent tegenover ervoor, klikbaar naar de run). Navigatie onder Analyse,
  `tenantCaps`-rij toegevoegd, begrippen in gewone taal onderaan.
- **Tests.** `:core:test` (675) en `:runner:test` (428) slagen. Nieuwe tests dekken de vergelijkbaarheidsgrens
  (afstand, tempo, hartslag, temperatuur), een lege historiek (nooit "geen verschil" zonder data), de Holm-correctie
  en de tekst en het sjabloon van de pagina.
- **Echte historiek (10 december 2026, 90 tegenover 90 dagen).** Efficiëntie: +3,2 % bij ongeveer dezelfde
  hartslag (25 tegenover 21 stabiele runs, p = 0,037; na Holm 0,11 → indicatie). Hartslagherstel na intervallen:
  4,2 bpm minder (8 tegenover 8 trainingen, beperkt vergelijkbaar want de opbouw verschilde; indicatie). Hartslag
  bij hetzelfde tempo, duurloopprestaties en "beter na rust" kregen geen oordeel: het tempo of de afstand
  verschilde te veel en er waren maar drie runs na twee rustdagen. Het volume daalde 26 %, dus het
  volumepatroon was niet van toepassing. Dat is precies de bedoeling: liever geen oordeel dan een cijfer op
  onvergelijkbare trainingen.
- **Bewust niet.** Geen medische claim, geen conditiescore en geen oorzaak: verband blijft verband. De detector
  kijkt niet naar slaap, voeding of blessures en vervangt de bestaande analyses niet; hij combineert ze alleen.

## 2.3. Een echte trainingsanalyse na iedere training

Je hebt al een trainingsbeoordelingspagina. Ik zou die verder uitbouwen
tot een echte automatische analyse.

Na iedere training zou de app bijvoorbeeld deze zaken kunnen analyseren:

  Analyse        Voorbeeld
  -------------- ----------------------------------------------------
  Uitvoering     Hoe goed volgde je het geplande tempo?
  Intensiteit    Was de training zwaarder dan gepland?
  Intervallen    Hoe consistent waren de herhalingen?
  Vermoeidheid   Was er sprake van verval in het tweede gedeelte?
  Efficiëntie    Hoe verhoudt EF zich tot vergelijkbare trainingen?
  Herstel        Hoe reageerde je lichaam de volgende ochtend?

Een bijzonder nuttige toevoeging zou zijn:

**Vergelijk geplande training met uitgevoerde training.**

Bijvoorbeeld: gepland waren 6 × 1 km aan 4:00/km, maar je liep gemiddeld
4:08/km. De app kan dan vaststellen of de uitvoering afweek en of de
hartslag, pauzes of omstandigheden dat kunnen verklaren.

Dat is nuttiger dan alleen een algemene trainingsscore.

- **Status (10 december 2026).** Ingebouwd op de trainingsbeoordeling
  (`/rate-training/{id}`), zonder cijfer of medisch oordeel.
  - **Plan met tempo.** De weekplanning heeft naast type en afstand nu een tempo-band per dag: een snelste en een
    rustigste tempo (`4:00`, `4.00` of `4,00` min/km; kolommen `pace_fast_seconds_per_km` en
    `pace_slow_seconds_per_km`, additief via `ddl-auto: update`). Eén tempo invullen mag ook en telt als één doel;
    een oude rij met alleen `target_pace_seconds_per_km` blijft werken. Leeg laten mag; zonder tempo toetst de app
    alleen type en afstand en zegt ze dat. Binnen de band is er geen verschil; buiten de band meet de app vanaf de
    dichtstbijzijnde grens.
  - **Opbouw per interval of tempo.** Voor interval en tempo kiest de eigenaar een vorm (korte, middellange of lange
    intervallen, heuveltraining, piramide, fartlek; duurtempo, tempoblokken, progressief tempo of wedstrijd-tempo),
    het aantal herhalingen of blokken, de afstand of tijd per herhaling en de pauze (`form`, `reps`, `rep_meters`,
    `rep_seconds`, `recovery_seconds`). De app vergelijkt dat met wat de ronde-analyse herkent: aantal reps, afstand
    of tijd per rep en de gemiddelde pauze. Een plan met alleen "6 × 800 m" telt als 4,8 km voor de schatting van de
    belasting; de warming-up en cooling-down zitten daar bewust niet in. De vorm is een label, geen voorschrift.
  - **Knop naar de beoordeling.** De prestatie-analyse van een training (`/performance/run/{id}`) linkt naar
    `/rate-training/{id}`, zodat je van de cijfers naar het plan- en uitvoeringsoordeel gaat zonder de training
    opnieuw te zoeken.
  - **Zes vaste punten** in `Automatische analyse`: Uitvoering (gelopen tegenover gepland tempo), Intensiteit
    (gemiddelde HR tegenover vergelijkbare trainingen, anders het tempoverschil), Intervallen (consistentie),
    Vermoeidheid (verval of ontkoppeling), Efficiëntie (EF tegenover vergelijkbare trainingen) en Herstel.
  - **Uitvoering per reps.** Bij een intervaltraining vergelijkt de app het tempo van de reps met het doeltempo,
    niet het gemiddelde van de hele training met warming-up. Bij tempo het tempoblok; bij een duurloop de hele run.
    De marge is ruimer bij een rustige duurloop (10 s/km of 3 %) dan bij tempo en intervallen (3 s/km of 1,5 %),
    met een "let op"-band daartussen. Alle marges zijn app-schattingen (klasse D), geen wetenschap.
  - **Verklaringen, geen excuses.** Het plan-kaartje zegt het wanneer de app een ander type training herkent, wanneer
    de pauzes tussen de reps korter werden (dan komt een deel van het verval daarvan), en wanneer het parcours
    heuvelachtig was. Het noemt ook wat de app niet kan beoordelen: je doel, RPE, het weer en je schema.
  - **Efficiëntie** gebruikt de bestaande EF (meter per hartslag) en vergelijkt met trainingen van dezelfde soort,
    dezelfde afstand (80-125 %), hetzelfde terrein en een hartslag binnen 10 bpm, uit de laatste 180 dagen.
    Onder drie vergelijkbare trainingen zegt de app niets. Binnen 2 % is geen duidelijk verschil.
  - **Herstel de volgende ochtend** leest HRV, rusthartslag, slaapduur en Body Battery bij het opstaan uit Garmin en
    toetst die aan de eigen norm van de 28 dagen vóór de training (Garmin's gebalanceerde HRV-band waar die bestaat).
    Zonder metingen toont de app geen kaart en verzint ze niets. Eén ochtend is expliciet geen bewijs.
  - **Tests.** `TrainingAnalysisExtraTest` (plan, EF, ochtend), `TrainingRatingPageTest` (tekst) en
    `RateTrainingControllerTest` (echte pagina in H2, inclusief het sjabloon). `:core:test` en `:runner:test` slagen.
  - **Bewust niet.** Geen algemene score, geen oorzaak en geen medische claim: verband blijft verband. De analyse
    vervangt de bestaande beoordeling niet, ze vult ze aan.

## 2.4. Persoonlijke trainingszones dynamisch aanpassen

**Status: geïmplementeerd (11 december 2026).** Er is een aparte pagina `/physiology` (profielmenu) met de vier
parameters uit het voorstel plus de zones die eruit volgen. Per waarde staan waarde, bron, datum van laatste update,
betrouwbaarheid en of ze automatisch of handmatig is; de voorbeeldrijen uit dit punt komen er letterlijk op terug
("Voorlopige schatting", "Persoonlijke baseline", "Garmin-meting", "Modelschatting").

- **Eén beleid in `core/.../physiology/Physiology.kt`:** *handmatig wint van gemeten, gemeten wint van geschat.*
  `maxHr`, `restingHr`, `lactateThresholdHr` en `criticalSpeed` geven alle vier een `ParameterValue` met bron, status,
  datum, betrouwbaarheid en `ParameterOrigin`. `HrZones.resolveMaxHr` kreeg dezelfde override-parameter, zodat elke
  pagina die de max-HR vraagt dezelfde waarde krijgt. `PersonalBaseline`, `TrainingAssessment`, `LoadService`,
  `PerformanceService`, `RaceService`, `CoachService`, `PeriodComparisonService`, `TrainingRatingService`,
  `SessionKindService`, `AiAnalysisService` en `FrontendController` geven de override door; de LTHR-override gaat naar
  de prestaties- en wedstrijdpagina, de rusthartslag-override naar de zones en de belastingpagina.
- **Eén foute meting raakt de rest niet.** De max-HR-schatting blijft de p95 van de runmaxima; vanaf
  `HrZones.SPIKE_PROOF_MIN_RUNS` (20) runs kan één uitschieter die niet meer zetten. Onder die grens zegt de pagina
  eerlijk "Voorlopige schatting" met de uitleg dat één uitschieter nog meetrekt, en de hoogste genegeerde waarde staat
  in de notitie. Een handmatige waarde buiten het toegestane bereik wordt geweigerd (120–230 bpm, 30–120 bpm,
  100–220 bpm, 2:00–15:00/km) en nooit opgeslagen, dus een typefout kan de zones niet verpesten.
- **Zones.** `PhysiologyZones.hrSet` is de enige plek die beslist welke hartslagzones de app gebruikt; zowel deze pagina
  (`hr`, met bron en uitleg) als de analyses (`PhysiologyOverrides.hrZoneSet`) vragen het daar. Zo kan de pagina geen
  andere zones tonen dan de rest van de app gebruikt. `PhysiologyZones` bouwt de vijf hartslagzones (Garmin, %max-HR of
  Karvonen) en de zes tempozones uit de kritische snelheid. Een handmatige max-HR laat de automaat naar %max-HR
  schakelen, anders zou de override alleen een getal op deze pagina veranderen. Een expliciete Garmin- of
  Karvonen-keuze zonder bruikbare data valt terug op wat wél kan, met een regel die zegt waarom. De keuze
  (`physiology_preference`) en de overrides (`physiology_override`) staan in twee nieuwe, additieve tabellen via
  `ddl-auto: update`; geen Flyway.
- **Opslag en caching.** `PhysiologyRepository` (interface in `core`) wordt in `runner` door JPA ingevuld.
  `PhysiologyOverrides` is het enige lees- en schrijfpunt, met een cache van 60 seconden per tenant; een schrijfactie
  wist die cache én de gecachte `PersonalBaseline`, zodat de nieuwe waarde meteen op elke pagina staat. De pagina zelf
  hergebruikt de gecachte per-run-analyses van `PerformanceService` voor de kritische snelheid.
- **Tests.** `core/src/test/.../PhysiologyTest.kt` (17 tests: volgorde handmatig/Garmin/schatting, uitschieter bij
  genoeg en te weinig runs, rusthartslag-baseline en mediaan, LTHR, kritische snelheid, zones en Karvonen, dezelfde set
  voor pagina en analyses, bereiken) en `LoadServiceTest` (een handmatige max- en rusthartslag komen door tot de
  belastingsreferentie). `:core:test` en `:runner:test` slagen.
- **In de browser nagekeken** (dev-profiel, H2, lokaal op 8091): de pagina rendert in donker en licht thema; max-HR
  handmatig op 199 zetten verandert de zones meteen naar 100–118 bpm (50–60 % van 199) en de hero naar "Je zones rusten
  op je eigen max-HR"; "Terug naar automatisch" herstelt de schatting; een waarde van 95 bpm geeft de foutmelding
  "Vul voor maximale hartslag een waarde in tussen 120–230 bpm"; de kritische snelheid 4:00/km vult de tempozones
  (drempel 4:00–4:33/km); Karvonen zonder rusthartslag en Garmin zonder Garmin-zones vallen terug met een uitleg. Ook op
  390 px breed nagekeken: de parameterkaarten, de zonekolommen en het invulveld stapelen netjes; de begrippenlijst staat
  daar in één kolom (net als op de andere pagina's) in plaats van in twee smalle.
- **Bewust niet.** Geen medische claim: de pagina noemt zichzelf instellingen en schattingen en zegt dat pijn zwaarder
  weegt dan elk getal. Geen geschiedenis per waarde (alleen de huidige waarde en haar datum), geen automatische
  detectie van een "foute" meting, en geen overname van de kritische snelheid in de wedstrijdvoorspelling: die blijft
  op de wedstrijdtijden en de bestaande fit rusten.

Je max-HR en hartslagzones zijn fundamentele inputs voor veel andere
berekeningen.

Ik zou daarom een afzonderlijk onderdeel maken voor je fysiologische
parameters:

-   Maximale hartslag.
-   Rusthartslag.
-   Lactaatdrempelhartslag.
-   Eventueel kritische snelheid.
-   Hartslagzones.
-   Tempozones.

Met per waarde:

-   Huidige waarde.
-   Bron van de waarde.
-   Datum van laatste update.
-   Betrouwbaarheid.
-   Automatisch geschat of handmatig ingesteld.

Voorbeeld:

  Parameter               Waarde Status
  -------------------- --------- -----------------------
  Max HR                 199 bpm Voorlopige schatting
  Rust HR                 50 bpm Persoonlijke baseline
  LTHR                   185 bpm Garmin-meting
  Kritische snelheid     4:00/km Modelschatting

Vooral de mogelijkheid om een automatische schatting te overrulen vind
ik belangrijk.

Je wilt vermijden dat één foutieve hartslagmeting al je andere analyses
beïnvloedt.

### 2.6. Wedstrijdvoorbereiding als afzonderlijke workflow

**Middel-hoge prioriteit — Functionaliteit**

**Status: geïmplementeerd (12 december 2026).** Er is een aparte pagina `/race/prep` (tab Voorbereiding onder Wedstrijd)
met één doelwedstrijd in het midden: datum, afstand, gewenste eindtijd en gewenst tempo. Tijd en tempo zijn hetzelfde
getal, anders ingevuld; als je beide invult en ze spreken elkaar tegen, weigert de app het doel in plaats van stil één
waarde te kiezen. Een doel instellen, wijzigen en verwijderen kan met POST op `/race/goal`, `/race/goal/{id}` en
`/race/goal/{id}/delete`; de dag waarop je het doel instelde blijft bij het wijzigen bewaard.

De pagina zet naast elkaar: de huidige voorspelling met bandbreedte, het doel en het verschil, de evolutie van de
voorspelling voor die afstand, je eerdere wedstrijden op ongeveer die afstand (elk met de voorspelling van vóór die
dag), de fitheid en training, de belasting van de laatste 7 dagen tegenover je gemiddelde week, en het herstel voor
wedstrijdtempo. De evolutie komt uit `core/.../race/RaceProgress.kt`: eerst de dagelijks bevroren voorspellingen
(PredictionLog, nooit herberekend) als die er genoeg zijn, anders de wekelijkse walk-forwardreeks met alleen de
gegevens van dat moment. Een richting ("sneller", "nagenoeg gelijk", "trager") volgt pas boven de
`TREND_LIMIT_PCT` van het fitheidsblok en pas na vijf bevroren dagen over veertien dagen of zes weken; daaronder zegt
de pagina "nog te kort om iets te zeggen". Dat de voorspelling sneller werd, is nooit een belofte voor de
wedstrijddag: de pagina noemt ook de gemiddelde fout bij je eerdere wedstrijden en zegt uitdrukkelijk dat de app geen
trainingsschema geeft en geen prestatieverbetering belooft. De drempels (`progressMinPoints`, `progressMinDays`,
`progressMinWeeks`, `progressDays`) zijn voorstellen van de app, geen extern gevalideerde waarden.

Getest in `core/.../race/GoalEvolutionTest.kt`, `runner/.../analysis/RaceServiceTest.kt` en
`runner/.../garmin/RaceControllerTest.kt` (instellen, wijzigen, verwijderen, tegenstrijdige tijd en tempo, GET/POST,
geen oordeelwoorden in de tekst). Core- en runner-tests zijn groen. Nog te doen volgens `ui-guidelines.md` §7: de
pagina op echte data in een browser bekijken; dat kan alleen op de machine met de echte database.

**(16 december 2026):** bij die controle bleek de tegel "Belasting laatste 7 dagen" te vergelijken met een
gemiddelde week die de laatste 7 dagen zelf meerekende, waardoor elk verschil kleiner leek dan het is. `RaceWeek.loadPct`
(`core/.../race/Readiness.kt`) gebruikt nu dezelfde niet-overlappende basis als `/load`
(`Rolling.baselineBefore`), met dezelfde regel dat de 7 dagen volledig bekend moeten zijn. De tegeltekst op
`/race/prep` en `/race` zegt daarom "van je gemiddelde week van de 4 weken daarvoor". De fix is getest
(`ReadinessTest`) maar nog niet gedeployed.

Maak het mogelijk om een doelwedstrijd centraal op te volgen.

De gebruiker moet een wedstrijd kunnen selecteren met:

- Wedstrijddatum.
- Afstand.
- Gewenste eindtijd.
- Gewenst wedstrijdtempo.

De applicatie combineert vervolgens:

- Huidige wedstrijdvoorspelling.
- Historische wedstrijdresultaten.
- Recente trainingsprestaties.
- Trainingsbelasting.
- Herstelstatus.
- Ontwikkeling van de conditie richting de wedstrijd.

Toon de evolutie richting het wedstrijddoel en maak duidelijk of de voorspelling daadwerkelijk verbetert. Je moet ook het wedstrijddoel kunnen instellen, verwijderen of wijzigen.

Laat de applicatie geen trainingsschema of prestatieverbetering beloven die niet door de beschikbare gegevens wordt ondersteund.

### 2.7. Automatisch verklaren van afwijkende trainingen

**Hoge functionele waarde — Functionaliteit**

Wanneer een training sterk afwijkt van de gebruikelijke prestaties, moet de applicatie proberen te verklaren waarom.

Bijvoorbeeld:

- Lagere efficiëntie dan normaal.
- Hogere hartslag bij hetzelfde tempo.
- Onverwacht tempoverval.
- Slechtere intervalconsistentie.
- Afwijkende herstelwaarden na de training.
- Trailtraining in plaats van asfalt.
- Verhoogde vermoeidheid door een eerdere intensieve training.
- Hoogtemeters of terrein dat afwijkt van de gebruikelijke trainingen.

Combineer daarvoor relevante gegevens zoals:

- Hoogtemeters en terrein.
- Temperatuur indien beschikbaar.
- Gemiddelde hartslag.
- Tempo en GAP.
- Trainingsbelasting.
- Herstelmetingen.
- Vergelijkbare historische trainingen.

Maak onderscheid tussen vastgestelde oorzaken, mogelijke verklaringen en factoren die niet te bepalen zijn.

Het doel is niet om iedere afwijking een oorzaak toe te kennen, maar om de gebruiker sneller inzicht te geven in wat er mogelijk gebeurd is.

**Status: geïmplementeerd (12 december 2026).** De zuivere analyse staat in `core/.../explain/Deviations.kt`; de
runner vult ze met de bestaande per-run analyses (`PerformanceService.allAnalyses`) en de bestaande
belasting/herstelcontext (`LoadService.snapshot`). Er zijn twee plekken: de pagina `/deviations` (menu
"Verklaringen") somt de afwijkende trainingen van de laatste 90 dagen op met hun verklaring, en elke afwijkende
training op `/performance/run/{id}` heeft een blok "Waarom deze training afweek". De app meet vijf soorten afwijkingen
(efficiëntie, hartslag bij hetzelfde tempo, tempo, intervalconsistentie en herstel de ochtend erna) en zet de
verklaringen in de drie gevraagde bakken: **vastgesteld** (de app kan de factor meten én controleren, bijvoorbeeld
omdat het verschil op hellingsgecorrigeerd tempo verdwijnt), **mogelijk** (terrein, ondergrond, temperatuur, duur,
belasting, herstel vooraf) en **niet te bepalen** (ontbrekende seconde-data, te weinig vergelijkbare trainingen, geen
temperatuur- of herstelmeting, en wat de app principieel niet ziet: slaapkwaliteit, stress, voeding, een opkomende
verkoudheid of een blessure). Een afwijking telt pas boven dezelfde praktische drempels als de Prestaties- en
Patronen-pagina's (3 % efficiëntie en tempo, 2 bpm hartslag, 2 procentpunt intervalconsistentie) en pas met minstens
vijf vergelijkbare eerdere trainingen (drie met dezelfde intervalopbouw). De vergelijking gebruikt alleen trainingen
vóór de doeldag, nooit de toekomst. Alle drempels zijn voorstellen van de app (klasse D), geen gevalideerde
wetenschap; de pagina's zeggen dat er expliciet bij. Er zijn core-tests voor de drie bakken, de
vergelijkbaarheidsdrempels, intervallen, herstel en de rapporttellingen, en runner-tests voor de service op een
nep-repository. Productie is niet aangeraakt.

**Uitbreiding (15 december 2026): acute trainingsbelasting als verklaring voor afwijkende herstelwaarden.** De
detectie volgt nu tot drie ochtenden na een training (`ExplainConfig.recoveryMornings`) en gebruikt daarvoor de
bestaande `MorningAfterAnalysis` (vier herstelwaarden, eigen 28-daagse norm, Garmin HRV-band) en de bestaande
belastingsdefinities (`LoadSession`, TRIMP, `HardSessions`, sessieklassen). Een wedstrijd, interval-, tempo- of lange
duurloop (of een andere zware sessie volgens de bestaande hard-regel) in het venster levert een **mogelijke**
verklaring `Acute trainingsbelasting`; nooit een vastgestelde. Met echte start- en wektijden geldt 36 uur als acute
reactie en 72 uur als mogelijk langer effect, anders de kalenderdatums met een venster van maximaal drie ochtenden.
Zonder hartslag blijven duur en afstand bruikbaar (persoonlijke p90-duurfallback). De historische onderbouwing
hergebruikt `ResponseAnalyzer.byClass` en `recoveryTimes` over de volledige beschikbare historiek (niet beperkt tot
180 dagen) en noemt alleen een verband bij voldoende vergelijkbare sessies; anders blijft de algemene fysiologische
uitleg staan. De UI toont de factor automatisch in de bestaande drie bakken en noemt per afwijkende ochtend welke
herstelwaarden afwijken; Body Battery krijgt de expliciete kanttekening dat het een samengestelde Garmin-score is.
Core-tests staan in `RecoveryLoadTest` (de tien gevraagde scenario's plus historiek, timinggrens, richting en een te korte wedstrijd).

**Belastingbasis (16 december 2026):** de factor `Belasting vooraf` op `/deviations` vergeleek de 7 dagen vóór de
training met een 28-daagse basis die die 7 dagen zelf meerekende; een zware week tilde zo haar eigen referentie op.
Dat is nu dezelfde niet-overlappende basis als op `/load` (`Rolling.baselineBefore`, met de regel dat alle 7 dagen
bekend moeten zijn). Zonder die fix bleef een week die echt 20 % boven de basis lag op 14 % steken en viel hij onder de
drempel van 15 %, waardoor de verklaring stil wegviel. Runner-test in `DeviationServiceTest`.

**Gecontroleerd op echte data (16 december 2026):** de Kerstloop Brugge (11 december 2026, 5,0 km in 18:59,
gemiddeld 3:47/km en 182 bpm) wordt in `/deviations` en in het blok "Waarom deze training afweek" geclassificeerd als
**mogelijk**, met de factor `Acute trainingsbelasting` onder "Mogelijk" en niets onder "Vastgesteld". De ochtend erna
wijken 2 van de 4 herstelwaarden af (HRV en Body Battery; Body Battery met de kanttekening dat het een samengestelde
Garmin-score is). De wedstrijd ligt 1 ochtend vóór de afwijkende ochtend en de intensieve intervaltraining
W5 T2 Afbouwintervallen 3 ochtenden ervoor, beide binnen het venster. Op `/deviations` staat bij Kerstloop Brugge
"1 mogelijk · 4 niet te bepalen"; de enige vastgestelde verklaring op die pagina hoort bij een andere training.


## 2.8. Feature: Weekly Planner & Training Forecast

**Status:** done. Audit, core, runner, frontend, AI en historische validatie zijn uitgevoerd; zie `weekly_recommendation.md` §0.6 voor de stand per fase, de afwijkingen en de beperkingen. Een tweede, kritische audit op echte data (10 december 2026, met replay van acht beslismomenten) staat in §0.7 van datzelfde document: drie bevindingen zijn daar hersteld (loopdagen uit de laatste acht volledige weken in plaats van het hele laadvenster, kwaliteitsdoel uit de eigen weken zodat twee kwaliteitstrainingen per week weer mogelijk zijn, en een weektotaal dat bij een wedstrijddag zonder afstand een ondergrens is in plaats van "onbekend"), de rest is als beperking gedocumenteerd. Productie is niet aangeraakt; het werk is daarna gecommit.

**Hoge prioriteit — Functionaliteit**

Zie `weekly_recommendation.md` voor de volledige functionele en technische specificatie.

Lees eerst het volledige bestand `weekly_recommendation.md` en analyseer vervolgens de bestaande architectuur en implementatie.

**Implementatie-instructies:**
1. Volg de volledige functionele specificatie in `weekly_recommendation.md`.
2. Hergebruik bestaande analyses, services, modellen en beslissingslogica waar mogelijk. Introduceer geen dubbele logica naast de bestaande Daily Advisor.
3. Werk gefaseerd volgens de implementatiefases in `weekly_recommendation.md`. Begin met een architectuuraudit en concreet implementatieplan voordat je code wijzigt.
4. Implementeer iedere fase volledig, inclusief relevante tests en integratie met de bestaande applicatie, voordat je naar de volgende fase gaat.
5. Valideer de functionaliteit met bestaande historische Garmin- en Strava-data waar mogelijk.
6. Behoud alle bestaande functionaliteit en voorkom regressies in de Daily Advisor.
7. Update `weekly_recommendation.md` tijdens de implementatie met de status, uitgevoerde wijzigingen, testresultaten, resterende aandachtspunten en eventuele afwijkingen van de oorspronkelijke specificatie.
8. Vink onderdelen van de Definition of Done uitsluitend af wanneer ze daadwerkelijk geïmplementeerd en getest zijn.

**Belangrijk:** maak geen onnodige architecturale wijzigingen en introduceer geen nieuwe beslissingsregels wanneer bestaande logica hergebruikt kan worden. De Daily Advisor blijft de enige dagelijkse beslissingslaag; de Weekly Planner vormt de meerdaagse planningslaag daarboven.

**Definition of Done:** de volledige functionaliteit uit `weekly_recommendation.md` is geïmplementeerd, geïntegreerd, getest en gedocumenteerd.

# 3. Frontend UI/UX: wat ik fundamenteel zou veranderen

Mijn algemene mening: je frontend moet minder een verzameling
statistische dashboards zijn en meer een persoonlijke coachinginterface.

Je hebt veel data. De uitdaging is niet om die allemaal te tonen, maar
om de juiste informatie op het juiste moment te tonen.

## 3.1. Dashboard volledig herstructureren

**Zeer hoge prioriteit --- Frontend**

**Status: geïmplementeerd (12 december 2026).** Het dashboard is nu een startscherm van vijf blokken, niet meer een
analysepagina. `DashboardPage` levert alles; `dashboard.html` toont het.

-   **Kop**: begroeting met datum, rechts één periodekeuze (`fragments :: rangeFilter`, dezelfde opties als de
    grafieken) en één syncregel met "laatst bijgewerkt om …" die naar Instellingen → Gegevens linkt. Geen rij knoppen.
-   **Vandaag**: het hero-blok met de bestaande `conclusion`-kaart, het type training, afstand en duur, één zin
    waarom, het alternatief bij vermoeidheid, de wedstrijdregel ("Kerstloop · nog 8 dagen") en twee knoppen: "Waarom
    deze training?" naar `/today` en "Klacht noteren" naar `/pain#log`.
-   **Status in de periode**: vier tegels met een woord, een sparkline en een link: Herstel (`/recovery`), Belasting
    (`/load`), Conditie (`/performance`, met twee lijnen: rustige lopen doorlopend, intervallen gestippeld) en
    Wedstrijd (`/race`, valt weg zonder doel, dan worden het drie tegels). Daaronder één totalenregel met dezelfde
    periodekeuze.
-   **Week**: de zeven dagen als één strook met hol = gepland, vol = gedaan en de kleur van de zwaarte, "18 van 32 km"
    rechts en pijltjes naar de vorige en volgende week; een klik opent de dag of de week.
-   **Laatste training**: één kaart met naam, afstand, tempo en het oordeel uit de trainingsanalyse.

Elke tegel vraagt het oordeel aan de analyse die er al is (`HrvClassifier`, de acute band van `LoadService`,
`FitnessView`, `RaceFmt`); er is geen nieuwe beslissingslogica bijgekomen. Signalen staan alleen op het dashboard als er
iets te doen is, als één smalle regel boven de kop. Wat verdween en waar het heen ging: het totaaloverzicht met
periodefilter werd de totalenregel, "Wekelijks volume" staat op Belasting, de grafiek "Evolutie loopniveau" verhuisde
naar Prestaties als "Rustig en intervallen per maand", de records staan op `/pbs` en de syncknoppen in Instellingen →
Gegevens (de owner-instellingenpagina bestaat daardoor ook met de multi-user-vlag uit, zie `FlagOffContextTest`).

Dit zou mijn eerste frontendwijziging zijn.

**De stand vóór de ombouw (12 december 2026), als onderbouwing:** het dashboard beantwoordt één vraag: **wat doe ik
vandaag, en sta ik er goed voor?** Al de rest staat op de pagina's erachter. Het toonde zeven blokken (dagadvies, week,
totaaloverzicht met periodefilter, wekelijks volume, evolutie loopniveau, laatste trainingen, records) plus een rij
syncknoppen. Dat was een analysepagina, geen startscherm.

De opbouw, van boven naar onder, met maximaal vijf blokken:

1.  **Kop**: begroeting en datum ("Goedemorgen · zaterdag 12 december").
    Rechts één periodekeuze en één klein sync-icoon met "laatst
    bijgewerkt om 06:00". Geen rij knoppen.
2.  **Vandaag** (het hero-blok, de meeste ruimte): het type training,
    duur of afstand, één zin waarom, en één knop "Waarom deze training?"
    naar `/today`. Valt de dag in een wedstrijdweek, dan staat het
    aftellen hier als één regel ("Kerstloop · nog 8 dagen"), niet als
    eigen kaart.
3.  **Status in de gekozen periode**: vier tegels op één rij, elk met een
    woord, een kleine sparkline over de periode en een link naar de
    pagina erachter: Herstel (`/recovery`), Belasting (`/load`), Conditie
    (`/performance`), Wedstrijd (voorspelde tijd voor het doel,
    `/race`). Zonder doelwedstrijd valt de vierde tegel weg; de rij
    wordt dan drie tegels breed. Onder de tegels één regel met de totalen
    van de periode: "142 km · 16 runs · 13 u 20 · 1.840 hm".

    De tegel **Conditie** toont twee kleine lijnen in plaats van één: de
    efficiëntie van rustige lopen (doorlopend) en van intervallen
    (stippellijn), per maand, zoals de huidige grafiek "Evolutie
    loopniveau". Zo blijft zichtbaar als het ene stijgt en het andere
    niet. Het woord op de tegel blijft het totaaloordeel van de
    conditietrend. Een klik opent de volledige grafiek op Prestaties.
4.  **Week**: de zeven dagen als één strook, per dag gepland en
    gedaan samen (bolletje leeg = gepland, vol = gedaan, kleur =
    zwaarte), met de kilometers "18 van 32 km" rechts. Pijltjes ‹ › gaan
    naar de vorige of volgende week. Klik op een dag om naar de week te
    gaan. Dit vervangt de huidige weekstrook én de grafiek "Wekelijks
    volume".
5.  **Laatste training**: één kaart met de laatste run (naam, afstand,
    tempo, kleine kaart of hartslagzones) en het oordeel uit de
    trainingsanalyse in één zin. Klik opent de trainingspagina.

Signalen staan alleen op het dashboard **als er iets te doen is**, als
één smalle regel boven de kop, maximaal één tegelijk: een pijnlog van
de laatste 7 dagen met een stijgende trend, ontbrekende Garmin-data
voor vandaag, of een dag zonder plan. Zonder signaal is er geen regel.
De waarschuwing over een verlopen Garmin-sleutel staat al in de layout
en blijft daar.

Wat van het dashboard verdwijnt, en waar het naartoe gaat:

  Nu op het dashboard                Nieuwe plek
  ---------------------------------- --------------------------------------------
  Totaaloverzicht met periodefilter  Eén regel onder de statustegels, zelfde periodekeuze
  Wekelijks volume                   Belasting, "Opbouw per week"
  Evolutie loopniveau                Twee lijnen in de tegel Conditie; de volledige grafiek naar Prestaties
  Persoonlijke records               Records (`/pbs`)
  Syncknoppen en "Meer opties"       Instellingen, blok "Gegevens"

De volledige grafiek "Evolutie loopniveau" krijgt op Prestaties een
eigen sectie, **Rustig en intervallen per maand**, direct onder
Conditietrend. Die sectie bestaat daar nog niet: Conditietrend meet
alleen het stabiele deel van stabiele runs, deze grafiek zet rustige
lopen en intervallen naast elkaar. De grafiek verhuist ongewijzigd: de
staven met het aantal lopen en reps, de open punten bij weinig data,
de klik op een maand en de uitleg "Hoe lees ik deze grafiek?". Ze volgt
de periode van Prestaties; bij een klik vanaf de tegel is dat de
periode van het dashboard.

**Periodekeuze.** Het dashboard heeft één periodekeuze voor de hele
pagina, rechts in de kop, niet een filter per blok: 4 wk (standaard) ·
3 mnd · 6 mnd · 1 jaar · alles · eigen periode. Dezelfde knoppen als op
de grafieken (zie 3.3). Nu bestaan er twee periodekeuzes met andere
opties (`fragments :: periodFilter` met "Laatste maand", `chartRange`
met "Laatste 3 maanden"); die worden één fragment, dat hier en op elke
grafiek gebruikt wordt.
De keuze geldt voor de statustegels en de totalen. Het advies van
vandaag en de laatste training hangen niet van een periode af; de
weekstrook heeft haar eigen pijltjes. Een klik op een tegel opent de
pagina erachter met dezelfde periode, zodat de grafiek daar hetzelfde
venster toont als de sparkline. De keuze blijft bewaard tot de gebruiker
een andere kiest.

Pijn loggen krijgt geen formulier op het dashboard. In het hero-blok
staat naast "Waarom deze training?" een tweede, rustige link "Klacht
noteren" die `/pain` opent met het formulier al open.

De belangrijkste ontwerpkeuzes:

1.  Eerst een conclusie, dan de onderliggende cijfers.
2.  De dagelijkse aanbeveling krijgt de meeste ruimte.
3.  Elke tegel is één woord plus een trend, geen tabel.
4.  Niets op het dashboard dat ook op een detailpagina staat in een
    andere vorm: het dashboard vat samen en linkt door.
5.  Op een telefoon staan de blokken onder elkaar in dezelfde volgorde;
    de statustegels worden een raster van 2 × 2.

Je bestaande `todayPage` en `weekPage` zijn hiervoor al de basis. Er
komt geen nieuwe beslissingslogica: elke tegel toont het oordeel dat de
pagina erachter al geeft (`HrvClassifier`, de belastingconclusie, de
conditietrend, de voorspelling van `/race`).

## 3.2. Maak een betere navigatiestructuur

**Hoge prioriteit --- Frontend**

**Status: geïmplementeerd (13 december 2026).** De topbalk heeft vijf onderdelen (Vandaag, Planning, Trainingen,
Analyse, Wedstrijd) en één profielmenu; de tabbalk komt uit `frontend/Navigation.kt` via `fragments :: tabs`, de
weergaven blijven `.seg`. De samenvoegingen zijn doorgevoerd: `/coach` verwijst naar `/physiology` (met Loopprofiel),
`/rate-training` naar `/activities` (met de run-kiezer), en één training heeft één kop met Overzicht · Analyse ·
Beoordeling. Op een telefoon staan de vijf onderdelen als vaste balk onderaan.

**Stand vóór de ombouw (gecontroleerd op 12 december 2026, hier als onderbouwing).** De balk bevat
Dashboard, drie uitklapmenu's (Trainingen 3, Analyse 9, Coach 9: samen
21 links), Instellingen en Gebruikers, plus losse thema- en menuknoppen.
Daarnaast bestaan pagina's die alleen via een andere pagina te vinden
zijn: `/load/response` en `/race/history` (als `.seg` bovenaan Belasting
en Wedstrijd), `/performance/run/{id}` en `/rate-training/{id}`. Er is
geen afmeldlink in de layout (alleen op `/setup`). Het dashboard uit 3.1
is gebouwd; de navigatie is nog de oude. `docs/ui-guidelines.md` §9
beschrijft al de drie niveaus hieronder als doel, met een
overgangsregel zolang de oude balk er nog staat.

Overlap die de navigatie nu zichtbaar maakt:

-   **Profiel en Fysiologie.** `/coach` en `/physiology` tonen allebei
    hartslagzones. `/coach` heeft bovendien een eigen formulier voor de
    rusthartslag (`POST /coach/rhr`), naast de override op `/physiology`:
    twee invoerplekken voor één parameter, terwijl `Physiology` de enige
    beslisser hoort te zijn. `/coach` toont ook wedstrijdvoorspellingen
    (die staan op `/race`) en een eigen syncknop (`/coach/sync`).
-   **Week, Weekplanning, Volgende training, Vandaag.** `/week` en `/plan`
    bewaren hetzelfde plan (`PlanService`), maar via twee editors: `/week`
    zet per dag alleen soort en kilometers, `/plan` de volledige dag
    (structuur, tempobanden, notitie). `/next-training` is het advies voor
    één geplande training, `/today` de uitleg van het dagadvies. Vier
    menu-items voor één vraag: "wat doe ik deze week?".
-   **Wedstrijd.** `/race`, `/race/prep` en `/race/history` zijn al één
    trio met een `.seg`, maar Voorbereiding staat daarnaast als eigen
    menu-item, en beide pagina's tonen het doel in een eigen vorm
    ("Doelen" tegenover "Doelwedstrijd").
-   **Eén training op vier plekken**: `/activity/{id}` (met knoppen
    "Beoordeling" en "Prestatie-analyse"), `/performance/run/{id}` (met
    "Waarom deze training afweek"), `/rate-training/{id}` en de
    samenvatting op `/deviations`. De lijst `/rate-training` is een tweede
    trainingslijst (laatste 50) naast `/activities`, en de enige plek
    buiten `/compare-runs` waar je runs aanvinkt om te vergelijken.
-   **Drie vergelijkingspagina's**: `/compare-runs`, `/compare`, `/blocks`.

### De regel: drie niveaus, elk met één vaste component

1.  **Onderdeel** (de topbalk): vijf woorden, geen uitklapmenu's. Op een
    telefoon een vaste balk onderaan met icoon en label.
2.  **Tabblad** (een tabbalk direct onder de paginatitel): zusterpagina's
    binnen een onderdeel, elk met een eigen URL. Eén fragment,
    `fragments :: tabs(section, active)`, gevoed door één lijst in code
    (geen links die per template worden overgetypt).
3.  **Weergave** (de bestaande `.seg` in de paginakop of een kaartkop):
    varianten binnen één onderwerp, zoals Dag · Week · Maand op Herstel of
    de zonemethode op Prestaties. Een weergave mag een eigen URL houden.

Nooit dieper dan drie niveaus, nooit tabbladen in tabbladen, en een
niveau ziet er overal hetzelfde uit. Tabbladen zijn een onderstreepte
rij (geen pillen), weergaven de `.seg`; zo ziet de gebruiker aan de vorm
op welk niveau hij klikt.

### Indeling: elke pagina heeft één plek

  Onderdeel        Tabbladen (route)                                                     Weergaven en dieptepagina's
  ---------------- --------------------------------------------------------------------- ---------------------------------------------------------------------------
  **Vandaag**      geen (`/`, het dashboard uit 3.1)                                     `/today` ("Waarom deze training?", met terugpijl naar Vandaag)
  **Planning**     Week (`/week`) · Plan bewerken (`/plan`)                              Een dag in de week opent `/next-training?date=…` als dagdetail
  **Trainingen**   Alle trainingen (`/activities`) · Records (`/pbs`) · Vergelijken      Vergelijken: Trainingen (`/compare-runs`) · Periodes (`/compare`) · Blokken (`/blocks`); één training: zie hieronder
  **Analyse**      Belasting (`/load`) · Herstel · Prestaties · Patronen · Klachten      Belasting: Belasting · Reactie op training (`/load/response`); Patronen: Patronen · Afwijkende trainingen (`/deviations`); Herstel: Dag · Week · Maand
  **Wedstrijd**    Voorbereiding (`/race/prep`) · Voorspelling en pacing (`/race`) · Terugblik (`/race/history`)   ---

Rechts in de balk staat één profielmenu (rondje met de initiaal):
Profiel en zones (`/physiology`), AI-analyse (`/ai`), Instellingen
(`/settings`, met het blok Gegevens en `/backfill`), Gebruikers (alleen
eigenaar, alleen met multi-user), de themakeuze (licht · donker ·
systeem, in plaats van de losse knop) en Afmelden (alleen als er een
login is). De topbalk bevat daarmee: merk, vijf onderdelen, profielmenu.
Niets anders.

Pagina's buiten de navigatie blijven buiten de navigatie: `/login`,
`/register`, `/setup`, `/unavailable`, de foutpagina en de JSON-routes
(`/…/data`, `/garmin/matches/*`).

### Samenvoegingen

-   **Planning.** Er komt geen tweede opslag bij; die is al één. Wel één
    bewerkplek: `/plan` is de editor. Het snelle formulier op `/week`
    (`POST /week/plan`, soort en kilometers) blijft als "Snel aanpassen"
    met een link "Volledig bewerken" naar de dag op `/plan`. Een klik op
    een dag in `/week` opent `/next-training` met die datum ingevuld.
    De Daily Advisor blijft de enige beslissingslaag; alleen schermen
    worden samengevoegd. `/today` hoort bij Vandaag, niet bij Planning.
-   **Eén pagina per training.** `/activity/{id}`, `/performance/run/{id}`
    en `/rate-training/{id}` krijgen één gedeelde kop
    (`fragments :: runHeader(a, active)`: naam, datum, kerncijfers, tabs
    Overzicht · Analyse · Beoordeling). De drie controllers en URL's
    blijven; voor de gebruiker is het één pagina. Analyse verschijnt alleen
    als de run detailmetingen heeft (nu `stravaUsed`), Beoordeling alleen
    bij een run; een fietstocht heeft alleen Overzicht. De verklaring
    ("Waarom deze training afweek") staat in Analyse.
-   **Eén trainingslijst.** `/activities` krijgt de bestaande
    run-kiezer (`form[data-pick]` uit `layout.html`): aanvinken en
    "Vergelijk" start Vergelijken. Daarmee is de lijst `/rate-training`
    overbodig; die route verwijst door naar `/activities`.
-   **Vergelijken.** Eén tabblad, drie weergaven met één gedeelde kop.
    Standaard Trainingen; de drie bestaande pagina's en hun parameters
    blijven werken.
-   **Patronen en afwijkingen.** `/patterns` en `/deviations` gaan over
    hetzelfde ("wat valt de app op in je runs") en worden twee weergaven
    van het tabblad Patronen. Beide houden hun eigen periode en URL.
-   **Belasting.** `/load/response` blijft een weergave van Belasting,
    geen sectie op dezelfde pagina: Belasting is al de langste pagina, en
    de `.seg` bestaat al.
-   **Wedstrijd.** Met een doelwedstrijd opent Wedstrijd op
    Voorbereiding, zonder doel op Voorspelling en pacing. De doelkaart
    wordt één fragment dat op beide pagina's staat. Het losse menu-item
    "Wedstrijdvoorbereiding" verdwijnt.
-   **Profiel en zones.** `/physiology` wordt de pagina; `/coach` verwijst
    ernaar door. Het loopprofiel en het weekvolume van `/coach` krijgen
    een sectie "Loopprofiel" onderaan `/physiology`. De zones van `/coach`
    vervallen (die van `/physiology` volgen al `hrSet`), de
    wedstrijdvoorspellingen ook (die staan op `/race`), net als
    `/coach/sync` (sync staat in Instellingen). De rusthartslag die via
    `/coach/rhr` is bewaard, wordt eenmalig een handmatige override in
    `Physiology`, zodat er één invoerplek en één bron blijft; `PhysiologyService`
    en `LoadService` lezen dan niet meer apart uit `StravaTokenRepositoryImpl`.
-   **AI** is geen menu-item meer maar een knop in elke paginakop
    (zie 3.5). `/ai` voor de hele historiek staat in het profielmenu.
-   **Beheer** (`/backfill`, syncopties, export) staat in Instellingen.

### Wat ervoor moet gebeuren

-   **Beschikbaarheid per gebruiker.** Tabbladen volgen
    `@tenantCaps.available(path)` zoals het huidige menu: een tabblad dat
    niet bestaat voor de bron van de gebruiker wordt niet getoond, en een
    onderdeel zonder beschikbare tabbladen verdwijnt. Een tab leidt nooit
    naar `/unavailable`.
-   **Actief onderdeel.** Eén tabel in code koppelt elk pad aan onderdeel
    en tabblad (ook `/activity/…`, `/performance/run/…`, `/today`,
    `/next-training`), in plaats van de `data-match`-tekenreeksen in
    `layout.html`. Dezelfde tabel levert de tabbalk en het label van de
    actieve onderdeelknop.
-   **Doorverwijzingen** voor wat verdwijnt: `/coach` → `/physiology`,
    `/rate-training` → `/activities`. Querystrings gaan mee. Alle andere
    routes blijven echte pagina's, zodat bladwijzers en links in
    AI-prompts niet breken.
-   **Opruimen**: de dropdown-code in `layout.html` (plaatsing van
    panelen, één open tegelijk, Escape) en de `.nav-panel`-stijlen
    verdwijnen; de links "Weekplanning", "Profiel" en "Naar Dashboard"
    in templates wijzen naar de nieuwe namen.
-   **Documentatie**: in `docs/ui-guidelines.md` §9 de overgangsregel
    schrappen zodra de nieuwe balk staat; de tabel Key Endpoints in
    `AGENTS.md` bijwerken voor `/coach` en `/rate-training`.

### Hoe het eruitziet

Premium betekent hier: rustig, vast en voorspelbaar (zie de visuele
regels in 3.4).

-   **Topbalk**: de bestaande donkere balk (`--topbar-bg`). De vijf
    onderdelen in Barlow Condensed, 600, licht gespatieerd; het actieve
    onderdeel wit met een accentstreep van 2 px onderaan, de andere
    gedempt. Geen iconen in de balk op desktop.
-   **Tabbalk**: één rij tekstlinks onder de titel op een haarlijn
    (`--line`), het actieve tabblad met dezelfde accentstreep als de
    topbalk. Zo is de taal van "waar ben ik" overal dezelfde. Op een
    telefoon schuift de rij zijwaarts met een zachte vervaging aan de rand.
-   **Kleverigheid**: alleen de topbalk en de `.toc` blijven staan; de
    tabbalk scrollt mee. Nooit drie kleverige lagen.
-   **Telefoon**: de vijf onderdelen als balk onderaan (icoon 24 px +
    label 12 px, tikvlak 56 px, `env(safe-area-inset-bottom)`); bovenaan
    alleen merk en profielmenu. Eén iconenset, lijndikte gelijk aan het
    merkteken, als SVG-sprite in `/img/icons.svg`.
-   **Overgangen**: geen animatie bij het wisselen van tabblad behalve de
    accentstreep (150 ms, uit bij `prefers-reduced-motion`).

Resultaat: vijf woorden in de navigatie in plaats van 21 links, en elke
pagina heeft precies één plek. Klaar als elke pagina uit de tabel
hierboven bereikbaar is in hoogstens twee klikken vanaf de topbalk, het
actieve onderdeel en tabblad overal klopt (ook op dieptepagina's), en de
balk op 375 px breed zonder afbreken past, in licht en donker.

## 3.3. Maak grafieken interactiever

**Middel-hoge prioriteit --- Frontend**

**Stand vóór de omzetting (13 december 2026), hier als onderbouwing.** Er staan ruim veertig grafieken in veertien templates,
elk met een eigen inline `new Chart(...)`-script. `window.RC` in
`layout.html` geeft al gedeelde stijl (thema, aslabels, `fullDate`) en
klikbare punten (`RC.link`, `rangeUrl`, `idsUrl`), maar elke pagina
beslist zelf over tooltips, gaten, markeringen en periode. Het resultaat
is dat dezelfde handeling per pagina anders werkt.

Ik zou de grafieken interactiever maken in plaats van er meer toe te
voegen, en vooral: **elke tijdgrafiek gedraagt zich hetzelfde**. Daarom
één bouwsteen, `RC.timeChart(canvas, spec)` in een eigen bestand
`static/js/charts.js` (zie 3.7), die de pagina's een voor een overnemen.

Het gedrag van elke tijdgrafiek:

-   **Hover**: een verticale hulplijn en één tooltip met de volledige
    Nederlandse datum, de waarde met eenheid en de naam van de run. Op
    een telefoon: tikken in plaats van hover, de tooltip blijft staan
    tot een tweede tik.
-   **Klik op een punt** opent de training (`/activity/{id}`); een klik op
    een dag zonder run opent die dag op Herstel (`/recovery?date=…`); een
    klik op een week of maand opent de lijst van die periode
    (`RC.rangeUrl`, bestaat al).
-   **Periode**: de periode die je *bekijkt* is de gedeelde
    `fragments :: rangeFilter` uit 3.1 (4 wk · 3 mnd · 6 mnd · 1 jaar ·
    alles · eigen periode), bovenaan de pagina, één keer. De
    *rekenvensters* (`windowForm`, bijvoorbeeld de 28 dagen van een norm)
    blijven instelbaar, maar verhuizen naar een ingeklapte "Instellingen
    voor deze berekening" bij de sectie. Twee soorten periodes die er nu
    hetzelfde uitzien, krijgen zo elk hun eigen plek.
-   **Vergelijk met vorige periode**: één schakelaar die de vorige
    periode van dezelfde lengte als grijze lijn achter de huidige legt.
-   **Gedeelde markeringen** op elke tijdas, uit één plugin: wedstrijden
    (vlaggetje), pijnlogs (stip, klik opent de log; bestaat al op
    Belasting) en dagen zonder data (gearceerd, nooit als nul, en nooit
    een rechte lijn over een gat; zie 1.1).
-   **Ruw en gemiddelde**: ruwe punten licht, het voortschrijdend
    gemiddelde als doorlopende lijn.
-   **Onzekerheid** als band, alleen waar die statistisch zinvol is
    (zie 1.3). Gestippeld blijft "app-schatting", zoals in de rest van de app.

**Klik op een afwijkend datapunt en zie waarom het afwijkt.** Afwijkende
punten krijgen een ring. Een klik opent een paneel naast de grafiek (op
een telefoon een paneel van onderaan) met de uitleg die
`/performance/run/{id}` al toont onder "Waarom deze training afweek":
hoogtemeters, temperatuur, hartslag, de vergelijking met vergelijkbare
trainingen (`ComparableRuns`) en of de meting betrouwbaar genoeg is. Geen
nieuwe analyse: die kaart wordt een Thymeleaf-fragment dat de pagina en
een nieuwe route (`GET /performance/run/{id}/why`, alleen HTML van dat
fragment) allebei gebruiken. Onderaan het paneel: "Open de training".

**Volgorde van invoeren**: Prestaties, Belasting, Herstel, Terugblik op
wedstrijden, Vergelijken, de rest. Per pagina: overzetten, in een
browser nakijken (licht, donker, 375 px), en pas dan de volgende.

**Status: geïmplementeerd (13 december 2026).** De bouwsteen
`RC.timeChart` staat in `static/js/charts.js`: hover met hulplijn en één
tooltip (volledige Nederlandse datum, waarde met eenheid, naam), klikroutes
(training, dag op Herstel, weeklijst), gedeelde markeringen voor
wedstrijden, pijnlogs en gaten (gearceerd, nooit nul), de
vorige-periode-schakelaar, band, en het paneel "Waarom deze training
afweek" via `GET /performance/run/{id}/why` en het fragment `whyCard`.
Overgezet en nagekeken (licht, donker, 375 px): Prestaties, Belasting,
Herstel (dagweergave), Terugblik op wedstrijden (de zes
voorbereidingsstaven), Vergelijken (`compare.html`, maandverloop),
Wedstrijd (`race.html`: voorspellingsverloop en wedstrijdweek), Klachten,
Patronen, Planning en Wedstrijdvoorbereiding. Waar een pagina een periode
had die de grafiek bepaalt (Prestaties, Belasting, Herstel, Wedstrijd,
Wedstrijdvoorbereiding, Klachten) is dat de gedeelde `rangeFilter`
bovenaan; alle rekenvensters staan ingeklapt onder "Instellingen voor deze
berekening". Oude queryparameters (`chart`, `days`, `progress`) werken nog.

**Bewust niet overgezet** (geen tijdas): de
vier A-tegen-B-staven en `compare-runs` (afstand of rep op de x-as),
`blocks.html` (week 1..n binnen een blok), `load-response.html` (ochtenden
na een training, soort training, frequentiegroepen), de twee spreidingen
en de pacingplanning op Wedstrijd en Terugblik. Ook niet gedaan: de
vorige-periode-schakelaar buiten Prestaties (alleen daar is "dezelfde
lengte ervoor" zinvol uitgewerkt), en wedstrijdvlaggen op lineaire
tijdassen (spreidingen). Hoofdstuk 3.7 (grafiekprestaties) is op 15 december 2026 afgerond; zie daar.

## 3.4. Maak iedere pagina consistenter

**Status: geïmplementeerd (14 december 2026).** Alle pagina's staan nu op één set bouwstenen in `fragments.html`:
`pageHead` (met `promptPage='none'` op pagina's zonder AI-vraag), `tabs`, `runHeader`, `conclusion`,
`trendConclusion` (compacte variant voor de analysepagina's), `tile`, `limits`, `emptyState` en `glossary`.
`recoveryHero` is alleen nog de wrapper om `conclusion` op Herstel. De dashboardtegels heten nu `.tile*` in plaats
van `.dash-tile*`, en `.filter-bar--flat` is de vaste strook voor dag- en periodekeuzes tussen de tabs en de
conclusie (Herstel, Vergelijken). Elke pagina is in de browser bekeken op 1280 px en 375 px, licht en donker; de
template-tests en de volledige suite draaien groen.

**Hoge prioriteit --- Frontend.** Dit is de sectie die bepaalt of de app
professioneel en premium aanvoelt; dat is de belangrijkste eis voor alle
frontendwerk in hoofdstuk 3.

### Eén opbouw voor elke pagina

1.  **Paginakop**: titel, één regel context, rechts de periode en de
    knop "Vraag AI" (zie 3.5). Daaronder de tabbalk (zie 3.2).
2.  **Conclusie**: één kaart met het oordeel in één zin en waarom (de
    hero-kaart die Vandaag, Week, Wedstrijd en Voorbereiding al hebben).
3.  **Kerncijfers**: drie tot vijf tegels.
4.  **Trend over tijd**: de grafiek(en), met het gedrag uit 3.3.
5.  **Onderliggende analyses**: de secties, in de volgorde uit
    `docs/ui-guidelines.md`.
6.  **Details en methodologie**: "Welke gegevens tellen mee?", "Wat de
    app niet weet" en de Begrippen, altijd onderaan en in die volgorde.

Bij Herstel betekent dat: bovenaan de herstelstatus, daaronder HRV,
rusthartslag, slaap en Body Battery, dan de trends, en onderaan de
statistiek. Niet andersom. De gebruiker hoeft niet eerst tien grafieken
te bekijken om te ontdekken wat de app ervan vindt.

### Eén set componenten

De kleine bouwstenen worden fragmenten in `fragments.html` en klassen in
`app.css`, en elke pagina gebruikt ze in plaats van eigen varianten:

-   `pageHead(title, meta, actions)`: titel, context, periode, "Vraag AI".
-   `tabs(section, active)` en `runHeader(a, active)` (zie 3.2).
-   `conclusion(hero)`: de conclusiekaart. Nu bouwt elke pagina die zelf
    (`.hero` op Vandaag, Week, Planning, Wedstrijd, Voorbereiding,
    Beoordeling; `recoveryHero` op Herstel).
-   `tile(label, value, word, spark, href)`: de tegel met sparkline van
    het dashboard, ook voor de kerncijfers van andere pagina's.
-   `limits(items)`: "Wat de app niet weet". Die sectie bestaat nu in zes
    vormen: "Wat de app niet weet" op `/today` en `/week`, "Wat de app
    niet belooft" op `/race/prep`, "Wat de app hier niet kon beoordelen"
    op `/rate-training/{id}`, "Wat de app niet ziet" als alinea op
    `/patterns`, en "Niet te beoordelen" op `/deviations`. Eén titel ("Wat de
    app niet weet"), één vorm, altijd op dezelfde plek.
-   `emptyState(title, text, action)`: elke lege toestand zegt wat er
    ontbreekt en wat je kunt doen (nu staan er verschillende varianten,
    met verwijzingen naar "het Dashboard" voor syncen, wat sinds 3.1 in
    Instellingen staat).

### Visuele regels (premium)

Premium komt hier niet uit extra versiering, maar uit precisie en
terughoudendheid. De identiteit blijft die van nu (Barlow en Barlow
Condensed, donkere topbalk, het groenblauwe accent `--accent`); ze wordt
strakker toegepast.

-   **Typografische schaal, vast.** Paginatitel, kaarttitel, tegelwaarde,
    lopende tekst, meta: vijf stappen, allemaal uit de tokens
    (`--fs-*`). Grote getallen (tijden, tempo's, kilometers) in Barlow
    Condensed met `font-variant-numeric: tabular-nums`, zodat kolommen en
    tegels niet verspringen. Nergens een losse `font-size` in een
    template of component.
-   **Ritme.** Alle marges uit de `--sp-*`-schaal; vaste afstand tussen
    kaarten, tussen kop en inhoud, tussen secties. Eén kaartstijl
    (`--radius`, `--shadow`, haarlijn), niet drie.
-   **Kleur met een functie.** Het accent alleen voor de ene primaire
    actie en de actieve navigatie; statuskleuren alleen voor status (zie
    3.6); de reeksen in grafieken uit de vaste `--s-*`-set.
-   **Rust.** Eén primaire knop per scherm, maximaal één callout per
    kaart, uitleg ingeklapt. Wat niet helpt bij de conclusie, gaat naar
    "Details".
-   **Afwerking.** Zichtbare focus, tikvlakken van 44 px op een telefoon,
    licht en donker allebei volwaardig, geen verspringende lay-out tijdens
    het laden (vaste hoogtes voor grafieken, zie 3.7), geen ISO-datums.

### Volgorde en controle

Eerst de componenten bouwen, dan pagina's overzetten in deze volgorde:
de trainingspagina (`/activity/{id}` met Analyse en Beoordeling, de
pagina met de meeste losse varianten), Herstel, Belasting, Prestaties,
Wedstrijd, dan de rest. Elke omgezette pagina wordt in een browser
bekeken op 1280 px en 375 px, licht en donker, met echte data
(`docs/ui-guidelines.md` §7). Klaar als geen enkele template nog een
eigen conclusiekaart, lege toestand of "wat de app niet weet"-blok heeft.

## 3.5. Maak de AI-pagina veel contextbewuster

**Middel prioriteit --- Frontend**

**Status: geïmplementeerd (15 december 2026).** Elke analysepagina heeft één knop **Vraag AI** in de paginakop
(`pageHead` en `runHeader` met een `promptPage`-sleutel) die het paneel `fragments :: aiPanel` opent: rechts op een
groot scherm, een sheet van onderaan op een telefoon. Het paneel haalt de prompt pas bij openen op via
`GET /ai/prompt?page=…&…` (JSON met titel, tekst en downloadnaam) en toont die in monospace; Kopiëren is de
hoofdknop en neemt de getypte vraag mee tussen `<vraag>` en `</vraag>`. Beantwoorden gebruikt `POST /ai/answer`
ongewijzigd (gratis modellen, uurlimiet, één aanvraag, 60.000 tekens, sleutel blijft op de server) en is secundair,
want de gratis modellen zijn vaak druk. De context volgt de pagina via `analysis/PagePromptService`: de bestaande
bouwers voor Vandaag, Week, Volgende training, één training en de drie Vergelijken-weergaven, plus nieuwe voor
Belasting, Reactie op training, Herstel, Prestaties, Patronen, Wedstrijd, Pijn, Afwijkingen, Plan en Blokken; op een
training gaan de training zelf, de trainingen ervoor, de belasting van de vier weken ervoor, het herstel rond die
datum, de zones en vergelijkbare eerdere trainingen mee. Elke prompt vraagt om de vier soorten uitspraken (Gemeten
feiten, Statistische verbanden, Mogelijke verklaringen, Speculatie) en het paneel toont die koppen. Elke stap heeft
een eigen toestand (laden · prompt klaar · bezig met verstreken tijd · antwoord · fout met reden en vervolgstap);
Escape of een klik ernaast sluit het paneel en de vraag blijft staan. `/ai` blijft de prompt voor de hele historiek
via het profielmenu; de oude prompt- en downloadroutes werken nog maar geen enkele pagina linkt er nog naar. In de
browser bekeken op 1280 px en 375 px, licht en donker; `:core:test` en `:runner:test` draaien groen.

Je hebt al een AI-functie. Ik zou die niet vervangen, maar beter
integreren.

**Stand vóór de ombouw (15 december 2026), hier als onderbouwing.** Er zijn zes promptroutes (`/today/prompt`,
`/week/prompt`, `/next-training/prompt`, `/rate-training/prompt`,
`/compare/prompt`, `/compare-runs/prompt`), elk met een eigen
downloadroute, plus `/ai` voor de hele historiek. Ze delen al één
template (`ai.html`) en één antwoordroute (`POST /ai/answer` met
modelkeuze en de beperkingen uit `docs/ai-integration.md`). Wat
ontbreekt: je verlaat de pagina om een vraag te stellen, de knoppen
heten overal anders ("Vraag uitleg aan AI", "AI-prompt", "AI-prompt voor
deze vergelijking"), en Belasting, Herstel, Prestaties, Patronen,
Wedstrijd en de trainingsanalyse hebben geen prompt.

Mijn voorstel:

-   **Eén knop "Vraag AI"** in de paginakop van elke pagina (zie 3.4).
    Die opent een paneel aan de rechterkant (op een telefoon een
    volledig scherm van onderaan) met de prompt voor precies die pagina,
    een vraagveld, en de knoppen Kopiëren, Downloaden en (alleen met
    `AI_API_KEY`) Beantwoorden. Het paneel laadt de prompt pas bij
    openen; de pagina zelf wordt er niet trager van.
-   **De context volgt de pagina.** Op een training gaat die training
    mee, met de trainingen ervoor, de belasting van de weken ervoor, het
    herstel rond die datum, de zones en vergelijkbare trainingen. Op
    Belasting de belasting, enzovoort. De bestaande contextbouwers
    blijven; er komen er bij voor de pagina's zonder prompt, en ze
    krijgen één interface (`PromptContext` per pagina: titel,
    tekst, downloadnaam), zodat één route (`GET /ai/prompt?page=…&…`)
    het paneel voedt.
-   **Dezelfde vangrails.** Het paneel gebruikt `POST /ai/answer`
    ongewijzigd: gratis modellen, uurlimiet, één aanvraag tegelijk,
    60.000 tekens, geen opgeslagen antwoorden. De sleutel blijft op de
    server.
-   `/ai` blijft de plek voor een vraag over de hele historiek, bereikbaar
    via het profielmenu (zie 3.2).
-   De oude promptroutes en hun downloadroutes blijven werken (links uit
    eerdere chats en bladwijzers), maar geen enkele pagina linkt er nog
    naar.

Bijvoorbeeld: je vraagt op de pagina van een intervaltraining "Waarom
liep die zo slecht?". De AI krijgt dan automatisch de training, de
voorgaande trainingen, de belasting, het herstel rond die datum, je zones
en vergelijkbare intervaltrainingen.

Ook zou ik de AI expliciet laten onderscheiden tussen:

-   Gemeten feiten.
-   Statistische verbanden.
-   Mogelijke verklaringen.
-   Speculatie.

Dat komt als vaste instructie in elke prompt, en het paneel toont het
antwoord met die vier koppen als de AI ze gebruikt. Het sluit aan bij
het principe van de app: geen conclusies die de data niet ondersteunt.

**Premium in het paneel**: één typografie met de rest van de app (geen
monospace-blok voor het antwoord, wel voor de prompt), een duidelijke
toestand voor elke stap (prompt klaar · bezig, met verstreken tijd ·
antwoord · fout met de reden en wat je kunt doen, bijvoorbeeld "limiet
bereikt, kies een ander gratis model"), en Escape of een klik ernaast
sluit het paneel zonder de vraag te verliezen.

## 3.6. Kleine maar belangrijke UX-problemen oplossen

**Status: geïmplementeerd (15 december 2026; Nederlandse getalnotatie afgerond 16 december 2026).**

-   **Eén datumfunctie.** `static/js/dates.js` (`RCDate.format`) is de enige plek die een Nederlandse datum schrijft;
    `RC.fullDate`, `RC.monthYear`, `RC.monthLong`, `RC.dateFull`, `RC.shortDate` en de maandtick op Prestaties komen
    daaruit. Altijd een viercijferig jaar (`okt 2026`), dezelfde maandnamen als `PerfDates` op de server, en geen
    `toLocaleDateString` meer in een template. De eigen kopie in `race-history.html` is weg.
-   **Ontbrekend is geen nul.** Nieuwe `PerformanceText.nv` / `NO_MEASUREMENT`: een tegel of tabelcel zegt
    "geen meting" (met de reden in de subtitel), een gat in de grafiek blijft een gat (`spanGaps` staat uit) en de
    tooltip zegt "geen meting" in plaats van een streepje. Doelen zeggen "nog geen doel". In de Herstel-dagtabel is
    "geen meting" een eigen, rustige celstijl (`.no-measure`) en in de Vergelijken-tabel staat de reden erbij.
-   **Badges zijn een knop.** `fragments :: badge(css, text, meaning)` rendert een `details.help.help-badge`: een tik
    op `gemeten`, `berekend` of `app-schatting` opent hetzelfde paneel als de `?`. Vijftig badges in twintig templates
    zijn omgezet; de gestreepte rand van `badge-est` blijft.
-   **Niet alleen kleur.** Flashberichten hebben een icoon (`ok`, `warn`, `error`) plus het woord in een `sr-only`
    label; toontegels krijgen het woord `gunstig`/`ongunstig`/`onzeker` (`fragments :: toneWord`); de Herstel-dagtabel
    zet een `!` bij een afwijkende cel en de legenda legt hem uit; de Garmin-sleutel- en capaciteitsbanner hebben
    hetzelfde icoon.
-   **Geen tweede versie.** Elk blok dat meer dan één pagina nodig heeft is één fragment (`fragments :: help`, `badge`,
    `tile`, `toneWord`, `emptyState`, `windowForm`, `glossary`, `aiPanel`); een pagina die iets van een andere pagina
    nodig heeft linkt ernaar in plaats van het over te typen (de evolutiegrafiek woont alleen nog op Prestaties, sinds
    3.1).
-   **Eén woordenlijst.** `Klachten`, `Voorbereiding`, `Voorspelling en pacing`, `Terugblik`, `Alle trainingen`,
    `Records` en `Vraag AI` staan nu zo in navigatie, paginakop, tabs en berichten; "Wedstrijdvoorbereiding",
    "Pijn en klachten", "Persoonlijke records", "AI-analyse" en "Prestatie-analyse" zijn weg, ook uit de AI-prompts.
-   **Laden.** Er zijn twee toestanden en niet meer: de spinner-overlay voor alles wat lang duurt (Strava-sync,
    Garmin-sync, backfill) en een skelet in de vorm van de inhoud voor wat binnen een pagina laadt (de AI-paneelprompt,
    de uitleg bij een grafiek). Pagina's die de server in één keer vult hebben geen laadtoestand nodig.
-   **Foutmeldingen.** `FlashText` vertaalt de technische regels van een sync naar wat er gebeurde en wat je kunt doen
    ("Strava gaf even geen data meer: de limiet is bereikt…") en de flash toont ze onder "Wat niet lukte".
    `error.html` en `unavailable.html` zijn nu een lege toestand met één actie.
-   **Afmelden** staat in het profielmenu op elke pagina (alleen zichtbaar als de app een login heeft).
-   **Getalnotatie met een komma** (16 december 2026, zie `ui-guidelines.md` §5). Alle zichtbare getallen lopen door
    één formatter, `Format` in `core` (`Units.kt`): decimalen met een komma, duizendtallen met een punt, procenten met
    een spatie vóór `%`, en afstand, tempo, hartslag, temperatuur, EF, belasting en duur krijgen daar hun eenheid.
    Ontbrekend of ongeldig wordt `-`; een klein negatief getal dat naar nul afrondt, toont geen minteken. Toegepast op
    het dashboard, trainingsdetail, Prestaties, Herstel, Belasting, Wedstrijd, Vergelijken, Patronen, Afwijkingen,
    Planning, Week, Rust/blokken, Klachten, Fysiologie, de AI-context en -prompts, grafieken/tooltips, tabellen en
    flashberichten. De templates gebruiken `#numbers.formatDecimal(..., 'POINT', n, 'COMMA')`; alleen CSS- en
    SVG-coördinaten houden een punt. Technische waarden blijven bewust een punt: JSON, CSV, export, URL's, formulier-
    en `input type=number`-waarden, en `DateTimeFormatter`-patronen. Aantal `Locale.ROOT`-regels: `runner` van 122
    naar 16, `core` van 30 naar 1 (alle 17 overgebleven regels zijn technisch, plus de veiligheidsnet-regel in
    `Application`). Nieuwe tests: `FormatTest` (core) en `DutchNumberFormattingTest` (runner) naast de bijgewerkte
    verwachtingen. `:core:test` (758 tests) en `:runner:test` (477 tests) zijn groen. De 25 belangrijkste pagina's zijn
    op 1280 en 375 px, licht en donker, in de browser gecontroleerd op een kopie van de echte database op poort 8091:
    geen JS-fouten of horizontale overloop, en elk zichtbaar decimaal gebruikt een komma.

Alle gewijzigde pagina's zijn op 1280 px en 375 px, licht en donker, in de browser bekeken tegen een kopie van de
echte database; `:core:test` en `:runner:test` zijn groen.

**Hoge prioriteit --- Frontend**

Naast de grote dashboard- en navigatieverbeteringen moeten concrete
gebruiksproblemen weg. Juist dit soort details bepaalt of een app
afgewerkt aanvoelt. Per punt staat waar het zit:

-   **Volledige jaartallen.** `RC.monthYear` in `layout.html` toont
    `okt 26` (`year: '2-digit'`), en `race-history.html` heeft een eigen
    kopie daarvan. Wordt `okt 2026`, via één functie; geen
    `toLocaleDateString` meer in templates.
-   **Ontbrekend is geen nul.** In grafieken een gat of arcering (zie
    3.3), in tabellen en tegels "geen meting" met de reden (zie 1.1),
    nooit `0` of `-`.
-   **Badges zonder hover.** De betekenis van `gemeten`, `berekend` en
    `app-schatting` staat nu in een `title`, wat op een telefoon niet
    werkt. Een tik op een badge opent dezelfde `?`-popover als
    `fragments :: help`.
-   **Niet alleen kleur.** Elke status heeft een woord of icoon naast de
    kleur (zoals de vorm-en-streepregel voor grafieken al doet).
-   **Eén woordenlijst.** Eén naam per functie in navigatie, paginakop,
    tabbladen, knoppen, flashberichten en AI-prompts, volgens de tabel in
    3.2. Nu bestaan bijvoorbeeld "Wedstrijd", "Wedstrijdvoorbereiding" en
    "Voorbereiding", "Pijn en klachten" naast "Klachten", "Beoordeling"
    naast "Training beoordelen", "Prestatie-analyse" naast "Analyse".
    De lijst staat in `docs/ui-guidelines.md` §4 ("One name per thing").
-   **Geen dubbele informatie.** Wat op een andere pagina staat, wordt een
    link of een gedeeld fragment (zoals `todayFit` nu al), geen tweede
    versie.
-   **Laden.** Eén laadtoestand: de bestaande spinner-overlay voor sync en
    backfill, en voor alles wat binnen een pagina laadt (AI-paneel,
    afwijkingspaneel, grafiekdata) een skelet in de vorm van de inhoud,
    nooit een lege kaart.
-   **Foutmeldingen** zeggen wat er gebeurde en wat je kunt doen, in de
    stem van de app ("Strava geeft even geen data meer: limiet bereikt.
    Probeer het na 15:15 opnieuw."), zonder stacktrace of technische term.
    Ook `error.html` en `unavailable.html` krijgen de vorm van een lege
    toestand met één actie.
-   **Afmelden** is bereikbaar vanaf elke pagina (profielmenu, zie 3.2).

## 3.7. Grafieken en frontendprestaties verbeteren

**Status: geïmplementeerd (15 december 2026).** Chart.js 4.4.7 en de Barlow-lettertypen komen nu uit `static/`
(`js/vendor/chart.umd.min.js`, `fonts/*.woff2`, `font-display: swap`), dus geen verzoek meer naar een CDN of Google
Fonts. `window.RC` en het gedeelde navigatie-, tabel-, help-, datum- en laadgedrag staan in `static/js/rc.js` en
`static/js/charts.js`, met `defer` geladen en door de browser gecachet; pagina's geven alleen data en een `spec` aan
`RC.timeChart`. `/backfill` polt `/backfill/progress` elke 3 seconden in plaats van de pagina te herladen. Op
Belasting, Prestaties, Herstel en Wedstrijd werken de periodekeuze en de grafiek opnieuw zonder volledige herlaadbeurt
(`RC.bindPeriod`, JSON-route, `pushState`; de terugknop werkt). De overige `new Chart(`-aanroepen (Vergelijken,
Blokken, Reactie op training, de scatter-grafieken van Terugblik) hebben geen tijdas en blijven bewust gewoon
Chart.js. Grafieken hebben vaste hoogtes uit
`--chart-h-sm/md/lg` met een skelet, worden pas gemaakt als ze in beeld komen en gebruiken op een telefoon minder
ticks, korte aslabels en een legenda onder de grafiek. De assen blijven per grootheid gelijk (tempo in min/km met
omgekeerde as, afstand in km, datums via `RCDate`). De volledige suite (`:core:test :runner:test`) is groen.

**Middel prioriteit --- Frontend**

Naast interactie moeten grafieken betrouwbaar en snel laden. Een
grafiek die verspringt of leeg blijft, voelt goedkoop, hoe goed de
analyse eronder ook is.

-   **Geen externe afhankelijkheden bij het laden.** Chart.js
    (`cdn.jsdelivr.net`) en de lettertypen (Google Fonts) komen nu van
    externe servers. Beide worden meegeleverd in `static/` (vaste versie,
    met `font-display: swap` en alleen de gebruikte gewichten). Dat is
    betrouwbaarder dan een fallback, en er gaat geen verzoek meer naar
    derden bij elk paginabezoek.
-   **Gedeelde code in bestanden.** `window.RC` en het navigatie- en
    tabelgedrag staan nu inline in `layout.html` en worden bij elke
    pagina opnieuw verstuurd. Ze verhuizen naar `static/js/rc.js` en
    `static/js/charts.js` (cachebaar, `defer`); de pagina-scripts geven
    alleen nog data en een `spec` door aan `RC.timeChart`.
-   **Geen volledige herlaadbeurt waar het niet hoeft.** `/backfill`
    herlaadt nu elke 10 seconden de hele pagina; dat wordt een kleine
    poll zoals `/garmin/progress`. Een andere periode kiezen op een
    grafiekpagina met een JSON-route (`/load/data`, `/performance/data`,
    `/recovery/data`, `/race/data`, `/week/data`) werkt de grafieken bij
    zonder de pagina te herladen, en past de URL aan zodat delen en
    terugknop blijven werken.
-   **Geen verspringende lay-out.** Elke grafiek heeft een vaste hoogte
    uit tokens (`--chart-h-sm/md/lg`) en een skelet tot de data er is.
-   **Alleen tekenen wat zichtbaar is.** Grafieken in een ingeklapte
    sectie of onder de vouw worden pas gemaakt als ze in beeld komen
    (`IntersectionObserver`); Prestaties (tien grafieken) en Belasting
    (negen) laden daardoor merkbaar sneller.
-   **Kleine schermen.** Minder ticks (`RC.narrow()` bestaat al), korte
    aslabels, legenda onder de grafiek, en geen grafiek die zijwaarts
    scrollt.
-   **Consistente assen**: dezelfde eenheid en schrijfwijze voor dezelfde
    grootheid op elke pagina (tempo altijd min/km met omgekeerde as,
    afstand in km, datums via de functies uit 3.6).

Meetbaar doel: de grafiekpagina's tonen hun conclusie zonder te
verspringen, en de grootste (Belasting, Prestaties) zijn op een
middelmatige telefoon binnen twee seconden bruikbaar. De focus ligt op
snelheid en betrouwbaarheid, niet op meer grafieken.


### Na review:
# Improvement 2.7 — Detectie van acute trainingsbelasting als verklaring voor afwijkende herstelwaarden

## Context

De huidige anomaly-detectie kan afwijkende herstelwaarden detecteren, maar slaagt er regelmatig niet in om daar een plausibele verklaring voor te vinden.

Voorbeeld:

**Kerstloop Brugge — 11 december 2026**
- Afstand: 5,01 km
- Bewegingstijd: 18:59
- Gemiddeld tempo: 3:47/km
- Gemiddelde hartslag: 182 bpm
- Automatisch herkend als wedstrijd
- Hartslagdekking: 97%

De volgende ochtend wijken meerdere herstelwaarden af van mijn persoonlijke norm (onder andere HRV en Body Battery bij het opstaan).

De app rapporteert vervolgens:

- Afwijking: herstelwaarden wijken af.
- Vastgesteld: geen factor die de app kan vaststellen.
- Mogelijk: geen factor die kan meespelen.

Dat is een gemiste verklaringsmogelijkheid.

Een zware wedstrijd of intensieve training kan immers een tijdelijke fysiologische herstelreactie veroorzaken. Denk aan een lagere HRV, een hogere rusthartslag en een lagere Body Battery.

Ik wil dat Running Coach deze relatie systematisch onderzoekt en meeneemt in de automatische verklaringen.

## Doel

Breid de bestaande anomaly-detectie uit zodat de app automatisch onderzoekt of afwijkende herstelwaarden mogelijk samenhangen met voorafgaande sportieve inspanningen.

Voeg hiervoor een verklaringsfactor toe:

**Acute trainingsbelasting / intensieve inspanning voorafgaand aan afwijkende herstelwaarden.**

Dit moet werken voor:
- Wedstrijden (5 km, 10 km, halve marathon, marathon, trailwedstrijden enz.).
- Intensieve intervaltrainingen.
- Tempotrainingen en thresholdtrainingen.
- Lange duurlopen.
- Andere trainingen met een aanzienlijke acute trainingsbelasting.

## 1. Onderzoek eerst de bestaande implementatie

Analyseer de volledige bestaande implementatie van improvement-plan §2.7.

Onderzoek:
- Hoe afwijkende herstelwaarden momenteel worden gedetecteerd.
- Welke herstelmetingen worden gebruikt.
- Hoe de persoonlijke baseline wordt berekend.
- Hoe trainingen aan herstelmetingen van de volgende nacht/ochtend worden gekoppeld.
- Welke verklaringsfactoren momenteel bestaan.
- Hoe de categorieën 'Vastgesteld', 'Mogelijk' en 'Niet te bepalen' worden toegekend.
- Waarom een zware wedstrijd momenteel niet als mogelijke verklaring verschijnt.
- Of er al beschikbare trainingsbelasting, HR-zones, wedstrijdherkenning of andere relevante gegevens bestaan die hiervoor hergebruikt kunnen worden.

Bepaal eerst of dit een ontbrekende verklaringsfactor is of dat er ook een fout in de bestaande detectie of koppeling zit.

Vermijd dubbele berekeningen en hergebruik bestaande centrale definities en services waar mogelijk.

## 2. Detecteer voorafgaande sportieve belasting

Wanneer herstelwaarden afwijken, moet de app onderzoeken welke sportieve inspanningen voorafgingen aan de betreffende herstelmeting.

Gebruik waar beschikbaar:

- Type training en automatische wedstrijdherkenning.
- Trainingsduur.
- Afstand.
- Gemiddeld tempo.
- Hartslag en tijd in hartslagzones.
- Intensiteit en relatieve inspanning.
- Bestaande trainingsbelasting/loadberekeningen.
- Relevante Garmin-herstelgegevens.

Beoordeel de combinatie van duur en intensiteit.

Een korte, zeer intensieve wedstrijd kan een relevante belasting vormen. Een lange duurloop kan dat eveneens, ook wanneer de intensiteit lager ligt.

Maak dus geen eenvoudige regel waarbij alleen wedstrijden of een hoge gemiddelde hartslag als zware inspanning worden beschouwd.

Gebruik bestaande loadmodellen indien die hiervoor geschikt zijn. Introduceer geen onnodige tweede trainingsbelastingberekening.

## 3. Koppel trainingsbelasting aan herstelafwijkingen

Onderzoek of de timing van een inspanning overeenkomt met de afwijkende herstelmetingen.

Voorbeelden:

- Intensieve wedstrijd op vrijdagavond → afwijkende HRV tijdens de daaropvolgende nacht.
- Lange duurloop op zaterdag → lagere Body Battery op zondagmorgen.
- Zware intervaltraining → afwijkende rusthartslag of HRV de volgende ochtend.
- Meerdere zware trainingen kort na elkaar → mogelijk aanhoudende herstelafwijkingen.

Houd rekening met de werkelijke tijdstippen van activiteiten en herstelmetingen.

Gebruik geen vaste aanname dat iedere afwijking binnen exact één kalenderdag moet vallen.

Onderzoek welke tijdvensters fysiologisch en technisch verantwoord zijn. Maak onderscheid tussen een mogelijke acute reactie en een langer aanhoudend effect.

## 4. Classificeer de verklaring correct

Behoud de bestaande drie categorieën.

**Vastgesteld**
Gebruik deze categorie alleen wanneer de relatie daadwerkelijk objectief vastgesteld kan worden. Het feit dat een zware training plaatsvond, bewijst op zichzelf niet dat deze de herstelafwijking veroorzaakt heeft.

**Mogelijk**
Gebruik deze categorie wanneer:
- Een relevante intensieve of langdurige inspanning voorafging aan de afwijkende herstelwaarden.
- De timing fysiologisch plausibel is.
- De trainingsbelasting voldoende relevant is.
- De afwijkende herstelwaarden overeenkomen met een mogelijke herstelreactie.

Dit zal voor veel zware wedstrijden en intensieve trainingen de juiste categorie zijn.

**Niet te bepalen**
Gebruik deze categorie wanneer onvoldoende gegevens beschikbaar zijn om een betrouwbare uitspraak te doen.

Voorkom dat een plausibele trainingsbelasting volledig ontbreekt uit de verklaringen omdat de exacte causaliteit niet bewezen kan worden.

## 5. Maak de verklaringen concreet en persoonlijk

Vervang generieke verklaringen door begrijpelijke, datagedreven uitleg.

Voorbeelden:

**Wedstrijd**
"Mogelijke verklaring: de intensieve wedstrijd van vrijdag heeft bijgedragen aan de afwijkende herstelwaarden tijdens de daaropvolgende nacht. De hoge inspanningsintensiteit en de timing passen bij een mogelijke acute herstelreactie."

**Lange duurloop**
"Mogelijke verklaring: de lange duurloop van zaterdag kan hebben bijgedragen aan de lagere Body Battery op zondagochtend. De duur van de inspanning vormt een relevante fysiologische belasting."

**Meerdere zware trainingen**
"Mogelijke verklaring: de combinatie van meerdere intensieve trainingen in korte tijd kan de afwijkende herstelwaarden mee verklaren."

Gebruik uitsluitend waarden die daadwerkelijk beschikbaar zijn. Vermeld geen veronderstelde trainingsbelasting, herstelwaarden of oorzaken.

## 6. Gebruik historische gegevens om verklaringen te verbeteren

Onderzoek of de persoonlijke historiek gebruikt kan worden om verklaringen sterker te onderbouwen.

Bijvoorbeeld:
- Hoe reageerde mijn HRV eerder na vergelijkbare wedstrijden?
- Hoe veranderde mijn Body Battery na lange duurlopen?
- Hoe lang duurde het doorgaans voordat herstelwaarden terugkeerden naar mijn persoonlijke norm?
- Zijn bepaalde inspanningstypes bij mij vaker gekoppeld aan afwijkende herstelwaarden?

Gebruik hiervoor uitsluitend voldoende betrouwbare historische gegevens.

Maak expliciet onderscheid tussen:
- Algemene fysiologische plausibiliteit.
- Een verband dat ook in mijn eigen historische gegevens zichtbaar is.
- Een daadwerkelijk bewezen causaal verband.

Bij onvoldoende historische gegevens mag de app nog steeds een algemene mogelijke verklaring geven.

De huidige beperking tot maximaal 180 dagen historiek mag niet onnodig verhinderen dat relevante trainings- en herstelgegevens gekoppeld worden.

## 7. Controleer de bestaande detectie op volledigheid

Controleer ook of de bestaande herstelanalyse alle beschikbare herstelmetingen correct verwerkt.

Bijvoorbeeld:
- HRV.
- Body Battery bij het opstaan.
- Rusthartslag.
- Slaap- en herstelgerelateerde parameters, voor zover beschikbaar en betrouwbaar.

Controleer of de gerapporteerde aantallen afwijkende herstelwaarden overeenkomen met de daadwerkelijk gebruikte metingen. De UI moet duidelijk aangeven welke metingen afwijken.

Voorkom dat een herstelmeting die al onderdeel is van een samengestelde Garmin-score onterecht als volledig onafhankelijk bewijs wordt beschouwd.

## 8. Tests

Voeg uitgebreide tests toe voor minstens deze scenario's:

1. Zeer intensieve 5 km-wedstrijd met afwijkende HRV de volgende ochtend.
2. Zeer intensieve intervaltraining met afwijkende Body Battery.
3. Lange rustige duurloop met afwijkende herstelwaarden.
4. Korte rustige training zonder relevante herstelafwijkingen.
5. Meerdere zware trainingen kort na elkaar.
6. Afwijkende herstelwaarden zonder voorafgaande relevante training.
7. Ontbrekende hartslaggegevens maar wel beschikbare duur- en afstandsgegevens.
8. Onvoldoende historische gegevens.
9. Meerdere mogelijke verklaringen tegelijkertijd.
10. Herstelwaarden die pas meerdere dagen na de training afwijken.

Controleer dat de nieuwe factor geen foutieve causale conclusies produceert en bestaande verklaringsfactoren niet overschrijft.

## 9. UI

Integreer de nieuwe verklaringsfactor in de bestaande UI:

- Overzichtspagina met afwijkende trainingen (/deviations).
- Detailpagina van een afwijkende training (/performance/run/{id}).

Behoud de bestaande structuur:
- Wat er afweek.
- Vastgesteld.
- Mogelijk.
- Niet te bepalen.

Zorg dat de uitleg voldoende concreet is en dat de gebruiker kan begrijpen welke eerdere training mogelijk verantwoordelijk was voor de afwijkende herstelwaarden.

## 10. Kwaliteitsvereisten

- Behoud de bestaande architectuur en centrale beslissingslogica.
- Geen dubbele implementaties van trainingsbelasting of herstelberekeningen.
- Geen hardcoded arbitraire fysiologische drempels zonder onderbouwing.
- Gebruik persoonlijke baselines waar mogelijk.
- Houd rekening met ontbrekende, onbetrouwbare en onvolledige data.
- Maak onderscheid tussen correlatie en causaliteit.
- Medische conclusies zijn uitdrukkelijk uitgesloten.
- Verander geen bestaande classificaties zonder onderbouwde reden.

## Verwacht resultaat

Voer eerst een grondige analyse uit en implementeer daarna de verbetering.

Rapporteer achteraf:
1. Waarom de huidige implementatie deze verklaringsfactor miste.
2. Welke nieuwe detectie- en verklaringslogica is toegevoegd.
3. Hoe trainingsbelasting aan herstelafwijkingen wordt gekoppeld.
4. Welke historische gegevens worden gebruikt.
5. Welke tests zijn toegevoegd en of ze slagen.
6. Hoe de Kerstloop Brugge van 11 december 2026 met deze nieuwe logica zou worden geclassificeerd, op basis van de daadwerkelijk beschikbare gegevens.

Werk functioneel en inhoudelijk. Beperk de opdracht niet tot een audit of documentatie-update.


# 4. Nog enkele concrete algoritmische verbeteringen

Naast de grote veranderingen hierboven zou ik deze zaken zeker meenemen.

  ----------------------------------------------------------------------------
  Onderdeel               Verbetering                  Mijn prioriteit
  ----------------------- ---------------------------- -----------------------
  Max HR                  Robuuste schatting +         Hoog
                          handmatige override          

  EF                      GAP-gecorrigeerde EF         Hoog
                          gebruiken voor               
                          terreinvergelijkingen        

  Intervalanalyse         Variatiecoëfficiënt          Hoog
                          gebruiken in plaats van      
                          max-min                      

  Duurzaamheid            Baseline verschuiven van     Midden
                          minuut 10--20 naar 20--30    

  Herstel                 HRV één centrale             Hoog
                          classificatiemethode         

  Herstel                 Alleen lagere slaapduur/Body Hoog
                          Battery als negatieve        
                          afwijking behandelen         

  Trainingsbelasting      Onbekende dagen              Hoog
                          onderscheiden van rustdagen  

  Statistiek              Multiple-testing-correctie   Hoog

  Wedstrijd               Recency weighting            Hoog

  Wedstrijd               Dubbele ankers verwijderen   Hoog

  Wedstrijd               Foutmarges per afstand       Hoog

  Kritische snelheid      Walk-forward-fout gebruiken  Midden
                          als kwaliteitsfilter         
  ----------------------------------------------------------------------------


| Onderdeel | Verbetering | Prioriteit |
|---|---|---|
| GAP-EF | Daadwerkelijk gebruiken voor terreinonafhankelijke prestatievergelijkingen | Hoog |
| Herstel | Waarschuwingsdrempels historisch kalibreren | Hoog |
| Critical Speed | Walk-forward prediction error gebruiken | Hoog |
| Intervalanalyse | Fade over meerdere vergelijkbare intervallen berekenen | Midden |
| Hartslagherstel | Representatievere meetperiode gebruiken | Midden |
| Duurzaamheid | Baseline verschuiven naar minuut 20–30 indien geschikt | Midden |
| Racepacing | Hoogteverschillen meenemen bij pacingbeoordelingen | Midden |
| Temperatuur | Ontbrekende temperatuurgegevens expliciet behandelen | Midden |
| Trainingsvergelijking | Alleen voldoende vergelijkbare trainingen gebruiken | Hoog |
| Statistiek | Multiple-testing-correctie toepassen waar relevant | Hoog |
| Weekvolume | Alleen volledige weken gebruiken voor vergelijkbare weekgemiddelden | Midden |
| Evidence | Verschillen onder de ingestelde relevantiedrempel expliciet classificeren | Midden |

Belangrijke voorwaarde: controleer eerst of deze problemen nog bestaan in de huidige code. Sommige onderdelen kunnen ondertussen al gedeeltelijk of volledig geïmplementeerd zijn.

**Stand per 16 december 2026 (gecontroleerd in de code).**

Afgerond:

-   **Max HR**: p95 over 12 maanden (vanaf 20 runs kan één uitschieter de zones niet meer zetten) plus de handmatige
    override, met Garmin als leidende bron (1.2, 2.4).
-   **Herstel**: drempels 1,5 en 2,5 SD, eenzijdige normen voor slaapduur en Body Battery, één centrale HRV-classificatie
    en de kalibratietelling op de eigen geschiedenis (1.7).
-   **Critical Speed**: `CriticalSpeed.assess` met de walk-forward-fout als poort (1.8).
-   **Intervalanalyse**: variatiecoëfficiënt en Theil-Sen-fade over alle vergelijkbare reps (1.9).
-   **Hartslagherstel en duurzaamheid**: de laatste 30 s als meetvenster en basisblok minuut 20-30 (1.10).
-   **Temperatuur**: ontbrekend is expliciet onbekend (`ComparableRuns.criteria` geeft `UNKNOWN`, Patronen claimt die
    controle dan niet, Verklaringen noemt hem als niet te bepalen).
-   **Trainingsvergelijking**: alleen voldoende vergelijkbare trainingen (`ComparableRuns.MIN_MATCHES`, sessietype,
    terrein, temperatuur).
-   **Statistiek**: Welch, Hedges' g, TOST en Holm in `com.running.evidence` (1.3).
-   **Evidence onder de drempel**: een significant verschil onder de relevantiedrempel heeft een eigen klasse
    ("klein verschil, onder de drempel") met de drempel en de marge erbij, op alle pagina's die een oordeel geven
    (16 december 2026, zie 1.3).
-   **Weekvolume**: `Consistency.analyze` rekent alleen met volledige weken.
-   **Wedstrijd**: recency-weging, dubbele ankers eruit, foutmarges per afstand en de persoonlijke exponent achter een
    poort (1.4).

Nog open:

-   **GAP-EF** is gebouwd maar uit en niet gevalideerd (1.6): de poort vindt meetfouten, maar zonder onafhankelijke
    hoogtebron kan niemand zeggen of een HIGH-profiel klopt. Aanzetten wacht op zo'n bron of op herhaalroutes.
-   **Racepacing, afgelopen wedstrijden**: de terreinbewuste lezing vraagt nu HIGH, een materieel hellingseffect en
    geen trail, en rekent per split het gemiddelde Minetti-effect over het gladgestreken profiel (een split die 40 m
    stijgt en weer daalt telt niet meer als vlak). Op de huidige historiek haalt geen enkele wedstrijd dat: wedstrijden
    boven 15 m/km vallen al (bestaande regel) buiten de pacing, en de 3 HIGH-wedstrijden zijn vlak (effect ≤ 0,14 %).
-   **Racepacing, toekomstige wedstrijd**: `TerrainPacing.planWithProfile` bestaat (gladgestreken ±100 m, grenzen op
    de pace, splits optellend tot de voorspelde tijd, ook met een laatste deel, en dezelfde materialiteitsregel), maar er
    is geen bron voor een parcoursprofiel: een wedstrijddoel kent alleen afstand, datum, doeltijd en naam, en de app
    heeft geen bestandsimport. Een GPX-parcours per doel zou een eigen controle op afstand (zonder tijdstream) nodig
    hebben. Zonder dat blijft het vlakke schema gelden, met een expliciete melding.

# 5. Wat zou ik als eerste implementeren?

Ik zou niet alles tegelijk aanpakken. Sommige wijzigingen beïnvloeden
meerdere berekeningen en kunnen daardoor onbedoeld andere conclusies
veranderen.

Dit is de volgorde die ik zelf zou gebruiken:

*Stand per 16 december 2026: de vakjes volgen de statusblokken hierboven. Alleen de open punten staan nog zonder vinkje,
met onderaan wat er precies ontbreekt.*

## Fase 1 --- Betrouwbaarheid

-   [x] Max-HR-bron centraliseren: Garmin-instelling vóór de p95-schatting (2 december 2026, zie 1.2).
-   [x] Eigen scherm voor fysiologische parameters (max HR, rusthartslag, zones) (11 december 2026, zie 2.4).
-   [x] Ontbrekende dagen onderscheiden van rustdagen (2 december 2026, zie 1.1).
-   [x] HRV-classificatie centraliseren (2 december 2026, zie 1.2).
-   [ ] GAP-EF gebruiken voor relevante prestatievergelijkingen (zie 1.6: gebouwd achter een schakelaar die uit staat,
    maar niet gevalideerd; de poort kan een systematisch verkeerd hoogteprofiel niet herkennen).
-   [x] Eén definitie van gelijkmatigheid gebruiken (2 december 2026, zie 1.2).
-   [x] Chronic-load-berekening corrigeren (2 december 2026, zie 1.1).

## Fase 2 --- Betere conclusies

-   [x] Betrouwbaarheidsniveaus voor alle belangrijke conclusies (3 december 2026, zie 1.3).
-   [x] Multiple-testing-correctie (3 december 2026, zie 1.3).
-   [x] Hersteldetectie verbeteren (4 december 2026, zie 1.7).
-   [x] Wedstrijdvoorspelling verbeteren (4 december 2026, zie 1.4).
-   [x] Trainingsbelasting verder personaliseren (7 december 2026, zie 1.5).
-   [x] Een verschil onder de relevantiedrempel een eigen woord geven (16 december 2026, zie 1.3: "klein verschil,
    onder de drempel", met de drempel en de onzekerheidsmarge erbij).

## Fase 3 --- Frontend

-   [x] Dashboard herstructureren (12 december 2026, zie 3.1).
-   [x] Dagelijkse aanbeveling bovenaan plaatsen (7 december 2026, zie 2.1).
-   [x] Navigatie vereenvoudigen (13 december 2026, zie 3.2).
-   [x] Vergelijkingspagina's samenvoegen (13 december 2026, zie 3.2).
-   [x] Grafieken interactiever maken (13 december 2026, zie 3.3; laadtijd en robuustheid 15 december 2026, zie 3.7).
-   [x] Terminologie en badges uniformiseren (15 december 2026, zie 3.6).
-   [x] Getalnotatie met een komma op alle pagina's (16 december 2026, zie 3.6).

## Fase 4 --- Nieuwe functionaliteiten

-   [x] DailyRecommendationService (7 december 2026, zie 2.1).
-   [x] Geplande versus uitgevoerde trainingen vergelijken (30 november 2026, zie 2.5; op weekniveau).
-   [x] Automatische detectie van prestatieontwikkelingen (10 december 2026, zie 2.2).
-   [x] Dynamische trainingszones (11 december 2026, zie 2.4).
-   [x] Contextbewuste AI-assistent (15 december 2026, zie 3.5).
-   [x] Maandkalender met gepland, gemist en extra naast de weekplanner (16 december 2026, zie 2.5). Verplaatsen blijft bewust een handmatige planwijziging.
-   [ ] Hoogteverschillen in de wedstrijdpacing (zie §4).


# 6. Wat ik absoluut zou behouden

Ik zou niet proberen om de app nog ingewikkelder te maken om het
ingewikkelder te maken.

Deze bestaande zaken zijn juist sterke punten:

-   Walk-forward-validatie.
-   Bevroren wedstrijdvoorspellingslog.
-   Medianen en MAD voor robuuste baselines.
-   Permutation tests.
-   Geen universele fitnessscore.
-   Geen ongefundeerde blessurevoorspellingen.
-   Onderscheid tussen gemeten, berekend en geschat.
-   De bestaande design tokens en dark mode.

Vooral het principe dat een nieuw voorspellingsmodel eerst beter moet
presteren dan een naïeve baseline vind ik uitstekend.

Bij iedere nieuwe algoritmische verbetering zou ik deze regels hanteren:

- Vergelijk de nieuwe berekening met de bestaande implementatie op historische gegevens.
- Gebruik walk-forward-validatie wanneer er sprake is van voorspellingen.
- Controleer hoeveel historische trainingsbeoordelingen door de wijziging veranderen.
- Voorkom regressies in bestaande berekeningen.
- Gebruik dezelfde centrale definities op alle pagina's.
- Toon onvoldoende gegevens wanneer een betrouwbare conclusie niet mogelijk is.
- Maak onderscheid tussen gemeten gegevens, berekende waarden en modelschattingen.
- Introduceer geen nieuwe score wanneer die geen duidelijke functionele meerwaarde biedt.

Een wijziging mag niet automatisch als verbetering beschouwd worden omdat ze meer statistische complexiteit bevat. De nieuwe implementatie moet aantoonbaar betere of betrouwbaardere resultaten opleveren.

# 7. Mijn uiteindelijke top 5

Als ik de volledige applicatie mocht doorontwikkelen, zou ik persoonlijk
deze vijf projecten kiezen:

  ------------------------------------------------------------------------
                          Rang Project               Waarom?
  ---------------------------- --------------------- ---------------------
                             1 Data quality &        Voorkomt dat alle
                               unknown/rest          andere analyses
                                                     verkeerde input
                                                     krijgen.

                             2 Centrale statistische Zorgt dat je
                               classificaties        applicatie overal
                                                     dezelfde conclusies
                                                     trekt.

                             3 Daily training        Maakt van een
                               recommendation        analyse-app een echte
                                                     Running Coach.

                             4 Dashboard redesign    Maakt de applicatie
                                                     dagelijks veel
                                                     prettiger in gebruik.

                             5 Persoonlijk           Een van de
                               wedstrijdmodel        waardevolste
                                                     toepassingen van je
                                                     historische data.
  ------------------------------------------------------------------------

Mijn belangrijkste onderscheid:

-   **De eerste twee maken de app slimmer en betrouwbaarder.**
-   **De volgende twee maken de app veel bruikbaarder.**
-   **De vijfde maakt een bestaande belangrijke functionaliteit
    aanzienlijk beter.**

Ik zou voorlopig geen tijd steken in nog meer AI-functies, extra
statistieken of nieuwe grafieken. Eerst moet de applicatie uitstekend
zijn in het interpreteren van de gegevens die ze al heeft.

**Mijn ultieme doel voor jouw Running Coach:** je opent de applicatie 's
morgens en binnen vijf seconden weet je hoe je ervoor staat, wat je
vandaag best doet, waarom dat het advies is en hoe zeker de applicatie
daarvan is. Daarna kun je doorklikken naar alle statistische
onderbouwing.

Dat is voor mij het verschil tussen een dashboard met heel veel
hardloopdata en een echte persoonlijke Running Coach.


## 2. Aanvullende functionele mogelijkheden

*Toevoegen na §2.4 Dynamische trainingszones.*

### 2.5. Een trainingskalender met geplande versus uitgevoerde trainingen

**Middel-hoge prioriteit — Functionaliteit**

**Status: gedaan (16 december 2026), zonder expliciet verplaatsen.** `/calendar` (tab "Maand" onder Planning) toont de
maand in volledige weken van maandag tot zondag, met vorige/volgende maand en de dagen van buurmaanden gedimd.

-   **Architectuur.** Geen tweede opslag en geen tweede regel. `PlanCalendar` (core, puur) zet de rijen van
    `planned_session` (via `PlanService.plansBetween`), de `LoadSession`s van dezelfde `LoadService`-snapshot en de
    doelen van `RaceService.goals()` op een raster. De status per dag is `PlanMath.status`, de totalen per week en per
    maand zijn `PlanMath.totals`, dus `/plan` en de kalender kunnen niet uit elkaar lopen. `CalendarService`
    (runner) roept `WeeklyPlanningService.plan` één keer per zichtbare week aan met één gedeelde `DailyBasis`
    (nieuwe overload; de bestaande `plan` delegeert ernaar), zodat het "aanbevolen" van een dag dezelfde Daily
    Advisor is als op `/week` en `/today`. Verleden weken krijgen geen advies. Er is geen nieuwe aanbevelingslogica.
-   **Wat je ziet.** Per dag klein: plan (kleur = soort), advies (stippellijn, oranje als het van je plan afwijkt),
    gelopen km, wedstrijd, doel en een status ("niet gedaan", "extra training", "andere training", "toch gelopen",
    "rust gehouden"). Op 375 px blijven alleen compacte markers over (vierkant = gepland, stippel = aanbevolen, bol =
    gelopen, stip = afwijking, ruit = wedstrijd, ring = doel); de tekst staat in de geopende dag. Een dag openen
    (`?day=`) toont Gepland, Aanbevolen en Gelopen naast elkaar, met links naar `/plan?week=…#dag-…` (bewerken),
    `/week`, `/today`, `/next-training` en `/activity/{id}`. Per week staan gepland en gelopen km in de kop, per maand
    in de conclusie en de tegels.
-   **Verplaatsen.** Niet gebouwd. Het datamodel (één rij per `plan_date`, geen herkomst) kan "verplaatst van" niet
    veilig uitdrukken, en de kalender leidt het nooit af: een gemiste training blijft op zijn datum staan met de
    tekst dat je het plan zelf aanpast (`WeeklyPlan.missedDates` blijft ongewijzigd). **Kleinste uitbreiding:** één
    nullable kolom `moved_from` (datum) op `planned_session`, alleen gezet door een bewuste actie "verplaats naar…" in
    `PlanService.saveWeek`, die de bronrij verwijdert en bij de doeldag de oorspronkelijke datum bewaart. De kalender
    toont dan "verplaatst van 8 dec" en `PlanMath.status` hoeft niet te veranderen.
-   **Grenzen.** Alleen de planrijen die je zelf invult bestaan; zonder plan toont de kalender wat je liep (extra).
    Het advies na vandaag blijft een verwachting.

Voeg een centrale trainingskalender toe waarin de gebruiker zijn trainingsplanning en uitgevoerde activiteiten kan opvolgen.

Functionaliteiten:

- Geplande trainingen per dag.
- Uitgevoerde trainingen per dag.
- Rustdagen.
- Gemiste trainingen.
- Verplaatste trainingen.
- Wekelijks en maandelijks trainingsvolume.
- Overzicht van belangrijke wedstrijden en trainingsdoelen.

Maak visueel duidelijk onderscheid tussen gepland, aanbevolen en daadwerkelijk uitgevoerd.

De kalender moet informatie uit bestaande trainingsgegevens hergebruiken en geen afzonderlijke, tegenstrijdige bron van trainingsinformatie worden.
