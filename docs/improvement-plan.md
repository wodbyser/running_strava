# Verbeterpunten voor Running Coach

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
-   Algoritmeversie `load-v2`; core- en runner-tests groen, inclusief nieuwe tests voor de dagstatus, de dekking,
    de chronic-deler, de EWMA en de onderbrekingsdetectie.

Nog te doen volgens `ui-guidelines.md` §8: op echte Garmin-data tonen welke dagen en oordelen veranderen. Dat kan
alleen op de machine met de echte database (open `/load` en `/load/response`, vergelijk de grijze dagen en de
oordelen). Zonder Garmin-dagrijen verandert er niets: dan blijft de oude regel "geen sessie = rust" gelden.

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
| Gelijkmatigheid | `Evenness`: (traagste − snelste) / gemiddelde × 100; 8/15 % voor duurlopen, 3/6 % voor reps, minstens 3 segmenten | Training beoordelen, stabiele run, intervalanalyse, vergelijkingspagina, alle uitleg en glossaria |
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
-   **Intervalanalyse (afwijking van §4):** de variatiecoëfficiënt is vervangen door dezelfde spreidingsmaat als bij
    een duurloop, met eigen grenzen (3/6 %). Een tweede metriek met eigen drempels was precies het probleem. De CV
    bestaat intern nog als poort die bepaalt of een run "stabiel" is; hij wordt nergens meer aan de gebruiker getoond.
-   **Segmenten:** de rating gebruikt rondes, de stream-pagina's 5-minutenblokken. Formule en drempels zijn identiek;
    dat verschil staat expliciet in `Evenness` en in de uitleg op de pagina's.
-   **Bewijs:** `CentralDefinitionsTest` laat zien dat dezelfde HRV-nacht op Herstel en Belasting dezelfde band geeft,
    dat de evenness-drempels één set zijn en dat Garmin's max HR overal wint. `AGENTS.md` legt de regel vast; core- en
    runner-tests groen (851 tests, 0 failures).

Nog te doen: een eigen instellingenscherm waarin je max HR, rusthartslag en zones zelf kunt zien en overschrijven
(zie 2.4). Nu komt de override alleen uit Garmin; zonder Garmin geldt de schatting.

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

**Status: geïmplementeerd (3 december 2026).** Er is één laag in `core` die alle conclusies
classificeert: `com.running.evidence` met `Evidence` (de vier klassen), `Conclusions` (de regels) en
`EvidenceStats` (de statistiek). Geen enkele pagina of service verzint nog een eigen drempel of
vertrouwenswoord.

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
-   Uitleg in gewone taal: het begrip "bewijs" staat in de begrippenlijst (sterk bewijs, indicatie,
    geen verschil, onvoldoende data, Holm, TOST). De waarschuwing "Verband, geen oorzaak." blijft.
-   De kop van `/compare` laat een indicatie niet meer verdwijnen achter een "geen verschil" aan de
    andere kant; de woordenlijst van `/performance` en `/compare` ("Gunstig, stabiel, onzeker") is
    herschreven naar de vier klassen, zodat de uitleg bij het cijfer hetzelfde zegt als de pagina.
-   Tests: nieuw `EvidenceStatsTest` en `ConclusionsTest` (t-verdeling, Hedges' g, Holm, TOST, de vier
    klassen, 3 tegen 3 = indicatie); `ModelsTest`, `ResponseTest` en `LoadControllerTest` bijgewerkt.
    Core- en runner-tests groen.

Gecontroleerd op de echte database: de oude commit (`fb6da83`) en de nieuwe code draaiden naast elkaar
tegen dezelfde Postgres, waarna de tekst van `/performance`, `/compare`, `/load/response`, `/blocks` en
`/race/history` regel per regel is vergeleken. De cijfers bleven gelijk, de oordelen niet: op `/compare`
werd "Intervallen sneller bij dezelfde hartslag" een indicatie, de hersteltijd vraagt nu 15 ochtenden in
plaats van 8, en de kop van `/load/response` toont na de Holm-correctie andere bevindingen (HRV na een
rustdag en na een zware training, en de vertraging van 2 weken). De visuele controle in een browser
(`ui-guidelines.md` §7) staat nog open: de browse-extensie was tijdens de controle offline.

Openstaand besluit: op `/load/response` heet +2,9 % efficiëntie bij "alle herstelwaarden binnen je norm"
(marge +2,1 tot +4,5 %, n = 70) "geen verschil aangetoond", omdat de app 3 % als grens voor
"betekenisvol" gebruikt. Dat is streng; de vraag is of zo'n geval apart benoemd moet worden
("kleiner dan de drempel van 3 %") in plaats van als "geen verschil".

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

