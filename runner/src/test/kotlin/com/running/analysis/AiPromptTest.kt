package com.running.analysis

import com.running.analysis.Fixtures.run
import com.running.strava.analysis.DateRange
import com.running.strava.domain.Lap
import com.running.plan.PlanRepository
import com.running.race.RaceGoal
import com.running.race.RaceGoalRepository
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import com.running.plan.PlannedForm
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.plan.PlannedStep
import com.running.weather.Weather
import com.running.weather.WeatherCondition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class AiPromptTest {

    private val now = ZonedDateTime.now()

    private fun sixBy800(): List<Lap> {
        val rows = listOf(1000 to 350, 1000 to 345) + (1..6).flatMap { listOf(800 to 180, 200 to 90) } + listOf(1000 to 355)
        return rows.mapIndexed { i, (d, t) ->
            Lap(i.toLong(), null, t, t, now, 0, 0, d.toFloat(), d.toFloat() / t, 0f,
                if (d == 800) 172.4f else 140f, null, 84f, i + 1, 0)
        }
    }

    private fun service(plans: PlanRepository? = null, goals: RaceGoalRepository? = null): Pair<AiAnalysisService, List<com.running.strava.domain.Activity>> {
        // 35 runs so the "last 30" list and the full-history totals differ
        val runs = (1..35).map { run(it.toLong(), now.minusDays(36L - it), 10000.0, 3000, 152.3, maxHr = 180.0) } +
            run(99, now.minusHours(1), 7800.0, 2200, hr = null) +
            run(98, now.minusDays(200), 5000.0, 1500) // outside the 12-week window
        val repo = FakeActivityRepository(runs, laps = mapOf(35L to sixBy800()))
        return AiAnalysisService(repo, PeriodComparisonService(repo), planRepository = plans, raceGoalRepository = goals) to runs
    }

    private fun assertCommonBlocks(p: String) {
        assertTrue(p.contains("<definities_en_eenheden>"), "definitions block")
        assertTrue(p.contains("<werkwijze>"), "guardrails block")
        assertTrue(p.contains("niet bepaalbaar uit deze data"))
        assertTrue(p.contains("[gemeten]") && p.contains("[berekend]") && p.contains("[app-schatting]"))
        assertTrue(
            p.contains("Gemeten feiten") && p.contains("Statistische verbanden") &&
                p.contains("Mogelijke verklaringen") && p.contains("Speculatie"),
            "every prompt asks for the four kinds of statements (improvement plan 3.5)",
        )
        assertFalse(p.contains("rpm"), "cadence must never be labelled rpm")
        assertFalse(p.contains("NaN"))
        assertFalse(Regex("""\d+[.,]\d bpm""").containsMatchIn(p), "HR must be whole bpm")
    }

    @Test
    fun `training context separates recent list from full history and doubles cadence`() {
        val (s, _) = service()
        val ctx = s.buildTrainingContext()
        assertTrue(ctx.contains("## 1. Laatste 30 activiteiten"))
        assertFalse(ctx.contains("VOLLEDIGE historiek"))
        assertTrue(ctx.contains("## 2. Totalen laatste 12 weken [berekend]"))
        assertTrue(ctx.contains("Aantal runs: 36"))               // the 200-day-old run is excluded
        val weekLines = ctx.lines().filter { Regex("""^  \d{2}/\d{2}/\d{4}: \d+,\d km$""").matches(it) }
        assertEquals(12, weekLines.size)
        assertTrue(ctx.contains("Gem. cadans: 168 spm"))          // 84 per foot -> 168
        assertTrue(ctx.contains("Gem. HR: 152 bpm"))              // 152.3 rounded
        assertTrue(ctx.contains("Gem. HR: onbekend (geen HR)"))   // HR-less run
        assertTrue(ctx.contains("Opbouw [app-schatting]: "))
        assertTrue(ctx.contains("Geschatte max. hartslag: 180 bpm"))
        // weighted: 350 km + 7.8 km over 105000 s + 2200 s -> 1000 / (357.8/107200) = 299.6 s -> 5:00
        assertTrue(ctx.contains("Gem. tempo (totale afstand / totale bewegingstijd): 5:00 /km"))
    }

    @Test
    fun `training context includes weather rows so the guardrail matches the prompt content`() {
        val weather = Weather(
            temperatureC = 3.0,
            windSpeedKmh = 18.0,
            windDirectionDeg = 270.0,
            condition = WeatherCondition.RAIN,
        )
        val runs = (1..3).map { i ->
            val run = run(i.toLong(), now.minusDays(4L - i), 10000.0, 3000, 152.3)
            if (i == 3) run.copy(weather = weather) else run
        }
        val repo = FakeActivityRepository(runs)
        val s = AiAnalysisService(repo, PeriodComparisonService(repo))

        val ctx = s.buildTrainingContext()
        assertTrue(
            ctx.contains(
                "Weer (extern weermodel Open-Meteo op het startpunt en tijdstip, geen meting aan de loper): " +
                    "Regenachtig, 3 °C. Wind: 18,0 km/u vanuit W.",
            ),
            ctx,
        )
        val p = s.buildAiPrompt()
        assertTrue(p.contains("Weer per training (temperatuur, gevoelstemperatuur"), p)
        assertFalse(p.contains("Deze data bevat GEEN weer"), p)
    }

    @Test
    fun `general prompt no longer asks for undeterminable conclusions as fact`() {
        val (s, _) = service()
        val p = s.buildAiPrompt()
        assertCommonBlocks(p)
        assertTrue(p.contains("Er is geen lactaatmeting"))
        assertTrue(p.contains("individueel blessurerisico is niet te bepalen"))
        assertTrue(p.contains("GEEN individuele laps"))
        assertFalse(p.contains("Zones die de app gebruikt"))
    }

    @Test
    fun `general prompt includes the app zones and tells the model not to invent its own`() {
        val (_, runs) = service()
        val repo = FakeActivityRepository(runs)
        val garmin = mock(com.running.garmin.spi.GarminRepository::class.java)
        val zones = listOf(
            com.running.garmin.domain.GarminHeartRateZones(
                "RUNNING", "LT", 50, 170, 120, 140, 155, 170, 183, 190,
                com.running.garmin.domain.GarminSource("test", null, "test"),
            ),
        )
        `when`(garmin.findHeartRateZones()).thenReturn(zones)
        val overrides = mock(PhysiologyOverrides::class.java)
        `when`(overrides.zoneMethod()).thenReturn(com.running.physiology.ZoneMethod.GARMIN)
        val props = com.running.config.GarminProperties()
        val clock = java.time.Clock.systemUTC()
        val perf = PerformanceService(repo, garmin, props, clock, overrides)
        val physiology = PhysiologyService(repo, garmin, overrides, perf, clock)
        val ai = AiAnalysisService(
            repo, PeriodComparisonService(repo), garminRepository = garmin, overrides = overrides,
            physiologyService = physiology,
        )
        val p = ai.buildAiPrompt()
        assertEquals(1, Regex("Zones die de app gebruikt").findAll(p).count(), "zones block appears once")
        assertTrue(p.contains("Zones die de app gebruikt (zelfde bron als de fysiologie-pagina):"))
        assertTrue(p.contains("- Hartslagzones"), p)
        assertTrue(p.contains("- Tempozones"), p)
        assertTrue(p.contains("Garmin-zones"))
        assertTrue(p.contains("Gebruik voor hartslag- en tempo-advies de zones die de app hieronder gebruikt (verzin geen eigen zones)."))
        assertTrue(p.indexOf("Zones die de app gebruikt") < p.indexOf("<trainingshistoriek>"))
    }

    private class MemoryPlans(private val rows: List<PlannedSession>) : PlanRepository {
        override fun findBetween(from: LocalDate, to: LocalDate) =
            rows.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedBy { it.date }

        override fun upsert(plan: PlannedSession): PlannedSession = error("not used")
        override fun delete(date: LocalDate) = Unit
    }

    @Test
    fun `next training prompt includes the upcoming plan with dates`() {
        val plans = MemoryPlans(
            listOf(
                PlannedSession(1, LocalDate.parse("2026-12-26"), PlannedKind.LONG, 22.0, "duurloop in marathonplan"),
                PlannedSession(2, LocalDate.parse("2026-12-28"), PlannedKind.REST, null, null),
                PlannedSession(
                    3, LocalDate.parse("2026-12-30"), PlannedKind.INTERVAL, 10.0, null,
                    form = PlannedForm.INTERVAL_MEDIUM,
                    steps = listOf(PlannedStep(6, 800.0, 235.0, 245.0, 90)),
                ),
                // outside the 21-day window
                PlannedSession(4, LocalDate.parse("2027-02-01"), PlannedKind.TEMPO, 12.0, null),
            ),
        )
        val (s, _) = service(plans)
        val p = s.buildNextTrainingPrompt(
            NextTrainingParams(distanceKm = 22.0, trainingType = "Lange duurloop", trainingDate = "2026-12-26"),
        )
        assertTrue(p.contains("<geplande_trainingen>"))
        assertTrue(p.contains("Periode: zaterdag 26 december 2026 t/m zaterdag 16 januari 2027."))
        assertTrue(p.contains("- zaterdag 26 december 2026: lange duurloop · 22,0 km · notitie: duurloop in marathonplan"))
        assertTrue(p.contains("- maandag 28 december 2026: Rustdag"))
        assertTrue(p.contains("- woensdag 30 december 2026: middellange intervallen · 6 × 800 m aan 3:55–4:05/km, pauze 90 s · 10,0 km"))
        assertFalse(p.contains("1 februari 2027"))
        assertTrue(p.contains("Totaal geplande afstand in deze periode: 32,0 km over 2 trainingsdagen"))
        assertTrue(p.contains("Het plan is gedeeltelijk ingevuld: 3 van de 22 dagen hebben een regel."))
        assertTrue(p.contains("Dagen zonder regel zijn onbekend (niet ingevuld), geen rustdag en geen training."))
        assertTrue(p.contains("behandel dagen zonder regel"))
        assertTrue(p.contains("Betrek daarbij de geplande trainingen"))
    }

    @Test
    fun `next training prompt omits the plan block when there are no plan rows`() {
        val (s, _) = service(MemoryPlans(emptyList()))
        val p = s.buildNextTrainingPrompt(NextTrainingParams(trainingDate = "2026-12-26"))
        assertFalse(p.contains("<geplande_trainingen>"))
        assertFalse(p.contains("planning"))
        // with a plan, point 3 refers to the block
        val withPlan = service(
            MemoryPlans(listOf(PlannedSession(1, LocalDate.parse("2026-12-26"), PlannedKind.LONG, 22.0, null))),
        ).first.buildNextTrainingPrompt(NextTrainingParams(trainingDate = "2026-12-26"))
        assertTrue(withPlan.contains("Betrek daarbij de geplande trainingen in <geplande_trainingen>"))
    }

    @Test
    fun `next training prompt takes the next saved race goal unless the user chose one`() {
        val today = LocalDate.now()
        val goals = mock(RaceGoalRepository::class.java)
        `when`(goals.findAll()).thenReturn(
            listOf(
                RaceGoal(1, 21097.5, today.minusDays(10), null, "Voorbije halve"),
                RaceGoal(2, 42195.0, today.plusDays(80), 10800, "Sofico Marathon Gent"),
                RaceGoal(3, 10000.0, today.plusDays(200), null, "Later"),
            ),
        )
        val (s, _) = service(goals = goals)
        val p = s.buildNextTrainingPrompt(NextTrainingParams())
        assertTrue(p.contains("Doelwedstrijd: Marathon"))
        assertTrue(p.contains("Naam wedstrijd: Sofico Marathon Gent"))
        assertTrue(p.contains("Doeltijd: 3:00:00"))
        val chosen = s.buildNextTrainingPrompt(NextTrainingParams(goalRace = "5 km"))
        assertTrue(chosen.contains("Doelwedstrijd: 5 km"))
        assertFalse(chosen.contains("Sofico"))
    }

    @Test
    fun `next training prompt keeps user parameters`() {
        val (s, _) = service()
        val p = s.buildNextTrainingPrompt(NextTrainingParams(distanceKm = 12.0, trainingType = "6x800m", goalTime = "1:45:00", notes = "zware benen"))
        assertCommonBlocks(p)
        assertTrue(p.contains("Geplande training: 12,0 km"))
        assertTrue(p.contains("Type training (uit schema): 6x800m"))
        assertTrue(p.contains("Doeltijd: 1:45:00"))
        assertTrue(p.contains("Extra context/opmerkingen: zware benen"))
    }

    @Test
    fun `next training prompt steers to performance coaching within the evidence rules`() {
        val (s, _) = service()
        val p = s.buildNextTrainingPrompt(NextTrainingParams(distanceKm = 22.0, trainingType = "lange duurloop", goalRace = "Marathon"))
        assertTrue(p.contains("<coachingsprincipes>"))
        assertTrue(p.contains("prestatieontwikkeling richting de doelwedstrijd, niet vanuit maximale risicobeperking"))
        assertTrue(p.contains("verantwoord uitvoerbaar lijkt"))
        assertTrue(p.contains("optimaal bijdraagt aan de doelstelling"))
        assertTrue(p.contains("aanpassing noodzakelijk lijkt op basis van concrete aanwijzingen"))
        assertTrue(p.contains("Adviseer niet standaard een lager tempo, kortere afstand of extra rust"))
        assertTrue(p.contains("prestatiegerichte hardloopcoach"))
        // honesty rules stay in place
        assertTrue(p.contains("<werkwijze>"))
        assertTrue(p.contains("verzin geen cijfers"))
    }

    @Test
    fun `rating prompt includes the upcoming plan anchored on the training date`() {
        val (probe, runs) = service()
        val day = com.running.strava.analysis.ActivityTime.localDate(runs.first { it.id == 35L })
        val plans = MemoryPlans(
            listOf(
                PlannedSession(1, day, PlannedKind.INTERVAL, 10.0, null, form = PlannedForm.INTERVAL_MEDIUM,
                    steps = listOf(PlannedStep(6, 800.0, 235.0, 245.0, 90))),
                PlannedSession(2, day.plusDays(1), PlannedKind.REST, null, null),
                PlannedSession(3, day.plusDays(AiAnalysisService.PLAN_LOOKAHEAD_DAYS), PlannedKind.LONG, 22.0, "lange duurloop"),
                PlannedSession(4, day.plusDays(AiAnalysisService.PLAN_LOOKAHEAD_DAYS + 1), PlannedKind.TEMPO, 12.0, null),
            ),
        )
        val p = service(plans).first.buildActivityRatingPrompt(35)!!
        val dayText = com.running.analysis.PerfDates.dayLong(day)
        val endText = com.running.analysis.PerfDates.dayLong(day.plusDays(AiAnalysisService.PLAN_LOOKAHEAD_DAYS))
        assertTrue(p.contains("<geplande_trainingen>"))
        assertTrue(p.contains("Periode: $dayText t/m $endText."))
        assertTrue(p.contains("- $dayText: middellange intervallen · 6 × 800 m aan 3:55–4:05/km, pauze 90 s · 10,0 km"))
        assertTrue(p.contains("- ${com.running.analysis.PerfDates.dayLong(day.plusDays(1))}: Rustdag"))
        assertTrue(p.contains("Totaal geplande afstand in deze periode: 32,0 km over 2 trainingsdagen"))
        assertTrue(p.contains("Het plan is gedeeltelijk ingevuld: 3 van de 22 dagen hebben een regel."))
        assertFalse(p.contains(com.running.analysis.PerfDates.dayLong(day.plusDays(AiAnalysisService.PLAN_LOOKAHEAD_DAYS + 1))))
        assertTrue(p.contains("Betrek daarbij de geplande trainingen in <geplande_trainingen>"))
        assertTrue(p.contains("Verzin geen trainingen of datums die niet in"))
        assertTrue(p.contains("behandel dagen zonder regel niet als rustdag"))

        // without plan rows the block and the instruction are omitted
        val none = service(MemoryPlans(emptyList())).first.buildActivityRatingPrompt(35)!!
        assertFalse(none.contains("<geplande_trainingen>"))
        assertFalse(none.contains("Betrek daarbij de geplande trainingen"))
    }

    @Test
    fun `rating prompt includes race goals on or after the training date`() {
        val (probe, runs) = service()
        val day = com.running.strava.analysis.ActivityTime.localDate(runs.first { it.id == 35L })
        val goals = mock(RaceGoalRepository::class.java)
        `when`(goals.findAll()).thenReturn(
            listOf(
                RaceGoal(1, 21097.5, day.minusDays(1), null, "Voorbije halve"),
                RaceGoal(2, 10000.0, day, null, "Wedstrijd op de dag zelf"),
                RaceGoal(3, 42195.0, day.plusDays(80), 10800, "Sofico Marathon Gent"),
            ),
        )
        val p = service(goals = goals).first.buildActivityRatingPrompt(35)!!
        assertTrue(p.contains("<doelwedstrijden>"))
        assertTrue(p.contains("- 10 km \"Wedstrijd op de dag zelf\" · ${com.running.analysis.PerfDates.dayLong(day)} (op deze dag)"))
        assertTrue(p.contains("- Marathon \"Sofico Marathon Gent\" · ${com.running.analysis.PerfDates.dayLong(day.plusDays(80))} (over 80 dagen) · doel 3:00:00"))
        assertFalse(p.contains("Voorbije halve"))
        assertTrue(p.contains("Betrek ook de doelwedstrijden in <doelwedstrijden>"))
        assertFalse(p.contains("<geplande_trainingen>"))

        val none = service(goals = mock(RaceGoalRepository::class.java)).first.buildActivityRatingPrompt(35)!!
        assertFalse(none.contains("<doelwedstrijden>"))
        assertFalse(none.contains("Betrek ook de doelwedstrijden"))
    }

    @Test
    fun `rating prompt uses the same performance coaching principles`() {
        val (s, _) = service()
        val p = s.buildActivityRatingPrompt(35)!!
        assertTrue(p.contains("<coachingsprincipes>"))
        assertTrue(p.contains("prestatieontwikkeling richting de doelwedstrijd, niet vanuit maximale risicobeperking"))
        assertTrue(p.contains("niet alsof ze achteraf 'veiliger' of voorzichtiger had gemoeten"))
        // honesty rules stay in place
        assertTrue(p.contains("<werkwijze>"))
        assertTrue(p.contains("verzin geen cijfers"))
    }

    @Test
    fun `rating prompt tells the model not to blindly trust heart rate`() {
        val (s, _) = service()
        val p = s.buildActivityRatingPrompt(35)!!
        assertTrue(p.contains("Betrouwbaarheid van hartslag"))
        assertTrue(p.contains("Vertrouw de hartslagmeting niet blind"))
        assertTrue(p.contains("optische polssensor"))
        assertTrue(p.contains("koude temperaturen in de winter"))
        assertTrue(p.contains("eerder een stijgende HR"))
        assertTrue(p.contains("160-170 bpm"))
        assertTrue(p.contains("vermoedelijk onjuist"))
    }

    @Test
    fun `rating prompt lists raw laps with estimated roles`() {
        val (s, _) = service()
        val p = s.buildActivityRatingPrompt(35)!!
        assertCommonBlocks(p)
        assertTrue(p.contains("Controleer de automatisch herkende opbouw zelf aan de hand van de individuele laps"))
        assertTrue(p.contains("Lap 3: 800 m in 3:00, 3:45 /km, gem. HR 172 bpm -> interval-rep (set 1)"), p)
        assertTrue(p.contains("-> herstel (set 1)"))
        assertNull(s.buildActivityRatingPrompt(12345))
        val noLaps = s.buildActivityRatingPrompt(1)!!
        assertTrue(noLaps.contains("niet te bepalen uit deze data"))
        assertFalse(noLaps.contains("Controleer de automatisch herkende opbouw zelf"))
    }

    @Test
    fun `comparison prompt defines EF, shows minimums and has no 150 bpm reference`() {
        val (s, _) = service()
        val rangeA = DateRange(LocalDate.now().minusDays(40), LocalDate.now().minusDays(20))
        val rangeB = DateRange(LocalDate.now().minusDays(19), LocalDate.now())
        val p = s.buildComparisonPrompt(rangeA, rangeB, "Periode A", "Periode B")
        assertCommonBlocks(p)
        assertTrue(p.contains("Efficiëntiefactor (EF) [berekend]"))
        assertTrue(p.contains("minimum voor een oordeel: 5"))
        assertTrue(p.contains("minimum voor een oordeel: 3"))
        assertTrue(p.contains("km/week over 3,0 weken"))  // 21 days inclusive
        assertFalse(p.contains("150 bpm"))
        assertTrue(
            p.contains("Periode: ${com.running.strava.analysis.Format.date(rangeA.from)} t/m ${com.running.strava.analysis.Format.date(rangeA.till)}"),
            p,
        )
        assertTrue(
            p.contains("Periode: ${com.running.strava.analysis.Format.date(rangeB.from)} t/m ${com.running.strava.analysis.Format.date(rangeB.till)}"),
            p,
        )
    }

    @Test
    fun `a page prompt is wrapped in the same blocks and names the page`() {
        val (s, _) = service()
        val p = s.wrapPagePrompt("Belasting", "Kerncijfers: acuut 120.", withRecovery = true)
        assertCommonBlocks(p)
        assertTrue(p.contains("pagina \"Belasting\""))
        assertTrue(p.contains("<paginacontext>") && p.contains("</paginacontext>"))
        assertTrue(p.contains("Kerncijfers: acuut 120."))
        assertTrue(p.contains("<vraag>"), "the panel appends its question between <vraag> tags")
    }

    @Test
    fun `every page key resolves and unknown keys do not`() {
        assertEquals(PromptPage.LOAD, PromptPage.of("load"))
        assertEquals(PromptPage.ACTIVITY, PromptPage.of(" Activity "))
        assertEquals(PromptPage.SLEEP, PromptPage.of("sleep"))
        assertNull(PromptPage.of("bestaat-niet"))
        assertNull(PromptPage.of(null))
    }

    @Test
    fun `empty history gives a Dutch no-data message`() {
        val s = AiAnalysisService(FakeActivityRepository(emptyList()), PeriodComparisonService(FakeActivityRepository(emptyList())))
        assertEquals(AiAnalysisService.NO_DATA, s.buildAiPrompt())
    }
}

