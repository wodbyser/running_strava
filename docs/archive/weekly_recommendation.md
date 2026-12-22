# Feature: Weekly Planner & Training Forecast

> **Archived 2026-12-22.** Historical record: the feature is done (phases 1–6) and `/week` is live. Current deliberate
> limitations are in [`improvement-plan.md`](../improvement-plan.md). Read this file only for the functional
> specification, design rationale and validation history.

**Status:** Done (Fase 1–6; de wekelijkse planner bewaart nog geen weeksnapshots — sinds 18 december 2026 bewaart de app wel dagelijkse snapshots van het dagadvies in `/history`, zonder backfill van eerdere dagen)  
**Priority:** High  
**Scope:** Core + Runner + Frontend  
**Depends on:** Daily Advisor v2 (`archive/improvement-plan.md` §2.1.1)

---

## 0. Implementatiestatus en architectuuraudit

### 0.1 Wat al bestaat en rechtstreeks hergebruikt wordt

| Bestaand onderdeel | Hergebruik in de Weekly Planner |
|---|---|
| `core/.../coach/DailyAdvice.kt` (`DailyAdvisor`, `CoachInput`, `DailyAdvice`, `AdviceKind`, `AdviceAlternative`, `AdviceConfidence`) | De enige dagelijkse beslissingslaag. De planner roept `DailyAdvisor.recommend` per dag aan met een gesimuleerde context. Geen tweede coach. |
| `runner/.../analysis/DailyRecommendationService.kt` | Levert de gemeten `CoachInput` van vandaag (load, herstel, pijn, wedstrijd, planning, historiek). Wordt uitgebreid met `input(snapshot)` zodat de weekly service exact dezelfde basis gebruikt. |
| `LoadService.snapshot()` (`LoadSnapshot`) | Sessies, dagen, recovery-reeks, `overview` (acute/chronic load, band, signalen, readiness) en `hardIds`. |
| `PlanService` / `PlanRepository` | Bestaand weekplan, per dag. Alleen lezen; de planner schrijft nooit. |
| `RaceService.advice()` | Volgend doel en het gedeelde conditieoordeel (`RaceReadiness.condition`). |
| `PainSignal.of(...)` | Pijnalert/notitie; pijn wordt voor de hele horizon gerespecteerd. |
| `PlanMath` | Bestaande schatting van geplande belasting per km (niet opnieuw bedacht). |
| `PerfDates` | Nederlandse datums. |
| `DailyAdvicePageBuilder` | Bestaande redenen, confidence- en alternatiefteksten. |
| `AiAnalysisService` | Bestaande promptopbouw en guardrails. |

### 0.2 Afhankelijkheden op “vandaag” en hoe de planner daarmee omgaat

`DailyAdvisor` is datumgebaseerd via `CoachInput.today` en gebruikt `weekPlan`, `done`, `readiness`, `daysSinceRun/Hard/Long`, `breakDays`, `weekRuns`, `load7`, `activeSignals`, `painAlert` en `goal`. De planner:

- **Vandaag** gebruikt exact dezelfde `CoachInput` als `DailyRecommendationService.advice()`. Daardoor is het advies van vandaag gegarandeerd identiek (geen regressie).
- **Toekomstige dagen** krijgen een gesimuleerde `CoachInput`: de datum schuift op, de reeds voorgestelde sessies worden in `weekPlan` en in de tellers (`daysSinceRun/Hard/Long`, `runsSinceBreak`, `weekRuns`, `hardSessionsLast7`) meegenomen, `done` is leeg en er worden **geen toekomstige herstelmetingen verzonnen**. Alleen de gemeten toestand van vandaag (en voor morgen de laatst gemeten recovery, expliciet als aanname) beïnvloedt de planning.
- **Verleden dagen** in de geselecteerde periode krijgen geen nieuw advies: daar staan de werkelijk uitgevoerde trainingen en het oude plan. Uitgevoerde trainingen worden nooit overschreven.
- **Wedstrijden** worden via het bestaande `PlannedKind.RACE` en `CoachGoal` aan de advisor doorgegeven, ook als ze in de tweede week of buiten de gekozen week vallen.
- **Pijn** is een gemeten beperking en geldt voor de hele horizon tot de gebruiker een nieuwe registratie doet.
- **Onbekende dagen** blijven onbekend: de planner gebruikt `DayStatus`/`LoadSnapshot.days` niet als nul en de advisor krijgt de bestaande waarschuwingen.

### 0.3 Gekozen architectuur

- **Core (Fase 2):** nieuw bestand `core/.../coach/WeeklyPlan.kt` met `WeeklyPlanner`, `WeeklyInput`, `WeeklyPlan`, `WeeklyPlanDay`, `WhatIf` en `WeeklyConfidence`. De planner is puur en deterministisch, zonder Spring.
- **Runner (Fase 3):** `WeeklyPlanningService` assembleert `WeeklyInput` uit de bestaande services en roept `WeeklyPlanner.plan` aan. `WeeklyController` levert `/week`, `/week/data`, `/week/plan`, `/week/what-if`, `/week/prompt`.
- **Frontend (Fase 4):** `templates/week.html` + `WeeklyPageBuilder`, een compacte weekkaart op het dashboard en een navigatie-item onder **Coach**.
- **AI (Fase 5):** `AiAnalysisService.buildWeeklyPlanPrompt(plan)` met de deterministische week als bron van waarheid en expliciete “niet wijzigen”-regels.

### 0.4 Risico’s en mitigatie

| Risico | Mitigatie |
|---|---|
| Dubbele beslissingslogica | De planner bevat geen nieuwe trainingsdrempels; hij roept `DailyAdvisor` aan. Alleen de weeklaag kiest tussen toegestane dagen en spreidt sessies. |
| Toekomst voorgesteld als gemeten | `DaySource` maakt per dag expliciet onderscheid tussen gemeten, eigen plan, aanname en onbekend. De tweede week krijgt lagere confidence. |
| Regressie in de Daily Advisor | Vandaag gebruikt de originele `CoachInput`; de bestaande `/today`-tests blijven ongewijzigd en er komt een test dat `WeeklyPlanner` voor vandaag hetzelfde advies geeft. |
| Onbekende dag als rust | De planner gebruikt de bestaande `DayStatus`-gegevens en de advisorwaarschuwingen; een ontbrekende meting wordt nooit nul. |
| What-if schrijft per ongeluk | What-if is een puur `WeeklyInput`-overlay; de planner heeft geen repository en de controller schrijft niet. |
| Trage dashboardload | Het dashboard hergebruikt de al berekende `LoadSnapshot` voor de weekberekening. |

### 0.5 Implementatieplan per fase

1. **Fase 1 (audit):** uitgevoerd, zie 0.1–0.4.
2. **Fase 2 (core):** `WeeklyPlan.kt` + core-tests voor normale week, load, recovery, onderbreking, pijn, wedstrijd, lange duurloop/kwaliteit, gemiste training, extra training, beschikbaarheid, what-if, 7/14 dagen en confidence.
3. **Fase 3 (runner) — done:** `DailyRecommendationService.input()`/`basis()`, `PlanService.plansBetween()`, `WeeklyPlanningService`, `WeeklyController`, `WeeklyPageBuilder`.
4. **Fase 4 (frontend) — done:** `/week`, Coach-navigatie, dagkaarten, statistieken, what-if-formulier, dashboardkaart.
5. **Fase 5 (AI) — done:** `AiAnalysisService.buildWeeklyPlanPrompt()`, `/week/prompt`, `/week/prompt/download`, tests.
6. **Fase 6 (validatie) — done:** historische weken op de echte database, controle op afstand, dagen, onbekend en rust; bevindingen en beperking in §0.6 en §12.3.

> **Afwijking van de specificatie:** de wekelijkse planner bewaart zelf geen weeksnapshots in de database (spec §8.2 zegt “onderzoek … vermijd onnodige databasecomplexiteit”); hij rekent alles on demand opnieuw, zodat what-if en herberekening altijd actueel zijn. Wel bewaart de Daily Advisor sinds 18 december 2026 één onveranderlijke **dagsnapshot** per dag (advies, invoercontext met herkomst, versies en verwijzingen; `GET /history`, zonder backfill). Die dagsnapshots zijn geen weeksnapshots: de historische validatie van oude weken blijft reconstrueren met de huidige code. Dit staat als aandachtspunt in §0.6.

