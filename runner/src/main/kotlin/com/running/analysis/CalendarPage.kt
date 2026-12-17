package com.running.analysis

import com.running.coach.AdviceKind
import com.running.coach.WeeklyPlanner
import com.running.load.LoadSession
import com.running.load.SessionClass
import com.running.plan.CalendarAdvice
import com.running.plan.CalendarDay
import com.running.plan.CalendarWeek
import com.running.plan.MonthCalendar
import com.running.plan.PlanDescription
import com.running.plan.PlanStatus
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.race.RaceGoal
import com.running.strava.analysis.Format
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** One tile in the month summary (Gepland, Gelopen, Niet gedaan, Extra trainingen). */
data class CalendarTile(val label: String, val value: String, val sub: String, val css: String = "")

/** One completed run in the selected day's detail. */
data class CalendarRunView(val id: Long, val name: String, val meta: String)

/** One race goal on the selected day. */
data class CalendarGoalView(val label: String, val target: String?)

/** A compact day cell. Everything is already formatted; the details are revealed below the grid when the day is opened. */
data class CalendarDayCell(
    val dateIso: String,
    val dayNumber: String,
    val inMonth: Boolean,
    val isToday: Boolean,
    val isPast: Boolean,
    val selected: Boolean,
    val kindKey: String,
    val planText: String?,
    val planMeta: String?,
    val adviceText: String?,
    val adviceMeta: String?,
    val adviceDiffers: Boolean,
    val doneText: String?,
    val raceText: String?,
    val statusBadge: String?,
    val statusCss: String,
    val goalText: String?,
    val detailUrl: String,
    val ariaLabel: String,
)

/** One complete Monday-to-Sunday row of the calendar with planned against completed volume. */
data class CalendarWeekView(
    val weekStartIso: String,
    val label: String,
    val weekUrl: String,
    val plannedText: String,
    val doneText: String,
    val hasPlan: Boolean,
    val isCurrent: Boolean,
    val isFuture: Boolean,
    val days: List<CalendarDayCell>,
)

/** Everything shown for the selected day. */
data class CalendarDetailView(
    val dateIso: String,
    val dateLong: String,
    val isToday: Boolean,
    val isPast: Boolean,
    val kindKey: String,
    val statusLabel: String?,
    val statusCss: String,
    val isRace: Boolean,
    val planTitle: String?,
    val planDistance: String?,
    val planNote: String?,
    val planEstimate: String?,
    val planEmptyText: String,
    val planEditUrl: String,
    val adviceTitle: String?,
    val adviceLead: String?,
    val adviceEmptyText: String,
    val dayAdviceUrl: String,
    val todayUrl: String?,
    val runs: List<CalendarRunView>,
    val runsEmptyText: String,
    val goals: List<CalendarGoalView>,
    val missedNote: String?,
    val weekUrl: String,
)

/** Everything the month calendar page shows. */
data class CalendarView(
    val monthIso: String,
    val monthLabel: String,
    val prevUrl: String,
    val nextUrl: String,
    val currentUrl: String,
    val isCurrentMonth: Boolean,
    val monthEmpty: Boolean,
    val heroTone: String,
    val heroHeadline: String,
    val heroSub: String?,
    val heroFacts: List<Pair<String, String>>,
    val heroLines: List<String>,
    val heroMethod: List<String>,
    val tiles: List<CalendarTile>,
    val weeks: List<CalendarWeekView>,
    val detail: CalendarDetailView?,
    val warnings: List<String>,
    val dayNames: List<String>,
)

/**
 * Formats the pure [MonthCalendar] for the page. No threshold, no plan status and no date calculation lives here:
 * [com.running.plan.PlanCalendar] and [PlanMath][com.running.plan.PlanMath] decide, this class only writes Dutch text.
 */
object CalendarPageBuilder {
    private val DAY_NAMES = listOf("ma", "di", "wo", "do", "vr", "za", "zo")
    private const val MISSED_NOTE =
        "Deze geplande training is niet gelopen. De app verplaatst een gemiste dag nooit vanzelf; " +
            "wil je de training op een andere dag, pas dan je plan aan via Plan bewerken."

