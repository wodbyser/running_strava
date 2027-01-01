package com.running.analysis

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.coach.DailyAdviceSnapshot
import com.running.coach.DailyAdviceSnapshotRepository
import com.running.coach.DailyAdvisor
import com.running.coach.SnapshotAdvice
import com.running.coach.SnapshotAdvice as CoachSnapshotAdvice
import com.running.coach.SnapshotContext
import com.running.coach.SnapshotFact
import com.running.coach.SnapshotLoad
import com.running.coach.SnapshotPain
import com.running.coach.SnapshotPhysiology
import com.running.coach.SnapshotPlan
import com.running.coach.SnapshotProvenance
import com.running.coach.SnapshotRecovery
import com.running.coach.SnapshotCaptureStatus
import com.running.config.DailySnapshotProperties
import com.running.config.GarminProperties
import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.domain.GarminHrvDay
import com.running.garmin.domain.GarminRestingHrDay
import com.running.garmin.domain.GarminSleepDay
import com.running.garmin.domain.GarminSource
import com.running.garmin.spi.GarminRepository
import com.running.load.LoadAlgorithm
import com.running.load.LoadSession
import com.running.pain.PainEntry
import com.running.pain.PainRepository
import com.running.pain.PainSpot
import com.running.pain.PainTrend
import com.running.pain.PainWhen
import com.running.plan.PlanRepository
import com.running.plan.PlannedKind
import com.running.plan.PlannedSession
import com.running.race.LoggedPrediction
import com.running.race.PredictionLogRepository
import com.running.race.RaceGoal
import com.running.race.RaceGoalRepository
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import com.running.tenant.TenantJobRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private val SNAP_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC)
private val SNAP_TODAY: LocalDate = LocalDate.of(2026, 12, 7)
private val SNAP_SRC = GarminSource("test", null, "test")
private val SNAP_ZONES = listOf(GarminHeartRateZones("RUNNING", "LT", 50, 170, 120, 140, 155, 170, 183, 190, SNAP_SRC))

private fun snapStart(daysAgo: Long) = ZonedDateTime.parse("2026-12-07T09:00:00Z").minusDays(daysAgo)

private fun snapRun(id: Long, daysAgo: Long, km: Double = 8.0, minutes: Int = 45, hr: Double? = 145.0): Activity =
    Fixtures.run(id, snapStart(daysAgo), km * 1000, minutes * 60, hr = hr, maxHr = hr?.plus(30))

private fun snapHistory(): List<Activity> = (0 until 40).map { i ->
    val daysAgo = 1L + i * 2
    if (i % 6 == 0) snapRun(i + 1L, daysAgo, km = 18.0, minutes = 90) else snapRun(i + 1L, daysAgo)
}

private fun snapHrv(days: Int) = (0 until days).map {
    GarminHrvDay(SNAP_TODAY.minusDays(it.toLong()), 50 + it % 2, 50, null, 40, 45, 60, null, "BALANCED", null, SNAP_SRC)
}

private fun snapRhr(days: Int) = (0 until days).map { GarminRestingHrDay(SNAP_TODAY.minusDays(it.toLong()), 50 + it % 2, null, null, SNAP_SRC) }

private fun snapSleep(days: Int) = (0 until days).map {
    GarminSleepDay(
        calendarDate = SNAP_TODAY.minusDays(it.toLong()),
        sleepTimeSeconds = 8 * 3600,
        deepSleepSeconds = null,
        lightSleepSeconds = null,
        remSleepSeconds = null,
        awakeSleepSeconds = null,
        unmeasurableSleepSeconds = null,
        napTimeSeconds = null,
        sleepStartGmtMs = null,
        sleepEndGmtMs = null,
        avgRespiration = null,
        avgSleepStress = null,
        avgHeartRate = null,
        overallScore = null,
        overallQualifier = null,
        garminSleepNeedBaseline = null,
        garminSleepNeedActual = null,
        source = SNAP_SRC,
    )
}

