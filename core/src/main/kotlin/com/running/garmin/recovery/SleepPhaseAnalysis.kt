package com.running.garmin.recovery

/**
 * Local, transparent analysis of one night's sleep phases (owner request 2026-12-26).
 *
 * It combines the night's sleep duration and Garmin's estimated stage shares with the user's own 28-day median
 * (the same [MetricAnalysis] as the recovery page) and general indicative ranges for adults. Every component gets 0 to
 * 10 points; the total is a weighted average. Missing components are left out and their weight is spread over the
 * components that do exist, never filled in.
 *
 * The ranges and weights are app choices, not a medical or clinically validated score. Sleep stages are Garmin
 * estimates. The analysis never diagnoses and never replaces how the owner feels.
 */
enum class SleepPhaseKind { DURATION, DEEP, LIGHT, REM, AWAKE, REGULARITY }

data class SleepPhaseItem(
    val kind: SleepPhaseKind,
    /** 0 to 10 after the own-norm correction; null when the night has no usable value for this component. */
    val points: Double?,
    /** Minutes for duration and regularity (average of start and end SD), percent of sleep for the stage shares. */
    val value: Double?,
    /** Own 28-day median before this night when enough nights exist, otherwise null. */
    val ownMedian: Double? = null,
    val ownN: Int = 0,
    val ownNeeded: Int = 0,
    /** Points subtracted because this night is clearly on the unfavourable side of the own median. */
    val ownPenalty: Double = 0.0,
    /** True when the night is at least 1.5 robust SD on the unfavourable side of the own median. */
    val belowOwnNorm: Boolean = false,
    val startSdMinutes: Double? = null,
    val endSdMinutes: Double? = null,
)

data class SleepPhaseReport(
    /** Weighted average 0 to 10 of the components with data, rounded to one decimal. */
    val score: Double,
    val items: List<SleepPhaseItem>,
    /** True when deep, light and REM shares are all present and not hidden by unmeasurable time. */
    val phasesAvailable: Boolean,
)

object SleepPhaseAnalysis {
    const val WEIGHT_DURATION = 0.30
    const val WEIGHT_DEEP = 0.20
    const val WEIGHT_REM = 0.20
    const val WEIGHT_LIGHT = 0.10
    const val WEIGHT_AWAKE = 0.10
    const val WEIGHT_REGULARITY = 0.10

    /** Indicative ranges for adults. Sleep stages are Garmin estimates and vary from night to night. */
    const val DEEP_TYPICAL_LOW = 15.0
    const val DEEP_TYPICAL_HIGH = 20.0
    const val REM_TYPICAL_LOW = 20.0
    const val REM_TYPICAL_HIGH = 25.0
    const val LIGHT_TYPICAL_LOW = 45.0
    const val LIGHT_TYPICAL_HIGH = 55.0
    const val AWAKE_TYPICAL_MAX = 5.0
    const val REGULARITY_TYPICAL_MAX_SD_MINUTES = 30.0
    const val ADULT_SLEEP_MIN_MINUTES = 420.0
    const val ADULT_SLEEP_MAX_MINUTES = 540.0

    const val DURATION_MINUTES_PER_POINT = 15.0
    const val LIGHT_PERCENT_PER_POINT = 0.5
    const val AWAKE_PERCENT_PER_POINT = 0.8
    const val REGULARITY_MINUTES_PER_POINT = 0.2

    /** Correction when this night is clearly below (or above) the user's own 28-day median. */
    const val OWN_DEVIATING_PENALTY = 0.5
    const val OWN_STRONG_PENALTY = 1.0

    private data class Own(val median: Double?, val n: Int, val needed: Int)

    fun weight(kind: SleepPhaseKind): Double = when (kind) {
        SleepPhaseKind.DURATION -> WEIGHT_DURATION
        SleepPhaseKind.DEEP -> WEIGHT_DEEP
        SleepPhaseKind.LIGHT -> WEIGHT_LIGHT
        SleepPhaseKind.REM -> WEIGHT_REM
        SleepPhaseKind.AWAKE -> WEIGHT_AWAKE
        SleepPhaseKind.REGULARITY -> WEIGHT_REGULARITY
    }

    private fun clamp(v: Double) = v.coerceIn(0.0, 10.0)

    private fun own(m: MetricAnalysis?): Own {
        val p = m?.primary ?: return Own(null, 0, 0)
        return Own(if (p.status == BaselineStatus.OK) p.median else null, p.n, p.needed)
    }

    /** Penalty when the night sits on the unfavourable side of the own median (lower-is-worse or higher-is-worse). */
    private fun penalty(m: MetricAnalysis?, worseWhenHigher: Boolean): Pair<Double, Boolean> {
        val p = m?.primary ?: return 0.0 to false
        if (p.status != BaselineStatus.OK || p.deviation == null) return 0.0 to false
        val worse = if (worseWhenHigher) p.deviation else -p.deviation
        return when {
            worse >= Baseline.STRONG_AT -> OWN_STRONG_PENALTY to true
            worse >= Baseline.DEVIATING_AT -> OWN_DEVIATING_PENALTY to true
            else -> 0.0 to false
        }
    }

    fun durationPoints(minutes: Double, targetMinutes: Int): Double =
        if (minutes >= targetMinutes) 10.0 else clamp(10.0 - (targetMinutes - minutes) / DURATION_MINUTES_PER_POINT)

