# Verbeterpunten voor Running Coach

> **Source of truth for active improvements.** Bijgewerkt 19 december 2026. Alleen nog open, inhoudelijk zinvolle
> verbeteringen staan hier. De volledige afgeronde geschiedenis en het oorspronkelijke reviewmateriaal staan in
> [`archive/improvement-plan.md`](archive/improvement-plan.md); de read-only audit van 17 december 2026 staat in
> [`archive/improvement-plan2.md`](archive/improvement-plan2.md). Bewuste beperkingen staan onderaan.

## 1. Nog open

Geen open actieve verbeterpunten. De laatste, de family-wise Holm-correctie voor de EF-trends op `/performance`
(audit 17 december 2026 §2.5), is op 19 december 2026 afgerond: de zichtbare EF-trends en de EF-indicator van de
conditietrend worden samen gecorrigeerd (`EfIndex.correct` via `EvidenceStats.holm`), een klasse die de correctie niet
doorstaat zakt volgens `Conclusions.afterHolm`, en de pagina benoemt de familie en de correctie.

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