private class GarminStub(
    val zones: List<GarminHeartRateZones> = emptyList(),
    val hrv: List<GarminHrvDay> = emptyList(),
    val rhr: List<GarminRestingHrDay> = emptyList(),
    val sleep: List<GarminSleepDay> = emptyList(),
) : GarminRepository by mock(GarminRepository::class.java) {
    override fun findHeartRateZones() = zones
    override fun findHrv(from: LocalDate, to: LocalDate) = hrv.filter { it.calendarDate in from..to }
    override fun findRestingHr(from: LocalDate, to: LocalDate) = rhr.filter { it.calendarDate in from..to }
    override fun findSleep(from: LocalDate, to: LocalDate) = sleep.filter { it.calendarDate in from..to }
}

private class MemoryPlans : PlanRepository {
    val rows = mutableMapOf<LocalDate, PlannedSession>()
    override fun findBetween(from: LocalDate, to: LocalDate) =
        rows.values.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedBy { it.date }
    override fun upsert(plan: PlannedSession): PlannedSession = plan.copy(id = 1).also { rows[it.date] = it }
    override fun delete(date: LocalDate) { rows.remove(date) }
}

private class MemoryPain : PainRepository {
    val rows = mutableListOf<PainEntry>()
    private var next = 1L
    override fun findAll() = rows.sortedByDescending { it.date }
    override fun findBetween(from: LocalDate, to: LocalDate) =
        rows.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }
    override fun save(date: LocalDate, spot: PainSpot, severity: Int, trend: PainTrend?, whenItHurts: PainWhen?, note: String?): PainEntry =
        PainEntry(next++, date, spot, severity, trend, whenItHurts, note).also { rows += it }
    override fun delete(id: Long) { rows.removeIf { it.id == id } }
}

private class MemoryGoals : RaceGoalRepository {
    val goals = mutableListOf<RaceGoal>()
    private var next = 1L
    override fun findAll() = goals.sortedBy { it.date }
    override fun save(distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal =
        RaceGoal(next++, distanceMeters, date, targetSeconds, name).also { goals += it }
    override fun update(id: Long, distanceMeters: Double, date: LocalDate, targetSeconds: Int?, name: String?): RaceGoal? {
        val i = goals.indexOfFirst { it.id == id }
        if (i < 0) return null
        val updated = goals[i].copy(distanceMeters = distanceMeters, date = date, targetSeconds = targetSeconds, name = name)
        goals[i] = updated
        return updated
    }
    override fun delete(id: Long) { goals.removeIf { it.id == id } }
}

private class MemoryLog : PredictionLogRepository {
    val rows = mutableListOf<LoggedPrediction>()
    override fun record(entries: List<LoggedPrediction>) {
        entries.forEach { e -> rows.removeIf { it.date == e.date && it.distanceMeters == e.distanceMeters }; rows += e }
    }
    override fun findAll() = rows.sortedBy { it.date }
}

/** First-write-wins in memory, with switches to simulate a failing or refusing store. */
private class MemorySnapshots : DailyAdviceSnapshotRepository {
    val rows = mutableListOf<DailyAdviceSnapshot>()
    var failRecord = false
    var failRead = false
    var refuseInsert = false
    var onRecord: (() -> Unit)? = null
    private var next = 1L

    override fun record(snapshot: DailyAdviceSnapshot): Boolean {
        onRecord?.invoke()
        if (failRecord) throw IllegalStateException("database down")
        if (refuseInsert) return false
        if (rows.any { it.date == snapshot.date }) return false
        rows += snapshot.copy(id = next++)
        return true
    }

    override fun findByDate(date: LocalDate): DailyAdviceSnapshot? {
        if (failRead) throw IllegalStateException("database down")
        return rows.firstOrNull { it.date == date }
    }

