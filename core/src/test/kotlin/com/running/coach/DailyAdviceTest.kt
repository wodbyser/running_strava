package com.running.coach

import com.running.load.LoadSession
import com.running.load.OwnLevel
import com.running.load.ReadinessLevel
import com.running.load.ReadinessPart
import com.running.load.ReadinessType
import com.running.load.SessionClass
import com.running.load.Stance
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
 * The deterministic rule order of [DailyAdvisor]. Each test names one rule; together they pin the order, because the
 * advice may never depend on which page asked for it.
 */
class DailyAdviceTest {
    private val today = LocalDate.of(2026, 12, 7)

    // ------------------------------------------------------------------ fixtures

    private fun none() = ReadinessType.entries.map { TypeReadiness(it, ReadinessLevel.NONE, emptyList(), 6) }

    private fun level(type: ReadinessType, level: ReadinessLevel, against: List<ReadinessPart> = emptyList()) =
        ReadinessType.entries.map { TypeReadiness(it, if (it == type) level else ReadinessLevel.NONE, if (it == type) against else emptyList(), 6) }

    private fun run(id: Long, date: LocalDate, minutes: Double = 40.0, km: Double = 7.0, cls: SessionClass = SessionClass.EASY) = LoadSession(
        id = id, date = date, name = "Ochtendloop", sport = "Run", isRun = true, cls = cls,
        movingSeconds = (minutes * 60).toInt(), distanceMeters = km * 1000, elevationGain = 10.0,
        flatEquivalentMeters = null, hardSeconds = null, trimp = 100.0, trimpSource = TrimpSource.AVERAGE, kilojoules = null,
    )

    private fun plan(kind: PlannedKind, km: Double? = null, date: LocalDate = today) = PlannedSession(1, date, kind, km, null)

    private fun input(
        plan: PlannedSession? = null,
        relativeDay: String = "vandaag",
        weekPlan: List<PlannedSession> = emptyList(),
        upcomingRaces: List<PlannedSession> = emptyList(),
        done: List<LoadSession> = emptyList(),
        readiness: List<TypeReadiness> = none(),
        deviating: Int? = 0,        strong: List<String> = emptyList(),
        sleepShortfall: Double? = 0.0,
        activeSignals: Int? = 0,
        signalsWithData: Int = 6,
        loadLevel: OwnLevel = OwnLevel.NORMAL,
        load7: Double? = 200.0,
        loadDiffPct: Double? = 0.0,
        daysSinceHard: Int? = 4,
        hardClass: SessionClass? = SessionClass.INTERVAL,
        requiredAfterHard: Int? = null,
        daysSinceLong: Int? = 3,
        requiredAfterLong: Int? = null,
        daysSinceRun: Int? = 1,
        gapKnown: Boolean = true,
        gapUnknownDays: Int = 0,
        breakDays: Int? = null,
        runsSinceBreak: Int = 0,
        hardSessionsLast7: Int = 1,
        runDaysLast7: Int = 3,
        weekRuns: Int = 2,
        weekKm: Double = 20.0,
        usualRunDaysPerWeek: Double? = 3.5,
        usualEasyMinutes: Double? = 45.0,
        usualLongMinutes: Double? = 90.0,
        usualEasyPaceSecPerKm: Double? = 330.0,
        goal: CoachGoal? = null,
        condition: RPart? = RPart("condition", "Conditietrend", RStance.NEUTRAL, "geen duidelijke verandering (stabiel of onzeker)"),
        painAlert: String? = null,
        painSeverity: Int? = null,
    ) = CoachInput(
        today = today, relativeDay = relativeDay, plan = plan, weekPlan = weekPlan, done = done, readiness = readiness,
        upcomingRacePlans = upcomingRaces,
        deviatingComponents = deviating, strongComponents = strong,
        sleepShortfallMinutes = sleepShortfall, activeSignals = activeSignals, signalsWithData = signalsWithData,
        loadLevel = loadLevel, load7 = load7, loadDifferencePct = loadDiffPct,
        daysSinceHard = daysSinceHard, hardClass = hardClass, requiredAfterHard = requiredAfterHard,
        daysSinceLong = daysSinceLong, requiredAfterLong = requiredAfterLong,
        daysSinceRun = daysSinceRun, gapKnown = gapKnown, gapUnknownDays = gapUnknownDays,
        breakDays = breakDays, runsSinceBreak = runsSinceBreak,
        hardSessionsLast7 = hardSessionsLast7, runDaysLast7 = runDaysLast7, weekRuns = weekRuns, weekKm = weekKm,
        usualRunDaysPerWeek = usualRunDaysPerWeek, usualEasyMinutes = usualEasyMinutes,
        usualLongMinutes = usualLongMinutes, usualEasyPaceSecPerKm = usualEasyPaceSecPerKm,
        goal = goal, condition = condition, painAlert = painAlert, painSeverity = painSeverity,
    )

