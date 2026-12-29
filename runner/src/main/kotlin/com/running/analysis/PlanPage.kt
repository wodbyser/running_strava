package com.running.analysis

import com.running.load.LoadSession
import com.running.plan.PlanDay
import com.running.plan.PlanDescription
import com.running.plan.PlanMath
import com.running.plan.PlanStatus
import com.running.plan.PlanTargetPace
import com.running.plan.PlanWeekReport
import com.running.plan.PlanWeekSummary
import com.running.plan.PlannedForm
import com.running.plan.PlannedKind
import com.running.strava.analysis.Format
import kotlin.math.abs
import kotlin.math.roundToInt

data class WeeklyPlanHero(
    val css: String,
    val headline: String,
    val sub: String,
    val facts: List<Pair<String, String>>,
    val lines: List<String>,
    val method: List<String>,
)

data class WeeklyPlanTile(
    val label: String,
    val value: String,
    val sub: String,
    val tip: String?,
    val css: String,
    val estimate: Boolean,
)

data class WeeklyPlanRun(val id: Long, val name: String, val meta: String)

/** One option in the "soort training" dropdown of the plan form. [kind] is the enum name of the planned kind it fits. */
data class WeeklyPlanFormOption(val name: String, val label: String, val kind: String, val shortLabel: String)

data class WeeklyPlanDay(
    val iso: String,
    val dayName: String,
    val dateText: String,
    val isToday: Boolean,
    val isPast: Boolean,
    val hasPlan: Boolean,
    val isRest: Boolean,
    val planName: String,
    val planTitle: String,
    val planMeta: String,
    val kindCss: String,
    val km: String,
    val note: String,
    val estimate: String?,
    val status: PlanStatus,
    val statusCss: String,
    val actual: List<WeeklyPlanRun>,
    val doneText: String,
    val form: String = "",
    val steps: String = "",
    val blockRepeat: String = "",
    val paceFast: String = "",
    val paceSlow: String = "",
    val structure: String? = null,
)

data class WeeklyPlanRow(
    val startIso: String,
    val label: String,
    val url: String,
    val plannedKm: String,
    val doneKm: String,
    val plannedLoad: String,
    val doneLoad: String,
    val sessions: String,
    val isCurrent: Boolean,
)

data class WeeklyPlanView(
    val hero: WeeklyPlanHero,
    val weekLabel: String,
    val rangeLabel: String,
    val startIso: String,
    val prevIso: String,
    val nextIso: String,
    val currentIso: String,
    val isCurrentWeek: Boolean,
    val isFutureWeek: Boolean,
    val isPastWeek: Boolean,
    val kinds: List<Pair<String, String>>,
    val intervalForms: List<WeeklyPlanFormOption>,
    val tempoForms: List<WeeklyPlanFormOption>,
    val longForms: List<WeeklyPlanFormOption>,
    val days: List<WeeklyPlanDay>,
    val tiles: List<WeeklyPlanTile>,
    val usualText: String?,
    val chart: Map<String, Any?>,
    val historyRows: List<WeeklyPlanRow>,
    val hasHistory: Boolean,
    val note: String,
)

/** Turns one plan report into everything the template needs. All Dutch text and formatting lives here, not in the template. */
object PlanPageBuilder {
    private fun f(v: Double?, d: Int = 1) = if (v == null) PerformanceText.NO_MEASUREMENT else Format.decimal(v, d)
    // A week that was not measured says so; it is never a dash and never a zero (improvement plan 3.6).
    private fun km(v: Double?, d: Int = 1) = if (v == null) PerformanceText.NO_MEASUREMENT else Format.decimal(v, d, unit = "km")
    private fun pts(v: Double?): String = if (v == null) PerformanceText.NO_MEASUREMENT else Format.load(v)
    private fun pctText(v: Double?) = if (v == null) PerformanceText.NO_MEASUREMENT else Format.percent(abs(v), 0)

