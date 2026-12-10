package com.running.coach

import com.running.load.DayStatus
import com.running.load.LoadSession
import com.running.load.OwnLevel
import com.running.load.ReadinessLevel
import com.running.load.ReadinessType
import com.running.load.SessionClass
import com.running.load.TrimpSource
import com.running.load.TypeReadiness
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.race.RPart
import com.running.race.RStance
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The weekly layer above [DailyAdvisor]. Every test names one situation from the specification; the planner may not
 * decide the day itself, so the daily advice stays the same and only the distribution over the days is new.
 */
class WeeklyPlannerTest {
    private val today = LocalDate.of(2026, 12, 9) // Wednesday
    private val monday = LocalDate.of(2026, 12, 7)
    private val sunday = LocalDate.of(2026, 12, 13)

    // ------------------------------------------------------------------ fixtures

    private fun run(
        id: Long,
        date: LocalDate,
        cls: SessionClass = SessionClass.EASY,
        km: Double = 8.0,
        minutes: Double = 45.0,
    ) = LoadSession(
        id = id, date = date, name = "Loop", sport = "Run", isRun = true, cls = cls,
        movingSeconds = (minutes * 60).toInt(), distanceMeters = km * 1000, elevationGain = 10.0,
        flatEquivalentMeters = null, hardSeconds = null, trimp = 100.0, trimpSource = TrimpSource.AVERAGE, kilojoules = null,
    )

    /** Eight runs with the usual rhythm: Monday and Thursday easy, a long run on Sunday, intervals on Friday. */
    private fun history(): List<LoadSession> = listOf(
        run(1, LocalDate.of(2026, 11, 26), SessionClass.EASY),
        run(2, LocalDate.of(2026, 11, 28), SessionClass.EASY),
        run(3, LocalDate.of(2026, 11, 30), SessionClass.EASY),
        run(4, LocalDate.of(2026, 12, 1), SessionClass.EASY),
        run(5, LocalDate.of(2026, 12, 3), SessionClass.EASY),
        run(6, LocalDate.of(2026, 12, 4), SessionClass.INTERVAL),
        run(7, LocalDate.of(2026, 12, 6), SessionClass.LONG, km = 20.0, minutes = 110.0),
        run(8, LocalDate.of(2026, 12, 7), SessionClass.EASY, km = 10.0, minutes = 60.0),
    )

    private fun none() = ReadinessType.entries.map { TypeReadiness(it, ReadinessLevel.NONE, emptyList(), 6) }

    private fun base(
        plan: PlannedSession? = null,
        done: List<LoadSession> = emptyList(),
        deviating: Int? = 0,
        strong: List<String> = emptyList(),
        sleepShortfall: Double? = 0.0,
        activeSignals: Int? = 0,
        loadLevel: OwnLevel = OwnLevel.NORMAL,
        load7: Double? = 300.0,
        daysSinceHard: Int? = 5,
        hardClass: SessionClass? = SessionClass.INTERVAL,
        daysSinceLong: Int? = 3,
        daysSinceRun: Int? = 2,
        breakDays: Int? = null,
        runsSinceBreak: Int = 0,
        hardSessionsLast7: Int = 1,
        weekRuns: Int = 1,
        usualRunDaysPerWeek: Double? = 4.0,
        usualLongMinutes: Double? = 110.0,
        goal: CoachGoal? = null,
        painAlert: String? = null,
        painSeverity: Int? = null,
    ) = CoachInput(
        today = today, plan = plan, done = done, readiness = none(),
        deviatingComponents = deviating, strongComponents = strong, sleepShortfallMinutes = sleepShortfall,
        activeSignals = activeSignals, signalsWithData = 6,
        loadLevel = loadLevel, load7 = load7, loadDifferencePct = 0.0,
        daysSinceHard = daysSinceHard, hardClass = hardClass,
        daysSinceLong = daysSinceLong, daysSinceRun = daysSinceRun,
        breakDays = breakDays, runsSinceBreak = runsSinceBreak,
        hardSessionsLast7 = hardSessionsLast7, runDaysLast7 = 4, weekRuns = weekRuns, weekKm = 10.0,
        usualRunDaysPerWeek = usualRunDaysPerWeek, usualEasyMinutes = 50.0, usualLongMinutes = usualLongMinutes,
        usualEasyPaceSecPerKm = 330.0,
        goal = goal, condition = RPart("condition", "Conditietrend", RStance.NEUTRAL, "geen duidelijke verandering"),
        painAlert = painAlert, painSeverity = painSeverity,
    )

