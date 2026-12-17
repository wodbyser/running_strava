package com.running.analysis

import com.running.coach.AdviceKind
import com.running.coach.DaySource
import com.running.coach.ReasonTone
import com.running.coach.WeeklyConfidence
import com.running.coach.WeeklyMode
import com.running.coach.WeeklyPlan
import com.running.coach.WeeklyPlanDay
import com.running.coach.WeeklyPlanner
import com.running.coach.WhatIf
import com.running.load.SessionClass
import com.running.plan.PlanDescription
import com.running.plan.PlanStatus
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import java.time.DayOfWeek
import com.running.strava.analysis.Format
import java.time.LocalDate

/** One stat under the conclusion of the week. */
data class WeekStat(
    val label: String,
    val value: String,
    val sub: String? = null,
    val tone: String = "tone-neutral",
)

/** One day card. Everything is already formatted text; no decision lives here. */
data class WeekDayCard(
    val dateIso: String,
    val dayName: String,
    val dayShort: String,
    val isToday: Boolean,
    val isPast: Boolean,
    val kind: String,
    val tone: String,
    val source: String,
    val sourceCss: String,
    val confidence: String?,
    val detail: String?,
    val planned: String?,
    val done: String?,
    val reasonTitle: String?,
    val reasonDetail: String?,
    val changeNote: String?,
    val status: String?,
    val statusCss: String,
    val scenarioNote: String?,
    val unavailable: Boolean,
    val unknown: Boolean,
    val canAskWhatIf: Boolean,
    /** Colour key of the recommended kind: rest, easy, long, tempo, interval, race or none. */
    val kindKey: String,
    /** The owner's own plan for the day, without prefix. Null when nothing was planned. */
    val planLine: String?,
    /** One short verdict for the day: "Volgens plan", "Aangepast", "Alleen advies", or what happened for a past day. */
    val verdict: String?,
    val verdictCss: String,
    /** Heading above the first day of each calendar week when the view shows more than one week. */
    val weekHeading: String?,
)

/** Everything the week page shows. */
data class WeekView(
    val weekLabel: String,
    val range: String,
    val heroTitle: String,
    val heroSub: String,
    val stats: List<WeekStat>,
    val days: List<WeekDayCard>,
    val warnings: List<String>,
    val confidenceLabel: String,
    val confidenceNote: String,
    val modeLabel: String,
    val weekIso: String,
    val daysParam: String,
    val modeParam: String,
    val prevUrl: String,
    val nextUrl: String,
    val url7: String,
    val url14: String,
    val urlPlanMode: String,
    val urlRecommendMode: String,
    val scenarioTitle: String?,
    val scenarioSub: String?,
    val scenarioDateIso: String?,
    val scenarioClearUrl: String?,
)

/**
 * Formats the deterministic [com.running.coach.WeeklyPlan] for the page. No threshold, no recommendation and no date
 * calculation lives here: the planner decides, this class only writes Dutch sentences around it.
 */
object WeeklyPageBuilder {
    fun build(plan: WeeklyPlan, whatIf: WhatIf? = null, base: WeeklyPlan? = null): WeekView {
        val today = plan.todayPlan?.date
        val multiWeek = plan.dayPlans.map { it.date.with(DayOfWeek.MONDAY) }.distinct().size > 1
        val scenarioDay = whatIf?.let { w -> plan.dayPlans.firstOrNull { it.date == w.date } }
        return WeekView(
            weekLabel = "Week van ${PerfDates.dayShort(plan.startDate)}",
            range = PerfDates.range(plan.startDate, plan.endDate),
            heroTitle = heroTitle(plan, scenarioDay),
            heroSub = heroSub(plan),
            stats = stats(plan),
            days = plan.dayPlans.mapIndexed { index, day ->
                val heading = (index == 0 || day.date.dayOfWeek == DayOfWeek.MONDAY) && multiWeek
                day(
                    day, today, if (whatIf == null) null else base?.dayPlans?.firstOrNull { b -> b.date == day.date },
                    if (heading) "Week van ${PerfDates.dayShort(day.date.with(DayOfWeek.MONDAY))}" else null,
                )
            },
            warnings = plan.warnings,
            confidenceLabel = plan.confidence.label,
            confidenceNote = confidenceNote(plan),
            modeLabel = plan.mode.label,
            weekIso = plan.startDate.toString(),
            daysParam = plan.days.toString(),
            modeParam = plan.mode.name,
            prevUrl = "/week?" + query(plan, week = plan.startDate.minusWeeks(1), days = plan.days, mode = plan.mode),
            nextUrl = "/week?" + query(plan, week = plan.startDate.plusWeeks(1), days = plan.days, mode = plan.mode),
            url7 = "/week?" + query(plan, days = 7, mode = plan.mode),
            url14 = "/week?" + query(plan, days = 14, mode = plan.mode),
            urlPlanMode = "/week?" + query(plan, days = plan.days, mode = WeeklyMode.OPTIMIZE_PLAN),
            urlRecommendMode = "/week?" + query(plan, days = plan.days, mode = WeeklyMode.RECOMMEND),
            scenarioTitle = scenarioDay?.let { "Wat als je op ${PerfDates.dayLong(it.date)} ${label(it.whatIf)} doet?" },
            scenarioSub = scenarioDay?.let { scenarioSub(it, base) },
            scenarioDateIso = scenarioDay?.date?.toString(),
            scenarioClearUrl = if (whatIf == null) null else "/week?" + query(plan, days = plan.days, mode = plan.mode),
        )
    }