    fun statusCss(status: PlanStatus): String = when (status) {
        PlanStatus.DONE -> "tone-good"
        PlanStatus.DIFFERENT, PlanStatus.REST_BROKEN -> "tone-uncertain"
        PlanStatus.REST_DONE, PlanStatus.PLANNED, PlanStatus.EXTRA -> "tone-neutral"
        PlanStatus.MISSED, PlanStatus.NO_PLAN -> "tone-none"
    }

    fun build(r: PlanWeekReport): WeeklyPlanView {
        val totals = r.totals
        val usual = r.usual
        val trainingPlans = totals.plannedTrainingCount
        val restPlans = totals.restCount
        val donePlanned = r.days.count { it.status == PlanStatus.DONE }
        val different = r.days.count { it.status == PlanStatus.DIFFERENT }
        val missed = r.days.count { it.status == PlanStatus.MISSED }
        val noPlan = totals.plannedCount == 0
        val pastWeek = r.weekEnd.isBefore(r.today)
        val currentWeek = !r.weekStart.isAfter(r.today) && !r.weekEnd.isBefore(r.today)
        val futureWeek = r.weekStart.isAfter(r.today)
        val usualLoad = usual?.load
        val usualKm = usual?.km
        val pctLoad = PlanMath.pct(totals.plannedLoad, usualLoad)
        val pctKm = PlanMath.pct(totals.plannedKm, usualKm)
        val coverage = when {
            trainingPlans == 0 -> null
            totals.plannedLoadCount >= trainingPlans -> null
            totals.plannedLoadCount == 0 ->
                if (trainingPlans == 1) "De belasting van je training is nog niet te schatten."
                else "De belasting van je $trainingPlans trainingen is nog niet te schatten."
            totals.plannedLoadCount == 1 -> "De belasting van 1 van je $trainingPlans trainingen is nog niet te schatten."
            else -> "De belasting van ${trainingPlans - totals.plannedLoadCount} van je $trainingPlans trainingen is nog niet te schatten."
        }

        val method = listOf(
            "De geplande belasting is een app-schatting. Per soort training neemt de app de middelste belasting per kilometer " +
                "uit je eigen vergelijkbare trainingen van de laatste 6 maanden. Zijn er minder dan 3 van zulke trainingen, " +
                "dan blijft de belasting van die training onbekend in plaats van geraden.",
            "Je gewone week is het gemiddelde van de laatste 4 afgeronde weken vóór deze week. Ontbreken er te veel weken " +
                "of is de belasting van die weken onbekend, dan vergelijkt de app niet.",
            "Wat je deed komt uit je Strava- of Garmin-trainingen. Een training van een ander type telt als 'andere training', " +
                "niet als een gemiste training. Een dag zonder plan kan altijd een extra training hebben.",
            "De vergelijking is geen advies en geen blessurerisico. Pijn, ziekte en je eigen gevoel wegen zwaarder dan elk getal.",
        )

        val hero = when {
            noPlan && pastWeek -> WeeklyPlanHero(
                css = "hero-na",
                headline = "Je had geen plan voor deze week",
                sub = if (totals.doneCount == 0) {
                    "Er stond niets gepland en er staan geen trainingen in deze week."
                } else {
                    "Er stond niets gepland. Je liep wel ${km(totals.doneKm)} in ${totals.doneCount} trainingen."
                },
                facts = listOf("Gelopen" to km(totals.doneKm), "Trainingen" to totals.doneCount.toString()),
                lines = emptyList(),
                method = method,
            )
            noPlan -> WeeklyPlanHero(
                css = "hero-na",
                headline = "Nog geen plan voor deze week",
                sub = "Vul hieronder per dag in wat je van plan bent. Daarna vergelijkt de app je plan met wat je echt liep " +
                    "en met je gewone opbouw.",
                facts = if (totals.doneCount == 0) emptyList() else listOf("Al gelopen" to km(totals.doneKm), "Trainingen" to totals.doneCount.toString()),
                lines = listOf(
                    "Je hoeft geen plan te maken: zonder plan blijft deze pagina je trainingen gewoon tonen.",
                    "Een rustdag invullen mag ook; dan ziet de app het verschil tussen 'niets gepland' en 'rust gepland'.",
                ),
                method = method,
            )
            pastWeek -> {
                val css = when {
                    trainingPlans == 0 -> ""
                    donePlanned.toDouble() / trainingPlans >= 0.8 -> "hero-ok"
                    donePlanned.toDouble() / trainingPlans >= 0.5 -> ""
                    else -> "hero-warn"
                }
                val headline = when {
                    trainingPlans == 0 -> "Rustweek afgesloten"
                    donePlanned >= trainingPlans -> "Je deed alle $trainingPlans geplande trainingen"
                    donePlanned == 0 -> "Je deed geen van de $trainingPlans geplande trainingen"
                    donePlanned == 1 -> "Je deed 1 van de $trainingPlans geplande trainingen"
                    else -> "Je deed $donePlanned van de $trainingPlans geplande trainingen"
                }
                val sub = when {
                    totals.plannedKm > 0 -> "Je liep ${km(totals.doneKm)} van de ${km(totals.plannedKm)} die je plande."
                    trainingPlans == 0 && restPlans > 0 -> "Je plande alleen rust en sloot de week zo af."
                    else -> "Er stonden geen kilometers in je plan."
                }
                val lines = buildList {
                    if (different > 0) add("Op $different ${if (different == 1) "dag" else "dagen"} deed je een andere training dan gepland.")
                    if (missed > 0) add("Op $missed geplande ${if (missed == 1) "dag" else "dagen"} heb je niet gelopen.")
                    if (totals.doneLoad != null && totals.plannedLoad != null) {
                        add("Belasting: ${pts(totals.doneLoad)} punten gedaan tegen ongeveer ${pts(totals.plannedLoad)} gepland.")
                    }
                    coverage?.let { add(it) }
                }
                WeeklyPlanHero(
                    css = css,
                    headline = headline,
                    sub = sub,
                    facts = listOf(
                        "Gepland" to km(totals.plannedKm),
                        "Gelopen" to km(totals.doneKm),
                        "Trainingen" to "$donePlanned van $trainingPlans",
                    ),
                    lines = lines,
                    method = method,
                )
            }
            else -> {
                val css = when {
                    usual == null || pctLoad == null -> "hero-na"
                    pctLoad > 10 -> "hero-warn"
                    else -> ""
                }
                val headline: String
                val sub: String
                when {
                    usual == null -> {
                        headline = "Je week staat gepland"
                        sub = "Er zijn nog te weinig afgeronde weken om je plan met je gewone opbouw te vergelijken."
                    }
                    pctLoad == null -> {
                        headline = "Je week staat gepland"
                        sub = "De belasting van je plan is nog niet te schatten: er zijn te weinig vergelijkbare trainingen."
                    }
                    abs(pctLoad) < 10 -> {
                        headline = "Je geplande week lijkt op je gewone week"
                        sub = "Ongeveer even zwaar als je gemiddelde van de laatste ${usual.weeks} afgeronde weken."
                    }
                    pctLoad > 0 -> {
                        headline = "Je geplande week is ${pctText(pctLoad)} zwaarder dan je gewone week"
                        sub = "Vergelijk met je gemiddelde van de laatste ${usual.weeks} afgeronde weken, vóór je deze week loopt."
                    }
                    else -> {
                        headline = "Je geplande week is ${pctText(pctLoad)} lichter dan je gewone week"
                        sub = "Vergelijk met je gemiddelde van de laatste ${usual.weeks} afgeronde weken."
                    }
                }
                val lines = buildList {
                    add("Gepland: $trainingPlans ${if (trainingPlans == 1) "training" else "trainingen"} en $restPlans " +
                        "${if (restPlans == 1) "rustdag" else "rustdagen"}, samen ${km(totals.plannedKm)}.")
                    usualKm?.let { ref ->
                        if (pctKm != null) {
                            add("Dat is ${km(totals.plannedKm)} tegen ${km(ref)} per week in je gewone opbouw.")
                        }
                    }
                    if (totals.plannedLoad != null && usualLoad != null) {
                        val direction = when {
                            abs(pctLoad ?: 0.0) < 10 -> "ongeveer gelijk aan"
                            (pctLoad ?: 0.0) > 0 -> "hoger dan"
                            else -> "lager dan"
                        }
                        add("Geschatte belasting: ${pts(totals.plannedLoad)} punten, $direction ${pts(usualLoad)} in je gewone week.")
                    }
                    if (currentWeek && totals.doneCount > 0) {
                        add("Tot nu toe: ${km(totals.doneKm)} in ${totals.doneCount} ${if (totals.doneCount == 1) "training" else "trainingen"}.")
                    }
                    coverage?.let { add(it) }
                }
                WeeklyPlanHero(
                    css = css,
                    headline = headline,
                    sub = sub,
                    facts = listOf(
                        "Gepland" to km(totals.plannedKm),
                        "Belasting" to (totals.plannedLoad?.let { "${pts(it)} punten" } ?: PerformanceText.NO_MEASUREMENT),
                        "Gewone week" to (usualLoad?.let { "${pts(it)} punten" } ?: PerformanceText.NO_MEASUREMENT),
                        "Gelopen" to km(totals.doneKm),
                    ),
                    lines = lines,
                    method = method,
                )
            }
        }

        val days = r.days.map { day -> dayView(day, r.today) }

        val tiles = listOf(
            WeeklyPlanTile(
                "Gepland",
                if (noPlan) PerformanceText.NO_MEASUREMENT else km(totals.plannedKm),
                if (noPlan) "nog niets gepland" else listOfNotNull(
                    "$trainingPlans ${if (trainingPlans == 1) "training" else "trainingen"}",
                    if (restPlans > 0) "$restPlans ${if (restPlans == 1) "rustdag" else "rustdagen"}" else null,
                ).joinToString(" · "),
                null, "tone-neutral", false,
            ),
            WeeklyPlanTile(
                "Gelopen",
                if (futureWeek) PerformanceText.NO_MEASUREMENT else km(totals.doneKm),
                if (futureWeek) "nog te komen" else
                    "${totals.doneCount} ${if (totals.doneCount == 1) "training" else "trainingen"}" +
                        if (currentWeek) " tot nu toe" else "",
                null, "tone-neutral", false,
            ),
            WeeklyPlanTile(
                "Belasting gepland", totals.plannedLoad?.let { pts(it) } ?: PerformanceText.NO_MEASUREMENT,
                when {
                    trainingPlans == 0 -> "geen trainingen gepland"
                    totals.plannedLoadCount >= trainingPlans -> "voor alle $trainingPlans trainingen"
                    totals.plannedLoadCount == 0 -> "nog niet te schatten"
                    else -> "voor ${totals.plannedLoadCount} van de $trainingPlans trainingen"
                },
                "geplande-belasting",
                "tone-neutral", true,
            ),
            WeeklyPlanTile(
                "Belasting gelopen",
                when {
                    futureWeek || totals.doneCount == 0 -> PerformanceText.NO_MEASUREMENT
                    totals.doneLoadCount == 0 || totals.doneLoad == null -> PerformanceText.NO_MEASUREMENT
                    else -> pts(totals.doneLoad)
                },
                when {
                    futureWeek -> "nog te komen"
                    totals.doneCount == 0 -> "nog geen trainingen"
                    totals.doneLoadCount == 0 -> "geen van de ${totals.doneCount} trainingen had hartslag"
                    else -> "${totals.doneLoadCount} van ${totals.doneCount} trainingen met hartslag"
                },
                "Berekend uit je hartslag met dezelfde formule als op Belasting.",
                "tone-neutral", false,
            ),
        )

        val historyRows = r.history.map { summary -> historyRow(summary, r.today) }
        val hasHistory = r.history.any { it.hasPlan || it.totals.doneKm > 0 }
        val chart = if (r.history.size < 2) emptyMap() else mapOf(
            "labels" to r.history.map { it.weekStart.toString() },
            "ticks" to r.history.map { PerfDates.dayShort(it.weekStart) },
            "planned" to r.history.map { if (it.hasPlan) round1(it.totals.plannedKm) else null },
            "done" to r.history.map { if (it.weekStart.isAfter(r.today)) null else round1(it.totals.doneKm) },
        )

        return WeeklyPlanView(
            hero = hero,
            weekLabel = "Week van ${PerfDates.day(r.weekStart)}",
            rangeLabel = PerfDates.range(r.weekStart, r.weekEnd),
            startIso = r.weekStart.toString(),
            prevIso = r.weekStart.minusWeeks(1).toString(),
            nextIso = r.weekStart.plusWeeks(1).toString(),
            currentIso = r.today.with(java.time.DayOfWeek.MONDAY).toString(),
            isCurrentWeek = currentWeek,
            isFutureWeek = futureWeek,
            isPastWeek = pastWeek,
            kinds = PlannedKind.entries.map { it.name to it.label },
            intervalForms = formOptions(PlannedKind.INTERVAL),
            tempoForms = formOptions(PlannedKind.TEMPO),
            longForms = formOptions(PlannedKind.LONG),
            days = days,
            tiles = tiles,
            usualText = usual?.let {
                "Gewone week (${it.weeks} afgeronde weken): " +
                    (it.km?.takeIf { k -> k > 0 }?.let { k -> km(k) } ?: "geen km") +
                    (it.load?.let { l -> " · ${pts(l)} punten" } ?: "")
            },
            chart = chart,
            historyRows = historyRows,
            hasHistory = hasHistory,
            note = PlanText.NOTE,
        )
    }

