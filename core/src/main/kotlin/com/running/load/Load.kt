package com.running.load

import com.running.strava.analysis.WeeklyVolume
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.SessionType
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.exp
import kotlin.math.round

object LoadAlgorithm {
    const val VERSION = "load-v3"
}

/** All thresholds are PROPOSALS (design section 2.5), UNVERIFIED, and configurable via `garmin.load.*`. */
data class LoadConfig(
    /** Banister coefficient, 1.92 for men (DECISION P4-2). */
    val trimpB: Double = 1.92,
    val minHrCoverage: Double = 0.80,
    val includeOtherSports: Boolean = true,
    val hardPercentile: Double = 0.90,
    val hardLookbackDays: Int = 180,
    /**
     * A session whose load is high only because it lasted long (a calm long run) is not a hard training. When zone
     * data exists, at least this share of the measured time must be at high intensity before the load rule may call
     * a session hard. 0.20 keeps a long run with a real hard block hard and drops a calm one.
     */
    val minHardShare: Double = 0.20,
    val minKnownShare: Double = 0.70,
    val minWeeksBefore: Int = 4,
    val minIsolated: Int = 8,
    /** Mornings with both HRV and resting HR needed before an equivalence test may say "back within norm". */
    val minRecoveryEquivalence: Int = 15,
    val minRestDays: Int = 15,
    val minDeloadSummary: Int = 3,
    val minForecastHistory: Int = 120,
    val minFatigueRuns: Int = 30,
    val minFatigueGroup: Int = 8,
    val minBlocks: Int = 12,
    val minWeeksFrequency: Int = 6,
    val minLongRunsGroup: Int = 5,
    val minDetrainingSummary: Int = 3,
    val minAdaptationWeeks: Int = 52,
    val modelMinDays: Int = 180,
    val modelMinPoints: Int = 30,
    val modelRunInDays: Int = 126,
    val modelGain: Double = 0.10,
    val modelMinStable: Double = 0.80,
    val resamples: Int = 2000,
    val seed: Long = 42,
) {
    companion object {
        val DEFAULT = LoadConfig()
    }
}

/** Every adjustable period (design section 4.3). Minimum counts scale through the 70 % rule. */
data class LoadWindows(
    val acuteDays: Int = 7,
    val chronicDays: Int = 28,
    val chartDays: Int = 180,
    val bandWeeks: Int = 26,
    val followUpMornings: Int = 3,
    val isolationDays: Int = 2,
    val recoveryHorizon: Int = 5,
    val deloadPct: Int = 70,
    val detrainingDays: Int = 14,
    val efSignalDays: Int = 14,
    val normDays: Int = 28,
    /** Period of the four load components (cardiovascular, mechanical, intensity, duration). */
    val componentsDays: Int = 28,
) {
    companion object {
        val DEFAULT = LoadWindows()
    }
}

/** How a session's internal load was obtained. */
enum class TrimpSource(val text: String) {
    STREAM("uit de hartslagstroom"),
    AVERAGE("geschat uit gemiddelde hartslag"),
    NONE("zonder hartslag"),
}

/** Reference heart rates for TRIMP, one fixed pair for the whole history (P4-3). */
data class HrReference(val maxHr: Int, val restHr: Int, val source: String) {
    init { require(maxHr > restHr) { "maxHr must be above restHr" } }

    fun intensity(hr: Double): Double = ((hr - restHr) / (maxHr - restHr)).coerceIn(0.0, 1.0)
}

/** Banister's training impulse (#33). Pure. */
object Trimp {
    const val MAX_GAP_SECONDS = 30
    const val MIN_HR = 40
    const val MAX_HR = 230

    data class Result(
        val trimp: Double?,
        val source: TrimpSource,
        val coverage: Double,
        /** Minutes per relative intensity (rounded to [INTENSITY_BIN]); enough to recompute the TRIMP for another b. */
        val minutesByIntensity: Map<Double, Double>? = null,
    )

