package com.running.analysis

import com.running.coach.CoachInput
import com.running.coach.DailyAdviceSnapshot
import com.running.coach.DailyAdviceSnapshotRepository
import com.running.coach.DailyAdvisor
import com.running.coach.SnapshotAdvice
import com.running.coach.SnapshotAlternative
import com.running.coach.SnapshotCaptureResult
import com.running.coach.SnapshotCaptureStatus
import com.running.coach.SnapshotContext
import com.running.coach.SnapshotFact
import com.running.coach.SnapshotGoal
import com.running.coach.SnapshotLoad
import com.running.coach.SnapshotPain
import com.running.coach.SnapshotParameterFact
import com.running.coach.SnapshotPhysiology
import com.running.coach.SnapshotPlan
import com.running.coach.SnapshotPlanItem
import com.running.coach.SnapshotProvenance
import com.running.coach.SnapshotReadiness
import com.running.coach.SnapshotReason
import com.running.coach.SnapshotRecovery
import com.running.load.LoadAlgorithm
import com.running.load.OwnLevel
import com.running.load.Stance
import com.running.load.TypeReadiness
import com.running.physiology.ParameterOrigin
import com.running.physiology.ParameterValue
import com.running.physiology.PhysiologyParameter
import com.running.plan.PlannedSession
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * Records one compact, immutable snapshot of the Daily Advisor's recommendation per day. [DailyAdvisor] remains the
 * only decision layer: this service only calls it with the same [DailyRecommendationService.basis] the pages use and
 * stores the result with its input context. It never changes a recommendation, fabricates a past snapshot or
 * compensates for a missed session.
 *
 * Capture is safe to repeat: the repository is first-write-wins per date. A failing read or write is logged and
 * returned as [SnapshotCaptureStatus.FAILED], never thrown into a startup job or scheduler.
 */
