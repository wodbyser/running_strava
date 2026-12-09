# Feature: Weekly Planner & Training Forecast

**Status:** Proposed  
**Priority:** High  
**Scope:** Core + Runner + Frontend  
**Depends on:** Daily Advisor v2 (`improvement-plan.md` §2.1.1)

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

- [ ] Een volledige aanbevolen trainingsweek gegenereerd kan worden.
- [ ] Een planning voor 14 dagen mogelijk is.
- [ ] De bestaande DailyAdvisor-logica hergebruikt wordt.
- [ ] De planner rekening houdt met de onderlinge afhankelijkheid van trainingen.
- [ ] De huidige trainingsbelasting en recovery correct worden meegenomen.
- [ ] Wedstrijden en tapering correct verwerkt worden.
- [ ] Trainingsonderbrekingen correct verwerkt worden.
- [ ] Het bestaande trainingsplan vergeleken kan worden met het coachadvies.
- [ ] De gebruiker toekomstige weken kan bekijken.
- [ ] De gebruiker what-if scenario's kan testen.
- [ ] De resterende planning opnieuw berekend kan worden na nieuwe data.
- [ ] Uitgevoerde trainingen nooit worden overschreven.
- [ ] AI uitsluitend uitleg geeft.
- [ ] De API- en core-tests slagen.
- [ ] De frontend op desktop en mobiel gecontroleerd is.
- [ ] Historische validatie is uitgevoerd.

---

## 15. Belangrijkste ontwerpbeslissing

**De Weekly Planner is geen tweede coach. Het is een planningslaag die de bestaande coach over meerdere dagen laat samenwerken.**

De Daily Advisor bepaalt wat op een dag verantwoord is. De Weekly Planner bepaalt hoe de trainingen over meerdere dagen het best verdeeld worden, rekening houdend met de gevolgen voor de rest van de week.

De planner moet daarbij conservatief omgaan met onzekerheid. Het doel is niet om zoveel mogelijk trainingen in een week te krijgen, maar om een realistische, samenhangende en aanpasbare trainingsweek te creëren.

**Eerste implementatiedoel:** een betrouwbare aanbevolen trainingsweek van 7 dagen, met herberekening wanneer nieuwe gegevens binnenkomen. Pas daarna uitbreiden naar 14 dagen en what-if scenario's.