### 0.6 Stand per fase

**Fase 2 (core) — done.** Nieuw: `core/.../coach/WeeklyPlan.kt` (`WeeklyMode`, `WeeklyConfidence`, `DaySource`, `WeeklyPlanDay`, `WeeklyStats`, `WeeklyPlan`, `WhatIf`, `WeeklyInput`, `WeeklyPlanner`) en `core/.../coach/BreakState.kt`. `BreakState` is uit `DailyRecommendationService` naar `core` verhuisd zodat dagadvies en weekplanning dezelfde onderbrekingsregel gebruiken. `DailyAdvisor` kreeg de gedeelde checks `gapAfterHard`, `gapAfterLong`, `nextQuality`, `qualityFits`, `longFits`; `recommend` gebruikt ze nu zelf, dus er is één bron voor de drempels.

Keuzes die in de code staan en niet in de oorspronkelijke tekst:

- **Vandaag** is exact `DailyAdvisor.recommend(base)` met de originele `CoachInput`. De weeklaag raakt vandaag niet aan.
- **Toekomstige dagen** krijgen `readiness = emptyList()`, `deviatingComponents/load7/activeSignals/sleepShortfall = null`, `loadLevel = UNKNOWN`. Er wordt dus geen herstelmeting verzonnen. De tellers (`daysSinceRun/Hard/Long`, `hardSessionsLast7`, `runDaysLast7`, `weekRuns`, `runsSinceBreak`) worden opnieuw berekend uit gemeten historie plus de al voorgestelde sessies.
- De **weekverdeling** komt uit het eigen ritme: `usualRunDaysPerWeek` (fallback `runDaysLast7`, dan `weekRuns`, laatste redmiddel 3), kwaliteit uit `hardSessionsLast7` (minstens 1 als er ooit hard gelopen is, hoogstens `MAX_QUALITY_LAST_7`), lange duurloop 1 als `usualLongMinutes` bekend is. De weekdagen zijn de dagen die de eigenaar werkelijk gebruikt.
- Een **gegenereerde sessie** gaat als plan door `DailyAdvisor` (die kan weigeren of verzachten); de reden wordt daarna “Deze week …” in plaats van “Je eigen planning”. Een **rustdag** uit de verdeling vervangt alleen een vrije keuze; pijn, wedstrijd, herstel, onderbreking en het eigen plan houden voorrang.
- **Wat-als** en **niet beschikbaar** zijn overlays op `WeeklyInput`; de planner heeft geen repository en schrijft niets.
- **Confidence** van de week is die van de minst zekere dag (vandaag hoog, dagen 1–6 middel, dag 7+ laag; ontbrekende metingen verlagen).
- **Na een wedstrijd** geldt de bestaande harde-trainingsafstand; er is geen nieuwe post-race-regel toegevoegd.

Tests: `core/src/test/.../WeeklyPlannerTest.kt` dekt de scenario's uit §12.1/12.2 (normale week, hoge/lage belasting, slecht herstel, onvolledige dekking, onbekende dag, 7- en 14-daagse onderbreking, wedstrijd binnen 7 dagen en in de volgende week, dag na wedstrijd, pijn, kwaliteit na lange duurloop, gemist, extra, beschikbaarheid, what-if, 14 dagen, vandaag identiek aan `/today`). `:core:test :runner:test` was groen (destijds 1077 tests, 0 failures; bij de audit van 17 december 2026: 810 core- plus 499 runner-tests = 1309 totaal, 0 failures).

**Fase 3 (runner) — done.** `DailyRecommendationService` stelt nu `basis(snapshot)`/`input(snapshot)` beschikbaar (`DailyBasis(input, runs, weekPlan, upcomingRacePlans)`), zodat de week exact dezelfde gemeten basis en dezelfde runs gebruikt als het dagadvies; `advice()` delegeert daarnaar en verandert niet van uitkomst. `PlanService.plansBetween(from, to)` is de enige nieuwe leesfunctie. Nieuw: `runner/.../analysis/WeeklyPlanningService.kt` (maandag als weekstart, 7 of 14 dagen, plannen van start tot en met `eind + 7` zodat de wedstrijdweek van de laatste dagen klopt, `hardIds` en `DayStatus` uit dezelfde `LoadSnapshot`, "kan niet" uit de planregel met `WeeklyPlanner.UNAVAILABLE_NOTE`) en `runner/.../frontend/WeeklyController.kt` (`GET /week`, `GET /week/data`, `POST /week/what-if`, `POST /week/unavailable`, `POST /week/plan`, `GET /week/prompt`, `GET /week/prompt/download`). Geen enkele GET schrijft; what-if is een queryparameter en de controller schrijft die nooit weg.

Afwijkingen en keuzes in de runner:

- **Geen nieuwe opslag.** Een dag die niet kan, wordt bewaard als bestaande planregel `REST` met note `niet beschikbaar` (constante in `core`). Daardoor is er geen extra tabel, geen migratie en blijven `/plan` en de bestaande planopslag werken.
- **`/week` rendert altijd.** Een onleesbare `week`-parameter geeft een melding en de huidige week; `days` wordt op 7 of 14 afgekapt (alles ≥ 14 wordt 14).
- **Dashboard hergebruikt zijn snapshot.** `FrontendController` laadt `LoadService.snapshot()` één keer en gebruikt die voor zowel het dagadvies als de weekkaart, zodat de pagina de belastinganalyse niet twee keer draait.
- **`/week/data`** geeft de ruwe `WeeklyPlan` als JSON voor tests en latere clients; het is geen tweede berekening.

Tests: `runner/src/test/.../WeeklyPlanningServiceTest.kt` (vandaag identiek aan het dagadvies, maandagstart en 7/14 dagen, gemeten dag als `DONE`, eigen plan in beide modi, "kan niet", what-if schrijft niets, tweede week laag, AI-prompt zonder verzonnen cijfers) en `runner/src/test/.../WeekControllerTest.kt` (renderen zonder halve template, onleesbare week, 14 dagen, opslaan, "kan niet" aan/uit, what-if als redirect zonder schrijfactie, AI-pagina).

**Fase 4 (frontend) — done.** `week.html` op de bestaande bouwstenen: conclusie eerst (`.hero`), statistieken in `.stat-grid`, 7/14 en modus als `.seg`, per dag een `.day-card` met bronpil, advies, eigen plan, gedaan, reden en een `details` met what-if, "kan niet" en "zet in mijn plan". Nederlandse datums via `PerfDates`, geen ISO-datums in de tekst, alles zonder JavaScript-behoefte. Planning heeft de tab Week; het dashboard heeft een kaart "Deze week" met zeven chips (`.week-strip`, twee kolommen op mobiel). `WeeklyPageBuilder` formatteert alleen: geen drempel of beslissing staat in de runner.

**Fase 5 (AI) — done.** `AiAnalysisService.buildWeeklyPlanPrompt(plan)` bouwt dezelfde context en guardrails als het dagadvies, met de verdeling, elke dag met bron, eigen plan, "waarom", afwijking en de waarschuwingen. De prompt zegt expliciet dat de AI niets mag toevoegen, verplaatsen of verzwaren en dat onbekend onbekend blijft. Zonder gegevens geeft de prompt de bestaande "geen trainingsdata"-tekst terug in plaats van een verzonnen week. `/week/prompt` toont hem, `/week/prompt/download` geeft `weekplanning.txt`.

**Fase 6 (historische validatie) — done, met één harde beperking.** De validatie liep op de echte database (PostgreSQL, 535 runs) via `/week/data` voor twaalf weken:

