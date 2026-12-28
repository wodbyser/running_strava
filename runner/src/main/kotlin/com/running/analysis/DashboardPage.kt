package com.running.analysis

import com.running.coach.AdviceKind
import com.running.coach.DailyAdvice
import com.running.coach.WeeklyPlan
import com.running.coach.WeeklyPlanDay
import com.running.garmin.recovery.HrvClassifier
import com.running.garmin.recovery.SustainedDirection
import com.running.load.OwnLevel
import com.running.load.SessionClass
import com.running.pain.PainEntry
import com.running.pain.PainTrend
import com.running.plan.PlannedKind
import com.running.race.LoggedPrediction
import com.running.race.RaceGoal
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.Format
import com.running.strava.analysis.speedMs
import com.running.strava.analysis.performance.FitnessView
import com.running.strava.domain.Activity
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One narrow line above the header. Only shown when something needs action (improvement plan 3.1). */
data class DashSignal(val text: String, val href: String, val cta: String)

/** One status tile: a word, a supporting fact, an explicit period and (for predictions) an estimate tag. */
data class DashTile(
    val key: String,
    val label: String,
    val word: String,
    val stat: String?,
    val period: String?,
    val tag: String?,
    val tone: String,
    val href: String,
)

/** One day of the week strip: what was planned (hollow dot) and what was done (filled dot). */
data class DashWeekDay(
    val dateIso: String,
    val dayName: String,
    val dayNumber: String,
    val isToday: Boolean,
    val isPast: Boolean,
    val planned: Boolean,
    val plannedIntensity: String,
    val done: Boolean,
    val doneIntensity: String,
    val note: String,
    val title: String,
    val href: String,
)

/** Planned, completed and remaining kilometres of the week. Unknown distances are never summed as zero. */
data class DashWeekTotals(
    val done: String,
    val planned: String?,
    val remaining: String?,
    /** Planned non-rest sessions on today or later that are not done yet; null when the week has no plan. */
    val remainingSessions: Int?,
    val progressPct: Int?,
    val note: String?,
)

data class DashWeek(
    val title: String,
    val subtitle: String,
    val days: List<DashWeekDay>,
    val totals: DashWeekTotals,
    val openUrl: String,
    val prevUrl: String?,
    val nextUrl: String?,
)

/** One heart-rate zone of the last run, as a share of the measured time. */
data class DashZone(val label: String, val pct: Double, val minutes: String, val range: String)

data class DashRun(
    val id: Long,
    val name: String,
    val date: String,
    val distance: String,
    val pace: String,
    val duration: String,
    val hr: String,
    val verdict: String,
    val tone: String,
    val zones: List<DashZone>,
    val href: String,
)

/** The hero of the dashboard: today's training. */
data class DashboardHero(
    val kind: String,
    /** Presentation status with the tone that belongs to it, e.g. Training aanbevolen · voorzichtig. */
    val status: String,
    /** Pill colour class matching the hero accent: is-ok, is-warn, is-alert or is-na. */
    val statusCss: String,
    val css: String,
    val distance: String?,
    val duration: String?,
    val why: String,
    val alternative: String?,
    val raceLine: String?,
)

data class DashboardPage(
    val greeting: String,
    val dateLong: String,
    val updated: String,
    val syncPossible: Boolean,
    val signal: DashSignal?,
    val periodLabel: String,
    val periodDescription: String,
    val hero: DashboardHero?,
    val tiles: List<DashTile>,
    val totals: String,
    val week: DashWeek?,
    val lastRun: DashRun?,
)

/** Everything the builder reads. Assembled by `FrontendController.dashboard`. */
data class DashboardInput(
    val today: LocalDate,
    val now: LocalTime,
    val periodLabel: String,
    val periodDescription: String,
    /** The chosen period as an inclusive range of activity-local dates. */
    val range: com.running.strava.analysis.DateRange,
    /** Runs inside the chosen period, for the totals and the condition sparkline. */
    val runs: List<Activity>,
    /** All runs, used to place the period on the time axis when it is open ended. */
    val todayPage: DailyAdvicePage?,
    val advice: DailyAdvice?,
    val snapshot: LoadSnapshot?,
    val week: WeeklyPlan?,
    val weekOpenUrl: String,
    val weekPrevUrl: String?,
    val weekNextUrl: String?,
    val fitness: FitnessView.Summary?,
    val trendDays: Int,
    val monthly: List<PeriodComparisonService.MonthlyPoint>,
    val lastRun: TrainingRatingService.Rated?,
    val lastRunZones: List<DashZone>,
    val goal: RaceGoal?,
    /** Frozen predictions for the goal distance, oldest first. */
    val predictions: List<LoggedPrediction>,
    val lastSync: ZonedDateTime?,
    val painRecent: List<PainEntry>,
    val garminTodayMissing: Boolean,
    val syncPossible: Boolean,
    /** "?period=4w" (or the custom dates), appended to every tile link. */
    val periodQuery: String,
)