    fun build(calendar: MonthCalendar, selected: LocalDate? = null): CalendarView {
        val today = calendar.today
        val month = calendar.month
        val totals = calendar.totals
        val monthStart = month.atDay(1)
        val monthEnd = month.atEndOfMonth()
        val pastMonth = monthEnd.isBefore(today)
        val futureMonth = monthStart.isAfter(today)
        val hasPlan = calendar.hasPlan()
        val donePlanned = calendar.monthDays.count { it.status == PlanStatus.DONE }
        val missed = calendar.monthDays.count { it.status == PlanStatus.MISSED }
        val different = calendar.monthDays.count { it.status == PlanStatus.DIFFERENT }
        val extra = calendar.monthDays.count { it.status == PlanStatus.EXTRA }
        val restBroken = calendar.monthDays.count { it.status == PlanStatus.REST_BROKEN }
        val monthLabel = PerfDates.monthLong(month)
        val selectedDate = selected?.takeIf { d -> calendar.day(d)?.inMonth == true }

        val weeks = calendar.weeks.map { week -> weekView(week, month, today, selectedDate) }
        val detail = selectedDate?.let { d -> calendar.day(d)?.let { dayDetail(it, today, selectedDate) } }

        val hero = hero(
            monthLabel = monthLabel,
            hasPlan = hasPlan,
            pastMonth = pastMonth,
            futureMonth = futureMonth,
            plannedKm = totals.plannedKm,
            doneKm = totals.doneKm,
            plannedTraining = totals.plannedTrainingCount,
            restCount = totals.restCount,
            doneCount = totals.doneCount,
            donePlanned = donePlanned,
            missed = missed,
            different = different,
            extra = extra,
            restBroken = restBroken,
        )

        return CalendarView(
            monthIso = month.toString(),
            monthLabel = monthLabel,
            prevUrl = "/calendar?month=${month.minusMonths(1)}",
            nextUrl = "/calendar?month=${month.plusMonths(1)}",
            currentUrl = "/calendar",
            isCurrentMonth = YearMonth.from(today) == month,
            monthEmpty = !hasPlan && totals.doneCount == 0 && calendar.monthDays.none { it.goals.isNotEmpty() || it.isRace },
            heroTone = hero.tone,
            heroHeadline = hero.headline,
            heroSub = hero.sub,
            heroFacts = hero.facts,
            heroLines = hero.lines,
            heroMethod = HERO_METHOD,
            tiles = tiles(hasPlan, futureMonth, totals.plannedKm, totals.plannedTrainingCount, totals.restCount, totals.doneKm, totals.doneCount, missed, extra),
            weeks = weeks,
            detail = detail,
            warnings = warnings(month, today),
            dayNames = DAY_NAMES,
        )
    }

    // ------------------------------------------------------------------ conclusion

    private data class Hero(
        val tone: String,
        val headline: String,
        val sub: String?,
        val facts: List<Pair<String, String>>,
        val lines: List<String>,
    )

    private val HERO_METHOD = listOf(
        "De kalender gebruikt dezelfde planrijen en dezelfde statusregel als Plan bewerken en Week. Een training van een " +
            "ander type telt als 'andere training', niet als gemist. Een dag zonder plan met een training is een 'extra training'.",
        "Het advies per dag komt uit dezelfde weekplanning als Week en Vandaag (de Daily Advisor). Voor dagen na vandaag " +
            "blijft dat een verwachting: nieuwe trainingen, herstelmetingen of pijn kunnen het advies veranderen.",
        "Een gemiste training blijft op zijn datum staan. De app verplaatst niets automatisch, omdat ze niet weet of jij " +
            "de training zelf hebt verzet. Pas je plan aan via Plan bewerken.",
        "De weken lopen van maandag tot zondag en bevatten ook de dagen van de naburige maanden die de week compleet maken. " +
            "Die dagen staan gedimd en tellen niet mee in de totalen van deze maand.",
    )

