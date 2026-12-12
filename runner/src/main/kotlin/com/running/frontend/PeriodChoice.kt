package com.running.frontend

import com.running.analysis.PerfDates
import com.running.strava.analysis.DateRange
import java.time.LocalDate

/**
 * The one period choice above the dashboard and the charts (improvement plan 3.1): the same options and the same
 * range calculation everywhere. The value is what the `fragments :: rangeFilter` select posts.
 *
 * It replaces the old pair of filters with different options (`periodFilter` with "Laatste maand" and `chartRange`
 * with "Laatste 3 maanden"). The old values are still understood so that saved links keep working.
 */
object PeriodChoice {
    const val DEFAULT = "4w"

    /** The options in the order of the select. `custom` shows the two date inputs. */
    val OPTIONS: List<Pair<String, String>> = listOf(
        "4w" to "4 weken",
        "3m" to "3 maanden",
        "6m" to "6 maanden",
        "1y" to "1 jaar",
        "all" to "Alles",
        "custom" to "Eigen periode",
    )

    private val VALUES = OPTIONS.map { it.first }.toSet()

    /** A known value, or [DEFAULT]. Old values (`last-month`, `3m`, ...) are mapped onto the closest option. */
    fun normalize(value: String?): String {
        val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return DEFAULT
        if (v in VALUES) return if (v == "custom") "custom" else v
        return when (v) {
            "week", "last-week", "1w" -> "4w"
            "month", "last-month", "3m", "90d" -> "3m"
            "6m", "180d" -> "6m"
            "year", "last-year", "ytd", "1y", "365d" -> "1y"
            "2y", "3y", "last-2-years", "last-3-years" -> "all"
            else -> DEFAULT
        }
    }

    fun label(value: String): String = OPTIONS.firstOrNull { it.first == normalize(value) }?.second ?: "4 weken"

    /** The chosen period as an inclusive range of activity-local dates. Custom without dates means everything. */
    fun range(value: String, from: String? = null, till: String? = null, today: LocalDate = LocalDate.now()): DateRange =
        when (normalize(value)) {
            "4w" -> DateRange(today.minusWeeks(4), today)
            "3m" -> DateRange(today.minusMonths(3), today)
            "6m" -> DateRange(today.minusMonths(6), today)
            "1y" -> DateRange(today.minusYears(1), today)
            "custom" -> DateRange(parseDate(from), parseDate(till))
            else -> DateRange.ALL
        }

    /** "4 weken" for the tile links and the totals line; the custom range is written as the dates themselves. */
    fun describe(value: String, from: String? = null, till: String? = null): String {
        if (normalize(value) != "custom") return label(value)
        val f = parseDate(from)
        val t = parseDate(till)
        return when {
            f != null && t != null -> PerfDates.range(f, t)
            f != null -> "vanaf ${PerfDates.day(f)}"
            t != null -> "tot ${PerfDates.day(t)}"
            else -> "eigen periode"
        }
    }

    /** True when the chosen period has an explicit end, so the sparkline can stop at a date. */
    fun isOpenEnded(value: String, till: String?): Boolean = normalize(value) == "all" || (normalize(value) == "custom" && parseDate(till) == null)

    fun query(value: String, from: String? = null, till: String? = null): String {
        val v = normalize(value)
        val b = StringBuilder("?period=").append(v)
        if (v == "custom") {
            parseDate(from)?.let { b.append("&from=").append(it) }
            parseDate(till)?.let { b.append("&till=").append(it) }
        }
        return b.toString()
    }

    private fun parseDate(v: String?): LocalDate? =
        v?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