/**
 * Formats the coaching home screen (improvement plan 3.1). It adds no verdict: every tile shows what the page behind it
 * already concludes (`HrvClassifier`, the load conclusion, the condition trend, the frozen race prediction). Only dates,
 * numbers and Dutch sentences are written here.
 */
object DashboardPageBuilder {
    private val ROOT = Locale.ROOT
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", ROOT)

    fun build(i: DashboardInput): DashboardPage {
        return DashboardPage(
            greeting = greeting(i.now, i.today),
            dateLong = PerfDates.dayLongNoYear(i.today).replaceFirstChar { it.uppercase() },
            updated = updated(i.lastSync, i.today),
            syncPossible = i.syncPossible,
            signal = signal(i),
            periodLabel = i.periodLabel,
            periodDescription = i.periodDescription,
            hero = hero(i),
            tiles = tiles(i),
            totals = totals(i.runs),
            week = week(i),
            lastRun = lastRun(i),
        )
    }

    // ------------------------------------------------------------------ header

    private fun greeting(now: LocalTime, today: LocalDate): String {
        val h = now.hour
        val word = when {
            h < 12 -> "Goedemorgen"
            h < 18 -> "Goedemiddag"
            else -> "Goedenavond"
        }
        return "$word · ${PerfDates.dayLongNoYear(today)}"
    }

    private fun updated(lastSync: ZonedDateTime?, today: LocalDate): String {
        if (lastSync == null) return "nog niet bijgewerkt"
        val local = lastSync.withZoneSameInstant(ZoneId.systemDefault())
        val day = local.toLocalDate()
        val time = local.toLocalTime().format(TIME)
        return if (day == today) "laatst bijgewerkt om $time"
        else "laatst bijgewerkt op ${PerfDates.dayShort(day)} om $time"
    }

    /** At most one signal, and only when the owner can do something about it. */
    private fun signal(i: DashboardInput): DashSignal? {
        val worse = i.painRecent.filter { it.trend == PainTrend.WORSE }.maxByOrNull { it.date }
        if (worse != null) {
            return DashSignal(
                "Je klacht aan je ${worse.spot.label} wordt erger (${PerfDates.dayShort(worse.date)}). Noteer hoe het vandaag gaat.",
                "/pain#log",
                "Klacht noteren",
            )
        }
        if (i.garminTodayMissing) {
            return DashSignal(
                "Garmin heeft nog geen gegevens voor vandaag. Synchroniseer om je herstel te zien.",
                "/settings#gegevens",
                "Synchroniseren",
            )
        }
        val today = i.week?.todayPlan
        val usesPlan = i.week?.dayPlans?.any { it.plan != null } == true
        if (today != null && today.plan == null && usesPlan) {
            return DashSignal(
                "Vandaag staat nog niets in je weekplanning.",
                "/plan?week=${i.week.startDate}",
                "Plan maken",
            )
        }
        return null
    }

    // ------------------------------------------------------------------ hero

    private fun hero(i: DashboardInput): DashboardHero? {
        val p = i.todayPage ?: return null
        val why = p.reasons.firstOrNull { it.css == "tone-key" }?.detail
            ?: p.reasons.firstOrNull()?.detail
            ?: p.lead
        val raceLine = if (p.goal != null && p.goalDays != null) "${p.goal} · ${p.goalDays}" else null
        val advice = i.advice
        val completed = advice?.rule == "training_al_gedaan"
        val kind = if (completed) "Training voltooid" else p.kind
        val baseStatus = when {
            completed -> "Vandaag afgerond"
            advice?.kind == AdviceKind.REST -> "Rustdag"
            advice?.kind == AdviceKind.RECOVERY -> "Herstel"
            advice?.kind == AdviceKind.RACE -> "Wedstrijddag"
            else -> "Training aanbevolen"
        }
        // The status pill carries the same tone as the hero accent, so a cautionary advice never shows a green pill.
        val (suffix, statusCss) = when (p.css) {
            "hero-ok" -> "" to "is-ok"
            "hero-warn" -> " · voorzichtig" to "is-warn"
            "hero-alert" -> " · let op" to "is-alert"
            else -> " · nog weinig data" to "is-na"
        }
        val status = baseStatus + suffix
        return DashboardHero(
            kind = kind,
            status = status,
            statusCss = statusCss,
            css = p.css,
            distance = p.distance,
            duration = p.duration,
            why = why,
            alternative = p.alternativeShort,
            raceLine = raceLine?.takeIf { i.advice?.daysToGoal?.let { d -> d in 0..7 } == true },
        )
    }