    private fun dayView(day: PlanDay, today: java.time.LocalDate): WeeklyPlanDay {
        val plan = day.plan
        val past = day.date.isBefore(today)
        val doneText = when {
            day.sessions.isNotEmpty() -> "Gelopen: ${km(day.doneKm)}"
            past && plan != null -> "Niets gelopen"
            past -> "Geen training"
            day.date == today -> "Nog niets vandaag"
            else -> "Nog te komen"
        }
        val planTitle = plan?.kind?.label ?: "Geen plan"
        val planMeta = when {
            plan == null -> "Nog niets gepland"
            plan.kind.isRest -> "Bewust niet lopen"
            else -> listOfNotNull(
                plan.distanceKm?.let { Format.decimal(it, 1, unit = "km") },
                plan.form?.let { PlanDescription.label(plan) } ?: PlanDescription.paceText(plan),
            ).joinToString(" · ").ifEmpty { "Nog geen afstand of tempo" }
        }
        val kindCss = when (plan?.kind) {
            PlannedKind.EASY, PlannedKind.RECOVERY -> "k-easy"
            PlannedKind.LONG -> "k-long"
            PlannedKind.TEMPO -> "k-tempo"
            PlannedKind.INTERVAL -> "k-interval"
            PlannedKind.RACE -> "k-race"
            PlannedKind.REST -> "k-rest"
            PlannedKind.OTHER, null -> "k-none"
        }
        return WeeklyPlanDay(
            iso = day.date.toString(),
            dayName = PerfDates.dayLong(day.date).substringBefore(' '),
            dateText = PerfDates.dayShort(day.date),
            isToday = day.date == today,
            isPast = past,
            hasPlan = plan != null,
            isRest = plan?.kind?.isRest == true,
            planName = plan?.kind?.name ?: "",
            planTitle = planTitle,
            planMeta = planMeta,
            kindCss = kindCss,
            // An <input type="number"> only accepts a dot; the Dutch comma would show an empty field.
            km = plan?.distanceKm?.let { "%.1f".format(java.util.Locale.ROOT, it).removeSuffix(".0") } ?: "",
            note = plan?.note ?: "",
            estimate = when {
                plan == null || plan.kind.isRest -> null
                day.estimate != null -> "≈ ${pts(day.estimate)} punten"
                else -> null
            },
            status = day.status,
            statusCss = statusCss(day.status),
            actual = day.sessions.sortedBy { it.name }.map { runView(it) },
            doneText = doneText,
            form = plan?.form?.name ?: "",
            steps = plan?.steps.orEmpty().joinToString(";") { st ->
                val fast = PlanTargetPace.format(st.paceFastSecondsPerKm ?: st.paceSlowSecondsPerKm).orEmpty()
                val slow = if (st.paceFast != st.paceSlow) PlanTargetPace.format(st.paceSlow).orEmpty() else ""
                "${st.reps}|${st.meters.roundToInt()}|$fast|$slow|${st.recoverySeconds ?: ""}"
            },
            blockRepeat = plan?.blockRepeat?.takeIf { it > 1 }?.toString() ?: "",
            paceFast = PlanTargetPace.format(plan?.paceFastSecondsPerKm ?: plan?.targetPaceSecondsPerKm) ?: "",
            // A single target (or an old row with only a target) fills the fast field; the slow field stays empty so
            // the form does not suggest a band of two equal paces.
            paceSlow = PlanTargetPace.format(plan?.paceSlowSecondsPerKm) ?: "",
            // The structure only (steps), without the form label: the overview shows that label next to the distance.
            structure = plan?.takeUnless { it.kind.isRest }
                ?.takeIf { it.form != null || it.steps.isNotEmpty() }
                ?.let { PlanDescription.details(it) },
        )
    }

