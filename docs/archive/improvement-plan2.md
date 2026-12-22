# Audit- en verbeterplan 2 — Running Coach (17 december 2026)

> **Archived 2026-12-18.** Frozen read-only audit of 17 December 2026, kept as evidence. The follow-up outcomes
> as of 18 December 2026 are in the addendum below. Current open work lives only in
> [`docs/improvement-plan.md`](../improvement-plan.md).

### Addendum 18 december 2026 (status na de audit)

- **§1.1 Weektotalen:** opgelost in commit `32d39d3` met regressietests voor afgelopen en gemengde weken.
- **§2.1 GAP-EF:** de schakelaar is gebouwd en staat standaard uit; aanzetten vereist sinds commit `f04cc8d` een
  expliciete bevestiging dat GAP-EF niet gevalideerd is. Validatie tegen een onafhankelijke hoogtebron blijft een
  bewuste beperking.
- **§2.3 Terreinclassificatie:** geïmplementeerd in commit `fcd1bbb` (ROAD/TRAIL/MIXED/UNKNOWN + technische
  moeilijkheid, handmatige override beschermd tegen sync, titelsignalen, OSM-routecontrole achter de
  betrouwbaarheidsgate, controle-/bulkpagina en cohortregels in de vergelijkingen).
- **§2.5 Holm-correctie voor de EF-trends:** nog open en het enige actieve verbeterpunt in
  [`docs/improvement-plan.md`](../improvement-plan.md).
- **§3 Dagelijkse snapshots:** gebouwd in commit `2c11d2d` (`DailySnapshotService`, `GET /history`, geen backfill).
  Weeksnapshots/replay, expliciet verplaatsen, temperatuur/weer, onafhankelijke hoogtebron en parcoursprofiel/GPX
  blijven bewuste beperkingen.
- **§4 Weekkop en zekerheidstekst:** opgelost samen met §1.1.
- **§6 Resterend werk:** bijgewerkt; alleen de Holm-correctie voor EF-trends is nog actief werk.

> **Status:** read-only audit uitgevoerd op 17 december 2026 op commit `0e5c1fb`. Open werk wordt bijgehouden in
> [`docs/improvement-plan.md`](../improvement-plan.md); dit document is het volledige onderzoeksrapport met code-, test- en
> data-bewijs en de daaruit volgende acties.

## 0. Scope en uitgevoerde controles

- **Code:** alle in `improvement-plan.md` als gebouwd gemarkeerde onderdelen gecontroleerd, inclusief de maandkalender,
  de Daily Advisor als enige dagelijkse bron, de Weekly Planner, `load-v3`, de bewijsklassen en statistische toetsen,
  `race-v4`, `CriticalSpeed`, de hellingspoort (`elevation-v2`) en de navigatie.
- **Tests:** `:core:test` en `:runner:test` groen op Java 23: **810 core-tests en 499 runner-tests (1309 totaal),
  0 failures**. Eerdere testaantallen in de documentatie (758/477, 1077, 1082) dateren van eerdere momenten.
- **Browser:** 17 pagina's bekeken op 1280×900 en 375×812, licht en donker (`/`, `/today`, `/calendar`, `/week`,
  `/load`, `/performance`, `/race`, `/race/prep`, `/patterns`, `/deviations`, `/physiology`, `/plan`, `/recovery`,
  `/blocks`, `/activities`, `/pain`, `/ai`). Alle pagina's en de JSON-endpoints `/week/data`, `/load/data`,
  `/race/data` en `/performance/data` gaven 200; geen `NaN`, `Infinity`, `undefined`, stacktrace of console-error.
- **Echte data (alleen `SELECT` en GET):** 626 activiteiten, 566 runs, 512 met hartslag, 566 met stream en hoogte;
  1 als `TrailRun` gemarkeerd; 0 runs met temperatuurstroom. Garmin-dagtabellen (HRV, slaap, rusthartslag,
  Body Battery, stress) lopen tot 17 december 2026 met één gat van 7 dagen (8–14 maart 2025).