class AiPromptRecoveryGuardrailTest {
    private val now = ZonedDateTime.now()
    private val runs = (1..5).map { com.running.analysis.Fixtures.run(it.toLong(), now.minusDays(10L - it), 10000.0, 3000, 150.0) }
    private val repo = FakeActivityRepository(runs)

    private class EmptyRepo : com.running.garmin.spi.GarminRepository by org.mockito.Mockito.mock(com.running.garmin.spi.GarminRepository::class.java) {
        override fun findHrv(from: LocalDate, to: LocalDate) = emptyList<com.running.garmin.domain.GarminHrvDay>()
        override fun findSleep(from: LocalDate, to: LocalDate) = emptyList<com.running.garmin.domain.GarminSleepDay>()
        override fun findRestingHr(from: LocalDate, to: LocalDate) = emptyList<com.running.garmin.domain.GarminRestingHrDay>()
        override fun findBodyBattery(from: LocalDate, to: LocalDate) = emptyList<com.running.garmin.domain.GarminBodyBatteryDay>()
        override fun findBodyBatterySamples(fromMs: Long, toMs: Long) = emptyList<com.running.garmin.domain.GarminBodyBatterySample>()
        override fun findStress(from: LocalDate, to: LocalDate) = emptyList<com.running.garmin.domain.GarminStressDay>()
    }