    override fun findAll(): List<DailyAdviceSnapshot> = rows.sortedByDescending { it.date }
}

private fun snapTokens(): PhysiologyOverrides {
    val m = mock(PhysiologyOverrides::class.java)
    `when`(m.restingHr()).thenReturn(null)
    return m
}

private class SnapshotRig(
    val activities: FakeActivityRepository,
    val plans: MemoryPlans,
    val pain: MemoryPain,
    val snapshots: MemorySnapshots,
    val recommendation: DailyRecommendationService,
    val load: LoadService,
    val service: DailySnapshotService,
)

private fun snapshotRig(
    activities: List<Activity>,
    plans: MemoryPlans = MemoryPlans(),
    pain: MemoryPain = MemoryPain(),
    goals: MemoryGoals = MemoryGoals(),
    garmin: GarminStub = GarminStub(SNAP_ZONES, snapHrv(120), snapRhr(120), snapSleep(120)),
    snapshots: MemorySnapshots = MemorySnapshots(),
): SnapshotRig {
    val repo = FakeActivityRepository(activities)
    val props = GarminProperties()
    val perf = PerformanceService(repo, garmin, props, SNAP_CLOCK)
    val recovery = RecoveryService(garmin, snapTokens(), props, SNAP_CLOCK)
    val load = LoadService(repo, garmin, perf, recovery, props, SNAP_CLOCK)
    val planService = PlanService(plans, load)
    val painService = PainService(pain, load)
    val race = RaceService(repo, garmin, BestEffortService(repo), perf, load, recovery, goals, MemoryLog(), props, SNAP_CLOCK)
    val recommendation = DailyRecommendationService(load, planService, race, painService)
    val physiology = PhysiologyService(repo, garmin, snapTokens(), perf, SNAP_CLOCK)
    val service = DailySnapshotService(recommendation, load, physiology, snapshots, SNAP_CLOCK)
    return SnapshotRig(repo, plans, pain, snapshots, recommendation, load, service)
}

class DailySnapshotServiceTest {

    @Test
    fun `capture creates one snapshot with the advice versions and compact context`() {
        val plans = MemoryPlans()
        plans.rows[SNAP_TODAY] = PlannedSession(77, SNAP_TODAY, PlannedKind.EASY, 8.0, "eigen plan")
        val rig = snapshotRig(snapHistory(), plans = plans)

        val result = rig.service.captureToday()

        assertEquals(SnapshotCaptureStatus.CREATED, result.status)
        val snapshot = result.snapshot!!
        assertEquals(SNAP_TODAY, snapshot.date)
        assertEquals(DailyAdvisor.VERSION, snapshot.advisorVersion)
        assertEquals(LoadAlgorithm.VERSION, snapshot.loadVersion)
        assertEquals("daily-advisor-v1", snapshot.advisorVersion)
        assertEquals("load-v3", snapshot.loadVersion)
        assertEquals(77L, snapshot.advice.plannedSessionId)
        assertEquals(77L, snapshot.context.plan.day?.id)
        // The same deterministic advice as the page, never changed by the snapshot layer.
        val live = rig.recommendation.advice()
        assertEquals(live.kind.name, snapshot.advice.kind)
        assertEquals(live.rule, snapshot.advice.rule)
        assertEquals(live.lead, snapshot.advice.lead)
        assertEquals(live.confidence.name, snapshot.advice.confidence)

        // Provenance labels are stored with the context values.
        assertEquals(SnapshotProvenance.CALCULATED, snapshot.context.load.acute.provenance)
        assertNotNull(snapshot.context.load.acute.value)
        assertTrue(snapshot.context.physiology.parameters.isNotEmpty())
        assertTrue(snapshot.context.physiology.parameters.any { it.provenance == SnapshotProvenance.ESTIMATED })
        assertEquals(SnapshotProvenance.UNKNOWN, snapshot.context.pain.alert.provenance)
        assertNull(snapshot.context.pain.alert.value)

        // Compact payload: references only, no copied Strava/Garmin activity or raw data.
        val mapper = ObjectMapper().findAndRegisterModules()
        val json = mapper.writeValueAsString(snapshot.advice) + mapper.writeValueAsString(snapshot.context)
        assertTrue(json.length < 15_000, "snapshot payload must stay compact, was ${json.length} chars")
        assertTrue(json.contains("\"completedActivityIds\""))
        assertFalse(json.contains("averageHeartrate"))
        assertFalse(json.contains("startLatlng"))
        assertFalse(json.contains("streams"))
        assertFalse(json.contains("laps"))
        assertFalse(json.contains("run 1\""))
        assertTrue(json.contains("\"provenance\":\"CALCULATED\""))
        assertEquals(1, rig.snapshots.rows.size)
    }