- **Afstand en dagen kloppen exact met de database** voor de historische reconstructie met vaste klok. De audit van 17 december 2026 (`archive/improvement-plan2.md` §1.1) vond dat een afgelopen week die live via de navigatie op `/week` werd bekeken alleen de dagen vanaf vandaag telde; dat is hersteld. De weekstatistieken dekken nu de hele getoonde periode: afgelopen dagen tellen wat gedaan is, vandaag en later het advies. Voor twaalf opeenvolgende weken (3 aug – 26 okt 2026) is `stats.doneKm` van de pagina gelijk aan de SQL-som per week: 72,9 / 17,1 / 37,4 / 70,3 / 75,8 / 39,2 / 79,5 / 85,3 / 57,5 / 45,7 / 0,0 / 32,1 km. Ook het aantal dagen met een training klopt per week.
- **Onbekend blijft onbekend.** Weken zonder registratie én zonder horlogebewijs (9 nov – 6 dec) tonen zeven dagen `Onbekend`, geen rust en geen training.
- **Gevonden en hersteld tijdens de validatie:** een bevestigde rustdag in het verleden werd als `Uitgevoerd` met "Geen training" getoond; dat is nu `DaySource.REST` met "Rust". Een dag met een andere sport dan lopen heet nu "Andere activiteit". Beide zijn met tests vastgelegd.
- **Beperking:** de wekelijkse planner bewaart geen weeksnapshots (§0.5, afwijking), dus voor de historische validatie is niet te herspelen wat de app toen per week adviseerde. Sinds 18 december 2026 bewaart de app wel dagelijkse snapshots van het dagadvies (`GET /history`, vanaf die dag, zonder backfill van eerdere dagen), zodat vanaf dan "toen versus nu" per dag kan worden bekeken. De validatie controleert de reconstrueerbare delen (uitgevoerd, onbekend, rust, eigen plan) en de invarianten van de verdeling zitten in de core-tests.
- **Datacontrole:** de owner-database had sinds 31 oktober 2026 geen looptraining. De week van 9 december laat daarom terecht een herstelopbouw zien en de confidence staat op laag; dat is gedrag van de bestaande Daily Advisor, niet van de weeklaag. (Achterhaald: zie §0.7 hieronder — inmiddels staan er weer runs tot en met 7 december 2026 in de database.)

Frontend gecontroleerd in een browser (Chrome, echte data, tweede instantie op poort 8091, de app op 8080 bleef draaien): `/week` op 1280 px en op 390 px (echte mobiele viewport), `/week?days=14`, een what-if dat door de daglaag geweigerd wordt, `/week/prompt` en het dashboard met de weekkaart. Daarbij zijn de encoding van `–` en `·`, de dubbele "vandaag, vandaag" in de prompt, de kop boven een 14-daagse week en de onduidelijke weergave van een geweigerde what-if hersteld.

### 0.7 Audit 10 december 2026 (kritische doorlichting op echte data)

Doel: controleren of de verdeling die de weeklaag voorstelt klopt met wat de eigenaar werkelijk doet, en alleen dat aanpassen wat de data aantoont. De Daily Advisor blijft de enige dagelijkse beslissing; er zijn geen nieuwe fysiologische drempels, opbouwpercentages of deload-schema's toegevoegd.

**Methode (en waarom ze beperkt is).** Bij deze audit (stand 10 december 2026) bewaarde de app geen planningssnapshots (§0.5), dus wat er op een maandag écht geadviseerd werd, stond nergens. Daarom is de audit opnieuw uitgevoerd met de echte code: de app-stack (zelfde jar, zelfde `core`) tegen een **kopie van de owner-database die op de beslisdatum is afgekapt** (alle activiteiten, Garmin-dagrijen, planregels, pijnlog, wedstrijddoelen en voorspellingslog van ná die datum verwijderd), met een vaste klok op die datum. Dat is een reconstructie met de code van vandaag, geen opgeslagen advies. Wat de vergelijking wél kan: aantonen dat de app alleen data van vóór de beslisdatum gebruikt, en de voorgestelde week naast de werkelijk gelopen week leggen.

Per beslismoment (maandag) is `/week/data?week=<maandag>&mode=RECOMMEND` opgevraagd; `runs` zijn de toekomstige loopdagen in de verdeling (een run die op de beslisochtend al gedaan was, staat als `DONE`/`REST` en telt daar niet mee), `q` is het aantal kwaliteitstrainingen, `km` de weeksom.

| week | vóór de audit (runs/q/km) | ná de audit | werkelijk gelopen |
|---|---|---|---|
| 14 sep 2026 | 3 / 0 / 47,1–52,5 | 4 / 1 / 54–63 | 6 runs, 79,5 km, 2 kwaliteit (W4 T1 intervallen, W4 T3 tempo), lang 24,0 |
| 21 sep 2026 | 3 / 1 / 46,3–52,4 | 4 / 1 / 55–63 | 6 runs, 85,3 km, 2 kwaliteit (W5 T2, W5 T4), lang 22,0 |
| 5 okt 2026 | 5 / 0 / 64,4–73,4 | 6 / 0 / 73–84 | 4 runs, 45,7 km, incl. halve marathon Brugge 1:29:42 (11 okt) |
| 19 okt 2026 | 5 / 0 / 46,3–59,3 | 6 / 0 / 56–71 | 0 runs (twee weken niets) |
| 2 nov 2026 | 4 / 0 / 45,0–53,6 | onveranderd | 6 trailruns, 57,4 km (wandelvakantie, geen structuur) |
| 16 nov 2026 | 4 / 0 / 37,1–45,6 | onveranderd | 6 runs, 62,6 km, 2 kwaliteit, lang 17,0 |
| 23 nov 2026 | 4 / 1 / 35,8–46,3 | onveranderd | 6 runs, 66,3 km, 2 kwaliteit, lang 20,0 |
| 30 nov 2026 | 4 / 0 / geen totaal | 4 / 0 / 17–22 | 4 runs, 22,3 km, incl. Wintercorrida 5 km (17:25) |

**Gevonden en hersteld (met de data als bewijs):**

1. **Het aantal loopdagen liep achter op het echte ritme.** `usualRunDaysPerWeek` was de mediaan van *alle* volledige weken in het laadvenster van 26 weken (`DailyRecommendationService`), terwijl de documentatie "de volledige recente weken" zegt. Een opbouw naar zes runs per week bleef daardoor "vier dagen per week" heten: mediaan 4,0 (14 sep), 4,5 (5 okt), 5,0 (16 en 23 nov), terwijl de laatste vier volledige weken 5,5–6,0 waren en de werkelijk gelopen weken 6. Gevolg: drie of vier voorgestelde loopdagen in weken met zes gelopen dagen. Nu: mediaan van de **laatste acht volledige weken**, hetzelfde venster als de "gebruikelijke rustige duurloop" (`EASY_LOOKBACK_DAYS = 56`). Effect: +1 loopdag op 14 sep, 21 sep, 5 okt en 19 okt; 2, 16 en 23 nov blijven gelijk (mediaan 5, en de run van de beslisochtend telt al mee). Het gat van 1–2 dagen blijft in die weken staan (zie beperkingen).
2. **Twee kwaliteitstrainingen in één week waren onmogelijk.** Het weekdoel kwam uit `hardSessionsLast7` (minstens 1, hoogstens `MAX_QUALITY_LAST_7`), maar `DailyAdvisor.qualityFits` weigert een kwaliteitstraining zodra `hardSessionsLast7 >= MAX_QUALITY_LAST_7`, en die teller loopt mee met de zojuist voorgestelde sessie. Een week met een doel van 2 kon dus nooit 2 kwaliteitstrainingen krijgen, en een week ná twee harde trainingen kreeg 0: 14 sep (0 voorgesteld, 2 gedaan), 16 nov (0 voorgesteld, 2 gedaan), 21 sep (1 voorgesteld, 2 gedaan). Nu komt het doel uit de **eigen weken** (mediaan van het aantal harde trainingen per week met minstens één run, laatste acht weken, zelfde `hardIds`/`cls.hardByClass`-definitie als de daglaag), met de dagelijkse controle onverkort als poort en `MAX_QUALITY_LAST_7` als bovengrens. Effect: 14 sep 0 → 1 kwaliteit (tempo op woensdag).
3. **Een wedstrijddag zonder afstand wiste het hele weektotaal.** `WeeklyStats` somde alleen als élke trainingsdag een schatting had. In de week van 30 nov (4 trainingsdagen) en in de huidige week (7–13 dec, wedstrijd 11 dec) stond daardoor "Afstand: onbekend" en verdwenen ook de minuten, puur omdat het wedstrijddoel nog niet geregistreerd was en Strava een wedstrijd pas achteraf markeert. Nu worden de bekende dagen opgeteld en is het totaal expliciet een **ondergrens**, met het aantal dagen zonder schatting (`daysWithoutEstimate`), een waarschuwing op de pagina en dezelfde vermelding in de AI-prompt. Effect: 30 nov 17–22 km, huidige week 11,8–15,2 km in plaats van "onbekend".

