package com.running.race

import com.running.strava.analysis.performance.ElevationAssessment
import com.running.strava.analysis.performance.ElevationGate
import com.running.strava.analysis.performance.ElevationQuality
import com.running.strava.analysis.performance.GradeAdjusted
import com.running.strava.analysis.performance.TerrainComparison
import com.running.strava.domain.ActivityStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Where an elevation profile comes from. A recorded watch profile is labelled as such; it is never called a course profile. */
enum class ProfileProvenance(val text: String) {
    COURSE_PROFILE("parcoursprofiel"),
    HISTORICAL_WATCH("opgenomen hoogte van een eerdere loop"),
}

data class ElevationPoint(val distanceMeters: Double, val elevationMeters: Double)

/** A distance-aligned elevation profile. Points are ordered by distance; duplicates are collapsed by the caller. */
data class TerrainProfile(
    val points: List<ElevationPoint>,
    val provenance: ProfileProvenance,
    val assessment: ElevationAssessment,
) {
    val startMeters: Double get() = points.firstOrNull()?.distanceMeters ?: 0.0
    val endMeters: Double get() = points.lastOrNull()?.distanceMeters ?: 0.0
}

/** One split of a terrain-aware plan. [secondsPerKm] is the actual planned pace; [gapSecondsPerKm] is only an equivalent-effort pace. */
data class TerrainSplit(
    val label: String,
    val fromMeters: Double,
    val toMeters: Double,
    val seconds: Double,
    val cumulativeSeconds: Double,
    val secondsPerKm: Double,
    val gapSecondsPerKm: Double,
    val gainMeters: Double,
    val lossMeters: Double,
    val gradePct: Double,
) {
    val lengthMeters: Double get() = toMeters - fromMeters
}

/** Actual split measured in a completed race, beside the terrain-adjusted even-effort target. */
data class TerrainActualSplit(
    val label: String,
    val seconds: Double?,
    val cumulativeSeconds: Double?,
    val secondsPerKm: Double?,
    val gapSecondsPerKm: Double?,
)

data class TerrainPlan(
    val available: Boolean,
    val reason: String?,
    val provenance: ProfileProvenance?,
    val distanceMeters: Double,
    val targetSeconds: Double,
    val splits: List<TerrainSplit>,
    val actual: List<TerrainActualSplit> = emptyList(),
    val assessment: ElevationAssessment? = null,
    val algorithmVersion: String = TerrainPacing.VERSION,
) {
    val splitSecondsSum: Double get() = splits.sumOf { it.seconds }
    val cumulativeEnd: Double get() = splits.lastOrNull()?.cumulativeSeconds ?: 0.0
    val gainMeters: Double get() = splits.sumOf { it.gainMeters }
    val lossMeters: Double get() = splits.sumOf { it.lossMeters }
}

/**
 * Elevation-aware race pacing and split analysis (improvement plan §4).
 *
 * - Only HIGH-quality profiles (no recording errors detected, which is not proof of accurate elevation) with a known
 *   distance alignment and a material GAP effect may drive targets. Missing, unreliable, ignored, trail, flat or
 *   misaligned profiles fall back with an explicit reason; they never alter the predicted total time.
 * - Grades come from a distance-smoothed profile, not raw point-to-point altitude spikes. The Minetti cost factor is
 *   reused from [GradeAdjusted]; no second GAP formula exists. A split's factor is the distance-weighted mean factor
 *   over the smoothed profile inside the split, so a split that climbs and then descends is not treated as flat.
 * - Effort is spread evenly: actual planned pace follows the cost factor, so the equivalent GAP pace is the same
 *   target on every split. GAP is an equivalent-effort pace, never the planned elapsed pace.
 * - Downhill speed-up and uphill slow-down are capped, and consecutive split factors may not jump abruptly, so noisy
 *   profiles cannot produce unrealistic pace recommendations.
 * - Split times sum to [TerrainPlan.targetSeconds] for every distance, including a partial final split.
 */
object TerrainPacing {
    const val VERSION = "terrain-pacing-v1"
    const val MAX_UPHILL_SLOWDOWN_FACTOR = 1.35
    const val MAX_DOWNHILL_SPEEDUP = 1.15
    const val MAX_GRADE_PCT = 12.0
    const val MIN_GRADE_PCT = -12.0
    const val MAX_CONSECUTIVE_FACTOR_CHANGE = 1.20
    const val SMOOTH_HALF_WINDOW_M = 100.0
    const val GRID_STEP_M = 25.0
    const val MIN_PROFILE_COVERAGE = 0.95
    const val MAX_PROFILE_OVERSHOOT = 0.25