    @Test
    fun `capture is idempotent for the same day and a refused insert is already exists`() {
        val rig = snapshotRig(snapHistory())

        val first = rig.service.captureToday()
        val second = rig.service.captureToday()

        assertEquals(SnapshotCaptureStatus.CREATED, first.status)
        assertEquals(SnapshotCaptureStatus.ALREADY_EXISTS, second.status)
        assertEquals(first.snapshot!!.date, second.snapshot!!.date)
        assertEquals(first.snapshot!!.capturedAt, second.snapshot!!.capturedAt)
        assertEquals(1, rig.snapshots.rows.size)

        val refusing = MemorySnapshots().apply { refuseInsert = true }
        val refused = snapshotRig(snapHistory(), snapshots = refusing).service.captureToday()
        assertEquals(SnapshotCaptureStatus.ALREADY_EXISTS, refused.status)
        assertTrue(refusing.rows.isEmpty())
    }

    @Test
    fun `a stored snapshot is immutable and the repository has no update or delete path`() {
        val plans = MemoryPlans()
        plans.rows[SNAP_TODAY] = PlannedSession(77, SNAP_TODAY, PlannedKind.EASY, 8.0, "eigen plan")
        val activities = snapHistory().toMutableList()
        val rig = snapshotRig(activities, plans = plans)

        val stored = rig.service.captureToday().snapshot!!
        // Later data and a changed plan never rewrite what was recommended earlier.
        plans.rows[SNAP_TODAY] = PlannedSession(77, SNAP_TODAY, PlannedKind.TEMPO, 12.0, "aangepast")
        activities += snapRun(999, 0)
        val again = rig.service.captureToday()

        assertEquals(SnapshotCaptureStatus.ALREADY_EXISTS, again.status)
        assertEquals(1, rig.snapshots.rows.size)
        val kept = rig.snapshots.findByDate(SNAP_TODAY)!!
        assertEquals(stored.date, kept.date)
        assertEquals(stored.capturedAt, kept.capturedAt)
        assertEquals(stored.advice, kept.advice)
        assertEquals(stored.context, kept.context)
        assertEquals("eigen plan", rig.snapshots.findByDate(SNAP_TODAY)!!.context.plan.day?.note)
        assertEquals(PlannedKind.EASY.name, rig.snapshots.findByDate(SNAP_TODAY)!!.context.plan.day?.kind)

        val methods = DailyAdviceSnapshotRepository::class.java.declaredMethods.map { it.name }.toSet()
        assertEquals(setOf("record", "findByDate", "findAll"), methods)
    }