    /** TRIMP per minute at relative intensity [x]: `x * 0.64 * e^(b x)`. */
    fun perMinute(x: Double, b: Double): Double = x * 0.64 * exp(b * x)

    /** A measured stream: the TRIMP at one coefficient, the coverage and the intensity distribution. */
    data class Binned(val trimp: Double, val coverage: Double, val minutesByIntensity: Map<Double, Double>)

    /** Minutes per relative intensity, binned so one stream can be recomputed for every candidate coefficient. */
    const val INTENSITY_BIN = 0.01

    /**
     * Sum over valid samples. A sample covers the interval before its time stamp. Gaps over 30 s are not interpolated,
     * heart rates outside 40 to 230 are dropped. Standing still counts (heart rate during a stop is still load).
     */
    fun fromStream(stream: ActivityStream?, movingSeconds: Double, ref: HrReference, b: Double): Pair<Double, Double>? =
        binned(stream, movingSeconds, ref, b)?.let { it.trimp to it.coverage }

    /** TRIMP of a set of minutes at relative intensity, for any coefficient: the same shape as [perMinute]. */
    fun fromMinutes(minutesByIntensity: Map<Double, Double>, b: Double): Double =
        minutesByIntensity.entries.sumOf { (x, minutes) -> minutes * perMinute(x, b) }

    /** [fromStream], with the intensity distribution of the measured part so another b can be tried without the stream. */
    fun binned(stream: ActivityStream?, movingSeconds: Double, ref: HrReference, b: Double): Binned? {
        val time = stream?.time ?: return null
        val hr = stream.heartrate ?: return null
        val n = minOf(time.size, hr.size)
        if (n < 2) return null
        var sum = 0.0
        var valid = 0.0
        val minutes = HashMap<Double, Double>()
        for (k in 1 until n) {
            val dt = (time[k] - time[k - 1]).toDouble()
            if (dt <= 0 || dt > MAX_GAP_SECONDS) continue
            if (hr[k] < MIN_HR || hr[k] > MAX_HR) continue
            val x = ref.intensity(hr[k].toDouble())
            sum += dt / 60.0 * perMinute(x, b)
            valid += dt
            val bin = round(x / INTENSITY_BIN) * INTENSITY_BIN
            minutes[bin] = (minutes[bin] ?: 0.0) + dt / 60.0
        }
        val coverage = if (movingSeconds > 0) minOf(1.0, valid / movingSeconds) else 0.0
        return Binned(sum, coverage, minutes)
    }

    fun fromAverage(avgHr: Double?, movingSeconds: Int, ref: HrReference, b: Double): Double? {
        if (avgHr == null || avgHr <= 0 || movingSeconds <= 0) return null
        return movingSeconds / 60.0 * perMinute(ref.intensity(avgHr), b)
    }

    fun compute(stream: ActivityStream?, avgHr: Double?, movingSeconds: Int, ref: HrReference, cfg: LoadConfig = LoadConfig.DEFAULT): Result {
        val s = binned(stream, movingSeconds.toDouble(), ref, cfg.trimpB)
        if (s != null && s.coverage >= cfg.minHrCoverage) {
            return Result(s.trimp, TrimpSource.STREAM, s.coverage, s.minutesByIntensity)
        }
        val avg = fromAverage(avgHr, movingSeconds, ref, cfg.trimpB)
        val coverage = s?.coverage ?: 0.0
        return if (avg != null) Result(avg, TrimpSource.AVERAGE, coverage) else Result(null, TrimpSource.NONE, coverage)
    }
}

/** Session classes (design section 2.2). Order of [severity] decides the class of a day with several sessions. */
enum class SessionClass(val label: String, val severity: Int) {
    EASY("Rustig", 1),
    LONG("Lange duurloop", 3),
    TEMPO("Tempo", 4),
    INTERVAL("Interval", 5),
    RACE("Wedstrijd", 6),
    OTHER("Andere sport", 0),
    ;

