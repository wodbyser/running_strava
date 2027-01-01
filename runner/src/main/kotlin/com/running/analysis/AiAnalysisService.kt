package com.running.analysis

import com.running.evidence.Conclusions
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.performance.ZoneSource
import com.running.strava.analysis.ActivityTime
import java.util.Locale
import com.running.strava.analysis.Cadence
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.EfficiencyFactor
import com.running.strava.analysis.Format
import com.running.strava.analysis.speedMs
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.MaxHrSource
import com.running.strava.analysis.RUN_TYPES
import com.running.strava.analysis.RunAggregates
import com.running.strava.analysis.TrainingAssessment
import com.running.strava.analysis.WeeklyVolume
import com.running.strava.domain.Activity
import com.running.strava.domain.Lap
import com.running.strava.domain.LapClassifier
import com.running.strava.domain.LapKind
import com.running.strava.domain.WorkoutStructure
import com.running.plan.PlanDescription
import com.running.plan.PlanRepository
import com.running.race.RaceGoal
import com.running.race.RaceGoalRepository
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import com.running.weather.WeatherText
import com.running.weather.Wind

data class NextTrainingParams(
    val distanceKm: Double? = null,
    val trainingType: String? = null,
    val goalRace: String? = null,
    val raceDate: String? = null,
    val goalTime: String? = null,
    val trainingDate: String? = null,
    val notes: String? = null,
)

/**
 * Builds the copy-paste prompts for external chatbots. The prompt text is a product output: every number is
 * tagged as measured (Strava), computed (exact derivation) or an app estimate (heuristic), and the AI is told
 * what the data cannot show.
 */