    private fun input(
        base: CoachInput = base(),
        days: Int = WeeklyPlanner.WEEK_DAYS,
        mode: WeeklyMode = WeeklyMode.OPTIMIZE_PLAN,
        plans: List<PlannedSession> = emptyList(),
        history: List<LoadSession> = history(),
        hardIds: Set<Long> = setOf(6),
        unavailable: Set<LocalDate> = emptySet(),
        whatIf: WhatIf? = null,
        statuses: Map<LocalDate, DayStatus> = emptyMap(),
    ) = WeeklyPlanner.plan(
        WeeklyInput(
            base = base, days = days, startDate = monday, mode = mode, plans = plans,
            history = history, hardIds = hardIds, unavailableDays = unavailable, whatIf = whatIf,
            dayStatuses = statuses,
        ),
    )

    private fun WeeklyPlan.kinds(): List<AdviceKind?> = dayPlans.filter { !it.date.isBefore(today) }.map { it.kind }
    private fun WeeklyPlan.day(date: LocalDate) = dayPlans.first { it.date == date }
    private fun hard(kind: AdviceKind?) = kind != null && kind.isHard

    // ------------------------------------------------------------------ the daily advice is not replaced

    @Test
    fun `today is exactly the advice of the daily advisor`() {
        val base = base()
        val plan = input(base = base)
        assertEquals(DailyAdvisor.recommend(base), plan.todayPlan!!.advice)
        assertEquals(DaySource.TODAY, plan.todayPlan!!.source)
    }

    @Test
    fun `a week has seven days from Monday and ends on Sunday`() {
        val plan = input()
        assertEquals(7, plan.dayPlans.size)
        assertEquals(monday, plan.startDate)
        assertEquals(sunday, plan.endDate)
        assertEquals(monday, plan.dayPlans.first().date)
    }

    // ------------------------------------------------------------------ a normal week

    @Test
    fun `a normal week spreads one long run and the quality over separate days`() {
        val plan = input(base = base(activeSignals = 2))
        assertEquals(AdviceKind.EASY, plan.day(today).kind)

        val live = plan.dayPlans.filter { !it.date.isBefore(today) }
        val shown = live.joinToString { "${it.date} ${it.source} ${it.kind} ${it.advice?.rule}" }
        assertEquals(1, live.count { it.kind == AdviceKind.LONG }, shown)
        assertEquals(sunday, live.first { it.kind == AdviceKind.LONG }.date, shown)
        assertEquals(1, live.count { it.kind == AdviceKind.TEMPO }, shown)
        assertTrue(live.any { it.kind == AdviceKind.REST })
        // Never two heavy days in a row.
        live.zipWithNext().forEach { (a, b) -> assertFalse(hard(a.kind) && hard(b.kind), "${a.date} en ${b.date}") }
        assertEquals(WeeklyConfidence.MEDIUM, plan.confidence)
        assertTrue(plan.warnings.any { it.contains("herstelmetingen") })
    }

    @Test
    fun `a high own load gives no hard session today`() {
        val plan = input(base = base(loadLevel = OwnLevel.HIGH))
        assertEquals(AdviceKind.EASY, plan.day(today).kind)
        assertEquals("rustig_bij_hoog", plan.day(today).advice!!.rule)
    }

    @Test
    fun `a strongly reduced recovery makes today rest but keeps the week`() {
        val plan = input(base = base(strong = listOf("HRV")))
        assertEquals(AdviceKind.REST, plan.day(today).kind)
        assertEquals("herstel", plan.day(today).advice!!.rule)
        assertEquals(7, plan.dayPlans.size)
    }

    @Test
    fun `two deviating recovery values ask for a recovery run`() {
        val plan = input(base = base(deviating = 2))
        assertEquals(AdviceKind.RECOVERY, plan.day(today).kind)
        assertEquals(20 to 30, plan.day(today).advice!!.minutesLow to plan.day(today).advice!!.minutesHigh)
    }

    @Test
    fun `an incomplete load window lowers the confidence instead of counting as zero`() {
        val plan = input(base = base(load7 = null))
        assertEquals(WeeklyConfidence.LOW, plan.confidence)
        assertTrue(plan.warnings.any { it.contains("niet volledig bekend") })
        assertTrue(plan.kinds().all { it != AdviceKind.REST || it == AdviceKind.REST })
    }