- **Geen wijzigingen:** geen repository-, database- of productiedata aangepast tijdens de audit.
- **Bestaande niet-gecommitte wijziging:** `docs/improvement-plan.md` had al een niet-gecommitte verwijdering van
  234 regels (het oude `Na review: Improvement 2.7`-blok). Die is behouden.

---

## 1. Kritieke bugs

### 1.1 Weekoverzicht toont verkeerde totalen voor afgelopen weken

**Status: gefixt (17 december 2026) — regressietests in `WeeklyPlannerTest` en `WeeklyPlanningServiceTest`.**

`WeeklyPlanner.stats()` telt alleen `live = days.filter { !it.date.isBefore(today) }`
(`core/.../coach/WeeklyPlan.kt:551-579`). `WeeklyPageBuilder.heroTitle()` en `stats()` doen hetzelfde
(`runner/.../analysis/WeeklyPageBuilder.kt:98-99, 138, 175-176`), en ook de weekzekerheid gebruikt alleen de
`live`-dagen (`WeeklyPlan.kt:223-234`).

Waargenomen op echte data voor `/week?week=2026-12-07` (week 7–13 december met drie gelopen trainingen van 6,0,
7,1 en 5,0 km):

- De pagina toont **“Trainingen 0 allemaal rustig”**, **“Afstand onbekend”**, **“Rustdagen 0 elke dag een
  training”**, **“Lange duurloop: geen”** en “Zekerheid hoog vandaag gemeten, de rest is een verwachting”.
- Werkelijk: 3 trainingen (18,1 km) en rustdagen op 8, 10, 12 en 13 december. De dagkaarten zelf tonen de runs wel
  goed.
- Omdat dezelfde `live`-filter ook op de huidige week werkt, worden de afgeronde rustdagen van maandag–woensdag
  (14–16 december) niet meegeteld: de huidige week toont “1 rustdag” terwijl de gekozen week vier rustdagen bevat.
  Als de bedoeling is om alleen “vanaf vandaag” te tonen, moet dat expliciet op de pagina staan; nu spreken de
  titel “Deze week”, de statistieken en `docs/archive/weekly_recommendation.md` §9.2/§9.4 elkaar tegen.
- Geen test dekt `stats` voor een afgelopen week: `WeeklyPlanningServiceTest.kt:143` controleert alleen de
  dagkaart (`source`, `done`, `kind`), niet de totalen. De eerdere validatie in
  `docs/archive/weekly_recommendation.md` §0.6/§0.7 (“aantal trainingsdagen per week klopt exact”) geldt daardoor niet
  meer voor een afgelopen week die live via de vorige/volgende-weeknavigatie wordt bekeken.

**Actie:** totale weekstatistieken voor afgelopen dagen laten tellen wat gedaan/gepland was (of expliciet
“vanaf vandaag” labelen en de titel aanpassen), met regressietests voor een volledig afgelopen week en een
gemengde huidige week.

---

## 2. Belangrijke algoritmische risico's

### 2.1 GAP-EF is nog niet gevalideerd tegen een onafhankelijke hoogtebron

- `ElevationQuality.HIGH` betekent expliciet “geen meetfouten gevonden”, **niet** bewezen juiste hoogte
  (`ElevationQuality.kt:10-14`). Plan §1.6 documenteert dat 13–15 van 15 vervormde profielen HIGH blijven; alleen
  een verdubbelde klim valt meestal af.
- Op de echte historiek zijn 27 van 566 runs geschikt voor GAP (plan §1.6) en krijgt **0 van de 14 wedstrijden**
  een terreinbewuste lezing (3 HIGH-wedstrijden zijn vlak/`negligible_gap_effect`, de rest onbetrouwbaar). Alle
  huidige EF-trends op `/performance/data` gebruiken `ORDINARY_EF`.
- **Risico:** de schakelaar aanzetten valideert de methode niet. Systematische vertekening, drift, verschoven of
  omgekeerde profielen kunnen de poort passeren. Houd de schakelaar uit of accepteer expliciet onvalidated GAP
  tot een onafhankelijke bron (kaarthoogte, herhaalde route, parcoursprofiel) bestaat.

### 2.3 Trailherkenning is onvoldoende betrouwbaar en afhankelijk van Strava-metadata

