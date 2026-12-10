package com.running.load

import com.running.strava.analysis.EfficiencyFactor
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A morning value over a block: the median and on how many mornings it was known. */
data class BlockMetric(val median: Double?, val days: Int)

/** One full 7-day stretch of a block (counted from the first day of the block, not from Monday). Load is null when a day is unknown. */
data class BlockWeek(
    val number: Int,
    val start: LocalDate,
    val km: Double,
    val trimp: Double?,
    val hrv: Double?,
    val restingHr: Double?,
    val sleepMinutes: Double?,
    val bodyBattery: Double?,
)

/** One training type inside a block: how often it was run and how many kilometres it covered. */
data class BlockMix(val cls: SessionClass, val runs: Int, val km: Double)

/**
 * The efficiency of one whole week of a block, pooled over the easy runs or the interval reps of that week. Null means
 * there was nothing to pool that week; the chart then leaves a gap instead of drawing a zero.
 */
data class BlockPerfWeek(
    val number: Int,
    val easyEf: Double?,
    /** Easy pace in seconds per kilometre (lower is faster). */
    val easyPaceSeconds: Double?,
    val easyHr: Double?,
    val intervalEf: Double?,
)

/** Everything one training block shows. Nothing here is a score: the page puts two blocks next to each other. */
data class BlockStats(
    val from: LocalDate,
    val till: LocalDate,
    val days: Int,
    val runs: Int,
    val km: Double,
    val hours: Double,
    val kmPerWeek: Double,
    /** Internal load per week over the block; null when under 70 % of the days are known. */
    val loadPerWeek: Double?,
    val knownLoadDays: Int,
    val longestRunKm: Double?,
    val longRuns: Int,
    val hardSessions: Int,
    val restDays: Int,
    val hrv: BlockMetric,
    val restingHr: BlockMetric,
    val sleepMinutes: BlockMetric,
    val bodyBattery: BlockMetric,
    /** Runs per training type, in the fixed order of [SessionClass]; empty types are left out. */
    val mix: List<BlockMix>,
    val weeks: List<BlockWeek>,
)

/**
 * Side-by-side blocks (#74, #75): the same numbers for two date ranges. Pure, no Spring. Today is never part of the load because
 * a day that is not over is not a complete day (the caller removes it from [daily]).
 */
object BlockCompare {
    /** Fewer than this many days is not a block. */
    const val MIN_DAYS = 14
    const val MAX_DAYS = 366

    fun analyze(
        from: LocalDate,
        till: LocalDate,
        sessions: List<LoadSession>,
        daily: Map<LocalDate, Double>,
        series: RecoverySeries,
        hardIds: Set<Long>,
        minKnownShare: Double = 0.70,
    ): BlockStats {
        val days = (ChronoUnit.DAYS.between(from, till) + 1).toInt()
        fun inside(d: LocalDate) = !d.isBefore(from) && !d.isAfter(till)
        val runs = sessions.filter { it.isRun && inside(it.date) }
        val runDays = runs.map { it.date }.toSet()

        fun metric(m: Map<LocalDate, Double>): BlockMetric {
            val v = m.filterKeys { inside(it) }.values.toList()
            return BlockMetric(LoadStats.median(v), v.size)
        }

        fun weekMedian(m: Map<LocalDate, Double>, start: LocalDate): Double? =
            LoadStats.median((0 until 7).mapNotNull { m[start.plusDays(it.toLong())] })

        val weeks = (0 until days / 7).map { i ->
            val start = from.plusDays(i * 7L)
            val end = start.plusDays(6)
            val inWeek = runs.filter { !it.date.isBefore(start) && !it.date.isAfter(end) }
            BlockWeek(
                number = i + 1,
                start = start,
                km = inWeek.sumOf { it.distanceMeters } / 1000.0,
                trimp = Rolling.completeWindow(daily, end, 7).sum,
                hrv = weekMedian(series.hrv, start),
                restingHr = weekMedian(series.restingHr, start),
                sleepMinutes = weekMedian(series.sleepMinutes, start),
                bodyBattery = weekMedian(series.bodyBatteryWake, start),
            )
        }

        val load = Rolling.window(daily, till, days, minKnownShare)
        val km = runs.sumOf { it.distanceMeters } / 1000.0
        val mix = SessionClass.entries.mapNotNull { cls ->
            val of = runs.filter { it.cls == cls }
            if (of.isEmpty()) null else BlockMix(cls, of.size, of.sumOf { it.distanceMeters } / 1000.0)
        }
        return BlockStats(
            from = from,
            till = till,
            days = days,
            runs = runs.size,
            km = km,
            hours = runs.sumOf { it.movingSeconds.toLong() } / 3600.0,
            kmPerWeek = km / days * 7,
            loadPerWeek = load.perWeek,
            knownLoadDays = load.knownDays,
            longestRunKm = runs.maxOfOrNull { it.distanceMeters }?.div(1000.0),
            longRuns = runs.count { it.cls == SessionClass.LONG },
            hardSessions = runs.count { it.id in hardIds },
            restDays = days - runDays.size,
            hrv = metric(series.hrv),
            restingHr = metric(series.restingHr),
            sleepMinutes = metric(series.sleepMinutes),
            bodyBattery = metric(series.bodyBatteryWake),
            mix = mix,
            weeks = weeks,
        )
    }

    /**
     * The same weeks as [BlockStats.weeks], but with the efficiency of the easy runs and of the interval reps that fall
     * in each week. Pooled exactly like the whole block (distance over heartbeats), so the weeks together give the
     * block's own number. Only whole weeks count, the same rule as the volume chart.
     */
    fun perfWeeks(
        from: LocalDate,
        till: LocalDate,
        easy: List<EfficiencyFactor.DatedSample>,
        interval: List<EfficiencyFactor.DatedSample>,
    ): List<BlockPerfWeek> {
        val days = (ChronoUnit.DAYS.between(from, till) + 1).toInt()
        fun inWeek(samples: List<EfficiencyFactor.DatedSample>, start: LocalDate, end: LocalDate) =
            samples.filter { !it.date.isBefore(start) && !it.date.isAfter(end) }.map { it.sample }
        return (0 until days / 7).map { i ->
            val start = from.plusDays(i * 7L)
            val end = start.plusDays(6)
            val easySamples = inWeek(easy, start, end)
            val speed = EfficiencyFactor.avgSpeed(easySamples)
            BlockPerfWeek(
                number = i + 1,
                easyEf = EfficiencyFactor.pooled(easySamples),
                easyPaceSeconds = speed?.takeIf { it > 0 }?.let { 1000.0 / it },
                easyHr = EfficiencyFactor.avgHr(easySamples),
                intervalEf = EfficiencyFactor.pooled(inWeek(interval, start, end)),
            )
        }
    }
}
