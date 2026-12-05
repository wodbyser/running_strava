# Verbeterpunten — kort, met prioriteit

> **Archived 2026-12-05.** Historical background, not the active list. Current improvements: [`docs/improvement-plan.md`](../improvement-plan.md).

> **Status: background reference, not the active list.** The active improvements and the source of truth are in [`improvement-plan.md`](../improvement-plan.md). Read this file only for context on a specific item in that plan. Do not read it for an overview of open work.

Review: 30 november 2026. Over hoe de app rekent, welke conclusies ze trekt en hoe de frontend dat toont.
Security, deployment en multi-user zijn buiten scope.

Dit is de **korte versie**. De technische versie met bestanden, regelnummers en formules staat in
[`improvement-proposals.md`](improvement-proposals.md). Als de twee verschillen, is die laatste de juiste
voor de code.

## Oordeel in één alinea

De app is goed gebouwd en de formules kloppen. Wat misgaat is **statistiek**, niet rekenen: sommige drempels
slaan aan op normale dagen, kleine steekproeven krijgen een stellig oordeel, ontbrekende data wordt als rust
gelezen, en hetzelfde begrip wordt op twee pagina's anders berekend. In de UI ontbreekt één ding: het Dashboard
geeft geen antwoord op "wat doe ik vandaag?". Er is **geen kritiek punt** gevonden: nergens geeft de app in
normaal gebruik een verkeerd getal of verkeerd advies.

## Prioriteiten

| Niveau | Betekenis |
|---|---|
| **Kritiek** | Verkeerd getal of verkeerd advies in normaal gebruik. **Niets gevonden.** |
| **Hoog** | Een conclusie die je vaak ziet is te stellig of soms fout, of een eigen UI-regel is gebroken. Snel doen. |
| **Midden** | Systematisch scheef in bepaalde situaties, of duidelijke wrijving in het gebruik. Inplannen. |
| **Laag** | Afwerking, consistentie, codekwaliteit. Meenemen als je toch in dat bestand zit. |

---

## 1. Rekenwerk: prestaties en trainingen

| Prioriteit | Punt | Wat je merkt |
|---|---|---|
| **Hoog** | Je max-HR is bij minder dan 20 runs gewoon de hoogste gemeten waarde. | Eén uitschieter van je band verschuift je zones, je belasting én je wedstrijdvoorspelling. En je kan het nergens zien of bijsturen. |
| **Hoog** | Het efficiëntie-oordeel gebruikt de ruwe EF, terwijl de hoogte-gecorrigeerde EF al berekend wordt. | Een periode met veel heuvels lijkt op een daling van je conditie. |
| **Hoog** | "Verbeterd / verslechterd" wordt gezegd bij 5 trainingen met een te losse test. | Ongeveer één op de negen oordelen is toeval. Bij weinig data hoort "indicatie" te staan, niet "verbeterd". |
| **Hoog** | "Gelijkmatig gelopen" heeft twee definities. | Dezelfde run kan op Prestaties "stabiel" zijn en op de beoordelingspagina "let op". |
| **Hoog** | Intervalconsistentie vergelijkt de snelste met de traagste rep. | 8 reps worden strenger beoordeeld dan 3 even constante reps. |
| Midden | De duurzaamheidsbasislijn wordt gemeten in minuut 10–20. | Je hartslag is dan nog aan het zakken, dus de "drift" is deels opwarmgedrag. |
| Midden | De vergelijkingspagina laat heuvels en warmte toe, Prestaties niet. | Twee pagina's, twee waarheden over dezelfde periode. |
| Laag | Een training met gemiddelde snelheid 0 geeft een oneindig tempo. | Zeldzaam, maar het staat er als een getal. |

## 2. Belasting

| Prioriteit | Punt | Wat je merkt |
|---|---|---|
| **Hoog** | Het 28-daagse gemiddelde deelt door 28, ook als er maar 20 dagen data zijn. | Na een sync-gat lijkt je week plots veel zwaarder: "28 % boven je gemiddelde" is dan vooral een datagat. |
| **Hoog** | Een dag zonder training wordt als rustdag geteld, ook als je horloge niet gedragen is. | Een vergeten horloge wordt een "rustweek" of een "onderbreking", en je fitheid zakt in het model. |
| **Hoog** | "Duidelijkste bevindingen" zijn de top 3 uit ongeveer 60 toetsen. | Bij 60 toetsen zijn er ongeveer 3 "duidelijke" verbanden puur door toeval. Dat is precies het aantal dat bovenaan staat. |
| **Hoog** | "Terug binnen je norm na N ochtenden" wordt besloten omdat er geen bewijs is. | Bij 8–10 ochtenden betekent dat meestal "te weinig data", niet "hersteld". |
| **Hoog** | Het blokeffect bevat de startwaarde in het resultaat. | Variabelen die met je huidige EF samenhangen lijken automatisch met de verandering samen te hangen. |
| Midden | De korte (7 dagen) en lange (28 dagen) window overlappen. | De verhouding tussen beide is daardoor minder scherp dan ze lijkt. |
| Midden | De eigen band is ±1 SD, en "laag" telt ook als signaal. | Ongeveer één op de drie weken wordt gemarkeerd. Een waarschuwing die zo vaak afgaat, lees je niet meer. |
| Midden | De TRIMP-coëfficiënt (1.92) is voor iedereen hetzelfde. | Je belasting is een schatting met een vaste factor, niet met jouw hartslaggedrag. |
| Midden | Een lange rustige duurloop kan via een percentiel als "hard" gelden. | Een rustige 25 km duwt je "zware trainingen" omhoog. |
| Laag | "Verband, geen oorzaak" staat niet bij elke claim. | Soms leest "gevolgd door" als een oorzaak. |