**Prioriteit: HIGH — Datakwaliteit / Trainingsanalyse**

**Probleem**

De huidige trailherkenning steunt voornamelijk op Strava-metadata:

1. Strava `sport_type = TrailRun`.
2. Als fallback Strava `type`.

Dit is onvoldoende voor mijn gebruik. Ik registreer trailtrainingen meestal als gewone `Run`-activiteiten op Strava. Soms vermeld ik trailgerelateerde informatie in de activiteitstitel, maar niet altijd.

In de huidige database:
- Slechts 1 van de 566 runs heeft `sport_type = 'TrailRun'`.
- 18 activiteiten bevatten het woord "trail" in hun naam.
- Die activiteiten kunnen momenteel als gewone weglooptrainingen worden behandeld en in verkeerde vergelijkingscohorten terechtkomen.

**Doel**

Ontwikkel een betrouwbare, zelfstandige terreinclassificatie die niet afhankelijk is van hoe een activiteit op Strava wordt geregistreerd.

#### 1. Scheid activiteitstype, terrein en technische moeilijkheid

Introduceer een afzonderlijke terreinclassificatie:

- `ROAD`: hoofdzakelijk verharde wegen.
- `TRAIL`: hoofdzakelijk onverharde paden, boswegen of trails.
- `MIXED`: betekenisvolle combinatie van weg en onverhard terrein.
- `UNKNOWN`: onvoldoende informatie om het terrein betrouwbaar te bepalen.

Houd technische moeilijkheid afzonderlijk bij:

- `NON_TECHNICAL`
- `TECHNICAL`
- `UNKNOWN`

Een vlakke, brede bosweg is bijvoorbeeld TRAIL, maar hoeft niet technisch moeilijk te zijn.

Classificeer niet automatisch iedere trail als technisch terrein.

#### 2. Gebruik meerdere classificatiebronnen

Ondersteun de volgende bronnen:

**A. Handmatige classificatie**
- De gebruiker kan een activiteit rechtstreeks in de Running Coach-app als ROAD, TRAIL, MIXED of UNKNOWN markeren.
- Een handmatige keuze heeft altijd de hoogste prioriteit.
- Handmatige classificaties moeten behouden blijven bij Strava-synchronisatie en updates.

**B. Strava-metadata**
- `sport_type = TrailRun` is een expliciete aanwijzing voor TRAIL.
- Gewone `Run` betekent niet automatisch ROAD.
- Strava `type` mag niet zelfstandig bepalen of een activiteit een trail is.

**C. Activiteitstitel**
- Herken relevante termen zoals `trail`, `bosloop`, `trailrun` en vergelijkbare aanduidingen.
- Gebruik deze termen als signalen om mogelijke trailactiviteiten te identificeren.
- Gebruik titels niet als definitief bewijs voor ROAD of TRAIL.
- Houd rekening met foutieve classificaties door bijvoorbeeld een trailgerelateerde evenementnaam of locatie.

**D. GPS-route en externe terreinmetadata**
Onderzoek of de bestaande GPS-route van een activiteit bruikbaar is om het terrein te bepalen.

Onderzoek specifiek de mogelijkheid om GPS-punten te vergelijken met OpenStreetMap-gegevens, waaronder:
- Weg- en padclassificatie.
- Beschikbare ondergrondinformatie (`surface`).
- Beschikbare padtype-informatie (`tracktype`).
- Het aandeel van de route dat over verschillende weg- en padtypes loopt.

Gebruik uitsluitend informatie die daadwerkelijk beschikbaar en voldoende betrouwbaar is.

Belangrijk:
- Een OSM `path` betekent niet automatisch onverhard terrein.
- Ontbrekende ondergrondinformatie betekent niet automatisch asfalt.
- Niet iedere GPS-route kan betrouwbaar aan kaartsegmenten worden gekoppeld.
- Beoordeel de dekking en betrouwbaarheid voordat automatische classificatie wordt toegestaan.

GPS/OSM mag in eerste instantie een classificatiesuggestie opleveren. Maak een definitieve automatische classificatie alleen mogelijk wanneer de gebruikte methode aantoonbaar voldoende betrouwbaar is.

