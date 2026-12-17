package com.running.patterns

import com.running.evidence.Conclusions
import com.running.evidence.EffectDirection
import com.running.evidence.Evidence
import com.running.evidence.EvidenceStats
import com.running.strava.analysis.Format
import com.running.strava.analysis.performance.ComparableRuns
import com.running.strava.analysis.performance.Stats
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.analysis.terrain.TerrainCohort
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Automatic detection of training patterns (improvement plan 2.2).
 *
 * The app already computes every ingredient: the efficiency of the steady part of a steady run ([ef]), the heart rate
 * recovery after a rep, the efficiency change inside a long run and the weekly volume. What was missing is the step
 * from "more numbers" to "a relevant change". This detector makes that step and guards comparability first: two
 * periods are only judged when heart rate (or pace), distance, terrain and temperature are alike. Every verdict goes
 * through the one evidence layer ([Conclusions]), and the six patterns are corrected together with Holm.
 *
 * Pure calculation, no Spring, no page text. APP HEURISTIC (class D): the thresholds are proposals, not validated
 * science.
 */
object PatternAlgorithm {
    const val VERSION = "patterns-v1"
}

enum class PatternKey(val title: String) {
    EFFICIENCY("Sneller bij dezelfde hartslag"),
    HR_AT_SPEED("Hartslag bij hetzelfde tempo"),
    INTERVAL_RECOVERY("Herstel na intervaltrainingen"),
    LONG_RUN("Duurloopprestaties"),
    VOLUME_WITHOUT_GAIN("Volume zonder vooruitgang"),
    AFTER_REST("Beter na rust"),
}

/** How usable the two groups are for a fair comparison. */
enum class Comparability {
    COMPARABLE,
    /** The comparison is possible, but one guard (for example the rep structure) had to be relaxed. */
    LIMITED,
    NOT_COMPARABLE,
    INSUFFICIENT,
}

/** What the change is measured in, so the page can format it without guessing. */
enum class PatternUnit { PERCENT, BPM, PERCENT_POINT, KM_PER_WEEK }

/** One run as the pattern detector needs it. Streams are already reduced to the steady window by the caller. */
data class PatternRun(
    val activityId: Long,
    val date: LocalDate,
    val name: String,
    val distanceMeters: Double,
    val movingSeconds: Int,
    val avgHr: Double?,
    val terrain: TerrainClass,
    /** Ground (road/trail/mixed/unknown) from the central classifier; never mixed between periods. */
    val surface: Terrain = Terrain.UNKNOWN,
    val elevationPerKm: Double,
    val tempC: Double?,
    val eligible: Boolean,
    /** EF of the steady window in metres per heartbeat (the same unit as the performance page). */
    val ef: Double? = null,
    val efDistanceMeters: Double? = null,
    val efSeconds: Double? = null,
    val efAvgHr: Double? = null,
    /** Recognised interval pattern, e.g. "6 x 1000 m"; null for ladders and mixed reps. */
    val intervalSignature: String? = null,
    /** Median heart-rate drop 60 s after the reps of one interval session. Higher = faster recovery. */
    val hrr60: Double? = null,
    val hrrProtocol: String? = null,
    /** The run counts as a long run (Strava workout type 2, or >= 75 min and 1.5x the usual run). */
    val longRun: Boolean = false,
    /** EF change of the last third against the first third inside the long run, in percentage points. */
    val longRunEfChangePct: Double? = null,
) {
    /** Speed of the steady window: the population the efficiency and heart-rate patterns compare. */
    val steadySpeed: Double?
        get() = efDistanceMeters?.let { d -> efSeconds?.takeIf { it > 0 }?.let { d / it } }

    val steadyHr: Double? get() = efAvgHr ?: avgHr
}

data class PatternWindow(val days: Int, val from: LocalDate, val to: LocalDate)