    private fun formOptions(kind: PlannedKind): List<WeeklyPlanFormOption> =
        PlannedForm.of(kind).map { WeeklyPlanFormOption(it.name, it.label, kind.name, it.shortLabel) }

    private fun runView(s: LoadSession) = WeeklyPlanRun(
        id = s.id,
        name = s.name,
        meta = listOfNotNull(
            km(s.distanceMeters / 1000.0),
            s.cls.label.lowercase(),
            s.trimp?.let { "${pts(it)} punten" },
        ).joinToString(" · "),
    )

    private fun historyRow(s: PlanWeekSummary, today: java.time.LocalDate): WeeklyPlanRow {
        val current = !s.weekStart.isAfter(today) && !s.weekStart.plusDays(6).isBefore(today)
        val future = s.weekStart.isAfter(today)
        val planned = s.totals.plannedTrainingCount
        val done = s.totals.doneCount
        val sessions = when {
            planned == 0 && (future || done == 0) -> "geen plan"
            planned == 0 -> "$done gedaan"
            future -> "$planned gepland"
            done == 0 -> "$planned gepland · niets gedaan"
            else -> "$planned gepland · $done gedaan"
        }
        return WeeklyPlanRow(
            startIso = s.weekStart.toString(),
            label = "week van ${PerfDates.dayShort(s.weekStart)}",
            url = "/plan?week=${s.weekStart}",
            plannedKm = if (s.hasPlan) km(s.totals.plannedKm) else "-",
            doneKm = if (future || done == 0) "-" else km(s.totals.doneKm),
            plannedLoad = if (s.hasPlan) pts(s.totals.plannedLoad) else PerformanceText.NO_MEASUREMENT,
            doneLoad = if (future || s.totals.doneLoad == null) PerformanceText.NO_MEASUREMENT else pts(s.totals.doneLoad),
            sessions = sessions,
            isCurrent = current,
        )
    }

    private fun round1(v: Double) = (v * 10).roundToInt() / 10.0
}

object PlanText {
    const val INTRO = "Plan de komende week per dag en zie daarna wat je echt liep. Zo verbindt de app je " +
        "wedstrijddoel, je belasting en je herstel met wat je van plan bent, vóór je het loopt."
    const val NOTE = "Een plan is een voornemen, geen opdracht. De app vergelijkt zonder te oordelen: een andere " +
        "training of een dag overslaan is geen fout."
    const val SAFETY = "Geen medische beoordeling. Pijn of klachten wegen zwaarder dan elke score."
}
