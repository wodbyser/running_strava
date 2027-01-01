package com.running.coach

import java.time.Instant
import java.time.LocalDate

/**
 * How much trust a value in a stored daily snapshot carries. The four labels are the same distinction every page
 * already makes between a device measurement, a calculation, an app estimate and something that was not known.
 */
enum class SnapshotProvenance {
    MEASURED,
    CALCULATED,
    ESTIMATED,
    UNKNOWN,
}

/** One contextual value with its provenance, so a stored recommendation never presents an estimate as a measurement. */
data class SnapshotFact<T>(
    val value: T? = null,
    val provenance: SnapshotProvenance = SnapshotProvenance.UNKNOWN,
    val source: String? = null,
)

/** One reason line as it was shown when the advice was made. */
data class SnapshotReason(val title: String, val detail: String, val tone: String)

/** The lighter alternative of the advice at capture time. */
data class SnapshotAlternative(
    val kind: String,
    val text: String,
    val minutesLow: Int? = null,
    val minutesHigh: Int? = null,
    val kmLow: Double? = null,
    val kmHigh: Double? = null,
)

/** The race goal the advice was aimed at, if any. */
data class SnapshotGoal(
    val name: String? = null,
    val distanceMeters: Double,
    val date: LocalDate,
    val daysToGoal: Long? = null,
)

/**
 * Compact copy of one [DailyAdvice]. Planned and completed work is referenced by id instead of copying the plan
 * structure or the activities themselves.
 */
data class SnapshotAdvice(
    val kind: String,
    val rule: String,
    val minutesLow: Int? = null,
    val minutesHigh: Int? = null,
    val kmLow: Double? = null,
    val kmHigh: Double? = null,
    val lead: String,
    val tone: String,
    val confidence: String,
    val planDiffers: Boolean,
    val reasons: List<SnapshotReason> = emptyList(),
    val alternative: SnapshotAlternative? = null,
    val goal: SnapshotGoal? = null,
    val warnings: List<String> = emptyList(),
    /** Reference to the planned session as it was when the snapshot was taken (null when nothing was planned). */
    val plannedSessionId: Long? = null,
    /** References to the runs already recorded as done at capture time. */
    val completedActivityIds: List<Long> = emptyList(),
)

data class SnapshotLoad(
    val acuteDays: Int,
    val chronicDays: Int,
    val acute: SnapshotFact<Double>,
    /** The sum of the chronic window, kept for compatibility with snapshots stored before the weekly average existed. */
    val chronic: SnapshotFact<Double>,
    val differencePct: SnapshotFact<Double>,
    val level: SnapshotFact<String>,
    val activeSignals: SnapshotFact<Int>,
    val signalsWithData: SnapshotFact<Int>,
    val algorithmVersion: String,
    /** The weekly average the difference percentage is based on; null in legacy snapshots that only stored the sum. */
    val chronicPerWeek: SnapshotFact<Double>? = null,
)

data class SnapshotReadiness(
    val type: String,
    val level: String,
    /** How many checks for this session type spoke against training. */
    val against: Int,
    val provenance: SnapshotProvenance = SnapshotProvenance.CALCULATED,
)

data class SnapshotRecovery(
    val deviatingComponents: SnapshotFact<Int>,
    val strongComponents: SnapshotFact<List<String>>,
    val sleepShortfallMinutes: SnapshotFact<Double>,
    val activeSignals: SnapshotFact<Int>,
    val signalNames: SnapshotFact<List<String>>,
    val readiness: List<SnapshotReadiness> = emptyList(),
)

data class SnapshotParameterFact(
    val parameter: String,
    val value: Double? = null,
    val provenance: SnapshotProvenance = SnapshotProvenance.UNKNOWN,
    val source: String? = null,
    val status: String? = null,
    val asOf: LocalDate? = null,
    val origin: String? = null,
    val reliability: String? = null,
)

data class SnapshotPhysiology(
    val parameters: List<SnapshotParameterFact> = emptyList(),
    val hrZonesAvailable: SnapshotFact<Boolean>,
    val paceZonesAvailable: SnapshotFact<Boolean>,
    val zoneMethod: String? = null,
)

/** A reference to one plan row as it was at capture time. The small kind/date/distance keeps an old snapshot readable after an edit. */
data class SnapshotPlanItem(
    val id: Long? = null,
    val date: LocalDate,
    val kind: String,
    val distanceKm: Double? = null,
    val note: String? = null,
    val provenance: SnapshotProvenance = SnapshotProvenance.CALCULATED,
)

data class SnapshotPlan(
    val day: SnapshotPlanItem? = null,
    val week: List<SnapshotPlanItem> = emptyList(),
    val upcomingRaces: List<SnapshotPlanItem> = emptyList(),
)

/** The pain-journal line the advice used, as the owner entered it (or unknown when there was no entry). */
data class SnapshotPain(
    val alert: SnapshotFact<String> = SnapshotFact(),
    val severity: SnapshotFact<Int> = SnapshotFact(),
    val note: SnapshotFact<String> = SnapshotFact(),
)

/** The compact input context of the recommendation: load, recovery, physiology, plan and the pain journal line used. */
data class SnapshotContext(
    val load: SnapshotLoad,
    val recovery: SnapshotRecovery,
    val physiology: SnapshotPhysiology,
    val plan: SnapshotPlan,
    val pain: SnapshotPain = SnapshotPain(),
)

/** One immutable daily recommendation with the context it was built from and the versions that produced it. */
data class DailyAdviceSnapshot(
    val id: Long = 0,
    val date: LocalDate,
    val capturedAt: Instant,
    val advisorVersion: String,
    val loadVersion: String,
    val advice: SnapshotAdvice,
    val context: SnapshotContext,
)

enum class SnapshotCaptureStatus { CREATED, ALREADY_EXISTS, FAILED }

data class SnapshotCaptureResult(
    val snapshot: DailyAdviceSnapshot? = null,
    val status: SnapshotCaptureStatus,
    val message: String? = null,
)

/** Storage of daily snapshots is append-only: there is no update and no delete. */
interface DailyAdviceSnapshotRepository {
    /** Inserts the snapshot unless a row for the same date already exists. Returns true only when it was inserted. */
    fun record(snapshot: DailyAdviceSnapshot): Boolean
    fun findByDate(date: LocalDate): DailyAdviceSnapshot?
    fun findAll(): List<DailyAdviceSnapshot>
}