/** All thresholds are PROPOSALS (class D), centralised so the page and the tests use the same numbers. */
data class PatternConfig(
    val windowDays: Int = 90,
    val minPerSide: Int = 5,
    val minRecoverySessions: Int = 3,
    val minLongRuns: Int = 5,
    val minRestRuns: Int = 4,
    val efMeaningfulPct: Double = 3.0,
    val hrMeaningfulBpm: Double = 2.0,
    val hrrMeaningfulBpm: Double = 1.0,
    val longRunMeaningfulPct: Double = 2.0,
    val volumeMeaningfulPct: Double = 10.0,
    /** Days of history used by the rest pattern, independent of the two-period window. */
    val restHistoryDays: Int = 180,
    /** A run counts as "after rest" when at least this many full days without a run came before it. */
    val restMinDays: Int = 2,
    val maxDistanceRatio: Double = ComparableRuns.MAX_DISTANCE_RATIO,
    val minDistanceRatio: Double = ComparableRuns.MIN_DISTANCE_RATIO,
    val maxTempGapC: Double = ComparableRuns.TEMP_DIFF_C,
    val maxHrGapBpm: Double = 5.0,
    val maxSpeedGapPct: Double = 3.0,
    /** A recovery measurement counts only when the heart rate really fell in the recovery minute. */
    val minHrrDropBpm: Double = 0.0,
)

data class PatternFinding(
    val key: PatternKey,
    val evidence: Evidence,
    val comparability: Comparability,
    /** What was actually checked and found alike (distance, terrain, ...); empty without a verdict. */
    val comparableOn: List<String> = emptyList(),
    /** Direction of the measured change (A -> B). Whether that is favourable differs per pattern. */
    val direction: EffectDirection?,
    val unit: PatternUnit,
    val changePct: Double?,
    val changeAbs: Double?,
    val meanA: Double?,
    val meanB: Double?,
    val nA: Int,
    val nB: Int,
    val pValue: Double?,
    val pAdjusted: Double? = null,
    val effectG: Double? = null,
    /** The practical relevance threshold of this pattern, in the unit of [unit]; shown so "below the threshold" has a number. */
    val meaningful: Double? = null,
    /** The same threshold in percent, for the patterns whose change the page shows as a percentage. */
    val meaningfulPct: Double? = null,
    val equivalent: Boolean = false,
    /** True when this finding is a change worth showing (STRONG or INDICATION), not "no difference". */
    val detected: Boolean,
    val windowA: PatternWindow,
    val windowB: PatternWindow,
    /** Plain-language reason when there is no verdict (never a number the page has to reformat). */
    val reason: String? = null,
    val caveats: List<String> = emptyList(),
    /** Volume pattern: total kilometres per week in each period. */
    val volumeA: Double? = null,
    val volumeB: Double? = null,
    /** Volume pattern: efficiency change in the same periods, in percent. */
    val performanceChangePct: Double? = null,
    val runsA: List<Long> = emptyList(),
    val runsB: List<Long> = emptyList(),
) {
    val hasVerdict: Boolean get() = comparability == Comparability.COMPARABLE || comparability == Comparability.LIMITED
}

data class PatternPoint(val activityId: Long, val date: LocalDate, val efMetres: Double, val inRecent: Boolean)

data class PatternReport(
    val version: String,
    val today: LocalDate,
    val windowDays: Int,
    val runCount: Int,
    val findings: List<PatternFinding>,
    /** EF per steady run for the chart, oldest first. */
    val points: List<PatternPoint>,
    /** The Holm correction was applied over this many tested patterns. */
    val correctedOver: Int,
)

object PatternDetector {
    private val ORDER = PatternKey.entries