    @Test
    fun `missing data stays unknown and is never stored as zero or a guess`() {
        val rig = snapshotRig(emptyList(), garmin = GarminStub())

        val result = rig.service.captureToday()

        assertEquals(SnapshotCaptureStatus.CREATED, result.status)
        val snapshot = result.snapshot!!
        assertNull(snapshot.context.load.activeSignals.value)
        assertEquals(SnapshotProvenance.UNKNOWN, snapshot.context.load.activeSignals.provenance)
        assertNull(snapshot.context.load.signalsWithData.value)
        assertEquals(SnapshotProvenance.UNKNOWN, snapshot.context.load.signalsWithData.provenance)
        assertNull(snapshot.context.recovery.deviatingComponents.value)
        assertEquals(SnapshotProvenance.UNKNOWN, snapshot.context.recovery.deviatingComponents.provenance)
        assertNull(snapshot.context.recovery.sleepShortfallMinutes.value)
        assertEquals(SnapshotProvenance.UNKNOWN, snapshot.context.recovery.sleepShortfallMinutes.provenance)
        assertTrue(snapshot.context.physiology.parameters.all { it.value == null })
        assertTrue(snapshot.context.physiology.parameters.all { it.provenance == SnapshotProvenance.UNKNOWN })
        assertNull(snapshot.context.pain.severity.value)
        assertEquals(SnapshotProvenance.UNKNOWN, snapshot.context.pain.severity.provenance)
        assertNull(snapshot.advice.plannedSessionId)
        assertTrue(snapshot.advice.completedActivityIds.isEmpty())

        val page = DailySnapshotPageBuilder.build(listOf(snapshot), null, false) { null }
        val selected = page.selected!!
        assertTrue(selected.loadFacts.any { it.badge.text == "onbeschikbaar" })
        assertEquals("Niets gepland", selected.comparison.planned)
        assertEquals("Nog niets", selected.comparison.done)
    }

    @Test
    fun `an older snapshot keeps its own versions while a new day uses the current ones`() {
        val rig = snapshotRig(snapHistory())
        val old = minimalSnapshot(SNAP_TODAY.minusDays(1)).copy(advisorVersion = "daily-advisor-v0", loadVersion = "load-v2")
        assertTrue(rig.snapshots.record(old))

        val result = rig.service.captureToday()

        assertEquals(SnapshotCaptureStatus.CREATED, result.status)
        assertEquals(DailyAdvisor.VERSION, result.snapshot!!.advisorVersion)
        assertEquals(LoadAlgorithm.VERSION, result.snapshot!!.loadVersion)
        val history = rig.service.history()
        assertEquals(listOf(SNAP_TODAY, SNAP_TODAY.minusDays(1)), history.map { it.date })
        assertEquals("daily-advisor-v0", history.last().advisorVersion)
        assertEquals("load-v2", history.last().loadVersion)
        assertEquals("daily-advisor-v1", history.first().advisorVersion)
        assertEquals("load-v3", history.first().loadVersion)

        val page = DailySnapshotPageBuilder.build(history, SNAP_TODAY.minusDays(1), false) { null }
        assertEquals("daily-advisor-v0", page.selected!!.advisorVersion)
        assertEquals("load-v2", page.selected!!.loadVersion)
        assertEquals(SNAP_TODAY.minusDays(1), page.selected!!.iso.let { LocalDate.parse(it) })
    }

    @Test
    fun `a failing store never throws and returns failed, then recovers`() {
        val rig = snapshotRig(snapHistory())
        rig.snapshots.failRecord = true
        val failed = rig.service.captureToday()
        assertEquals(SnapshotCaptureStatus.FAILED, failed.status)
        assertNotNull(failed.message)
        assertNull(failed.snapshot)
        assertTrue(rig.snapshots.rows.isEmpty())

        rig.snapshots.failRecord = false
        rig.snapshots.failRead = true
        val unreadable = rig.service.captureToday()
        assertEquals(SnapshotCaptureStatus.FAILED, unreadable.status)
        assertTrue(rig.snapshots.rows.isEmpty())

        rig.snapshots.failRead = false
        val recovered = rig.service.captureToday()
        assertEquals(SnapshotCaptureStatus.CREATED, recovered.status)
        assertEquals(1, rig.snapshots.rows.size)
    }

