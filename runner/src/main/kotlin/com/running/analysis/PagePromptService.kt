package com.running.analysis

import com.running.config.GarminProperties
import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlanner
import com.running.physiology.ZoneMethod
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.Format
import com.running.strava.analysis.RUN_TYPES
import com.running.strava.analysis.speedMs
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import kotlin.math.abs

/**
 * Builds one [PromptContext] per page for the "Vraag AI" panel (improvement plan 3.5). The context follows the page:
 * a training brings that training, the load and recovery around it, the zones and comparable runs; Belasting brings
 * the load; and so on. The existing prompt builders stay where they are and are reused.
 *
 * Everything here is read only and computed on demand. The panel only asks for a prompt when it opens, so the pages
 * themselves never pay for this work.
 */
@Service
class PagePromptService(
    private val ai: AiAnalysisService,
    private val loadService: LoadService,
    private val recoveryService: RecoveryService,
    private val performanceService: PerformanceService,
    private val patternService: PatternService,
    private val raceService: RaceService,
    private val painService: PainService,
    private val deviationService: DeviationService,
    private val planService: PlanService,
    private val weeklyService: WeeklyPlanningService,
    private val recommendation: DailyRecommendationService,
    private val blockService: BlockService,
    private val physiologyService: PhysiologyService,
    private val garminProperties: GarminProperties,
    private val activityRepository: ActivityRepository,
) {

    /** The page the panel asked for, or null when the key is unknown. Never thrown at the client. */
    fun build(page: PromptPage, params: Map<String, String>): PromptContext? = when (page) {
        PromptPage.TODAY -> today()
        PromptPage.WEEK -> week(params)
        PromptPage.PLAN -> plan(params)
        PromptPage.NEXT_TRAINING -> nextTraining(params)
        PromptPage.COMPARE_RUNS -> compareRuns(params)
        PromptPage.COMPARE_PERIODS -> comparePeriods(params)
        PromptPage.BLOCKS -> blocks(params)
        PromptPage.ACTIVITY -> activity(params)
        PromptPage.LOAD -> load(params)
        PromptPage.LOAD_RESPONSE -> loadResponse(params)
        PromptPage.RECOVERY -> recovery(params)
        PromptPage.PERFORMANCE -> performance(params)
        PromptPage.PATTERNS -> patterns(params)
        PromptPage.RACE -> race(params)
        PromptPage.PAIN -> pain(params)
        PromptPage.DEVIATIONS -> deviations(params)
        PromptPage.SLEEP -> sleep(params)
    }

    // ---------------------------------------------------------------- existing prompt routes

    private fun today(): PromptContext {
        val advice = recommendation.advice()
        return PromptContext("Vandaag", ai.buildDailyAdvicePrompt(advice), "ai-advies-vandaag.txt")
    }

    private fun week(params: Map<String, String>): PromptContext {
        val days = params["days"]?.trim()?.toIntOrNull() ?: WeeklyPlanner.WEEK_DAYS
        val plan = weeklyService.plan(
            date(params["week"]),
            if (days >= WeeklyPlanner.EXTENDED_DAYS) WeeklyPlanner.EXTENDED_DAYS else WeeklyPlanner.WEEK_DAYS,
            WeeklyMode.entries.firstOrNull { it.name.equals(params["mode"]?.trim(), ignoreCase = true) }
                ?: WeeklyMode.OPTIMIZE_PLAN,
            null,
        )
        return PromptContext("Week", ai.buildWeeklyPlanPrompt(plan), "ai-week-${plan.startDate}.txt")
    }

    private fun plan(params: Map<String, String>): PromptContext {
        val report = planService.week(date(params["week"]))
        val v = PlanPageBuilder.build(report)
        val body = buildString {
            appendLine("EIGEN WEEKPLAN (bron: het plan dat de gebruiker zelf invoerde; de app vergelijkt het met wat er gedaan is)")
            appendLine("Week: ${v.weekLabel} (${v.rangeLabel})")
            appendLine(v.hero.headline)
            v.hero.sub.takeIf { it.isNotBlank() }?.let { appendLine(it) }
            v.hero.lines.forEach { appendLine("- $it") }
            if (v.hero.facts.isNotEmpty()) {
                appendLine()
                appendLine("Kerncijfers:")
                v.hero.facts.forEach { (label, value) -> appendLine("- $label: $value") }
            }
            appendLine()
            appendLine("Per dag:")
            v.days.forEach { d ->
                val parts = mutableListOf("${d.dayName} ${d.dateText}: ${d.planName}")
                if (d.km.isNotBlank()) parts += d.km
                parts += "status ${d.status.label}"
                if (d.note.isNotBlank()) parts += d.note
                if (d.doneText.isNotBlank()) parts += "gedaan: ${d.doneText}"
                appendLine("- " + parts.joinToString(" · "))
            }
            v.usualText?.takeIf { it.isNotBlank() }?.let { appendLine(); appendLine(it) }
            v.note.takeIf { it.isNotBlank() }?.let { appendLine(); appendLine(it) }
        }
        return PromptContext("Plan bewerken", ai.wrapPagePrompt("Plan bewerken", body), "ai-plan-${v.startIso}.txt")
    }

    private fun nextTraining(params: Map<String, String>): PromptContext {
        val p = NextTrainingParams(
            distanceKm = params["distanceKm"]?.trim()?.replace(',', '.')?.toDoubleOrNull(),
            trainingType = params["trainingType"],
            goalRace = params["goalRace"],
            raceDate = params["raceDate"],
            goalTime = params["goalTime"],
            trainingDate = params["trainingDate"],
            notes = params["notes"],
        )
        return PromptContext("Volgende training", ai.buildNextTrainingPrompt(p), "ai-volgende-training.txt")
    }

    private fun compareRuns(params: Map<String, String>): PromptContext? {
        val ids = (params["ids"] ?: params["id"]).orEmpty()
            .split(',').mapNotNull { it.trim().toLongOrNull() }.distinct()
        if (ids.size < 2) return null
        val prompt = ai.buildRunComparisonPrompt(ids) ?: return null
        return PromptContext("Trainingen vergelijken", prompt, "ai-trainingen-vergelijken.txt")
    }

    private fun comparePeriods(params: Map<String, String>): PromptContext {
        val a = DateRange(date(params["fromA"]), date(params["tillA"]))
        val b = DateRange(date(params["fromB"]), date(params["tillB"]))
        val prompt = ai.buildComparisonPrompt(a, b, "Periode A", "Periode B")
        return PromptContext("Periodes vergelijken", prompt, "ai-periodes-vergelijken.txt")
    }

    private fun blocks(params: Map<String, String>): PromptContext {
        val today = blockService.today()
        val lastDay = today.minusDays(1)
        val weeks = (params["weeks"]?.trim()?.toIntOrNull() ?: BlockService.DEFAULT_WEEKS)
            .coerceIn(BlockService.MIN_WEEKS, BlockService.MAX_WEEKS)
        val races = blockService.races()
        val (defA, defB) = defaults(races, weeks, today)
        val a = askedRange(params["fromA"], params["tillA"], lastDay) ?: defA
        val b = askedRange(params["fromB"], params["tillB"], lastDay) ?: defB
        val v = BlocksPage.of(blockService.compare(a, b, "Blok A", "Blok B", races))
        val body = buildString {
            appendLine("TWEE TRAININGSBLOKKEN NAAST ELKAAR (bron: dezelfde belasting, herstel en conditie als de andere pagina's)")
            appendLine(v.headline)
            v.lines.forEach { appendLine("- ${it.label}: ${it.text}") }
            if (v.tiles.isNotEmpty()) {
                appendLine()
                appendLine("Kerncijfers (A = ${v.rangeA}, B = ${v.rangeB}):")
                v.tiles.forEach { appendLine("- ${it.label}: A ${it.a} · B ${it.b}${it.sub.takeIf { s -> s.isNotBlank() }?.let { s -> " ($s)" } ?: ""}") }
            }
            if (v.insights.isNotEmpty()) {
                appendLine()
                appendLine("Wat de app ziet:")
                v.insights.forEach { appendLine("- ${it.label}: ${it.text}") }
            }
            if (v.rows.isNotEmpty()) {
                appendLine()
                appendLine("Vergelijking per onderdeel:")
                v.rows.forEach { appendLine("- ${it.label}: A ${it.a} · B ${it.b} · verschil ${it.diff}${it.note?.let { n -> " ($n)" } ?: ""}") }
            }
            if (v.notes.isNotEmpty()) {
                appendLine()
                appendLine("Wat de app niet weet:")
                v.notes.forEach { appendLine("- $it") }
            }
        }
        return PromptContext("Blokken vergelijken", ai.wrapPagePrompt("Blokken vergelijken", body, withEf = true), "ai-blokken.txt")
    }

    private fun defaults(races: List<BlockRace>, weeks: Int, today: LocalDate): Pair<DateRange, DateRange> {
        val b = if (races.isNotEmpty()) BlockService.before(races.last().date, weeks) else BlockService.upToToday(today, weeks)
        val a = if (races.size >= 2) BlockService.before(races[races.size - 2].date, weeks)
        else DateRange(b.from!!.minusWeeks(weeks.toLong()), b.from!!.minusDays(1))
        return a to b
    }

    private fun askedRange(from: String?, till: String?, lastDay: LocalDate): DateRange? {
        val f = date(from) ?: return null
        val t = (date(till) ?: return null).let { if (it.isAfter(lastDay)) lastDay else it }
        val range = DateRange(f, t)
        return range.takeIf { BlockService.valid(it) }
    }

    // ---------------------------------------------------------------- one training

    /**
     * The training page: the training itself (with laps and the recognised structure), the load and recovery around
     * that date, the zones every page uses and comparable earlier trainings, plus the training history.
     */
    private fun activity(params: Map<String, String>): PromptContext? {
        val id = params["activityId"]?.trim()?.toLongOrNull()
            ?: params["id"]?.trim()?.toLongOrNull()
            ?: return null
        val base = ai.buildActivityRatingPrompt(id) ?: return null
        val activity = activityRepository.findById(id) ?: return null
        val day = ActivityTime.localDate(activity)
        val snapshot = loadService.overview()
        val recovery = runCatching {
            RecoveryText.promptBlock(recoveryService.report(day), garminProperties.recovery.sleepTargetMinutes)
        }.getOrNull()

        val extra = buildString {
            appendLine()
            appendLine("<context_van_deze_pagina>")
            appendLine("Deze training staat centraal. Hieronder staat de context die de app op de pagina van deze training kan tonen.")
            appendLine()
            appendLine("Belasting in de vier weken voor deze training ${AiAnalysisService.TAG_COMPUTED} (bron: dezelfde belastinganalyse als de pagina Belasting):")
            val from = day.minusDays(27)
            val days = snapshot.days.filter { !it.date.isBefore(from) && it.date.isBefore(day) }
            if (days.isEmpty()) {
                appendLine("- Geen belastingdata voor deze weken.")
            } else {
                val known = days.filter { it.trimp != null }
                appendLine("- Dagen met belasting: ${known.size} van ${days.size}; som TRIMP ${known.sumOf { it.trimp ?: 0.0 }.round1()}.")
                val sessions = days.flatMap { d -> d.sessions.map { d.date to it } }.takeLast(20)
                if (sessions.isNotEmpty()) {
                    appendLine("- Trainingen in die weken:")
                    sessions.forEach { (d, s) -> appendLine("  ${Format.date(d)}: $s") }
                } else {
                    appendLine("- Geen trainingen geregistreerd in die weken.")
                }
                val week = days.groupBy { it.date.with(java.time.DayOfWeek.MONDAY) }
                appendLine("- Per week (maandag; som TRIMP):")
                week.toSortedMap().forEach { (start, list) ->
                    val sum = list.mapNotNull { it.trimp }.sumOf { it }
                    appendLine("  ${Format.date(start)}: ${sum.round1()} (${list.count { it.trimp != null }} dagen met data)")
                }
            }
            if (recovery == null) {
                appendLine()
                appendLine("Herstel rond deze datum: geen Garmin-herstelgegevens beschikbaar voor deze dag.")
            } else {
                appendLine()
                appendLine("Herstel rond deze datum:")
                appendLine(recovery)
            }
            appendLine()
            appendLine("Zones die de app gebruikt:")
            append(zoneBlock())
            appendLine()
            appendLine("Vergelijkbare eerdere trainingen ${AiAnalysisService.TAG_MEASURED} (zelfde afstandsklasse, oud -> nieuw):")
            val comparable = comparableRuns(activity)
            if (comparable.isEmpty()) {
                appendLine("- Geen vergelijkbare eerdere training gevonden.")
            } else {
                comparable.forEach { appendLine("- ${it.first}: ${it.second}") }
            }
            appendLine("</context_van_deze_pagina>")
        }
        val download = "ai-training-${id}.txt"
        return PromptContext("Training: ${activity.name}", base + extra, download)
    }

    private fun comparableRuns(activity: Activity): List<Pair<String, String>> {
        val target = activity.distance
        if (target <= 0) return emptyList()
        val lapsFor = activityRepository.findLaps(activity.id)
        val targetHasLaps = lapsFor.size > 1
        return activityRepository.findAll()
            .filter { it.type in RUN_TYPES && it.id != activity.id && !it.isFlagged && !it.isManual }
            .filter { it.distance > 0 && abs(it.distance - target) <= target * 0.25 }
            .filter { ActivityTime.localDate(it).isBefore(ActivityTime.localDate(activity)) }
            .sortedByDescending { it.startDate }
            .filter { run -> (activityRepository.findLaps(run.id).size > 1) == targetHasLaps }
            .take(5)
            .reversed()
            .map { run ->
                val hr = run.averageHeartrate?.let { Format.hr(it) } ?: "HR onbekend"
                Format.date(ActivityTime.localDate(run)) to
                    "${run.name}: ${(run.distance / 1000.0).round1()} km in ${Format.duration(run.movingTime)}, " +
                    "${Format.pace(run.speedMs())}, $hr"
            }
    }

    private fun zoneBlock(): String {
        val zones = runCatching { physiologyService.snapshot() }.getOrNull()
            ?: return "- Zones onbekend: de fysiologie kon niet gelezen worden.\n"
        val hr = zones.hrZones
        val pace = zones.paceZones
        return buildString {
            if (hr == null) {
                appendLine("- Hartslagzones: onbekend (geen max. hartslag of Garmin-zones).")
            } else {
                // Garmin's own zone settings are not an app estimate; app-built HR zones and pace zones are.
                val tag = if (hr.method == ZoneMethod.GARMIN) "" else " ${AiAnalysisService.TAG_ESTIMATE}"
                appendLine("- Hartslagzones$tag (${hr.methodLabel}, bron: ${hr.source}):")
                hr.rows.forEach { appendLine("  ${it.name}: ${it.range}") }
                hr.note?.takeIf { it.isNotBlank() }?.let { appendLine("  Let op: $it") }
            }
            if (pace == null) {
                appendLine("- Tempozones: onbekend (geen bruikbare kritische snelheid).")
            } else {
                appendLine("- Tempozones ${AiAnalysisService.TAG_ESTIMATE} (bron: ${pace.source}):")
                pace.rows.forEach { appendLine("  ${it.name}: ${it.range} (${it.pct})") }
                pace.note?.takeIf { it.isNotBlank() }?.let { appendLine("  Let op: $it") }
            }
        }
    }

    // ---------------------------------------------------------------- analysis pages

    private fun load(params: Map<String, String>): PromptContext {
        val o = loadService.overview(LoadWindowSettings.from(params))
        val pain = painService.recent(o.today, LoadPageBuilder.PAIN_RECENT_DAYS)
        val p = LoadPageBuilder.build(o, pain)
        val body = buildString {
            appendLine("BELASTING (bron: de belastinganalyse van de app, berekend uit Strava en Garmin)")
            appendLine(p.hero.headline)
            p.hero.sub.takeIf { it.isNotBlank() }?.let { appendLine(it) }
            p.hero.lines.forEach { appendLine("- $it") }
            appendLine()
            appendLine("Kerncijfers:")
            p.tiles.forEach { appendLine("- ${it.label}: ${it.value}${it.sub.takeIf { s -> s.isNotBlank() }?.let { s -> " ($s)" } ?: ""}") }
            if (p.componentRows.isNotEmpty()) {
                appendLine()
                appendLine("Opbouw van de belasting:")
                p.componentRows.forEach {
                    appendLine("- ${it.title}: ${it.value} · per week ${it.perWeek} · jouw norm ${it.usual} · verandering ${it.change}${it.note.takeIf { n -> n.isNotBlank() }?.let { n -> " ($n)" } ?: ""}")
                }
            }
            appendLine()
            appendLine("Per week (nieuw -> oud):")
            p.weekRows.take(12).forEach { appendLine("- ${it.label}: TRIMP ${it.trimp}, ${it.km} km, ${it.hours} u, zwaar ${it.hard}, verandering ${it.change}, niveau ${it.level}${it.flags.takeIf { f -> f.isNotBlank() }?.let { f -> " ($f)" } ?: ""}") }
            appendLine()
            appendLine("Signalen:")
            appendLine(p.signalSummary)
            p.signalRows.forEach { appendLine("- ${it.title}: ${it.state} (${it.value})") }
            if (p.monotonyText.isNotBlank()) appendLine(p.monotonyText)
            appendLine()
            appendLine("Model en verwachtingen:")
            appendLine(p.model.headline)
            p.model.lines.forEach { appendLine("- $it") }
            p.forecasts.forEach { appendLine("- ${it.label}: ${it.text}${it.detail.takeIf { d -> d.isNotBlank() }?.let { d -> " ($d)" } ?: ""}") }
            p.pain?.let { appendLine(); appendLine("Klachten in de laatste twee weken: ${it.summary}") }
            if (p.coverage.isNotEmpty()) {
                appendLine()
                appendLine("Wat de app niet weet:")
                p.coverage.forEach { appendLine("- $it") }
            }
        }
        return PromptContext(
            "Belasting",
            ai.wrapPagePrompt("Belasting", body, withRecovery = true, includesPain = p.pain != null),
            "ai-belasting.txt",
        )
    }

    private fun loadResponse(params: Map<String, String>): PromptContext {
        val r = loadService.response(LoadWindowSettings.from(params))
        val p = LoadResponsePageBuilder.build(r)
        val body = buildString {
            appendLine("REACTIE OP TRAINING (bron: dezelfde analyse als de pagina Reactie op training)")
            appendLine(p.headline)
            appendLine(p.periodLine)
            if (p.findings.isEmpty()) {
                appendLine("- Geen bevinding die de correctie doorstaat.")
            } else {
                appendLine()
                appendLine("Sterkste bevindingen:")
                p.findings.forEach { appendLine("- $it") }
            }
            val sections = listOf(
                "Reactie op training" to p.reaction,
                "Hersteltijd" to p.recoveryTime,
                "Rust" to p.rest,
                "Vermoeidheid" to p.fatigue,
                "Frequentie" to p.frequency,
            )
            sections.forEach { (title, section) ->
                appendLine()
                appendLine("$title:")
                appendLine(section.lead)
                section.lines.forEach { appendLine("- $it") }
                section.note?.takeIf { it.isNotBlank() }?.let { appendLine("Let op: $it") }
            }
        }
        return PromptContext("Reactie op training", ai.wrapPagePrompt("Reactie op training", body, withRecovery = true), "ai-reactie-op-training.txt")
    }

    private fun recovery(params: Map<String, String>): PromptContext {
        val day = date(params["date"]) ?: recoveryService.defaultDate().first
        val report = recoveryService.report(day, RecoveryWindowSettings.from(params))
        val block = RecoveryText.promptBlock(report, garminProperties.recovery.sleepTargetMinutes)
        val body = buildString {
            appendLine("HERSTEL (bron: Garmin-herstelwaarden; HRV, slaap, Body Battery en stress zijn Garmin-schattingen)")
            appendLine(block)
            appendLine("Vraag aan de AI: leg uit wat deze waarden wel en niet zeggen, en wat de gebruiker zelf kan checken. Geen medische beoordeling.")
        }
        return PromptContext("Herstel", ai.wrapPagePrompt("Herstel", body, withRecovery = true), "ai-herstel-${report.date}.txt")
    }

    /** The button inside the sleep-phase analysis: a focused prompt on that night's sleep phases and the app's score. */
    private fun sleep(params: Map<String, String>): PromptContext {
        val day = date(params["date"]) ?: recoveryService.defaultDate().first
        val report = recoveryService.report(day, RecoveryWindowSettings.from(params))
        val body = buildString {
            appendLine("SLAAPFASEN (bron: Garmin-slaapgegevens en de lokale slaapfasenanalyse van de app; slaapfasen zijn Garmin-schattingen)")
            appendLine(RecoveryText.sleepPromptBlock(report, garminProperties.recovery.sleepTargetMinutes))
        }
        return PromptContext("Slaapfasen", ai.wrapPagePrompt("Slaapfasen", body, withRecovery = true), "ai-slaap-${report.date}.txt")
    }

    private fun performance(params: Map<String, String>): PromptContext {
        val r = performanceService.report(params["zones"]?.takeIf { it.isNotBlank() }, PerformanceWindows.from(params))
        val p = PerformancePageBuilder.build(r)
        val body = buildString {
            appendLine("PRESTATIES (bron: de trendanalyse van de app over weken en maanden, niet één run)")
            appendLine(p.fitness.headline)
            p.fitness.sub.takeIf { it.isNotBlank() }?.let { appendLine(it) }
            appendLine()
            appendLine("Kernbevindingen:")
            p.fitness.cards.forEach { appendLine("- ${it.title}: ${it.verdict} — ${it.meaning}${it.detail.takeIf { d -> d.isNotBlank() }?.let { d -> " ($d)" } ?: ""}") }
            appendLine()
            appendLine("Efficiëntie (EF) per hartslagstratum:")
            p.ef.compares.forEach {
                appendLine("- ${it.stratum} (${it.windowDays} dagen tegen ${it.windowDays} dagen ervoor): ${it.verdict}; EF ${it.efRecent} tegen ${it.efEarlier}, tempo ${it.paceRecent} tegen ${it.paceEarlier}, HR ${it.hrRecent} tegen ${it.hrEarlier}. ${it.explanation}")
            }
            p.ef.missingNote?.takeIf { it.isNotBlank() }?.let { appendLine("- $it") }
            appendLine()
            appendLine("Hartslagzones:")
            appendLine(p.zones.note)
            if (p.zones.available) {
                appendLine(p.zones.sourceText)
                appendLine("- Recent (${p.zones.recentLabel}): " + p.zones.recentShares.joinToString(", ") { "zone ${it.zone} ${it.pct.round1()} % (${it.minutes}, ${it.range})" })
            }
            appendLine()
            appendLine("Cardiac drift: ${p.drift.summary}")
            p.drift.rows.take(8).forEach { appendLine("- ${it.date} ${it.name} (${it.minutes}): drift ${it.drift}, ontkoppeling ${it.decoupling}, GAP-ontkoppeling ${it.gapDecoupling}") }
            if (!p.cs.available) {
                appendLine()
                appendLine("Kritische snelheid: niet beschikbaar (${p.cs.reason ?: "onbekende reden"}).")
            } else {
                appendLine()
                appendLine("Kritische snelheid:")
                p.cs.tiles.forEach { appendLine("- ${it.label}: ${it.value}${it.sub?.takeIf { s -> s.isNotBlank() }?.let { s -> " ($s)" } ?: ""}") }
                appendLine(p.cs.validation)
            }
            if (p.consistency.available) {
                appendLine()
                appendLine("Consistentie (${p.consistency.shortWeeks} tegen ${p.consistency.longWeeks} weken):")
                p.consistency.rows.forEach { appendLine("- ${it.label}: ${it.shortWindow} tegen ${it.longWindow}") }
            } else {
                p.consistency.message?.takeIf { it.isNotBlank() }?.let { appendLine(); appendLine("Consistentie: $it") }
            }
            appendLine()
            appendLine("Duurzaamheid: ${p.durability.summary}")
            appendLine("Lange duurlopen: ${p.longRuns.summary}")
            p.durability.tiles.forEach { appendLine("- ${it.label}: ${it.value}${it.sub?.takeIf { s -> s.isNotBlank() }?.let { s -> " ($s)" } ?: ""}") }
            if (p.intervals.groups.isNotEmpty()) {
                appendLine()
                appendLine("Intervallen per opbouw:")
                p.intervals.groups.forEach { appendLine("- ${it.signature}: ${it.sessions} sessies, ${it.first} t/m ${it.last}, trend ${it.trend}") }
            }
            appendLine()
            appendLine("Datadekking: ${p.coverage.zoneNote} Max. HR: ${p.coverage.maxHr}")
            p.coverage.reasons.take(6).forEach { appendLine("- ${it.label}: ${it.count} (${it.pct.round1()} %), ${it.note}") }
        }
        return PromptContext("Prestaties", ai.wrapPagePrompt("Prestaties", body, withEf = true), "ai-prestaties.txt")
    }

    private fun patterns(params: Map<String, String>): PromptContext {
        val days = PatternWindows.from(params).days
        val p = PatternPageBuilder.build(patternService.report(days))
        val body = buildString {
            appendLine("PATRONEN (bron: de patroonanalyse van de app; eerst wordt de vergelijkbaarheid gecontroleerd)")
            appendLine(p.headline)
            appendLine(p.sub)
            appendLine()
            appendLine("De zes patronen:")
            p.cards.forEach {
                appendLine("- ${it.title} (${it.evidence})")
                appendLine("  ${it.conclusion}")
                appendLine("  Periode: ${it.periods}")
                it.comparability?.let { c -> appendLine("  Vergelijkbaarheid: $c") }
                appendLine("  Detail: ${it.detail}")
                it.caveat?.let { c -> appendLine("  Voorbehoud: $c") }
            }
            appendLine()
            appendLine("Sterk bewijs: ${p.strong}; indicaties: ${p.indications}; klein verschil onder de drempel: ${p.belowThreshold}; geen verschil aangetoond: ${p.neutral}; onvoldoende data: ${p.notJudged}.")
        }
        return PromptContext("Patronen", ai.wrapPagePrompt("Patronen", body, withEf = true), "ai-patronen.txt")
    }

    private fun race(params: Map<String, String>): PromptContext {
        val o = raceService.overview(RaceWindowSettings.from(params))
        val p = RacePageBuilder.build(o)
        val body = buildString {
            appendLine("WEDSTRIJD (bron: de wedstrijdvoorspelling en het pacingplan van de app)")
            appendLine(p.hero.headline)
            p.hero.sub.takeIf { it.isNotBlank() }?.let { appendLine(it) }
            p.hero.lines.forEach { appendLine("- $it") }
            if (p.goals.isNotEmpty()) {
                appendLine()
                appendLine("Doelwedstrijden (door de gebruiker ingevoerd):")
                p.goals.forEach { appendLine("- ${it.title}: ${it.dateText} (${it.daysText}), doel ${it.target}, status ${it.status}${it.matchText?.let { m -> ", $m" } ?: ""}") }
            }
            if (p.tiles.isNotEmpty()) {
                appendLine()
                appendLine("Voorspellingen (bereik, geen exacte tijd):")
                p.tiles.filter { it.has }.forEach {
                    appendLine("- ${it.label}: ${it.time} (${it.range}); tempo ${it.pace}${it.paceRange.takeIf { r -> r.isNotBlank() }?.let { r -> " ($r)" } ?: ""}; ${it.anchorCount} inspanningen${it.raceAnchorText.takeIf { t -> t.isNotBlank() }?.let { t -> ", $t" } ?: ""}")
                    it.notes.forEach { n -> appendLine("  $n") }
                }
            }
            if (p.modelLines.isNotEmpty()) {
                appendLine()
                appendLine("Model:")
                p.modelLines.forEach { appendLine("- $it") }
            }
            if (p.accuracyLines.isNotEmpty()) {
                appendLine()
                appendLine("Hoe goed voorspelde de app je eerdere wedstrijden:")
                p.accuracyLines.forEach { appendLine("- $it") }
                p.accuracyRows.take(8).forEach { appendLine("- ${it.date} ${it.name} (${it.distance}): voorspeld ${it.predicted}, gedaan ${it.actual}, fout ${it.error}") }
            }
            if (p.anchorRows.isNotEmpty()) {
                appendLine()
                appendLine("Inspanningen waarop de voorspelling rust:")
                p.anchorRows.take(10).forEach { appendLine("- ${it.date} ${it.name} (${it.kind}): ${it.distance} in ${it.time}, ${it.pace}") }
                appendLine(p.anchorNote)
            }
            if (p.planLines.isNotEmpty()) {
                appendLine()
                appendLine(p.planTitle ?: "Pacingplan:")
                p.planLines.forEach { appendLine("- $it") }
                p.pacingLines.forEach { appendLine("- $it") }
                p.splitRows.forEach { appendLine("- ${it.label}: gelijkmatig ${it.evenTime} (${it.evenPace}), rustig starten ${it.calmTime} (${it.calmPace})") }
            }
            appendLine()
            appendLine("Conditie: ${p.fitness.title} · ${p.fitness.level}")
            p.fitness.parts.forEach { appendLine("- ${it.title}: ${it.stance} — ${it.detail}") }
            if (p.recovery != null) {
                appendLine()
                appendLine("Herstel: ${p.recovery.title} · ${p.recovery.level}")
                p.recovery.parts.forEach { appendLine("- ${it.title}: ${it.stance} — ${it.detail}") }
                appendLine(p.recoveryNote)
            }
            if (p.weekCheck != null) {
                appendLine()
                appendLine(p.weekCheck.title)
                p.weekCheck.lines.forEach { appendLine("- $it") }
            }
            if (p.candidates.isNotEmpty()) {
                appendLine()
                appendLine("Trainingen die als ijkpunt kunnen dienen:")
                p.candidates.forEach { appendLine("- ${it.date} ${it.name} (${it.distance}): ${it.reasons}") }
            }
            if (p.coverage.isNotEmpty()) {
                appendLine()
                appendLine("Wat de app niet weet:")
                p.coverage.forEach { appendLine("- $it") }
            }
        }
        return PromptContext("Wedstrijd", ai.wrapPagePrompt("Wedstrijd", body, withEf = true, withRecovery = true), "ai-wedstrijd.txt")
    }

    private fun pain(params: Map<String, String>): PromptContext {
        val days = PainWindowSettings.from(params)
        val p = PainPageBuilder.build(painService.report(days))
        val body = buildString {
            appendLine("KLACHTEN (bron: het logboek van de gebruiker, naast belasting en herstel van de dagen ervoor)")
            appendLine(p.hero.headline)
            p.hero.sub.takeIf { it.isNotBlank() }?.let { appendLine(it) }
            p.hero.lines.forEach { appendLine("- $it") }
            if (p.hero.facts.isNotEmpty()) {
                appendLine()
                p.hero.facts.forEach { (label, value) -> appendLine("- $label: $value") }
            }
            appendLine()
            appendLine("Logboek (${p.periodLabel}):")
            if (p.rows.isEmpty()) {
                appendLine("- ${p.emptyText}")
            } else {
                p.rows.forEach {
                    appendLine("- ${it.dateLong}: ${it.spot}, ${it.severityText} (${it.severity}/10), trend ${it.trendText}, ${it.whenText}. ${it.weekText} ${it.recoveryText}${it.note.takeIf { n -> n.isNotBlank() }?.let { n -> " Notitie: $n" } ?: ""}")
                    it.checkText?.takeIf { c -> c.isNotBlank() }?.let { c -> appendLine("  Check: $c") }
                }
            }
            if (!p.olderText.isNullOrBlank()) appendLine(p.olderText)
            appendLine()
            appendLine("De app stelt geen diagnose en voorspelt geen blessure. Pijn of klachten wegen zwaarder dan elke score.")
        }
        return PromptContext(
            "Klachten",
            ai.wrapPagePrompt("Klachten", body, withRecovery = true, includesPain = true),
            "ai-pijn-en-klachten.txt",
        )
    }

    private fun deviations(params: Map<String, String>): PromptContext {
        val days = DeviationWindow.from(params).days
        val p = DeviationPageBuilder.build(deviationService.report(days))
        val body = buildString {
            appendLine("AFWIJKENDE TRAININGEN (bron: de afwijkingsanalyse van de app, met wat ze wel en niet kan vaststellen)")
            appendLine(p.headline)
            appendLine(p.sub)
            appendLine()
            appendLine("Afwijkend: ${p.deviating}; met een vastgestelde oorzaak: ${p.withConfirmed}; alleen mogelijke verklaringen: ${p.possibleOnly}; onverklaard: ${p.unexplained}; normaal: ${p.normal}.")
            appendLine()
            appendLine("Trainingen:")
            if (p.rows.isEmpty()) {
                appendLine("- Geen afwijkende training in deze periode.")
            } else {
                p.rows.forEach { appendLine("- ${it.date} ${it.name}: ${it.headline}. ${it.deviationText} (${it.counts})") }
            }
            if (p.notJudged.isNotEmpty()) {
                appendLine()
                appendLine("Niet te beoordelen:")
                p.notJudged.forEach { appendLine("- ${it.reason}: ${Format.plural(it.count, "training", "trainingen")}") }
            }
        }
        return PromptContext("Afwijkende trainingen", ai.wrapPagePrompt("Afwijkende trainingen", body, withTemperature = true), "ai-afwijkingen.txt")
    }

    // ---------------------------------------------------------------- helpers

    private fun date(value: String?): LocalDate? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun Double.round1(): String = Format.decimal(this, 1)
}