@Service
class AiAnalysisService(
    private val activityRepository: ActivityRepository,
    private val periodComparisonService: PeriodComparisonService,
    private val recoveryService: RecoveryService? = null,
    private val garminProperties: com.running.config.GarminProperties? = null,
    private val caps: com.running.tenant.web.TenantCapabilities? = null,
    private val runComparisonService: RunComparisonService? = null,
    private val garminRepository: com.running.garmin.spi.GarminRepository? = null,
    private val overrides: PhysiologyOverrides? = null,
    private val planRepository: PlanRepository? = null,
    private val raceGoalRepository: RaceGoalRepository? = null,
    private val physiologyService: PhysiologyService? = null,
) {

    companion object {
        const val NO_DATA = "Geen trainingsdata beschikbaar. Synchroniseer eerst je Strava-activiteiten."
        const val NO_DATA_GARMIN = "Geen trainingsdata beschikbaar. Synchroniseer eerst je Garmin-gegevens."
        const val RECENT_COUNT = 30

        /** How many days of the owner's own plan are included in the next-training prompt, starting at its date. */
        const val PLAN_LOOKAHEAD_DAYS = 21L

        /** Weekly-km and totals window: covers the ~5 weeks of detailed runs plus ~7 weeks before, for build-up context. */
        const val SUMMARY_WEEKS = 12

        /** Tags used in every prompt so the AI can tell measured, computed and estimated values apart. */
        const val TAG_MEASURED = "[gemeten]"
        const val TAG_COMPUTED = "[berekend]"
        const val TAG_ESTIMATE = "[app-schatting]"
    }

    private fun runs(): List<Activity> = activityRepository.findAll()
        .filter { it.type in RUN_TYPES }
        .sortedBy { it.startDate }

    // ---------------------------------------------------------------- shared prompt blocks

    /** "Definities & eenheden": identical in every prompt so the AI reads units and methods the same way. */
    private fun definitionsBlock(withLaps: Boolean, withEf: Boolean): String = buildString {
        appendLine("<definities_en_eenheden>")
        appendLine("Labels bij elke waarde:")
        appendLine("- $TAG_MEASURED = rechtstreeks door Strava/het horloge geregistreerd (kan meetfouten bevatten, bv. optische HR, GPS).")
        appendLine("- $TAG_COMPUTED = exact afgeleid uit gemeten waarden door de app (sommen, gewogen gemiddelden, omrekeningen).")
        appendLine("- $TAG_ESTIMATE = door de app geschat met een eigen heuristiek, NIET gemeten en NIET wetenschappelijk gevalideerd.")
        appendLine("Eenheden:")
        appendLine("- Tempo in min/km (m:ss /km), afgerond op de seconde. Tijden als m:ss of u:mm:ss.")
        appendLine("- Bewegingstijd = tijd in beweging (pauzes niet meegeteld); totale tijd = inclusief pauzes.")
        appendLine("- Hartslag (HR) in bpm, afgerond. Ontbreekt HR, dan staat er 'HR onbekend' of wordt de regel weggelaten.")
        appendLine("Betrouwbaarheid van hartslag $TAG_MEASURED (niet blind vertrouwen):")
        appendLine("- HR komt meestal van de optische polssensor van het horloge. Die kan fout meten: bij koude temperaturen in de winter,")
        appendLine("  een los of nat horloge, of plotseling bij een wedstrijd of hevige inspanning. Een meetfout kan zowel te hoog als te laag zijn.")
        appendLine("- Controleer HR altijd zelf tegen het tempo, de duur, de opbouw en de vermoeidheid; vertrouw de meting niet blind.")
        appendLine("- Bij intervallen met gelijke reps hoor je bij gelijk tempo en gelijke rust eerder een stijgende HR te zien naarmate de reeks vordert,")
        appendLine("  niet een daling. Toont de data bv. de eerste 4 reps boven 180 bpm en daarna plots 160-170 bpm terwijl het tempo niet zakt,")
        appendLine("  beschouw die latere HR-waarden dan als onbetrouwbaar (meetfout), niet als een echte hartslagdaling.")
        appendLine("- Een plotselinge sprong, een vlakke of ontbrekende HR ondanks zware inspanning, of HR die niet op tempo/helling reageert, wijst op een meetfout.")
        appendLine("- Baseer bij twijfel over HR je beoordeling op tempo, afstand, duur en opbouw, en vermeld expliciet dat de HR-meting onbetrouwbaar lijkt.")
        appendLine("- In de winter (kou) is de pols-HR vaker onnauwkeurig: wees extra terughoudend met conclusies die alleen op HR steunen.")
        appendLine("- Cadans in spm = stappen per minuut van BEIDE voeten (Strava meet per voet; de app verdubbelt die waarde).")
        appendLine("- Afstand in km (activiteiten) of m (rondes); hoogtemeters = totale stijging in m.")
        appendLine("- Vermogen in W: afkomstig van Strava/het horloge, voor lopen meestal zelf door het toestel geschat (geen powermeter).")
        appendLine("- In de herkende opbouw staan hersteltijden als bv. '1m30s' en snelheden als tempo '@ m:ss /km'.")
        appendLine("- Datums en weken: lokale datum van de activiteit; een week loopt van maandag t/m zondag.")
        appendLine("Automatische herkenning van de opbouw $TAG_ESTIMATE:")
        appendLine("- Werkt enkel op gemiddelde snelheid (en HR) per ronde/lap, niet op GPS- of HR-stromen. Zonder laps: geen herkenning.")
        appendLine("- 'interval/rep' = minstens 2 afzonderlijke, duidelijk snellere rondes (snelheid ca. >= 1,15x die van de rustige rondes) met rustigere rondes ertussen.")
        appendLine("  Bij kleiner snelheidsverschil (>= 1,08x) enkel als de HR van die rondes minstens 8 bpm hoger ligt, of (zonder HR) als de activiteit op Strava als 'workout' gemarkeerd is.")
        appendLine("  Aaneengesloten rep-rondes tellen als 1 rep (bv. een 2 km-rep die het horloge in 2x 1 km splitste).")
        appendLine("  Bij een Strava 'lange duurloop' tellen snellere rondes enkel als rep als de HR dat bevestigt.")
        appendLine("- 'herstel' = rustige jog/wandel-ronde tussen reps; 'float' = matig tempo tussen reps, sneller dan rustig maar trager dan de reps.")
        appendLine("- 'tempo' = aaneengesloten sneller blok zonder herhalingen (tempoloop, progressie, eindversnelling).")
        appendLine("- 'ruis' = ronde < 10 s of < 45 m (per ongeluk lap-knop) of onmogelijke snelheid/GPS-fout; genegeerd in berekeningen.")
        appendLine("- Beperkingen: bergop-herhalingen zonder HR, fartlek zonder laps, loopband (onbetrouwbaar tempo) en niet-getagde wedstrijden worden vaak fout of niet herkend.")
        if (!withLaps) appendLine("- In deze prompt staan GEEN individuele laps: de herkende opbouw kan je hier dus niet zelf controleren.")
        if (withEf) {
            appendLine("Efficiëntiefactor (EF) $TAG_COMPUTED:")
            appendLine("- EF = snelheid (m/s) gedeeld door hartslag (bpm); x60 = meter per hartslag (EF 0,022 is ca. 1,3 m per hartslag). Gepoold: totale afstand / som(HR x tijd), enkel over sessies of reps met HR.")
            appendLine("- Hogere EF = sneller bij dezelfde hartslag. EF is gevoelig voor warmte, terrein, vermoeidheid, cardiac drift en HR-meetfouten;")
            appendLine("  interval-EF hangt bovendien af van de replengte (HR loopt achter op korte reps). Het is een trendindicator, geen fitheidsmeting.")
        }
        appendLine("</definities_en_eenheden>")
    }

    /**
     * Instructions that keep the AI within what the data can support. [includesPain] is true only when the prompt
     * actually contains entries from the user's own pain journal: that journal must not be denied as absent.
     */
    private fun guardrailsBlock(
        withLaps: Boolean,
        withRecovery: Boolean = false,
        withTemperature: Boolean = false,
        includesPain: Boolean = false,
    ): String = buildString {
        appendLine("<werkwijze>")
        if (withRecovery) {
            val weatherPart = if (withTemperature) "" else "weer, "
            if (includesPain) {
                appendLine("- Baseer je enkel op de data hieronder. Deze data bevat GEEN ${weatherPart}ziekte, gevoel (RPE), voeding, schoenen,")
                appendLine("  lactaat- of VO2max-metingen, tenzij de gebruiker die zelf in de opmerkingen vermeldt. Pijn/klachten in deze prompt")
                appendLine("  komen uit het eigen logboek van de gebruiker (zelf gerapporteerd), zijn geen medische meting en de app stelt geen diagnose.")
                appendLine("  Hangt een conclusie af van wat ontbreekt of niet in de data staat, zeg dan expliciet 'niet bepaalbaar uit deze data' in plaats van te gokken.")
            } else {
                appendLine("- Baseer je enkel op de data hieronder. Deze data bevat GEEN ${weatherPart}ziekte, pijn/klachten,")
                appendLine("  gevoel (RPE), voeding, schoenen, lactaat- of VO2max-metingen, tenzij de gebruiker die zelf in de opmerkingen vermeldt.")
                appendLine("  Hangt een conclusie daarvan af, zeg dan expliciet 'niet bepaalbaar uit deze data' in plaats van te gokken.")
            }
            if (withTemperature) {
                appendLine("  Weer per training (temperatuur, gevoelstemperatuur, luchtvochtigheid, wind, regen) komt uit een extern weermodel op het")
                appendLine("  startpunt en tijdstip, niet van een sensor aan de loper; velden kunnen ontbreken. Het windeffect op het tempo is een")
                appendLine("  schatting van de app, geen meting; gebruik wind alleen als mogelijke verklaring, nooit als bewezen oorzaak, en houd")
                appendLine("  het windgecorrigeerde tempo apart van het gemeten tempo. Een onzekere of beperkte windschatting mag je niet als hard feit gebruiken.")
            }
            appendLine("- De blokken <herstel> en <slaap> bevatten Garmin-herstelwaarden (HRV-nachtgemiddelde, rusthartslag, slaap, Body Battery, stress)")
            appendLine("  en de slaapfasenanalyse, gelabeld met $TAG_MEASURED, $TAG_COMPUTED of $TAG_ESTIMATE. Slaapfasen, Body Battery, stress en HRV zijn Garmin-schattingen.")
            appendLine("  Conclusies over blessure, ziekte of trainingsgereedheid zijn niet bepaalbaar uit deze data; geef daar geen oordeel over.")
            appendLine("  Rapporteer afwijkingen in beide richtingen zonder te zeggen dat hoger of lager 'beter' is; enige uitzondering: een lagere rusthartslag dan de norm is geen afwijking.")
        } else if (withTemperature) {
            if (includesPain) {
                appendLine("- Baseer je enkel op de data hieronder. Deze data bevat GEEN slaap, HRV, rusthartslag, ziekte, gevoel (RPE),")
                appendLine("  voeding, schoenen, lactaat- of VO2max-metingen, tenzij de gebruiker die zelf in de opmerkingen vermeldt.")
                appendLine("  Pijn/klachten in deze prompt komen uit het eigen logboek van de gebruiker (zelf gerapporteerd); de app stelt geen diagnose.")
            } else {
                appendLine("- Baseer je enkel op de data hieronder. Deze data bevat GEEN slaap, HRV, rusthartslag, ziekte, pijn/klachten,")
                appendLine("  gevoel (RPE), voeding, schoenen, lactaat- of VO2max-metingen, tenzij de gebruiker die zelf in de opmerkingen vermeldt.")
            }
            appendLine("  Weer per training (temperatuur, gevoelstemperatuur, luchtvochtigheid, wind, regen) komt uit een extern weermodel op het")
            appendLine("  startpunt en tijdstip, niet van een sensor aan de loper; velden kunnen ontbreken. Het windeffect op het tempo is een")
            appendLine("  schatting van de app, geen meting; gebruik wind alleen als mogelijke verklaring, nooit als bewezen oorzaak, en houd")
            appendLine("  het windgecorrigeerde tempo apart van het gemeten tempo. Een onzekere of beperkte windschatting mag je niet als hard feit gebruiken.")
            appendLine("  Hangt een conclusie daarvan af, zeg dan expliciet 'niet bepaalbaar uit deze data' in plaats van te gokken.")
        } else {
            if (includesPain) {
                appendLine("- Baseer je enkel op de data hieronder. Deze data bevat GEEN weer, slaap, HRV, rusthartslag, ziekte, gevoel (RPE),")
                appendLine("  voeding, schoenen, lactaat- of VO2max-metingen, tenzij de gebruiker die zelf in de opmerkingen vermeldt.")
                appendLine("  Pijn/klachten in deze prompt komen uit het eigen logboek van de gebruiker (zelf gerapporteerd); de app stelt geen diagnose.")
            } else {
                appendLine("- Baseer je enkel op de data hieronder. Deze data bevat GEEN weer, slaap, HRV, rusthartslag, ziekte, pijn/klachten,")
                appendLine("  gevoel (RPE), voeding, schoenen, lactaat- of VO2max-metingen, tenzij de gebruiker die zelf in de opmerkingen vermeldt.")
            }
            appendLine("  Hangt een conclusie daarvan af, zeg dan expliciet 'niet bepaalbaar uit deze data' in plaats van te gokken.")
        }
        appendLine("- Zeg het expliciet als er te weinig data is voor een conclusie (bv. weinig sessies, ontbrekende HR) en hoe zeker je bent.")
        appendLine("- Behandel waarden met $TAG_ESTIMATE als ruwe indicatie van de app, niet als feit of als gevestigde sportwetenschap.")
        if (withLaps) {
            appendLine("- Controleer de automatisch herkende opbouw zelf aan de hand van de individuele laps en zeg het als die niet klopt.")
        } else {
            appendLine("- De automatisch herkende opbouw kan fout zijn; de naam van de activiteit is vaak een extra aanwijzing.")
        }
        appendLine("- Vertrouw de hartslagmeting niet blind: controleer of de HR past bij tempo, duur en opbouw (zie 'Betrouwbaarheid van hartslag' bij de definities).")
        appendLine("  Wijkt de HR plotseling af zonder dat tempo of inspanning veranderen, noem dat dan een vermoedelijke meetfout en baseer je conclusie op tempo en opbouw.")
        appendLine("- Onderscheid in je antwoord wat rechtstreeks uit de data volgt en wat algemene trainingsrichtlijnen of je eigen inschatting zijn.")
        appendLine("- Verdeel je antwoord in vier soorten uitspraken, elk onder een eigen kop:")
        appendLine("  'Gemeten feiten' (wat rechtstreeks in de data staat), 'Statistische verbanden' (wat uit de cijfers volgt, met hoe")
        appendLine("  sterk het verband is en hoeveel data erachter zit), 'Mogelijke verklaringen' (wat de data niet kan bewijzen en wat je")
        appendLine("  zou moeten meten om het zeker te weten) en 'Speculatie' (algemene kennis of aannames die niet uit deze data volgen).")
        appendLine("  Laat een kop weg als er niets onder valt en verplaats niets tussen de koppen om het antwoord sterker te maken.")
        appendLine("- Geef voorspellingen en streeftempo's als bereik, niet tot op de seconde.")
        appendLine("</werkwijze>")
    }

    /**
     * Performance-oriented coaching stance for open-ended advisory prompts (the next training and the rating of a
     * completed training). The shared guardrails keep the evidence honest; this block stops the model from defaulting
     * to risk avoidance when the data do not justify it. Not included in the deterministic Daily Advice / Week
     * prompts: there the app decides and the model may not raise intensity.
     */
    private fun coachingPrinciplesBlock(): String = buildString {
        appendLine("<coachingsprincipes>")
        appendLine("Extra coachingsprincipes: trainingsoptimalisatie")
        appendLine("- Geef primair advies vanuit het perspectief van prestatieontwikkeling richting de doelwedstrijd, niet vanuit maximale risicobeperking.")
        appendLine("- Wees niet automatisch voorzichtig omdat een training lang, zwaar of uitdagend is. Een uitdagende training kan perfect verantwoord zijn binnen een goed opgebouwde trainingsweek.")
        appendLine("- Maak expliciet onderscheid tussen, en geef voor deze training een duidelijk eindoordeel over:")
        appendLine("  1. een training die verantwoord uitvoerbaar lijkt;")
        appendLine("  2. een training die optimaal bijdraagt aan de doelstelling;")
        appendLine("  3. een training waarbij aanpassing noodzakelijk lijkt op basis van concrete aanwijzingen.")
        appendLine("- Beoordeel de trainingsbelasting in context: recente weekkilometers, voorafgaande trainingsweken, intensieve sessies, hersteltrainingen en eerdere vergelijkbare trainingen.")
        appendLine("- Beschouw ontbrekende informatie over slaap, vermoeidheid en klachten niet automatisch als bewijs van onvoldoende herstel. Vermeld welke signalen de gebruiker zelf moet controleren.")
        appendLine("- Adviseer niet standaard een lager tempo, kortere afstand of extra rust wanneer de meetgegevens daar geen concrete aanleiding toe geven.")
        appendLine("- Als een training verantwoord lijkt, geef dan een duidelijk, ambitieus maar realistisch advies (uitvoering of beoordeling).")
        appendLine("- Geef bij twijfel een primair advies of eindoordeel en concrete voorwaarden waaronder de gebruiker moet bijsturen. Vermijd overdreven veel voorbehouden.")
        appendLine("- Beoordeel een gelopen training achteraf op wat ze in de week en het traject betekende, niet alsof ze achteraf 'veiliger' of voorzichtiger had gemoeten zonder concrete aanwijzing daarvoor.")
        appendLine("- Optimaliseer niet alleen de afzonderlijke training, maar ook de trainingsprikkel en herstelbaarheid binnen het volledige traject richting de doelwedstrijd.")
        appendLine("- Wees een prestatiegerichte hardloopcoach, niet uitsluitend een blessurepreventieve coach. Wees eerlijk over risico's, maar laat voorzichtigheid niet automatisch primeren op trainingsadaptatie.")
        appendLine("- Deze principes laten de waarheidsregels in <werkwijze> intact: verzin geen cijfers en negeer geen expliciete signalen in de data (bv. klachten, pijn, eerdere blessures). De vier koppen daar gaan over bewijskracht, niet over terughoudendheid: een concreet uitvoeringsadvies hoort in de passende kop (algemene trainingsrichtlijnen en eigen inschatting onder 'Speculatie').")
        appendLine("</coachingsprincipes>")
    }

    /**
     * Wraps the context of one page (the side panel, improvement plan 3.5) in the same definitions and guardrails as
     * every other prompt. The user's own question is appended by the panel between `<vraag>` and `</vraag>`.
     */
    fun wrapPagePrompt(
        pageTitle: String,
        body: String,
        withLaps: Boolean = false,
        withEf: Boolean = false,
        withRecovery: Boolean = false,
        withTemperature: Boolean = false,
        includesPain: Boolean = false,
    ): String = """
        |Je bent een ervaren hardloopcoach. De gebruiker zit op de pagina "$pageTitle" van de Running Coach-app en stelt
        |een vraag over precies deze pagina. De gegevens van die pagina staan hieronder; de vraag staat onderaan tussen
        |<vraag> en </vraag>. Ontbreekt die vraag, geef dan zelf een korte duiding van wat opvalt en wat de eerstvolgende
        |logische stap is.
        |
        |Werkwijze:
        |- Beantwoord de vraag met de gegevens van deze pagina. Verwijs naar de cijfers die er staan en verzin niets bij.
        |- Gebruikt de gebruiker een ander woord voor iets op de pagina, leg dan kort het verband met de term van de app.
        |- Dit is geen medische beoordeling.
        |
        |${definitionsBlock(withLaps = withLaps, withEf = withEf)}
        |${guardrailsBlock(withLaps = withLaps, withRecovery = withRecovery, withTemperature = withTemperature, includesPain = includesPain)}
        |<paginacontext>
        |$body
        |</paginacontext>
    """.trimMargin()

    // ---------------------------------------------------------------- training context

    private data class TrainingContext(val text: String, val hasWeather: Boolean)

    fun buildTrainingContext(includeRestingHr: Boolean = true): String = trainingContext(includeRestingHr).text

    private fun trainingContext(includeRestingHr: Boolean = true): TrainingContext {
        val activities = runs()
        val garminOnly = caps?.garminOnly() == true
        if (activities.isEmpty()) return TrainingContext(if (garminOnly) NO_DATA_GARMIN else NO_DATA, hasWeather = false)

        val recent = activities.takeLast(RECENT_COUNT)
        val hasWeather = recent.any { it.weather != null }
        val text = buildString {
            appendLine("TRAININGSHISTORIEK (enkel loopactiviteiten)")
            appendLine("=".repeat(50))
            if (garminOnly) {
                appendLine("Bron: Garmin-samenvattingen per training. Er zijn geen rondes, geen seconde-data en geen hoogtemeters; trek daar geen conclusies over.")
            }

            val lapsByActivity = activityRepository.findLapsForActivities(recent.map { it.id })
            appendLine()
            appendLine("## 1. Laatste ${recent.size} activiteiten (${Format.date(ActivityTime.localDate(recent.first()))} t/m ${Format.date(ActivityTime.localDate(recent.last()))}, oud -> nieuw)")
            appendLine("Alle waarden per activiteit zijn $TAG_MEASURED, behalve waar anders vermeld.")
            appendLine()
            recent.forEachIndexed { index, activity ->
                appendLine("${index + 1}. ${Format.date(ActivityTime.localDate(activity))}")
                appendLine("   Type: ${activity.type}" + raceSuffix(activity) + if (activity.isTrainer) " (loopband: tempo/afstand onbetrouwbaar)" else "")
                appendLine("   Naam (door gebruiker): ${activity.name}")
                appendLine("   Afstand: ${Format.km(activity.distance)}")
                appendLine("   Bewegingstijd: ${Format.duration(activity.movingTime)}")
                appendLine("   Gem. tempo: ${Format.pace(activity.speedMs())}")
                appendLine("   Gem. HR: ${activity.averageHeartrate?.let { Format.hr(it) } ?: "onbekend (geen HR)"}")
                activity.maxHeartrate?.let { appendLine("   Max HR: ${Format.hr(it)}") }
                Cadence.toSpm(activity.averageCadence, activity.type)?.let { appendLine("   Gem. cadans: ${Format.decimal(it, 0, unit = "spm")}") }
                activity.averageWatts?.let { appendLine("   Gem. vermogen: ${Format.decimal(it.toDouble(), 0, unit = "W")}") }
                if (activity.source == "GARMIN") appendLine("   Hoogtemeters: onbekend (niet beschikbaar uit Garmin)")
                else appendLine("   Hoogtemeters: ${Format.decimal(activity.totalElevationGain.toDouble(), 0, unit = "m")}")
                activity.weather?.let { weather ->
                    appendLine("   Weer (extern weermodel Open-Meteo op het startpunt en tijdstip, geen meting aan de loper): ${WeatherText.summary(weather)}")
                }
                val laps = lapsByActivity[activity.id].orEmpty()
                val structure = WorkoutStructure.describe(laps, activity.workoutType, TerrainClass.elevationPerKm(activity), PersonalBaselines.of(activityRepository, garminRepository, overrides))
                when {
                    structure != null -> appendLine("   Opbouw $TAG_ESTIMATE: $structure")
                    laps.size <= 1 -> appendLine("   Opbouw: geen laps, dus niet herkend")
                }
                appendLine()
            }

            val today = LocalDate.now()
            val windowStart = WeeklyVolume.weekStart(today).minusWeeks(SUMMARY_WEEKS - 1L)
            val inWindow = activities.filter { !ActivityTime.localDate(it).isBefore(windowStart) }
            val agg = RunAggregates.of(inWindow)
            val firstRun = ActivityTime.localDate(activities.first())
            appendLine()
            appendLine("## 2. Totalen laatste $SUMMARY_WEEKS weken $TAG_COMPUTED (${Format.date(windowStart)} t/m ${Format.date(today)}; overlapt met de lijst hierboven)")
            appendLine()
            appendLine("Aantal runs: ${inWindow.size}")
            appendLine("Totale afstand: ${Format.kmValue(agg.totalDistanceMeters / 1000, 1)}")
            appendLine("Totale bewegingstijd: ${Format.duration(agg.totalMovingTimeSeconds)}")
            appendLine("Gem. tempo (totale afstand / totale bewegingstijd): ${Format.pace(agg.avgSpeedMs)}")
            appendLine("Gem. HR (tijdgewogen, over ${agg.hrCount} van ${inWindow.size} runs met HR): ${Format.hr(agg.avgHr)}")
            if (firstRun.isAfter(windowStart)) appendLine("Let op: de historiek begint pas op ${Format.date(firstRun)}; eerdere weken hebben geen data.")

            appendLine()
            appendLine("## 3. Wekelijkse kilometers laatste $SUMMARY_WEEKS weken $TAG_COMPUTED (week = maandag-datum; 0,0 = geen runs; huidige week kan onvolledig zijn)")
            appendLine()
            WeeklyVolume.compute(inWindow, windowStart, today).forEach { (week, km) ->
                appendLine("  ${Format.date(week)}: ${Format.kmValue(km, 1)}")
            }

            appendLine()
            appendLine("## 4. App-schattingen $TAG_ESTIMATE")
            appendLine()
            appendLine(maxHrLine(activities))
            if (includeRestingHr) appendLine("Rusthartslag: niet beschikbaar (niet gemeten in deze data).")
        }
        return TrainingContext(text, hasWeather)
    }

    private fun raceSuffix(a: Activity) = if (a.workoutType == 1) " (door de gebruiker op Strava als wedstrijd gemarkeerd)" else ""

    /** Same policy as the /coach page: Garmin's setting when it exists, otherwise the p95 estimate over 12 months. */
    private fun maxHrLine(activities: List<Activity>): String {
        val now = ZonedDateTime.now()
        val oneYearAgo = now.minusYears(1)
        val perRunMax = activities.filter { it.startDate.isAfter(oneYearAgo) }.mapNotNull { it.maxHeartrate?.toInt() }
        val choice = HrZones.resolveMaxHr(activities, garminRepository?.findHeartRateZones().orEmpty(), now, overrides?.maxHr())
            ?: return "Geschatte max. hartslag: onbekend (geen HR-data in de laatste 12 maanden)."
        if (choice.source == MaxHrSource.MANUAL_SETTING) {
            return "Max. hartslag: ${choice.maxHr} bpm (handmatig ingesteld door de gebruiker op de fysiologie-pagina)."
        }
        if (choice.source == MaxHrSource.GARMIN_SETTING) {
            return "Max. hartslag: ${choice.maxHr} bpm (Garmin-instelling)."
        }
        val method = if (perRunMax.size < 5) "hoogste max-HR van ${Format.plural(perRunMax.size, "run", "runs")}, te weinig data voor een robuuste schatting"
        else "95e percentiel van de max-HR per run over ${perRunMax.size} runs van de laatste 12 maanden; hoogste gemeten waarde ${perRunMax.max()} bpm"
        return "Geschatte max. hartslag: ${choice.maxHr} bpm ($method). Dit is geen max-HR-test; de echte max-HR kan hoger liggen."
    }

    // ---------------------------------------------------------------- prompts

    /** Garmin `<herstel>` block, or null when not requested or no recovery service is wired. Only on explicit request. */
    private fun recoveryBlock(include: Boolean): String? {
        if (!include || recoveryService == null) return null
        return RecoveryText.promptBlock(recoveryService.report(), garminProperties?.recovery?.sleepTargetMinutes ?: 450)
    }

    fun buildAiPrompt(includeRecovery: Boolean = false): String {
        val recovery = recoveryBlock(includeRecovery)
        val training = trainingContext(includeRestingHr = recovery == null)
        val context = training.text
        if (context == NO_DATA || context == NO_DATA_GARMIN) return context
        val zonesBlock = physiologyZonesBlock()
        val zonesInstruction = if (zonesBlock != null) {
            "Gebruik voor hartslag- en tempo-advies de zones die de app hieronder gebruikt (verzin geen eigen zones).\n"
        } else {
            ""
        }

        return """
            |Je bent een ervaren hardloopcoach. Analyseer onderstaande trainingshistoriek en geef concreet advies.
            |Behandel minimaal deze punten:
            |1. Trainingsbelasting: zijn er in volume, frequentie en intensiteit (zie weekkilometers en opbouw) signalen van
            |   een te snelle opbouw of te weinig herstel? Overtraining zelf is niet vast te stellen zonder gegevens over
            |   vermoeidheid, slaap, HRV of prestatieverlies; benoem wat de data wel en niet toont.
            |2. Evolutie van het drempelniveau: wat zeggen tempo en HR van tempo- en intervaltrainingen over de evolutie?
            |   Er is geen lactaatmeting: geef hooguit een onderbouwde indicatie, geen lactaatdrempel.
            |3. Een ideale trainingsweek, afgestemd op het huidige weekvolume en de huidige frequentie.
            |4. Voorspelling voor halve marathon en marathon, als bereik, met de gebruikte basis (welke activiteiten)
            |   en de onzekerheid. Zeg het als er geen geschikte recente inspanning is om op te baseren.
            |5. Belastingspatronen die in de literatuur met een hoger blessurerisico geassocieerd worden (bv. sterke
            |   sprongen in weekvolume). Een individueel blessurerisico is niet te bepalen uit deze data.
            |
            |Geef je antwoord in het Nederlands, met concrete cijfers en per punt een duidelijk actieplan.
            |$zonesInstruction
            |${definitionsBlock(withLaps = false, withEf = false)}
            |${guardrailsBlock(withLaps = false, withRecovery = recovery != null, withTemperature = training.hasWeather)}
            |${zonesBlock?.let { "Zones die de app gebruikt (zelfde bron als de fysiologie-pagina):\n$it\n" } ?: ""}<trainingshistoriek>
            |$context
            |</trainingshistoriek>${recovery?.let { "\n$it" } ?: ""}
        """.trimMargin()
    }

    /**
     * Fills the goal race from the owner's next saved race goal when the user chose none. An explicit choice,
     * including "Geen specifieke doelwedstrijd", is never overwritten.
     */
    fun withNextGoal(params: NextTrainingParams): NextTrainingParams {
        if (!params.goalRace.isNullOrBlank()) return params
        val goal = upcomingGoals().firstOrNull() ?: return params
        return params.copy(
            goalRace = goalRaceLabel(goal),
            raceDate = params.raceDate?.takeIf { it.isNotBlank() } ?: goal.date.toString(),
            goalTime = params.goalTime?.takeIf { it.isNotBlank() } ?: goal.targetSeconds?.let { Format.duration(it.toDouble()) },
        )
    }

    private fun upcomingGoals(): List<RaceGoal> {
        val today = LocalDate.now()
        return raceGoalRepository?.findAll().orEmpty().filter { !it.date.isBefore(today) }.sortedBy { it.date }
    }

    private fun goalRaceLabel(goal: RaceGoal): String = listOf(
        5000.0 to "5 km", 10000.0 to "10 km", 21097.5 to "Halve marathon", 42195.0 to "Marathon",
    ).firstOrNull { (meters, _) -> kotlin.math.abs(goal.distanceMeters - meters) < 100 }?.second
        ?: Format.km(goal.distanceMeters.toFloat())

    fun buildNextTrainingPrompt(input: NextTrainingParams): String {
        val params = withNextGoal(input)
        val training = trainingContext()
        val context = training.text
        if (context == NO_DATA || context == NO_DATA_GARMIN) return context

        val details = buildString {
            appendLine("(Door de gebruiker ingevuld.)")
            appendLine("Geplande training: ${params.distanceKm?.let { Format.kmValue(it, 1) } ?: "afstand niet opgegeven"}")
            params.trainingType?.takeIf { it.isNotBlank() }?.let { appendLine("Type training (uit schema): $it") }
            params.goalRace?.takeIf { it.isNotBlank() }?.let { appendLine("Doelwedstrijd: $it") }
            upcomingGoals()
                .firstOrNull { it.date.toString() == params.raceDate && goalRaceLabel(it) == params.goalRace }
                ?.name?.takeIf { it.isNotBlank() }?.let { appendLine("Naam wedstrijd: $it") }
            params.raceDate?.takeIf { it.isNotBlank() }?.let { appendLine("Datum doelwedstrijd: ${Format.date(it)}") }
            params.goalTime?.takeIf { it.isNotBlank() }?.let { appendLine("Doeltijd: $it") }
            params.trainingDate?.takeIf { it.isNotBlank() }?.let { appendLine("Datum van deze training: ${Format.date(it)}") }
            params.notes?.takeIf { it.isNotBlank() }?.let { appendLine("Extra context/opmerkingen: $it") }
        }

        val planAnchor = params.trainingDate?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
        val planBlock = upcomingPlanBlock(planAnchor)
        val zonesBlock = physiologyZonesBlock()
        val planInstruction = if (planBlock != null) {
            "\n   Betrek daarbij de geplande trainingen in <geplande_trainingen> hieronder (datum, type, afstand) en de opbouw\n" +
                "   van de week; verzin geen trainingen of datums die niet in dat plan staan en behandel dagen zonder regel\n" +
                "   niet als rustdag."
        } else {
            ""
        }

        return """
            |Je bent een ervaren hardloopcoach. Ik moet binnenkort een specifieke training uitvoeren
            |(bv. uit een trainingsschema zoals Runna) en wil weten hoe ik die optimaal aanpak, rekening
            |houdend met mijn recente trainingshistoriek.
            |
            |<geplande_training>
            |$details
            |</geplande_training>
            |
            |${planBlock?.let { it + "\n" } ?: ""}${coachingPrinciplesBlock()}
            |
            |Geef concreet en gestructureerd advies in het Nederlands, met minstens:
            |1. Aanbevolen tempo's (als bereik in min/km) voor deze training, per onderdeel als het een gestructureerde
            |   training is (bv. warming-up, kern, blokken/intervallen, cooling-down). Vermeld op welke activiteiten uit
            |   mijn historiek je die tempo's baseert.
            |2. Aanbevolen hartslagbereiken (bpm), aansluitend bij de zones die de app hieronder gebruikt (verzin geen
            |   eigen zones). Kijk bij de max. hartslag hieronder of die een Garmin- of handmatige instelling is of een
            |   app-schatting: is het een schatting, zeg dan dat de zones daardoor onzeker zijn en gebruik bij twijfel
            |   liever tempo of gevoel als leidraad.
            |3. Hoe ik deze training moet indelen (bv. negative split, even tempo, blokken) om zowel goed te
            |   presteren als te herstellen richting de volgende trainingen.$planInstruction
            |4. Waar ik op moet letten gezien mijn recente trainingsbelasting (weekkilometers, aantal zware sessies).
            |   Vermoeidheid, slaap en klachten zitten niet in de data: vermeld welke signalen ik zelf moet checken.
            |5. Hoe deze training bijdraagt aan mijn doel (doelwedstrijd/doeltijd indien opgegeven) en of dat doel
            |   realistisch lijkt op basis van de data; zeg het als de data daarvoor onvoldoende is.
            |6. Algemene voedings-/hydratatie- en warming-uptips voor deze afstand/type training (dit is algemene
            |   kennis, niet afgeleid uit mijn data).
            |
            |Geef concrete cijfers (tempo's in min/km, hartslag in bpm) op basis van mijn data, geen vage algemene
            |richtlijnen.
            |
            |${definitionsBlock(withLaps = false, withEf = false)}
            |${guardrailsBlock(withLaps = false, withTemperature = training.hasWeather)}
            |${zonesBlock?.let { "Zones die de app gebruikt (zelfde bron als de fysiologie-pagina):\n$it\n" } ?: ""}<trainingshistoriek>
            |$context
            |</trainingshistoriek>
        """.trimMargin()
    }

    /** The app's resolved HR and pace zones, or null when no physiology service is wired. */
    private fun physiologyZonesBlock(): String? {
        val service = physiologyService ?: return null
        return PromptZones.block(runCatching { service.snapshot() }.getOrNull())
    }

    /**
     * Explains the daily advice. The advice itself is already decided by [com.running.coach.DailyAdvisor]; this prompt
     * tells the model in so many words that it may explain but never raise the intensity or invent a different session.
     */
    fun buildDailyAdvicePrompt(advice: com.running.coach.DailyAdvice): String {
        val training = trainingContext()
        val context = training.text
        if (context == NO_DATA || context == NO_DATA_GARMIN) return context
        val block = DailyAdvicePageBuilder.promptBlock(advice)

        return """
            |Je bent een ervaren hardloopcoach. De app heeft voor vandaag al een trainingsadvies bepaald met een vaste,
            |deterministische regel. Jouw taak is dat advies uitleggen. Je mag de intensiteit niet veranderen en je mag
            |geen andere training voorstellen.
            |
            |$block
            |
            |Leg in het Nederlands uit, in deze volgorde:
            |1. Waarom deze training vandaag past, in gewone taal, met verwijzing naar de regels hierboven.
            |2. Wat de belangrijkste beperking van dit advies is: welke gegevens ontbreken en wat de app dus niet ziet.
            |3. Hoe de training uit te voeren: tempo als bereik in min/km, opbouw van de training, en het moment om te stoppen.
            |4. Wat de gebruiker zelf moet checken voor hij vertrekt: vermoeidheid, pijn, slaap en zin.
            |
            |Harde regels:
            |- Verhoog de intensiteit nooit: geen tempo's of hartslagen die verder gaan dan de aanbevolen training toelaat.
            |- Stel geen andere training voor dan de aanbevolen training of het genoemde alternatief.
            |- Het alternatief staat vast: leg het uit zoals het er staat, maar wijzig, verleng of vervang het niet.
            |- Verzin geen cijfers die niet in de gegevens staan. Ontbreekt iets, zeg dat.
            |- Dit is geen medische beoordeling.
            |
            |${guardrailsBlock(withLaps = false, withTemperature = training.hasWeather)}
            |<trainingshistoriek>
            |$context
            |</trainingshistoriek>
        """.trimMargin()
    }

    fun buildWeeklyPlanPrompt(plan: com.running.coach.WeeklyPlan): String {
        val training = trainingContext()
        val context = training.text
        if (context == NO_DATA || context == NO_DATA_GARMIN) return context
        val block = weeklyPlanBlock(plan)

        return """
            |Je bent een ervaren hardloopcoach. De app heeft de komende week al verdeeld met vaste, deterministische
            |regels: per dag dezelfde Daily Advisor als op de pagina van vandaag, met daarboven een verdeling over de
            |week. Jouw taak is die week uitleggen. Je mag geen training toevoegen, verplaatsen of verzwaren.
            |
            |$block
            |
            |Leg in het Nederlands uit, in deze volgorde:
            |1. Waarom deze verdeling bij deze loper past: hoeveel trainingsdagen, waarom daar kwaliteit en daar de lange
            |   duurloop, en waarom de rustdagen op die plaats staan.
            |2. Wat de belangrijkste beperking van deze week is: welke gegevens ontbreken (herstel van toekomstige dagen,
            |   onvolledige belasting, onbekende dagen) en wat de app dus niet ziet.
            |3. Hoe de zwaarste dag van de week uit te voeren, in gewone taal.
            |4. Wat de loper zelf in de gaten moet houden: pijn, slaap, vermoeidheid en zin, en wanneer hij een dag
            |   rustiger moet maken.
            |
            |Harde regels:
            |- Verhoog de intensiteit nooit en voeg geen training of trainingsdag toe.
            |- Verplaats geen sessie naar een dag die in de week als rust of onbekend staat.
            |- Het aantal kwaliteitssessies en de lange duurloop staan vast; leg uit, verander niet.
            |- Onbekend blijft onbekend: een dag zonder registratie is geen rustdag en geen training.
            |- Verzin geen cijfers die niet in de gegevens staan. Ontbreekt iets, zeg dat.
            |- Dit is geen medische beoordeling.
            |
            |${guardrailsBlock(withLaps = false, withTemperature = training.hasWeather)}
            |<trainingshistoriek>
            |$context
            |</trainingshistoriek>
        """.trimMargin()
    }

    private fun weeklyPlanBlock(plan: com.running.coach.WeeklyPlan): String = buildString {
        val s = plan.stats
        appendLine("Week van ${PerfDates.day(plan.startDate)} tot en met ${PerfDates.day(plan.endDate)} (${plan.days} dagen).")
        appendLine("Vandaag: ${PerfDates.dayLong(plan.today)}.")
        appendLine("Modus: ${plan.mode.label}.")
        appendLine()
        appendLine("Verdeling $TAG_COMPUTED:")
        appendLine("- Trainingen: ${s.runDays}; rustdagen: ${s.restDays}; kwaliteit: ${s.qualityDays}.")
        appendLine(
            "- Afstand: " + (
                if (s.kmLow != null && s.kmHigh != null) {
                    val bound = if (s.totalsAreLowerBound) " (ondergrens: ${s.daysWithoutEstimate} dag zonder schatting)" else ""
                    if (s.kmLow == s.kmHigh) "${Format.kmValue(s.kmHigh, 1)}$bound"
                    else "${Format.decimal(s.kmLow, 1)}–${Format.kmValue(s.kmHigh, 1)}$bound"
                } else "onbekend"
                ),
        )
        s.longRunDate?.let { appendLine("- Lange duurloop: ${PerfDates.dayLong(it)}.") }
        if (s.raceDates.isNotEmpty()) {
            appendLine("- Wedstrijd: ${s.raceDates.joinToString(", ") { PerfDates.dayLong(it) }}.")
        }
        appendLine("- Zekerheid: ${plan.confidence.label}.")
        appendLine("- Je eigen plan: ${Format.kmValue(s.plannedKm, 1)} in deze periode.")
        appendLine()
        appendLine("Per dag (bron en advies zijn $TAG_COMPUTED; uitgevoerde trainingen zijn $TAG_MEASURED):")
        plan.dayPlans.forEach { day ->
            val head = buildString {
                append("- ${PerfDates.dayLong(day.date)} (${day.source.label.lowercase()}")
                if (day.date == plan.today && day.source != com.running.coach.DaySource.TODAY) append(", vandaag")
                append("): ")
                append(day.kind?.label ?: "geen training")
                day.advice?.summary?.let { append(" · $it") }
                if (day.done.isNotEmpty()) {
                    append(" · gedaan: ")
                    append(day.done.joinToString(", ") { "${it.name} (${Format.km(it.distanceMeters)})" })
                }
            }
            appendLine(head)
            day.plan?.let { p ->
                appendLine("  Eigen plan: ${p.kind.label.lowercase()}" + (p.distanceKm?.let { " (${Format.kmValue(it, 1)})" } ?: ""))
            }
            day.advice?.reasons?.firstOrNull { it.tone == com.running.coach.ReasonTone.KEY }?.let { r ->
                appendLine("  Waarom: ${r.title} — ${r.detail}")
            }
            day.changeNote?.let { appendLine("  Afwijking van het eigen plan: $it") }
            if (day.source == com.running.coach.DaySource.UNKNOWN) {
                appendLine("  Onbekend: er is geen registratie en geen bevestigde rustdag.")
            }
            if (day.source == com.running.coach.DaySource.UNAVAILABLE) {
                appendLine("  Niet beschikbaar: de loper kan op deze dag niet trainen.")
            }
        }
        if (plan.warnings.isNotEmpty()) {
            appendLine()
            appendLine("Wat de app niet weet:")
            plan.warnings.forEach { appendLine("- $it") }
        }
    }

    fun buildActivityRatingPrompt(activityId: Long): String? {
        val activity = activityRepository.findById(activityId) ?: return null
        val laps = activityRepository.findLaps(activityId)
        val training = trainingContext()
        val context = training.text
        val local = ActivityTime.local(activity)
        val day = local.toLocalDate()
        val planBlock = upcomingPlanBlock(day)
        val goalsBlock = upcomingGoalsBlock(day)
        val futureInstruction = buildString {
            if (planBlock != null) {
                appendLine("   Betrek daarbij de geplande trainingen in <geplande_trainingen> hieronder (datum, type, afstand):")
                appendLine("   past deze training in de dagen en de opbouw erna (herstel vóór een volgende kwaliteitssessie,")
                appendLine("   spreiding van de lange duurloop en het weekvolume)? Verzin geen trainingen of datums die niet in")
                appendLine("   het plan staan en behandel dagen zonder regel niet als rustdag.")
            }
            if (goalsBlock != null) {
                appendLine("   Betrek ook de doelwedstrijden in <doelwedstrijden> hieronder bij de vraag of deze training")
                appendLine("   bijdraagt aan het traject richting die wedstrijd.")
            }
        }.trimEnd().let { if (it.isEmpty()) "" else "\n$it" }
        val futureBlocks = listOfNotNull(planBlock, goalsBlock).joinToString("\n").trimEnd()
            .let { if (it.isEmpty()) "" else "\n$it" }

        val detail = buildString {
            appendLine("Gemeten data $TAG_MEASURED:")
            appendLine("Datum: ${Format.date(local.toLocalDate())} (lokale starttijd ${local.toLocalTime().withSecond(0).withNano(0)})")
            appendLine("Naam (door gebruiker): ${activity.name}")
            appendLine("Type: ${activity.type}" + raceSuffix(activity) + if (activity.isTrainer) " (loopband: tempo/afstand onbetrouwbaar)" else "")
            appendLine("Afstand: ${Format.km(activity.distance)}")
            appendLine("Bewegingstijd: ${Format.duration(activity.movingTime)} (totale tijd ${Format.duration(activity.elapsedTime)})")
            appendLine("Gem. tempo: ${Format.pace(activity.speedMs())}")
            appendLine("Gem. HR: ${activity.averageHeartrate?.let { Format.hr(it) } ?: "onbekend (geen HR)"}")
            activity.maxHeartrate?.let { appendLine("Max HR: ${Format.hr(it)}") }
            Cadence.toSpm(activity.averageCadence, activity.type)?.let { appendLine("Gem. cadans: ${Format.decimal(it, 0, unit = "spm")}") }
            activity.averageWatts?.let { appendLine("Gem. vermogen: ${Format.decimal(it.toDouble(), 0, unit = "W")}") }
            appendLine("Hoogtemeters: ${Format.decimal(activity.totalElevationGain.toDouble(), 0, unit = "m")}")
            activity.sufferScore?.let { appendLine("Suffer score: $it (Strava-berekening op basis van HR; geen app-waarde)") }
            activity.weather?.let { weather ->
                appendLine("Weer (extern weermodel Open-Meteo op het startpunt en tijdstip, geen meting aan de loper): ${WeatherText.summary(weather)}")
                val stream = activityRepository.findStreams(activity.id)
                Wind.routeEffect(weather, stream?.latlng, activity.startLatlng, activity.endLatlng, activity.movingTime)?.let { effect ->
                    val paceSec = if (activity.distance > 0f && activity.movingTime > 0) activity.movingTime * 1000.0 / activity.distance else null
                    appendLine("Windeigen effect op deze route $TAG_ESTIMATE: ${WeatherText.windEffect(effect, paceSec)}")
                }
            }

            if (laps.size > 1) {
                formatIntervalSummary(laps, activity.workoutType, TerrainClass.elevationPerKm(activity))?.let {
                    appendLine()
                    appendLine("Opbouw training $TAG_ESTIMATE (kan fout zijn; controleer met de laps): $it")
                }
                val labels = lapLabels(laps, activity.workoutType, TerrainClass.elevationPerKm(activity))
                appendLine()
                appendLine("Rondes/laps (${laps.size}): afstand, tijd, tempo en HR zijn $TAG_MEASURED; de rol na '->' is een $TAG_ESTIMATE:")
                laps.forEachIndexed { i, lap ->
                    appendLine(
                        "  Lap ${lap.lapIndex}: ${Format.decimal(lap.distance.toDouble(), 0, unit = "m")} in ${Format.duration(lap.movingTime)}, " +
                            "${Format.pace(lap.speedMs())}, " +
                            (lap.averageHeartrate?.let { "gem. HR ${Format.hr(it)}" } ?: "HR onbekend") +
                            (lap.maxHeartrate?.let { ", max HR ${Format.hr(it)}" } ?: "") +
                            " -> ${labels[i]}"
                    )
                }
            } else {
                appendLine()
                appendLine("Geen rondes/laps geregistreerd: de opbouw (intervallen, tempo) is niet te bepalen uit deze data.")
            }
        }

        return """
            |Je bent een ervaren hardloopcoach. Beoordeel onderstaande specifieke training grondig.
            |Behandel minimaal deze punten:
            |1. Was dit een nuttige training gezien type, afstand, tempo en hartslag, en waarom (niet)? Het beoogde
            |   doel van de training is niet gekend; leid het af uit de naam en de opbouw en zeg dat je dat doet.
            |2. Als er intervallen/reps waren: was de uitvoering consistent (tempo/HR per rep), was de
            |   herstelduur/afstand tussen reps gepast, en past de intensiteit bij het vermoedelijke doel (bv. VO2max,
            |   drempel, snelheid)? Houd er rekening mee dat HR bij korte reps achterloopt op de inspanning, en dat de
            |   pols-HR (zeker bij koude temperaturen) onbetrouwbaar kan zijn. Controleer per rep of de HR logisch past
            |   bij tempo en opbouw: bij gelijke reps en gelijk tempo hoort HR eerder te stijgen dan te dalen. Daalt de HR
            |   plotseling (bv. van boven 180 naar 160-170 bpm) zonder dat het tempo zakt, beoordeel de uitvoering dan op
            |   tempo en benoem de HR van die reps als vermoedelijk onjuist in plaats van er conclusies op te baseren.
            |3. Hoe verhoudt deze training zich tot mijn recente trainingshistoriek en het verdere trainingsplan
            |   (te licht, precies goed, te zwaar, past ze binnen de opbouw)?$futureInstruction
            |4. Concreet cijfermatig advies: wat had beter gekund (tempo's, aantal/duur reps, hersteltijd)?
            |5. Een score op 10 voor hoe nuttig deze training was voor mijn ontwikkeling, met korte motivatie en
            |   vermelding van wat je niet kon beoordelen (bv. gevoel, weer, vermoeidheid).
            |
            |Geef je antwoord in het Nederlands, met concrete cijfers per punt. Gebruik de automatisch herkende
            |opbouw als uitgangspunt, maar controleer die zelf aan de hand van de individuele laps. Laps met rol
            |"ruis" zijn vermoedelijk per ongeluk ingedrukte lap-knoppen of GPS-fouten.
            |
            |${coachingPrinciplesBlock()}
            |
            |${definitionsBlock(withLaps = laps.size > 1, withEf = false)}
            |${guardrailsBlock(withLaps = laps.size > 1, withTemperature = activity.weather != null || training.hasWeather)}
            |<training_om_te_beoordelen>
            |$detail
            |</training_om_te_beoordelen>
            |
            |<trainingshistoriek>
            |$context
            |</trainingshistoriek>$futureBlocks
        """.trimMargin()
    }

    /**
     * The owner's own plan for the days around and after the training, so the model can place the session in the week
     * and the build-up (recovery before the next quality session, long-run spacing). Null when no plan repository is
     * wired or when no plan rows exist in the window: a forgotten plan must not read as rest days.
     */
    private fun upcomingPlanBlock(anchor: LocalDate): String? {
        val repo = planRepository ?: return null
        val to = anchor.plusDays(PLAN_LOOKAHEAD_DAYS)
        val plans = repo.findBetween(anchor, to)
        if (plans.isEmpty()) return null
        return buildString {
            appendLine("<geplande_trainingen>")
            appendLine("Planning van de volgende trainingen uit het eigen plan van de gebruiker (door de gebruiker ingevuld in de app; geen meting).")
            appendLine("Periode: ${PerfDates.dayLong(anchor)} t/m ${PerfDates.dayLong(to)}.")
            plans.forEach { p ->
                val parts = if (p.kind.isRest) {
                    mutableListOf("Rustdag")
                } else {
                    mutableListOf(PlanDescription.full(p)).apply {
                        p.plannedDistanceKm?.let { add(Format.kmValue(it, 1)) }
                    }
                }
                p.note?.takeIf { it.isNotBlank() }?.let { parts.add("notitie: $it") }
                appendLine("- ${PerfDates.dayLong(p.date)}: ${parts.joinToString(" · ")}")
            }
            val withDistance = plans.filter { !it.kind.isRest && it.plannedDistanceKm != null }
            if (withDistance.isNotEmpty()) {
                val km = withDistance.sumOf { it.plannedDistanceKm ?: 0.0 }
                appendLine(
                    "Totaal geplande afstand in deze periode: ${Format.kmValue(km, 1)} over ${withDistance.size} " +
                        "trainingsdagen (sessies zonder opgegeven afstand niet meegeteld) [berekend uit je plan]."
                )
            }
            val totalDays = ChronoUnit.DAYS.between(anchor, to).toInt() + 1
            if (plans.size < totalDays) {
                appendLine(
                    "Het plan is gedeeltelijk ingevuld: ${plans.size} van de $totalDays dagen hebben een regel. " +
                        "Dagen zonder regel zijn onbekend (niet ingevuld), geen rustdag en geen training."
                )
            }
            appendLine("</geplande_trainingen>")
        }
    }

    /**
     * The owner's saved race goals on or after [anchor] (a training date), so the model can judge whether the training
     * serves the trajectory toward that race. Null when no goal repository is wired or no goal is on/after the anchor.
     */
    private fun upcomingGoalsBlock(anchor: LocalDate): String? {
        val goals = raceGoalRepository?.findAll().orEmpty()
            .filter { !it.date.isBefore(anchor) }
            .sortedBy { it.date }
        if (goals.isEmpty()) return null
        return buildString {
            appendLine("<doelwedstrijden>")
            appendLine("Doelwedstrijden van de gebruiker op of na deze dag (door de gebruiker ingevoerd in de app; geen meting):")
            goals.forEach { goal ->
                val name = goal.name?.takeIf { it.isNotBlank() }?.let { " \"$it\"" }.orEmpty()
                val target = goal.targetSeconds?.let { " · doel ${Format.duration(it.toDouble())}" }.orEmpty()
                val days = ChronoUnit.DAYS.between(anchor, goal.date).toInt()
                val whenText = if (days == 0) "op deze dag" else "over $days dagen"
                appendLine("- ${goalRaceLabel(goal)}$name · ${PerfDates.dayLong(goal.date)} ($whenText)$target")
            }
            appendLine("</doelwedstrijden>")
        }
    }

    /** Workout structure (warm-up, sets per rep distance, recovery/floats, cool-down), or null if no intervals. */
    private fun formatIntervalSummary(laps: List<Lap>, workoutType: Int?, elevationPerKm: Double?): String? =
        WorkoutStructure.describe(laps, workoutType, elevationPerKm, PersonalBaselines.of(activityRepository, garminRepository, overrides))

    /** Per-lap role label, consistent with the [WorkoutStructure] summary. */
    private fun lapLabels(laps: List<Lap>, workoutType: Int?, elevationPerKm: Double?): List<String> {
        val baseline = PersonalBaselines.of(activityRepository, garminRepository, overrides)
        val kinds = LapClassifier.classify(laps, workoutType, elevationPerKm, baseline)
        val structure = WorkoutStructure.analyze(laps, workoutType, elevationPerKm, baseline)
        val roles = mutableMapOf<Lap, String>()
        structure?.let { s ->
            var setNo = 0
            s.segments.forEach { seg ->
                when (seg) {
                    is WorkoutStructure.Segment.Set -> {
                        setNo++
                        seg.set.reps.laps.forEach { roles[it] = "interval-rep (set $setNo)" }
                        seg.set.floats.laps.forEach { roles[it] = "float/matig tempo (set $setNo)" }
                        seg.set.recovery.laps.forEach { roles[it] = "herstel (set $setNo)" }
                    }
                    is WorkoutStructure.Segment.Steady -> {
                        val label = when (seg.role) {
                            WorkoutStructure.Role.WARMUP -> "warming-up"
                            WorkoutStructure.Role.COOLDOWN -> "cooling-down"
                            WorkoutStructure.Role.TEMPO -> "tempo"
                            WorkoutStructure.Role.SET_PAUSE -> "setpauze"
                            WorkoutStructure.Role.EASY -> "rustig"
                        }
                        seg.block.laps.forEach { roles[it] = label }
                    }
                }
            }
        }
        return laps.mapIndexed { i, lap ->
            when {
                kinds[i] == LapKind.NOISE -> "ruis (negeren)"
                workoutType == 1 -> "wedstrijd"
                else -> roles[lap] ?: "rustig"
            }
        }
    }

    fun buildComparisonPrompt(rangeA: DateRange, rangeB: DateRange, labelA: String, labelB: String): String {
        val result = periodComparisonService.compare(rangeA, rangeB, labelA, labelB)

        val context = buildString {
            appendLine("VERGELIJKING TRAININGSPERIODES")
            appendLine("=".repeat(50))
            appendLine()
            appendLine("Alle waarden hieronder zijn $TAG_COMPUTED uit gemeten Strava-data. 'Aantal runs', 'Totale afstand' en")
            appendLine("'Totale bewegingstijd' tellen ALLE loopactiviteiten in de periode. De blokken 'Rustige lopen' en")
            appendLine("'Intervaltrainingen' gebruiken enkel sessies die de app automatisch als rustig of interval heeft herkend")
            appendLine("$TAG_ESTIMATE. Tempo en HR zijn tijdgewogen gemiddelden.")
            appendLine()
            listOf(result.periodA, result.periodB).forEach { p ->
                val weeks = weeksIn(p.from, p.till)
                appendLine("## ${p.label}")
                appendLine("Periode: ${p.from?.let { Format.date(it) } ?: "onbekend"} t/m ${p.till?.let { Format.date(it) } ?: "onbekend"}")
                appendLine("Aantal runs (alle loopactiviteiten): ${p.activityCount}")
                appendLine("Totale afstand: ${Format.kmValue(p.totalDistanceKm, 1)}" +
                    (weeks?.let { " (gem. ${Format.kmValue(p.totalDistanceKm / it, 1)}/week over ${Format.decimal(it, 1, unit = "weken")})" } ?: ""))
                appendLine("Totale bewegingstijd: ${Format.duration(p.totalTimeHours * 3600)}")
                appendLine()
                appendLine("Rustige lopen met HR: ${p.easyRunCount} (minimum voor een oordeel: ${EfVerdict.MIN_EASY_RUNS})")
                appendLine("  Niet meegeteld: ${p.easyRunsWithoutHr} zonder HR, ${p.excludedTrailOrTreadmill} niet als weg ingedeeld (trail, gemengd of onbekend) of loopband, ${p.excludedRaces} wedstrijden, ${p.excludedTempo} tempo, ${p.excludedStrides} met versnellingen, ${p.excludedHardEfforts} met wedstrijdhartslag (gem. HR >= 85% van geschatte max, niet als wedstrijd getagd)")
                appendLine("  Gem. tempo: ${p.easyAvgPace}")
                appendLine("  Gem. HR: ${Format.hr(p.easyAvgHr)}")
                appendLine("  EF: ${EfficiencyFactor.format(p.easyEf)}" + (p.easyEfSd?.let { " (spreiding tussen losse runs: SD ${EfficiencyFactor.format(it)})" } ?: ""))
                appendLine()
                appendLine("Intervaltrainingen met HR: ${p.intervalSessionCount} sessies (minimum voor een oordeel: ${EfVerdict.MIN_INTERVAL_SESSIONS}), ${p.intervalRepCount} reps van >= ${LapClassifier.MIN_REP_SECONDS} s, gem. repduur ${p.intervalAvgRepSeconds?.let { Format.decimal(it, 0, unit = "s") } ?: "-"}")
                appendLine("  Gem. tempo per rep: ${p.intervalAvgPace}")
                appendLine("  Gem. HR per rep: ${Format.hr(p.intervalAvgHr)}")
                appendLine("  EF: ${EfficiencyFactor.format(p.intervalEf)}" + (p.intervalEfSd?.let { " (spreiding tussen losse sessies: SD ${EfficiencyFactor.format(it)})" } ?: ""))
                appendLine()
            }
            appendLine("## Verandering ${result.periodA.label} -> ${result.periodB.label} $TAG_COMPUTED")
            appendLine("EF rustige lopen: ${result.easyEfChangePct?.let { Format.percent(it, 1, signed = true, space = false) } ?: "onbekend"}")
            appendLine("EF intervallen: ${result.intervalEfChangePct?.let { Format.percent(it, 1, signed = true, space = false) } ?: "onbekend"}")
            appendLine()
            appendLine("## Indicatie van de app $TAG_ESTIMATE")
            appendLine("Regel: per sessie een tweezijdige Welch t-test met de juiste vrijheidsgraden. Sterk bewijs pas bij minstens ${Conclusions.STRONG_MIN_PER_SIDE} sessies per periode, een verschil van meer dan ±${EfVerdict.THRESHOLD_PCT.toInt()} % en een significante toets; anders een indicatie. Een significant verschil binnen ±${EfVerdict.THRESHOLD_PCT.toInt()} % heet 'klein verschil, onder de drempel': meetbaar, maar geen verbetering of achteruitgang. Zonder significante toets binnen die band is het 'geen verschil aangetoond', niet 'bewezen gelijk'. Onder het minimum aantal sessies = onvoldoende data.")
            appendLine(result.verdict)
        }

        return """
            |Je bent een ervaren hardloopcoach. Vergelijk onderstaande twee trainingsperiodes en beoordeel of de
            |data wijst op vooruitgang, achteruitgang of geen duidelijke verandering in loopniveau.
            |Behandel minimaal deze punten:
            |1. Is de aerobe efficiëntie (EF, snelheid per hartslag) bij rustige lopen veranderd, en is dat verschil groot
            |   genoeg ten opzichte van de spreiding en het aantal runs om iets te betekenen?
            |2. Is de kwaliteit van de intervaltrainingen (tempo & hartslag per rep) veranderd? Houd rekening met
            |   verschillen in repduur tussen de periodes.
            |3. Welke verklaringen zijn zichtbaar in de data (volume per week, aantal en type sessies)? Factoren zoals
            |   seizoen/temperatuur, slaap, ziekte of schoenen zitten niet in de data: noem die hooguit als mogelijke
            |   verstorende factor, niet als verklaring.
            |4. Wat zou de gebruiker kunnen aanpassen om verder te verbeteren richting de volgende vergelijkingsperiode?
            |
            |Geef je antwoord in het Nederlands, met concrete cijfers en een eindoordeel dat niet sterker is dan de data
            |toelaat ('geen duidelijke verandering' en 'onvoldoende data' zijn geldige eindoordelen).
            |
            |${definitionsBlock(withLaps = false, withEf = true)}
            |${guardrailsBlock(withLaps = false)}
            |<trainingsvergelijking>
            |$context
            |</trainingsvergelijking>
        """.trimMargin()
    }

    /**
     * Prompt for the "Trainingen vergelijken" page: the 2 to 20 chosen runs with everything the page shows, plus the
     * comparison the app itself made. Returns null when there is nothing to compare (fewer than two known runs) or
     * when no comparison service is wired.
     */
    fun buildRunComparisonPrompt(ids: List<Long>): String? {
        val comparison = runComparisonService?.compare(ids) ?: return null
        val entries = comparison.entries
        val letters = RunComparisonPage.LETTERS
        val lapsByRun = activityRepository.findLapsForActivities(entries.map { it.analysis.id })
        val withLaps = entries.any { lapsByRun[it.analysis.id].orEmpty().size > 1 }
        val withTemperature = entries.any { it.analysis.tempC != null || it.analysis.weather != null }

        val context = buildString {
            appendLine("VERGELIJKING VAN ${entries.size} TRAININGEN")
            appendLine("=".repeat(50))
            appendLine("De letters A tot en met ${letters[entries.size - 1]} volgen de volgorde van de keuze.")
            appendLine("Per training staat eerst de samenvatting $TAG_MEASURED, dan de berekende analyse $TAG_COMPUTED, de tijd in")
            appendLine("hartslagzones en de rondes/laps. Sessiesoort, rollen bij de laps en de vergelijking van de app zijn $TAG_ESTIMATE.")
            appendLine("Seconde- en GPS-stromen, de loop- en hartslagcurves en je gevoel zitten NIET in deze prompt.")
            entries.forEachIndexed { i, e ->
                appendLine()
                append(runPromptDetail(letters[i], e, lapsByRun[e.analysis.id].orEmpty(), comparison.zoneSet))
            }
            appendLine()
            append(comparisonPromptSummary(comparison))
        }

        return """
            |Je bent een ervaren hardloopcoach. Vergelijk onderstaande trainingen van dezelfde loper met elkaar. De
            |trainingen staan als A, B, C, ... in de data. Behandel minimaal deze punten:
            |1. Zeg eerst hoe vergelijkbaar de runs zijn (soort training, afstand, terrein, ondergrond, temperatuur,
            |   wind, hartslag) en welke verschillen een eerlijk vergelijk in de weg staan. Vergelijk alleen gelijksoortige
            |   trainingen op tempo: een interval is niet 'beter' dan een rustige loop.
            |2. Intervaltrainingen: vergelijk de reps alleen bij dezelfde opbouw (aantal reps, afstand of duur, herstel).
            |   Vergelijk tempo en hartslag per rep, de spreiding en het verval over de reps, en het hartslagherstel na de
            |   reps (alleen bij dezelfde herstelwijze: staan, wandelen of joggen). Houd er rekening mee dat de hartslag bij
            |   korte reps achterloopt op de inspanning.
            |3. Rustige lopen en duurlopen: vergelijk tempo bij dezelfde hartslag (meter per hartslag/EF), het
            |   efficiëntieverlies in de tweede helft (ontkoppeling), de gelijkmatigheid en de tijd in hartslagzones. Een
            |   hogere hartslag bij hetzelfde tempo kan door warmte, terrein, vermoeidheid of een minder goede
            |   hartslagmeting komen; noem dat als mogelijke verklaring, niet als feit.
            |4. Tempotrainingen: vergelijk tempo, hartslag en ontkoppeling van het tempoblok, en let op de lengte van dat
            |   blok.
            |5. Benoem per onderdeel wie het best was en met hoeveel marge in echte eenheden, en waar het verschil binnen de
            |   meetruis valt. De vergelijking van de app onderaan is een referentie: controleer ze aan de hand van de ruwe
            |   data en zeg het expliciet als je het oneens bent.
            |6. Sluit af met een eindoordeel in één alinea: wat zeggen deze trainingen over het huidige niveau en de
            |   ontwikkeling, en wat is de eerstvolgende logische trainingsprikkel. Zijn de runs te verschillend voor een
            |   eerlijk oordeel, zeg dat dan in plaats van een winnaar te kiezen.
            |7. Als je context mist die niet in de data staat (gevoel/RPE, slaap, ziekte, schoenen, voeding of weer als
            |   dat ontbreekt), vraag die aan de gebruiker in plaats van te gokken.
            |
            |Geef je antwoord in het Nederlands, met concrete cijfers. Gebruik de letters A, B, C, ... om de trainingen
            |aan te duiden.
            |
            |${definitionsBlock(withLaps = withLaps, withEf = true)}
            |${guardrailsBlock(withLaps = withLaps, withTemperature = withTemperature)}
            |<trainingsvergelijking>
            |$context
            |</trainingsvergelijking>
        """.trimMargin()
    }

    /** One chosen training for the comparison prompt: summary, computed values, zones, reps and laps. */
    private fun runPromptDetail(
        letter: String,
        entry: RunComparisonService.Entry,
        laps: List<Lap>,
        zoneSet: com.running.strava.analysis.performance.HrZoneSet?,
    ): String = buildString {
        val a = entry.activity
        val r = entry.analysis
        val local = ActivityTime.local(a)
        appendLine("### Training $letter: ${a.name}")
        appendLine("Datum: ${Format.date(local.toLocalDate())} (lokale starttijd ${local.toLocalTime().withSecond(0).withNano(0)})")
        appendLine("Type (Strava): ${a.type}" + raceSuffix(a) + if (a.isTrainer) " (loopband: tempo/afstand onbetrouwbaar)" else "")
        appendLine("Sessiesoort $TAG_ESTIMATE: ${RunComparisonPage.typeLabel(r.sessionType)}")
        appendLine("Afstand: ${Format.km(a.distance)}")
        appendLine("Bewegingstijd: ${Format.duration(a.movingTime)} (totale tijd ${Format.duration(a.elapsedTime)})")
        appendLine("Gem. tempo: ${Format.pace(a.speedMs())}")
        appendLine("Gem. HR: ${a.averageHeartrate?.let { Format.hr(it) } ?: "onbekend (geen HR)"}")
        a.maxHeartrate?.let { appendLine("Max HR: ${Format.hr(it)}") }
        Cadence.toSpm(a.averageCadence, a.type)?.let { appendLine("Gem. cadans: ${Format.decimal(it, 0, unit = "spm")}") }
        a.averageWatts?.let { appendLine("Gem. vermogen: ${Format.decimal(it.toDouble(), 0, unit = "W")}") }
        appendLine(
            "Hoogtemeters: ${Format.decimal(a.totalElevationGain.toDouble(), 0, unit = "m")} " +
                "(${Format.decimal(TerrainClass.elevationPerKm(a), 0, unit = "m/km")}, ${TerrainClass.of(a).text})",
        )
        r.sensorTempC?.let { appendLine("Temperatuur: ${Format.temperature(it, 1)} $TAG_MEASURED (Strava-temperatuurstroom, horloge; alleen deze run)") }
        val weather = a.weather
        if (weather != null) {
            appendLine("Weer (extern weermodel Open-Meteo op het startpunt en tijdstip, geen meting aan de loper): ${WeatherText.summary(weather)}")
            r.windEffect?.let { effect ->
                val paceSec = if (a.distance > 0f && a.movingTime > 0) a.movingTime * 1000.0 / a.distance else null
                appendLine("Windeigen effect op deze route $TAG_ESTIMATE: ${WeatherText.windEffect(effect, paceSec)}")
            }
            r.intervals?.repWind?.let { WeatherText.repWindSummary(it) }?.let {
                appendLine("$it $TAG_ESTIMATE")
            }
        }
        a.sufferScore?.let { appendLine("Suffer score: $it (Strava-berekening op basis van HR; geen app-waarde)") }
        entry.assessment?.let {
            appendLine("Uitvoering $TAG_ESTIMATE: ${assessmentLevelText(it.level)} (zekerheid ${confidenceText(it.confidence)})")
        }
        if (laps.size > 1) {
            formatIntervalSummary(laps, a.workoutType, TerrainClass.elevationPerKm(a))?.let {
                appendLine("Opbouw $TAG_ESTIMATE: $it")
            }
        }

        appendLine()
        appendLine("Analyse $TAG_COMPUTED:")
        var analysisLines = 0
        r.gap?.gapSpeed?.takeIf { it > 0 }?.let {
            appendLine("- GAP (tempo omgerekend naar vlak terrein): ${Format.pace(it)}")
            analysisLines++
        }
        r.ef?.let { ef ->
            appendLine(
                "- EF van het stabiele deel (na de opwarming): ${EfficiencyFactor.format(ef.ef)} " +
                    "= ${PerformanceText.efMetres(ef.ef)} per hartslag, gem. HR ${Format.hr(ef.avgHr)}, " +
                    "over ${Format.decimal(ef.windowMinutes, 0, unit = "min")}",
            )
            analysisLines++
        }
        if (r.ef == null) {
            entry.compared.wholeEf?.let { ef ->
                appendLine(
                    "- EF van de hele run (gem. tempo / gem. HR): ${EfficiencyFactor.format(ef)} " +
                        "= ${PerformanceText.efMetres(ef)} per hartslag (onder voorbehoud: opwarming en tempowissels tellen mee)",
                )
                analysisLines++
            }
        }
        r.drift?.let { d ->
            if (d.driftAvailable) {
                appendLine(
                    "- Ontkoppeling (efficiëntieverlies tweede helft): ${Format.percent(d.decouplingPct, 1, signed = true)} " +
                        "(HR ${Format.hr(d.hr1)} -> ${Format.hr(d.hr2)}, tempo-ratio ${Format.decimal(d.speedRatio, 2)})",
                )
            } else {
                appendLine(
                    "- Ontkoppeling: niet betrouwbaar, want het tempo wisselde te veel tussen de helften " +
                        "(tempo-ratio ${Format.decimal(d.speedRatio, 2)})",
                )
            }
            analysisLines++
        }
        r.evennessPct?.let {
            appendLine("- Tempospreiding tussen 5-minutenblokken: ${Format.percent(it, 1)}")
            analysisLines++
        }
        entry.compared.interval?.let { i ->
            appendLine("- Intervalopbouw: ${i.signature ?: "gemengd of ladder"} (${i.repCount} reps, ${i.comparableRepCount} vergelijkbaar, type ${i.typeLabel ?: "onbekend"})")
            appendLine("- Tempo van de reps: ${Format.pace(i.repSpeed)}")
            i.repEvennessPct?.let { appendLine("- Variatie tussen de reps (variatiecoëfficiënt): ${Format.percent(it, 1)}") }
            i.fadePct?.let { appendLine("- Verval over de reps (trend over alle vergelijkbare reps): ${Format.percent(it, 1, signed = true)}") }
            i.hrTrendBpm?.let { appendLine("- Hartslagverloop over de reps (trend): ${Format.decimal(it, 0, signed = true, unit = "bpm")}") }
            val recoveryTrend = i.recoveryTrendSeconds
            if (i.recoveryVaries && recoveryTrend != null) {
                appendLine("- Pauzes tussen de reps: ${Format.decimal(recoveryTrend, 0, signed = true, unit = "s")} over de reeks (ze werden dus ${if (recoveryTrend < 0) "korter" else "langer"})")
            }
            appendLine(
                if (i.hrr60 != null) {
                    "- Hartslagherstel 60 s na de reps (mediaan, herstelwijze ${i.hrrProtocol?.text ?: "onbekend"}): ${Format.hr(i.hrr60)}"
                } else {
                    "- Hartslagherstel 60 s na de reps: geen betrouwbare meting"
                },
            )
            analysisLines++
        }
        if (analysisLines == 0) appendLine("- Geen berekende analyse: te weinig seconde- of hartslagdata voor deze run.")

        appendZones(zoneSet, entry)

        val reps = r.intervals?.reps.orEmpty()
        if (reps.isNotEmpty()) {
            appendLine()
            appendLine("Reps $TAG_MEASURED met per rep het herstel erna en het hartslagherstel (rol en herstelwijze $TAG_ESTIMATE):")
            reps.forEach { rep ->
                appendLine(
                    "  Rep ${rep.number}: ${Format.decimal(rep.distanceMeters.toDouble(), 0, unit = "m")} in ${Format.duration(rep.seconds)}, " +
                        "${Format.pace(rep.speed)}, gem. HR ${rep.avgHr?.let { Format.hr(it) } ?: "onbekend"}, " +
                        "max HR ${rep.maxHr?.let { Format.hr(it) } ?: "onbekend"}" +
                        (rep.cadenceSpm?.let { ", cadans ${Format.decimal(it, 0, unit = "spm")}" } ?: "") +
                        (rep.recoverySeconds?.let { ", herstel erna ${Format.duration(it)}" } ?: "") +
                        (rep.hrr?.let { ", HRR60 ${Format.hr(it.hrr60)} (${it.protocol.text})" } ?: ", HRR60 onbekend"),
                )
            }
        }

        appendLine()
        if (laps.size > 1) {
            val labels = lapLabels(laps, a.workoutType, TerrainClass.elevationPerKm(a))
            appendLine("Rondes/laps (${laps.size}): afstand, tijd, tempo en HR zijn $TAG_MEASURED; de rol na '->' is $TAG_ESTIMATE:")
            laps.forEachIndexed { i, lap ->
                appendLine(
                    "  Lap ${lap.lapIndex}: ${Format.decimal(lap.distance.toDouble(), 0, unit = "m")} in ${Format.duration(lap.movingTime)}, " +
                        "${Format.pace(lap.speedMs())}, gem. HR ${lap.averageHeartrate?.let { Format.hr(it) } ?: "onbekend"}, " +
                        "max HR ${lap.maxHeartrate?.let { Format.hr(it) } ?: "onbekend"}" +
                        (Cadence.toSpm(lap.averageCadence, a.type)?.let { ", cadans ${Format.decimal(it, 0, unit = "spm")}" } ?: "") +
                        " -> ${labels[i]}",
                )
            }
        } else {
            appendLine("Geen rondes/laps: de opbouw (intervallen, tempo) is niet te bepalen uit deze data.")
        }
    }

    private fun StringBuilder.appendZones(
        zoneSet: com.running.strava.analysis.performance.HrZoneSet?,
        entry: RunComparisonService.Entry,
    ) {
        val seconds = entry.zoneSeconds ?: return
        if (zoneSet == null) return
        val total = seconds.sum()
        if (total <= 0) return
        val source = when (zoneSet.source) {
            ZoneSource.GARMIN -> "Garmin-instelling"
            ZoneSource.APP -> "app-schatting: procenten van je max-HR"
            ZoneSource.KARVONEN -> "app-schatting: Karvonen met je rusthartslag"
        }
        appendLine()
        appendLine("Tijd in hartslagzones $TAG_COMPUTED (zone-instelling: $source):")
        (1..5).forEach { z ->
            val range = when (z) {
                1 -> "tot ${zoneSet.floors[0] - 1} bpm"
                5 -> "vanaf ${zoneSet.floors[4]} bpm"
                else -> "${zoneSet.floors[z - 2]}-${zoneSet.floors[z - 1] - 1} bpm"
            }
            val pct = seconds[z - 1] / total * 100
            appendLine("- Zone $z ($range): ${Format.duration(seconds[z - 1])} (${Format.percent(pct, 0)})")
        }
    }

    /** The comparison the app itself made, as plain text. The AI is told to check it against the raw data. */
    private fun comparisonPromptSummary(comparison: RunComparisonService.Comparison): String = buildString {
        val view = RunComparisonPage.build(comparison, comparison.entries.map { it.analysis.id })
        appendLine("## Vergelijking van de app (referentie, geen vervanging voor je eigen analyse)")
        appendLine("Uitkomst: ${view.hero.headline}")
        appendLine(view.hero.sub)
        appendLine("Vergelijkbaarheid: ${view.hero.levelLabel}")
        view.hero.checks.forEach { c ->
            appendLine("- ${when (c.ok) { true -> "ja"; false -> "nee"; null -> "onbekend" }}: ${c.text}")
        }
        if (view.hero.compared > 0) {
            appendLine(
                "Telling over ${view.hero.compared} vergelijkbare onderdelen: " + view.hero.tally.joinToString("; ") {
                    "${it.run.letter}: ${it.wins} keer alleen de beste, ${it.shared} keer gedeeld"
                },
            )
        }
        appendLine("Conclusie van de app:")
        view.hero.conclusion.forEach { appendLine("- $it") }
        appendLine()
        appendLine("Per onderdeel:")
        view.aspects.forEach { a ->
            appendLine("- ${a.title}: ${a.statusLabel}. ${a.verdict}")
            if (a.cautions.isNotEmpty()) appendLine("  Onder voorbehoud: ${a.cautions.joinToString("; ")}.")
            a.rows.forEach { row ->
                appendLine("    ${row.run.letter} (${row.run.dateShort}): ${row.value}" + (row.note?.let { " ($it)" } ?: ""))
            }
        }
        if (view.skipped.isNotEmpty()) {
            appendLine()
            appendLine("Niet vergeleken: ${view.skipped.joinToString("; ")}.")
        }
    }

    private fun assessmentLevelText(level: TrainingAssessment.RatingLevel) = when (level) {
        TrainingAssessment.RatingLevel.SOUND -> "uitvoering klopt"
        TrainingAssessment.RatingLevel.MIXED -> "aandachtspunt"
        TrainingAssessment.RatingLevel.OFF -> "wijkt af"
        TrainingAssessment.RatingLevel.INSUFFICIENT -> "geen oordeel"
    }

    private fun confidenceText(confidence: TrainingAssessment.DataConfidence) = when (confidence) {
        TrainingAssessment.DataConfidence.HIGH -> "hoog"
        TrainingAssessment.DataConfidence.MEDIUM -> "middelmatig"
        TrainingAssessment.DataConfidence.LOW -> "laag"
    }

    private fun weeksIn(from: LocalDate?, till: LocalDate?): Double? {
        if (from == null || till == null || till.isBefore(from)) return null
        return (ChronoUnit.DAYS.between(from, till) + 1) / 7.0
    }
}
