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
import java.time.Duration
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

/** One polyline inside a sparkline. [points] is an SVG path ("x,y x,y"), [count] the number of points. */
data class SparkSegment(val points: String, val css: String, val dotted: Boolean, val count: Int)

/** A small trend line next to a tile. Server-rendered SVG: no chart library and no JavaScript. */
data class Sparkline(val label: String, val segments: List<SparkSegment>) {
    val hasData: Boolean get() = segments.any { it.count >= 2 }
}

/** One status tile: a word, a sub line and a sparkline. The link opens the page behind it with the same period. */
data class DashTile(
    val key: String,
    val label: String,
    val word: String,
    val sub: String,
    val tone: String,
    val href: String,
    val spark: Sparkline?,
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

data class DashWeek(
    val title: String,
    val subtitle: String,
    val days: List<DashWeekDay>,
    val kmLine: String,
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
            tiles = tiles(i, i.range),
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
        return DashboardHero(
            kind = p.kind,
            css = p.css,
            distance = p.distance,
            duration = p.duration,
            why = why,
            alternative = p.alternativeShort,
            raceLine = raceLine?.takeIf { i.advice?.daysToGoal?.let { d -> d in 0..7 } == true },
        )
    }

    // ------------------------------------------------------------------ tiles

    private fun tiles(i: DashboardInput, range: com.running.strava.analysis.DateRange): List<DashTile> {
        val out = mutableListOf<DashTile>()
        recovery(i, range)?.let { out += it }
        load(i, range)?.let { out += it }
        condition(i)?.let { out += it }
        race(i, range)?.let { out += it }
        return out
    }

    private fun recovery(i: DashboardInput, range: com.running.strava.analysis.DateRange): DashTile {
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
        val sub = when {
            latest != null -> "HRV vannacht $latest ms"
            series?.hrv?.isNotEmpty() == true && series.hrv.keys.max() < i.today -> "geen HRV vannacht, laatste meting ${PerfDates.dayShort(series.hrv.keys.max())}"
            else -> "nog geen HRV-metingen"
        }
        val values = series?.let { s ->
            dayValues(range, s.hrv.keys.maxOrNull(), i.today) { d -> s.hrv[d] }
        }.orEmpty()
        return DashTile(
            key = "herstel",
            label = "Herstel",
            word = word,
            sub = sub,
            tone = tone,
            href = "/recovery${i.periodQuery}",
            spark = sparkline("HRV per dag", listOf(values to "spark-a"), dotted = emptySet()),
        )
    }

    private fun load(i: DashboardInput, range: com.running.strava.analysis.DateRange): DashTile {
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
        val sub = when {
            sum == null -> "belasting nog niet te berekenen"
            diff == null -> "${sum.roundToInt()} punten in ${o?.windows?.acuteDays ?: 7} dagen"
            else -> "${sum.roundToInt()} punten, ${abs(diff).roundToInt()} % ${if (diff >= 0) "boven" else "onder"} je gemiddelde week"
        }
        val day = i.snapshot?.days.orEmpty()
        val values = dayValues(range, day.minOfOrNull { it.date }, i.today) { d -> day.firstOrNull { it.date == d }?.trimp }
        return DashTile(
            key = "belasting",
            label = "Belasting",
            word = word,
            sub = sub,
            tone = tone,
            href = "/load${i.periodQuery}",
            spark = sparkline("Belasting per dag", listOf(values to "spark-a"), dotted = emptySet()),
        )
    }

    private fun condition(i: DashboardInput): DashTile? {
        val f = i.fitness
        val (word, tone) = when {
            f == null || !f.hasSummary -> "geen data" to "tone-none"
            f.favourable > 0 && f.unfavourable == 0 -> "verbetert" to "tone-good"
            f.unfavourable > 0 && f.favourable == 0 -> "verslechtert" to "tone-bad"
            else -> "stabiel" to "tone-neutral"
        }
        val sub = when {
            f == null || !f.hasSummary -> "nog te weinig runs voor een trend"
            else -> "${f.favourable} gunstig, ${f.unfavourable} ongunstig · ${i.trendDays} dagen"
        }
        if (i.monthly.isEmpty()) {
            return DashTile("conditie", "Conditie", word, sub, tone, "/performance${i.periodQuery}", null)
        }
        val easy = i.monthly.map { it.easyEf }
        val interval = i.monthly.map { it.intervalEf }
        return DashTile(
            key = "conditie",
            label = "Conditie",
            word = word,
            sub = sub,
            tone = tone,
            href = "/performance${i.periodQuery}#evolution",
            spark = sparkline(
                "Efficiëntie van rustige lopen en intervallen per maand",
                listOf(easy to "spark-a", interval to "spark-b"),
                dotted = setOf(1),
            ),
        )
    }

    private fun race(i: DashboardInput, range: com.running.strava.analysis.DateRange): DashTile? {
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
            return DashTile("wedstrijd", "Wedstrijd", "geen data", "$sub · open Wedstrijd voor een voorspelling", "tone-none", "/race${i.periodQuery}", null)
        }
        val target = goal.targetSeconds?.let { " · doel ${RaceFmt.time(it.toDouble())}" }.orEmpty()
        val values = dayValues(range, rows.minOfOrNull { it.date }, i.today) { d -> rows.lastOrNull { it.date == d }?.seconds }
        return DashTile(
            key = "wedstrijd",
            label = "Wedstrijd",
            word = RaceFmt.time(latest.seconds),
            sub = sub + target,
            tone = "tone-neutral",
            href = "/race${i.periodQuery}",
            spark = sparkline("Voorspelde tijd per dag", listOf(values to "spark-a"), dotted = emptySet()),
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
        val planned = plan.stats.plannedKm
        val done = plan.stats.doneKm
        val kmLine = if (planned > 0.0) "${one(done)} van ${one(planned)} km" else "${one(done)} km gelopen"
        return DashWeek(
            title = "Week van ${PerfDates.dayShort(plan.startDate)}",
            subtitle = PerfDates.range(plan.startDate, plan.endDate),
            days = days,
            kmLine = kmLine,
            openUrl = i.weekOpenUrl,
            prevUrl = i.weekPrevUrl,
            nextUrl = i.weekNextUrl,
        )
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
        if (plan != null) parts += "plan: " + planText(plan, " (") + if (plan.distanceKm != null) ")" else ""
        if (day.done.isNotEmpty()) parts += "gedaan: " + day.done.joinToString(", ") { it.name }
        val kind = day.kind
        if (kind != null) parts += "advies: " + kind.label
        return parts.joinToString(" · ")
    }

    /** The planned session as one phrase; [kmPrefix] is the separator before the distance. */
    private fun planText(plan: com.running.plan.PlannedSession, kmPrefix: String): String {
        val km = plan.distanceKm ?: return plan.kind.label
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

    // ------------------------------------------------------------------ sparkline

    /**
     * One or two lines over the days of the period. Missing days stay gaps: never a zero. Lines share one scale so a
     * second line is really comparable with the first.
     */
    private fun sparkline(label: String, lines: List<Pair<List<Double?>, String>>, dotted: Set<Int>): Sparkline? {
        val all = lines.flatMap { it.first }.filterNotNull()
        if (all.size < 2) return null
        val min = all.min()
        val max = all.max()
        val flat = max - min <= 1e-9
        val span = if (flat) 1.0 else max - min
        val width = 100.0
        val height = 28.0
        val pad = 3.0
        val segments = mutableListOf<SparkSegment>()
        lines.forEachIndexed { index, (values, css) ->
            val n = values.size
            if (n < 2) return@forEachIndexed
            var current = mutableListOf<Pair<Double, Double>>()
            fun flush() {
                if (current.size >= 2) {
                    val points = current.joinToString(" ") { "${coord(it.first)},${coord(it.second)}" }
                    segments += SparkSegment(points, css, index in dotted, current.size)
                }
                current = mutableListOf()
            }
            values.forEachIndexed { i, v ->
                if (v == null) {
                    flush()
                } else {
                    val x = i * width / (n - 1)
                    // A flat line sits in the middle instead of on the bottom edge, where it reads as a border.
                    val y = if (flat) height / 2 else height - pad - (v - min) / span * (height - 2 * pad)
                    current += x to y
                }
            }
            flush()
        }
        return Sparkline(label, segments)
    }

    /** Values per day between the start and the end of the period; null for a day without a value. */
    private fun dayValues(
        range: com.running.strava.analysis.DateRange,
        firstKnown: LocalDate?,
        today: LocalDate,
        value: (LocalDate) -> Double?,
    ): List<Double?> {
        val start = listOfNotNull(range.from, firstKnown).maxOrNull() ?: return emptyList()
        val end = listOfNotNull(range.till, today).minOrNull() ?: today
        if (start.isAfter(end)) return emptyList()
        val days = Duration.between(start.atStartOfDay(), end.plusDays(1).atStartOfDay()).toDays().toInt()
        if (days <= 0) return emptyList()
        // A year or more of days is compressed into at most ~370 points, so the SVG stays small.
        val step = maxOf(1, (days + 369) / 370)
        return (0 until days step step).map { value(start.plusDays(it.toLong())) }
    }

    private fun number(v: Double): String =
        "%,d".format(ROOT, v.roundToInt()).replace(',', '.')

    private fun one(v: Double): String = "%.1f".format(ROOT, v).replace('.', ',')

    /** SVG coordinates always use a dot and two decimals, whatever the machine's locale says. */
    private fun coord(v: Double): String = "%.2f".format(ROOT, v)
}