    private fun recoveryService(): RecoveryService {
        val tokens = org.mockito.Mockito.mock(com.running.analysis.PhysiologyOverrides::class.java)
        org.mockito.Mockito.`when`(tokens.restingHr()).thenReturn(null)
        return RecoveryService(EmptyRepo(), tokens, com.running.config.GarminProperties(), java.time.Clock.systemUTC())
    }

    @Test
    fun `default prompt keeps the original guardrail and has no recovery block`() {
        val s = AiAnalysisService(repo, PeriodComparisonService(repo), recoveryService())
        val p = s.buildAiPrompt()
        assertTrue(p.contains("Deze data bevat GEEN weer, slaap, HRV, rusthartslag, ziekte, pijn/klachten,"))
        assertTrue(p.contains("Rusthartslag: niet beschikbaar"))
        assertFalse(p.contains("<herstel"))
        assertEquals(p, AiAnalysisService(repo, PeriodComparisonService(repo)).buildAiPrompt())
    }

    @Test
    fun `recovery block on request switches the guardrail`() {
        val s = AiAnalysisService(repo, PeriodComparisonService(repo), recoveryService())
        val p = s.buildAiPrompt(includeRecovery = true)
        assertTrue(p.contains("<herstel algoritme=\"recovery-v3\""))
        assertFalse(p.contains("Deze data bevat GEEN weer, slaap, HRV, rusthartslag"))
        assertTrue(p.contains("Deze data bevat GEEN weer, ziekte, pijn/klachten,"))
        assertTrue(p.contains("niet bepaalbaar uit deze data"))
        assertTrue(p.contains("Garmin-schattingen"))
        assertFalse(p.contains("Rusthartslag: niet beschikbaar"))
    }