Gebruik hoogteverschillen of elevation gain niet als zelfstandig bewijs dat een activiteit een trail is.

#### 3. Classificatie, betrouwbaarheid en herkomst

Zorg dat de applicatie onderscheid kan maken tussen:

- Handmatig bevestigd.
- Expliciet afgeleid uit Strava-metadata.
- Automatisch afgeleid uit terreinmetadata.
- Alleen een mogelijke classificatiesuggestie.
- Onbekend.

Bewaar waar nodig:
- De classificatie.
- De classificatiebron.
- Een betrouwbaarheidsindicatie.
- Of de classificatie handmatig bevestigd of overschreven is.

Een handmatige classificatie mag nooit stilzwijgend worden overschreven door automatische detectie of synchronisatie.

#### 4. Historische activiteiten controleren

Maak een overzicht van bestaande activiteiten die mogelijk verkeerd geclassificeerd zijn.

Begin minstens met de 18 bestaande activiteiten waarvan de naam "trail" bevat.

- Toon waarom een activiteit ter controle wordt voorgesteld.
- Laat de gebruiker de classificatie eenvoudig bevestigen of aanpassen.
- Ondersteun eventueel bulkclassificatie.
- Wijzig geen historische classificaties automatisch op basis van uitsluitend de naam.
- Behoud bestaande activiteitgegevens en synchronisatiegegevens.

#### 5. Integratie in trainingsanalyse en vergelijkingscohorten

Gebruik één centrale terreinclassificatie in de volledige applicatie.

Controleer minstens:
- `EfIndex.trend`.
- `PeriodComparisonService`.
- `RunComparisonService`.
- `ComparableRuns`.
- `TerrainComparison.select`.
- GAP/GAP-EF-geschiktheid.
- Trainingsanalyses en activiteitdetails.

Voorkom dat ROAD, TRAIL en MIXED zonder onderscheid in dezelfde terreinvergelijkingen terechtkomen.

Richtlijnen:
- ROAD-activiteiten worden vergeleken met geschikte ROAD-activiteiten.
- TRAIL-activiteiten worden bij voorkeur met vergelijkbare TRAIL-activiteiten vergeleken.
- MIXED wordt niet automatisch als ROAD of TRAIL behandeld.
- UNKNOWN wordt niet stilzwijgend als ROAD geclassificeerd.
- Wanneer onvoldoende vergelijkbare activiteiten beschikbaar zijn, toon dan dat er onvoldoende gegevens zijn in plaats van een misleidende vergelijking te maken.

Behoud de bestaande regels rond gewone EF en GAP-EF. Meng gewone EF en GAP-EF niet binnen dezelfde vergelijking of trend.

#### 6. GAP en technische terreinmoeilijkheid

Houd terreinclassificatie en GAP-geschiktheid afzonderlijk.

- TRAIL betekent niet automatisch dat GAP onbruikbaar is.
- Technisch terrein kan GAP ongeschikt maken, zelfs wanneer de hoogtegegevens HIGH zijn.
- Niet-technische, relatief vlakke onverharde paden mogen niet automatisch als technisch terrein worden beschouwd.
- UNKNOWN technische moeilijkheid mag niet automatisch als NON_TECHNICAL worden behandeld wanneer dit de GAP-geschiktheid beïnvloedt.
- Behoud de bestaande conservatieve elevation quality-gate.
- Schakel terrain-aware GAP/GAP-EF niet standaard in.
- Verlaag geen bestaande kwaliteitsdrempels.

#### 7. Testen

Voeg tests toe voor:
- Gewone Strava `Run` die handmatig als TRAIL wordt gemarkeerd.
- Strava `TrailRun` zonder handmatige override.
- Een gewone `Run` met "trail" in de titel.
- Een gewone `Run` zonder trailgerelateerde informatie.
- Een vlakke bosweg die TRAIL is, maar NON_TECHNICAL.
- Een technische trail.
- Een gemengde route.
- Ontbrekende of onbetrouwbare OSM-informatie.
- GPS-route die niet betrouwbaar aan kaartsegmenten gekoppeld kan worden.
- Handmatige classificatie die behouden blijft na synchronisatie.
- Correcte scheiding van ROAD-, TRAIL- en MIXED-cohorten.
- UNKNOWN-activiteiten die niet stilzwijgend als ROAD worden behandeld.
- GAP-geschiktheid die onafhankelijk van de terreinclassificatie wordt bepaald.

