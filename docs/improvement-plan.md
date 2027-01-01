# Verbeterpunten voor Running Coach

> **Source of truth for active improvements.** Bijgewerkt 27 december 2026. Alleen nog open, inhoudelijk zinvolle
> verbeteringen staan hier. De volledige afgeronde geschiedenis en het oorspronkelijke reviewmateriaal staan in
> [`archive/improvement-plan.md`](archive/improvement-plan.md); de read-only audit van 17 december 2026 staat in
> [`archive/improvement-plan2.md`](archive/improvement-plan2.md), de audit van 23 december 2026 (AUD-01 tot AUD-04,
> afgerond op 23 december 2026) in
> [`archive/improvement-audit-2026-12-23.md`](archive/improvement-audit-2026-12-23.md), de audit van 24 december 2026
> (AUD-05 tot AUD-11, afgerond op 25 december 2026) in
> [`archive/improvement-audit-2026-12-24.md`](archive/improvement-audit-2026-12-24.md) en de audit van 26 december 2026
> (AUD-12 tot AUD-15, afgerond op 26 december 2026) in
> [`archive/improvement-audit-2026-12-26.md`](archive/improvement-audit-2026-12-26.md) en de audit van 27 december 2026
> (AUD-16 tot AUD-18, afgerond op 27 december 2026) in
> [`archive/improvement-audit-2026-12-27.md`](archive/improvement-audit-2026-12-27.md). Bewuste beperkingen staan
> onderaan.

## 1. Nog open

Geen open actieve verbeterpunten. De afgeronde audits en implementaties staan in
[`archive/`](archive/README.md). Bewuste beperkingen staan hieronder.

## 2. Bewuste beperkingen (geen actief werk)

Deze punten zijn afgerond, bewust niet gebouwd of door data geblokkeerd. Houd ze zo: toon "onbekend/niet beschikbaar"
in plaats van te suggereren dat ze zijn meegenomen.

- **GAP-EF en terreinbewuste wedstrijdpacing:** gebouwd achter de standaard-uit schakelaar "Terreinbewuste prestaties
  en wedstrijdpacing"; aanzetten vraagt een expliciete bevestiging dat GAP-EF niet gevalideerd is. Validatie wacht op
  een onafhankelijke hoogtebron of parcoursprofiel; de huidige historiek levert geen geschikte wedstrijd en geen
  wedstrijd-HIGH-profiel op.
- **Temperatuur/weer:** de Strava-temperatuurstroom is leeg; temperatuur, luchtvochtigheid en wind komen per training uit een extern weermodel (Open-Meteo) als uurwaarde op het startpunt en starttijdstip, niet van een sensor en niet per plek langs de route. Het windeffect op het tempo is een expliciete app-schatting (klasse D, niet gevalideerd); zijwind en windstoten worden niet omgerekend en de app toont een betrouwbaarheidsniveau (redelijk/beperkt/laag) met de beperkingen, ook per intervalrep.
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