    val hardByClass: Boolean get() = this == TEMPO || this == INTERVAL || this == RACE
}

/**
 * The one mapping from a recognised session type to the load class. LoadService and TrainingAssessment both use it,
 * so "interval / tempo / race" means the same on every page. [isLong] comes from the long-run rule, which needs the
 * moving time and the recent median and therefore stays with the caller.
 */
fun SessionType.toSessionClass(isLong: Boolean = false): SessionClass = when (this) {
    SessionType.RACE -> SessionClass.RACE
    SessionType.INTERVAL -> SessionClass.INTERVAL
    SessionType.TEMPO -> SessionClass.TEMPO
    SessionType.WALK -> SessionClass.OTHER
    else -> if (isLong) SessionClass.LONG else SessionClass.EASY
}

/**
 * One hard-session rule. Tempo, interval and race are hard by class. Anything else is only hard when the load is
 * above the owner's own 90th percentile **and** enough of the session was really at high intensity: a long calm run
 * can have a high load without being a hard training. Without zone data ([hardShare] null) the load rule stays on
 * its own, because then the app cannot see how the time was spent.
 */
object HardSession {
    fun isHard(
        cls: SessionClass,
        trimp: Double?,
        priorTrimps: List<Double>,
        cfg: LoadConfig = LoadConfig.DEFAULT,
        hardShare: Double? = null,
    ): Boolean {
        if (cls.hardByClass) return true
        val t = trimp ?: return false
        if (priorTrimps.size < HardSessions.MIN_HISTORY) return false
        if (hardShare != null && hardShare < cfg.minHardShare) return false
        val p90 = LoadStats.percentile(priorTrimps, cfg.hardPercentile) ?: return false
        return t > p90
    }
}

/**
 * What happened on one calendar day. This is deliberately separate from the load: a day can be a known rest day
 * (load 0), a training with a known load, an activity that is kept apart, or a day the app knows too little about.
 * An unknown day is never counted as rest.
 */
enum class DayStatus(val label: String, val explanation: String) {
    TRAINING("Training", "training geregistreerd"),
    OTHER_ACTIVITY("Andere activiteit", "andere activiteit geregistreerd"),
    REST("Rust", "bekende rustdag"),
    UNKNOWN("Onbekend", "te weinig gegevens"),
}

/**
 * Evidence for the days the app did not see a training on.
 *
 * [observedDays] is the set of days on which the watch was clearly worn (a Garmin daily row with a real value
 * exists). When it is `null` or empty there is no such source yet, and the app falls back to the old rule: a day
 * without a session after the first known load is a rest day. From the first observed day on, a day without a
 * session and without a row is unknown. Before that first day the old rule stays, so a Garmin sync that only
 * covers recent months does not turn the whole older history into unknown.
 *
 * [otherActivityDays] and [unknownActivityDays] cover activities that are not part of the load sessions: an other
 * sport that is switched off for the load, or an activity that only exists in Garmin. They are never rest.
 */
data class DayEvidence(
    val observedDays: Set<LocalDate>? = null,
    val otherActivityDays: Set<LocalDate> = emptySet(),
    val unknownActivityDays: Set<LocalDate> = emptySet(),
)

/** How many days in a period are known, and how many of those have a known load. */
data class DayCoverage(
    val from: LocalDate,
    val to: LocalDate,
    val days: Int,
    val trainingDays: Int,
    val otherActivityDays: Int,
    val restDays: Int,
    val unknownDays: Int,
    /** Days with a session in the load but without an internal load (for example a run without heart rate). */
    val activityWithoutLoadDays: Int,
) {
    val knownDays: Int get() = trainingDays + otherActivityDays + restDays
    val coveragePct: Double? get() = if (days <= 0) null else knownDays.toDouble() / days * 100
}