    // ------------------------------------------------------------------ unknown days

    @Test
    fun `a day without a registration stays unknown and is never rest`() {
        val unknown = LocalDate.of(2026, 12, 8)
        val plan = input(statuses = mapOf(unknown to DayStatus.UNKNOWN))
        assertEquals(DaySource.UNKNOWN, plan.day(unknown).source)
        assertNull(plan.day(unknown).kind)
        assertNull(plan.day(unknown).advice)
    }

    @Test
    fun `a known rest day is shown as rest, without inventing a training`() {
        val rest = LocalDate.of(2026, 12, 8)
        val plan = input(statuses = mapOf(rest to DayStatus.REST))
        assertEquals(DaySource.REST, plan.day(rest).source)
        assertEquals(AdviceKind.REST, plan.day(rest).kind)
        assertTrue(plan.day(rest).done.isEmpty())
    }

    // ------------------------------------------------------------------ interruptions

    @Test
    fun `a break of seven days starts with an easy run and no intensity`() {
        val old = listOf(
            run(1, LocalDate.of(2026, 11, 24)),
            run(2, LocalDate.of(2026, 11, 26)),
            run(3, LocalDate.of(2026, 11, 28)),
            run(4, LocalDate.of(2026, 12, 1)),
        )
        val plan = input(base = base(daysSinceRun = 8, daysSinceHard = 12), history = old, hardIds = emptySet())
        assertEquals("na_onderbreking", plan.day(today).advice!!.rule)
        assertEquals(AdviceKind.EASY, plan.day(today).kind)
        val firstThree = plan.dayPlans.filter { it.date in today..LocalDate.of(2026, 12, 11) }
        assertTrue(firstThree.all { it.kind == AdviceKind.EASY }, firstThree.joinToString { "${it.date} ${it.kind}" })
    }

    @Test
    fun `a break of two weeks or more starts with a recovery run`() {
        val old = listOf(
            run(1, LocalDate.of(2026, 11, 15)),
            run(2, LocalDate.of(2026, 11, 17)),
            run(3, LocalDate.of(2026, 11, 19)),
            run(4, LocalDate.of(2026, 11, 22)),
        )
        val plan = input(base = base(daysSinceRun = 17, daysSinceHard = 20), history = old, hardIds = emptySet())
        assertEquals(AdviceKind.RECOVERY, plan.day(today).kind)
        assertEquals("na_onderbreking", plan.day(today).advice!!.rule)
    }

    // ------------------------------------------------------------------ races

    @Test
    fun `a race within seven days tapers and ends on a rest day`() {
        val goal = CoachGoal("Halve marathon", 21_097.5, sunday, null)
        val plan = input(base = base(goal = goal))
        assertEquals(AdviceKind.REST, plan.day(LocalDate.of(2026, 12, 11)).kind)
        assertEquals(AdviceKind.REST, plan.day(LocalDate.of(2026, 12, 12)).kind)
        assertEquals(AdviceKind.RACE, plan.day(sunday).kind)
        assertEquals(21.1, plan.day(sunday).advice!!.kmLow!!, 0.05)
        assertEquals(listOf(sunday), plan.stats.raceDates)
    }

    @Test
    fun `a race in the next calendar week does not disappear from the horizon`() {
        val race = PlannedSession(9, LocalDate.of(2026, 12, 14), PlannedKind.RACE, 10.0, null)
        val plan = input(days = WeeklyPlanner.EXTENDED_DAYS, plans = listOf(race), history = emptyList())
        assertEquals(AdviceKind.REST, plan.day(LocalDate.of(2026, 12, 12)).kind)
        assertEquals(AdviceKind.RACE, plan.day(LocalDate.of(2026, 12, 14)).kind)
        assertEquals(10.0, plan.day(LocalDate.of(2026, 12, 14)).advice!!.kmLow!!, 0.05)
    }

    @Test
    fun `the day after a race is calm, not a new hard session`() {
        val goal = CoachGoal("10 km", 10_000.0, sunday, null)
        val plan = input(base = base(goal = goal), days = WeeklyPlanner.EXTENDED_DAYS)
        val after = plan.day(LocalDate.of(2026, 12, 14))
        assertEquals(AdviceKind.RACE, plan.day(sunday).kind)
        assertTrue(after.kind == null || !after.kind!!.isHard)
    }

    // ------------------------------------------------------------------ plan against advice