    @Test
    fun `history compares the snapshot with the completed activities that were recorded`() {
        val todayRun = snapRun(100, 0, km = 8.0, minutes = 42)
        val plans = MemoryPlans()
        plans.rows[SNAP_TODAY] = PlannedSession(77, SNAP_TODAY, PlannedKind.EASY, 8.0, "eigen plan")
        val activities = snapHistory() + todayRun
        val rig = snapshotRig(activities, plans = plans)

        val snapshot = rig.service.captureToday().snapshot!!
        assertEquals(listOf(100L), snapshot.advice.completedActivityIds)
        assertEquals(setOf(100L), snapshot.advice.completedActivityIds.toSet())

        val found = DailySnapshotPageBuilder.build(listOf(snapshot), null, false) { id ->
            activities.firstOrNull { it.id == id }
        }
        val comparison = found.selected!!.comparison
        assertEquals(1, comparison.completed.size)
        assertTrue(comparison.completed.single().found)
        assertEquals("run 100", comparison.completed.single().name)
        assertTrue(comparison.completed.single().detail.contains("8,0 km"), comparison.completed.single().detail)
        assertTrue(comparison.completed.single().detail.contains("42 min"), comparison.completed.single().detail)
        assertTrue(comparison.done.contains("run 100"))
        assertTrue(comparison.done.contains("8,0 km"))
        assertTrue(comparison.planned.contains("Rustige duurloop"))
        assertTrue(comparison.planned.contains("8,0 km"))

        // An activity deleted later stays a reference; it is shown as missing, never invented.
        val missing = DailySnapshotPageBuilder.build(listOf(snapshot), null, false) { null }
        assertFalse(missing.selected!!.comparison.completed.single().found)
        assertTrue(missing.selected!!.comparison.completed.single().detail.contains("Niet meer beschikbaar"))
        assertTrue(missing.selected!!.comparison.done.contains("niet meer beschikbaar"))
    }

    @Test
    fun `history shows the Dutch zone method label and falls back for an unknown stored value`() {
        val snapshot = minimalSnapshot(SNAP_TODAY).let { s ->
            s.copy(context = s.context.copy(physiology = s.context.physiology.copy(zoneMethod = "PCT_MAX")))
        }
        val page = DailySnapshotPageBuilder.build(listOf(snapshot), null, false) { null }
        val method = page.selected!!.physiologyFacts.first { it.label == "Methode zones" }
        assertEquals("% van de max-HR", method.value)
        assertFalse(method.value.contains("PCT_MAX"))

        val legacy = minimalSnapshot(SNAP_TODAY).let { s ->
            s.copy(context = s.context.copy(physiology = s.context.physiology.copy(zoneMethod = "LEGACY")))
        }
        val legacyPage = DailySnapshotPageBuilder.build(listOf(legacy), null, false) { null }
        assertEquals("LEGACY", legacyPage.selected!!.physiologyFacts.first { it.label == "Methode zones" }.value)
    }

    @Test
    fun `capture stores the weekly average next to the chronic sum`() {
        val daily = (1..35).map { i -> snapRun(i.toLong(), i.toLong()) }
        val rig = snapshotRig(daily)
        val expected = rig.load.snapshot().overview.chronic

        val snapshot = rig.service.captureToday().snapshot!!
        val load = snapshot.context.load

        assertEquals(expected.sum!!, load.chronic.value!!, 1e-9)
        assertEquals(expected.perWeek!!, load.chronicPerWeek!!.value!!, 1e-9)
        assertEquals(SnapshotProvenance.CALCULATED, load.chronicPerWeek!!.provenance)
        assertEquals("Gemiddelde week over 28 dagen", load.chronicPerWeek!!.source)
        assertEquals("Som van je belasting over 28 dagen", load.chronic.source)
    }

