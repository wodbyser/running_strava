package com.running.strava.analysis.performance

import com.running.strava.analysis.terrain.Technicality
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainGap
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Quality class of the recorded elevation profile, shared by every terrain-aware decision. HIGH means no detectable
 * recording errors (noise, spikes, gaps), NOT verified accurate elevation: a consistently biased, drifting, shifted or
 * inverted but smooth profile can still be HIGH because no independent elevation reference exists.
 */
enum class ElevationQuality(val text: String) {
    HIGH("geen meetfouten gevonden"),
    MEDIUM("mogelijke meetfouten"),
    LOW("niet bruikbaar voor hellingscorrectie"),
    UNKNOWN("niet te beoordelen"),
}

/**
 * Result of the one deterministic elevation gate. Only HIGH quality with [eligibleForGap] may drive a
 * terrain-aware verdict or split target. MEDIUM may be shown as information with a caution; LOW and UNKNOWN
 * always fall back to the ordinary calculation. [reasons] are stable reason codes, never a score.
 */
data class ElevationAssessment(
    val quality: ElevationQuality,
    val eligibleForGap: Boolean,
    val reasons: List<String>,
    val gapDeviationPct: Double? = null,
    val diagnostics: Map<String, Double> = emptyMap(),
    val algorithmVersion: String = ElevationGate.VERSION,
) {
    val noErrorsDetected: Boolean get() = quality == ElevationQuality.HIGH
    val usableForDecision: Boolean get() = quality == ElevationQuality.HIGH && eligibleForGap
    /**
     * HIGH quality and not manually ignored: GAP-EF of this run may sit in a terrain-aware cohort. A flat run qualifies
     * (its GAP equals its pace, so it adds no noise) but only [usableForDecision] runs make a GAP cohort worth using.
     */
    val gapCompatible: Boolean get() = quality == ElevationQuality.HIGH && ElevationGate.MANUAL_IGNORE !in reasons &&
            ElevationGate.TRAIL !in reasons
    val hasDefiniteQuality: Boolean get() = quality == ElevationQuality.HIGH || quality == ElevationQuality.MEDIUM

    companion object {
        fun unknown(reason: String = "no_elevation_stream", ignored: Boolean = false, trail: Boolean = false): ElevationAssessment =
            ElevationAssessment(ElevationQuality.UNKNOWN, false, listOf(reason)).withFlags(ignored, trail)
    }
}

/**
 * Shared elevation reliability gate (docs/archive/GAP_improvements.md). Deterministic checks on the recorded altitude,
 * grade, time and distance streams. No source metadata is invented and a barometer or a large ascent is never
 * taken as proof of accuracy. Thresholds are conservative proposals calibrated against the historical streams
 * (see docs/improvement-plan.md §1.6).
 */
object ElevationGate {
    const val VERSION = "elevation-v2"
    const val MANUAL_IGNORE = "manual_ignore_elevation_correction"
    const val TRAIL = "trail_technical_terrain"
    const val RECORDING_PAUSE = "recording_pause"
    const val PAUSE_MAX_DISTANCE_M = 50.0

    const val MIN_SAMPLES = 60
    const val MAX_GAP_SECONDS = 30.0
    const val MAX_MISSING_SAMPLE_SECONDS = 5.0
    const val MAX_INSTANT_ALTITUDE_M = 3.0
    const val MILD_INSTANT_ALTITUDE_M = 2.0
    const val OSCILLATION_HARD = 2.6
    const val OSCILLATION_SOFT = 2.0
    const val SMOOTH_SECONDS = 10.0
    const val SMOOTH_SOFT_SECONDS = 5.0
    const val SMOOTH_HARD_SECONDS = 15.0
    const val GRADE_MAE_HARD = 3.0
    const val GRADE_MAE_SOFT = 2.0
    const val GRADE_CORR_HARD = 0.35
    const val GRADE_CORR_SOFT = 0.50
    const val MAX_EXTREME_GRADE_SHARE = 0.05
    const val EXTREME_GRADE_PCT = 25.0
    const val SMOOTH_SENSITIVITY_HARD = 0.40
    const val SMOOTH_SENSITIVITY_SOFT = 0.20
    const val MIN_MATERIAL_GAP_DEVIATION_PCT = 0.5
    const val MAX_SAMPLE_SPEED_MS = 12.0
    const val NOISE_SMOOTH_SECONDS = 10.0
    const val NOISE_GAIN_STEP_M = 5.0
    val NOISE_REASONS = setOf("altitude_spike", "altitude_jump", "altitude_oscillation", "noisy_elevation", "smoothing_sensitive")