## 3. Herstel

| Prioriteit | Punt | Wat je merkt |
|---|---|---|
| **Hoog** | "Afwijkend" slaat aan bij 1 SD over 4 metingen. | Ongeveer één op de drie normale ochtenden kleurt afwijkend. Dan kijk je er niet meer naar. |
| **Hoog** | Bij slaap en Body Battery telt "hoger dan normaal" ook als afwijking. | Een goede lange nacht geeft een waarschuwing. |
| **Hoog** | HRV wordt op Herstel tegen Garmins bereik gelegd en op Belasting tegen je eigen norm. | Dezelfde ochtend is "binnen" op de ene pagina en "afwijkend" op de andere. |
| Midden | Een mediaan van 7 dagen wordt vergeleken met de spreiding van één dag. | Kleine afwijkingen lijken groter dan ze zijn. |
| Midden | De tijdzone staat vast op Europa/Brussel. | Reizen of zomertijd kan een meting op de verkeerde dag zetten. |
| Laag | HRV wordt niet log-getransformeerd. | De lage staart is overgevoelig; een enkele slechte nacht weegt te zwaar. |

## 4. Wedstrijd

| Prioriteit | Punt | Wat je merkt |
|---|---|---|
| **Hoog** | De exponent van Riegel staat vast op 1.06. | Van 20:00 op 5 km geeft dat 3:11 op de marathon; met 1.12 wordt het 3:38. Dat verschil is groter dan je hele trainingsblok. |
| **Hoog** | Een anchor van 170 dagen oud weegt even zwaar als die van vorige week. | Na een blessure of een slechte periode voorspelt de app nog steeds je oude niveau. |
| **Hoog** | Dezelfde wedstrijd telt twee keer mee (als wedstrijd én als beste stuk). | Dat dubbeltelt in je voorspelling, en het mixt bewegingstijd met verstreken tijd. |
| **Hoog** | De marathon wordt voorspeld met 2 anchors. | Twee punten zijn geen trend; de voorspelling oogt zekerder dan ze is. |
| **Hoog** | De foutmarge wordt over alle afstanden samen berekend. | Met 5 wedstrijden is dat gewoon het minimum en maximum, en dat leest als een betrouwbaarheidsinterval. |
| Midden | Het tempo-plan negeert hoogte en warmte. | Een heuvelachtig doel krijgt een vlak plan. |
| Midden | "Je voorspelling moet nog X % sneller worden." | "Moet" klinkt als een opdracht; het is een verschil. |
| Laag | "Tweede helft trager" telt elk verschil boven 0 %, terwijl de tekst 0,5 % gebruikt. | Dezelfde run kan op twee plekken anders beschreven worden. |

## 5. Frontend UI / UX