**Bevestigd gedrag (geen wijziging nodig):**

- **Vandaag is exact het dagadvies.** `/today` en de weekkaart van 10 december zeggen allebei "Rustdag — vandaag geen training" (wedstrijdweek); de weeklaag raakt vandaag niet aan.
- **Niets wordt automatisch ingehaald.** De geplande interval van woensdag 9 december is niet gelopen; donderdag 10 blijft rust, vrijdag 11 wedstrijd, 12–13 rustig. De gemiste training staat als "niet gedaan" en wordt nergens goedgemaakt.
- **Wedstrijdweek tapt af.** De week van 30 november (5 km-wedstrijd op 5 december) kreeg twee korte rustige lopen van 5,1–6,8 km, rust op donderdag en vrijdag en de wedstrijd op zaterdag; gelopen: 7,4 / 6,1 / 4,3 km en de wedstrijd. Geen zware sessie in de laatste 48 uur.
- **Onbekend blijft onbekend.** De weken zonder registratie (9–30 november in de eerdere validatie) tonen `Onbekend`; in de replay met afgekapte data worden dagen na de beslisdatum niet ineens "rust".
- **Geen data van na de beslisdatum.** De replay met afgekapte database geeft hetzelfde beeld als de volledige database, behalve waar de latere informatie ontbreekt (de wedstrijd van 5 december heeft in de replay van 30 november geen afstand, want het doel bestond nog niet). De app gebruikt dus geen toekomst bij het beslissen.

**Beperkingen die bewust blijven staan (niet opgelost, wel benoemd):**

- **Een wedstrijd die de app niet kent, bestaat niet.** Op maandag 5 oktober stelde de planner een lange duurloop van 29,6–31,4 km voor en 5–6 loopdagen, in de week van de halve marathon van Brugge (zondag 11 oktober, 1:29:42 officieel). Het doel en de planregel bestonden op dat moment nog niet en Strava markeert een wedstrijd pas achteraf; `POST /race/strava-recheck` leest alleen bestaande summary's opnieuw. De enige oplossing is het doel (of de race in je plan) op tijd registreren; de code kan dit niet raden zonder wedstrijden te verzinnen.
- **Na een onderbreking gaat de week meteen terug naar het oude volume, inclusief de lange duurloop.** 19 oktober (na ~2 weken zonder lopen): drie hersteldagen van 4,4–7,0 km via `na_onderbreking`, daarna 9,6–11,3 km en een lange duurloop van 23,5–27,0 km op 24 oktober, vijf dagen na de herstart (46–59 km vóór de audit, 56–71 km erna). Er is geen weekregel voor hervatten; alleen de daglaag remt de eerste dagen. De eigenaar liep die week niets, dus dit is niet te valideren. Bewust niet aangepast: dat zou een nieuwe fysiologische regel zijn.
- **Een vaste weekdag kan een sessie opslokken.** `qualityDays` en `longDay` zijn vaste weekdagen uit de geschiedenis. Valt de kwaliteitsdag op de beslisochtend zelf (16 november: doel 1, kwaliteitsdag maandag, maandag al gelopen), dan wordt die sessie niet naar een andere dag verschoven en blijft de week op 0 kwaliteit. Niet aangepast: het vraagt een ander weekday-model, en de winst (1 sessie in 1 van de 8 weken) weegt niet op tegen het risico op kwaliteit/lange-duurloop-botsingen.
- **Het gat in loopdagen blijft.** Ook na de aanpassing plant de week in een stabiel 6-daags ritme 4–5 loopdagen (16 en 23 november). De mediaan over acht weken bevat de twee weken zonder lopen (12 en 19 oktober) en zakt daardoor naar 5; de dag van de beslisochtend telt bovendien al mee. Het is een mediaan van gemeten weken, geen opbouwdoel, en de app verhoogt niet vanzelf.
- **Geen snapshots bij die audit.** Zonder opgeslagen input bleef "wat zei de app toen" onbekend; deze audit reconstrueerde met de huidige code. Sinds 18 december 2026 bewaart de app één dagsnapshot van het dagadvies per dag (`GET /history`), met de invoer en herkomst erbij en zonder backfill van eerdere dagen.
- **Toekomstige belasting is geschat, niet gemeten.** Km en minuten voor dagen na vandaag komen uit de eigen gebruikelijke duur en het eigen tempoband; herstel, slaap, HRV, signalen en het acute laadvenster zijn voor die dagen onbekend (`WeeklyInput.context` maakt ze leeg) en de confidence zakt vanaf dag 7 naar laag.
- **Meerweekse ondersteuning is 14 dagen, geen periodisering.** De tweede week gebruikt hetzelfde template en is gemarkeerd als vooruitblik; er is geen progressie of deload tussen weken (bewust: geen verzonnen opbouwregels).
- **De opmerking in §0.6 dat er sinds 31 oktober geen looptraining was, klopt niet meer** met de database van 10 december: er staan runs tot 7 december (o.a. 13, 20 en 28 november, 2, 5 en 7 december). De replay hierboven gebruikt die data.

**Validatie na de wijziging:** `:core:test :runner:test` groen (destijds 1082 tests, 0 failures; bij de audit van 17 december 2026: 1309 tests), met per gevonden probleem een regressietest (`WeeklyPlannerTest`: kwaliteitsdoel uit eigen weken, weektotaal als ondergrens bij een wedstrijddag zonder afstand, volledig totaal zonder ondergrens; `DailyRecommendationServiceTest`: mediaan over de laatste acht weken; `WeeklyPlanningServiceTest`: ondergrens in de AI-prompt). De acht replay-weken zijn opnieuw gedraaid met de nieuwe code (tabel hierboven). Browsercontrole op een eigen instantie (poort 8098, echte data, productie op 8082 bleef draaien): `/week` op 1425 px en op 390 px, `/week?days=14`, `mode=RECOMMEND` en `mode=OPTIMIZE_PLAN`, `/today`, `/week/prompt` (met "ondergrens" in de prompt) — de ondergrens staat in de hero ("Samen 11,8–15,2 km (ondergrens)") en in "Wat de app niet weet". Er is niets gecommit en de productie-instantie is niet aangeraakt.

### 0.8 Audit 17 december 2026 (read-only)

Volledig rapport: [`archive/improvement-plan2.md`](archive/improvement-plan2.md). Voor de Weekly Planner:

- **Gefixt (17 december 2026):** `/week` toonde verkeerde weektotalen voor afgelopen weken en miste afgeronde dagen in de huidige week. `WeeklyPlanner.stats()` en `WeeklyPageBuilder` telden alleen dagen vanaf `today`. Op echte data gaf `/week?week=2026-12-07` “Trainingen 0”, “Afstand onbekend”, “Rustdagen 0” en “Zekerheid hoog” voor een week met drie runs (6,0 / 7,1 / 5,0 km, samen 18,1 km) en vier rustdagen. De totalen, de weekzekerheid, de hero-titel en de zekerheidstekst dekken nu de hele getoonde periode: afgelopen dagen tellen wat gedaan is, vandaag en later het advies; een afgelopen week heet “Die week” en de zekerheidstekst zegt “alle dagen zijn gemeten”. Een geplande maar niet uitgevoerde training telt niet als trainingsdag, onbekend blijft onbekend. Regressietests dekken een volledig afgelopen week (`WeeklyPlannerTest`, `WeeklyPlanningServiceTest`) en een gemengde huidige week (`WeeklyPlannerTest`).
- **Ongewijzigd goed:** de Daily Advisor blijft de enige dagelijkse beslissing, de planner schrijft nooit op GET en verplaatst geen uitgevoerde sessies, en de 7/14-dagen-, what-if- en “kan niet”-stromen werken.