    fun detect(runs: List<PatternRun>, today: LocalDate, config: PatternConfig = PatternConfig()): PatternReport {
        val clean = runs.filter { it.eligible && !it.date.isAfter(today) }
        val split = split(clean, today, config.windowDays)
        val points = clean.filter { it.ef != null && !it.date.isBefore(split.bWindow.from) && !it.date.isAfter(split.bWindow.to) }
            .sortedBy { it.date }
            .map { PatternPoint(it.activityId, it.date, it.ef!!, true) } +
            clean.filter { it.ef != null && !it.date.isBefore(split.aWindow.from) && !it.date.isAfter(split.aWindow.to) }
                .sortedBy { it.date }
                .map { PatternPoint(it.activityId, it.date, it.ef!!, false) }
        val raw = listOf(
            efficiency(split, config),
            heartRateAtSpeed(split, config),
            intervalRecovery(split, config),
            longRun(split, config),
            volumeWithoutGain(split, config),
            afterRest(clean, today, config),
        )
        val corrected = correct(raw)
        return PatternReport(
            PatternAlgorithm.VERSION, today, config.windowDays, clean.size,
            corrected.sortedWith(compareBy({ it.evidence.ordinal }, { ORDER.indexOf(it.key) })), points.sortedBy { it.date }, corrected.size,
        )
    }

    // ------------------------------------------------------------------ patterns

    private fun efficiency(s: Split, c: PatternConfig): PatternFinding {
        // The measured quantity is efficiency (metres per heartbeat), not raw speed: a small heart-rate difference
        // between the two periods must not count as a change in condition.
        val a = s.a.filter { it.ef != null }
        val b = s.b.filter { it.ef != null }
        val guard = guard(a, b, c, requireHrSame = true)
        if (guard.comparability != Comparability.COMPARABLE) {
            return empty(PatternKey.EFFICIENCY, s, a, b, guard, PatternUnit.PERCENT)
        }
        val conclusion = Conclusions.compare(a.map { it.ef!! }, b.map { it.ef!! }, c.minPerSide, c.efMeaningfulPct, c.efMeaningfulPct)
        return finding(PatternKey.EFFICIENCY, s, conclusion, PatternUnit.PERCENT, a, b, guard)
    }

    private fun heartRateAtSpeed(s: Split, c: PatternConfig): PatternFinding {
        val a = s.a.filter { it.steadySpeed != null && it.steadyHr != null }
        val b = s.b.filter { it.steadySpeed != null && it.steadyHr != null }
        val guard = guard(a, b, c, requireSpeedSame = true)
        if (guard.comparability != Comparability.COMPARABLE) {
            return empty(PatternKey.HR_AT_SPEED, s, a, b, guard, PatternUnit.BPM)
        }
        val conclusion = Conclusions.compareAbsolute(a.map { it.steadyHr!! }, b.map { it.steadyHr!! }, c.minPerSide, c.hrMeaningfulBpm, c.hrMeaningfulBpm)
        return finding(PatternKey.HR_AT_SPEED, s, conclusion, PatternUnit.BPM, a, b, guard)
    }

    private fun intervalRecovery(s: Split, c: PatternConfig): PatternFinding {
        val sessions = s.a + s.b
        // A measurement where the heart rate did not fall at all says nothing about recovery: that rep ended
        // before the heart rate had settled, so it is left out instead of being read as "slower recovery".
        val withHrr = sessions.filter { it.hrr60 != null && it.hrr60 > c.minHrrDropBpm }
        val dropped = "Alleen intervaltrainingen waarvan de hartslag in de minuut na de interval echt daalde, tellen mee."
        // Never mix standing, walking and jogging recovery: the protocol changes the measurement.
        val protocol = dominant(withHrr.mapNotNull { it.hrrProtocol })
        var pool = if (protocol != null) withHrr.filter { it.hrrProtocol == protocol } else withHrr
        val signature = dominant(pool.mapNotNull { it.intervalSignature })
        val sameStructure = if (signature != null) pool.filter { it.intervalSignature == signature } else pool
        fun enough(x: List<PatternRun>) = x.count { s.inA(it) } >= c.minRecoverySessions && x.count { s.inB(it) } >= c.minRecoverySessions
        val limited = !enough(sameStructure) && enough(pool)
        if (enough(sameStructure)) pool = sameStructure
        val a = pool.filter { s.inA(it) }
        val b = pool.filter { s.inB(it) }
        if (a.size < c.minRecoverySessions || b.size < c.minRecoverySessions) {
            val reason = "minstens ${c.minRecoverySessions} intervaltrainingen met een bruikbare hartslagherstelmeting per periode nodig (nu ${a.size} en ${b.size})"
            return empty(PatternKey.INTERVAL_RECOVERY, s, a, b, Guard(Comparability.INSUFFICIENT, reason), PatternUnit.BPM)
        }
        val conclusion = Conclusions.compareAbsolute(a.map { it.hrr60!! }, b.map { it.hrr60!! }, c.minRecoverySessions, c.hrrMeaningfulBpm, c.hrrMeaningfulBpm)
        val guard = if (limited) Guard(Comparability.LIMITED, "de opbouw van de intervallen verschilt tussen de periodes")
        else Guard(Comparability.COMPARABLE, null, listOf("dezelfde intervalopbouw", "hetzelfde herstelprotocol"))
        return finding(PatternKey.INTERVAL_RECOVERY, s, conclusion, PatternUnit.BPM, a, b, guard, caveats = listOf(dropped))
    }