    // ------------------------------------------------------------------ conclusion

    /** True when the whole shown period lies before today: the week is measured, not a forecast. */
    private fun isPast(plan: WeeklyPlan): Boolean = plan.endDate.isBefore(plan.today)

    private fun span(plan: WeeklyPlan): String = when {
        isPast(plan) -> if (plan.days > WeeklyPlanner.WEEK_DAYS) "Die twee weken" else "Die week"
        plan.days > WeeklyPlanner.WEEK_DAYS -> "De komende twee weken"
        plan.startDate.isAfter(plan.today) -> "Die week"
        else -> "Deze week"
    }

    private fun heroTitle(plan: WeeklyPlan, scenarioDay: WeeklyPlanDay?): String {
        val live = plan.dayPlans.filter { !it.date.isBefore(plan.today) }
        if (scenarioDay != null) {
            return "Wat als je op ${PerfDates.dayShort(scenarioDay.date)} ${label(scenarioDay.whatIf).lowercase()} doet?"
        }
        val pain = live.any { it.advice?.rule == "pijn" }
        if (pain) return "Rust zolang je pijn hebt"
        val races = plan.stats.raceDates
        val period = span(plan)
        if (races.isNotEmpty()) return "Afbouwen naar je wedstrijd op ${PerfDates.dayShort(races.first())}"
        val training = plan.stats.runDays
        val rest = plan.stats.restDays
        return when {
            training == 0 -> "$period geen trainingen"
            rest == 0 -> "$period $training ${if (training == 1) "training" else "trainingen"}"
            else -> "$period $training ${if (training == 1) "training" else "trainingen"} en $rest rustdag${if (rest == 1) "" else "en"}"
        }
    }

    private fun kmRange(low: Double, high: Double): String =
        if (low == high) "${one(high)} km" else "${one(low)}–${one(high)} km"

    private fun heroSub(plan: WeeklyPlan): String {
        val s = plan.stats
        val parts = mutableListOf<String>()
        val low = s.kmLow
        val high = s.kmHigh
        if (low != null && high != null) {
            val bound = if (s.totalsAreLowerBound) " (ondergrens)" else ""
            parts += kmRange(low, high) + bound
        }
        s.longRunDate?.let { parts += "lange duurloop op ${PerfDates.dayLong(it).substringBefore(' ')}" }
        if (s.qualityDays > 0) parts += "${s.qualityDays} kwaliteit${if (s.qualityDays == 1) "" else "en"}"
        if (parts.isEmpty()) return "De verdeling komt uit je eigen trainingsgeschiedenis."
        return "Samen ${parts.joinToString(", ")}. De verdeling komt uit je eigen ritme."
    }

    // ------------------------------------------------------------------ stats

    private fun stats(plan: WeeklyPlan): List<WeekStat> {
        val s = plan.stats
        val training = s.runDays
        val quality = s.qualityDays
        val low = s.kmLow
        val high = s.kmHigh
        val km = if (low != null && high != null) kmRange(low, high) else "onbekend"
        val kmSub = when {
            s.plannedKm > 0 -> "eigen plan: ${one(s.plannedKm)} km"
            s.totalsAreLowerBound -> "${s.daysWithoutEstimate} dag zonder schatting"
            isPast(plan) -> "gelopen"
            else -> "geen afstand in je plan"
        }
        return listOf(
            WeekStat(
                "Trainingen",
                "$training",
                if (quality > 0) "$quality kwaliteit, ${s.runDays - quality} rustig" else "allemaal rustig",
                "tone-neutral",
            ),
            WeekStat("Afstand", km, kmSub, "tone-neutral"),
            WeekStat(
                "Rustdagen",
                "${s.restDays}",
                if (s.restDays == 0) "elke dag een training" else "rust is ook training",
                "tone-neutral",
            ),
            WeekStat(
                "Lange duurloop",
                s.longRunDate?.let { PerfDates.dayLong(it).substringBefore(' ') } ?: "geen",
                s.longRunDate?.let { PerfDates.dayShort(it) } ?: "niet in deze week",
                if (s.longRunDate != null) "tone-neutral" else "tone-none",
            ),
            WeekStat(
                "Zekerheid",
                plan.confidence.label,
                confidenceNote(plan),
                when (plan.confidence) {
                    WeeklyConfidence.HIGH -> "tone-good"
                    WeeklyConfidence.MEDIUM -> "tone-uncertain"
                    WeeklyConfidence.LOW -> "tone-none"
                },
            ),
        )
    }

