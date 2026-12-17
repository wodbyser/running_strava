package com.running.strava.analysis

import com.running.strava.analysis.TrainingAssessment.RatingTone
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainCohort
import com.running.strava.domain.SessionType
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Efficiency of one run next to comparable runs of the owner. One definition for the training analysis; the
 * Prestaties pages keep their own steady-window EF (which needs the streams), this object uses the summary values
 * (distance, moving time, average heart rate) so it can compare a single training with the whole history cheaply.
 *
 * Comparability uses the same ideas as [com.running.strava.analysis.performance.ComparableRuns]: same kind of
 * session, distance within 20 %, the same terrain and a heart rate within 10 bpm. That keeps a fast interval out of a
 * calm long run. All thresholds are APP HEURISTICS (class D), not validated science.
 */
object EfficiencyComparison {

    /** Below this many comparable runs the comparison says nothing. */
    const val MIN_MATCHES = 3

    /** Runs older than this are not used as a reference: form and conditions change too much. */
    const val WINDOW_DAYS = 180L

    const val MIN_DISTANCE_RATIO = 0.8
    const val MAX_DISTANCE_RATIO = 1.25
    const val MAX_HR_DIFF_BPM = 10.0
    const val MAX_ELEVATION_DIFF_PER_KM = 5.0

    /** Difference bands for the verdict: 2 % is the app's EF noise band, 5 % is a clear difference. */
    const val SAME_PCT = 2.0
    const val CLEAR_PCT = 5.0

    data class RunEf(
        val activityId: Long,
        val date: LocalDate,
        val sessionType: SessionType,
        val distanceMeters: Double,
        val movingSeconds: Int,
        val avgHr: Double,
        val elevationPerKm: Double,
        val isTrainer: Boolean,
        val eligible: Boolean,
        /** Terrain class from the central classifier; only runs from the same class are compared. */
        val surface: Terrain = Terrain.UNKNOWN,
    ) {
        val speed: Double get() = if (movingSeconds > 0) distanceMeters / movingSeconds else 0.0
        val ef: Double? get() = EfficiencyFactor.pooled(
            listOf(EfficiencyFactor.Sample(distanceMeters, movingSeconds.toDouble(), avgHr)),
        )
    }

    data class Result(
        val ef: Double,
        /** Metres per heartbeat (EF x 60), the unit the pages show. */
        val metersPerHeartbeat: Double,
        val medianEf: Double?,
        val changePct: Double?,
        val matches: Int,
        val hrMedian: Double?,
        val paceMedian: Double?,
        val tone: RatingTone,
        val reason: Reason?,
    )

    enum class Reason { NOT_ENOUGH_HISTORY, NOT_ENOUGH_MATCHES, NO_HR }

    private fun family(type: SessionType): Int = when (type) {
        SessionType.STEADY, SessionType.STRIDES -> 0
        SessionType.TEMPO -> 1
        SessionType.INTERVAL -> 2
        SessionType.RACE -> 3
        SessionType.WALK -> 4
    }

    fun analyze(reference: RunEf, all: List<RunEf>): Result? {
        val refEf = reference.ef ?: return null
        val from = reference.date.minusDays(WINDOW_DAYS)
        val candidates = all.filter { c ->
            c.activityId != reference.activityId &&
                c.eligible &&
                c.sessionType != SessionType.WALK &&
                family(c.sessionType) == family(reference.sessionType) &&
                c.isTrainer == reference.isTrainer &&
                TerrainCohort.compatible(c.surface, reference.surface) &&
                !c.date.isAfter(reference.date) &&
                !c.date.isBefore(from) &&
                c.ef != null &&
                distanceRatioOk(reference, c) &&
                abs(c.avgHr - reference.avgHr) <= MAX_HR_DIFF_BPM &&
                abs(c.elevationPerKm - reference.elevationPerKm) <= MAX_ELEVATION_DIFF_PER_KM
        }
        val enoughPool = all.count { it.eligible && it.ef != null && !it.date.isAfter(reference.date) && !it.date.isBefore(from) }
        val efValues = candidates.mapNotNull { it.ef }
        val median = median(efValues)
        val tone = when {
            median == null -> RatingTone.UNKNOWN
            refEf / median - 1 >= SAME_PCT / 100 -> RatingTone.GOOD
            refEf / median - 1 > -SAME_PCT / 100 -> RatingTone.UNKNOWN
            refEf / median - 1 > -CLEAR_PCT / 100 -> RatingTone.ATTENTION
            else -> RatingTone.BAD
        }
        return Result(
            ef = refEf,
            metersPerHeartbeat = refEf * 60,
            medianEf = median,
            changePct = median?.let { (refEf / it - 1) * 100 },
            matches = efValues.size,
            hrMedian = median(candidates.map { it.avgHr }),
            paceMedian = median(candidates.mapNotNull { c -> c.speed.takeIf { it > 0 }?.let { 1000.0 / it } }),
            tone = if (efValues.size >= MIN_MATCHES) tone else RatingTone.UNKNOWN,
            reason = when {
                enoughPool < MIN_MATCHES -> Reason.NOT_ENOUGH_HISTORY
                efValues.size < MIN_MATCHES -> Reason.NOT_ENOUGH_MATCHES
                else -> null
            },
        )
    }

    /** A run without heart rate cannot have an EF, so the caller should not even try. */
    fun referenceFor(
        activityId: Long,
        date: LocalDate,
        sessionType: SessionType,
        distanceMeters: Double,
        movingSeconds: Int,
        avgHr: Double?,
        elevationPerKm: Double,
        isTrainer: Boolean,
        eligible: Boolean,
        surface: Terrain = Terrain.UNKNOWN,
    ): RunEf? = avgHr?.let {
        RunEf(activityId, date, sessionType, distanceMeters, movingSeconds, it, elevationPerKm, isTrainer, eligible, surface)
    }

    /** True when the candidate is in the same distance band as the reference. The reference is never filtered. */
    fun distanceRatioOk(reference: RunEf, candidate: RunEf): Boolean {
        if (reference.distanceMeters <= 0 || candidate.distanceMeters <= 0) return false
        val ratio = candidate.distanceMeters / reference.distanceMeters
        return ratio in MIN_DISTANCE_RATIO..MAX_DISTANCE_RATIO
    }

    /** Days between two runs, used by the page to say how old the comparison is. */
    fun ageDays(reference: RunEf, candidate: RunEf): Long = abs(ChronoUnit.DAYS.between(candidate.date, reference.date))

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
    }
}