    @Test
    fun `other prompts keep the original guardrail`() {
        val s = AiAnalysisService(repo, PeriodComparisonService(repo), recoveryService())
        val p = s.buildNextTrainingPrompt(NextTrainingParams())
        assertTrue(p.contains("Deze data bevat GEEN weer, slaap, HRV, rusthartslag"))
    }

    @Test
    fun `a page prompt with the pain journal never claims that pain data are absent`() {
        val s = AiAnalysisService(repo, PeriodComparisonService(repo), recoveryService())
        val withPain = s.wrapPagePrompt("Klachten", "KLACHTEN\nlogboek", withRecovery = true, includesPain = true)
        assertFalse(withPain.contains("GEEN weer, ziekte, pijn/klachten"))
        assertTrue(withPain.contains("Pijn/klachten in deze prompt"))
        assertTrue(withPain.contains("eigen logboek van de gebruiker"))
        assertTrue(withPain.contains("geen diagnose"))
        assertTrue(withPain.contains("niet bepaalbaar uit deze data"))
        assertTrue(withPain.contains("Conclusies over blessure, ziekte of trainingsgereedheid"))

        val withoutPain = s.wrapPagePrompt("Herstel", "HERSTEL", withRecovery = true)
        assertTrue(withoutPain.contains("Deze data bevat GEEN weer, ziekte, pijn/klachten,"))
    }
}