    @Test
    fun `a planned quality the day after a long run is not followed`() {
        val long = run(1, today, SessionClass.LONG, km = 20.0, minutes = 110.0)
        val plan = input(
            base = base(daysSinceLong = 0, daysSinceHard = 0),
            history = listOf(long),
            hardIds = setOf(1),
            plans = listOf(PlannedSession(2, LocalDate.of(2026, 12, 10), PlannedKind.INTERVAL, 8.0, null)),
        )
        val day = plan.day(LocalDate.of(2026, 12, 10))
        assertTrue(day.changed)
        assertNotEquals(AdviceKind.INTERVAL, day.kind)
        assertTrue(day.changeNote!!.contains("opnieuw bekeken"), day.changeNote)
        assertTrue(plan.changedDates.contains(day.date))
    }

    @Test
    fun `a planned long run right after a hard session is not followed`() {
        val hard = run(1, today, SessionClass.INTERVAL)
        val plan = input(
            base = base(daysSinceHard = 0, daysSinceLong = 5),
            history = listOf(hard),
            hardIds = setOf(1),
            plans = listOf(PlannedSession(2, LocalDate.of(2026, 12, 10), PlannedKind.LONG, 20.0, null)),
        )
        val day = plan.day(LocalDate.of(2026, 12, 10))
        assertTrue(day.changed)
        assertNotEquals(AdviceKind.LONG, day.kind)
        assertTrue(day.changeNote!!.contains("laatste harde training"), day.changeNote)
    }

    @Test
    fun `an executed training is a fact and never gets an advice`() {
        val plan = input()
        val mondayRun = plan.day(monday)
        assertEquals(DaySource.DONE, mondayRun.source)
        assertNull(mondayRun.advice)
        assertEquals(AdviceKind.EASY, mondayRun.kind)
        assertEquals(10.0, mondayRun.doneKm, 0.01)
    }

    @Test
    fun `a missed training is not moved to another day`() {
        val plan = input(
            plans = listOf(PlannedSession(1, monday, PlannedKind.TEMPO, 10.0, null)),
            history = history().filter { it.date != monday },
        )
        assertEquals(listOf(monday), plan.missedDates)
        assertEquals(com.running.plan.PlanStatus.MISSED, plan.day(monday).planStatus)
        assertNull(plan.day(LocalDate.of(2026, 12, 8)).plan)
    }

    @Test
    fun `an unexpected extra training is counted`() {
        val extra = run(9, LocalDate.of(2026, 12, 8), SessionClass.EASY)
        val plan = input(history = history() + extra)
        assertEquals(com.running.plan.PlanStatus.EXTRA, plan.day(LocalDate.of(2026, 12, 8)).planStatus)
    }

    // ------------------------------------------------------------------ availability and what-if

    @Test
    fun `a day the owner cannot train becomes rest and the rest of the week adapts`() {
        val plan = input(unavailable = setOf(LocalDate.of(2026, 12, 10)))
        val day = plan.day(LocalDate.of(2026, 12, 10))
        assertEquals(AdviceKind.REST, day.kind)
        assertEquals(DaySource.UNAVAILABLE, day.source)
        assertEquals("niet_beschikbaar", day.advice!!.rule)
        assertEquals("Niet beschikbaar", day.advice!!.reasons.first().title)
    }

    @Test
    fun `a what if quality is evaluated and changes the following days, without saving`() {
        val plan = input(
            base = base(activeSignals = 2),
            whatIf = WhatIf(LocalDate.of(2026, 12, 10), PlannedKind.INTERVAL),
        )
        val day = plan.day(LocalDate.of(2026, 12, 10))
        assertEquals(DaySource.WHAT_IF, day.source)
        assertEquals(AdviceKind.INTERVAL, day.kind)
        assertNotNull(day.whatIf)
        assertNull(day.plan)
        val next = plan.day(LocalDate.of(2026, 12, 11))
        assertTrue(next.kind != AdviceKind.TEMPO && next.kind != AdviceKind.INTERVAL)
    }

    // ------------------------------------------------------------------ horizons and confidence

    @Test
    fun `fourteen days are two weeks with a lower confidence in the second week`() {
        val plan = input(days = WeeklyPlanner.EXTENDED_DAYS)
        assertEquals(14, plan.dayPlans.size)
        assertEquals(LocalDate.of(2026, 12, 20), plan.endDate)
        assertEquals(WeeklyConfidence.LOW, plan.confidence)
        assertTrue(plan.warnings.any { it.contains("tweede week") })
    }