---

## 1. Doel

Breid de bestaande Daily Advisor uit met een intelligente **Weekly Planner** waarmee de gebruiker niet alleen aanbevelingen voor vandaag krijgt, maar ook trainingsaanbevelingen voor de komende 7 tot 14 dagen.

De gebruiker moet kunnen:

- Een aanbevolen trainingsweek bekijken.
- Een volledige week laten plannen op basis van zijn huidige conditie, trainingsbelasting, herstel, trainingsgeschiedenis en wedstrijddoelen.
- Aanbevelingen voor toekomstige dagen bekijken.
- Verschillende weken vooruit plannen.
- Zijn eigen trainingsplan vergelijken met de aanbevelingen van de coach.
- Een geplande trainingsdag aanpassen en onmiddellijk zien wat de impact is op de rest van de week.
- Bij veranderingen in herstel, pijn, trainingsbelasting of uitgevoerde trainingen de resterende planning laten herberekenen.

Het eindresultaat moet een dynamische trainingsplanning zijn die zich aanpast aan de actuele situatie van de loper.

**Belangrijk:** de planner mag geen statisch weekschema genereren dat vervolgens blind gevolgd moet worden. Het is een vooruitblik op basis van de momenteel beschikbare gegevens. De planning moet evolueren wanneer nieuwe informatie beschikbaar komt.

---

## 2. Architectuurprincipes

### 2.1 Hergebruik de bestaande Daily Advisor

De bestaande Daily Advisor blijft de enige autoriteit voor de deterministische dagelijkse trainingsbeslissing.

Herbruik de bestaande logica rond:

- Pijn en blessure-indicatoren.
- Herstel en recovery-componenten.
- Trainingsbelasting en load coverage.
- Recente trainingsgeschiedenis.
- Onderbrekingen en hervatten na een trainingspauze.
- Wedstrijden en tapering.
- Recente zware trainingen.
- Benodigde hersteltijd na intensieve sessies.
- Alternatieve aanbevelingen.
- Ontbrekende of onbetrouwbare gegevens.
- Onderscheid tussen gepland, aanbevolen en uitgevoerd.

**Niet doen:**

- Een tweede DailyAdvisor implementeren.
- Bestaande recovery- of loadberekeningen dupliceren.
- Zelf nieuwe HRV-, load- of herstelclassificaties introduceren.
- De bestaande beslissingsvolgorde omzeilen.
- AI laten beslissen over trainingsintensiteit of trainingsvolume.

### 2.2 Nieuwe architectuurlaag: Weekly Planner

Introduceer een nieuwe planningslaag boven de bestaande Daily Advisor.

De verantwoordelijkheden worden als volgt verdeeld:

| Component | Verantwoordelijkheid |
|---|---|
| DailyAdvisor | Bepaalt wat op een specifieke dag verantwoord is. |
| WeeklyPlanner | Verdeelt trainingen over meerdere dagen en optimaliseert de volledige week. |
| DailyRecommendationService | Levert de bestaande dagelijkse input en aanbevelingen. |
| WeeklyPlanningService | Bouwt de meerdaagse planning op basis van de WeeklyPlanner. |
| AI explanation | Legt de planning uit, maar verandert geen trainingsbeslissingen. |

De Weekly Planner moet gebruikmaken van de bestaande dagelijkse beslissingslogica, maar mag niet simpelweg zeven onafhankelijke dagelijkse adviezen naast elkaar plaatsen.

Een training op maandag beïnvloedt immers wat op dinsdag, woensdag en donderdag verstandig is.

### 2.3 Eén gedeelde beslissingslogica

Onderzoek hoe de bestaande `DailyAdvisor` veilig kan worden hergebruikt voor toekomstige dagen.

Indien de huidige implementatie rechtstreeks afhankelijk is van de actuele datum, actuele recovery of actuele uitgevoerde trainingen, introduceer dan een gecontroleerde context of snapshot waarmee een toekomstige planningsdag geëvalueerd kan worden.

Maak hierbij expliciet onderscheid tussen:

- **Gemeten gegevens:** werkelijk beschikbare Garmin- en Strava-data.
- **Geplande gegevens:** bestaande trainingen, wedstrijden en eigen plannen.
- **Aangenomen gegevens:** toekomstige herstel- en belastingsscenario's.
- **Onbekende gegevens:** informatie die nog niet beschikbaar is.

Een toekomstige dag mag nooit worden voorgesteld alsof de recovery of fysiologische toestand daarvan al gemeten is.

---

## 3. Planning horizon

Ondersteun twee planningshorizonten:

### 3.1 Weekly planning: 7 dagen

De standaardweergave.

De gebruiker krijgt een overzicht van maandag tot en met zondag met:

- Aanbevolen training per dag.
- Trainingscategorie.
- Intensiteit.
- Aanbevolen duur.
- Geschatte afstand indien voldoende onderbouwd.
- Herstel- en rustdagen.
- Alternatieve aanbeveling.
- Reden voor de aanbeveling.
- Confidence / betrouwbaarheid van de planning.

### 3.2 Extended planning: 14 dagen

Een vooruitblik op de komende twee weken.

Doel:

- Trainingssessies beter spreiden.
- Lange duurlopen en kwaliteitstrainingen op elkaar afstemmen.
- Wedstrijden en tapering meenemen.
- Herstelperiodes zichtbaar maken.
- De impact van een drukke trainingsweek op de volgende week inschatten.

De tweede week mag minder specifiek zijn dan de eerste week.

De planner moet duidelijk maken dat aanbevelingen verder in de toekomst minder betrouwbaar zijn.

### 3.3 Geen onbeperkte voorspellingen

Ondersteun voorlopig geen gedetailleerde planning van meerdere maanden.

Een periode van 7 tot 14 dagen is voldoende om de eerste versie betrouwbaar te valideren.

---

## 4. Input voor de Weekly Planner

Gebruik zoveel mogelijk bestaande services en analyses.

### 4.1 Athlete context

- Trainingsgeschiedenis.
- Recente trainingsfrequentie.
- Gebruikelijke trainingsduur.
- Gebruikelijke afstanden.
- Trainingsvoorkeuren.
- Eigen trainingsschema.
- Wedstrijddoelen.
- Beschikbare trainingsdagen.
- Eventuele beperkingen of rustdagen.

### 4.2 Training load

Hergebruik de bestaande Load V2-analyse:

- Acute load.
- Chronic load.
- Acute/chronic verhouding of bestaande load-band.
- Trainingsbelasting per dag.
- Trainingsbelasting per week.
- Load coverage.
- Known days.
- Hard training minutes.
- Recente trainingsfrequentie.

Respecteer de bestaande behandeling van onbekende dagen.

Een ontbrekende Garmin-registratie mag nooit automatisch als rustdag worden geïnterpreteerd.

### 4.3 Recovery

Hergebruik de bestaande recovery-analyse:

- HRV.
- Resting heart rate.
- Sleep.
- Body Battery.
- Recovery classification.
- Afwijkingen ten opzichte van de persoonlijke baseline.

Gebruik uitsluitend werkelijk beschikbare gegevens voor de actuele dag.

Voor toekomstige dagen mag de planner geen recoverymetingen verzinnen.

### 4.4 Training analysis

Hergebruik bestaande analyses:

- IntervalAnalysis.
- Performance V2.
- Duurzaamheid.
- Vermoeidheid en prestatieverval.
- Trainingsbelasting van recente sessies.
- Hersteltijd na zware trainingen.

### 4.5 Race context

Neem alle relevante wedstrijden mee:

- Wedstrijden in de huidige week.
- Wedstrijden in de volgende week.
- Wedstrijden verder binnen de planningshorizon.
- Afstand en wedstrijddoel indien beschikbaar.
- Taperperiode.
- Herstel na een wedstrijd.

Een wedstrijd mag niet verdwijnen omdat die buiten de huidige `weekPlan` valt.

---

## 5. Weekly Planning Engine

### 5.1 Hoofdverantwoordelijkheid

De Weekly Planner genereert een samenhangende trainingsplanning voor de volledige geselecteerde periode.

De planner moet rekening houden met:

1. De huidige toestand van de loper.
2. De bestaande trainingsgeschiedenis.
3. Het huidige trainingsplan.
4. De beschikbare trainingsdagen.
5. De gewenste trainingsfrequentie.
6. Wedstrijden en wedstrijddoelen.
7. Herstel tussen opeenvolgende trainingen.
8. De invloed van geplande sessies op latere dagen.

### 5.2 Planning in twee fasen

Gebruik bij voorkeur een tweefasige aanpak.

**Fase A — Dagelijkse haalbaarheid**

Gebruik de bestaande DailyAdvisor-logica om te bepalen welke trainingscategorieën op iedere dag mogelijk of uitgesloten zijn.

Voorbeeld:

- Rust noodzakelijk.
- Hersteltraining mogelijk.
- Easy run mogelijk.
- Kwaliteitstraining mogelijk.
- Lange duurloop mogelijk.
- Wedstrijd.
- Pijnbeperking.
- Onvoldoende gegevens.

Deze fase moet rekening houden met de toestand van de loper en de geplande trainingen.

**Fase B — Weekoptimalisatie**

De Weekly Planner verdeelt de toegestane trainingen over de beschikbare dagen.

Optimaliseer hierbij:

- Spreiding van intensieve trainingen.
- Herstel tussen zware sessies.
- Plaatsing van de lange duurloop.
- Trainingsfrequentie.
- Totale trainingsduur.
- Wedstrijdvoorbereiding.
- Rustdagen.
- Consistentie met het bestaande trainingsplan.

Een trainingsweek moet als één geheel beoordeeld worden.

Een individueel toegestane kwaliteitstraining betekent bijvoorbeeld niet automatisch dat die training ook de beste keuze is wanneer er later die week al een zware wedstrijd gepland staat.

### 5.3 Onderlinge afhankelijkheid van trainingen

Dit is een cruciaal onderdeel.

De planner moet bij iedere geplande training rekening houden met de gevolgen voor de daaropvolgende dagen.

Voorbeelden:

- Een kwaliteitstraining verhoogt de herstelbehoefte.
- Een lange duurloop kan de volgende kwaliteitstraining beperken.
- Een wedstrijd kan de rest van de week beïnvloeden.
- Een onverwachte extra training kan de oorspronkelijke planning ongeldig maken.
- Een gemiste training mag niet automatisch naar de volgende dag worden verschoven.

Gebruik bestaande herstelvereisten en trainingsclassificaties.

Introduceer geen willekeurige vaste hersteltijden wanneer er al bestaande logica beschikbaar is.

### 5.4 Geen automatische inhaaltrainingen

Wanneer een training niet wordt uitgevoerd:

- Probeer die niet automatisch naar de volgende dag te verplaatsen.
- Herbereken de resterende planning.
- Beoordeel eerst of de gemiste sessie nog relevant is.
- Voorkom opeenstapeling van intensieve trainingen.
- Geef indien nodig aan dat de training beter volledig geschrapt wordt.

Consistentie en herstel zijn belangrijker dan het afwerken van iedere geplande sessie.

---

## 6. Planning modes

Ondersteun drie verschillende manieren van plannen.

### 6.1 Recommended week

De gebruiker vraagt de coach om zelfstandig een aanbevolen trainingsweek samen te stellen.

De planner gebruikt:

- Huidige load.
- Recovery.
- Recente prestaties.
- Trainingsgeschiedenis.
- Wedstrijddoelen.
- Beschikbare trainingsdagen.
- Eventuele eigen voorkeuren.

De planner bepaalt de aanbevolen trainingsverdeling.

### 6.2 Existing plan optimization

De gebruiker heeft al een trainingsschema.

De planner behoudt de oorspronkelijke intentie, maar controleert of de planning realistisch en verantwoord is.

Mogelijke aanbevelingen:

- Training behouden.
- Training inkorten.
- Training vervangen door een easy run.
- Training verschuiven.
- Training schrappen.
- Extra herstel inplannen.

Maak duidelijk onderscheid tussen het oorspronkelijke plan en het advies van de coach.

### 6.3 What-if planning

De gebruiker kan een hypothetische wijziging onderzoeken zonder zijn bestaande planning onmiddellijk te wijzigen.

Voorbeelden:

- Wat als ik maandag een kwaliteitstraining doe?
- Wat als ik zaterdag een lange duurloop doe?
- Wat als ik woensdag niet kan lopen?
- Wat als ik deze week maar drie keer kan trainen?
- Wat als ik vrijdag een wedstrijd heb?
- Wat als ik een extra rustdag neem?

De planner berekent de impact op de rest van de week.

Een what-if scenario mag geen bestaande training of planning overschrijven.

---

## 7. Dagelijkse aanbevelingen binnen een week

Iedere dag in de planning krijgt een eigen aanbeveling.

Gebruik zoveel mogelijk de bestaande `DailyAdvice`-structuur.

Per dag moeten minstens de volgende velden beschikbaar zijn:

- Datum.
- Aanbevolen trainingscategorie.
- Aanbevolen duur.
- Aanbevolen afstand indien betrouwbaar berekenbaar.
- Intensiteit of pace guidance indien onderbouwd.
- Geplande training.
- Alternatieve aanbeveling.
- Reden voor de aanbeveling.
- Beperkingen of waarschuwingen.
- Confidence.
- Status van de aanbeveling.

Voorbeeld van trainingscategorieën:

- REST.
- VERY_EASY.
- EASY.
- LONG_RUN.
- QUALITY.
- RACE.
- RECOVERY.
- UNKNOWN.

Gebruik bestaande enums en modellen waar mogelijk. Voeg geen duplicaten toe.

### 7.1 Alternatieven

Hergebruik het bestaande `AdviceAlternative`-model.

Een alternatieve training moet ook binnen de rest van de week passen.

Een alternatief dat vandaag eenvoudiger lijkt, maar morgen een geplande kwaliteitstraining onmogelijk maakt, is niet noodzakelijk een goed alternatief.

De planner moet daarom ook de gevolgen van alternatieven evalueren.

### 7.2 Confidence

Maak onderscheid tussen:

- **High:** voldoende betrouwbare gegevens en weinig onzekerheid.
- **Medium:** bruikbare gegevens, maar bepaalde toekomstige aannames.
- **Low:** beperkte trainingsgeschiedenis, onvolledige load coverage of veel onbekende informatie.

Confidence moet gebaseerd zijn op de kwaliteit van de input en de voorspelbaarheid van de planning.

Gebruik geen schijnprecisie of arbitraire percentages.

---

## 8. Dynamische herplanning

De planning mag niet statisch blijven.

Wanneer nieuwe gegevens beschikbaar komen, moet de resterende planning opnieuw beoordeeld kunnen worden.

Triggers:

- Nieuwe Strava-activiteit.
- Nieuwe Garmin-data.
- Nieuwe recoverymetingen.
- Nieuwe pijnregistratie.
- Gewijzigd trainingsplan.
- Gewijzigde wedstrijd.
- Een training die niet uitgevoerd werd.
- Een onverwachte extra training.
- Gewijzigde beschikbaarheid.

### 8.1 Herberekening

Bij een wijziging:

1. Behoud uitgevoerde trainingen als historische feiten.
2. Behoud expliciet vastgelegde wedstrijden.
3. Beoordeel de actuele toestand opnieuw.
4. Herbereken de resterende dagen.
5. Toon welke aanbevelingen veranderd zijn.
6. Geef een korte reden voor de wijzigingen.

Verander nooit stilzwijgend uitgevoerde trainingen.

