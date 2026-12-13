package com.running.analysis

/** One adjustable period on the performance page: URL key, input label, unit and allowed range. */
data class WindowSpec(val key: String, val label: String, val unit: String, val min: Int, val max: Int, val default: Int)

/**
 * Every period the performance overview uses, adjustable per section through URL parameters.
 * Defaults are the values the page always used; values outside the range are clamped.
 */
data class PerformanceWindows(
    /** Conditietrend: last N days against the N days before (also the critical speed comparison). */
    val trendDays: Int = 90,
    val efShortDays: Int = 28,
    val efLongDays: Int = 90,
    val zoneWeeks: Int = 26,
    val driftDays: Int = 90,
    /** Critical speed: fastest efforts of the last N days. */
    val csDays: Int = 90,
    val intensityMonths: Int = 18,
    val mixWeeks: Int = 52,
    val consistencyShortWeeks: Int = 12,
    val consistencyLongWeeks: Int = 52,
    val durabilityDays: Int = 90,
    val longRunDays: Int = 90,
    val hrrDays: Int = 90,
    /** Power: last N days against the N days before. */
    val powerDays: Int = 90,
    /** Rustig en intervallen per maand: which months the chart shows. */
    val evolutionDays: Int = 365,
) {
    fun value(key: String): Int = when (key) {
        "trend" -> trendDays
        "short" -> efShortDays
        "long" -> efLongDays
        "zoneWeeks" -> zoneWeeks
        "drift" -> driftDays
        "cs" -> csDays
        "months" -> intensityMonths
        "mixWeeks" -> mixWeeks
        "consShort" -> consistencyShortWeeks
        "consLong" -> consistencyLongWeeks
        "dur" -> durabilityDays
        "lr" -> longRunDays
        "hrr" -> hrrDays
        "power" -> powerDays
        "evo" -> evolutionDays
        else -> throw IllegalArgumentException("unknown window $key")
    }

    /** Current value per key, for the input fields. */
    val values: Map<String, Int> get() = SPECS.associate { it.key to value(it.key) }

    /** Only the values that differ from the default, so links and forms keep the user's other choices. */
    val changed: Map<String, Int> get() = SPECS.filter { value(it.key) != it.default }.associate { it.key to value(it.key) }

    /** The same, against the windows of the chosen viewing period: what the user adjusted by hand. */
    fun changedAgainst(base: PerformanceWindows): Map<String, Int> =
        SPECS.filter { value(it.key) != base.value(it.key) }.associate { it.key to value(it.key) }

    companion object {
        val DEFAULT = PerformanceWindows()

        val SPECS: List<WindowSpec> = listOf(
            WindowSpec("trend", "Vergelijk de laatste", "dagen", 28, 365, 90),
            WindowSpec("short", "Korte periode", "dagen", 7, 365, 28),
            WindowSpec("long", "Lange periode", "dagen", 7, 365, 90),
            WindowSpec("zoneWeeks", "Toon de laatste", "weken", 4, 156, 26),
            WindowSpec("drift", "Runs van de laatste", "dagen", 14, 730, 90),
            WindowSpec("cs", "Snelste stukken van de laatste", "dagen", 28, 365, 90),
            WindowSpec("months", "Toon de laatste", "maanden", 3, 60, 18),
            WindowSpec("mixWeeks", "Soort trainingen: laatste", "weken", 8, 156, 52),
            WindowSpec("consShort", "Korte periode", "weken", 4, 104, 12),
            WindowSpec("consLong", "Lange periode", "weken", 8, 260, 52),
            WindowSpec("dur", "Samenvatting over de laatste", "dagen", 28, 730, 90),
            WindowSpec("lr", "Samenvatting over de laatste", "dagen", 28, 730, 90),
            WindowSpec("hrr", "Metingen van de laatste", "dagen", 14, 730, 90),
            WindowSpec("power", "Vergelijk de laatste", "dagen", 28, 365, 90),
            WindowSpec("evo", "Rustig en intervallen: laatste", "dagen", 7, 1095, 365),
        )
        val SPEC_BY_KEY: Map<String, WindowSpec> = SPECS.associateBy { it.key }

        /** Reads the windows from request parameters; missing or invalid values fall back to the default. */
        fun from(params: Map<String, String?>): PerformanceWindows = from(params, DEFAULT)

        /**
         * Reads the windows, with [base] as the fallback instead of the defaults (improvement plan 3.3): the one period
         * you are looking at above the page sets every calculation window, and a section that was adjusted by hand
         * keeps its own value.
         */
        fun from(params: Map<String, String?>, base: PerformanceWindows): PerformanceWindows {
            fun v(key: String): Int {
                val spec = SPEC_BY_KEY.getValue(key)
                return params[key]?.trim()?.toIntOrNull()?.coerceIn(spec.min, spec.max) ?: base.value(key)
            }
            val (efS, efL) = v("short").let { s -> v("long").let { l -> minOf(s, l) to maxOf(s, l) } }
            val (cS, cL) = v("consShort").let { s -> v("consLong").let { l -> minOf(s, l) to maxOf(s, l) } }
            return PerformanceWindows(
                trendDays = v("trend"), efShortDays = efS, efLongDays = efL, zoneWeeks = v("zoneWeeks"), driftDays = v("drift"),
                csDays = v("cs"), intensityMonths = v("months"), mixWeeks = v("mixWeeks"),
                consistencyShortWeeks = cS, consistencyLongWeeks = cL, durabilityDays = v("dur"), longRunDays = v("lr"),
                hrrDays = v("hrr"), powerDays = v("power"), evolutionDays = v("evo"),
            )
        }

        /**
         * Every window from one viewing period (improvement plan 3.3). The period is a number of days; each window
         * takes it and stays inside its own allowed range, so a week never asks for a year of history and "alles"
         * never asks for more than a window can use.
         */
        fun forPeriod(days: Int): PerformanceWindows {
            val safe = maxOf(1, days)
            fun key(k: String): Int = safe.coerceIn(SPEC_BY_KEY.getValue(k).min, SPEC_BY_KEY.getValue(k).max)
            val weeks = maxOf(1, safe / 7)
            val months = maxOf(1, safe / 30)
            fun weeksOf(k: String, value: Int): Int = value.coerceIn(SPEC_BY_KEY.getValue(k).min, SPEC_BY_KEY.getValue(k).max)
            return PerformanceWindows(
                trendDays = key("trend"),
                efShortDays = key("short").coerceAtMost(28).coerceAtLeast(SPEC_BY_KEY.getValue("short").min),
                efLongDays = key("long"),
                zoneWeeks = weeksOf("zoneWeeks", weeks),
                driftDays = key("drift"),
                csDays = key("cs"),
                intensityMonths = monthsOf("months", months),
                mixWeeks = weeksOf("mixWeeks", weeks),
                consistencyShortWeeks = weeksOf("consShort", weeks.coerceAtMost(12)),
                consistencyLongWeeks = weeksOf("consLong", weeks),
                durabilityDays = key("dur"),
                longRunDays = key("lr"),
                hrrDays = key("hrr"),
                powerDays = key("power"),
                evolutionDays = key("evo"),
            )
        }

        private fun monthsOf(k: String, value: Int): Int = value.coerceIn(SPEC_BY_KEY.getValue(k).min, SPEC_BY_KEY.getValue(k).max)
    }
}