    private fun Double.finite(): Boolean = !isNaN() && !isInfinite()
    private fun Float.finite(): Boolean = !isNaN() && !isInfinite()

    fun assess(
        stream: ActivityStream?,
        ignored: Boolean = false,
        trail: Boolean = false,
        terrain: Terrain = Terrain.UNKNOWN,
        technicality: Technicality = Technicality.UNKNOWN,
    ): ElevationAssessment {
        // Terrain and technical difficulty are separate from the elevation quality gate: only technical ground blocks
        // GAP, while a non-technical trail or mixed route is judged by the same quality gate as a road run.
        val blocked = trail || TerrainGap.blocksGap(terrain, technicality)
        if (stream == null) return ElevationAssessment.unknown("no_elevation_stream", ignored, blocked)
        val time = stream.time ?: return ElevationAssessment.unknown("no_time_stream", ignored, blocked)
        val dist = stream.distance ?: return ElevationAssessment.unknown("no_distance_stream", ignored, blocked)
        val alt = stream.altitude ?: return ElevationAssessment.unknown("no_altitude_stream", ignored, blocked)
        val n = min(time.size, dist.size)
        if (n < MIN_SAMPLES || alt.size < MIN_SAMPLES) return ElevationAssessment.unknown("too_few_samples", ignored, blocked)
        val grade = stream.gradeSmooth?.takeIf { it.size >= n }

        val reasons = ArrayList<String>()
        var quality = ElevationQuality.HIGH
        fun soft(reason: String) {
            if (reason !in reasons) reasons += reason
            if (quality == ElevationQuality.HIGH || quality == ElevationQuality.MEDIUM) quality = ElevationQuality.MEDIUM
        }
        fun hard(reason: String) {
            if (reason !in reasons) reasons += reason
            quality = ElevationQuality.LOW
        }

        val coverage = alt.size.toDouble() / n
        if (coverage < 0.95) hard("missing_elevation_samples")
        else if (coverage < 0.999) soft("partial_elevation_coverage")
        val m = min(n, alt.size)
        if (m < MIN_SAMPLES) return ElevationAssessment.unknown("too_few_samples", ignored, blocked)

        // Non-finite values are invalid data, never silently skipped into a fake profile.
        var nonFinite = 0
        for (i in 0 until m) {
            if (!alt[i].finite() || !dist[i].finite()) nonFinite++
        }
        if (nonFinite > 0) hard("non_finite_elevation")

        var gaps = 0
        var pauses = 0
        var missingSamples = 0
        var spike = false
        var mildJump = false
        var maxDa = 0.0
        var rawAscent = 0.0
        var prevD = dist[0].toDouble()
        var prevA = alt[0].toDouble()
        var prevT = time[0].toDouble()
        for (i in 1 until m) {
            val t = time[i].toDouble()
            val d = dist[i].toDouble()
            val a = alt[i].toDouble()
            val dt = t - prevT
            val dd = d - prevD
            val da = a - prevA
            if (!a.finite() || !d.finite() || !t.finite() || !dt.finite()) {
                prevD = d; prevA = a; prevT = t
                continue
            }
            if (dt > MAX_GAP_SECONDS && dd >= -1.0 && dd <= PAUSE_MAX_DISTANCE_M) pauses++
            else if (dt <= 0.0 || dt > MAX_GAP_SECONDS || dd < -1.0 || (dt > 0 && dd / dt > MAX_SAMPLE_SPEED_MS)) gaps++
            else if (dt > MAX_MISSING_SAMPLE_SECONDS) missingSamples++
            if (da > 0) rawAscent += da
            val ada = abs(da)
            if (dt in 0.0..MAX_MISSING_SAMPLE_SECONDS) {
                if (ada > maxDa) maxDa = ada
                if (ada > MAX_INSTANT_ALTITUDE_M) spike = true else if (ada > MILD_INSTANT_ALTITUDE_M) mildJump = true
            }
            prevD = d; prevA = a; prevT = t
        }
        if (gaps > 0) hard("gps_gap")
        if (pauses > 0) hard(RECORDING_PAUSE)
        if (missingSamples > 0) soft("missing_samples")
        if (spike) hard("altitude_spike") else if (mildJump) soft("altitude_jump")

        val totalDist = max(0.0, dist[m - 1].toDouble() - dist[0].toDouble())

        // Moving-average altitude over time windows; raw ascent vs smoothed ascent exposes oscillation.
        val smooth10 = movingAverage(time, alt, m, SMOOTH_SECONDS)
        val ascent10 = ascent(smooth10)
        // A genuine 30 m climb over 10 km keeps most of its ascent after a 10 s smoothing; an 8 m profile with
        // 30 m of noise does not. The small floor keeps a nearly flat profile from dividing by almost zero.
        val oscRatio = if (rawAscent >= 2.0) rawAscent / max(ascent10, 0.5) else 1.0
        if (oscRatio > OSCILLATION_HARD) hard("altitude_oscillation")
        else if (oscRatio > OSCILLATION_SOFT) soft("noisy_elevation")

        // Smoothing sensitivity: a profile whose ascent changes a lot with the smoothing window is unstable.
        val smooth5 = movingAverage(time, alt, m, SMOOTH_SOFT_SECONDS)
        val smooth15 = movingAverage(time, alt, m, SMOOTH_HARD_SECONDS)
        val a5 = ascent(smooth5)
        val a15 = ascent(smooth15)
        val denom = max(max(a5, a15), 3.0)
        val sensitivity = if (totalDist > 0 && max(a5, a15) >= 3.0) abs(a5 - a15) / denom else 0.0
        if (sensitivity > SMOOTH_SENSITIVITY_HARD) hard("smoothing_sensitive")
        else if (sensitivity > SMOOTH_SENSITIVITY_SOFT) soft("smoothing_sensitive")

        // Grade stream is what the app's GAP formula consumes; without it no GAP decision is possible.
        if (grade == null) {
            return ElevationAssessment(
                ElevationQuality.UNKNOWN, false, (reasons + "no_grade_stream").distinct(), null,
                mapOf("samples" to m.toDouble(), "max_instant_altitude_change_m" to maxDa),
                VERSION,
            ).withFlags(ignored, blocked)
        }
        val extreme = (0 until m).count { abs(grade[it].toDouble()) > EXTREME_GRADE_PCT }
        val extremeShare = extreme.toDouble() / m
        if (extremeShare > MAX_EXTREME_GRADE_SHARE) hard("extreme_grade")

        // Compare the altitude-derived grade with Strava's grade stream over 10-sample windows. Strava derives
        // grade_smooth from its own altitude stream, so this is an internal-consistency check, not an independent reference.
        var paired = 0
        var sumAbs = 0.0
        val xs = ArrayList<Double>()
        val ys = ArrayList<Double>()
        var i = 5
        while (i + 5 < m) {
            val dd = dist[i + 5].toDouble() - dist[i - 5].toDouble()
            val dt = time[i + 5].toDouble() - time[i - 5].toDouble()
            if (dd >= 5.0 && dt > 0 && dt <= MAX_GAP_SECONDS) {
                val gd = (alt[i + 5].toDouble() - alt[i - 5].toDouble()) / dd * 100
                val gs = grade[i].toDouble()
                if (gd.finite() && gs.finite() && abs(gd) <= 40 && abs(gs) <= 40) {
                    paired++
                    sumAbs += abs(gd - gs)
                    xs += gd; ys += gs
                }
            }
            i += 5
        }
        var mae: Double? = null
        var corr: Double? = null
        if (paired > 0) {
            mae = sumAbs / paired
            if (mae > GRADE_MAE_HARD) hard("grade_elevation_mae") else if (mae > GRADE_MAE_SOFT) soft("grade_elevation_mae")
            if (paired >= 10) {
                val mx = xs.average(); val my = ys.average()
                val vx = xs.sumOf { (it - mx) * (it - mx) }
                val vy = ys.sumOf { (it - my) * (it - my) }
                if (vx > 0 && vy > 0) {
                    val c = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sqrt(vx * vy)
                    corr = c
                    if (c < GRADE_CORR_HARD) hard("grade_elevation_correlation")
                    else if (c < GRADE_CORR_SOFT) soft("grade_elevation_correlation")
                }
            }
        } else {
            soft("limited_grade_validation")
        }

        // Materiality: nearly flat profiles stay HIGH quality but are not eligible for a GAP decision.
        val avgFactor = averageFactor(time, alt, dist, m)
        val deviationPct = if (avgFactor != null && avgFactor.finite()) abs(avgFactor - 1.0) * 100 else null
        val material = deviationPct != null && deviationPct >= MIN_MATERIAL_GAP_DEVIATION_PCT && totalDist > 0
        if (!material) {
            if ("negligible_gap_effect" !in reasons) reasons += "negligible_gap_effect"
        }
        val eligible = quality == ElevationQuality.HIGH && material && !ignored && !blocked && deviationPct != null
        return ElevationAssessment(
            quality = quality,
            eligibleForGap = eligible,
            reasons = reasons.distinct(),
            gapDeviationPct = deviationPct,
            diagnostics = mapOf(
                "samples" to m.toDouble(),
                "elevation_coverage" to coverage,
                "max_instant_altitude_change_m" to maxDa,
                "oscillation_ratio" to oscRatio,
                "raw_ascent_m" to rawAscent,
                "smooth_ascent_m" to ascent10,
                "smoothing_sensitivity" to sensitivity,
                "grade_mae_pct" to (mae ?: Double.NaN),
                "grade_correlation" to (corr ?: Double.NaN),
                "extreme_grade_share" to extremeShare,
                "gap_deviation_pct" to (deviationPct ?: Double.NaN),
                "gps_gaps" to gaps.toDouble(),
                "recording_pauses" to pauses.toDouble(),
            ),
            algorithmVersion = VERSION,
        ).withFlags(ignored, blocked)
    }

