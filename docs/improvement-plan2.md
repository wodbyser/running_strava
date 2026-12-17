# Audit- en verbeterplan 2 — Running Coach (17 december 2026)

> **Status:** read-only audit uitgevoerd op 17 december 2026 op commit `0e5c1fb`. Open werk wordt bijgehouden in
> [`improvement-plan.md`](improvement-plan.md); dit document is het volledige onderzoeksrapport met code-, test- en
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
  titel “Deze week”, de statistieken en `docs/weekly_recommendation.md` §9.2/§9.4 elkaar tegen.
- Geen test dekt `stats` voor een afgelopen week: `WeeklyPlanningServiceTest.kt:143` controleert alleen de
  dagkaart (`source`, `done`, `kind`), niet de totalen. De eerdere validatie in
  `docs/weekly_recommendation.md` §0.6/§0.7 (“aantal trainingsdagen per week klopt exact”) geldt daardoor niet
  meer voor een afgelopen week die live via de vorige/volgende-weeknavigatie wordt bekeken.

**Actie:** totale weekstatistieken voor afgelopen dagen laten tellen wat gedaan/gepland was (of expliciet
“vanaf vandaag” labelen en de titel aanpassen), met regressietests voor een volledig afgelopen week en een
gemengde huidige week.

### 1.2 Terreinbewuste schakelaar staat aan in productie, tegen de gedocumenteerde stand in

**Status: open — bevestigen vóór verdere stappen.**

In `app_settings` staat `terrain_aware_performance = true` (bijgewerkt `2026-12-17 11:06:54 UTC`).
`TerrainSettings` leest die sleutel (`runner/.../analysis/TerrainSettings.kt:27-33, 57`) en laat alle
prestatie- en wedstrijdpagina's GAP-berekeningen gebruiken zodra een cohort ervoor in aanmerking komt.

`docs/improvement-plan.md` (“Wat er nog open is” en §1.6) zegt echter dat de schakelaar **standaard uit staat en
uit blijft** omdat de hoogtepoort niet gevalideerd is. Dit is een configuratie-/beslissingsconflict, geen bewezen
codefout: op de huidige data vallen `/performance/data` en alle pacing-rijen van `/race/data` nog steeds terug op
gewone EF (`mixed_elevation_availability`, `elevation_unreliable`; `available: false`). Toch wijkt de draaiende
omgeving af van de gedocumenteerde release-instelling. Bevestig of dit bewust is aangezet en align daarna de
database of de documentatie.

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

### 2.2 Temperatuur ontbreekt volledig in de data

- `activity_streams.temp` is leeg voor **0 van 566 runs**.
- Daardoor is de temperatuurvergelijking in `ComparableRuns.criteria()` altijd `UNKNOWN`
  (`Comparable.kt:105`) en sluit temperatuur nooit een vergelijking uit; de `tempCapped`-tak van
  `EfIndex.trend()` (`EfIndex.kt:137-143`) kan nooit vuren; ook de koude-vlag in `Durability` en de
  warmte-waarschuwing in `RunComparison` blijven slapend.
- **Risico:** EF- of hartslagveranderingen door warme/koude periodes kunnen als conditieverandering worden
  geïnterpreteerd. Omdat Garmin geen temperatuurstroom levert is dit een datagat, geen codefout, maar de UI en
  prompt mogen niet suggereren dat temperatuur is meegenomen.

### 2.3 Trailherkenning hangt volledig af van Strava's `sport_type`

De trailregel gebruikt eerst Strava `sport_type`, dan `type`; de hoogtepoort sluit GAP voor TRAIL uit via
`trail_technical_terrain` (`ElevationQuality.kt`, plan §1.6). In de database heeft alleen **1 van de 566 runs**
`sport_type = 'TrailRun'`, terwijl 18 runs “trail” in de naam hebben (plan §1.6). Die 18 gelden als gewone runs
en kunnen in gewone vergelijkingscohorten belanden; er is geen technische-terreincompensatie. Bewust worden namen
niet gebruikt, maar dit blijft een belangrijk blinde vlek bij trailperiodes.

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
- **Geen planningssnapshots / replay.** `weekly_recommendation.md` §0.5 en §0.6 documenteren de bewuste afwijking:
  alles wordt op aanvraag opnieuw berekend, dus wat eerder geadviseerd werd kan niet worden teruggerekend of
  vergeleken met wat er echt gedaan is. Alleen uitgevoerde sessies/plannen zijn zichtbaar.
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
6. **Optionele vervolgfuncties, in waardeorde:** planningssnapshots/replay (zodat eerder advies te auditen is),
   expliciet verplaatsen van een geplande sessie met bevestiging (nu bewust afwezig) en multi-user-launchwerk
   (vlag staat uit; niet nodig voor persoonlijk dagelijks gebruik).

---

## 7. Beperkingen van deze audit

- Volledig read-only: geen POST-acties, geen mutatieflows, geen productie- of databasewijzigingen getest.
- Browsercontrole was op vaste viewports (1280×900 en 375×812), licht en donker; interacties zoals filters
  indienen zijn niet uitvoerig doorgelopen. Alle pagina's en JSON-endpoints zijn wel geladen en gecontroleerd op
  fouten, overloop en plausibele data.
- Geen onafhankelijke hoogtebron, geen temperatuurdata en geen snapshots aanwezig, dus die aspecten zijn beoordeeld
  op code, tests en beschikbare historiek, niet op externe grondwaarheid.