    fun lowerBoundPoints(value: Double, low: Double): Double =
        if (value >= low) 10.0 else clamp(10.0 - (low - value))

    fun lightPoints(value: Double): Double = when {
        value < LIGHT_TYPICAL_LOW -> clamp(10.0 - (LIGHT_TYPICAL_LOW - value) * LIGHT_PERCENT_PER_POINT)
        value > LIGHT_TYPICAL_HIGH -> clamp(10.0 - (value - LIGHT_TYPICAL_HIGH) * LIGHT_PERCENT_PER_POINT)
        else -> 10.0
    }

    fun awakePoints(value: Double): Double =
        if (value <= AWAKE_TYPICAL_MAX) 10.0 else clamp(10.0 - (value - AWAKE_TYPICAL_MAX) * AWAKE_PERCENT_PER_POINT)

    fun regularityPoints(avgSdMinutes: Double): Double =
        if (avgSdMinutes <= REGULARITY_TYPICAL_MAX_SD_MINUTES) 10.0
        else clamp(10.0 - (avgSdMinutes - REGULARITY_TYPICAL_MAX_SD_MINUTES) * REGULARITY_MINUTES_PER_POINT)

    fun analyze(sleep: SleepQuality, targetMinutes: Int): SleepPhaseReport? {
        val n = sleep.night ?: return null
        val target = targetMinutes.coerceAtLeast(1)
        val sharesAllowed = !n.stagesHidden
        val deepValue = if (sharesAllowed) n.deepSharePercent else null
        val lightValue = if (sharesAllowed) n.lightSharePercent else null
        val remValue = if (sharesAllowed) n.remSharePercent else null
        val phasesAvailable = deepValue != null && lightValue != null && remValue != null

        val items = mutableListOf<SleepPhaseItem>()

        // Duration against the owner's goal, plus the own-norm correction.
        run {
            val m = sleep.duration
            val o = own(m)
            val v = n.durationSeconds?.takeIf { it > 0 }?.let { it / 60.0 }
            val (pen, below) = penalty(m, worseWhenHigher = false)
            items += SleepPhaseItem(
                SleepPhaseKind.DURATION, v?.let { clamp(durationPoints(it, target) - pen) }, v,
                o.median, o.n, o.needed, pen, below,
            )
        }
        // Recovery phases: only a low share is penalised; more deep or REM sleep is not a warning.
        run {
            val m = sleep.deepShare
            val o = own(m)
            val (pen, below) = penalty(m, worseWhenHigher = false)
            items += SleepPhaseItem(
                SleepPhaseKind.DEEP, deepValue?.let { clamp(lowerBoundPoints(it, DEEP_TYPICAL_LOW) - pen) }, deepValue,
                o.median, o.n, o.needed, pen, below,
            )
        }
        // Light sleep has a broad typical range; both sides lose half a point per percentage point outside it.
        run {
            val m = sleep.lightShare
            val o = own(m)
            val (pen, below) = penalty(m, worseWhenHigher = true)
            items += SleepPhaseItem(
                SleepPhaseKind.LIGHT, lightValue?.let { clamp(lightPoints(it) - pen) }, lightValue,
                o.median, o.n, o.needed, pen, below,
            )
        }
        run {
            val m = sleep.remShare
            val o = own(m)
            val (pen, below) = penalty(m, worseWhenHigher = false)
            items += SleepPhaseItem(
                SleepPhaseKind.REM, remValue?.let { clamp(lowerBoundPoints(it, REM_TYPICAL_LOW) - pen) }, remValue,
                o.median, o.n, o.needed, pen, below,
            )
        }
        // Awake in bed is available even when stages are hidden; it is a share of time in bed by itself.
        run {
            val m = sleep.awakeShare
            val o = own(m)
            val v = n.awakeSharePercent
            val (pen, below) = penalty(m, worseWhenHigher = true)
            items += SleepPhaseItem(
                SleepPhaseKind.AWAKE, v?.let { clamp(awakePoints(it) - pen) }, v,
                o.median, o.n, o.needed, pen, below,
            )
        }
        // Regularity: average of the bedtime and wake-time spread over the regularity window.
        run {
            val reg = sleep.regularity
            val ok = reg.status == BaselineStatus.OK && reg.startSdMinutes != null && reg.endSdMinutes != null
            val avg = if (ok) (reg.startSdMinutes!! + reg.endSdMinutes!!) / 2.0 else null
            items += SleepPhaseItem(
                SleepPhaseKind.REGULARITY, avg?.let { regularityPoints(it) }, avg,
                ownN = reg.nights, ownNeeded = reg.needed,
                startSdMinutes = if (ok) reg.startSdMinutes else null,
                endSdMinutes = if (ok) reg.endSdMinutes else null,
            )
        }

        val available = items.filter { it.points != null }
        if (available.isEmpty() || available.none { it.kind == SleepPhaseKind.DURATION || it.kind == SleepPhaseKind.DEEP || it.kind == SleepPhaseKind.REM }) {
            return null
        }
        val totalWeight = available.sumOf { weight(it.kind) }
        val raw = available.sumOf { weight(it.kind) * it.points!! } / totalWeight
        return SleepPhaseReport(Math.round(raw * 10.0) / 10.0, items, phasesAvailable)
    }
}
