package com.running.analysis

import com.running.plan.PlanDay
import com.running.plan.PlanMath
import com.running.plan.PlanRepository
import com.running.plan.PlanTargetPace
import com.running.plan.PlanWeekReport
import com.running.plan.PlanWeekSummary
import com.running.plan.PlannedForm
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.plan.PlannedStep
import com.running.plan.PlannedSteps
import org.springframework.stereotype.Service
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Assembly of one planned week and the only writer of the `planned_session` table. What was actually run and its load
 * come from the same load analysis as the Belasting page, so the two pages never disagree. Nothing is cached: a plan is
 * written on this page and must show up immediately.
 */
@Service
class PlanService(
    private val repository: PlanRepository,
    private val loadService: LoadService,
) {
    fun today(): LocalDate = loadService.today()

    /** Monday of the week that contains [requested], or the current week. */
    fun weekStart(requested: LocalDate?): LocalDate = (requested ?: today()).with(DayOfWeek.MONDAY)

    fun week(requested: LocalDate? = null): PlanWeekReport {
        val snapshot = loadService.snapshot()
        val today = snapshot.today
        val start = (requested ?: today).with(DayOfWeek.MONDAY)
        val end = start.plusDays(6)
        val firstHistory = start.minusWeeks((PlanMath.HISTORY_WEEKS - 1).toLong())

        val plans = repository.findBetween(firstHistory, end).associateBy { it.date }
        val rates = PlanMath.rates(snapshot.sessions, today)
        val runsByDay = snapshot.sessions.filter { it.isRun }.groupBy { it.date }

        fun day(date: LocalDate): PlanDay {
            val plan = plans[date]
            val sessions = runsByDay[date].orEmpty()
            return PlanDay(
                date = date,
                plan = plan,
                estimate = plan?.let { PlanMath.estimate(it, rates[it.kind]) },
                sessions = sessions,
                status = PlanMath.status(date, plan, sessions, today),
            )
        }

        val days = (0L..6L).map { day(start.plusDays(it)) }
        val allWeeks = (0 until PlanMath.HISTORY_WEEKS).map { index ->
            val weekStart = firstHistory.plusWeeks(index.toLong())
            val weekDays = (0L..6L).map { day(weekStart.plusDays(it)) }
            PlanWeekSummary(
                weekStart = weekStart,
                totals = PlanMath.totals(weekDays),
                hasPlan = weekDays.any { it.plan != null },
            )
        }
        // No rows of dashes at the start: the history begins at the first week with a plan or a training.
        val history = allWeeks.dropWhile { !it.hasPlan && it.totals.doneCount == 0 }.ifEmpty { allWeeks.takeLast(1) }

        return PlanWeekReport(
            weekStart = start,
            weekEnd = end,
            today = today,
            days = days,
            totals = PlanMath.totals(days),
            history = history,
            usual = PlanMath.usual(snapshot.overview.weeks.map { it.week }, start),
            rates = rates,
        )
    }

    fun plansForWeek(start: LocalDate): List<PlannedSession> = repository.findBetween(start, start.plusDays(6))

    /** Every plan row between two dates, for a horizon that can be longer or shorter than one week. */
    fun plansBetween(from: LocalDate, to: LocalDate): List<PlannedSession> = repository.findBetween(from, to)

    /**
     * Only the seven days of the week are writable; anything else from a hand-made request is ignored.
     *
     * [keepUnspecified] is for the small forms that only post a kind (the "zet de wat-als in mijn plan" button). The
     * details of an existing plan stay when the kind does not change; when it does, they belong to another session and
     * are dropped. The plan page itself posts every field and never uses it.
     */
    fun saveWeek(weekStart: LocalDate, days: List<PlanDayInput>, keepUnspecified: Boolean = false): SaveResult {
        val end = weekStart.plusDays(6)
        val rows = days
            .filter { !it.date.isBefore(weekStart) && !it.date.isAfter(end) }
            .associateBy { it.date }
            .values
        val existing = plansForWeek(weekStart).associateBy { it.date }
        val parsed = rows.map { row -> parse(row, existing[row.date], keepUnspecified) }
        val errors = parsed.mapNotNull { it.error }
        if (errors.isNotEmpty()) return SaveResult(0, 0, errors)

        var saved = 0
        var removed = 0
        parsed.forEach { row ->
            val plan = row.plan
            if (plan == null) {
                if (row.date in existing) {
                    repository.delete(row.date)
                    removed++
                }
            } else {
                repository.upsert(plan)
                saved++
            }
        }
        return SaveResult(saved, removed, emptyList())
    }

    /**
     * One posted day, exactly as the form gives it. Every value is text on purpose: the service parses and validates
     * it, so a mistyped field becomes one clear sentence instead of a 500 or a silently wrong plan.
     */
    data class PlanDayInput(
        val date: LocalDate,
        val kind: String?,
        val distance: String? = null,
        val note: String? = null,
        val form: String? = null,
        /** `reps|meters|fast|slow|recovery` per step, steps separated by `;` (paces as 3:50, recovery in seconds). */
        val steps: String? = null,
        val blockRepeat: String? = null,
        val paceFast: String? = null,
        val paceSlow: String? = null,
    )

    private data class Parsed(
        val date: LocalDate,
        val plan: PlannedSession?,
        val error: String? = null,
    )

    private fun parse(input: PlanDayInput, existing: PlannedSession?, keepUnspecified: Boolean): Parsed {
        val day = PerfDates.dayShort(input.date)
        val rawKind = input.kind?.trim().orEmpty()
        if (rawKind.isNotEmpty() && PlannedKind.parse(rawKind) == null) {
            return Parsed(input.date, null, "Het trainingstype van $day begrijp ik niet. Kies een type uit de lijst.")
        }
        val kind = PlannedKind.parse(rawKind) ?: return Parsed(input.date, null)

        val rawDistance = input.distance?.trim().orEmpty()
        val distance = rawDistance.replace(',', '.').toDoubleOrNull()
        if (kind.isRest) {
            return Parsed(input.date, PlannedSession(0, input.date, kind, null, cleanNote(input.note)))
        }
        if (rawDistance.isNotBlank() && distance == null) {
            return Parsed(input.date, null, "De afstand van $day begrijp ik niet.")
        }
        if (distance != null && (distance < 0.1 || distance > 200)) {
            return Parsed(input.date, null, "De afstand van $day moet tussen 0,1 en 200 km liggen.")
        }

        // The structure only means something for an interval, tempo or long-run session; anything else stays simple.
        val carriesStructure = kind.supportsStructure
        val keep = keepUnspecified && existing != null && existing.kind == kind
        val form = when {
            !carriesStructure -> null
            keep -> existing?.form
            else -> PlannedForm.parse(input.form, kind)
        }

        val parsedSteps = when {
            !carriesStructure -> StepsResult(emptyList(), 1)
            keep -> StepsResult(existing?.steps.orEmpty(), existing?.blockRepeat ?: 1)
            else -> parseSteps(input.steps, input.blockRepeat, day, kind)
        }
        parsedSteps.error?.let { return Parsed(input.date, null, it) }

        val rawFast = input.paceFast?.trim().orEmpty()
        val rawSlow = input.paceSlow?.trim().orEmpty()
        if (!keep) {
            if (rawFast.isNotBlank() && PlanTargetPace.parse(rawFast) == null) {
                return Parsed(input.date, null, "Het snelle tempo van $day begrijp ik niet. Gebruik bv. 4:00 of 4,30 (min/km).")
            }
            if (rawSlow.isNotBlank() && PlanTargetPace.parse(rawSlow) == null) {
                return Parsed(input.date, null, "Het rustige tempo van $day begrijp ik niet. Gebruik bv. 4:20 of 4,30 (min/km).")
            }
        }
        val fast = if (keep) null else PlanTargetPace.parse(rawFast)
        val slow = if (keep) null else PlanTargetPace.parse(rawSlow)
        val low = fast ?: slow
        val high = slow ?: fast
        // One bound (or two equal ones) is a single target pace, exactly as the first version stored it.
        val isBand = !keep && low != null && high != null && low < high
        val legacyTarget = if (keep) existing?.targetPaceSecondsPerKm else if (isBand) null else low
        val paceFast = if (keep) existing?.paceFastSecondsPerKm else if (isBand) low else null
        val paceSlow = if (keep) existing?.paceSlowSecondsPerKm else if (isBand) high else null

        return Parsed(
            input.date,
            PlannedSession(
                id = existing?.id ?: 0,
                date = input.date,
                kind = kind,
                distanceKm = distance,
                note = if (keep) existing?.note ?: cleanNote(input.note) else cleanNote(input.note),
                targetPaceSecondsPerKm = legacyTarget,
                form = form,
                paceFastSecondsPerKm = paceFast,
                paceSlowSecondsPerKm = paceSlow,
                steps = parsedSteps.steps,
                blockRepeat = parsedSteps.blockRepeat,
            ),
        )
    }

    private fun cleanNote(note: String?): String? =
        note?.trim()?.takeIf { it.isNotEmpty() }?.take(200)

    private class StepsResult(val steps: List<PlannedStep>, val blockRepeat: Int, val error: String? = null)

    private fun parseSteps(raw: String?, rawRepeat: String?, day: String, kind: PlannedKind): StepsResult {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return StepsResult(emptyList(), 1)
        val parts = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val blockWord = if (kind == PlannedKind.LONG) "blok" else "stap"
        val blockWordCapital = blockWord.replaceFirstChar { it.uppercase() }
        if (parts.size > PlannedSteps.MAX_STEPS) {
            return StepsResult(
                emptyList(), 1,
                "Per training kun je maximaal ${PlannedSteps.MAX_STEPS} ${blockWord}en plannen ($day).",
            )
        }
        val maxMeters = if (kind == PlannedKind.LONG) 50_000.0 else 20_000.0
        val maxMetersText = if (kind == PlannedKind.LONG) "50 km" else "20 km"
        val steps = mutableListOf<PlannedStep>()
        parts.forEachIndexed { i, part ->
            val n = i + 1
            val f = part.split('|').map { it.trim() }
            fun fail(what: String) = StepsResult(emptyList(), 1, "$blockWordCapital $n van $day: $what")
            val reps = f.getOrNull(0)?.takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: return fail("het aantal herhalingen begrijp ik niet.") } ?: 1
            if (reps !in 1..PlannedSteps.MAX_REPS) return fail("het aantal herhalingen moet tussen 1 en ${PlannedSteps.MAX_REPS} liggen.")
            val meters = f.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
            if (meters == null || meters < 50 || meters > maxMeters) return fail("de afstand moet tussen 50 m en $maxMetersText liggen.")
            val rawFast = f.getOrNull(2).orEmpty()
            val rawSlow = f.getOrNull(3).orEmpty()
            val fast = PlanTargetPace.parse(rawFast)
            val slow = PlanTargetPace.parse(rawSlow)
            if (rawFast.isNotEmpty() && fast == null) return fail("het snelle tempo begrijp ik niet. Gebruik bv. 3:50.")
            if (rawSlow.isNotEmpty() && slow == null) return fail("het rustige tempo begrijp ik niet. Gebruik bv. 4:00.")
            val low = fast ?: slow
            val high = slow ?: fast
            val rawRecovery = f.getOrNull(4).orEmpty()
            val recovery = if (rawRecovery.isEmpty()) null else parseRecovery(rawRecovery)
            if (rawRecovery.isNotEmpty() && (recovery == null || recovery > 1800)) {
                return fail("de pauze '$rawRecovery' begrijp ik niet (maximaal 30 minuten). Vul seconden in (bv. 90) of 1:30.")
            }
            steps += PlannedStep(reps, meters, listOfNotNull(low, high).minOrNull(), listOfNotNull(low, high).maxOrNull(), recovery)
        }
        val repeat = rawRepeat?.trim()?.takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: return StepsResult(emptyList(), 1, "Het aantal keer dat je het blok herhaalt van $day begrijp ik niet.") } ?: 1
        if (repeat !in 1..PlannedSteps.MAX_REPS) {
            return StepsResult(emptyList(), 1, "Het blok van $day kun je 1 tot ${PlannedSteps.MAX_REPS} keer herhalen.")
        }
        return StepsResult(steps, repeat)
    }

    /**
     * The pause between repetitions: a plain number is seconds ("90"), a colon is m:ss ("1:30"). Unlike the duration
     * per repetition, a plain number here is not minutes: the field asks for seconds.
     */
    private fun parseRecovery(raw: String): Int? {
        var text = raw.trim().lowercase().replace(',', '.').replace('\'', ':').replace('"', ' ')
        if (text.isEmpty()) return null
        val minutesUnit = Regex("^([0-9.:]+)\\s*(min|m)\\.?$").find(text)
        if (minutesUnit != null) return parseDuration(minutesUnit.groupValues[1])
        text = text.replace(Regex("\\s*(seconden|seconde|sec|s)\\.?$"), "").trim()
        if (text.contains(':')) return parseDuration(text)
        val seconds = text.toIntOrNull() ?: text.toDoubleOrNull()?.let { kotlin.math.round(it).toInt() } ?: return null
        return seconds.takeIf { it > 0 }
    }

    /** Minutes when there is no colon ("3" or "3.5"), else m:ss ("3:00"). Null when it is not a time. */
    private fun parseDuration(raw: String): Int? {
        val text = raw.trim().replace(',', '.')
        if (text.isEmpty()) return null
        val seconds = if (text.contains(':')) {
            val parts = text.split(':')
            if (parts.size != 2) return null
            val minutes = parts[0].trim().toIntOrNull() ?: return null
            val rest = parts[1].trim().toIntOrNull() ?: return null
            if (minutes < 0 || rest !in 0..59) return null
            minutes * 60 + rest
        } else {
            val minutes = text.toDoubleOrNull() ?: return null
            if (minutes < 0) return null
            kotlin.math.round(minutes * 60).toInt()
        }
        return seconds.takeIf { it > 0 }
    }

    data class SaveResult(val saved: Int, val removed: Int, val errors: List<String>)
}