#### 8. Implementatiebeperkingen

- Audit eerst de bestaande architectuur en datamodellen.
- Introduceer geen dubbele of conflicterende classificatielogica.
- Behoud de Daily Advisor als enige autoriteit voor dagelijkse trainingsbeslissingen.
- Wijzig geen originele Strava- of Garmin-gegevens.
- Gebruik geen onbetrouwbare hoogtegegevens om terrein te classificeren.
- Voer geen automatische historische herclassificatie uit zonder betrouwbare onderbouwing.
- Behoud bestaande data en gebruik veilige databasemigraties.
- Houd de bestaande GAP-featureflag standaard uitgeschakeld.
- Implementeer geen repeat-route matching of GPX-uploadfunctionaliteit als onderdeel van deze verbetering.

#### Acceptatiecriteria

Een gewone Strava `Run` die daadwerkelijk een trailtraining is, kan correct als TRAIL worden geclassificeerd zonder dat Strava zelf `TrailRun` moet registreren.

De gebruiker kan classificaties controleren en corrigeren. De volledige trainingsanalyse respecteert de terreinclassificatie, zonder ROAD, TRAIL en MIXED onterecht met elkaar te vergelijken.

Automatische GPS/OSM-detectie mag alleen worden gebruikt wanneer de betrouwbaarheid ervan voldoende is aangetoond. Onvoldoende informatie resulteert in UNKNOWN of een classificatiesuggestie, nooit in een ongefundeerde definitieve classificatie.


### 2.4 Racevoorspelling gebruikt een vaste Riegel-exponent en extrapoleert ver

- `RaceModelFitter` gebruikt walk-forward-validatie en koos `RECENCY`-weging met vaste exponent 1,06
  (`personal = false`; `minPersonalRaces = 5`, huidige `personalRaces = 4`/`personalEnough = false` in
  `/race/data`).
- Over 13 wedstrijden heeft het gekozen model een mediane fout van **−2,47 %**
  (`minErrorPct = −18,45 %`, `maxErrorPct = +1,51 %`), beter dan de gewone baseline (`mainMaePct 2,76 %` vs
  `baselineMaePct 4,94 %`). De voorspellingen liggen systematisch iets te langzaam, met een lange snellere staart.
- Het doel van 42,195 km op 21 maart 2027 wordt voorspeld uit twee ankers van ~21,1 km (de recentste wedstrijd is
  68 dagen oud op de auditdatum), met `marathonWarning = true` en een brede, asymmetrische band (pagina:
  3:06:00, band 2:40:00–3:09:00). Er is **geen parcoursprofiel of weer** in de voorspelling; terreinbewuste
  pacing is niet beschikbaar (`RacePage.kt:254` toont de opmerking bij ontbrekend parcours).
- **Risico:** een sprong van twee halve-marathonankers naar een marathon 94 dagen vooruit blijft kwetsbaar,
  ondanks de bestaande waarschuwing en band. Laat de bestaande bewaking staan en versoepel geen
  extrapolatiegrenzen zonder nieuwe data.

### 2.5 Family-wise correctie geldt alleen voor de zes patronen

`Patterns.correct()` past Holm-correctie toe over de zes patronen (`Patterns.kt:497-520`), en `/patterns`
rapporteert correct 0 sterk, 1 indicatie, 3 geen verschil en 2 onvoldoende op echte data. `EfIndex.trend()` en
andere vergelijkingen over meerdere vensters/strata passen geen vergelijkbare familiecorrectie toe (`EfIndex.kt`).
Nu heeft `/performance` effectief één volledig toetsbare trend (365 dagen zone 1–2: 99 tegen 97 runs, sterk bewijs,
+12,8 % EF), dus de huidige blootstelling is klein; bij meer vergelijkbare strata/vensters stijgt de kans op een
toevallig “sterk” oordeel.

### 2.6 Drempels zijn expliciet voorstellen van de app