    /**
     * Ascent after suppressing recording noise: a 10 s moving average followed by a 5 m hysteresis filter. Real
     * climbs and descents larger than the step survive; jitter and short spikes do not. Internal for [ElevationGain].
     */
    internal fun noiseFilteredAscent(time: List<Int>, alt: List<Float>, n: Int = minOf(time.size, alt.size)): Double? {
        if (n < MIN_SAMPLES) return null
        val smooth = movingAverage(time, alt, n, NOISE_SMOOTH_SECONDS)
        if (smooth.any { !it.finite() }) return null
        return hysteresisAscent(smooth, NOISE_GAIN_STEP_M)
    }

    private fun hysteresisAscent(values: DoubleArray, step: Double): Double {
        if (values.isEmpty()) return 0.0
        var low = values[0]
        var high = values[0]
        var rising = false
        var gain = 0.0
        for (i in 1 until values.size) {
            val v = values[i]
            if (!rising) {
                if (v < low) low = v
                else if (v >= low + step) {
                    rising = true
                    high = v
                    gain += v - low
                }
            } else {
                if (v > high) {
                    gain += v - high
                    high = v
                } else if (v <= high - step) {
                    rising = false
                    low = v
                }
            }
        }
        return gain
    }

    /** Time-window moving average of altitude; prefix sums keep it linear. */
    private fun movingAverage(time: List<Int>, alt: List<Float>, n: Int, windowSeconds: Double): DoubleArray {
        val out = DoubleArray(n)
        val half = windowSeconds / 2.0
        var lo = 0
        var hi = 0
        var sum = 0.0
        for (i in 0 until n) {
            val t = time[i].toDouble()
            while (hi < n && time[hi].toDouble() <= t + half) {
                val v = alt[hi].toDouble()
                if (v.finite()) sum += v
                hi++
            }
            while (lo < n && time[lo].toDouble() < t - half) {
                val v = alt[lo].toDouble()
                if (v.finite()) sum -= v
                lo++
            }
            val count = (lo until hi).count { alt[it].finite() }
            out[i] = if (count > 0) sum / count else alt[i].toDouble()
        }
        return out
    }