| Prioriteit | Punt | Wat je merkt |
|---|---|---|
| **Hoog** | Het Dashboard begint met totalen, niet met een conclusie. | De vraag waarvoor je de app opent ("wat doe ik vandaag?") staat verspreid over vier andere pagina's. |
| **Hoog** | Maandlabels tonen `okt 26`. | Dat leest als 26 oktober in plaats van oktober 2026. |
| **Hoog** | De topbalk heeft 6 items, je eigen regel zegt 4. | Instellingen en Gebruikers horen in een accountmenu. |
| **Hoog** | Dezelfde inhoud staat op twee pagina's (wekelijks volume, EF, records, vermoeidheid, 3 vergelijk-pagina's, 3 AI-pagina's). | Je weet niet welke pagina "de echte" is, en een wijziging moet twee keer. |
| **Hoog** | Uitleg van badges zit alleen in een `title=`-tooltip. | Op een telefoon is die onzichtbaar, net voor het concept "gemeten / berekend / app-schatting". |
| **Hoog** | Chart.js komt van een CDN zonder vangnet. | Is het CDN even weg, dan zijn de grafieken leeg of valt de pagina om. |
| Midden | Jargon en Engels in de teksten: "GPS-stream", "lap-data", "Suffer Score", "YTD". | Je moet nadenken over woorden die niets toevoegen. |
| Midden | Vier woorden voor hetzelfde: trainingen, runs, activiteiten, sessies. | Het voelt als vier verschillende dingen. |
| Midden | Zeven badge-varianten in plaats van de drie officiële. | De nuance tussen "schatting" en "indicatie" gaat verloren. |
| Midden | Kleur is soms de enige betekenis (legenda's). | Onleesbaar bij kleurenblindheid, en in zwart-wit print. |
| Midden | Ontbrekende waarden worden als kleine balk getekend. | Een datagat leest als een lage waarde. |
| Midden | Belasting heeft 10 grafieken en 9 kaarten. | Op een telefoon is dat ettelijke schermen scrollen, en de pagina is traag. |
| Midden | Geen laadindicator op de trage pagina's. | Je weet niet of er iets gebeurt of dat het vastloopt. |
| Laag | De foutpagina zegt "check the logs". | Dat is voor jou, niet voor de gebruiker. |
| Laag | De backfill-pagina herlaadt elke 10 seconden volledig. | Flikkert, en verliest je scrollpositie. |

---

## Als je maar drie dingen doet

1. **Een conclusie bovenaan het Dashboard** (de "vandaag"-kaart die al bestaat, compact). Goedkoop, en het is de
   enige plek waar je eigen UI-regel "conclusie eerst" niet gevolgd wordt.
2. **Max-HR zichtbaar en instelbaar maken.** Eén getal stuurt zones, belasting en voorspelling. Hoogste effect
   per regel code in het hele project.
3. **Eén regel voor HRV en één regel voor "gelijkmatig".** Dan zeggen twee pagina's nooit meer iets anders over
   hetzelfde feit.

## Wat zeker zo moet blijven

- Walk-forward validatie: een model komt pas op het scherm als het een naïeve voorspelling verslaat.
- Het bevroren wedstrijdlog als eerlijke maatstaf, in plaats van achteraf herrekenen.
- De eerlijke taal: "app-schatting", "verband, geen oorzaak", geen samengestelde score, geen blessurezones.
- De robuuste baselines (mediaan/MAD) en de voorzichtige omgang met ontbrekende dagen.
- Het ontwerp: tokens, dark mode, één periodfilter, 44 px tikdoelen, lege toestand met één knop.

## Volgorde van werken

1. **Snel (elk onder een uur):** maandlabel, max-HR bij minder dan 20 runs, deler van het 28-daagse gemiddelde,
   ratio-controle bij de wedstrijd-cap, "hoger dan normaal" niet meer als waarschuwing.
2. **Eén waarheid:** één HRV-regel, één definitie van gelijkmatig, één set vergelijkbare trainingen, EF met
   hoogtecorrectie.
3. **Kalibratie:** drempels van herstel en van de eigen band, en de losse significantietest vervangen.
4. **Te stellige conclusies:** meervoudige toetsing, "terug binnen norm", blokeffect, de foutmarge van de
   voorspelling.
5. **Onbekend vs. rust** (raakt belasting, effecten en het model tegelijk).
6. **Wedstrijdmodel:** weging naar leeftijd, dubbele anchors weg, persoonlijke exponent, foutmarge per afstand.
7. **UI:** Dashboard-hero, dan de navigatie, dan de terminologie.

## Regel vooraf

Volgens `ui-guidelines.md` §8: bij elke wijziging die een oordeel of classificatie verandert, eerst op echte
data tonen wélke trainingen of dagen van oordeel veranderen. Daarna pas aanzetten.




1. Mijn belangrijkste functionele verbeteringen
   1.1. Maak ontbrekende data expliciet: rust is niet hetzelfde als onbekend
   Zeer hoge prioriteit
   Algoritme


Dit vind ik misschien wel de belangrijkste verbetering van de volledige applicatie.

Momenteel kan een dag zonder geregistreerde training als rustdag worden beschouwd. Maar er zijn verschillende mogelijkheden:
- Je hebt bewust gerust.
- Je hebt een training gedaan, maar die is niet gesynchroniseerd.
- Je hebt je Garmin niet gedragen.
- De Garmin-data is onvolledig.
- Je hebt een andere sport gedaan.
  Dat zijn statistisch totaal verschillende situaties.

Mijn voorstel: introduceer een expliciete dagstatus.
Status	Betekenis	Effect op berekeningen
REST	Bekende rustdag	Trainingsbelasting = 0
TRAINING	Training geregistreerd	Werkelijke belasting
UNKNOWN	Onvoldoende gegevens	Niet meetellen als nul
OTHER_ACTIVITY	Andere activiteit	Afzonderlijk behandelen
Dit moet doorwerken in:
- Acute en chronische belasting.
- Fitness- en vermoeidheidsmodellen.
- Deloaddetectie.
- Trainingsonderbrekingen.
- Reactie op trainingen.
- Voorspellingen van detraining.
  Ik zou bovendien een datadekking tonen, bijvoorbeeld:
  Datakwaliteit — afgelopen 28 dagen
  24/28
  86% dekking
  24 bekende dagen

4 onbekend
Belastingsanalyse gebaseerd op 24 bekende dagen. Vier dagen zijn niet geïnterpreteerd als rust.
Dit voorkomt dat je app conclusies trekt op basis van informatie die ze eigenlijk niet heeft.

Bron: technische review §2.1 en §2.2. Geplakte tekst (2)(1).txt

1.2. Maak alle statistische definities centraal
Zeer hoge prioriteit
Architectuur + algoritme


Een probleem dat ik in de review meerdere keren terugzie: dezelfde eigenschap wordt op verschillende pagina's anders berekend.

Voorbeelden:
- HRV wordt op Herstel anders beoordeeld dan op Belasting.
- Een gelijkmatige training heeft twee verschillende definities.
- Vergelijkbare trainingen worden niet op alle pagina's op dezelfde manier geselecteerd.
- De ene pagina gebruikt een historische maximale hartslag, de andere de huidige.
  Dit is een probleem dat je niet oplost door de teksten of frontend aan te passen.

Mijn voorstel: één centrale definitie per concept.

Bijvoorbeeld:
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
De concrete implementatie mag uiteraard anders zijn, maar het principe is belangrijk: pagina's mogen niet zelf opnieuw bepalen wat bijvoorbeeld een afwijkende HRV of gelijkmatige training is.

Ik zou dit ook toepassen op:
- Max HR.
- Trainingsbelasting.
- EF en GAP-EF.
- Herstelclassificaties.
- Wedstrijdankers.
  Het resultaat: één berekening, één betekenis en overal dezelfde conclusie.

Bron: Geplakte tekst (2)(1).txt
Geplakte tekst (2)(1).txt

1.3. Voeg betrouwbaarheid en onzekerheid toe aan conclusies
Zeer hoge prioriteit
Algoritme


Ik vind dit een van de interessantste verbeteringen die je kunt maken.

Je app geeft momenteel op bepaalde plaatsen een conclusie zoals:
- Verbeterd.
- Verslechterd.
- Afwijkend.
- Duidelijk verband.
- Terug binnen je norm.
  Maar die conclusies kunnen gebaseerd zijn op heel weinig observaties.

Een voorbeeld:

Je hebt drie intervaltrainingen in periode A en drie in periode B. De gemiddelde intervalprestatie stijgt met 2%.

Is je conditie verbeterd? Misschien. Maar drie trainingen zijn onvoldoende om dat met zekerheid te stellen.

Ik zou een uniform classificatiesysteem introduceren:
Sterk bewijs
Verbetering aangetoond

Voldoende observaties en een robuust statistisch verschil.
Indicatie
Mogelijke verbetering

Positieve trend, maar nog onvoldoende bewijs.
Onvoldoende data
Geen betrouwbare conclusie

Te weinig metingen of onvoldoende datakwaliteit.
Geen verschil
Geen betekenisvolle verandering aangetoond

De beschikbare data ondersteunt geen duidelijke verandering.
Belangrijk: geen statistisch significant verschil betekent niet automatisch dat er geen verschil bestaat.

Ik zou hiervoor:
- Welch t-test met correcte vrijheidsgraden gebruiken waar de aannames passen.
- Minimale steekproefgroottes hanteren.
- Effectgroottes tonen.
- Multiple-testing-correctie toepassen bij grote groepen analyses.
- Equivalence testing gebruiken wanneer je daadwerkelijk wilt besluiten dat iets terug binnen de norm is.
  Vooral dat laatste vind ik belangrijk. Je mag niet besluiten dat iemand hersteld is enkel omdat je geen afwijking meer kunt aantonen.

Bron: Geplakte tekst (2)(1).txt
Geplakte tekst (2)(1).txt

1.4. Verbeter het wedstrijdvoorspellingsmodel
Hoge prioriteit
Algoritme


Hier zou ik behoorlijk wat werk in investeren.

Je wedstrijdvoorspelling is een van de meest waardevolle onderdelen van een Running Coach. Maar de huidige aanpak heeft een aantal beperkingen.

Ik zou vier zaken veranderen:

1. Recency weighting

Een wedstrijd van vorige week moet meer gewicht krijgen dan een wedstrijd van zes maanden geleden.

Bijvoorbeeld:
\[
w = e^{-age/42}
\]
Hierbij is age het aantal dagen sinds de wedstrijd.

2. Dubbele wedstrijdankers verwijderen

Een wedstrijd mag niet zowel als wedstrijdresultaat als beste segment van dezelfde training meetellen.

3. Persoonlijke Riegel-exponent

Momenteel gebruik je een vaste exponent van 1.06.

Maar iemand die relatief sterk is op korte afstanden heeft een ander uithoudingsprofiel dan iemand die vooral sterk is op lange afstanden.

Ik zou bij voldoende wedstrijdresultaten een persoonlijke exponent fitten. Bij onvoldoende data blijft de standaardrange van 1.06–1.12 behouden.

4. Betere onzekerheidsmarges

Een voorspelling voor 5 km en een voorspelling voor een marathon mogen niet dezelfde foutmarge gebruiken.

Toon bovendien hoeveel bruikbare wedstrijdankers de voorspelling ondersteunen.
Voorbeeld van een verbeterde wedstrijdvoorspelling

Illustratieve waarden, geen berekening uit jouw wedstrijddata.
Geschatte 5 km
19:15
Voorspellingsrange
18:55–19:40
Onderliggende ankers

5
Recentste wedstrijd

12 dagen geleden
Model

Persoonlijk gekalibreerd
Ik zou dit wel pas implementeren wanneer je het via je bestaande walk-forward-validatie kunt aantonen dat het model daadwerkelijk beter voorspelt. Een complexer model is niet automatisch een beter model.

Bron: Geplakte tekst (2)(1).txt
Geplakte tekst (2)(1).txt

1.5. Maak trainingsbelasting persoonlijker
Middel-hoge prioriteit
Algoritme


Je huidige belastingmodel is een nuttige basis, maar ik zou het verder ontwikkelen.

Mijn voorstellen:
- Gebruik een betrouwbaardere max-HR-schatting in plaats van één uitschieter.
- Maak de TRIMP-parameter instelbaar of persoonlijk gekalibreerd.
- Maak onderscheid tussen intervalbelasting en rustige duurbelasting.
- Behandel lange rustige duurlopen niet automatisch als zware trainingen.
- Gebruik een niet-overlappende baseline of EWMA voor de acute versus chronische belasting.
- Maak expliciet dat trainingsbelasting geen rechtstreekse blessurevoorspelling is.
  Een interessante toevoeging zou zijn om trainingsbelasting op te splitsen in:
  Component	Wat meet het?
  Cardiovasculair	Hartslaggebaseerde belasting
  Mechanisch	Afstand, tempo, hoogtemeters en looptijd als benaderingen
  Intensiteit	Tijd in verschillende inspanningszones
  Duur	Totale trainingsduur
  Zo kan de app bijvoorbeeld begrijpen dat twee trainingen met dezelfde TRIMP toch een heel andere belasting kunnen vertegenwoordigen.

Let wel: mechanische belasting kun je niet rechtstreeks uit GPS en hartslag meten. Noem dit dus een schatting.

Bron: Geplakte tekst (2)(1).txt

2. Functionaliteiten die ik daadwerkelijk zou toevoegen
   Dit zijn niet alleen reparaties aan bestaande berekeningen. Dit zijn nieuwe mogelijkheden die de app nuttiger maken.
   2.1. Een intelligente dagelijkse trainingsaanbeveling
   Mijn favoriete nieuwe functionaliteit
   Ik zou dit de centrale functionaliteit van de volledige app maken.

Momenteel heb je verschillende pagina's die afzonderlijk informatie tonen over:
- Belasting.
- Herstel.
- Wedstrijdvoorspelling.
- Volgende training.
- Trainingshistoriek.
  Maar uiteindelijk wil je weten:

Wat moet ik vandaag doen, en waarom?

Ik zou een nieuwe DailyRecommendationService maken die informatie uit deze onderdelen combineert.
Vandaag — woensdag
Training mogelijk
45 min rustig lopen
5:40–6:10/km
Illustratief trainingsadvies
Waarom deze aanbeveling?
- Je recente trainingsbelasting ligt binnen je gebruikelijke bereik.
- Je herstelmetingen geven geen sterke negatieve signalen.
- Je hebt voldoende tijd sinds je laatste intensieve training.
  Alternatief

Bij vermoeidheid: 30 minuten zeer rustig of rust nemen.
De aanbeveling moet rekening houden met:
1. Je trainingsdoel en geplande wedstrijd.
2. Je recente trainingsbelasting.
3. Je herstelmetingen.
4. Je laatste intensieve training.
5. Je trainingsfrequentie en geplande weekstructuur.
6. Eventuele recente trainingsonderbrekingen.
   Ik zou ook een onderscheid maken tussen:
- Geplande training.
- Aanbevolen training.
- Uitgevoerde training.
  Die drie hoeven niet altijd overeen te komen.

Een belangrijk detail: ik zou geen AI-model de trainingsintensiteit laten verzinnen. Laat een deterministische trainingslogica de aanbeveling bepalen. AI kan vervolgens uitleggen waarom die aanbeveling gemaakt wordt.
2.2. Automatische detectie van trainingspatronen
Je hebt al behoorlijk wat historische data. Daar zou ik meer mee doen.

Ik zou automatisch patronen detecteren zoals:
- Je loopt sneller bij dezelfde hartslag.
- Je hartslag ligt hoger bij dezelfde snelheid.
- Je herstelt sneller na intervaltrainingen.
- Je duurloopprestaties verbeteren.
- Je trainingsvolume stijgt zonder overeenkomstige verbetering.
- Je presteert beter na bepaalde rustperiodes.
  Maar ik zou vooral de vergelijkbaarheid bewaken.

Bijvoorbeeld:
Persoonlijke ontwikkeling
+4,2%
Verbetering in loopefficiëntie

Illustratief voorbeeld
Illustratieve ontwikkeling van GAP-gecorrigeerde efficiëntie.
98%100%102%104%106%W1W2W3W4W5W6
Gebaseerd op vergelijkbare rustige trainingen, niet op alle activiteiten.
Je hebt de benodigde basis hiervoor al grotendeels. Het belangrijkste is dat de app niet simpelweg meer statistieken berekent, maar relevante veranderingen ontdekt.
2.3. Een echte trainingsanalyse na iedere training
Je hebt al een trainingsbeoordelingspagina. Ik zou die verder uitbouwen tot een echte automatische analyse.

Na iedere training zou de app bijvoorbeeld deze zaken kunnen analyseren:
Analyse	Voorbeeld
Uitvoering	Hoe goed volgde je het geplande tempo?
Intensiteit	Was de training zwaarder dan gepland?
Intervallen	Hoe consistent waren de herhalingen?
Vermoeidheid	Was er sprake van verval in het tweede gedeelte?
Efficiëntie	Hoe verhoudt EF zich tot vergelijkbare trainingen?
Herstel	Hoe reageerde je lichaam de volgende ochtend?
Een bijzonder nuttige toevoeging zou zijn:

Vergelijk geplande training met uitgevoerde training.

Bijvoorbeeld: gepland waren 6 × 1 km aan 4:00/km, maar je liep gemiddeld 4:08/km. De app kan dan vaststellen of de uitvoering afweek en of de hartslag, pauzes of omstandigheden dat kunnen verklaren.

Dat is nuttiger dan alleen een algemene trainingsscore.
2.4. Persoonlijke trainingszones dynamisch aanpassen
Je max-HR en hartslagzones zijn fundamentele inputs voor veel andere berekeningen.

Ik zou daarom een afzonderlijk onderdeel maken voor je fysiologische parameters:
- Maximale hartslag.
- Rusthartslag.
- Lactaatdrempelhartslag.
- Eventueel kritische snelheid.
- Hartslagzones.
- Tempozones.
  Met per waarde:
- Huidige waarde.
- Bron van de waarde.
- Datum van laatste update.
- Betrouwbaarheid.
- Automatisch geschat of handmatig ingesteld.
  Bijvoorbeeld:
  Parameter	Waarde	Status
  Max HR	199 bpm	Voorlopige schatting
  Rust HR	50 bpm	Persoonlijke baseline
  LTHR	185 bpm	Garmin-meting
  Kritische snelheid	4:00/km	Modelschatting
  Vooral de mogelijkheid om een automatische schatting te overrulen vind ik belangrijk.

Je wilt vermijden dat één foutieve hartslagmeting al je andere analyses beïnvloedt.
3. Frontend UI/UX: wat ik fundamenteel zou veranderen
   Mijn algemene mening: je frontend moet minder een verzameling statistische dashboards zijn en meer een persoonlijke coachinginterface.

Je hebt veel data. De uitdaging is niet om die allemaal te tonen, maar om de juiste informatie op het juiste moment te tonen.
3.1. Dashboard volledig herstructureren
Zeer hoge prioriteit
Frontend


Dit zou mijn eerste frontendwijziging zijn.

Ik zou het Dashboard ongeveer zo opbouwen:
RUNNING COACH
Gesynchroniseerd
Goedemorgen!
Woensdag 2 december · Jouw trainingsstatus
Jouw advies voor vandaag
Groen
Rustige duurloop
45–50 min
Rustig tempo, ontspannen inspanning. Geen intensieve prikkel nodig vandaag.

Waarom? Herstelmetingen zijn normaal en je trainingsbelasting is beheersbaar.
Herstel
Goed
Geen sterke signalen
Belasting
Normaal
Binnen je eigen bereik
Deze week
32,4 km
Totaal gelopen
Conditie
Stabiel
Laatst bevestigde trend
Volgende belangrijke training
Intervaltraining

Vrijdag · 5 × 1 km
RECENTE ACTIVITEITEN
Rustige duurloop
8,2 km
Intervaltraining
10,5 km
Herstelrun
6,1 km
Conceptueel UI-voorbeeld, geen live gegevens.
De belangrijkste ontwerpkeuzes:
1. Eerst een conclusie, dan de onderliggende cijfers.
2. De dagelijkse aanbeveling krijgt de meeste ruimte.
3. Herstel en belasting zijn compact zichtbaar.
4. De volgende training staat onmiddellijk beschikbaar.
5. Detailinformatie blijft op de afzonderlijke pagina's.
   Je bestaande todayFit-fragment lijkt hiervoor al een goede basis te bieden. Je hoeft dus niet alles opnieuw te ontwikkelen. Geplakte tekst (2)(1).txt

3.2. Maak een betere navigatiestructuur
Momenteel heb je volgens de review te veel afzonderlijke navigatie-items en overlappende pagina's.

Ik zou deze structuur gebruiken:
Dashboard
Home
Training
Activiteiten

Prestaties

Training beoordelen

Vergelijken
Herstel & belasting
Belasting

Herstel

Trainingseffecten
Wedstrijden
Voorspellingen

Wedstrijdhistoriek

Wedstrijdplanning
Coach & AI
Account & instellingen
Ik zou vooral de drie vergelijkingspagina's samenbrengen in één pagina met verschillende vergelijkingsmodi.

Hetzelfde geldt voor de verschillende AI-promptpagina's.

Dat vermindert duplicatie en maakt de applicatie veel eenvoudiger te begrijpen.
3.3. Maak grafieken interactiever
Middel-hoge prioriteit
Je hebt veel statistieken. Ik zou de grafieken interactiever maken in plaats van nog meer grafieken toe te voegen.

Concrete verbeteringen:
- Klik op een datapunt om de bijbehorende training te openen.
- Toon de exacte waarde, datum en meeteenheid bij hover.
- Vergelijk huidige periode met vorige periode.
- Laat de gebruiker zelf een referentieperiode kiezen.
- Toon een voortschrijdend gemiddelde naast ruwe waarden.
- Maak ontbrekende data visueel anders dan een waarde van nul.
- Toon betrouwbaarheidsmarges waar die statistisch zinvol zijn.
  Een bijzonder nuttige functie:

Klik op een afwijkend datapunt en ontdek waarom het afwijkend is.

Bijvoorbeeld: je ziet dat je efficiëntie op een bepaalde dag sterk daalt. Je klikt erop en krijgt:
- Welke training het betreft.
- Hoeveel hoogtemeters er waren.
- De temperatuur.
- Gemiddelde hartslag.
- Vergelijking met vergelijkbare trainingen.
- Of de meting voldoende betrouwbaar is.
  Dat maakt de grafieken daadwerkelijk bruikbaar.
  3.4. Maak iedere trainingspagina consistenter
  Ik zou één standaardstructuur voor vrijwel alle detailpagina's gebruiken:
1. Korte conclusie.
2. Belangrijkste cijfers.
3. Trend over tijd.
4. Onderliggende analyses.
5. Details en methodologie.
   Bijvoorbeeld bij Herstel:
- Bovenaan: herstelstatus.
- Daaronder: HRV, rusthartslag, slaap en Body Battery.
- Vervolgens: historische trends.
- Onderaan: gedetailleerde statistische analyses.
  Niet andersom.

De gebruiker hoeft niet eerst tien grafieken te bekijken om te ontdekken wat de applicatie ervan vindt.
3.5. Maak de AI-pagina veel contextbewuster
Je hebt al een AI-functie. Ik zou die niet vervangen, maar veel beter integreren.

Momenteel zou ik vooral de context verbeteren.

Bijvoorbeeld:

Wanneer je vraagt:

"Waarom liep mijn intervaltraining vorige week zo slecht?"

Moet de AI automatisch toegang krijgen tot:
- De specifieke intervaltraining.
- De voorgaande trainingen.
- De trainingsbelasting van de afgelopen weken.
- Herstelmetingen rond die datum.
- Je persoonlijke zones.
- Vergelijkbare intervaltrainingen.
  Daarnaast zou ik op iedere detailpagina een knop toevoegen:

Vraag AI over deze analyse

Zo hoef je niet telkens zelf informatie te verzamelen of uit te leggen waarover je een vraag stelt.

Ook zou ik de AI expliciet laten onderscheiden tussen:
- Gemeten feiten.
- Statistische verbanden.
- Mogelijke verklaringen.
- Speculatie.
  Dat sluit goed aan bij het bestaande principe van je applicatie: geen conclusies presenteren die de data niet ondersteunt.
4. Nog enkele concrete algoritmische verbeteringen
   Naast de grote veranderingen hierboven zou ik deze zaken zeker meenemen.
   Onderdeel	Verbetering	Mijn prioriteit
   Max HR	Robuuste schatting + handmatige override	Hoog
   EF	GAP-gecorrigeerde EF gebruiken voor terreinvergelijkingen	Hoog
   Intervalanalyse	Variatiecoëfficiënt gebruiken in plaats van max-min	Hoog
   Duurzaamheid	Baseline verschuiven van minuut 10–20 naar 20–30	Midden
   Herstel	HRV één centrale classificatiemethode	Hoog
   Herstel	Alleen lagere slaapduur/Body Battery als negatieve afwijking behandelen	Hoog
   Trainingsbelasting	Onbekende dagen onderscheiden van rustdagen	Hoog
   Statistiek	Multiple-testing-correctie	Hoog
   Wedstrijd	Recency weighting	Hoog
   Wedstrijd	Dubbele ankers verwijderen	Hoog
   Wedstrijd	Foutmarges per afstand	Hoog
   Kritische snelheid	Walk-forward-fout gebruiken als kwaliteitsfilter	Midden
   Deze punten komen uit de technische review; de voorgestelde prioriteiten zijn mijn eigen inschatting van hun praktische impact. Geplakte tekst (2)(1).txt
   Geplakte tekst (2)(1).txt
   Geplakte tekst (2)(1).txt

5. Wat zou ik als eerste implementeren?
   Ik zou niet alles tegelijk aanpakken. Sommige wijzigingen beïnvloeden meerdere berekeningen en kunnen daardoor onbedoeld andere conclusies veranderen.

Dit is de volgorde die ik zelf zou gebruiken:
Fase 1 — Betrouwbaarheid
Eerst uitvoeren
- [ ] Max-HR-schatting verbeteren en instelbaar maken.
- [ ] Ontbrekende dagen onderscheiden van rustdagen.
- [ ] HRV-classificatie centraliseren.
- [ ] GAP-EF gebruiken voor relevante prestatievergelijkingen.
- [ ] Eén definitie van gelijkmatigheid gebruiken.
- [ ] Chronic-load-berekening corrigeren.


  Fase 2 — Betere conclusies
- [ ] Betrouwbaarheidsniveaus voor alle belangrijke conclusies.
- [ ] Multiple-testing-correctie.
- [ ] Hersteldetectie verbeteren.
- [ ] Wedstrijdvoorspelling verbeteren.
- [ ] Trainingsbelasting verder personaliseren.


  Fase 3 — Frontend
- [ ] Dashboard herstructureren.
- [ ] Dagelijkse aanbeveling bovenaan plaatsen.
- [ ] Navigatie vereenvoudigen.
- [ ] Vergelijkingspagina's samenvoegen.
- [ ] Grafieken interactiever maken.
- [ ] Terminologie en badges uniformiseren.


  Fase 4 — Nieuwe functionaliteiten
- [ ] DailyRecommendationService.
- [ ] Geplande versus uitgevoerde trainingen vergelijken.
- [ ] Automatische detectie van prestatieontwikkelingen.
- [ ] Dynamische trainingszones.
- [ ] Contextbewuste AI-assistent.
6. Wat ik absoluut zou behouden
   Ik zou niet proberen om de app nog ingewikkelder te maken om het ingewikkelder te maken.

Deze bestaande zaken zijn juist sterke punten:
- Walk-forward-validatie.
- Bevroren wedstrijdvoorspellingslog.
- Medianen en MAD voor robuuste baselines.
- Permutation tests.
- Geen universele fitnessscore.
- Geen ongefundeerde blessurevoorspellingen.
- Onderscheid tussen gemeten, berekend en geschat.
- De bestaande design tokens en dark mode.
  Vooral het principe dat een nieuw voorspellingsmodel eerst beter moet presteren dan een naïeve baseline vind ik uitstekend. Geplakte tekst (2)(1).txt


Nog één belangrijke ontwikkelregel: wanneer je een algoritme aanpast dat een classificatie verandert, zou ik eerst op je historische data een vergelijking uitvoeren: welke dagen, trainingen en conclusies veranderen? Pas daarna de nieuwe berekening activeren. Dat staat ook in je eigen richtlijnen. Geplakte tekst (2)(1).txt

7. Mijn uiteindelijke top 5
   Als ik de volledige applicatie mocht doorontwikkelen, zou ik persoonlijk deze vijf projecten kiezen:
   Rang	Project	Waarom?
   1	Data quality & unknown/rest	Voorkomt dat alle andere analyses verkeerde input krijgen.
   2	Centrale statistische classificaties	Zorgt dat je applicatie overal dezelfde conclusies trekt.
   3	Daily training recommendation	Maakt van een analyse-app een echte Running Coach.
   4	Dashboard redesign	Maakt de applicatie dagelijks veel prettiger in gebruik.
   5	Persoonlijk wedstrijdmodel	Een van de waardevolste toepassingen van je historische data.
   Mijn belangrijkste onderscheid:
- De eerste twee maken de app slimmer en betrouwbaarder.
- De volgende twee maken de app veel bruikbaarder.
- De vijfde maakt een bestaande belangrijke functionaliteit aanzienlijk beter.
  Ik zou voorlopig geen tijd steken in nog meer AI-functies, extra statistieken of nieuwe grafieken. Eerst moet de applicatie uitstekend zijn in het interpreteren van de gegevens die ze al heeft.

Mijn ultieme doel voor jouw Running Coach: je opent de applicatie 's morgens en binnen vijf seconden weet je hoe je ervoor staat, wat je vandaag best doet, waarom dat het advies is en hoe zeker de applicatie daarvan is. Daarna kun je doorklikken naar alle statistische onderbouwing.

Dat is voor mij het verschil tussen een dashboard met heel veel hardloopdata en een echte persoonlijke Running Coach.