    private fun confidenceNote(plan: WeeklyPlan): String = when (plan.confidence) {
        WeeklyConfidence.HIGH -> if (isPast(plan)) "alle dagen zijn gemeten" else "vandaag gemeten, de rest is een verwachting"
        WeeklyConfidence.MEDIUM -> if (plan.days > 7) "tweede week is een vooruitblik" else "dagen na vandaag zijn een verwachting"
        WeeklyConfidence.LOW -> "weinig of onvolledige gegevens"
    }

    // ------------------------------------------------------------------ one day

    private fun day(day: WeeklyPlanDay, today: LocalDate?, base: WeeklyPlanDay?, weekHeading: String?): WeekDayCard {
        val kind = day.kind
        val source = day.source
        val unknown = source == DaySource.UNKNOWN
        val unavailable = source == DaySource.UNAVAILABLE
        val reason = day.advice?.reasons?.firstOrNull { it.tone == ReasonTone.KEY }
        // A what-if is a question, not an order: the daily check may refuse or soften it. Say so, otherwise the card
        // looks as if the requested session were ignored.
        val requestedWhatIf = day.whatIf?.let { AdviceKind.of(it.kind) }
        val scenarioNote = when {
            requestedWhatIf != null && requestedWhatIf != day.kind ->
                "Gevraagd: ${day.whatIf?.kind?.label?.lowercase()}; dat past hier nu niet, dus het blijft " +
                    "${kind?.label?.lowercase() ?: "rustig"}."
            base != null && base.kind != day.kind -> "Zonder wat-als: ${base.kind?.label ?: "onbekend"}"
            else -> null
        }
        return WeekDayCard(
            dateIso = day.date.toString(),
            dayName = PerfDates.dayLong(day.date).substringBefore(' '),
            dayShort = PerfDates.dayShort(day.date),
            isToday = day.date == today,
            isPast = today != null && day.date.isBefore(today),
            kind = when {
                unavailable -> "Niet beschikbaar"
                unknown -> "Onbekend"
                kind == null && day.done.isNotEmpty() -> "Andere activiteit"
                kind == null -> "Geen training"
                else -> kind.label
            },
            tone = tone(kind, unknown, unavailable),
            source = source.label,
            sourceCss = sourceCss(source),
            confidence = if (source == DaySource.FORECAST || source == DaySource.WHAT_IF) {
                "zekerheid: ${day.confidence.label}"
            } else null,
            detail = detail(day),
            planned = day.plan?.let { "Plan: ${PlanDescription.full(it)}${it.plannedDistanceKm?.let { km -> " (" + one(km) + " km)" } ?: ""}" },
            done = done(day),
            reasonTitle = if (unavailable || unknown) null else reason?.title,
            reasonDetail = if (unavailable || unknown) null else reason?.detail,
            changeNote = day.changeNote,
            status = status(day.planStatus),
            statusCss = statusCss(day.planStatus),
            scenarioNote = scenarioNote,
            unavailable = unavailable,
            unknown = unknown,
            canAskWhatIf = today == null || !day.date.isBefore(today),
            kindKey = if (unknown || unavailable) "none" else kindKey(kind),
            planLine = day.plan?.let { "${PlanDescription.full(it)}${it.plannedDistanceKm?.let { km -> " (" + one(km) + " km)" } ?: ""}" },
            verdict = verdict(day, today, unknown, unavailable),
            verdictCss = verdictCss(day, today, unknown, unavailable),
            weekHeading = weekHeading,
        )
    }

    private fun isPast(day: WeeklyPlanDay, today: LocalDate?) = today != null && day.date.isBefore(today)

    private fun differsFromPlan(day: WeeklyPlanDay): Boolean {
        val plan = day.plan ?: return false
        val kind = day.kind ?: return false
        return AdviceKind.of(plan.kind) != kind
    }