`LoadConfig` noemt zijn drempels “PROPOSALS … UNVERIFIED” (`Load.kt:14-17`); de bewijsklassen gebruiken door de app
gekozen importantiegrenzen (bijv. 3 % EF, Cohen's g ≥ 0,2 en 5 observaties per kant in `Evidence.kt:303-330`). Dit
staat eerlijk in de UI en documentatie, maar “sterk bewijs” betekent sterk tegen de eigen regels van de app, niet
extern gevalideerde wetenschap.

---

## 3. Ontbrekende functionaliteit

- **Geen parcours-/routeprofiel voor toekomstige wedstrijden.** Terreinbewuste wedstrijdpacing kan voor een
  aanstaande wedstrijd daardoor niet worden gemaakt; `RacePage.kt:254` toont een expliciete melding en
  `/race/data` heeft alle pacing-rijen op `available: false`. Dit blokkeert het beoogde terreinbewuste plannen
  (plan §1.6 en §4).
- **Geen onafhankelijke hoogtebron.** Dit blokkeert validatie van GAP en houdt de schakelaarbeslissing open (§1.6).
- **Geen temperatuur-/weerintegratie.** Nul runs hebben een temperatuurstroom; weer is ook niet beschikbaar voor
  toekomstige wedstrijden of historische trendcontext.
- **Weeksnapshots en replay van de weekplanning ontbreken nog; dagelijkse snapshots bestaan sinds 18 december 2026.**
  De app bewaart één onveranderlijke snapshot per dag van het dagadvies, met invoercontext, herkomst (gemeten,
  berekend, app-schatting, onbekend), versies en verwijzingen naar de planregel en gedane trainingen. `GET /history`
  toont die naast gepland en gedaan. De wekelijkse planner bewaart zelf nog geen weeksnapshots en eerdere dagen
  worden niet achteraf ingevuld (geen backfill). Zie `weekly_recommendation.md` §0.5, §0.6 en §8.2.
- **Geen expliciet verplaatsen van een geplande sessie.** Bewust volgens plan §2.5: een gemiste sessie blijft op
  zijn datum staan en `/calendar` schrijft nooit. Een verstandige keuze voor veiligheid, maar wel een gat in de
  dagelijkse planningsworkflow.
- **Kritische snelheid is op de huidige historiek niet bruikbaar.** De walk-forward-validatie geeft een mediane
  fout van **3,20 %**, boven de grens van 3,0 % (n=20, `validation.passes = false`, `/performance/data`). De poort
  werkt correct; in de praktijk kan CS nog niet in tempozones/analyses worden gebruikt tot er meer gevarieerde
  maximale inspanningen zijn.

---

## 4. Kleine UX-punten

- **Weekkop en zekerheidstekst zijn hard-coded voor “vandaag en verder”.** `WeeklyPageBuilder.heroTitle()` zegt
  altijd “Deze week”/“De komende twee weken” (`WeeklyPageBuilder.kt:138-151`) en `confidenceNote()` beschrijft
  metingen altijd als “vandaag gemeten” (`WeeklyPageBuilder.kt:219-223`). Bij het bekijken van een vorige of
  toekomstige week klopt die formulering niet. Dit hoort bij de fix van 1.1.
- **Geen andere reproduceerbare UX-defecten gevonden.** De schijnbare elementoverloop op 375 px en 1280 px
  (chips, tabellen, lange links) zit in bedoelde horizontaal scrollende containers (`.table-wrap` en scrollregels
  in `static/css/app.css:356, 562, 1248`), terwijl `scrollWidth - clientWidth = 0` op elke gecontroleerde pagina.
  Licht/donker, desktop/mobiel, navigatie (vijf toponderdelen en mobiele tabbar), lege staten en Nederlandse
  getalnotatie renden zonder zichtbare fouten.
- **Geen onverwachte lege staten of formatteringsfouten** in pagina's of JSON; `/load`, `/performance`, `/race`,
  `/patterns`, `/deviations`, `/calendar` en `/week` toonden zinvolle data of expliciete “onvoldoende/onbekend”-statussen.

---

## 5. Wat correct werkt en niet moet veranderen

- **Eén Daily Advisor als enige dagelijkse beslissingslaag.** `/today`, de dagkaart van vandaag in `/week` en
  `/calendar` roepen `DailyAdvisor.recommend` aan (`DailyAdvice.kt`, `WeeklyPlanner.todayDay`,
  `CalendarService`); `/today` (“Rustdag”) klopt met `/week` dag 17. Gedekt door `WeeklyPlannerTest`
  (`today is exactly the advice of the daily advisor`) en runner-tests.
- **De Weekly Planner verplaatst of overschrijft uitgevoerde sessies nooit.** `WeeklyPlanner.pastDay` geeft
  alleen `DONE`/`REST`/`PLAN_PAST`/`UNKNOWN`, en `planStatus` komt uit de gedeelde `PlanMath.status`
  (`WeeklyPlan.kt:246-276`, `Plan.kt:394-408`). What-if en “kan niet” zijn pure overlays; `WeekController` schrijft
  niets op GET. 7/14 dagen, moduswissel en 27 core- + 11 runner-plannertests zijn groen.
- **Load v3 (`load-v3`) gaat correct om met ontbrekende data.** `Rolling.window` vereist 70 % bekende dagen,
  `completeWindow` is streng voor de acute 7 dagen en `Rolling.baselineBefore` gebruikt een niet-overlappende
  28-daagse basis (`Load.kt:404-451`). Het echte Garmin-gat van 7 dagen (8–14 maart 2025) wordt als onbekend en
  niet als nul behandeld en raakt de huidige vensters niet. Op echte data toont `/today` belasting 81, 79 % onder
  het 28-daagse gemiddelde en 0 van 6 vermoeidheidssignalen actief.
- **De bewijsklasse is één samenhangende implementatie.** Vijf klassen, echte Welch-tverdeling, Hedges'-g-correctie,
  TOST-equivalentie en Holm-correctie in `Evidence.kt`; `EvidenceTest.kt` verifieert kritieke waarden, Welch-df,
  effectteken/correctie, TOST en Holm-monotonie. Echte data: 365-dagen zone 1–2 EF “sterk bewijs” verbeterd
  (+12,8 %, 99 tegen 97 runs); `/patterns` corrigeert eerlijk naar één indicatie na Holm. Vervang deze laag niet
  door paginagebonden regels.
- **Terreinvergelijking en fallbacks zijn consistent.** `TerrainComparison.select` dwingt één cohortmaat af
  (gewone EF-terugval tenzij het hele cohort in aanmerking komt; nooit mengen) en pagina's tonen de maat, reden en
  aantallen geschikte runs. De huidige `/performance/data` valt correct terug; `ElevationGate` (`elevation-v2`)
  onderscheidt HIGH/MEDIUM/LOW/UNKNOWN met redencodes en markeert trails/pauzes. Dat de schakelaar standaard uit
  staat is de bedoelde veilige stand (alleen de productie-DB-waarde wijkt af).
- **Racemodel-bewaking en eerlijkheid zijn goed.** Walk-forward modelkeuze in `Model.kt`, recente-ankerweging,
  `marathonWarning`, `outsideValidRange` en geen belofte van prestatieverbetering. `/race` toont voor 13
  afgelopen wedstrijden een zinvolle nauwkeurigheidsvergelijking; `/race/prep` toont het marathondoel over 94
  dagen met voorspelling en band. `Pacing.halves` gebruikt 13 wedstrijden met halve marathons en meldt 7/13
  langzamer tweede helft, mediaan +1,32 %. Behoud deze bewaking bij verdere wijzigingen.
- **Kritische-snelheidspoort werkt zoals bedoeld.** `CriticalSpeed.assess` verwerpt de huidige fit omdat de
  mediane walk-forward-fout 3,20 % > 3,0 % is (n=20, `Power.kt:91-97, 256-283`). Dit is correct conservatief gedrag;
  versoepel de grens niet alleen om een getal te krijgen.
- **Maandkalender hergebruikt de bestaande planrijen en statusregel.** `PlanCalendar.build` en `CalendarService`
  gebruiken `PlanMath.status` en de Daily Advisor alleen voor vandaag/toekomst (`PlanCalendar.kt`,
  `CalendarService.kt`), zonder tweede planningsregel. December 2026: 18 geplande trainingen + 13 rustdagen =
  132,0 km gepland; 6 runs/33,0 km gelopen; 0 gemist omdat alle geplande trainingsdata 1–16 december een
  overeenkomstige run hebben. November meldt correct 23 “extra” runs omdat de plandata op 30 november begint.
  Voeg geen aparte kalenderstatusregel toe.
- **Read-only pagina's en navigatie zijn intact.** Alle 17 hoofdroutes en data-endpoints (`/week/data`,
  `/load/data`, `/race/data`, `/performance/data`) geven 200 en zinvolle output wanneer ingelogd;
  `Navigation.kt` is de enige bron voor vijf secties/tabs; geen `NaN`/`Infinity`/`undefined`/stacktrace gevonden.