Ik zou ook een onderscheid maken tussen:

-   Geplande training.
-   Aanbevolen training.
-   Uitgevoerde training.

Die drie hoeven niet altijd overeen te komen.

**Een belangrijk detail:** ik zou geen AI-model de trainingsintensiteit
laten verzinnen. Laat een deterministische trainingslogica de
aanbeveling bepalen. AI kan vervolgens uitleggen waarom die aanbeveling
gemaakt wordt.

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

## 2.4. Persoonlijke trainingszones dynamisch aanpassen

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

# 3. Frontend UI/UX: wat ik fundamenteel zou veranderen

Mijn algemene mening: je frontend moet minder een verzameling
statistische dashboards zijn en meer een persoonlijke coachinginterface.

Je hebt veel data. De uitdaging is niet om die allemaal te tonen, maar
om de juiste informatie op het juiste moment te tonen.

## 3.1. Dashboard volledig herstructureren

**Zeer hoge prioriteit --- Frontend**

Dit zou mijn eerste frontendwijziging zijn.

Ik zou het Dashboard ongeveer zo opbouwen:

**RUNNING COACH**

Goedemorgen!\
Woensdag 2 december · Jouw trainingsstatus

### Jouw advies voor vandaag

**Rustige duurloop --- 45--50 min**

Rustig tempo, ontspannen inspanning. Geen intensieve prikkel nodig
vandaag.

Waarom? Herstelmetingen zijn normaal en je trainingsbelasting is
beheersbaar.

### Overzicht

  Onderdeel   Status
  ----------- -------------------------------------
  Herstel     Goed --- geen sterke signalen
  Belasting   Normaal --- binnen je eigen bereik
  Deze week   32,4 km --- totaal gelopen
  Conditie    Stabiel --- laatst bevestigde trend

### Volgende belangrijke training

**Intervaltraining --- vrijdag · 5 × 1 km**

*Conceptueel UI-voorbeeld, geen live gegevens.*

De belangrijkste ontwerpkeuzes:

1.  Eerst een conclusie, dan de onderliggende cijfers.
2.  De dagelijkse aanbeveling krijgt de meeste ruimte.
3.  Herstel en belasting zijn compact zichtbaar.
4.  De volgende training staat onmiddellijk beschikbaar.
5.  Detailinformatie blijft op de afzonderlijke pagina's.

Je bestaande `todayFit`-fragment lijkt hiervoor al een goede basis te
bieden. Je hoeft dus niet alles opnieuw te ontwikkelen.

## 3.2. Maak een betere navigatiestructuur

Momenteel heb je volgens de review te veel afzonderlijke navigatie-items
en overlappende pagina's.

Ik zou deze structuur gebruiken:

-   **Dashboard**
-   **Training**
    -   Activiteiten
    -   Prestaties
    -   Training beoordelen
    -   Vergelijken
-   **Herstel & belasting**
    -   Belasting
    -   Herstel
    -   Trainingseffecten
-   **Wedstrijden**
    -   Voorspellingen
    -   Wedstrijdhistoriek
    -   Wedstrijdplanning
-   **Coach & AI**
-   **Account & instellingen**

Ik zou vooral de drie vergelijkingspagina's samenbrengen in één pagina
met verschillende vergelijkingsmodi.

Hetzelfde geldt voor de verschillende AI-promptpagina's.

Dat vermindert duplicatie en maakt de applicatie veel eenvoudiger te
begrijpen.

## 3.3. Maak grafieken interactiever

**Middel-hoge prioriteit**

Je hebt veel statistieken. Ik zou de grafieken interactiever maken in
plaats van nog meer grafieken toe te voegen.

Concrete verbeteringen:

-   Klik op een datapunt om de bijbehorende training te openen.
-   Toon de exacte waarde, datum en meeteenheid bij hover.
-   Vergelijk huidige periode met vorige periode.
-   Laat de gebruiker zelf een referentieperiode kiezen.
-   Toon een voortschrijdend gemiddelde naast ruwe waarden.
-   Maak ontbrekende data visueel anders dan een waarde van nul.
-   Toon betrouwbaarheidsmarges waar die statistisch zinvol zijn.

Een bijzonder nuttige functie:

**Klik op een afwijkend datapunt en ontdek waarom het afwijkend is.**