    private fun ascent(values: DoubleArray): Double {
        var s = 0.0
        for (i in 1 until values.size) {
            val d = values[i] - values[i - 1]
            if (d > 0 && d.finite()) s += d
        }
        return s
    }

    /** Distance-weighted average Minetti cost factor over smoothed grades. */
    fun averageFactor(time: List<Int>, alt: List<Float>, dist: List<Float>, n: Int = minOf(time.size, dist.size, alt.size)): Double? {
        if (n < 2) return null
        val smooth = movingAverage(time, alt, n, SMOOTH_SECONDS)
        var last = 0
        var totalDd = 0.0
        var weighted = 0.0
        for (i in 1 until n) {
            val dt = time[i].toDouble() - time[last].toDouble()
            if (dt < SMOOTH_SECONDS && i < n - 1) continue
            val dd = dist[i].toDouble() - dist[last].toDouble()
            if (dd > 0.5 && dd.finite()) {
                val g = ((smooth[i] - smooth[last]) / dd * 100).coerceIn(-20.0, 20.0)
                val f = GradeAdjusted.factor(g)
                if (f.finite() && f > 0) {
                    weighted += dd * f
                    totalDd += dd
                }
            }
            last = i
        }
        return if (totalDd > 0) weighted / totalDd else null
    }
}