    private fun longRun(s: Split, c: PatternConfig): PatternFinding {
        val a = s.a.filter { it.longRun && it.longRunEfChangePct != null }
        val b = s.b.filter { it.longRun && it.longRunEfChangePct != null }
        val guard = guard(a, b, c, minPerSide = c.minLongRuns)
        if (guard.comparability != Comparability.COMPARABLE) {
            return empty(PatternKey.LONG_RUN, s, a, b, guard, PatternUnit.PERCENT_POINT)
        }
        val conclusion = Conclusions.compareAbsolute(
            a.map { it.longRunEfChangePct!! }, b.map { it.longRunEfChangePct!! },
            c.minLongRuns, c.longRunMeaningfulPct, c.longRunMeaningfulPct,
        )
        return finding(PatternKey.LONG_RUN, s, conclusion, PatternUnit.PERCENT_POINT, a, b, guard)
    }

    private fun volumeWithoutGain(s: Split, c: PatternConfig): PatternFinding {
        val kmA = s.a.sumOf { it.distanceMeters } / 1000.0
        val kmB = s.b.sumOf { it.distanceMeters } / 1000.0
        val weeks = c.windowDays / 7.0
        val volumeA = if (weeks > 0) kmA / weeks else null
        val volumeB = if (weeks > 0) kmB / weeks else null
        val volumeChange = if (volumeA != null && volumeA > 0) (volumeB!! - volumeA) / volumeA * 100.0 else null
        val efA = s.a.filter { it.ef != null }.map { it.ef!! }
        val efB = s.b.filter { it.ef != null }.map { it.ef!! }
        val performance = Conclusions.compare(efA, efB, c.minPerSide, c.efMeaningfulPct, c.efMeaningfulPct)
        // Without enough steady runs on both sides the pattern cannot say anything: an empty history is not
        // "no unfavourable volume pattern", it is simply unknown.
        val enough = efA.size >= c.minPerSide && efB.size >= c.minPerSide
        val volumeUp = volumeChange != null && volumeChange >= c.volumeMeaningfulPct
        val improved = performance.direction == EffectDirection.HIGHER && performance.evidence != Evidence.INSUFFICIENT
        val declined = performance.direction == EffectDirection.LOWER && performance.evidence != Evidence.INSUFFICIENT
        val evidence = when {
            !enough -> Evidence.INSUFFICIENT
            !volumeUp -> Evidence.NO_DIFFERENCE
            improved -> Evidence.NO_DIFFERENCE
            // "No improvement" only becomes strong when the equivalence test actually confirms the band.
            performance.equivalent -> Evidence.STRONG
            else -> performance.evidence
        }
        val reason = when {
            !enough -> "minstens ${c.minPerSide} vergelijkbare rustige runs per periode nodig om het effect op je efficiëntie te wegen (nu ${efA.size} en ${efB.size})"
            !volumeUp -> "je volume steeg niet met minstens ${c.volumeMeaningfulPct.toInt()} % in deze periode"
            improved -> "je volume steeg, maar je efficiëntie verbeterde ook"
            else -> null
        }
        val detected = volumeUp && when {
            declined -> performance.evidence in listOf(Evidence.STRONG, Evidence.INDICATION)
            else -> evidence == Evidence.STRONG
        }
        return PatternFinding(
            key = PatternKey.VOLUME_WITHOUT_GAIN,
            evidence = evidence,
            comparability = if (!enough) Comparability.INSUFFICIENT else Comparability.COMPARABLE,
            comparableOn = if (enough) listOf("even lange periodes", "dezelfde rustige runs") else emptyList(),
            direction = performance.direction,
            unit = PatternUnit.KM_PER_WEEK,
            changePct = volumeChange,
            changeAbs = null,
            meanA = performance.meanA,
            meanB = performance.meanB,
            nA = efA.size,
            nB = efB.size,
            pValue = performance.pValue,
            effectG = performance.effect.hedgesG,
            equivalent = performance.equivalent,
            detected = detected,
            windowA = s.aWindow,
            windowB = s.bWindow,
            reason = reason,
            volumeA = volumeA,
            volumeB = volumeB,
            performanceChangePct = performance.effect.pctChange,
            runsA = s.a.map { it.activityId },
            runsB = s.b.map { it.activityId },
        )
    }