    // ------------------------------------------------------------------ tiles

    private fun tiles(i: DashboardInput): List<DashTile> {
        val out = mutableListOf<DashTile>()
        recovery(i)?.let { out += it }
        load(i)?.let { out += it }
        condition(i)?.let { out += it }
        race(i)?.let { out += it }
        return out
    }

    private fun recovery(i: DashboardInput): DashTile {
        val series = i.snapshot?.series
        val sustained = if (series != null && series.hrv.isNotEmpty()) {
            HrvClassifier.sustained(series.hrv, series.hrvBalancedLow, series.hrvBalancedUpper, i.today)
        } else {
            SustainedDirection.INSUFFICIENT
        }
        val (word, tone) = when (sustained) {
            SustainedDirection.HIGHER -> "hoger" to "tone-uncertain"
            SustainedDirection.LOWER -> "lager" to "tone-uncertain"
            SustainedDirection.NONE -> "in balans" to "tone-neutral"
            SustainedDirection.INSUFFICIENT -> "geen data" to "tone-none"
        }
        val latest = series?.hrv?.get(i.today)?.roundToInt()
        val (stat, period) = when {
            latest != null -> "HRV $latest ms" to "vannacht"
            series?.hrv?.isNotEmpty() == true && series.hrv.keys.max() < i.today ->
                "geen meting vannacht" to "laatste ${PerfDates.dayShort(series.hrv.keys.max())}"
            else -> "nog geen HRV-metingen" to null
        }
        return DashTile(
            key = "herstel",
            label = "Herstel",
            word = word,
            stat = stat,
            period = period,
            tag = null,
            tone = tone,
            href = "/recovery${i.periodQuery}",
        )
    }

    private fun load(i: DashboardInput): DashTile {
        val o = i.snapshot?.overview
        val level = o?.acuteBand?.level ?: OwnLevel.UNKNOWN
        val (word, tone) = when (level) {
            OwnLevel.HIGH -> "hoog" to "tone-uncertain"
            OwnLevel.LOW -> "laag" to "tone-uncertain"
            OwnLevel.NORMAL -> "gewoon" to "tone-neutral"
            OwnLevel.UNKNOWN -> "onbekend" to "tone-none"
        }
        val sum = o?.acute?.sum
        val diff = o?.differencePct
        val (stat, period) = when {
            sum == null -> "nog niet te berekenen" to null
            diff == null -> "${number(sum)} punten" to "in ${o?.windows?.acuteDays ?: 7} dagen"
            else -> "${number(sum)} punten" to
                "${Format.percent(abs(diff), 0)} ${if (diff >= 0) "boven" else "onder"} je gemiddelde week"
        }
        return DashTile(
            key = "belasting",
            label = "Belasting",
            word = word,
            stat = stat,
            period = period,
            tag = null,
            tone = tone,
            href = "/load${i.periodQuery}",
        )
    }

    private fun condition(i: DashboardInput): DashTile? {
        val f = i.fitness
        // Same wording as the condition page: a direction among the indicators, never a proven improvement.
        val (word, tone) = when {
            f == null || !f.hasSummary -> "geen data" to "tone-none"
            f.favourable > 0 && f.unfavourable == 0 -> "gunstige richting" to "tone-good"
            f.unfavourable > 0 && f.favourable == 0 -> "ongunstige richting" to "tone-bad"
            f.favourable > 0 && f.unfavourable > 0 -> "gemengd beeld" to "tone-neutral"
            else -> "geen richting" to "tone-neutral"
        }
        val summary = f != null && f.hasSummary
        val stat = if (summary) "${f!!.favourable} gunstig, ${f!!.unfavourable} ongunstig" else "nog te weinig runs voor een trend"
        val period = if (summary) "${i.trendDays} dagen · ${f!!.indicators.size} indicatoren" else null
        return DashTile(
            key = "conditie",
            label = "Conditie",
            word = word,
            stat = stat,
            period = period,
            tag = null,
            tone = tone,
            href = "/performance${i.periodQuery}#evolution",
        )
    }