    // ------------------------------------------------------------------ rule 3: no history

    @Test
    fun `without any history the advice is a cautious build-up, not a plan`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = null, load7 = null, deviating = null, usualEasyMinutes = null))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("opbouw", a.rule)
        assertEquals(AdviceConfidence.INSUFFICIENT, a.confidence)
        assertEquals(20 to 30, a.minutesLow to a.minutesHigh)
        assertTrue(a.reasons.first().title == "Nog te weinig geschiedenis")
    }

    // ------------------------------------------------------------------ rule 1: already trained

    @Test
    fun `a run that is already in closes the day`() {
        val a = DailyAdvisor.recommend(input(done = listOf(run(1, today, cls = SessionClass.LONG)), plan = plan(PlannedKind.INTERVAL)))
        assertEquals(AdviceKind.REST, a.kind)
        assertEquals("training_al_gedaan", a.rule)
        assertEquals(AdviceKind.LONG, a.displayKind)
        assertNull(a.minutesLow)
        assertFalse(a.planDiffers)
        assertTrue(a.lead.contains("al binnen"))
    }

    // ------------------------------------------------------------------ rule 2: pain

    @Test
    fun `pain outranks the plan and says so`() {
        val a = DailyAdvisor.recommend(input(plan = plan(PlannedKind.INTERVAL), painAlert = "Je logde knie met 8 op 10.", painSeverity = 8))
        assertEquals(AdviceKind.REST, a.kind)
        assertEquals("pijn", a.rule)
        assertEquals(AdviceTone.URGENT, a.tone)
        assertEquals(AdviceConfidence.CAUTION, a.confidence)
        assertTrue(a.planDiffers)
        assertTrue(a.reasons.any { it.title == "Pijn" })
        assertNull(a.alternative)
    }

    // ------------------------------------------------------------------ rule 4: race day

    @Test
    fun `race day beats every other rule`() {
        val goal = CoachGoal("Halve marathon", 21_097.5, today, 5_400)
        val a = DailyAdvisor.recommend(input(goal = goal, deviating = 3, strong = listOf("HRV")))
        assertEquals(AdviceKind.RACE, a.kind)
        assertEquals("wedstrijddag", a.rule)
        assertEquals(21.1, a.kmLow!!, 0.05)
        assertEquals(21.1, a.kmHigh!!, 0.05)
        assertNull(a.minutesLow)
        assertNull(a.alternative)
    }

    // ------------------------------------------------------------------ rule 5: recovery

    @Test
    fun `two deviating recovery values turn the day into a recovery run`() {
        val a = DailyAdvisor.recommend(input(deviating = 2, plan = plan(PlannedKind.TEMPO)))
        assertEquals(AdviceKind.RECOVERY, a.kind)
        assertEquals("herstel", a.rule)
        assertEquals(20 to 30, a.minutesLow to a.minutesHigh)
        assertTrue(a.planDiffers)
        assertEquals(AdviceTone.ATTENTION, a.tone)
    }

    @Test
    fun `a short night alone is enough for a recovery run`() {
        val a = DailyAdvisor.recommend(input(sleepShortfall = 95.0))
        assertEquals(AdviceKind.RECOVERY, a.kind)
        assertEquals("herstel", a.rule)
    }

    @Test
    fun `one deviating value and no other signal keeps the normal advice`() {
        val a = DailyAdvisor.recommend(input(deviating = 1))
        assertNotEquals(AdviceKind.RECOVERY, a.kind)
    }

    @Test
    fun `a strongly reduced recovery gives full rest instead of a recovery run`() {
        val a = DailyAdvisor.recommend(input(deviating = 1, strong = listOf("HRV")))
        assertEquals(AdviceKind.REST, a.kind)
        assertEquals("herstel", a.rule)
        assertNull(a.minutesLow)
        assertEquals(AdviceTone.ATTENTION, a.tone)
        assertTrue(a.reasons.first().detail.contains("sterk verminderd"))
        assertNull(a.alternative)
    }

    // ------------------------------------------------------------------ rule 6: interruption

    @Test
    fun `three weeks off means a short very easy run`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 21, load7 = 0.0))
        assertEquals(AdviceKind.RECOVERY, a.kind)
        assertEquals("na_onderbreking", a.rule)
        assertEquals(20 to 30, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `one week off means an easy run and says it is a short break`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 8, load7 = 60.0))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals(25 to 40, a.minutesLow to a.minutesHigh)
        assertTrue(a.reasons.first().detail.contains("korte onderbreking"))
    }

    @Test
    fun `three weeks off is named as a longer break`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 21, load7 = 0.0))
        assertTrue(a.reasons.first().detail.contains("langere onderbreking"))
    }

    @Test
    fun `an interruption is flagged as a difference from a harder plan`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 21, load7 = 0.0, plan = plan(PlannedKind.TEMPO, 10.0)))
        assertEquals(AdviceKind.RECOVERY, a.kind)
        assertTrue(a.planDiffers)
    }

    @Test
    fun `an interruption with an easy plan is not a difference`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 8, load7 = 60.0, plan = plan(PlannedKind.EASY, 7.0)))
        assertEquals(AdviceKind.EASY, a.kind)
        assertFalse(a.planDiffers)
    }

    @Test
    fun `the kilometres of an overruled plan never leak into the advice`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 21, load7 = 0.0, plan = plan(PlannedKind.TEMPO, 12.0)))
        assertEquals(AdviceKind.RECOVERY, a.kind)
        assertEquals(20 to 30, a.minutesLow to a.minutesHigh)
        assertTrue(a.kmHigh!! <= 6.0)
    }

    @Test
    fun `an unknown day in the gap is stated as a warning`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 3, gapKnown = false, gapUnknownDays = 2))
        assertTrue(a.warnings.any { it.contains("onbekend") })
    }

    @Test
    fun `two easy runs after a long break are still a build-up, not a long run`() {
        val a = DailyAdvisor.recommend(
            input(daysSinceRun = 1, breakDays = 21, runsSinceBreak = 2, daysSinceLong = 30, daysSinceHard = 30),
        )
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("na_onderbreking", a.rule)
        assertEquals(25 to 40, a.minutesLow to a.minutesHigh)
        assertTrue(a.reasons.first().detail.contains("opbouwen"))
    }

    @Test
    fun `two easy runs after a short break do not reopen quality`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 1, breakDays = 7, runsSinceBreak = 2, daysSinceHard = 10))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("na_onderbreking", a.rule)
    }

    @Test
    fun `a long break keeps one extra calm run before intensity returns`() {
        val a = DailyAdvisor.recommend(
            input(daysSinceRun = 1, breakDays = 21, runsSinceBreak = 3, daysSinceLong = 30, daysSinceHard = 30),
        )
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("na_onderbreking", a.rule)
    }

    @Test
    fun `the build-up ends after enough runs since a short break`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 1, breakDays = 7, runsSinceBreak = 3, daysSinceHard = 10))
        assertEquals(AdviceKind.TEMPO, a.kind)
        assertEquals("kwaliteit_vrij", a.rule)
    }

    @Test
    fun `a build-up run on a planned rest day is shown as a difference`() {
        val a = DailyAdvisor.recommend(input(daysSinceRun = 8, plan = plan(PlannedKind.REST)))
        assertEquals(AdviceKind.EASY, a.kind)
        assertTrue(a.planDiffers)
    }

    // ------------------------------------------------------------------ rule 6b: recovery vs a planned rest day

    @Test
    fun `a recovery run on a planned rest day is shown as a difference`() {
        val a = DailyAdvisor.recommend(input(deviating = 2, plan = plan(PlannedKind.REST)))
        assertEquals(AdviceKind.RECOVERY, a.kind)
        assertTrue(a.planDiffers)
    }

    // ------------------------------------------------------------------ rule 7: race week

    @Test
    fun `the last two days before a race are rest`() {
        val goal = CoachGoal(null, 10_000.0, today.plusDays(2), null)
        val a = DailyAdvisor.recommend(input(goal = goal, plan = plan(PlannedKind.INTERVAL)))
        assertEquals(AdviceKind.REST, a.kind)
        assertEquals("wedstrijdweek_rust", a.rule)
        assertTrue(a.planDiffers)
    }

    @Test
    fun `four days before a race the advice is a short easy run`() {
        val goal = CoachGoal(null, 10_000.0, today.plusDays(4), null)
        val a = DailyAdvisor.recommend(input(goal = goal, plan = plan(PlannedKind.INTERVAL)))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("wedstrijdweek", a.rule)
        assertEquals(30 to 40, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `a race planned today wins over the race week of another goal race`() {
        val goal = CoachGoal(null, 21_097.5, today.plusDays(5), null)
        val a = DailyAdvisor.recommend(input(goal = goal, plan = plan(PlannedKind.RACE, 10.0)))
        assertEquals(AdviceKind.RACE, a.kind)
        assertEquals("wedstrijddag", a.rule)
        assertEquals(10.0, a.kmLow!!, 1e-9)
        assertFalse(a.planDiffers)
        assertNull(a.alternative)
    }

    @Test
    fun `a second race in the same week does not start a second race week`() {
        val goal = CoachGoal(null, 21_097.5, today.plusDays(6), null)
        val raceInPlan = plan(PlannedKind.RACE, 10.0, today.plusDays(3))
        val a = DailyAdvisor.recommend(
            input(goal = goal, plan = plan(PlannedKind.TEMPO, 10.0), weekPlan = listOf(raceInPlan)),
        )
        // The nearest race (in three days) decides, and today stays a calm day in that one race week.
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("wedstrijdweek", a.rule)
        assertEquals(30 to 40, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `a race in the own plan with no goal race still creates a race week`() {
        val a = DailyAdvisor.recommend(
            input(plan = plan(PlannedKind.INTERVAL, 10.0), weekPlan = listOf(plan(PlannedKind.RACE, 10.0, today.plusDays(1)))),
        )
        assertEquals(AdviceKind.REST, a.kind)
        assertEquals("wedstrijdweek_rust", a.rule)
    }

    @Test
    fun `a race in next week's plan still starts the race week`() {
        val race = plan(PlannedKind.RACE, 10.0, today.plusDays(7))
        val a = DailyAdvisor.recommend(input(upcomingRaces = listOf(race)))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("wedstrijdweek", a.rule)
        assertEquals(30 to 40, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `a build-up after a break does not override the race week`() {
        val a = DailyAdvisor.recommend(
            input(
                daysSinceRun = 1, breakDays = 21, runsSinceBreak = 2,
                goal = CoachGoal(null, 10_000.0, today.plusDays(3), null),
            ),
        )
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("wedstrijdweek", a.rule)
        assertEquals(30 to 40, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `the last two days before a race are rest even on the first day back from a break`() {
        val a = DailyAdvisor.recommend(
            input(daysSinceRun = 21, goal = CoachGoal(null, 10_000.0, today.plusDays(2), null)),
        )
        assertEquals(AdviceKind.REST, a.kind)
        assertEquals("wedstrijdweek_rust", a.rule)
        assertNull(a.minutesLow)
    }

    // ------------------------------------------------------------------ rule 8: the plan

    @Test
    fun `the own plan is followed when nothing pleads against it`() {
        val a = DailyAdvisor.recommend(input(plan = plan(PlannedKind.TEMPO, 8.0), readiness = none()))
        assertEquals(AdviceKind.TEMPO, a.kind)
        assertEquals("plan", a.rule)
        assertFalse(a.planDiffers)
        assertEquals(8.0, a.kmLow!!, 1e-9)
        // 8 km at 5:30 per km is 44 minutes, shown as a range of 39 to 49.
        assertEquals(39 to 49, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `a hard plan gives way to the recovery verdict`() {
        val against = listOf(ReadinessPart("hard", "Laatste harde training", Stance.AGAINST, "nog maar 1 dag geleden"))
        val a = DailyAdvisor.recommend(
            input(plan = plan(PlannedKind.TEMPO, 10.0), readiness = level(ReadinessType.TEMPO, ReadinessLevel.MANY, against)),
        )
        assertEquals(AdviceKind.RECOVERY, a.kind)
        assertEquals("plan_aangepast", a.rule)
        assertTrue(a.planDiffers)
        assertEquals(AdviceTone.ATTENTION, a.tone)
    }

    @Test
    fun `a planned long run that does not fit becomes an easy run`() {
        val against = listOf(ReadinessPart("long", "Laatste lange duurloop", Stance.AGAINST, "nog maar 2 dagen geleden"))
        val a = DailyAdvisor.recommend(
            input(plan = plan(PlannedKind.LONG, 24.0), readiness = level(ReadinessType.LONG, ReadinessLevel.MANY, against)),
        )
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("plan_aangepast", a.rule)
    }

    @Test
    fun `a planned rest day is kept`() {
        val a = DailyAdvisor.recommend(input(plan = plan(PlannedKind.REST)))
        assertEquals(AdviceKind.REST, a.kind)
        assertEquals("plan_rust", a.rule)
        assertFalse(a.planDiffers)
    }

    @Test
    fun `plan reasons use the relative day of the input and today keeps vandaag`() {
        val todayPlan = DailyAdvisor.recommend(input(plan = plan(PlannedKind.TEMPO, 8.0)))
        assertTrue(todayPlan.reasons.first().detail.startsWith("Je hebt vandaag "), todayPlan.reasons.first().detail)
        val todayRest = DailyAdvisor.recommend(input(plan = plan(PlannedKind.REST)))
        assertEquals("Je hebt vandaag een rustdag gepland.", todayRest.reasons.first().detail)

        val futurePlan = DailyAdvisor.recommend(input(plan = plan(PlannedKind.TEMPO, 8.0), relativeDay = "deze dag"))
        assertTrue(futurePlan.reasons.first().detail.startsWith("Je hebt deze dag "), futurePlan.reasons.first().detail)
        assertFalse(futurePlan.reasons.first().detail.contains("vandaag"))
        val futureRest = DailyAdvisor.recommend(input(plan = plan(PlannedKind.REST), relativeDay = "deze dag"))
        assertEquals("Je hebt deze dag een rustdag gepland.", futureRest.reasons.first().detail)
        assertFalse(futureRest.reasons.first().detail.contains("vandaag"))
    }

    // ------------------------------------------------------------------ rule 9: free choice

    @Test
    fun `a quality session only when the last hard one is far enough away`() {
        val a = DailyAdvisor.recommend(input())
        assertEquals(AdviceKind.TEMPO, a.kind)
        assertEquals("kwaliteit_vrij", a.rule)
        assertEquals(40 to 60, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `no quality the day after a hard session`() {
        val a = DailyAdvisor.recommend(input(daysSinceHard = 1))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("rustig_vrij", a.rule)
    }

    @Test
    fun `no quality with two active signals`() {
        val a = DailyAdvisor.recommend(input(activeSignals = 2))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("rustig_bij_hoog", a.rule)
    }

    @Test
    fun `no quality when a worse condition trend pleads against it`() {
        val a = DailyAdvisor.recommend(input(condition = RPart("condition", "Conditietrend", RStance.AGAINST, "2 indicatoren slechter")))
        assertEquals(AdviceKind.EASY, a.kind)
    }

    @Test
    fun `no quality when one is already planned later this week`() {
        val later = plan(PlannedKind.INTERVAL, 10.0, today.plusDays(2))
        val a = DailyAdvisor.recommend(input(weekPlan = listOf(later)))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("rustig_vrij", a.rule)
    }

    @Test
    fun `the long run comes first when it is due`() {
        val a = DailyAdvisor.recommend(input(daysSinceLong = 7, requiredAfterLong = 5))
        assertEquals(AdviceKind.LONG, a.kind)
        assertEquals("lange_duurloop_vrij", a.rule)
        assertEquals(80 to 100, a.minutesLow to a.minutesHigh)
    }

    @Test
    fun `no long run when one is already planned later this week`() {
        val later = plan(PlannedKind.LONG, 20.0, today.plusDays(3))
        val a = DailyAdvisor.recommend(input(daysSinceLong = 9, weekPlan = listOf(later)))
        assertEquals(AdviceKind.TEMPO, a.kind)
    }

    @Test
    fun `the own recovery time after a long run is respected`() {
        val a = DailyAdvisor.recommend(input(daysSinceLong = 6, requiredAfterLong = 8))
        assertNotEquals(AdviceKind.LONG, a.kind)
    }

    @Test
    fun `more runs than usual this week gives a calm day instead of a new stimulus`() {
        val a = DailyAdvisor.recommend(input(weekRuns = 5, usualRunDaysPerWeek = 3.5))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("rustig_bij_frequentie", a.rule)
        assertTrue(a.reasons.first().detail.contains("vaker dan gewoonlijk") || a.reasons.first().title.contains("vaker"))
    }

    @Test
    fun `no long run directly after a hard session`() {
        val a = DailyAdvisor.recommend(input(daysSinceLong = 7, daysSinceHard = 1))
        assertNotEquals(AdviceKind.LONG, a.kind)
    }

    @Test
    fun `a long run waits for the own recovery time after a race`() {
        val a = DailyAdvisor.recommend(
            input(daysSinceLong = 10, daysSinceHard = 2, hardClass = SessionClass.RACE, requiredAfterHard = 5),
        )
        assertEquals(AdviceKind.EASY, a.kind)
        assertNotEquals(AdviceKind.LONG, a.kind)
    }

    @Test
    fun `no quality session the day after a long run`() {
        val a = DailyAdvisor.recommend(input(daysSinceLong = 1, daysSinceHard = 4))
        assertEquals(AdviceKind.EASY, a.kind)
        assertEquals("rustig_vrij", a.rule)
    }

    @Test
    fun `no quality session when the intensive week is already full`() {
        val a = DailyAdvisor.recommend(input(hardSessionsLast7 = 2))
        assertEquals(AdviceKind.EASY, a.kind)
    }

    // ------------------------------------------------------------------ alternative at fatigue

    @Test
    fun `an easy run has a shorter very easy alternative from the own usual minutes`() {
        val a = DailyAdvisor.recommend(input(daysSinceHard = 1))
        assertEquals(AdviceKind.EASY, a.kind)
        val alt = a.alternative!!
        assertEquals(AlternativeKind.VERY_EASY, alt.kind)
        assertEquals(25 to 35, alt.minutesLow to alt.minutesHigh)
        assertTrue(alt.text.contains("in plaats van de rustige duurloop"))
        assertNotNull(alt.kmLow)
    }

    @Test
    fun `a long run has a short very easy alternative`() {
        val a = DailyAdvisor.recommend(input(daysSinceLong = 7))
        assertEquals(AdviceKind.LONG, a.kind)
        val alt = a.alternative!!
        assertEquals(AlternativeKind.VERY_EASY, alt.kind)
        assertEquals(30 to 40, alt.minutesLow to alt.minutesHigh)
        assertTrue(alt.text.contains("in plaats van de lange duurloop"))
    }

    @Test
    fun `a quality session has an easy run as alternative`() {
        val a = DailyAdvisor.recommend(input())
        assertEquals(AdviceKind.TEMPO, a.kind)
        val alt = a.alternative!!
        assertEquals(AlternativeKind.EASY, alt.kind)
        assertEquals(40 to 50, alt.minutesLow to alt.minutesHigh)
        assertTrue(alt.text.contains("in plaats van de kwaliteitstraining"))
    }

    @Test
    fun `a recovery run has rest as alternative and no invented duration`() {
        val a = DailyAdvisor.recommend(input(deviating = 2))
        assertEquals(AdviceKind.RECOVERY, a.kind)
        val alt = a.alternative!!
        assertEquals(AlternativeKind.REST, alt.kind)
        assertNull(alt.minutesLow)
        assertNull(alt.kmLow)
    }

    @Test
    fun `rest, a planned rest day, a race and pain have no alternative`() {
        assertNull(DailyAdvisor.recommend(input(plan = plan(PlannedKind.REST))).alternative)
        assertNull(DailyAdvisor.recommend(input(goal = CoachGoal(null, 10_000.0, today, null))).alternative)
        assertNull(DailyAdvisor.recommend(input(painAlert = "Je logde knie met 8 op 10.", painSeverity = 8)).alternative)
        assertNull(DailyAdvisor.recommend(input(done = listOf(run(1, today)))).alternative)
    }

    @Test
    fun `an alternative never invents a duration when the usual minutes are unknown`() {
        val a = DailyAdvisor.recommend(input(daysSinceHard = 1, usualEasyMinutes = null))
        assertEquals(AdviceKind.EASY, a.kind)
        val alt = a.alternative!!
        assertNull(alt.minutesLow)
        assertNull(alt.kmLow)
        assertFalse(alt.text.contains("min"))
    }

    @Test
    fun `the alternative is part of the advice text for the AI prompt`() {
        val a = DailyAdvisor.recommend(input(daysSinceHard = 1))
        assertNotNull(a.alternative)
        assertTrue(a.alternative!!.summary.contains("Korte, zeer rustige duurloop"))
    }

    // ------------------------------------------------------------------ reliability

    @Test
    fun `an advice without a recovery measurement is cautious, not normal`() {
        val a = DailyAdvisor.recommend(input(deviating = null))
        assertEquals(AdviceConfidence.CAUTION, a.confidence)
        assertTrue(a.warnings.any { it.contains("Geen recente Garmin-herstelmetingen") })
    }

    @Test
    fun `an advice without a complete load window is cautious`() {
        val a = DailyAdvisor.recommend(input(load7 = null))
        assertEquals(AdviceConfidence.CAUTION, a.confidence)
    }

    @Test
    fun `a full set of measurements keeps the advice normal`() {
        val a = DailyAdvisor.recommend(input())
        assertEquals(AdviceConfidence.NORMAL, a.confidence)
    }

    @Test
    fun `no duration is invented for an easy run without own usual minutes`() {
        val a = DailyAdvisor.recommend(input(daysSinceHard = 1, usualEasyMinutes = null))
        assertNull(a.minutesLow)
        assertNull(a.durationText)
    }

    // ------------------------------------------------------------------ distances and reasons

    @Test
    fun `distance follows the own easy pace`() {
        val a = DailyAdvisor.recommend(input(daysSinceHard = 1))
        // 40 to 50 minutes at 5:30 per km is 7.3 to 9.1 km.
        assertEquals(7.3, a.kmLow!!, 0.05)
        assertEquals(9.1, a.kmHigh!!, 0.05)
        assertTrue(a.summary!!.contains("km"))
        assertTrue(a.summary!!.contains("min"))
    }

    @Test
    fun `no distance when the own pace is unknown`() {
        val a = DailyAdvisor.recommend(input(daysSinceHard = 1, usualEasyPaceSecPerKm = null))
        assertNull(a.kmLow)
        assertNotNull(a.minutesLow)
    }

    @Test
    fun `the deciding reason comes first and there are at most six`() {
        val a = DailyAdvisor.recommend(
            input(
                deviating = 2, strong = listOf("HRV", "rusthartslag"), activeSignals = 3, loadLevel = OwnLevel.HIGH,
                goal = CoachGoal("Marathon", 42_195.0, today.plusDays(30), null),
            ),
        )
        assertEquals(ReasonTone.KEY, a.reasons.first().tone)
        assertTrue(a.reasons.size <= 6)
        assertEquals(a.reasons.map { it.title }.distinct(), a.reasons.map { it.title })
    }

    @Test
    fun `an unknown load window is never presented as a normal one`() {
        val a = DailyAdvisor.recommend(input(load7 = null, daysSinceHard = 1))
        assertTrue(a.warnings.any { it.contains("niet volledig bekend") })
        assertTrue(a.reasons.any { it.title == "Belasting" && it.detail.contains("niet volledig bekend") })
    }

    @Test
    fun `no Garmin recovery is stated as a limitation`() {
        val a = DailyAdvisor.recommend(input(deviating = null))
        assertTrue(a.warnings.any { it.contains("Geen recente Garmin-herstelmetingen") })
    }

    @Test
    fun `recovery that is measured and fine is not called missing`() {
        val a = DailyAdvisor.recommend(input(deviating = 0))
        assertTrue(a.warnings.none { it.contains("Geen recente Garmin-herstelmetingen") })
        assertTrue(a.reasons.any { it.title == "Herstel" && it.detail.contains("binnen je eigen norm") })
    }
}