    private fun verdict(day: WeeklyPlanDay, today: LocalDate?, unknown: Boolean, unavailable: Boolean): String? = when {
        unavailable -> "Kan niet"
        unknown -> null
        isPast(day, today) -> status(day.planStatus) ?: day.source.label
        day.whatIf != null -> "Wat-als"
        day.plan == null -> "Alleen advies"
        differsFromPlan(day) -> "Aangepast"
        else -> "Volgens plan"
    }

    private fun verdictCss(day: WeeklyPlanDay, today: LocalDate?, unknown: Boolean, unavailable: Boolean): String = when {
        unavailable || unknown -> "tone-none"
        isPast(day, today) -> statusCss(day.planStatus)
        day.whatIf != null -> "tone-uncertain"
        day.plan == null -> "tone-neutral"
        differsFromPlan(day) -> "tone-uncertain"
        else -> "tone-good"
    }

    private fun kindKey(kind: AdviceKind?): String = when (kind) {
        null -> "none"
        AdviceKind.REST -> "rest"
        AdviceKind.RECOVERY, AdviceKind.EASY -> "easy"
        AdviceKind.LONG -> "long"
        AdviceKind.TEMPO -> "tempo"
        AdviceKind.INTERVAL -> "interval"
        AdviceKind.RACE -> "race"
    }

    private fun detail(day: WeeklyPlanDay): String? {
        val advice = day.advice
        if (advice != null) {
            val parts = listOfNotNull(advice.distanceText, advice.durationText)
            if (parts.isNotEmpty()) return parts.joinToString(" · ")
        }
        if (day.doneKm > 0.0) {
            val minutes = (day.done.sumOf { it.movingSeconds } / 60.0).toInt()
            return "${one(day.doneKm)} km · $minutes min"
        }
        return null
    }

    private fun done(day: WeeklyPlanDay): String? {
        if (day.done.isEmpty()) return null
        val names = day.done.joinToString(", ") { it.name }
        val km = day.doneKm
        return "Gedaan: $names · ${one(km)} km"
    }

    private fun label(plan: PlannedSession?): String = plan?.kind?.label ?: "deze training"

    private fun scenarioSub(day: WeeklyPlanDay, base: WeeklyPlan?): String {
        val normal = base?.dayPlans?.firstOrNull { it.date == day.date }
        val advice = day.advice
        val what = advice?.let { listOfNotNull(it.distanceText, it.durationText).joinToString(" · ") }
        val requested = day.whatIf?.let { AdviceKind.of(it.kind) }
        return listOfNotNull(
            what?.takeIf { it.isNotBlank() }?.let { "Advies: $what." },
            if (requested != null && requested != day.kind) {
                "De gevraagde training past hier nu niet; de dagelijkse controle houdt het bij " +
                    "${day.kind?.label?.lowercase() ?: "rust"}."
            } else null,
            if (normal != null && normal.kind != day.kind) {
                "Zonder deze ingreep: ${normal.kind?.label ?: "onbekend"}."
            } else null,
        ).joinToString(" ").ifBlank { "De rest van de week is opnieuw beoordeeld." }
    }

    private fun tone(kind: AdviceKind?, unknown: Boolean, unavailable: Boolean): String = when {
        unknown -> "tone-none"
        unavailable -> "tone-none"
        kind == null -> "tone-none"
        kind == AdviceKind.REST -> "tone-none"
        kind.isHard -> "tone-key"
        else -> "tone-neutral"
    }

    private fun sourceCss(source: DaySource): String = when (source) {
        DaySource.DONE -> "pill tone-good"
        DaySource.REST -> "pill tone-none"
        DaySource.PLAN_PAST -> "pill tone-neutral"
        DaySource.TODAY -> "pill tone-key"
        DaySource.FORECAST -> "pill tone-neutral"
        DaySource.WHAT_IF -> "pill tone-uncertain"
        DaySource.UNAVAILABLE -> "pill tone-none"
        DaySource.UNKNOWN -> "pill tone-none"
    }

    private fun status(status: PlanStatus): String? = when (status) {
        PlanStatus.NO_PLAN -> null
        else -> status.label
    }

    private fun statusCss(status: PlanStatus): String = when (status) {
        PlanStatus.DONE, PlanStatus.REST_DONE -> "tone-good"
        PlanStatus.MISSED, PlanStatus.REST_BROKEN -> "tone-bad"
        PlanStatus.EXTRA, PlanStatus.DIFFERENT -> "tone-uncertain"
        else -> "tone-neutral"
    }

    // ------------------------------------------------------------------ helpers

    private fun query(plan: WeeklyPlan, week: LocalDate = plan.startDate, days: Int, mode: WeeklyMode): String =
        "week=$week&days=$days&mode=${mode.name}"

    private fun one(value: Double): String = Format.decimal(value, 1)
}