    private fun race(i: DashboardInput): DashTile? {
        val goal = i.goal ?: return null
        val rows = i.predictions.filter { abs(it.distanceMeters - goal.distanceMeters) < 1.0 }.sortedBy { it.date }
        val latest = rows.lastOrNull()
        val days = java.time.temporal.ChronoUnit.DAYS.between(i.today, goal.date)
        val label = goal.name?.takeIf { it.isNotBlank() } ?: RaceFmt.distanceLabel(goal.distanceMeters)
        val sub = when {
            days < 0 -> "$label · geweest"
            days == 0L -> "$label · vandaag"
            else -> "$label · nog ${RaceFmt.days(days)}"
        }
        if (latest == null) {
            return DashTile(
                "wedstrijd", "Wedstrijd", "geen data",
                "$sub · open Wedstrijd voor een voorspelling", null, null,
                "tone-none", "/race${i.periodQuery}",
            )
        }
        val target = goal.targetSeconds?.let { " · doel ${RaceFmt.time(it.toDouble())}" }.orEmpty()
        return DashTile(
            key = "wedstrijd",
            label = "Wedstrijd",
            word = RaceFmt.time(latest.seconds),
            stat = sub + target,
            period = null,
            tag = "schatting",
            tone = "tone-neutral",
            href = "/race${i.periodQuery}",
        )
    }

    // ------------------------------------------------------------------ totals

    private fun totals(runs: List<Activity>): String {
        if (runs.isEmpty()) return "Geen runs in deze periode."
        val km = runs.sumOf { it.distance.toDouble() } / 1000.0
        val seconds = runs.sumOf { it.movingTime }
        val elevation = runs.sumOf { it.totalElevationGain.toDouble() }
        val hours = seconds / 3600
        val time = "${hours.toInt()} u ${((seconds % 3600) / 60).toString().padStart(2, '0')}"
        val kmText = if (km >= 100) number(km) else one(km)
        return listOf(
            "$kmText km",
            "${runs.size} ${if (runs.size == 1) "run" else "runs"}",
            time,
            "${number(elevation.roundToInt().toDouble())} hm",
        ).joinToString(" · ")
    }

    // ------------------------------------------------------------------ week

    private fun week(i: DashboardInput): DashWeek? {
        val plan = i.week ?: return null
        val days = plan.dayPlans.take(7).map { day ->
            val planKind = day.plan?.kind
            val doneKind = day.done.maxByOrNull { intensityRank(it.cls) }?.cls
            DashWeekDay(
                dateIso = day.date.toString(),
                dayName = PerfDates.dayLong(day.date).substringBefore(' ').take(2),
                dayNumber = day.date.dayOfMonth.toString(),
                isToday = day.date == plan.today,
                isPast = day.date.isBefore(plan.today),
                planned = planKind != null && !planKind.isRest,
                plannedIntensity = intensity(planKind),
                done = day.done.isNotEmpty(),
                doneIntensity = intensity(doneKind),
                note = note(day),
                title = title(day),
                href = i.weekOpenUrl,
            )
        }
        val totals = weekTotals(plan)
        return DashWeek(
            title = "Week van ${PerfDates.dayShort(plan.startDate)}",
            subtitle = PerfDates.range(plan.startDate, plan.endDate),
            days = days,
            totals = totals,
            openUrl = i.weekOpenUrl,
            prevUrl = i.weekPrevUrl,
            nextUrl = i.weekNextUrl,
        )
    }

    /**
     * Kilometres of the week in the owner's own plan. A planned training without a distance makes the planned total
     * incomplete, so remaining kilometres and the progress bar stay hidden instead of implying a full plan.
     */
    private fun weekTotals(plan: WeeklyPlan): DashWeekTotals {
        val done = plan.stats.doneKm
        val planned = plan.stats.plannedKm
        val missingDistance = plan.dayPlans.any { day ->
            val p = day.plan
            p != null && !p.kind.isRest && p.plannedDistanceKm == null
        }
        // Only sessions that are explicitly in the owner's plan, fall on today or later and have no run yet.
        val remainingSessions = if (planned > 0.0) {
            plan.dayPlans.count { day ->
                val dayPlan = day.plan
                !day.date.isBefore(plan.today) &&
                    dayPlan != null && !dayPlan.kind.isRest &&
                    day.done.isEmpty()
            }
        } else {
            null
        }
        return when {
            planned > 0.0 && !missingDistance -> DashWeekTotals(
                done = "${one(done)} km",
                planned = "${one(planned)} km",
                remaining = "${one(maxOf(0.0, planned - done))} km",
                remainingSessions = remainingSessions,
                // May exceed 100 when more was run than planned; <progress max="100"> clamps the bar itself.
                progressPct = ((done / planned) * 100).roundToInt(),
                note = null,
            )
            planned > 0.0 -> DashWeekTotals(
                done = "${one(done)} km",
                planned = null,
                remaining = null,
                remainingSessions = remainingSessions,
                progressPct = null,
                note = "Niet elke geplande training heeft een afstand.",
            )
            else -> DashWeekTotals(
                done = "${one(done)} km",
                planned = null,
                remaining = null,
                remainingSessions = null,
                progressPct = null,
                note = null,
            )
        }
    }

