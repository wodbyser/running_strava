package com.running.analysis

import com.running.patterns.PatternConfig
import com.running.patterns.PatternDetector
import com.running.patterns.PatternReport
import com.running.patterns.PatternRun
import com.running.strava.analysis.performance.LongRun
import com.running.strava.analysis.performance.Stats
import org.springframework.stereotype.Service

/**
 * Fills the pure pattern detector with the per-run analyses that the performance pages already compute. It adds no
 * thresholds and no verdicts of its own: the six patterns and their comparability live in `core` (`patterns`).
 */
@Service
class PatternService(private val performanceService: PerformanceService) {

    fun report(days: Int = PatternWindows.DEFAULT.days): PatternReport {
        val analyses = performanceService.allAnalyses()
        val today = performanceService.today()
        val recent = analyses.filter { !it.date.isBefore(today.minusDays(90)) && !it.date.isAfter(today) }
        val medianMoving = Stats.median(recent.map { it.movingSeconds.toDouble() })
        val runs = analyses.map { patternRun(it, medianMoving) }
        return PatternDetector.detect(runs, today, PatternConfig(windowDays = days))
    }

    private fun patternRun(r: RunAnalysis, medianMoving: Double?): PatternRun {
        // Only a rep where the heart rate really fell is a recovery measurement; the rest says nothing about recovery.
        val measured = r.intervals?.reps.orEmpty().mapNotNull { it.hrr }.filter { it.hrr60 > 0 }
        val oneProtocol = measured.isNotEmpty() && measured.map { it.protocol }.distinct().size == 1
        return PatternRun(
            activityId = r.id,
            date = r.date,
            name = r.name,
            distanceMeters = r.distanceMeters,
            movingSeconds = r.movingSeconds,
            avgHr = r.avgHr,
            terrain = r.terrain,
            surface = r.surface,
            elevationPerKm = r.elevationPerKm,
            tempC = r.tempC,
            eligible = true,
            // The performance pages show EF as metres per heartbeat; the index stores metres per beat-second.
            ef = r.ef?.let { it.ef * 60.0 },
            efDistanceMeters = r.ef?.distanceMeters,
            efSeconds = r.ef?.seconds,
            efAvgHr = r.ef?.avgHr,
            intervalSignature = r.intervals?.signature,
            hrr60 = if (oneProtocol) Stats.median(measured.map { it.hrr60 }) else null,
            hrrProtocol = if (oneProtocol) measured.first().protocol.name else null,
            longRun = r.thirds != null && LongRun.isLongRun(r.workoutType, r.movingSeconds, medianMoving),
            longRunEfChangePct = r.thirds?.takeIf { !it.terrainDiffers }?.efChangePct,
        )
    }
}

/** One adjustable period on the pattern page: the same window for "recent" and "ervoor". */
data class PatternWindows(val days: Int = 90) {
    val values: Map<String, Int> get() = mapOf("days" to days)
    val changed: Map<String, Int> get() = if (days == DEFAULT.days) emptyMap() else mapOf("days" to days)

    companion object {
        val DEFAULT = PatternWindows()
        val SPEC = WindowSpec("days", "Vergelijk de laatste", "dagen", 28, 365, 90)
        val SPEC_BY_KEY: Map<String, WindowSpec> = mapOf("days" to SPEC)

        fun from(params: Map<String, String?>): PatternWindows =
            PatternWindows(params["days"]?.trim()?.toIntOrNull()?.coerceIn(SPEC.min, SPEC.max) ?: SPEC.default)
    }
}