/**
 * Verified elevation gain for training classification and display. The Strava summary is kept unless the altitude
 * stream shows recording noise (see [ElevationGate.NOISE_REASONS]); then the gain is recomputed from the smoothed
 * stream with a hysteresis step and only used when it is lower, so noise cannot inflate a run's terrain class.
 */
object ElevationGain {
    const val VERSION = "elevation-gain-v1"

    data class Verified(
        val gainMeters: Double,
        val corrected: Boolean,
        val noiseReasons: List<String>,
    )

    fun verify(activity: Activity, stream: ActivityStream?, assessment: ElevationAssessment? = null): Verified {
        val summary = activity.totalElevationGain.toDouble().let { if (it.isFinite() && it >= 0.0) it else 0.0 }
        val time = stream?.time
        val alt = stream?.altitude
        if (stream == null || time == null || alt == null) return Verified(summary, false, emptyList())
        val a = assessment ?: ElevationGate.assess(stream)
        val noise = a.reasons.filter { it in ElevationGate.NOISE_REASONS }
        if (noise.isEmpty()) return Verified(summary, false, emptyList())
        val filtered = ElevationGate.noiseFilteredAscent(time, alt) ?: return Verified(summary, false, noise)
        val gain = minOf(summary, filtered)
        return Verified(gain, gain < summary - 1e-9, noise)
    }
}

/** Applies the manual-ignore and trail flags: reasons are appended in that order and the run is never eligible for GAP. */
private fun ElevationAssessment.withFlags(ignored: Boolean, trail: Boolean): ElevationAssessment {
    if (!ignored && !trail) return this
    val extra = buildList {
        if (ignored) add(ElevationGate.MANUAL_IGNORE)
        if (trail) add(ElevationGate.TRAIL)
    }
    return copy(eligibleForGap = false, reasons = (reasons + extra).distinct())
}