    private fun hero(
        monthLabel: String,
        hasPlan: Boolean,
        pastMonth: Boolean,
        futureMonth: Boolean,
        plannedKm: Double,
        doneKm: Double,
        plannedTraining: Int,
        restCount: Int,
        doneCount: Int,
        donePlanned: Int,
        missed: Int,
        different: Int,
        extra: Int,
        restBroken: Int,
    ): Hero {
        val facts = buildList {
            if (hasPlan) add("Gepland" to km(plannedKm))
            if (!futureMonth) add("Gelopen" to km(doneKm))
            if (hasPlan) add("Trainingen" to "$donePlanned van $plannedTraining")
        }
        val lines = buildList {
            if (hasPlan) {
                val countText = "$plannedTraining ${if (plannedTraining == 1) "training" else "trainingen"}"
                val restText = "$restCount ${if (restCount == 1) "rustdag" else "rustdagen"}"
                add("Gepland: $countText en $restText" + if (plannedKm > 0) ", samen ${km(plannedKm)}." else ".")
            }
            if (!futureMonth && doneCount > 0) {
                add("Gelopen: ${km(doneKm)} in $doneCount ${if (doneCount == 1) "training" else "trainingen"}.")
            }
            if (different > 0) add("Op $different ${if (different == 1) "dag" else "dagen"} deed je een andere training dan gepland.")
            if (missed > 0) add("Op $missed geplande ${if (missed == 1) "dag" else "dagen"} heb je niet gelopen.")
            if (extra > 0) add("Op $extra ${if (extra == 1) "dag" else "dagen"} liep je een extra training zonder plan.")
            if (restBroken > 0) add("Op $restBroken geplande rust${if (restBroken == 1) "dag" else "dagen"} liep je toch.")
        }
        val monthName = monthLabel.replaceFirstChar { it.titlecase() }
        return when {
            !hasPlan && futureMonth -> Hero(
                "hero-na",
                "$monthName staat nog voor je",
                "Er is nog geen plan voor deze maand. Je ziet hier wel je wedstrijden, doelen en trainingen zodra ze er zijn.",
                facts,
                lines,
            )
            !hasPlan && pastMonth -> Hero(
                "hero-na",
                "Je had geen plan in $monthLabel",
                if (doneCount == 0) "Er stond niets gepland en er staan geen trainingen in deze maand."
                else "Er stond niets gepland. Je liep ${km(doneKm)} in $doneCount ${if (doneCount == 1) "training" else "trainingen"}.",
                facts,
                lines,
            )
            !hasPlan -> Hero(
                "hero-na",
                "Nog geen plan voor $monthLabel",
                "Vul je week in via Plan bewerken. De kalender zet daarna je planning naast wat je echt liep.",
                facts,
                lines,
            )
            futureMonth -> Hero(
                "",
                "Je maand staat gepland",
                "Samen ${km(plannedKm)} in $plannedTraining ${if (plannedTraining == 1) "training" else "trainingen"}. " +
                    "Deze maand is nog niet begonnen.",
                facts,
                lines,
            )
            pastMonth -> {
                val ratio = if (plannedTraining == 0) 1.0 else donePlanned.toDouble() / plannedTraining
                val tone = if (plannedTraining == 0 || ratio >= 0.8) "hero-ok" else if (ratio >= 0.5) "" else "hero-warn"
                val headline = when {
                    plannedTraining == 0 -> "Rustmaand afgesloten"
                    donePlanned >= plannedTraining -> "Je deed alle $plannedTraining geplande trainingen"
                    donePlanned == 0 -> "Je deed geen van de $plannedTraining geplande trainingen"
                    donePlanned == 1 -> "Je deed 1 van de $plannedTraining geplande trainingen"
                    else -> "Je deed $donePlanned van de $plannedTraining geplande trainingen"
                }
                val sub = if (plannedKm > 0) {
                    "Je liep ${km(doneKm)} van de ${km(plannedKm)} die je plande."
                } else if (plannedTraining == 0 && restCount > 0) {
                    "Je plande alleen rust en sloot de maand zo af."
                } else {
                    "Er stonden geen kilometers in je plan."
                }
                Hero(tone, headline, sub, facts, lines)
            }
            else -> Hero(
                "",
                "Deze maand: ${km(doneKm)} van ${km(plannedKm)} gelopen",
                "Je planning en je trainingen lopen naast elkaar; open een dag voor het plan, het advies en de trainingen.",
                facts,
                lines,
            )
        }
    }