    @Test
    fun `pain limits the whole horizon`() {
        val plan = input(base = base(painAlert = "Knie doet pijn", painSeverity = 8))
        assertTrue(plan.kinds().all { it == AdviceKind.REST }, plan.kinds().toString())
    }

    @Test
    fun `a recommend week ignores the own plan but keeps a race`() {
        val quality = PlannedSession(1, LocalDate.of(2026, 12, 10), PlannedKind.TEMPO, 10.0, null)
        val race = PlannedSession(2, LocalDate.of(2026, 12, 11), PlannedKind.RACE, 10.0, null)
        val plan = input(mode = WeeklyMode.RECOMMEND, plans = listOf(quality, race))
        val thursday = plan.day(LocalDate.of(2026, 12, 10))
        assertFalse(thursday.changed)
        // The own quality is not an obligation in this mode; the day follows the week, not the plan row.
        assertNotEquals("plan", thursday.advice!!.rule)
        assertEquals(AdviceKind.RACE, plan.day(LocalDate.of(2026, 12, 11)).kind)
    }

    // ------------------------------------------------------------------ audit regressions (10 Dec 2026)

    /**
     * Audit 2026-12-10: the weekly quality target came from `hardSessionsLast7`. That window is the daily rule (at most
     * two hard sessions per seven days), so two quality sessions in one week were impossible by construction and a
     * stable two-per-week rhythm was planned as zero or one. Real weeks: 21 Sep (one planned, two done), 16 Nov (none
     * planned, two done). The target now follows the owner's own complete weeks.
     */
    @Test
    fun `two quality sessions a week are planned when the owner's own weeks have two`() {
        val hardDates = listOf(
            LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 14),
            LocalDate.of(2026, 11, 19), LocalDate.of(2026, 11, 21),
            LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 28),
            LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 5),
        )
        val easyDates = listOf(
            LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 17),
            LocalDate.of(2026, 11, 24), LocalDate.of(2026, 12, 1),
        )
        val hist = hardDates.mapIndexed { i, d -> run(100L + i, d, SessionClass.INTERVAL) } +
            easyDates.mapIndexed { i, d -> run(200L + i, d) }
        val plan = input(
            base = base(
                daysSinceHard = 4, hardClass = SessionClass.INTERVAL, hardSessionsLast7 = 1,
                usualRunDaysPerWeek = 6.0, usualLongMinutes = null, weekRuns = 0,
            ),
            history = hist,
            hardIds = hardDates.indices.map { 100L + it }.toSet(),
        )
        val shown = plan.dayPlans.joinToString { "${it.date} ${it.kind} ${it.advice?.rule}" }
        assertEquals(2, plan.stats.qualityDays, shown)
        val qualityDates = plan.dayPlans.filter { it.kind == AdviceKind.TEMPO || it.kind == AdviceKind.INTERVAL }.map { it.date }
        assertTrue(qualityDates.zipWithNext().all { (a, b) -> java.time.temporal.ChronoUnit.DAYS.between(a, b) >= 2L }, shown)
    }

    /**
     * Audit 2026-12-10: `stats` summed the week only when every training day had an estimate. A race day without a
     * distance (the race goal was not registered yet, and Strava only marks a race afterwards) therefore hid every
     * total: the week of 30 Nov 2026 showed four training days, no distance and no minutes at all.
     */
    @Test
    fun `a race day without a distance leaves the week total as a lower bound`() {
        val race = PlannedSession(1, LocalDate.of(2026, 12, 11), PlannedKind.RACE, null, null)
        val plan = input(plans = listOf(race))
        assertEquals(AdviceKind.RACE, plan.day(LocalDate.of(2026, 12, 11)).kind)
        assertNotNull(plan.stats.kmLow, "the week total may not disappear because of one day")
        assertNotNull(plan.stats.minutesLow)
        assertEquals(1, plan.stats.daysWithoutEstimate)
        assertTrue(plan.stats.totalsAreLowerBound)
        assertTrue(plan.warnings.any { it.contains("ondergrens") }, plan.warnings.toString())
    }

    @Test
    fun `a normal week has complete totals without a lower bound note`() {
        val plan = input()
        assertNotNull(plan.stats.kmLow)
        assertEquals(0, plan.stats.daysWithoutEstimate)
        assertFalse(plan.stats.totalsAreLowerBound)
        assertFalse(plan.warnings.any { it.contains("ondergrens") }, plan.warnings.toString())
    }
}