### 8.2 Planning snapshots

Onderzoek of het nuttig is om planningsversies bij te houden.

Dit maakt het mogelijk om te zien:

- Wat de oorspronkelijke aanbeveling was.
- Welke wijzigingen werden aangebracht.
- Waarom de planning veranderde.
- Welke trainingen uiteindelijk werden uitgevoerd.

**Stand (18 december 2026).** Dagelijkse snapshots van het dagadvies zijn gebouwd: één onveranderlijke rij per
dag in de additieve tabel `daily_advice_snapshot` (unieke datum, alleen invoegen, geen update of delete), met het
advies, de invoercontext en herkomst (gemeten, berekend, app-schatting, onbekend), de versies van dagadvies en
belasting en verwijzingen naar de planregel en gedane trainingen. `DailySnapshotService` legt vast na een
start/deploy (en optioneel via cron); `GET /history` toont de historiek naast gepland en gedaan en schrijft nooit.
Er is geen backfill van dagen van vóór de uitrol, en de wekelijkse planner bewaart zelf nog geen weeksnapshots.

Vermijd onnodige databasecomplexiteit in de eerste implementatie.

---

## 9. Frontend

Introduceer een nieuwe pagina:

`/week`

De pagina moet de gebruiker in één oogopslag inzicht geven in zijn aanbevolen trainingsweek.

### 9.1 Weekoverzicht

Toon een overzicht van maandag tot zondag.

Iedere dag bevat:

- Dag en datum.
- Trainingscategorie.
- Trainingstitel.
- Duur.
- Afstand indien beschikbaar.
- Intensiteit.
- Status.
- Eventuele waarschuwing.

Gebruik visuele verschillen voor:

- Uitgevoerde trainingen.
- Huidige dag.
- Toekomstige aanbevelingen.
- Rustdagen.
- Wedstrijden.
- Gewijzigde aanbevelingen.
- Onvoldoende gegevens.

### 9.2 Weekstatistieken

Toon bovenaan:

- Aantal aanbevolen looptrainingen.
- Totale aanbevolen looptijd.
- Geschatte weekafstand indien betrouwbaar.
- Aantal kwaliteitstrainingen.
- Aantal rustdagen.
- Lange duurloop.
- Wedstrijdinformatie.

Maak duidelijk onderscheid tussen geplande en werkelijk uitgevoerde kilometers.

De statistieken dekken de hele getoonde periode: op afgelopen dagen tellen wat werkelijk gedaan is (afstand en duur uit de run), vandaag en later het advies. Een geplande maar niet uitgevoerde training is geen trainingsdag en een dag zonder registratie blijft onbekend (nooit rust). Alleen wanneer de hele periode voorbij is heet de kop “Die week” en zegt de zekerheid dat de week gemeten is.

Toon geen exact weekvolume wanneer de onderliggende afstanden onvoldoende betrouwbaar zijn.

### 9.3 Dagdetails

Wanneer de gebruiker een dag selecteert, krijgt hij meer informatie:

- Waarom deze training wordt aanbevolen.
- Welke factoren de beslissing beïnvloeden.
- Welke training oorspronkelijk gepland was.
- Wat het verschil is met het coachadvies.
- Welke alternatieven mogelijk zijn.
- Welke impact een wijziging heeft op de rest van de week.

### 9.4 Navigatie

Voorzie:

- Vorige week.
- Deze week.
- Volgende week.
- 7 dagen / 14 dagen.
- Aanbevolen week genereren.
- Planning herberekenen.
- What-if scenario.

De gebruiker moet toekomstige weken kunnen bekijken zonder dat de actuele planning gewijzigd wordt.

### 9.5 Dashboardintegratie

Voeg op het dashboard een compacte weekweergave toe.

Toon bijvoorbeeld:

- Aanbevolen trainingen deze week.
- Volgende belangrijke training.
- Eerstvolgende rustdag.
- Weekvolume.
- Een link naar het volledige weekoverzicht.

De bestaande Daily Advisor blijft zichtbaar en behoudt zijn huidige functionaliteit.

---

## 10. AI-integratie

De AI mag de planning begrijpelijker maken, maar mag geen eigen trainingsplan genereren dat afwijkt van de deterministische planner.

De AI krijgt:

- De volledige aanbevolen week.
- De onderliggende redenen.
- De belangrijkste beperkingen.
- Het bestaande trainingsplan.
- De verschillen tussen plan en aanbeveling.
- De confidence en onzekerheden.

De AI mag:

- De week samenvatten.
- Uitleggen waarom trainingen op bepaalde dagen staan.
- Uitleggen waarom een training werd aangepast.
- De impact van een what-if scenario toelichten.
- Vragen over de planning beantwoorden.

De AI mag niet:

- Trainingsintensiteit zelfstandig aanpassen.
- Afstanden of duur veranderen.
- Extra kwaliteitstrainingen toevoegen.
- Rustdagen verwijderen.
- Alternatieven verzinnen.
- De deterministische planning overschrijven.

Alle trainingsbeslissingen komen uit de Weekly Planner en de bestaande Daily Advisor.

---

## 11. API

Onderzoek de bestaande API-structuur en volg de huidige conventies.

Mogelijke endpoints:

### GET `/week`

Geeft de aanbevolen planning voor de huidige week.

### GET `/week?startDate=YYYY-MM-DD`

Geeft de planning vanaf een specifieke week.

### GET `/week?startDate=YYYY-MM-DD&days=14`

Geeft een planning voor 14 dagen.

### POST `/week/plan`

Genereert of herberekent een aanbevolen planning.

### POST `/week/what-if`

Evalueert een hypothetische wijziging zonder de bestaande planning te overschrijven.

### GET `/week/prompt`

Geeft de AI-uitlegprompt voor de geselecteerde week.

Gebruik bestaande DTO's en services waar mogelijk.

De endpoints zijn voorstellen: pas ze aan de bestaande architectuur en API-conventies aan.

---

## 12. Teststrategie

De feature is pas afgerond wanneer de planner niet alleen technisch werkt, maar ook realistische trainingsweken correct behandelt.

### 12.1 Unit tests

Test minstens:

1. Normale trainingsweek met voldoende historische gegevens.
2. Hoge trainingsbelasting.
3. Lage trainingsbelasting.
4. Slechte recovery.
5. Meerdere afwijkende recovery-componenten.
6. Onvoldoende load coverage.
7. Onbekende trainingsdagen.
8. Trainingsonderbreking van 7 dagen.
9. Trainingsonderbreking van 14 dagen of langer.
10. De eerste trainingen na een onderbreking.
11. Een wedstrijd binnen 7 dagen.
12. Een wedstrijd binnen 14 dagen.
13. Een wedstrijd in de volgende kalenderweek.
14. Wedstrijd gevolgd door herstel.
15. Pijnregistratie.
16. Lange duurloop gevolgd door kwaliteitstraining.
17. Kwaliteitstraining gevolgd door een lange duurloop.
18. Gemiste training.
19. Onverwachte extra training.
20. Gewijzigde beschikbaarheid.
21. What-if scenario.
22. Herberekening na nieuwe Garmin- of Strava-data.

### 12.2 Belangrijke invariants

De volgende regels moeten altijd gelden:

- Pijnbeperkingen worden gerespecteerd.
- Uitgevoerde trainingen worden nooit overschreven.
- Een ontbrekende meting wordt niet als normale recovery geïnterpreteerd.
- Onbekende load wordt niet als nul of rust geïnterpreteerd.
- Een wedstrijd wordt niet als een gewone kwaliteitstraining behandeld.
- Intensieve sessies worden niet onlogisch opeengestapeld.
- Een gemiste training wordt niet automatisch ingehaald.
- Een what-if scenario wijzigt de bestaande planning niet.
- AI kan de deterministische aanbevelingen niet wijzigen.
- De bestaande Daily Advisor blijft de enige dagelijkse beslissingslaag.

### 12.3 Historische validatie

Gebruik de bestaande Strava- en Garmin-historiek om verschillende historische weken opnieuw te evalueren.

Vergelijk:

