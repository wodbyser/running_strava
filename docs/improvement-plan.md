# Verbeterpunten voor Running Coach

> **Source of truth for active improvements.** Bijgewerkt 18 december 2026. Alleen nog open, inhoudelijk zinvolle
> verbeteringen staan hier. De volledige afgeronde geschiedenis en het oorspronkelijke reviewmateriaal staan in
> [`archive/improvement-plan.md`](archive/improvement-plan.md); de read-only audit van 17 december 2026 staat in
> [`archive/improvement-plan2.md`](archive/improvement-plan2.md). Bewuste beperkingen staan onderaan.

## 1. Nog open

### 1.1 Family-wise correctie voor de EF-trends (Holm)

**Prioriteit: midden — Algoritme** (audit 17 december 2026 §2.5)

**Probleem.** `/performance` toont de EF-trend per hartslagzone (3 strata) voor twee vensters (`PerformanceWindows`:
kort en lang) plus de conditietrend-indicator (`trendDays`). `PerformanceService.report` roept `EfIndex.trend` daarvoor
per stratum en venster aan. Elke `EfIndex.trend` toetst zelfstandig met `EfVerdict`/`EvidenceStats` op 5 % en past geen
correctie voor meerdere testen toe. `Patterns.correct()` (Holm over de zes patronen) en `LoadResponsePage` (Holm over
de familie) doen dat wel. Met één toetsbare trend is de huidige blootstelling klein, maar met meer data/strata stijgt
de kans op een toevallig "sterk bewijs".

**Wat er moet gebeuren.**

- Alle EF-trendtoetsen die samen als één familie op de prestatiespagina worden getoond (de zichtbare stratum ×
  venster-trends en de conditietrend-indicator) samen Holm corrigeren, via de bestaande bewijsklasse en
  `EvidenceStats.holm`; geen eigen drempels of p-waarde-logica per pagina.
- De gecorrigeerde p-waarde bepaalt de uiteindelijke klasse: een "sterk bewijs" dat de Holm-correctie niet doorstaat,
  zakt naar "indicatie" (of "klein verschil onder de drempel"/"geen verschil" volgens de bestaande
  `Conclusions`-regels); richting, puntschatting en marge blijven staan.
- De correctie expliciet in de tekst/uitleg tonen (zoals bij `/patterns` en `/load/response`) en de gebruikte familie
  benoemen.
- De bestaande `EfVerdict`, drempels, toetsen en `TerrainComparison.select` niet wijzigen; alleen de classificatie na
  de toetsen.
- Tests: een familie met meerdere toetsen waarin een ruwe p < 0,05 na Holm niet sterk blijft, een enkele toets die
  ongewijzigd blijft, en een bestaande situatie met één toetsbare trend die hetzelfde oordeel houdt.
- Controleren op echte data dat alleen de bedoelde oordelen veranderen en de pagina's in licht/donker op 1280 en
  375 px nog kloppen.

**Waar:** `core/.../strava/analysis/performance/EfIndex.kt`, `core/.../evidence/Evidence.kt` (hergebruik
`EvidenceStats.holm`/`Conclusions`), `runner/.../analysis/PerformanceService.kt`, `PerformanceText.kt` en
`performance.html` (teksten over de correctie).

## 2. Bewuste beperkingen (geen actief werk)

Deze punten zijn afgerond, bewust niet gebouwd of door data geblokkeerd. Houd ze zo: toon "onbekend/niet beschikbaar"
in plaats van te suggereren dat ze zijn meegenomen.

- **GAP-EF en terreinbewuste wedstrijdpacing:** gebouwd achter de standaard-uit schakelaar "Terreinbewuste prestaties
  en wedstrijdpacing"; aanzetten vraagt een expliciete bevestiging dat GAP-EF niet gevalideerd is. Validatie wacht op
  een onafhankelijke hoogtebron of parcoursprofiel; de huidige historiek levert geen geschikte wedstrijd en geen
  wedstrijd-HIGH-profiel op.
- **Temperatuur/weer:** geen temperatuurstroom in de Strava-data; temperatuur blijft expliciet onbekend.
- **Toekomstige wedstrijdpacing met parcoursprofiel / GPX:** geen invoer van een parcoursprofiel; de vlakke planning
  met expliciete melding blijft.
- **Kritische snelheid:** de walk-forward-poort werkt correct maar haalt op de huidige historiek 3,20 % tegen een grens
  van 3,0 %; pas bruikbaar met meer gevarieerde maximale inspanningen. De drempel niet versoepelen.
- **Lange wedstrijdextrapolatie (marathon uit halve-marathonankers):** bestaande waarschuwing en brede band behouden;
  alleen monitoren wanneer nieuwe wedstrijden binnenkomen.
- **Verplaatsen van een geplande sessie en weeksnapshots/replay:** bewust niet gebouwd; plannen aanpassen kan via
  `/plan`, en dagelijkse adviessnapshots staan in `/history`.
- **Terreinclassificatie:** afgerond (ROAD/TRAIL/MIXED/UNKNOWN + technische moeilijkheid, handmatige override,
  OSM-controle achter de poort, cohortregels). Geen vervolgwerk.
- **Multi-user launch:** aparte pre-launchchecklist in [`multi-user-status.md`](multi-user-status.md); de vlag staat
  uit en er is geen actief verbeterwerk.