    @Test
    fun `snapshot page shows the weekly average and labels a legacy sum as a sum`() {
        val current = minimalSnapshot(SNAP_TODAY).let { s ->
            s.copy(
                context = s.context.copy(
                    load = s.context.load.copy(
                        acute = SnapshotFact(573.3541, SnapshotProvenance.CALCULATED, "Som van je belasting over 7 dagen"),
                        chronic = SnapshotFact(1097.2682, SnapshotProvenance.CALCULATED, "Som van je belasting over 28 dagen"),
                        chronicPerWeek = SnapshotFact(274.317, SnapshotProvenance.CALCULATED, "Gemiddelde week over 28 dagen"),
                        differencePct = SnapshotFact(109.0115, SnapshotProvenance.CALCULATED, "Verschil met je gemiddelde week"),
                    ),
                ),
            )
        }
        val facts = DailySnapshotPageBuilder.build(listOf(current), null, false) { null }.selected!!.loadFacts
        val week = facts.single { it.label.startsWith("Gemiddelde week") }
        assertEquals("274,3", week.value)
        assertEquals("Gemiddelde week over 28 dagen", week.note)
        assertEquals("+109,0 %", facts.single { it.label == "Verschil met je gemiddelde week" }.value)

        val legacy = minimalSnapshot(SNAP_TODAY.minusDays(1)).let { s ->
            s.copy(
                context = s.context.copy(
                    load = s.context.load.copy(
                        chronic = SnapshotFact(1097.2682, SnapshotProvenance.CALCULATED, "Gemiddelde belasting over 28 dagen"),
                        differencePct = SnapshotFact(109.0115, SnapshotProvenance.CALCULATED, "Verschil met je gemiddelde week"),
                    ),
                ),
            )
        }
        val legacyFacts = DailySnapshotPageBuilder.build(listOf(legacy), null, false) { null }.selected!!.loadFacts
        assertTrue(legacyFacts.none { it.label.startsWith("Gemiddelde week") })
        val sum = legacyFacts.single { it.label == "Som van je belasting over 28 dagen" }
        assertEquals("1.097,3", sum.value)
        assertEquals("Som van je belasting over 28 dagen", sum.note)
    }

    @Test
    fun `a single deviating recovery value uses the singular`() {
        fun factValue(count: Int): String {
            val snapshot = minimalSnapshot(SNAP_TODAY).let { s ->
                s.copy(
                    context = s.context.copy(
                        recovery = s.context.recovery.copy(
                            deviatingComponents = SnapshotFact(count, SnapshotProvenance.CALCULATED, "Garmin-herstelmetingen buiten je eigen norm"),
                        ),
                    ),
                )
            }
            val page = DailySnapshotPageBuilder.build(listOf(snapshot), null, false) { null }
            return page.selected!!.recoveryFacts.single { it.label == "Afwijkende herstelwaarden" }.value
        }
        assertEquals("1 waarde", factValue(1))
        assertEquals("3 waarden", factValue(3))
    }

    @Test
    fun `page builder handles empty history, invalid dates and a missing requested day`() {
        val empty = DailySnapshotPageBuilder.build(emptyList(), null, false) { null }
        assertTrue(empty.empty)
        assertTrue(empty.emptyTitle.contains("Nog geen"))

        val rig = snapshotRig(snapHistory())
        val snapshot = rig.service.captureToday().snapshot!!
        val invalid = DailySnapshotPageBuilder.build(listOf(snapshot), null, true) { null }
        assertTrue(invalid.invalidDate)
        assertFalse(invalid.empty)
        assertNotNull(invalid.selected)

        val missing = DailySnapshotPageBuilder.build(listOf(snapshot), SNAP_TODAY.minusDays(5), false) { null }
        assertNotNull(missing.requestedMissing)
        assertEquals(snapshot.date, LocalDate.parse(missing.selected!!.iso))
    }
}

class DailySnapshotSchedulerTest {

    private fun provider(): org.springframework.beans.factory.ObjectProvider<TenantJobRunner> =
        DefaultListableBeanFactory().getBeanProvider(TenantJobRunner::class.java)