---

## 6. Resterend werk op prioriteit

1. **Fix de weektotalen voor afgelopen en gemengde weken** (bug 1.1). Bepaal of de weekstatistieken van de huidige
   week “de hele geselecteerde week” of “vanaf vandaag” betekenen, implementeer dat consistent in
   `WeeklyPlanner.stats`/`WeeklyPageBuilder`, corrigeer de hard-coded weekteksten en voeg regressietests toe voor
   een volledig afgelopen week en een huidige week met afgeronde dagen.
2. **Beslis over de terreinbewuste schakelaar** (1.2). Bevestig of `terrain_aware_performance = true` in productie
   bewust is; align tot de onafhankelijke hoogtevalidatie rond is de productie-instelling met de gedocumenteerde
   “uit”-stand, of accepteer en documenteer de onvalidated stand expliciet. Wijzig de kernpoort/cohortregels pas
   na die beslissing.
3. **Dicht de datagaten die de algoritmes beperken:** temperatuur/weer (nu 0/566 runs), onafhankelijke hoogtebron
   en parcoursprofielen voor GAP-validatie en toekomstige wedstrijdpacing, en meer gevarieerde maximale
   inspanningen als Kritische Snelheid gewenst is. Blijf intussen “onbekend/niet beschikbaar” tonen in plaats van
   te suggereren dat deze factoren zijn meegenomen.