    private fun tiles(
        hasPlan: Boolean,
        futureMonth: Boolean,
        plannedKm: Double,
        plannedTraining: Int,
        restCount: Int,
        doneKm: Double,
        doneCount: Int,
        missed: Int,
        extra: Int,
    ): List<CalendarTile> = listOf(
        CalendarTile(
            "Gepland",
            if (hasPlan) km(plannedKm) else "geen plan",
            if (hasPlan) "$plannedTraining ${if (plannedTraining == 1) "training" else "trainingen"} · $restCount ${if (restCount == 1) "rustdag" else "rustdagen"}"
            else "stel een week in via Plan bewerken",
        ),
        CalendarTile(
            "Gelopen",
            if (futureMonth) PerformanceText.NO_MEASUREMENT else km(doneKm),
            when {
                futureMonth -> "nog te komen"
                doneCount == 0 -> "nog geen trainingen"
                else -> "$doneCount ${if (doneCount == 1) "training" else "trainingen"}"
            },
        ),
        CalendarTile(
            "Niet gedaan",
            missed.toString(),
            if (missed == 0) "niets gemist" else "geplande ${if (missed == 1) "dag" else "dagen"} niet gelopen",
            if (missed > 0) "tone-bad" else "",
        ),
        CalendarTile(
            "Extra trainingen",
            extra.toString(),
            if (extra == 0) "niets extra" else "${if (extra == 1) "training" else "trainingen"} zonder plan",
            if (extra > 0) "tone-uncertain" else "",
        ),
    )

    private fun warnings(month: YearMonth, today: LocalDate): List<String> {
        val out = mutableListOf<String>()
        if (month.atEndOfMonth().isAfter(today)) {
            out += "Dagen na vandaag zijn een verwachting: het advies kan veranderen als je herstel, belasting of trainingen veranderen."
        }
        out += "De app verplaatst een gemiste training nooit automatisch. Een andere dag kiezen doe je zelf via Plan bewerken."
        return out
    }

    // ------------------------------------------------------------------ weeks and days

    private fun weekView(week: CalendarWeek, month: YearMonth, today: LocalDate, selected: LocalDate?): CalendarWeekView {
        val totals = week.totals
        val future = week.weekStart.isAfter(today)
        val current = !week.weekStart.isAfter(today) && !week.weekEnd.isBefore(today)
        return CalendarWeekView(
            weekStartIso = week.weekStart.toString(),
            label = PerfDates.range(week.weekStart, week.weekEnd),
            weekUrl = "/week?week=${week.weekStart}&days=7&mode=OPTIMIZE_PLAN",
            plannedText = if (week.hasPlan) km(totals.plannedKm) else "geen plan",
            doneText = if (future) "nog te komen" else km(totals.doneKm),
            hasPlan = week.hasPlan,
            isCurrent = current,
            isFuture = future,
            days = week.days.map { day -> dayCell(day, month, today, selected) },
        )
    }

    private fun dayCell(day: CalendarDay, month: YearMonth, today: LocalDate, selected: LocalDate?): CalendarDayCell {
        val plan = day.plan
        val planText = plan?.let { planCell(it) }
        val planMeta = plan?.plannedDistanceKm?.takeIf { it > 0 }?.let { Format.decimal(it, 1, trim = true, unit = "km") }
        val advice = day.recommended
        val adviceText = advice?.let { shortAdvice(it.kind) }
        val adviceMeta = advice?.let { adviceMeta(it) }
        val doneText = if (day.sessions.isEmpty()) null else Format.decimal(day.doneKm, 1, unit = "km")
        val race = day.isRace
        val raceText = if (race && plan?.kind != PlannedKind.RACE) "Wedstrijd" else null
        val statusBadge = when (day.status) {
            PlanStatus.MISSED -> day.status.label
            PlanStatus.EXTRA -> day.status.label
            PlanStatus.DIFFERENT -> day.status.label
            PlanStatus.REST_BROKEN -> day.status.label
            PlanStatus.REST_DONE -> day.status.label
            else -> null
        }
        val goals = day.goals
        val goalText = goals.takeIf { it.isNotEmpty() }?.joinToString(", ") { goalShort(it) }
        val adviceDiffers = advice != null && (plan == null || plan.kind != advice.kind.planned)
        val detailUrl = if (YearMonth.from(day.date) == month) {
            "/calendar?month=$month&day=${day.date}#dag-detail"
        } else {
            "/calendar?month=${YearMonth.from(day.date)}&day=${day.date}#dag-detail"
        }
        return CalendarDayCell(
            dateIso = day.date.toString(),
            dayNumber = day.date.dayOfMonth.toString(),
            inMonth = day.inMonth,
            isToday = day.date == today,
            isPast = day.date.isBefore(today),
            selected = day.date == selected,
            kindKey = kindKey(plan, day.sessions),
            planText = planText,
            planMeta = planMeta,
            adviceText = adviceText,
            adviceMeta = adviceMeta,
            adviceDiffers = adviceDiffers,
            doneText = doneText,
            raceText = raceText,
            statusBadge = statusBadge,
            statusCss = PlanPageBuilder.statusCss(day.status),
            goalText = goalText,
            detailUrl = detailUrl,
            ariaLabel = ariaLabel(day, planText, planMeta, adviceText, adviceMeta, doneText, statusBadge, race, goals),
        )
    }

