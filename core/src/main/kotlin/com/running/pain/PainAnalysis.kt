package com.running.pain

import com.running.load.DailyDeviation
import com.running.load.DailyLoad
import com.running.load.DayLoad
import com.running.load.LoadStats
import com.running.load.RecoverySeries
import com.running.load.Rolling
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** All entries of one calendar day. Several spots on one day stay separate rows but share the day. */
data class PainDay(
    val date: LocalDate,
    val entries: List<PainEntry>,
) {
    val worst: PainEntry get() = entries.maxByOrNull { it.severity }!!
    val maxSeverity: Int get() = worst.severity
    val spots: List<PainSpot> get() = entries.map { it.spot }.distinct()
}

/**
 * A plain count of what was logged. No score, no trend test: with a handful of entries a direction is a description of
 * those entries ("the last one is higher than the one before"), never an expectation.
 */
data class PainSummary(
    val entries: Int,
    val days: Int,
    val first: LocalDate?,
    val last: LocalDate?,
    val maxSeverity: Int?,
    val lastEntry: PainEntry?,
    val previousSameSpot: PainEntry?,
    /** Last severity minus the severity of the previous entry for the same spot, when both exist. */
    val change: Int?,
    /** Spots by number of entries, most logged first. */
    val spots: List<Pair<PainSpot, Int>>,
    val daysSinceLast: Long?,
    /** Entries that themselves give a reason for a professional look (see [PainEntry.worthChecking]). */
    val toCheck: List<PainEntry>,
)

object PainAnalysis {
    fun days(entries: List<PainEntry>): List<PainDay> =
        entries.sortedBy { it.date }
            .groupBy { it.date }
            .toSortedMap()
            .map { (date, day) -> PainDay(date, day.sortedBy { it.severity }) }

    fun summary(entries: List<PainEntry>, today: LocalDate): PainSummary {
        val sorted = entries.sortedBy { it.date }
        val last = sorted.lastOrNull()
        val previous = last?.let { l -> sorted.dropLast(1).lastOrNull { it.spot == l.spot } }
        return PainSummary(
            entries = sorted.size,
            days = sorted.map { it.date }.distinct().size,
            first = sorted.firstOrNull()?.date,
            last = last?.date,
            maxSeverity = sorted.maxOfOrNull { it.severity },
            lastEntry = last,
            previousSameSpot = previous,
            change = if (last != null && previous != null) last.severity - previous.severity else null,
            spots = sorted.groupingBy { it.spot }.eachCount().toList()
                .sortedWith(compareByDescending<Pair<PainSpot, Int>> { it.second }.thenBy { it.first.label }),
            daysSinceLast = last?.let { ChronoUnit.DAYS.between(it.date, today) },
            toCheck = sorted.filter { it.worthChecking },
        )
    }

    /** Entries between [from] and [to] inclusive, newest first. Dates are the calendar dates the owner typed. */
    fun between(entries: List<PainEntry>, from: LocalDate, to: LocalDate): List<PainEntry> =
        entries.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedByDescending { it.date }

    fun recent(entries: List<PainEntry>, today: LocalDate, days: Int): List<PainEntry> =
        entries.filter { !it.date.isBefore(today.minusDays(days - 1L)) && !it.date.isAfter(today) }
}

/** Recovery mornings in the 7 days before a log. A morning counts only when at least 3 values were measured. */
data class RecoveryWeek(val available: Int, val deviating: Int, val strong: Boolean)

/**
 * Training and impact in the 7 days before a log, against the owner's own usual week. Every number can be null:
 * unknown is not zero. `differencePct` is a plain comparison, never a risk zone.
 */
data class PainWeek(
    val from: LocalDate,
    val to: LocalDate,
    val load: Double?,
    val usualLoad: Double?,
    val differencePct: Double?,
    val knownDays: Int,
    val km: Double?,
    val seconds: Int?,
    val hardMinutes: Double?,
    val recovery: RecoveryWeek?,
) {
    val hasLoad: Boolean get() = load != null && usualLoad != null
    val isAboveUsual: Boolean get() = differencePct != null && differencePct >= SPIKE_PCT

    companion object {
        /** Above this percentage the app says "more than your usual week"; it is a description, not a boundary. */
        const val SPIKE_PCT = 20.0

        /** Below this many complete weeks before the log there is no "usual week" to compare with. */
        const val MIN_USUAL_WEEKS = 4
    }
}

object PainLoad {
    /**
     * The 7 days before [date] compared with the median of the 7-day windows before that (up to [lookbackWeeks]).
     * Only complete windows are used, so a week with a missing heart-rate day is unknown instead of low.
     */
    fun weekBefore(
        days: List<DayLoad>,
        date: LocalDate,
        lookbackWeeks: Int = 8,
        recoveryNormDays: Int = 28,
        series: RecoverySeries? = null,
    ): PainWeek {
        val to = date.minusDays(1)
        val from = to.minusDays(6)
        val daily = DailyLoad.trimpMap(days)
        val window = Rolling.completeWindow(daily, to, 7)
        val usualWindows = (1..lookbackWeeks).mapNotNull { k ->
            Rolling.completeWindow(daily, to.minusDays(7L * k), 7).sum
        }
        val usual = if (usualWindows.size >= PainWeek.MIN_USUAL_WEEKS) LoadStats.median(usualWindows) else null
        val difference = if (window.sum != null && usual != null && usual > 0) (window.sum / usual - 1) * 100 else null
        val covered = days.isNotEmpty() && !from.isBefore(days.first().date) && !to.isAfter(days.last().date)
        val inRange = if (covered) days.filter { !it.date.isBefore(from) && !it.date.isAfter(to) } else emptyList()
        return PainWeek(
            from = from,
            to = to,
            load = window.sum,
            usualLoad = usual,
            differencePct = difference,
            knownDays = window.knownDays,
            km = if (covered) inRange.sumOf { it.runKm } else null,
            seconds = if (covered) inRange.sumOf { it.runSeconds } else null,
            hardMinutes = if (covered) inRange.sumOf { it.hardSeconds } / 60.0 else null,
            recovery = series?.let { recoveryBefore(it, date, recoveryNormDays) },
        )
    }

    /** Mornings in the 7 days before [date] with at least 3 measured values, and how many of those deviated. */
    fun recoveryBefore(series: RecoverySeries, date: LocalDate, normDays: Int): RecoveryWeek? {
        var available = 0
        var deviating = 0
        var strong = false
        for (back in 1L..7L) {
            val day = DailyDeviation.forDay(series, date.minusDays(back), normDays)
            if (!day.available) continue
            available++
            if (day.deviating >= 1) deviating++
            if (day.strong) strong = true
        }
        return if (available == 0) null else RecoveryWeek(available, deviating, strong)
    }
}