/** One activity reduced to what the load analysis needs. No raw samples, so it is cheap to cache. */
data class LoadSession(
    val id: Long,
    val date: LocalDate,
    val name: String,
    val sport: String,
    val isRun: Boolean,
    val cls: SessionClass,
    val movingSeconds: Int,
    val distanceMeters: Double,
    val elevationGain: Double,
    val flatEquivalentMeters: Double?,
    val hardSeconds: Double?,
    val trimp: Double?,
    val trimpSource: TrimpSource,
    val kilojoules: Double?,
    val garminLoad: Double? = null,
    /** Share of the measured time in zone 4-5, when zone data exists. Null means unknown, not zero. */
    val hardShare: Double? = null,
) {
    val minutes: Double get() = movingSeconds / 60.0
}

/** One calendar day. `trimp` is null when unknown (before the first heart rate activity, or a session without heart rate). */
data class DayLoad(
    val date: LocalDate,
    val trimp: Double?,
    val runTrimp: Double,
    val otherTrimp: Double,
    val runKm: Double,
    val runSeconds: Int,
    val runCount: Int,
    val otherCount: Int,
    val withoutHrCount: Int,
    val hardSeconds: Double,
    val cls: SessionClass?,
    val multiple: Boolean,
    val sessions: List<LoadSession>,
    val status: DayStatus = DayStatus.UNKNOWN,
)

object DailyLoad {
    /** Date of the first session with a known internal load, or null. */
    fun firstKnown(sessions: List<LoadSession>): LocalDate? = sessions.filter { it.trimp != null }.minOfOrNull { it.date }

    /**
     * Day series over [from]..[to] (inclusive). A known rest day is a real 0. From the first day with watch evidence
     * on, a day without a session is only a rest day when the watch was worn; before that first day, or when there is
     * no evidence source at all, the old rule applies. Everything else is unknown, never 0.
     */
    fun build(
        sessions: List<LoadSession>,
        firstKnown: LocalDate?,
        from: LocalDate,
        to: LocalDate,
        evidence: DayEvidence = DayEvidence(),
    ): List<DayLoad> {
        val byDay = sessions.groupBy { it.date }
        val observed = evidence.observedDays
        val evidenceFrom = observed?.minOrNull()
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { d ->
            val s = byDay[d].orEmpty()
            val known = s.mapNotNull { it.trimp }
            val status = when {
                s.any { it.isRun } -> DayStatus.TRAINING
                s.isNotEmpty() -> DayStatus.OTHER_ACTIVITY
                d in evidence.unknownActivityDays -> DayStatus.UNKNOWN
                d in evidence.otherActivityDays -> DayStatus.OTHER_ACTIVITY
                observed == null || evidenceFrom == null || d.isBefore(evidenceFrom) || d in observed -> DayStatus.REST
                else -> DayStatus.UNKNOWN
            }
            val trimp = when {
                firstKnown == null || d.isBefore(firstKnown) -> null
                // A known day without a run in the load (rest, or an other sport that is kept out of the load) is a real
                // 0. An unknown day, and a session without heart rate, stay unknown: they are not a zero.
                s.isEmpty() -> if (status == DayStatus.REST || status == DayStatus.OTHER_ACTIVITY) 0.0 else null
                known.isEmpty() -> null
                else -> known.sum()
            }
            val runs = s.filter { it.isRun }
            DayLoad(
                date = d, trimp = trimp,
                runTrimp = runs.sumOf { it.trimp ?: 0.0 },
                otherTrimp = s.filter { !it.isRun }.sumOf { it.trimp ?: 0.0 },
                runKm = runs.sumOf { it.distanceMeters } / 1000.0,
                runSeconds = runs.sumOf { it.movingSeconds },
                runCount = runs.size, otherCount = s.size - runs.size,
                withoutHrCount = s.count { it.trimp == null },
                hardSeconds = s.sumOf { it.hardSeconds ?: 0.0 },
                cls = s.maxByOrNull { it.cls.severity }?.cls,
                multiple = s.size > 1,
                sessions = s,
                status = status,
            )
        }.toList()
    }