    private fun ariaLabel(
        day: CalendarDay,
        planText: String?,
        planMeta: String?,
        adviceText: String?,
        adviceMeta: String?,
        doneText: String?,
        statusBadge: String?,
        race: Boolean,
        goals: List<RaceGoal>,
    ): String = buildList {
        add(PerfDates.dayLong(day.date))
        if (!day.inMonth) add("andere maand")
        planText?.let { add("gepland: ${it.lowercase()}" + (planMeta?.let { m -> " $m" } ?: "")) }
        adviceText?.let { add("advies: ${it.lowercase()}" + (adviceMeta?.let { m -> " $m" } ?: "")) }
        doneText?.let { add("gelopen: $it") }
        statusBadge?.let { add(it) }
        if (race) add("wedstrijd")
        goals.takeIf { it.isNotEmpty() }?.forEach { add("doel: ${goalLabel(it)}") }
    }.joinToString(", ")

    private fun dayDetail(day: CalendarDay, today: LocalDate, selected: LocalDate?): CalendarDetailView {
        val plan = day.plan
        val advice = day.recommended
        val unavailable = plan?.note == WeeklyPlanner.UNAVAILABLE_NOTE
        val planTitle = when {
            plan == null -> null
            unavailable -> "Niet beschikbaar"
            plan.kind.isRest -> "Rustdag"
            else -> PlanDescription.full(plan)
        }
        val adviceTitle = advice?.let { a ->
            listOfNotNull(
                a.kind.label,
                rangeKm(a.kmLow, a.kmHigh),
                rangeMinutes(a.minutesLow, a.minutesHigh),
            ).joinToString(" · ")
        }
        val runs = day.sessions.map { s ->
            CalendarRunView(
                id = s.id,
                name = s.name,
                meta = listOfNotNull(
                    km(s.distanceMeters / 1000.0),
                    s.cls.label.lowercase(),
                    "${(s.movingSeconds / 60).coerceAtLeast(1)} min",
                    s.trimp?.let { "${Format.load(it)} punten" },
                ).joinToString(" · "),
            )
        }
        val weekStart = day.date.with(DayOfWeek.MONDAY)
        return CalendarDetailView(
            dateIso = day.date.toString(),
            dateLong = PerfDates.dayLong(day.date),
            isToday = day.date == today,
            isPast = day.date.isBefore(today),
            kindKey = kindKey(plan, day.sessions),
            statusLabel = day.status.label,
            statusCss = PlanPageBuilder.statusCss(day.status),
            isRace = day.isRace,
            planTitle = planTitle,
            planDistance = plan?.plannedDistanceKm?.takeIf { it > 0 }?.let { km(it) },
            planNote = plan?.note?.takeIf { it.isNotBlank() && !unavailable }?.let { "Notitie: $it" },
            planEstimate = day.estimate?.let { "Geschatte belasting: ${Format.load(it)} punten" },
            planEmptyText = "Niets gepland.",
            planEditUrl = "/plan?week=$weekStart#dag-${day.date}",
            adviceTitle = adviceTitle,
            adviceLead = advice?.lead,
            adviceEmptyText = if (day.date.isBefore(today)) "Geen advies voor een dag die voorbij is; hier telt wat je deed."
            else "Nog geen advies voor deze dag.",
            dayAdviceUrl = "/next-training?date=${day.date}",
            todayUrl = if (day.date == today) "/today" else null,
            runs = runs,
            runsEmptyText = if (day.status == PlanStatus.MISSED) "Er staat geen training op deze dag." else "Niets gelopen.",
            goals = day.goals.map { CalendarGoalView(goalLabel(it), it.targetSeconds?.let { s -> "doeltijd ${Format.duration(s.toDouble())}" }) },
            missedNote = if (day.status == PlanStatus.MISSED) MISSED_NOTE else null,
            weekUrl = "/week?week=$weekStart&days=7&mode=OPTIMIZE_PLAN",
        )
    }