Bijvoorbeeld: je ziet dat je efficiëntie op een bepaalde dag sterk
daalt. Je klikt erop en krijgt:

-   Welke training het betreft.
-   Hoeveel hoogtemeters er waren.
-   De temperatuur.
-   Gemiddelde hartslag.
-   Vergelijking met vergelijkbare trainingen.
-   Of de meting voldoende betrouwbaar is.

Dat maakt de grafieken daadwerkelijk bruikbaar.

## 3.4. Maak iedere trainingspagina consistenter

Ik zou één standaardstructuur voor vrijwel alle detailpagina's
gebruiken:

1.  Korte conclusie.
2.  Belangrijkste cijfers.
3.  Trend over tijd.
4.  Onderliggende analyses.
5.  Details en methodologie.

Bijvoorbeeld bij Herstel:

-   Bovenaan: herstelstatus.
-   Daaronder: HRV, rusthartslag, slaap en Body Battery.
-   Vervolgens: historische trends.
-   Onderaan: gedetailleerde statistische analyses.

Niet andersom.

De gebruiker hoeft niet eerst tien grafieken te bekijken om te ontdekken
wat de applicatie ervan vindt.

## 3.5. Maak de AI-pagina veel contextbewuster

Je hebt al een AI-functie. Ik zou die niet vervangen, maar veel beter
integreren.

Momenteel zou ik vooral de context verbeteren.

Bijvoorbeeld:

Wanneer je vraagt:

"Waarom liep mijn intervaltraining vorige week zo slecht?"

Moet de AI automatisch toegang krijgen tot:

-   De specifieke intervaltraining.
-   De voorgaande trainingen.
-   De trainingsbelasting van de afgelopen weken.
-   Herstelmetingen rond die datum.
-   Je persoonlijke zones.
-   Vergelijkbare intervaltrainingen.

Daarnaast zou ik op iedere detailpagina een knop toevoegen:

**Vraag AI over deze analyse**

Zo hoef je niet telkens zelf informatie te verzamelen of uit te leggen
waarover je een vraag stelt.

Ook zou ik de AI expliciet laten onderscheiden tussen:

-   Gemeten feiten.
-   Statistische verbanden.
-   Mogelijke verklaringen.
-   Speculatie.

Dat sluit goed aan bij het bestaande principe van je applicatie: geen
conclusies presenteren die de data niet ondersteunt.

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

# 5. Wat zou ik als eerste implementeren?

Ik zou niet alles tegelijk aanpakken. Sommige wijzigingen beïnvloeden
meerdere berekeningen en kunnen daardoor onbedoeld andere conclusies
veranderen.

Dit is de volgorde die ik zelf zou gebruiken:

## Fase 1 --- Betrouwbaarheid

-   [x] Max-HR-bron centraliseren: Garmin-instelling vóór de p95-schatting (2 december 2026, zie 1.2).
-   [ ] Eigen scherm voor fysiologische parameters (max HR, rusthartslag, zones), zie 2.4.
-   [x] Ontbrekende dagen onderscheiden van rustdagen (2 december 2026, zie 1.1).
-   [x] HRV-classificatie centraliseren (2 december 2026, zie 1.2).
-   [ ] GAP-EF gebruiken voor relevante prestatievergelijkingen.
-   [x] Eén definitie van gelijkmatigheid gebruiken (2 december 2026, zie 1.2).
-   [x] Chronic-load-berekening corrigeren (2 december 2026, zie 1.1).

## Fase 2 --- Betere conclusies

-   [ ] Betrouwbaarheidsniveaus voor alle belangrijke conclusies.
-   [ ] Multiple-testing-correctie.
-   [ ] Hersteldetectie verbeteren.
-   [ ] Wedstrijdvoorspelling verbeteren.
-   [ ] Trainingsbelasting verder personaliseren.

## Fase 3 --- Frontend

-   [ ] Dashboard herstructureren.
-   [ ] Dagelijkse aanbeveling bovenaan plaatsen.
-   [ ] Navigatie vereenvoudigen.
-   [ ] Vergelijkingspagina's samenvoegen.
-   [ ] Grafieken interactiever maken.
-   [ ] Terminologie en badges uniformiseren.

## Fase 4 --- Nieuwe functionaliteiten

-   [ ] DailyRecommendationService.
-   [ ] Geplande versus uitgevoerde trainingen vergelijken.
-   [ ] Automatische detectie van prestatieontwikkelingen.
-   [ ] Dynamische trainingszones.
-   [ ] Contextbewuste AI-assistent.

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