- De oorspronkelijke geplande trainingen.
- De aanbevelingen van de Weekly Planner.
- De werkelijk uitgevoerde trainingen.
- De beschikbare recovery-data.
- De uiteindelijke trainingsbelasting.

Onderzoek specifiek of de planner realistische weken genereert en geen trainingsvolume of intensiteit introduceert die niet door de historische gegevens wordt ondersteund.

Historische validatie is een kwaliteitscontrole, geen bewijs dat een bepaalde planning fysiologisch optimaal is.

**Uitgevoerd (zie §0.6).** Twaalf weken op de echte database: afstand en trainingsdagen per week kloppen exact met SQL, onbekende weken blijven onbekend, en een bevestigde rustdag in het verleden wordt sindsdien als rust getoond. De weeksnapshots van de planner worden niet bewaard (bewuste afwijking, §0.5) en eerdere dagen worden niet achteraf ingevuld; sinds 18 december 2026 bewaart de app wel dagelijkse snapshots van het dagadvies (`GET /history`), zodat adviezen vanaf die dag te vergelijken zijn met gepland en gedaan. De invarianten van de verdeling zijn in de core-tests afgedekt.

### 12.4 Frontend tests

Controleer minimaal:

- Desktop.
- Mobiel.
- Huidige week.
- Toekomstige week.
- Wedstrijdweek.
- Week met pijnbeperking.
- Week na een trainingsonderbreking.
- Week met ontbrekende gegevens.
- What-if scenario.
- Herberekende planning.

---

## 13. Implementatiefases

Werk in afzonderlijke fases. Implementeer niet alles in één grote wijziging.

### Fase 1 — Architecture audit

- Inspecteer de bestaande DailyAdvisor.
- Inspecteer `DailyRecommendationService`.
- Inspecteer `CoachInput` en `DailyAdvice`.
- Inspecteer load-, recovery-, race- en weekplanmodellen.
- Bepaal welke bestaande logica rechtstreeks herbruikbaar is.
- Bepaal hoe toekomstige dagen veilig geëvalueerd kunnen worden.
- Identificeer afhankelijkheden op de actuele datum en actuele recovery.
- Maak een concreet implementatieplan.

**Deliverable:** architectuuranalyse met voorgestelde wijzigingen en risico's.

### Fase 2 — Weekly planning core

- Implementeer de Weekly Planner in `core`.
- Hergebruik de DailyAdvisor als dagelijkse beslissingslaag.
- Implementeer de weekoptimalisatie.
- Voeg afhankelijkheden tussen trainingsdagen toe.
- Ondersteun 7 en 14 dagen.
- Voeg confidence en onzekerheidsinformatie toe.
- Voeg unit tests toe.

**Deliverable:** deterministische weekplanning zonder frontend- of AI-afhankelijkheid.

### Fase 3 — Runner integration

- Implementeer `WeeklyPlanningService`.
- Integreer bestaande Garmin-, Strava-, load-, recovery- en racegegevens.
- Integreer bestaande trainingsplannen.
- Voeg API-endpoints en DTO's toe.
- Test de integratie met echte historische gegevens.

**Deliverable:** werkende API die een aanbevolen week kan genereren.

### Fase 4 — Frontend

- Bouw `/week`.
- Voeg weeknavigatie toe.
- Toon dagelijkse aanbevelingen.
- Toon weekstatistieken.
- Toon alternatieven en redenen.
- Voeg what-if functionaliteit toe.
- Integreer een compacte weekweergave op het dashboard.

**Deliverable:** volledig bruikbare Weekly Planner.

### Fase 5 — AI explanation

- Voeg AI-uitleg voor de volledige week toe.
- Behoud de deterministische planning als bron van waarheid.
- Test dat AI geen trainingsbeslissingen kan aanpassen.

**Deliverable:** begrijpelijke uitleg van de aanbevolen trainingsweek.

### Fase 6 — Historical validation

- Evalueer meerdere historische weken.
- Controleer de spreiding van intensieve trainingen.
- Controleer weekvolume en herstel.
- Controleer wedstrijden en tapering.
- Controleer onderbrekingen en hervatten.
- Documenteer eventuele tekortkomingen.

**Deliverable:** gevalideerde eerste versie en documentatie van bekende beperkingen.

---

## 14. Definition of Done

De feature is afgerond wanneer:

- [x] Een volledige aanbevolen trainingsweek gegenereerd kan worden. (`WeeklyPlanner`, `/week`, dashboardkaart; `WeeklyPlannerTest`.)
- [x] Een planning voor 14 dagen mogelijk is. (7/14-segment, `days=14`, `WeeklyPlannerTest` en `WeekControllerTest`.)
- [x] De bestaande DailyAdvisor-logica hergebruikt wordt. (`DailyAdvisor.recommend` per dag, vandaag letterlijk dezelfde `CoachInput`; `WeeklyPlanningServiceTest` vergelijkt vandaag met `/today`.)
- [x] De planner rekening houdt met de onderlinge afhankelijkheid van trainingen. (Simulatie van de voorgestelde sessies, `gapAfterHard/Long`, `qualityFits/longFits`; core-tests.)
- [x] De huidige trainingsbelasting en recovery correct worden meegenomen. (Zelfde `LoadSnapshot` en `basis()`; toekomstige dagen krijgen géén verzonnen herstel, de confidence en waarschuwing zeggen dat.)
- [x] Wedstrijden en tapering correct verwerkt worden. (Raceplan blijft in beide modi staan, wedstrijdweek uit de advisor, plannen tot `eind + 7`; core-tests.)
- [x] Trainingsonderbrekingen correct verwerkt worden. (`BreakState` in `core` voor dag en week; core- en runner-tests.)
- [x] Het bestaande trainingsplan vergeleken kan worden met het coachadvies. (Per dag "Plan", "Gedaan", `changed`/`changeNote`, `stats.plannedKm`; tests.)
- [x] De gebruiker toekomstige weken kan bekijken. (`/week` met vorige/volgende week en 7/14 dagen.)
- [x] De gebruiker what-if scenario's kan testen. (`POST /week/what-if`, pure overlay, antwoord van de daglaag zichtbaar; `WeekControllerTest`, `WeeklyPlannerTest`, `WeeklyPlanningServiceTest`.)
- [x] De resterende planning opnieuw berekend kan worden na nieuwe data. (Niets wordt opgeslagen: elke request rekent opnieuw uit de database.)
- [x] Uitgevoerde trainingen nooit worden overschreven. (De planner schrijft nooit; alleen het eigen plan en "kan niet" gaan via de bestaande planopslag.)
- [x] AI uitsluitend uitleg geeft. (`buildWeeklyPlanPrompt` met expliciete verboden en dezelfde guardrails.)
- [x] De API- en core-tests slagen. (`:core:test :runner:test`: destijds 1077 tests, 0 failures; bij de audit van 17 december 2026: 1309 tests, 0 failures.)
- [x] De frontend op desktop en mobiel gecontroleerd is. (Chrome, echte data, 1280 px en 390 px, plus 14 dagen, what-if, prompt en dashboard.)
- [x] Historische validatie is uitgevoerd. (Twaalf weken op de echte database; beperking en bevindingen in §0.6.)

---

## 15. Belangrijkste ontwerpbeslissing

**De Weekly Planner is geen tweede coach. Het is een planningslaag die de bestaande coach over meerdere dagen laat samenwerken.**

De Daily Advisor bepaalt wat op een dag verantwoord is. De Weekly Planner bepaalt hoe de trainingen over meerdere dagen het best verdeeld worden, rekening houdend met de gevolgen voor de rest van de week.

De planner moet daarbij conservatief omgaan met onzekerheid. Het doel is niet om zoveel mogelijk trainingen in een week te krijgen, maar om een realistische, samenhangende en aanpasbare trainingsweek te creëren.

**Eerste implementatiedoel:** een betrouwbare aanbevolen trainingsweek van 7 dagen, met herberekening wanneer nieuwe gegevens binnenkomen. Pas daarna uitbreiden naar 14 dagen en what-if scenario's.