    /** Builds a distance-aligned profile from a recorded stream. Invalid points are skipped; nothing is invented. */
    fun profileFromStream(stream: ActivityStream, assessment: ElevationAssessment): TerrainProfile? {
        val time = stream.time ?: return null
        val dist = stream.distance ?: return null
        val alt = stream.altitude ?: return null
        val n = minOf(time.size, dist.size, alt.size)
        if (n < 2) return null
        val points = ArrayList<ElevationPoint>(n)
        var lastD = Double.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val d = dist[i].toDouble()
            val a = alt[i].toDouble()
            if (!d.isFinite() || !a.isFinite()) continue
            if (points.isEmpty() && d >= 0.0) {
                points += ElevationPoint(d, a)
                lastD = d
            } else if (d > lastD + 0.01) {
                points += ElevationPoint(d, a)
                lastD = d
            }
        }
        if (points.size < 2) return null
        return TerrainProfile(points, ProfileProvenance.HISTORICAL_WATCH, assessment)
    }

    private fun assessForProfile(assessment: ElevationAssessment, ignored: Boolean): Boolean {
        if (ignored || ElevationGate.MANUAL_IGNORE in assessment.reasons) return false
        return assessment.quality == ElevationQuality.HIGH
    }

    private fun rejectionReason(assessment: ElevationAssessment?, ignored: Boolean): String = when {
        assessment == null -> "no_elevation_profile"
        ignored || ElevationGate.MANUAL_IGNORE in assessment.reasons -> ElevationGate.MANUAL_IGNORE
        assessment.quality == ElevationQuality.LOW -> "elevation_unreliable"
        assessment.quality == ElevationQuality.MEDIUM -> "elevation_limited"
        assessment.quality == ElevationQuality.UNKNOWN -> "elevation_unknown"
        else -> "elevation_not_usable"
    }

    /** A plan for a recorded stream (completed race or a historical watch profile), with measured splits beside the target. */
    fun plan(
        distanceMeters: Double,
        targetSeconds: Double,
        stream: ActivityStream?,
        ignored: Boolean = false,
        trail: Boolean = false,
    ): TerrainPlan {
        if (!(distanceMeters > 0) || !(targetSeconds > 0) || !distanceMeters.isFinite() || !targetSeconds.isFinite()) {
            return unavailable(distanceMeters, targetSeconds, "invalid_target")
        }
        if (stream == null) return unavailable(distanceMeters, targetSeconds, "no_elevation_stream")
        val assessment = ElevationGate.assess(stream, ignored, trail)
        if (trail) return unavailable(distanceMeters, targetSeconds, ElevationGate.TRAIL, assessment)
        if (!assessForProfile(assessment, ignored)) {
            return unavailable(distanceMeters, targetSeconds, rejectionReason(assessment, ignored), assessment)
        }
        if (!assessment.usableForDecision) {
            return unavailable(distanceMeters, targetSeconds, "negligible_gap_effect", assessment)
        }
        val profile = profileFromStream(stream, assessment)
            ?: return unavailable(distanceMeters, targetSeconds, "no_elevation_profile", assessment)
        return planWithProfile(distanceMeters, targetSeconds, profile, stream)
    }

    /** Terrain-aware plan from an already validated distance-aligned profile (for example a certified course profile). */
    fun planWithProfile(
        distanceMeters: Double,
        targetSeconds: Double,
        profile: TerrainProfile,
        streamForActual: ActivityStream? = null,
    ): TerrainPlan {
        if (!(distanceMeters > 0) || !(targetSeconds > 0) || !distanceMeters.isFinite() || !targetSeconds.isFinite()) {
            return unavailable(distanceMeters, targetSeconds, "invalid_target")
        }
        if (!assessForProfile(profile.assessment, false)) {
            return unavailable(distanceMeters, targetSeconds, rejectionReason(profile.assessment, false), profile.assessment)
        }
        if (ElevationGate.TRAIL in profile.assessment.reasons) {
            return unavailable(distanceMeters, targetSeconds, ElevationGate.TRAIL, profile.assessment)
        }
        val start = profile.startMeters
        val end = profile.endMeters
        val step = PacePlan.stepMeters(distanceMeters)
        val maxStart = min(step * 0.5, distanceMeters * 0.05)
        if (start > maxStart || end < distanceMeters * MIN_PROFILE_COVERAGE || end > distanceMeters * (1 + MAX_PROFILE_OVERSHOOT)) {
            return unavailable(distanceMeters, targetSeconds, "profile_distance_mismatch", profile.assessment)
        }

        val boundaries = PacePlan.boundaries(distanceMeters)
        if (boundaries.isEmpty()) return unavailable(distanceMeters, targetSeconds, "invalid_target", profile.assessment)

        // Sample the profile on a regular distance grid, then smooth over ±100 m. A single noisy sample therefore
        // cannot create a split swing, while a sustained climb or descent keeps its shape.
        val grid = grid(profile, 0.0, distanceMeters)
        val smooth = smooth(grid, SMOOTH_HALF_WINDOW_M)
        fun elevAt(d: Double): Double = interpolate(smooth, d)

        // Distance-weighted mean Minetti factor over the smoothed profile between a and b, in GRID_STEP_M sub-segments.
        fun meanFactor(a: Double, b: Double): Double {
            var x0 = a
            var weighted = 0.0
            var total = 0.0
            while (x0 < b) {
                val x1 = min(b, x0 + GRID_STEP_M)
                val len = x1 - x0
                if (len <= 0) break
                val grade = ((elevAt(x1) - elevAt(x0)) / len * 100.0).coerceIn(MIN_GRADE_PCT, MAX_GRADE_PCT)
                var f = GradeAdjusted.factor(grade)
                if (!f.isFinite() || f <= 0.0) f = 1.0
                weighted += len * f
                total += len
                x0 = x1
            }
            return if (total > 0) weighted / total else 1.0
        }
        if (abs(meanFactor(0.0, distanceMeters) - 1.0) * 100 < ElevationGate.MIN_MATERIAL_GAP_DEVIATION_PCT) {
            return unavailable(distanceMeters, targetSeconds, "negligible_gap_effect", profile.assessment)
        }

        val raw = ArrayList<DoubleArray>() // [factor, grade, gain, loss]
        var prevFactor: Double? = null
        for ((a, b) in boundaries) {
            val len = b - a
            val ea = elevAt(a)
            val eb = elevAt(b)
            val grade = if (len > 0) ((eb - ea) / len * 100.0).coerceIn(MIN_GRADE_PCT, MAX_GRADE_PCT) else 0.0
            var factor = if (len > 0) meanFactor(a, b) else 1.0
            factor = factor.coerceIn(1.0 / MAX_DOWNHILL_SPEEDUP, MAX_UPHILL_SLOWDOWN_FACTOR)
            val p = prevFactor
            if (p != null) factor = factor.coerceIn(p / MAX_CONSECUTIVE_FACTOR_CHANGE, p * MAX_CONSECUTIVE_FACTOR_CHANGE)
            prevFactor = factor
            val (gain, loss) = gainLoss(smooth, a, b)
            raw += doubleArrayOf(factor, grade, gain, loss)
        }
        val weights = PointWeights(raw.mapIndexed { i, x -> (boundaries[i].second - boundaries[i].first) / 1000.0 * x[0] })
        val totalWeight = weights.total
        if (!(totalWeight > 0) || !totalWeight.isFinite()) {
            return unavailable(distanceMeters, targetSeconds, "invalid_profile", profile.assessment)
        }
        var cumulative = 0.0
        val splits = boundaries.mapIndexed { i, (a, b) ->
            val share = weights.valueAt(i)
            val seconds = targetSeconds * share / totalWeight
            cumulative += seconds
            val len = b - a
            val actualPace = if (len > 0) seconds / (len / 1000.0) else 0.0
            val factor = raw[i][0]
            val gapPace = if (factor > 0) actualPace / factor else actualPace
            TerrainSplit(
                label = PacePlan.label(a, b),
                fromMeters = a, toMeters = b,
                seconds = seconds,
                cumulativeSeconds = cumulative,
                secondsPerKm = actualPace,
                gapSecondsPerKm = gapPace,
                gainMeters = raw[i][2],
                lossMeters = raw[i][3],
                gradePct = raw[i][1],
            )
        }
        // The loop above adds in order; force the last cumulative to exactly the target within floating noise.
        val fixed = if (splits.isNotEmpty()) {
            val diff = targetSeconds - splits.last().cumulativeSeconds
            splits.mapIndexed { i, s ->
                if (i == splits.lastIndex) s.copy(seconds = s.seconds + diff, cumulativeSeconds = targetSeconds) else s
            }
        } else splits
        val actual = if (streamForActual != null) actualSplits(streamForActual, fixed) else emptyList()
        return TerrainPlan(true, null, profile.provenance, distanceMeters, targetSeconds, fixed, actual, profile.assessment)
    }

    private class PointWeights(private val shares: List<Double>) {
        val total: Double = shares.sum()
        fun valueAt(i: Int): Double = shares[i]
    }

    private fun unavailable(distanceMeters: Double, targetSeconds: Double, reason: String, assessment: ElevationAssessment? = null) =
        TerrainPlan(false, reason, null, distanceMeters, targetSeconds, emptyList(), emptyList(), assessment, VERSION)

    private fun grid(profile: TerrainProfile, from: Double, to: Double): DoubleArray {
        val points = profile.points
        if (to <= from) return DoubleArray(1) { points.first().elevationMeters }
        val n = (kotlin.math.ceil((to - from) / GRID_STEP_M).toInt()).coerceAtLeast(1) + 1
        val out = DoubleArray(n)
        var idx = 0
        for (i in 0 until n) {
            val d = min(to, from + i * GRID_STEP_M)
            while (idx + 1 < points.size && points[idx + 1].distanceMeters < d) idx++
            out[i] = interpolateRaw(points, idx, d)
        }
        return out
    }

    private fun interpolateRaw(points: List<ElevationPoint>, belowIndex: Int, d: Double): Double {
        if (d <= points.first().distanceMeters) return points.first().elevationMeters
        if (d >= points.last().distanceMeters) return points.last().elevationMeters
        var i = belowIndex.coerceIn(0, points.size - 2)
        while (i < points.size - 2 && points[i + 1].distanceMeters < d) i++
        val p0 = points[i]
        val p1 = points[i + 1]
        val dd = p1.distanceMeters - p0.distanceMeters
        if (dd <= 0) return p1.elevationMeters
        val t = ((d - p0.distanceMeters) / dd).coerceIn(0.0, 1.0)
        return p0.elevationMeters + (p1.elevationMeters - p0.elevationMeters) * t
    }

    private fun smooth(grid: DoubleArray, halfWindowMeters: Double): DoubleArray {
        val half = max(1, (halfWindowMeters / GRID_STEP_M).toInt())
        val prefix = DoubleArray(grid.size + 1)
        for (i in grid.indices) prefix[i + 1] = prefix[i] + grid[i]
        return DoubleArray(grid.size) { i ->
            val lo = max(0, i - half)
            val hi = min(grid.size - 1, i + half)
            (prefix[hi + 1] - prefix[lo]) / (hi - lo + 1)
        }
    }

    private fun interpolate(values: DoubleArray, d: Double): Double {
        if (values.isEmpty()) return 0.0
        if (values.size == 1) return values[0]
        val x = d / GRID_STEP_M
        if (x <= 0) return values[0]
        if (x >= values.size - 1) return values.last()
        val i = x.toInt().coerceIn(0, values.size - 2)
        val t = x - i
        return values[i] + (values[i + 1] - values[i]) * t
    }

    private fun gainLoss(smooth: DoubleArray, from: Double, to: Double): Pair<Double, Double> {
        if (to <= from) return 0.0 to 0.0
        val i0 = max(0, (from / GRID_STEP_M).toInt().coerceAtMost(smooth.size - 1))
        val i1 = (kotlin.math.ceil(to / GRID_STEP_M).toInt()).coerceAtMost(smooth.size - 1)
        var gain = 0.0
        var loss = 0.0
        var prev = interpolate(smooth, from)
        for (i in i0..i1) {
            val d = min(to, i * GRID_STEP_M)
            if (d <= from) continue
            val cur = interpolate(smooth, d)
            val diff = cur - prev
            if (diff > 0) gain += diff else loss -= diff
            prev = cur
        }
        val tail = interpolate(smooth, to) - prev
        if (tail > 0) gain += tail else loss -= tail
        return gain to loss
    }

    /** Actual split times from the recorded stream, sampled at the same boundaries. Null where the stream has no data. */
    private fun actualSplits(stream: ActivityStream, splits: List<TerrainSplit>): List<TerrainActualSplit> {
        val time = stream.time ?: return emptyList()
        val dist = stream.distance ?: return emptyList()
        val n = minOf(time.size, dist.size)
        if (n < 2) return emptyList()
        fun timeAt(d: Double): Double? {
            if (d <= dist[0]) return time[0].toDouble()
            for (i in 1 until n) {
                val d0 = dist[i - 1].toDouble()
                val d1 = dist[i].toDouble()
                if (d <= d1) {
                    if (d1 <= d0) return time[i].toDouble()
                    val t = ((d - d0) / (d1 - d0)).coerceIn(0.0, 1.0)
                    return time[i - 1] + (time[i] - time[i - 1]) * t
                }
            }
            // The recorded distance may end a little short of the summary distance: tolerate a small tail, not more.
            return if (d - dist[n - 1] <= max(25.0, 0.005 * d)) time[n - 1].toDouble() else null
        }
        val t0 = time[0].toDouble()
        return splits.map { s ->
            val ta = timeAt(s.fromMeters)
            val tb = timeAt(s.toMeters)
            if (ta == null || tb == null || tb - ta <= 0) {
                TerrainActualSplit(s.label, null, null, null, null)
            } else {
                val sec = tb - ta
                val len = s.toMeters - s.fromMeters
                val pace = if (len > 0) sec / (len / 1000.0) else null
                val factor = if (s.secondsPerKm != 0.0 && s.gapSecondsPerKm != 0.0) s.secondsPerKm / s.gapSecondsPerKm else 1.0
                TerrainActualSplit(s.label, sec, tb - t0, pace, pace?.let { it / factor })
            }
        }
    }

    /** Equal-effort reading of a completed race: the two halves on grade-adjusted pace. Plus means the second half was slower. */
    data class GapHalves(val firstGapSecondsPerKm: Double, val secondGapSecondsPerKm: Double) {
        val splitPct: Double get() = (secondGapSecondsPerKm / firstGapSecondsPerKm - 1) * 100
    }

    /**
     * First and second half on GAP, from the measured splits of a [TerrainPlan]. A split that straddles the halfway
     * point is shared pro rata. Null when the plan is unavailable or a split has no measurement.
     */
    fun gapHalves(plan: TerrainPlan): GapHalves? {
        if (!plan.available || plan.splits.isEmpty() || plan.actual.size != plan.splits.size) return null
        val half = plan.distanceMeters / 2
        var t1 = 0.0; var t2 = 0.0; var d1 = 0.0; var d2 = 0.0
        for ((i, s) in plan.splits.withIndex()) {
            val act = plan.actual[i]
            val sec = act.seconds ?: return null
            val len = s.lengthMeters
            if (len <= 0 || s.secondsPerKm <= 0 || s.gapSecondsPerKm <= 0) return null
            val factor = s.secondsPerKm / s.gapSecondsPerKm
            val f1 = (min(s.toMeters, half) - s.fromMeters).coerceIn(0.0, len) / len
            t1 += sec * f1; t2 += sec * (1 - f1)
            d1 += len * f1 * factor; d2 += len * (1 - f1) * factor
        }
        if (!(d1 > 0 && d2 > 0 && t1 > 0 && t2 > 0)) return null
        val a = t1 / (d1 / 1000.0)
        val b = t2 / (d2 / 1000.0)
        return if (a.isFinite() && b.isFinite()) GapHalves(a, b) else null
    }

    /** Short Dutch reason for the page. */
    fun reasonText(reason: String?): String = when (reason) {
        "no_elevation_stream", "no_elevation_profile" -> "geen hoogtedata"
        "elevation_unreliable" -> "hoogtedata niet bruikbaar voor hellingscorrectie"
        "elevation_limited" -> "mogelijke meetfouten in de hoogtedata"
        "elevation_unknown" -> "hoogtedata niet te beoordelen"
        "negligible_gap_effect" -> "vlak parcours: de hellingscorrectie is verwaarloosbaar"
        ElevationGate.TRAIL -> "trailrun: technisch terrein zit niet in de hellingscorrectie"
        "profile_distance_mismatch" -> "hoogteprofiel past niet bij de afstand"
        ElevationGate.MANUAL_IGNORE -> "hellingcorrectie handmatig genegeerd"
        "invalid_target" -> "ongeldige afstand of tijd"
        "invalid_profile" -> "hoogteprofiel ongeldig"
        "no_course_profile" -> "geen parcoursprofiel beschikbaar"
        else -> "geen betrouwbaar hoogteprofiel"
    }
}