    private fun afterRest(runs: List<PatternRun>, today: LocalDate, c: PatternConfig): PatternFinding {
        val from = today.minusDays(c.restHistoryDays.toLong())
        val window = PatternWindow(c.restHistoryDays, from, today)
        val ordered = runs.sortedBy { it.date }
        val previous = HashMap<Long, PatternRun?>()
        ordered.forEachIndexed { i, r -> previous[r.activityId] = if (i == 0) null else ordered[i - 1] }
        val steady = ordered.filter {
            !it.date.isBefore(from) && it.steadySpeed != null && it.steadyHr != null
        }
        val loaded = ArrayList<PatternRun>()
        val rested = ArrayList<PatternRun>()
        steady.forEach { r ->
            val prev = previous[r.activityId] ?: return@forEach
            val gapDays = ChronoUnit.DAYS.between(prev.date, r.date)
            when {
                gapDays <= 1 -> loaded += r
                gapDays - 1 >= c.restMinDays -> rested += r
                // Exactly one rest day is ambiguous: not clearly rested, not clearly loaded.
            }
        }
        val guard = guard(loaded, rested, c, minPerSide = c.minRestRuns, requireHrSame = true)
        if (guard.comparability != Comparability.COMPARABLE) {
            return empty(PatternKey.AFTER_REST, Split(loaded, rested, window, window), loaded, rested, guard, PatternUnit.PERCENT)
        }
        val conclusion = Conclusions.compare(loaded.map { it.steadySpeed!! }, rested.map { it.steadySpeed!! }, c.minRestRuns, c.efMeaningfulPct, c.efMeaningfulPct)
        return finding(PatternKey.AFTER_REST, Split(loaded, rested, window, window), conclusion, PatternUnit.PERCENT, loaded, rested, guard)
    }

    // ------------------------------------------------------------------ comparability

    private data class Guard(val comparability: Comparability, val reason: String?, val checks: List<String> = emptyList())

    private class Split(
        val a: List<PatternRun>,
        val b: List<PatternRun>,
        val aWindow: PatternWindow,
        val bWindow: PatternWindow,
    ) {
        fun inA(r: PatternRun) = !r.date.isBefore(aWindow.from) && !r.date.isAfter(aWindow.to)
        fun inB(r: PatternRun) = !r.date.isBefore(bWindow.from) && !r.date.isAfter(bWindow.to)
    }