    private fun note(day: WeeklyPlanDay): String {
        val plan = day.plan
        val kind = day.kind
        return when {
            day.done.isNotEmpty() -> day.done.joinToString(", ") { it.name } + " · " + one(day.doneKm) + " km"
            plan != null -> planText(plan, " · ")
            kind != null -> kind.label
            else -> "geen training"
        }
    }

    private fun title(day: WeeklyPlanDay): String {
        val parts = mutableListOf(PerfDates.dayLong(day.date))
        val plan = day.plan
        if (plan != null) parts += "plan: " + planText(plan, " (") + if (plan.plannedDistanceKm != null) ")" else ""
        if (day.done.isNotEmpty()) parts += "gedaan: " + day.done.joinToString(", ") { it.name }
        val kind = day.kind
        if (kind != null) parts += "advies: " + kind.label
        return parts.joinToString(" · ")
    }

    /** The planned session as one phrase; [kmPrefix] is the separator before the distance. */
    private fun planText(plan: com.running.plan.PlannedSession, kmPrefix: String): String {
        val km = plan.plannedDistanceKm ?: return plan.kind.label
        val closed = if (kmPrefix == " (") ")" else ""
        return plan.kind.label + kmPrefix + one(km) + " km$closed"
    }

    private fun intensity(kind: PlannedKind?): String = when (kind) {
        PlannedKind.INTERVAL, PlannedKind.TEMPO, PlannedKind.RACE -> "intensity-quality"
        PlannedKind.LONG -> "intensity-long"
        PlannedKind.EASY, PlannedKind.RECOVERY -> "intensity-easy"
        PlannedKind.REST -> "intensity-rest"
        else -> "intensity-none"
    }

    private fun intensity(kind: AdviceKind?): String = when (kind) {
        AdviceKind.INTERVAL, AdviceKind.TEMPO, AdviceKind.RACE -> "intensity-quality"
        AdviceKind.LONG -> "intensity-long"
        AdviceKind.EASY, AdviceKind.RECOVERY -> "intensity-easy"
        AdviceKind.REST -> "intensity-rest"
        null -> "intensity-none"
    }

    private fun intensity(sessionClass: SessionClass?): String = when (sessionClass) {
        SessionClass.INTERVAL, SessionClass.TEMPO, SessionClass.RACE -> "intensity-quality"
        SessionClass.LONG -> "intensity-long"
        SessionClass.EASY -> "intensity-easy"
        SessionClass.OTHER -> "intensity-none"
        null -> "intensity-none"
    }

    private fun intensityRank(c: SessionClass?): Int = when (c) {
        SessionClass.RACE -> 6
        SessionClass.INTERVAL -> 5
        SessionClass.TEMPO -> 4
        SessionClass.LONG -> 3
        SessionClass.EASY -> 1
        SessionClass.OTHER -> 0
        null -> 0
    }

    // ------------------------------------------------------------------ last run

    private fun lastRun(i: DashboardInput): DashRun? {
        val rated = i.lastRun ?: return null
        val a = rated.activity
        val view = TrainingRatingPageBuilder.build(a, rated.assessment)
        return DashRun(
            id = a.id,
            name = a.name,
            date = PerfDates.day(ActivityTime.localDate(a)),
            distance = Format.km(a.distance),
            pace = Format.pace(a.speedMs()),
            duration = Format.duration(a.movingTime),
            hr = Format.hr(a.averageHeartrate),
            verdict = view.hero.headline,
            tone = view.hero.levelTone.css,
            zones = i.lastRunZones,
            href = "/activity/${a.id}",
        )
    }

    // ------------------------------------------------------------------ helpers

    private fun number(v: Double): String = Format.integer(v.roundToInt())

    private fun one(v: Double): String = Format.decimal(v, 1)
}