    fun trimpMap(days: List<DayLoad>): Map<LocalDate, Double> = days.mapNotNull { d -> d.trimp?.let { d.date to it } }.toMap()

    /** Counts the statuses over [from]..[to]. A date outside [days] is unknown, because the app has no evidence for it. */
    fun coverage(days: List<DayLoad>, from: LocalDate, to: LocalDate): DayCoverage {
        val byDate = days.associateBy { it.date }
        var training = 0
        var other = 0
        var rest = 0
        var unknown = 0
        var withoutLoad = 0
        var d = from
        while (!d.isAfter(to)) {
            val day = byDate[d]
            when (day?.status ?: DayStatus.UNKNOWN) {
                DayStatus.TRAINING -> { training++; if (day?.trimp == null) withoutLoad++ }
                DayStatus.OTHER_ACTIVITY -> { other++; if (day?.trimp == null) withoutLoad++ }
                DayStatus.REST -> rest++
                DayStatus.UNKNOWN -> unknown++
            }
            d = d.plusDays(1)
        }
        val total = (ChronoUnit.DAYS.between(from, to) + 1).toInt()
        return DayCoverage(from, to, total, training, other, rest, unknown, withoutLoad)
    }
}

/** Hard sessions (design section 2.2): class Tempo, Interval or Wedstrijd, or a high load with enough hard time. */
object HardSessions {
    fun ids(sessions: List<LoadSession>, cfg: LoadConfig = LoadConfig.DEFAULT): Set<Long> {
        val sorted = sessions.sortedBy { it.date }
        val out = HashSet<Long>()
        for (s in sorted) {
            val prev = sorted.filter { it.trimp != null && it.date.isBefore(s.date) && !it.date.isBefore(s.date.minusDays(cfg.hardLookbackDays.toLong())) }.map { it.trimp!! }
            if (HardSession.isHard(s.cls, s.trimp, prev, cfg, s.hardShare)) out += s.id
        }
        return out
    }

    const val MIN_HISTORY = 10
}

/** Result of a rolling window ending the day before [end]'s successor: `sum` of the known days. */
data class WindowSum(val days: Int, val knownDays: Int, val sum: Double?, val perWeek: Double?) {
    val ok: Boolean get() = sum != null
}

/** Rolling windows (#35 acute, #36 chronic). Today is never part of a window. */
object Rolling {
    /**
     * Sum of the known daily values of the [days] days ending on [end] (inclusive). Needs at least 70 % known days.
     * The weekly figure is the sum divided by the number of known days, not by [days]: an unknown day is not a zero,
     * so with 24 of 28 days known the average is based on those 24 days.
     */
    fun window(daily: Map<LocalDate, Double>, end: LocalDate, days: Int, minKnownShare: Double = 0.70): WindowSum {
        val values = (0 until days).mapNotNull { daily[end.minusDays(it.toLong())] }
        if (values.size.toDouble() / days < minKnownShare) return WindowSum(days, values.size, null, null)
        val sum = values.sum()
        return WindowSum(days, values.size, sum, if (values.isEmpty()) null else sum / values.size * 7)
    }

    /**
     * Sum of the [days] days ending on [end] that must be complete: when any day is unknown the result is null instead of
     * counting the missing day as 0. Used for a weekly load total, because a week with 5 of 7 known days is not a low
     * week but an unknown one. The normal window sum stays the right tool for a long average (a 28-day chronic load),
     * where one missing day barely moves the average.
     */
    fun completeWindow(daily: Map<LocalDate, Double>, end: LocalDate, days: Int): WindowSum {
        val known = (0 until days).count { daily.containsKey(end.minusDays(it.toLong())) }
        if (known < days) return WindowSum(days, known, null, null)
        val sum = (0 until days).sumOf { daily[end.minusDays(it.toLong())]!! }
        return WindowSum(days, known, sum, sum / days * 7)
    }