    @Test
    fun `a start-up captures today in the background and the schedule is idempotent`() {
        val rig = snapshotRig(snapHistory())
        val done = CountDownLatch(1)
        rig.snapshots.onRecord = { done.countDown() }
        val scheduler = DailySnapshotScheduler(
            rig.service,
            DailySnapshotProperties(startup = DailySnapshotProperties.Startup(delay = Duration.ZERO)),
            provider(),
        )

        scheduler.captureAtStartup()

        assertTrue(done.await(5, TimeUnit.SECONDS), "start-up snapshot did not run")
        assertEquals(1, rig.snapshots.rows.size)
        assertEquals(SNAP_TODAY, rig.snapshots.rows.single().date)

        scheduler.captureScheduled()
        assertEquals(1, rig.snapshots.rows.size)
    }

    @Test
    fun `start-up capture off writes nothing and a failing capture does not escape`() {
        val rig = snapshotRig(snapHistory())
        val seen = CountDownLatch(1)
        rig.snapshots.onRecord = { seen.countDown() }
        val disabled = DailySnapshotScheduler(
            rig.service,
            DailySnapshotProperties(startup = DailySnapshotProperties.Startup(enabled = false, delay = Duration.ZERO)),
            provider(),
        )
        disabled.captureAtStartup()
        assertFalse(seen.await(200, TimeUnit.MILLISECONDS))
        assertTrue(rig.snapshots.rows.isEmpty())

        rig.snapshots.onRecord = null
        rig.snapshots.failRecord = true
        val failing = DailySnapshotScheduler(
            rig.service,
            DailySnapshotProperties(startup = DailySnapshotProperties.Startup(delay = Duration.ZERO)),
            provider(),
        )
        failing.captureAtStartup()
        assertTrue(rig.snapshots.rows.isEmpty())
        failing.captureScheduled()
        assertTrue(rig.snapshots.rows.isEmpty())
    }
}

/** A minimal valid snapshot for tests that need an older row without building the full analysis. */
private fun minimalSnapshot(date: LocalDate) = DailyAdviceSnapshot(
    id = 0,
    date = date,
    capturedAt = Instant.parse("2026-12-06T06:05:00Z"),
    advisorVersion = DailyAdvisor.VERSION,
    loadVersion = LoadAlgorithm.VERSION,
    advice = CoachSnapshotAdvice(
        kind = "REST",
        rule = "rustig_vrij",
        minutesLow = null,
        minutesHigh = null,
        kmLow = null,
        kmHigh = null,
        lead = "Vandaag geen training.",
        tone = "OK",
        confidence = "NORMAL",
        planDiffers = false,
        reasons = emptyList(),
        alternative = null,
        goal = null,
        warnings = emptyList(),
        plannedSessionId = null,
        completedActivityIds = emptyList(),
    ),
    context = SnapshotContext(
        load = SnapshotLoad(
            acuteDays = 7,
            chronicDays = 28,
            acute = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            chronic = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            differencePct = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            level = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            activeSignals = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            signalsWithData = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            algorithmVersion = LoadAlgorithm.VERSION,
        ),
        recovery = SnapshotRecovery(
            deviatingComponents = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            strongComponents = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            sleepShortfallMinutes = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            activeSignals = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            signalNames = SnapshotFact(null, SnapshotProvenance.UNKNOWN, "test"),
            readiness = emptyList(),
        ),
        physiology = SnapshotPhysiology(
            parameters = emptyList(),
            hrZonesAvailable = SnapshotFact(false, SnapshotProvenance.UNKNOWN, "test"),
            paceZonesAvailable = SnapshotFact(false, SnapshotProvenance.UNKNOWN, "test"),
            zoneMethod = null,
        ),
        plan = SnapshotPlan(day = null, week = emptyList(), upcomingRaces = emptyList()),
        pain = SnapshotPain(),
    ),
)