@Service
class DailySnapshotService(
    private val recommendation: DailyRecommendationService,
    private val loadService: LoadService,
    private val physiologyService: PhysiologyService,
    private val repository: DailyAdviceSnapshotRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun today(): LocalDate = recommendation.today()

    fun findByDate(date: LocalDate): DailyAdviceSnapshot? = repository.findByDate(date)

    fun history(): List<DailyAdviceSnapshot> = repository.findAll()

    /** Captures today's advice unless a snapshot for today already exists. Never throws. */
    fun captureToday(): SnapshotCaptureResult {
        val date = try {
            recommendation.today()
        } catch (e: Exception) {
            log.warn("Daily snapshot capture failed: {}", e.javaClass.simpleName)
            return SnapshotCaptureResult(status = SnapshotCaptureStatus.FAILED, message = e.javaClass.simpleName)
        }
        return try {
            repository.findByDate(date)?.let { return SnapshotCaptureResult(it, SnapshotCaptureStatus.ALREADY_EXISTS) }
            val snapshot = build(date)
            if (repository.record(snapshot)) {
                log.info("Daily advice snapshot stored for {} ({}, {})", snapshot.date, snapshot.advisorVersion, snapshot.loadVersion)
                SnapshotCaptureResult(snapshot, SnapshotCaptureStatus.CREATED)
            } else {
                // Another request stored the same date between our read and insert: first write wins.
                SnapshotCaptureResult(repository.findByDate(date), SnapshotCaptureStatus.ALREADY_EXISTS)
            }
        } catch (e: Exception) {
            // A concurrent duplicate fails on the unique date; that is idempotent, not an error.
            val existing = runCatching { repository.findByDate(date) }.getOrNull()
            if (existing != null) return SnapshotCaptureResult(existing, SnapshotCaptureStatus.ALREADY_EXISTS)
            log.warn("Daily snapshot capture failed for {}: {}", date, e.javaClass.simpleName)
            SnapshotCaptureResult(status = SnapshotCaptureStatus.FAILED, message = e.javaClass.simpleName)
        }
    }

    /** A pain-journal line is what the owner entered; when nothing was logged the advice knew nothing about pain. */
    private fun pain(input: CoachInput) = SnapshotPain(
        alert = journalFact(input.painAlert, "Uit je pijnjournaal"),
        severity = journalFact(input.painSeverity, "Uit je pijnjournaal"),
        note = journalFact(input.painNote, "Uit je pijnjournaal"),
    )

    private fun <T> journalFact(value: T?, source: String): SnapshotFact<T> =
        if (value == null) SnapshotFact(null, SnapshotProvenance.UNKNOWN, "Geen pijnmelding in je pijnjournaal")
        else SnapshotFact(value, SnapshotProvenance.ESTIMATED, source)

    private fun build(date: LocalDate): DailyAdviceSnapshot {
        val load = loadService.snapshot()
        val basis = recommendation.basis(load)
        val input = basis.input
        val advice = DailyAdvisor.recommend(input)
        val physiology = physiologyService.snapshot()
        val overview = load.overview

        val activeSignals = fact(input.activeSignals, SnapshotProvenance.CALCULATED, "Aantal actieve vermoeidheidssignalen van 6")
        val signalsWithData = if (input.activeSignals == null) {
            SnapshotFact<Int>(null, SnapshotProvenance.UNKNOWN, "Aantal signalen met genoeg data")
        } else {
            SnapshotFact(input.signalsWithData, SnapshotProvenance.CALCULATED, "Aantal signalen met genoeg data")
        }
        val loadContext = SnapshotLoad(
            acuteDays = input.acuteDays,
            chronicDays = input.chronicDays,
            acute = fact(overview.acute.sum, SnapshotProvenance.CALCULATED, "Som van je belasting over ${input.acuteDays} dagen"),
            chronic = fact(overview.chronic.sum, SnapshotProvenance.CALCULATED, "Som van je belasting over ${input.chronicDays} dagen"),
            differencePct = fact(overview.differencePct, SnapshotProvenance.CALCULATED, "Verschil met je gemiddelde week"),
            level = if (overview.acuteBand.level == OwnLevel.UNKNOWN) {
                SnapshotFact(null, SnapshotProvenance.UNKNOWN, "Eigen band van je belasting")
            } else {
                SnapshotFact(overview.acuteBand.level.name, SnapshotProvenance.CALCULATED, "Eigen band van je belasting")
            },
            activeSignals = activeSignals,
            signalsWithData = signalsWithData,
            algorithmVersion = LoadAlgorithm.VERSION,
            chronicPerWeek = fact(
                overview.chronic.perWeek,
                SnapshotProvenance.CALCULATED,
                "Gemiddelde week over ${input.chronicDays} dagen",
            ),
        )
        val recovery = SnapshotRecovery(
            deviatingComponents = fact(
                input.deviatingComponents,
                SnapshotProvenance.CALCULATED,
                "Garmin-herstelmetingen buiten je eigen norm",
            ),
            strongComponents = if (input.deviatingComponents == null) {
                SnapshotFact(null, SnapshotProvenance.UNKNOWN, "Sterk afwijkende herstelwaarden")
            } else {
                SnapshotFact(input.strongComponents, SnapshotProvenance.CALCULATED, "Sterk afwijkende herstelwaarden")
            },
            sleepShortfallMinutes = fact(
                input.sleepShortfallMinutes,
                SnapshotProvenance.CALCULATED,
                "Slaapduur tegen je doel",
            ),
            activeSignals = activeSignals,
            signalNames = if (input.activeSignals == null) {
                SnapshotFact(null, SnapshotProvenance.UNKNOWN, "Actieve vermoeidheidssignalen")
            } else {
                SnapshotFact(input.activeSignalNames, SnapshotProvenance.CALCULATED, "Actieve vermoeidheidssignalen")
            },
            readiness = input.readiness.map { it.toSnapshot() },
        )
        val physiologyContext = SnapshotPhysiology(
            parameters = PhysiologyParameter.entries.map { parameter ->
                val value = physiology.value(parameter)
                SnapshotParameterFact(
                    parameter = parameter.name,
                    value = value?.value,
                    provenance = provenance(value),
                    source = value?.source,
                    status = value?.status,
                    asOf = value?.asOf,
                    origin = value?.origin?.name,
                    reliability = value?.reliability?.name,
                )
            },
            hrZonesAvailable = if (physiology.hrZones != null) {
                SnapshotFact(true, SnapshotProvenance.CALCULATED, "Hartslagzones uit Garmin of de app")
            } else {
                SnapshotFact(false, SnapshotProvenance.UNKNOWN, "Hartslagzones uit Garmin of de app")
            },
            paceZonesAvailable = if (physiology.paceZones != null) {
                SnapshotFact(true, SnapshotProvenance.CALCULATED, "Tempozones uit je kritische snelheid")
            } else {
                SnapshotFact(false, SnapshotProvenance.UNKNOWN, "Tempozones uit je kritische snelheid")
            },
            zoneMethod = physiology.zoneMethod?.name,
        )
        val planContext = SnapshotPlan(
            day = input.plan?.toSnapshot(),
            week = basis.weekPlan.sortedBy { it.date }.map { it.toSnapshot() },
            upcomingRaces = basis.upcomingRacePlans.sortedBy { it.date }.map { it.toSnapshot() },
        )
        val context = SnapshotContext(
            load = loadContext,
            recovery = recovery,
            physiology = physiologyContext,
            plan = planContext,
            pain = pain(input),
        )
        return DailyAdviceSnapshot(
            date = date,
            capturedAt = Instant.now(clock),
            advisorVersion = DailyAdvisor.VERSION,
            loadVersion = LoadAlgorithm.VERSION,
            advice = advice.toSnapshot(),
            context = context,
        )
    }

    private fun TypeReadiness.toSnapshot() = SnapshotReadiness(
        type = type.name,
        level = level.name,
        against = parts.count { it.stance == Stance.AGAINST },
    )

    private fun PlannedSession.toSnapshot() = SnapshotPlanItem(
        id = id,
        date = date,
        kind = kind.name,
        distanceKm = distanceKm,
        note = note,
    )

    private fun com.running.coach.DailyAdvice.toSnapshot() = SnapshotAdvice(
        kind = kind.name,
        rule = rule,
        minutesLow = minutesLow,
        minutesHigh = minutesHigh,
        kmLow = kmLow,
        kmHigh = kmHigh,
        lead = lead,
        tone = tone.name,
        confidence = confidence.name,
        planDiffers = planDiffers,
        reasons = reasons.map { SnapshotReason(it.title, it.detail, it.tone.name) },
        alternative = alternative?.let {
            SnapshotAlternative(it.kind.name, it.text, it.minutesLow, it.minutesHigh, it.kmLow, it.kmHigh)
        },
        goal = goal?.let { SnapshotGoal(it.name, it.distanceMeters, it.date, daysToGoal) },
        warnings = warnings,
        plannedSessionId = plan?.id,
        completedActivityIds = done.map { it.id }.distinct(),
    )

    private fun <T> fact(value: T?, provenance: SnapshotProvenance, source: String): SnapshotFact<T> =
        if (value == null) SnapshotFact(null, SnapshotProvenance.UNKNOWN, source)
        else SnapshotFact(value, provenance, source)

    /**
     * Four-level provenance for a physiological parameter: a manual entry or a Garmin setting/model is an estimate,
     * a median of measured mornings is calculated, a Garmin lactate-threshold measurement is measured and a missing
     * value stays unknown.
     */
    private fun provenance(value: ParameterValue?): SnapshotProvenance {
        if (value == null) return SnapshotProvenance.UNKNOWN
        if (value.origin == ParameterOrigin.MANUAL) return SnapshotProvenance.ESTIMATED
        return when (value.parameter) {
            PhysiologyParameter.MAX_HR -> SnapshotProvenance.ESTIMATED
            PhysiologyParameter.RESTING_HR -> if (value.status.startsWith("Garmin-instelling")) {
                SnapshotProvenance.ESTIMATED
            } else {
                SnapshotProvenance.CALCULATED
            }
            PhysiologyParameter.LACTATE_THRESHOLD_HR -> if (value.status.startsWith("Garmin-meting")) {
                SnapshotProvenance.MEASURED
            } else {
                SnapshotProvenance.ESTIMATED
            }
            PhysiologyParameter.CRITICAL_SPEED -> SnapshotProvenance.ESTIMATED
        }
    }
}