    /** Acute against chronic as a plain percentage difference of the weekly amount. Null when either is unavailable or zero. */
    fun differencePct(acute: WindowSum, chronic: WindowSum): Double? {
        val a = acute.perWeek ?: return null
        val c = chronic.perWeek ?: return null
        return if (c <= 0) null else (a / c - 1) * 100
    }

    /**
     * The baseline for an acute window: the [chronicDays] days that end [acuteDays] days earlier, so the two windows
     * never share a day. When the acute window is part of the baseline, a heavy week raises its own reference and the
     * comparison always looks smaller than it is. Same units and same 70 % rule as [window].
     */
    fun baselineBefore(
        daily: Map<LocalDate, Double>,
        end: LocalDate,
        acuteDays: Int,
        chronicDays: Int,
        minKnownShare: Double = 0.70,
    ): WindowSum = window(daily, end.minusDays(acuteDays.toLong()), chronicDays, minKnownShare)
}

/** Exponentially weighted average of daily load with time constant [tau] days (model section, #37). */
object Ewma {
    /**
     * Value at the END of each day from [from] to [to]. A known rest day is 0 and lets the value decay. A day without
     * a value is held at the previous value: an unknown day is not a zero, so it must not make fitness or fatigue drop.
     */
    fun series(daily: Map<LocalDate, Double>, from: LocalDate, to: LocalDate, tau: Double): Map<LocalDate, Double> {
        val alpha = 1 - exp(-1 / tau)
        var v = 0.0
        val out = LinkedHashMap<LocalDate, Double>()
        var d = from
        while (!d.isAfter(to)) {
            val value = daily[d]
            if (value != null) v += (value - v) * alpha
            out[d] = v
            d = d.plusDays(1)
        }
        return out
    }
}

/** Own band: where a value lies against the owner's own history (design 2.3), never a risk zone. */
enum class OwnLevel(val text: String) { LOW("laag voor jou"), NORMAL("gewoon voor jou"), HIGH("hoog voor jou"), UNKNOWN("onbekend") }

object OwnBand {
    data class Result(val level: OwnLevel, val median: Double?, val sd: Double?, val deviation: Double?, val n: Int)

    /** Needs at least [minN] history values. Uses the same median and robust SD as the recovery baselines. */
    fun evaluate(history: List<Double>, value: Double?, minN: Int): Result {
        if (value == null || history.size < minN) return Result(OwnLevel.UNKNOWN, null, null, null, history.size)
        val med = com.running.garmin.recovery.Baseline.median(history)
        val sd = com.running.garmin.recovery.Baseline.robustSd(history, med)
        val z = (value - med) / sd
        val level = when {
            z >= 1.0 -> OwnLevel.HIGH
            z <= -1.0 -> OwnLevel.LOW
            else -> OwnLevel.NORMAL
        }
        return Result(level, med, sd, z, history.size)
    }
}

data class WeekLoad(
    val weekStart: LocalDate,
    val complete: Boolean,
    val trimp: Double?,
    val knownDays: Int,
    val km: Double,
    val seconds: Int,
    val flatKm: Double?,
    val hardMinutes: Double,
    val runs: Int,
    val monotony: Double?,
    val strain: Double?,
    val monotonyNote: String?,
    val other: Double,
    /** Average power x duration of the runs with a power meter (device estimate, no trend); null when no run has one. */
    val kilojoules: Double? = null,
)

/** Weekly roll-ups, monotony (#38) and strain (#39). */
object Weekly {
    fun monotony(daily: List<Double>): Pair<Double?, String?> {
        if (daily.size != 7) return null to "geen volledige week"
        val sd = LoadStats.populationSd(daily)!!
        if (sd < 1e-9) return null to "geen variatie"
        return daily.average() / sd to null
    }