    private fun split(runs: List<PatternRun>, today: LocalDate, days: Int): Split {
        val bTo = today
        val bFrom = today.minusDays(days - 1L)
        val aTo = bFrom.minusDays(1)
        val aFrom = aTo.minusDays(days - 1L)
        return Split(
            runs.filter { !it.date.isBefore(aFrom) && !it.date.isAfter(aTo) },
            runs.filter { !it.date.isBefore(bFrom) && !it.date.isAfter(bTo) },
            PatternWindow(days, aFrom, aTo),
            PatternWindow(days, bFrom, bTo),
        )
    }

    private fun guard(
        a: List<PatternRun>,
        b: List<PatternRun>,
        c: PatternConfig,
        minPerSide: Int = c.minPerSide,
        requireHrSame: Boolean = false,
        requireSpeedSame: Boolean = false,
    ): Guard {
        if (a.size < minPerSide || b.size < minPerSide) {
            return Guard(Comparability.INSUFFICIENT, "minstens $minPerSide per periode nodig (nu ${a.size} en ${b.size})")
        }
        val checks = ArrayList<String>()
        // The same distance rule as the comparable-run finder: the whole run, not only the steady window, decides.
        val distanceA = Stats.median(a.map { it.distanceMeters })
        val distanceB = Stats.median(b.map { it.distanceMeters })
        if (distanceA != null && distanceB != null && distanceA > 0) {
            val ratio = distanceB / distanceA
            if (ratio < c.minDistanceRatio || ratio > c.maxDistanceRatio) {
                return Guard(
                    Comparability.NOT_COMPARABLE,
                    "de afstand verschilt te veel tussen de periodes (mediaan ${km(distanceA)} tegenover ${km(distanceB)})",
                )
            }
            checks += "afstand"
        }
        val terrainA = dominant(a.map { it.terrain })
        val terrainB = dominant(b.map { it.terrain })
        if (terrainA != null && terrainB != null) {
            if (terrainA != terrainB) return Guard(Comparability.NOT_COMPARABLE, "het terrein verschilt tussen de periodes")
            checks += "terrein"
        }
        val surfaceA = TerrainCohort.dominant(a.map { it.surface })
        val surfaceB = TerrainCohort.dominant(b.map { it.surface })
        if (surfaceA != null && surfaceB != null) {
            if (!TerrainCohort.compatible(surfaceA, surfaceB)) {
                return Guard(Comparability.NOT_COMPARABLE, "de ondergrond verschilt tussen de periodes (${surfaceA.label} tegenover ${surfaceB.label})")
            }
            checks += "ondergrond"
        }
        val tempA = Stats.median(a.mapNotNull { it.tempC })
        val tempB = Stats.median(b.mapNotNull { it.tempC })
        if (tempA != null && tempB != null && abs(tempA - tempB) > c.maxTempGapC) {
            return Guard(Comparability.NOT_COMPARABLE, "de temperatuur verschilt te veel tussen de periodes")
        }
        if (tempA != null && tempB != null) checks += "temperatuur"
        if (requireHrSame) {
            val hrA = Stats.median(a.mapNotNull { it.steadyHr })
            val hrB = Stats.median(b.mapNotNull { it.steadyHr })
            if (hrA != null && hrB != null) {
                if (abs(hrA - hrB) > c.maxHrGapBpm) {
                    return Guard(Comparability.NOT_COMPARABLE, "de gemiddelde hartslag verschilt te veel tussen de periodes")
                }
                checks += "hartslag"
            }
        }
        if (requireSpeedSame) {
            val speedA = Stats.median(a.mapNotNull { it.steadySpeed })
            val speedB = Stats.median(b.mapNotNull { it.steadySpeed })
            if (speedA != null && speedB != null && speedA > 0) {
                val gap = abs(speedB - speedA) / speedA * 100.0
                if (gap > c.maxSpeedGapPct) {
                    return Guard(Comparability.NOT_COMPARABLE, "het tempo verschilt te veel tussen de periodes")
                }
                checks += "tempo"
            }
        }
        return Guard(Comparability.COMPARABLE, null, checks)
    }