4. **Bewaking en documentatie voor lange race-extrapolatie** (marathon uit halve-marathonankers; voorspelling per
   doel). Behoud de bestaande waarschuwing en band; monitoor de nauwkeurigheid zodra nieuwe wedstrijden
   binnenkomen en gebruik de puntvoorspelling niet als garantie.
5. **Documentatiehygiëne:** werk verouderde testaantallen bij (`758/477`, `1077` en `1082` tegenover de huidige
   810/499 = 1309), corrigeer de verouderde uitspraak “geen looptraining sinds 31 oktober” in
   `weekly_recommendation.md` §0.6, werk de GAP-“standaard uit”-tekst bij na de configuratiebeslissing en commit
   of behoud bewust de bestaande 234-regelige verwijdering in `docs/improvement-plan.md`.
6. **Optionele vervolgfuncties, in waardeorde:** dagelijkse snapshots/replay zijn gebouwd (18 december 2026:
   vastleggen na start/deploy en optioneel via cron, `GET /history` met invoercontext, herkomst en versies, zonder
   backfill); weeksnapshots van de wekelijkse planner en expliciet verplaatsen van een geplande sessie bestaan nog
   niet, en multi-user-launchwerk (vlag staat uit; niet nodig voor persoonlijk dagelijks gebruik) blijft open.

---

## 7. Beperkingen van deze audit

- Volledig read-only: geen POST-acties, geen mutatieflows, geen productie- of databasewijzigingen getest.
- Browsercontrole was op vaste viewports (1280×900 en 375×812), licht en donker; interacties zoals filters
  indienen zijn niet uitvoerig doorgelopen. Alle pagina's en JSON-endpoints zijn wel geladen en gecontroleerd op
  fouten, overloop en plausibele data.
- Geen onafhankelijke hoogtebron, geen temperatuurdata en geen snapshots aanwezig, dus die aspecten zijn beoordeeld
  op code, tests en beschikbare historiek, niet op externe grondwaarheid.