    /** Weeks (Monday to Sunday) from the week of [from] to the week of [to]. A week is complete when it ended before [today]. */
    fun build(days: List<DayLoad>, today: LocalDate): List<WeekLoad> {
        if (days.isEmpty()) return emptyList()
        return days.groupBy { WeeklyVolume.weekStart(it.date) }.toSortedMap().map { (start, list) ->
            val complete = list.size == 7 && !start.plusDays(6).isAfter(today.minusDays(1))
            val known = list.mapNotNull { it.trimp }
            val allKnown = known.size == 7
            val (m, note) = if (complete && allKnown) monotony(known) else null to (if (!complete) "week niet af" else "niet elke dag bekend")
            val trimp = if (known.isEmpty()) null else known.sum()
            val flat = list.flatMap { it.sessions }.filter { it.isRun }
            WeekLoad(
                weekStart = start, complete = complete, trimp = trimp, knownDays = known.size,
                km = list.sumOf { it.runKm }, seconds = list.sumOf { it.runSeconds },
                flatKm = if (flat.isNotEmpty() && flat.all { it.flatEquivalentMeters != null }) flat.sumOf { it.flatEquivalentMeters!! } / 1000.0 else if (flat.isEmpty()) 0.0 else null,
                hardMinutes = list.sumOf { it.hardSeconds } / 60.0, runs = list.sumOf { it.runCount },
                monotony = m, strain = if (m != null && trimp != null) trimp * m else null, monotonyNote = note,
                other = list.sumOf { it.otherTrimp },
                kilojoules = list.flatMap { it.sessions }.filter { it.isRun }.mapNotNull { it.kilojoules }.takeIf { it.isNotEmpty() }?.sum(),
            )
        }
    }
}

/** #41 week-over-week change, ranked against the owner's own changes (the 10 % rule is not used). */
data class ProgressionRow(
    val weekStart: LocalDate,
    val trimp: Double?,
    val changePct: Double?,
    val vsMean4Pct: Double?,
    /** Share of the owner's own earlier changes (last 52 weeks) that were at most this one, 0..1. */
    val rank: Double?,
    val afterBreak: Boolean,
    val enough: Boolean,
)

object Progression {
    fun rows(weeks: List<WeekLoad>, cfg: LoadConfig = LoadConfig.DEFAULT): List<ProgressionRow> {
        val complete = weeks.filter { it.complete && it.trimp != null && it.knownDays == 7 }
        val byStart = complete.associateBy { it.weekStart }
        val changes = ArrayList<Pair<LocalDate, Double>>()
        return complete.map { w ->
            val prev = byStart[w.weekStart.minusWeeks(1)]
            val before = (1..cfg.minWeeksBefore).mapNotNull { byStart[w.weekStart.minusWeeks(it.toLong())]?.trimp }
            val enough = before.size == cfg.minWeeksBefore
            val change = if (prev?.trimp != null && prev.trimp > 0) (w.trimp!! / prev.trimp - 1) * 100 else null
            val vsMean = if (enough && before.average() > 0) (w.trimp!! / before.average() - 1) * 100 else null
            val history = changes.filter { it.first.isAfter(w.weekStart.minusWeeks(53)) }.map { it.second }
            val rank = if (change != null && history.size >= MIN_RANK_HISTORY) LoadStats.percentRank(history, change) else null
            val prevPrevMean = (2..5).mapNotNull { byStart[w.weekStart.minusWeeks(it.toLong())]?.trimp }
            val afterBreak = prev?.trimp != null && prevPrevMean.size >= 3 && prevPrevMean.average() > 0 && prev.trimp < 0.30 * prevPrevMean.average()
            if (change != null) changes += w.weekStart to change
            ProgressionRow(w.weekStart, w.trimp, change, vsMean, rank, afterBreak, enough)
        }
    }

    const val MIN_RANK_HISTORY = 8
}