    private fun <T> dominant(values: List<T>): T? =
        values.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<T, Int>> { it.value }.thenBy { it.key.toString() })
            .firstOrNull()?.key

    // ------------------------------------------------------------------ evidence plumbing

    private fun finding(
        key: PatternKey,
        s: Split,
        conclusion: com.running.evidence.Conclusion,
        unit: PatternUnit,
        a: List<PatternRun>,
        b: List<PatternRun>,
        guard: Guard,
        caveats: List<String> = emptyList(),
    ): PatternFinding {
        val evidence = if (guard.comparability == Comparability.NOT_COMPARABLE) Evidence.INSUFFICIENT else conclusion.evidence
        return PatternFinding(
            key = key,
            evidence = evidence,
            comparability = guard.comparability,
            comparableOn = guard.checks,
            direction = if (evidence == Evidence.INSUFFICIENT) null else conclusion.direction,
            unit = unit,
            changePct = conclusion.effect.pctChange,
            changeAbs = conclusion.effect.absoluteChange,
            meanA = conclusion.meanA,
            meanB = conclusion.meanB,
            nA = a.size,
            nB = b.size,
            pValue = conclusion.pValue,
            effectG = conclusion.effect.hedgesG,
            meaningful = conclusion.meaningful,
            meaningfulPct = conclusion.meaningfulPct,
            equivalent = conclusion.equivalent,
            detected = evidence.relevant,
            windowA = s.aWindow,
            windowB = s.bWindow,
            reason = guard.reason ?: if (evidence == Evidence.INSUFFICIENT) conclusion.reason else null,
            caveats = caveats,
            runsA = a.map { it.activityId },
            runsB = b.map { it.activityId },
        )
    }

    /** Kilometres for a message the app shows as-is, e.g. "7.4 km". */
    private fun km(meters: Double): String = Format.km(meters, 1)

    private fun empty(key: PatternKey, s: Split, a: List<PatternRun>, b: List<PatternRun>, guard: Guard, unit: PatternUnit): PatternFinding =
        PatternFinding(
            key = key, evidence = Evidence.INSUFFICIENT, comparability = guard.comparability, direction = null, unit = unit,
            changePct = null, changeAbs = null, meanA = null, meanB = null, nA = a.size, nB = b.size,
            pValue = null, detected = false, windowA = s.aWindow, windowB = s.bWindow, reason = guard.reason,
            runsA = a.map { it.activityId }, runsB = b.map { it.activityId },
        )

    /**
     * Correct the six patterns together (family-wise error). A finding that loses its significance after the
     * correction is shown as an indication, never as strong evidence.
     */
    internal fun correct(findings: List<PatternFinding>): List<PatternFinding> {
        val adjusted = EvidenceStats.holm(findings.map { it.pValue })
        return findings.mapIndexed { i, f ->
            val p = adjusted[i]
            // A finding that is strong because of a significant difference must survive the family correction.
            // A strong finding based on an equivalence test (p close to 1) is not downgraded by Holm.
            val wasSignificant = f.pValue != null && f.pValue < Conclusions.ALPHA
            val downgraded = f.evidence == Evidence.STRONG && wasSignificant && p != null && p >= Conclusions.ALPHA
            // A difference under the threshold also rests on a significant test: when that test does not survive the
            // correction, there is no demonstrated difference left to report.
            val smallLost = f.evidence == Evidence.BELOW_THRESHOLD && p != null && p >= Conclusions.ALPHA
            f.copy(
                pAdjusted = p,
                evidence = when {
                    downgraded -> Evidence.INDICATION
                    smallLost -> Evidence.NO_DIFFERENCE
                    else -> f.evidence
                },
                caveats = when {
                    downgraded -> f.caveats + "Na correctie voor het aantal patronen blijft dit een indicatie."
                    smallLost -> f.caveats + "Na correctie voor het aantal patronen blijft er geen aantoonbaar verschil over."
                    else -> f.caveats
                },
            )
        }
    }
}