    // ------------------------------------------------------------------ formatting helpers

    private fun km(v: Double): String = Format.decimal(v, 1, unit = "km")

    private fun rangeKm(low: Double?, high: Double?): String? = when {
        low == null && high == null -> null
        high == null || low == null || abs(low - high) < 0.05 -> Format.decimal(low ?: high, 1, unit = "km")
        else -> "${Format.decimal(low, 1)}–${Format.decimal(high, 1)} km"
    }

    private fun rangeMinutes(low: Int?, high: Int?): String? = when {
        low == null && high == null -> null
        high == null || low == null || low == high -> "${low ?: high} min"
        else -> "$low–$high min"
    }

    private fun adviceMeta(a: CalendarAdvice): String? =
        rangeKm(a.kmLow, a.kmHigh) ?: rangeMinutes(a.minutesLow, a.minutesHigh)

    private fun planCell(plan: PlannedSession): String = when {
        plan.note == WeeklyPlanner.UNAVAILABLE_NOTE -> "Niet beschikbaar"
        else -> shortKind(plan.kind)
    }

    private fun shortKind(kind: PlannedKind): String = when (kind) {
        PlannedKind.EASY -> "Rustig"
        PlannedKind.LONG -> "Lang"
        PlannedKind.TEMPO -> "Tempo"
        PlannedKind.INTERVAL -> "Interval"
        PlannedKind.RECOVERY -> "Herstel"
        PlannedKind.RACE -> "Wedstrijd"
        PlannedKind.OTHER -> "Anders"
        PlannedKind.REST -> "Rust"
    }

    private fun shortAdvice(kind: AdviceKind): String = when (kind) {
        AdviceKind.REST -> "Rust"
        AdviceKind.RECOVERY -> "Herstel"
        AdviceKind.EASY -> "Rustig"
        AdviceKind.LONG -> "Lang"
        AdviceKind.TEMPO -> "Tempo"
        AdviceKind.INTERVAL -> "Interval"
        AdviceKind.RACE -> "Wedstrijd"
    }

    private fun kindKey(plan: PlannedSession?, runs: List<LoadSession>): String {
        if (plan != null && !plan.kind.isRest) return plannedKey(plan.kind)
        if (plan != null && plan.kind.isRest) return "rest"
        val hardest = runs.maxByOrNull { it.cls.severity } ?: return "none"
        return when (hardest.cls) {
            SessionClass.EASY -> "easy"
            SessionClass.LONG -> "long"
            SessionClass.TEMPO -> "tempo"
            SessionClass.INTERVAL -> "interval"
            SessionClass.RACE -> "race"
            SessionClass.OTHER -> "none"
        }
    }

    private fun plannedKey(kind: PlannedKind): String = when (kind) {
        PlannedKind.EASY, PlannedKind.RECOVERY -> "easy"
        PlannedKind.LONG -> "long"
        PlannedKind.TEMPO -> "tempo"
        PlannedKind.INTERVAL -> "interval"
        PlannedKind.RACE -> "race"
        PlannedKind.OTHER, PlannedKind.REST -> "none"
    }

    private fun goalLabel(goal: RaceGoal): String {
        val distance = RaceFmt.distanceLabel(goal.distanceMeters)
        val name = goal.name?.takeIf { it.isNotBlank() }
        return if (name != null) "$name ($distance)" else distance
    }

    private fun goalShort(goal: RaceGoal): String = goal.name?.takeIf { it.isNotBlank() } ?: RaceFmt.distanceLabel(goal.distanceMeters)
}
