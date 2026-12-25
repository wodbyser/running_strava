# Verbeterpunten voor Running Coach

> **Source of truth for active improvements.** Bijgewerkt 25 december 2026. Alleen nog open, inhoudelijk zinvolle
> verbeteringen staan hier. De volledige afgeronde geschiedenis en het oorspronkelijke reviewmateriaal staan in
> [`archive/improvement-plan.md`](archive/improvement-plan.md); de read-only audit van 17 december 2026 staat in
> [`archive/improvement-plan2.md`](archive/improvement-plan2.md), de audit van 23 december 2026 (AUD-01 tot AUD-04,
> afgerond op 23 december 2026) in
> [`archive/improvement-audit-2026-12-23.md`](archive/improvement-audit-2026-12-23.md) en de audit van 24 december 2026
> (AUD-05 tot AUD-11, afgerond op 25 december 2026) in
> [`archive/improvement-audit-2026-12-24.md`](archive/improvement-audit-2026-12-24.md). Bewuste beperkingen staan
> onderaan.

## 1. Nog open

Geen open actieve verbeterpunten. De laatste audit (24 december 2026, AUD-05 tot AUD-11) is op 25 december 2026
afgerond: terreinbevestiging alleen met aangezette, goedgekeurde hellingscorrectie en HIGH-hoogtedata; de AI-guardrail
kent de pijndagboek-inhoud; de week- en dashboardtotalen gebruiken de reps-afstand; racedoelen weigeren
buiten-bereik-seconden en te grote getallen; Strava-sync/fetch is per tenant geserialiseerd; de race-uitleg noemt de
recency-wegingsfactor een tijdconstante; en `/history` plus de trainingsprompt tonen de juiste zonelabels en
herkomst. De EF-trends op `/performance` zijn op 19 december 2026 gecorrigeerd (family-wise Holm-correctie, audit
17 december 2026 §2.5): `EfIndex.correct` via `EvidenceStats.holm`, en de pagina benoemt de familie en de correctie.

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
