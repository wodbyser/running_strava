package com.running.analysis

import com.running.coach.BreakState
import com.running.coach.CoachGoal
import com.running.coach.CoachInput
import com.running.coach.DailyAdvice
import com.running.coach.DailyAdvisor
import com.running.coach.PainSignal
import com.running.load.DayStatus
import com.running.load.LoadSession
import com.running.load.LoadStats
import com.running.load.RecoveryTime
import com.running.load.SessionClass
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import org.springframework.stereotype.Service
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Assembles one [CoachInput] from the analyses that already exist and hands it to [DailyAdvisor]. This class decides
 * nothing: every threshold and every sentence lives in `core`. It only gathers, so the recommendation can never
 * disagree with the Belasting, Herstel, Wedstrijd or Plan page it is built from.
 */
@Service
class DailyRecommendationService(
    private val loadService: LoadService,
    private val planService: PlanService,
    private val raceService: RaceService,
    private val painService: PainService,
) {
    fun today(): LocalDate = loadService.today()

    fun advice(): DailyAdvice = advice(loadService.snapshot())

    fun advice(snapshot: LoadSnapshot): DailyAdvice = DailyAdvisor.recommend(input(snapshot))

    /** The advice from a basis that was already assembled, so the dashboard calls [basis] only once. */
    fun advice(basis: DailyBasis): DailyAdvice = DailyAdvisor.recommend(basis.input)

    /** The measured input of today, exactly as the daily advice builds it. The weekly planner starts from this. */
    fun input(snapshot: LoadSnapshot): CoachInput = basis(snapshot).input

    /** Input, measured runs and the own plan around today: the weekly planner needs all three, without redoing them. */
    fun basis(snapshot: LoadSnapshot, performance: PerformanceReport? = null): DailyBasis {
        val today = snapshot.today
        val overview = snapshot.overview
        // Without a heart-rate reference the load analysis has no sessions at all, but the runs still exist. Then the
        // history comes from runSessions(): dates, distance and session class without a load, exactly like Belasting.
        val loaded = snapshot.sessions.filter { it.isRun && !it.date.isAfter(today) }
        val runs = loaded.ifEmpty { loadService.runSessions().filter { !it.date.isAfter(today) } }
        val done = runs.filter { it.date == today }
        val weekStart = today.with(DayOfWeek.MONDAY)
        val weekEnd = weekStart.plusDays(6)
        val weekPlan = planService.plansForWeek(weekStart)
        // A race on Monday or Tuesday of next week is outside the current week but already inside the race horizon.
        val upcomingRacePlans = planService.plansForWeek(weekStart.plusWeeks(1))
            .filter { it.kind == PlannedKind.RACE }
        val planToday = weekPlan.firstOrNull { it.date == today }
        val readiness = overview.readiness
        val race = raceService.advice(performance)
        val recentPain = painService.recent(today, PainSignal.WINDOW_DAYS)
        val pain = PainSignal.of(recentPain, today)

        val lastRun = runs.maxByOrNull { it.date }
        val daysSinceRun = lastRun?.let { ChronoUnit.DAYS.between(it.date, today).toInt() }
        // A day without a session is only a rest day when the app actually knows that day. An unknown day in the gap
        // means the gap is a lower bound, and the advice says so instead of pretending the owner did not run.
        val unknownInGap = lastRun?.let { last ->
            snapshot.days.count { it.date.isAfter(last.date) && !it.date.isAfter(today) && it.status == DayStatus.UNKNOWN }
        } ?: 0

        val weekRuns = runs.filter { !it.date.isBefore(weekStart) && !it.date.isAfter(weekEnd) }
        val last7 = runs.filter { !it.date.isBefore(today.minusDays(6)) }
        // The break that ended just before the current run streak. The last-run gap alone forgets it as soon as the
        // owner runs once or twice; this keeps those first runs a build-up.
        val (breakDays, runsSinceBreak) = BreakState.of(runs.map { it.date }).let { it.breakDays to it.runsSinceBreak }
        val hardLast7 = runs.count { it.id in snapshot.hardIds && !it.date.isBefore(today.minusDays(6)) }
        val usualRunDays = LoadStats.median(
            // The recent weeks describe the current rhythm; over the whole load window an older, quieter period keeps
            // pulling the number down, so a build-up of six runs a week was still "four days a week" in the plan.
            overview.weeks.filter { it.week.complete && it.week.knownDays == 7 }
                .takeLast(RUN_DAYS_WEEKS)
                .map { it.week.runs.toDouble() },
        )

        val input = CoachInput(
            today = today,
            plan = planToday,
            weekPlan = weekPlan,
            upcomingRacePlans = upcomingRacePlans,
            done = done,
            readiness = readiness?.types.orEmpty(),
            deviatingComponents = readiness?.deviating,
            strongComponents = readiness?.strongNames.orEmpty(),
            sleepShortfallMinutes = readiness?.sleepShortfall,
            activeSignals = overview.signals?.set?.active,
            signalsWithData = overview.signals?.set?.withData ?: 0,
            activeSignalNames = overview.signals?.set?.signals.orEmpty().filter { it.active == true }.map { it.key.label },
            loadLevel = overview.acuteBand.level,
            load7 = overview.acute.sum,
            loadDifferencePct = overview.differencePct,
            daysSinceHard = readiness?.daysSinceHard,
            hardClass = readiness?.hardClass,
            requiredAfterHard = mornings(readiness?.recoveryHard),
            daysSinceLong = readiness?.daysSinceLong,
            requiredAfterLong = mornings(readiness?.recoveryLong),
            daysSinceRun = daysSinceRun,
            gapKnown = unknownInGap == 0,
            gapUnknownDays = unknownInGap,
            breakDays = breakDays,
            runsSinceBreak = runsSinceBreak,
            hardSessionsLast7 = hardLast7,
            runDaysLast7 = last7.map { it.date }.distinct().size,
            weekRuns = weekRuns.size,
            weekKm = weekRuns.sumOf { it.distanceMeters } / 1000.0,
            usualRunDaysPerWeek = usualRunDays,
            usualEasyMinutes = DailyAdvisor.usualMinutes(runs, SessionClass.EASY, today.minusDays(EASY_LOOKBACK_DAYS)),
            usualLongMinutes = DailyAdvisor.usualMinutes(runs, SessionClass.LONG, today.minusDays(LONG_LOOKBACK_DAYS)),
            usualEasyPaceSecPerKm = DailyAdvisor.usualPace(runs, SessionClass.EASY, today.minusDays(EASY_LOOKBACK_DAYS)),
            goal = race.goal?.let { CoachGoal(it.name, it.distanceMeters, it.date, it.targetSeconds) },
            condition = race.condition,
            painAlert = pain.alert,
            painSeverity = pain.severity,
            painNote = pain.note,
            acuteDays = overview.windows.acuteDays,
            chronicDays = overview.windows.chronicDays,
        )
        return DailyBasis(input, runs, weekPlan, upcomingRacePlans)
    }

    private fun mornings(time: RecoveryTime?): Int? = (time as? RecoveryTime.Mornings)?.mornings

    companion object {
        /** An easy run from the last eight weeks describes what "usual" means now. */
        const val EASY_LOOKBACK_DAYS = 56L

        /** The median run days of the last eight complete weeks, the same recent window as the easy-run average. */
        const val RUN_DAYS_WEEKS = 8

        /** A long run is rarer, so it looks further back. */
        const val LONG_LOOKBACK_DAYS = 112L
    }
}

/**
 * The measured base of the daily advice: the input itself, the runs it was built from, and the owner's plan around
 * today. The weekly planner takes the input for today and the runs as the measured history of the days after today, so
 * both layers work from exactly the same numbers.
 */
data class DailyBasis(
    val input: CoachInput,
    val runs: List<LoadSession>,
    val weekPlan: List<PlannedSession>,
    val upcomingRacePlans: List<PlannedSession>,
)
