package com.running.explain

import com.running.evidence.Evidence
import com.running.garmin.recovery.DeviationBand
import com.running.load.ClassResponse
import com.running.load.ClassRecovery
import com.running.load.MorningAfter
import com.running.load.MorningVerdict
import com.running.load.ResponseMetric
import com.running.strava.analysis.Format
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.domain.SessionType
import com.running.weather.Wind
import com.running.weather.WindConfidence
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Automatic explanation of a training that deviates strongly from the usual performance (improvement plan 2.7).
 *
 * The app already measures everything this needs: the efficiency of the steady window, heart rate at a given pace,
 * pace and GAP, interval consistency, the load of the days before, the Garmin recovery values and comparable runs from
 * the own history. What was missing is the step from "this number is lower" to "here is what may have happened, and
 * here is what the app cannot know".
 *
 * Honesty rules, the same ones the rest of the app follows:
 * - A deviation is only reported when there are enough comparable runs and the difference is beyond the practical
 *   band. One unusual training is an indication, never proof of a change in condition.
 * - An explanation is [ExplanationClass.CONFIRMED] only when the app can measure the factor AND check it against the
 *   deviation (for example: the difference disappears on grade-adjusted pace). Everything else stays a
 *   [ExplanationClass.POSSIBLE] explanation or an honest [ExplanationClass.UNDETERMINED] "not to be determined".
 * - No cause is invented. When nothing explains the deviation, the page says so and names what the app cannot see.
 *
 * Pure calculation, no Spring and no page layout. All thresholds are APP PROPOSALS (class D), not validated science.
 */
object DeviationAlgorithm {
    const val VERSION = "deviation-v1"
}

enum class DeviationKind(val title: String) {
    EFFICIENCY("Lagere efficiëntie dan normaal"),
    HR_AT_PACE("Hogere hartslag bij hetzelfde tempo"),
    PACE("Onverwacht trager tempo"),
    INTERVAL_CONSISTENCY("Slechtere intervalconsistentie"),
    RECOVERY("Afwijkende herstelwaarden na de training"),
}

/** The three buckets the improvement plan asks for. */
enum class ExplanationClass(val title: String) {
    CONFIRMED("Vastgesteld"),
    POSSIBLE("Mogelijk"),
    UNDETERMINED("Niet te bepalen"),
}

enum class Factor(val label: String) {
    TERRAIN("Hoogtemeters en terrein"),
    SURFACE("Ondergrond"),
    TEMPERATURE("Temperatuur"),
    WIND("Wind"),
    DURATION("Duur"),
    LOAD("Belasting vooraf"),
    ACUTE_LOAD("Acute trainingsbelasting"),
    RECOVERY_BEFORE("Herstel vooraf"),
    RECOVERY_AFTER("Herstel erna"),
    INTERVAL_STRUCTURE("Intervalopbouw"),
    COMPARABLES("Vergelijkbare trainingen"),
    DATA("Gegevens"),
}

/**
 * The ground a run was made on, from the central terrain classification ([com.running.strava.analysis.terrain.Terrain]).
 * Deliberately separate from the elevation profile: a trail run and a road run at the same grade-adjusted pace are
 * still not the same effort for the legs. UNKNOWN is never treated as ROAD.
 */
enum class SurfaceClass(val text: String) {
    ROAD("asfalt"),
    TRAIL("trail"),
    MIXED("gemengd weg en onverhard"),
    TREADMILL("loopband"),
    UNKNOWN("onbekende ondergrond"),
    OTHER("andere ondergrond"),
    ;

    companion object {
        fun of(terrain: Terrain?, isTrainer: Boolean): SurfaceClass = when {
            isTrainer -> TREADMILL
            terrain == Terrain.TRAIL -> TRAIL
            terrain == Terrain.MIXED -> MIXED
            terrain == Terrain.ROAD -> ROAD
            terrain == Terrain.UNKNOWN -> UNKNOWN
            else -> OTHER
        }
    }
}

enum class DeviationUnit(val text: String) {
    PERCENT("%"),
    BPM("bpm"),
    PERCENT_POINT("procentpunt"),
    METRICS("waarden"),
}

/** One interval session as the explanation needs it. Values that do not exist stay null. */
data class DeviationInterval(
    /** "6 x 1000 m"; null for ladders and mixed rep sizes (never pooled). */
    val signature: String?,
    val repCount: Int,
    val comparableReps: Int,
    /** Coefficient of variation of the comparable rep paces in %; null below three reps. */
    val repPaceCvPct: Double?,
    /** Trend over all comparable reps in % (positive = slower later); null below three reps. */
    val fadePct: Double?,
    /** Median heart-rate drop 60 s after the reps, when at least one rep had a usable measurement. */
    val hrr60: Double?,
    val hrrProtocol: String?,
    /** Estimated wind per rep from each rep's GPS route (app estimate), when the reps have usable routes. */
    val repWindNote: String? = null,
    /** Whether the estimated wind effect actually varies across the measured reps (spread above the naming threshold). */
    val repWindVaries: Boolean = false,
)

/**
 * One run as the deviation analysis needs it. This is the same population and the same units as the Prestaties page:
 * [steadyEf] in metres per heartbeat, [steadySpeed] and [gapSpeed] in m/s. A value the run does not have stays null,
 * because "not measured" is never "normal".
 */
data class DeviationRun(
    val activityId: Long,
    val date: LocalDate,
    val name: String,
    val sessionType: SessionType,
    val surface: SurfaceClass,
    val distanceMeters: Double,
    val movingSeconds: Int,
    val elevationPerKm: Double,
    val terrain: TerrainClass,
    val avgHr: Double?,
    val tempC: Double?,
    val hasStream: Boolean,
    val hasHr: Boolean,
    /** Usable grade stream: without it, terrain can never be confirmed as the explanation. */
    val hasGrade: Boolean,
    /**
     * Explicit permission to confirm a terrain cause from this run's GAP values: the owner turned terrain-aware
     * analysis on (including the unvalidated acknowledgement) and this run's elevation passed the HIGH-quality gate
     * (not manually ignored, not technical trail). Never inferred from [steadyEfGap] or [gapSpeed] being present.
     */
    val terrainConfirmable: Boolean = false,
    /** EF of the steady window, metres per heartbeat (the unit of the Prestaties page). */
    val steadyEf: Double?,
    /** The same EF on grade-adjusted speed, when the grade stream is plausible. */
    val steadyEfGap: Double?,
    val steadyHr: Double?,
    val steadySpeed: Double?,
    val steadySeconds: Double?,
    /** Grade-adjusted speed of the whole run. */
    val gapSpeed: Double?,
    val evennessPct: Double?,
    val interval: DeviationInterval? = null,
    val eligible: Boolean = true,
    /** Wind at the start location/time (external weather model), and the app-estimated effect on this route. */
    val windSpeedKmh: Double? = null,
    val windFromDeg: Double? = null,
    val windHeadwindKmh: Double? = null,
    val windPaceEffectSecondsPerKm: Double? = null,
    /** Confidence of the route-based wind estimate; LOW must not be presented as a reliable possible cause. */
    val windConfidence: WindConfidence? = null,
) {
    val speed: Double get() = if (movingSeconds > 0) distanceMeters / movingSeconds else 0.0
}

/**
 * Context outside the run itself. Load and recovery are optional: without Garmin the app simply says so.
 */
data class DeviationContext(
    /** Days between the nearest earlier hard training and this run; null when there was none in the lookback window. */
    val hardDaysBefore: Int? = null,
    val hardName: String? = null,
    /** Weekly load of the seven days before the run, and the owner's usual weekly load before that. */
    val acuteWeeklyLoad: Double? = null,
    val usualWeeklyLoad: Double? = null,
    val loadKnown: Boolean = true,
    val recoveryKnown: Boolean = true,
    /** The morning of the run (the night before), judged against the norm that ended before it. */
    val morningBefore: MorningAfter? = null,
    /** The morning after the run (kept for one-morning callers and tests). */
    val morningAfter: MorningAfter? = null,
    /** Recovery mornings after this run, across the configured multi-morning window. */
    val recoveryAfter: List<MorningAfter> = emptyList(),
    /** Trainings the app knows, used to link a deviating recovery morning to preceding load (existing LoadSession data). */
    val acuteLoad: List<DeviationLoad> = emptyList(),
    /** Per-class response from the existing ResponseAnalyzer over the full available history (not limited to 180 days). */
    val recoveryHistory: List<ClassResponse> = emptyList(),
    /** Time to return within norm per class, from the same ResponseAnalyzer. */
    val recoveryTimes: List<ClassRecovery> = emptyList(),
)

/** All thresholds are PROPOSALS (class D), centralised so page, report and tests use the same numbers. */
data class ExplainConfig(
    /** How far back the comparison looks. Only runs before the target date are used: no future data. */
    val baselineDays: Int = 180,
    /** Default window of the overview (GET /deviations). */
    val windowDays: Int = 90,
    val minComparables: Int = 5,
    val minIntervalComparables: Int = 3,
    /** Same bands as the Prestaties and Patronen pages: below this a difference is not meaningful. */
    val efMeaningfulPct: Double = 3.0,
    val hrMeaningfulBpm: Double = 2.0,
    val paceMeaningfulPct: Double = 3.0,
    val intervalCvMeaningfulPct: Double = 2.0,
    /** Runs count as "the same heart rate" / "the same pace" within these margins (the comparable-run rules). */
    val maxHrGapBpm: Double = 5.0,
    val maxSpeedGapPct: Double = 3.0,
    /** From this temperature difference the heat is named as a possible explanation. */
    val tempDifferenceC: Double = 5.0,
    /** From this elevation difference the terrain is named as a factor. */
    val elevationDifferenceMPerKm: Double = 5.0,
    /** A week load above this percentage of the usual load is named as a possible explanation. */
    val usualLoadExcessPct: Double = 15.0,
    /** A hard training this many days before the run may still play a role. */
    val hardDaysLookback: Int = 2,
    /** How many mornings after a training recovery deviations are followed (1 = next morning, up to 3 = lingering). */
    val recoveryMornings: Int = 3,
    /** Maximum nights between a training and a deviating recovery morning (without exact timestamps). */
    val recoveryLoadLookbackDays: Int = 3,
    /** With exact activity start and wake-up times: up to this many hours is an acute next-night reaction. */
    val recoveryLoadAcuteHours: Double = 36.0,
    /** With exact times: beyond this many hours a training is no longer linked to a recovery morning. */
    val recoveryLoadWindowHours: Double = 72.0,
    /** Minimum earlier runs before the owner's own duration percentile may count as a fallback without heart rate. */
    val minLoadHistory: Int = 10,
    val durationPercentile: Double = 0.90,
    /**
     * Minimum moving time for a training to count as acute load, so a race flag or a very short effort with high
     * heart rate is not enough by itself. Matches the 600 s minimum the deviation analysis already uses to compare
     * a whole training (see the pace pool in [DeviationDetector]).
     */
    val minAcuteLoadSeconds: Int = 600,
)

/** One measured deviation, with the numbers the page shows next to it. */
data class DeviationMeasurement(
    val kind: DeviationKind,
    val unit: DeviationUnit,
    /** Value of this run (EF, bpm, speed, CV, number of deviating recovery values). */
    val value: Double,
    /** The owner's usual value for the same kind of run. */
    val reference: Double,
    /** Relative change in % (negative = lower than usual); null when the unit is not relative. */
    val changePct: Double?,
    /** Plain-Dutch sentence with the numbers, ready for the page. */
    val text: String,
    val comparables: Int,
    val comparableIds: List<Long> = emptyList(),
    /** INDICATION = measured and beyond the band; never STRONG for a single training. */
    val evidence: Evidence = Evidence.INDICATION,
)

/** One explanation: what the app found, in which bucket, and why. */
data class Explanation(
    val kind: ExplanationClass,
    val factor: Factor,
    val text: String,
    /** Runs this explanation rests on, when that helps the reader open them. */
    val runs: List<Long> = emptyList(),
)

data class RunExplanation(
    val version: String,
    val activityId: Long,
    val date: LocalDate,
    val name: String,
    /** True when at least one deviation was measured. */
    val deviating: Boolean,
    /** True when at least one dimension could be judged at all. */
    val judged: Boolean,
    /** One-line conclusion for the run page. */
    val headline: String,
    /** What was compared, in plain Dutch. */
    val scope: String,
    val deviations: List<DeviationMeasurement>,
    val confirmed: List<Explanation>,
    val possible: List<Explanation>,
    val undetermined: List<Explanation>,
    val baselineFrom: LocalDate?,
    val baselineTill: LocalDate?,
    val comparableRuns: Int,
) {
    /** The app has something to say about why, not only that it deviated. */
    val explained: Boolean get() = confirmed.isNotEmpty() || possible.isNotEmpty()

    /** The deviation the page leads with; null when the run does not deviate. */
    val primary: DeviationMeasurement? get() = deviations.firstOrNull()
}

data class DeviationReport(
    val version: String,
    val today: LocalDate,
    val windowDays: Int,
    val runsInWindow: Int,
    val deviatingRuns: Int,
    val withConfirmed: Int,
    val possibleOnly: Int,
    val unexplained: Int,
    /** Newest first; only runs that deviate. */
    val runs: List<RunExplanation>,
    /** Runs the app could not judge, grouped by the plain-Dutch reason. */
    val notJudged: Map<String, Int>,
    /** Runs without a deviation, for the "how many were normal" line. */
    val normalRuns: Int,
)

object DeviationDetector {
    private val NL = Format.NL

    /**
     * Explains one run against the owner's earlier runs. [history] may contain every run the app knows; only eligible
     * runs before [DeviationRun.date] and inside [ExplainConfig.baselineDays] are used.
     */
    fun explain(
        target: DeviationRun,
        history: List<DeviationRun>,
        context: DeviationContext = DeviationContext(),
        config: ExplainConfig = ExplainConfig(),
    ): RunExplanation {
        val from = target.date.minusDays(config.baselineDays.toLong())
        val baseline = history.filter {
            it.eligible && it.activityId != target.activityId && it.date.isBefore(target.date) && !it.date.isBefore(from)
        }
        val confirmed = ArrayList<Explanation>()
        val possible = ArrayList<Explanation>()
        val unknown = ArrayList<Explanation>()
        val deviations = ArrayList<DeviationMeasurement>()

        // ------------------------------------------------ measurable symptoms of this run
        val steady = target.steadyEf != null && target.steadyHr != null && target.steadySpeed != null
        val efPool = if (steady) {
            baseline.filter {
                it.steadyEf != null && it.steadyHr != null && abs(it.steadyHr!! - target.steadyHr!!) <= config.maxHrGapBpm
            }
        } else emptyList()
        val efMedian = median(efPool.map { it.steadyEf!! })
        val efDelta = if (efMedian != null && efMedian > 0) {
            (target.steadyEf!! - efMedian) / efMedian * 100.0
        } else null

        val hrPool = if (steady) {
            baseline.filter {
                it.steadyHr != null && it.steadySpeed != null && speedClose(it.steadySpeed!!, target.steadySpeed!!, config.maxSpeedGapPct)
            }
        } else emptyList()
        val hrMedian = median(hrPool.map { it.steadyHr!! })
        val hrDelta = if (hrMedian != null) target.steadyHr!! - hrMedian else null

        // Interval sessions are not compared on whole-run pace: the rep structure is part of the session.
        val pacePool = if (target.sessionType != SessionType.INTERVAL && target.movingSeconds >= 600) {
            baseline.filter { b ->
                b.eligible && b.sessionType == target.sessionType && comparableDistance(b, target) && b.movingSeconds >= 600
            }
        } else emptyList()
        val targetSpeed = target.gapSpeed ?: target.speed
        val paceMedian = median(pacePool.map { it.gapSpeed ?: it.speed })
        val paceDelta = if (paceMedian != null && paceMedian > 0) (targetSpeed - paceMedian) / paceMedian * 100.0 else null

        val intervalPool = if (target.interval != null && target.interval.signature != null) {
            baseline.filter {
                it.interval != null && it.interval.signature == target.interval.signature &&
                    it.interval.comparableReps >= 3 && it.interval.repPaceCvPct != null
            }
        } else emptyList()
        val intervalMedian = median(intervalPool.map { it.interval!!.repPaceCvPct!! })
        val intervalDelta = if (intervalMedian != null && target.interval?.repPaceCvPct != null) {
            target.interval.repPaceCvPct - intervalMedian
        } else null

        if (efPool.size >= config.minComparables && efDelta != null && efDelta <= -config.efMeaningfulPct) {
            deviations += DeviationMeasurement(
                kind = DeviationKind.EFFICIENCY,
                unit = DeviationUnit.PERCENT,
                value = target.steadyEf!!,
                reference = efMedian!!,
                changePct = efDelta,
                text = "%s minder meter per hartslag dan je mediaan bij dezelfde hartslag (%s tegenover %s, n = %d).".format(
                    NL, pct(-efDelta), efNum(target.steadyEf), efNum(efMedian), efPool.size,
                ),
                comparables = efPool.size,
                comparableIds = efPool.map { it.activityId },
            )
        }
        if (hrPool.size >= config.minComparables && hrDelta != null && hrDelta >= config.hrMeaningfulBpm) {
            deviations += DeviationMeasurement(
                kind = DeviationKind.HR_AT_PACE,
                unit = DeviationUnit.BPM,
                value = target.steadyHr!!,
                reference = hrMedian!!,
                changePct = null,
                text = "%s bpm hogere hartslag bij hetzelfde tempo dan je mediaan (%s tegenover %s bpm, n = %d).".format(
                    NL, bpm(hrDelta), bpm(target.steadyHr), bpm(hrMedian), hrPool.size,
                ),
                comparables = hrPool.size,
                comparableIds = hrPool.map { it.activityId },
            )
        }
        if (pacePool.size >= config.minComparables && paceDelta != null && paceDelta <= -config.paceMeaningfulPct) {
            deviations += DeviationMeasurement(
                kind = DeviationKind.PACE,
                unit = DeviationUnit.PERCENT,
                value = targetSpeed,
                reference = paceMedian!!,
                changePct = paceDelta,
                text = "%s trager dan je gebruikelijke tempo voor deze training (%s tegenover %s per km, n = %d).".format(
                    NL, pct(-paceDelta), pace(targetSpeed), pace(paceMedian), pacePool.size,
                ),
                comparables = pacePool.size,
                comparableIds = pacePool.map { it.activityId },
            )
        }
        if (intervalPool.size >= config.minIntervalComparables && intervalDelta != null && intervalDelta >= config.intervalCvMeaningfulPct) {
            deviations += DeviationMeasurement(
                kind = DeviationKind.INTERVAL_CONSISTENCY,
                unit = DeviationUnit.PERCENT_POINT,
                value = target.interval!!.repPaceCvPct!!,
                reference = intervalMedian!!,
                changePct = null,
                text = "De tempo's van je reps spreken %s meer dan in vergelijkbare trainingen (%s tegenover %s %%, n = %d).".format(
                    NL, pp(intervalDelta), pp(target.interval.repPaceCvPct!!), pp(intervalMedian), intervalPool.size,
                ),
                comparables = intervalPool.size,
                comparableIds = intervalPool.map { it.activityId },
            )
        }
        val recoveryMornings = buildList {
            addAll(context.recoveryAfter)
            if (context.recoveryAfter.isEmpty()) context.morningAfter?.let { add(it) }
        }.distinctBy { it.morning }.sortedBy { it.morning }
        val deviatingRecovery = recoveryMornings.filter {
            it.verdict == MorningVerdict.MULTIPLE || (it.verdict == MorningVerdict.SINGLE && it.strong)
        }
        if (deviatingRecovery.isNotEmpty()) {
            val primary = deviatingRecovery.first()
            deviations += DeviationMeasurement(
                kind = DeviationKind.RECOVERY,
                unit = DeviationUnit.METRICS,
                value = primary.deviating.toDouble(),
                reference = primary.judged.toDouble(),
                changePct = null,
                text = recoveryDeviationText(target, deviatingRecovery),
                comparables = primary.judged,
            )
        }

        // ------------------------------------------------ explanations, only when something deviates
        val hasEf = deviations.any { it.kind == DeviationKind.EFFICIENCY }
        val hasHr = deviations.any { it.kind == DeviationKind.HR_AT_PACE }
        val hasPace = deviations.any { it.kind == DeviationKind.PACE }
        val hasInterval = deviations.any { it.kind == DeviationKind.INTERVAL_CONSISTENCY }
        val performanceDeviation = hasEf || hasHr || hasPace || hasInterval

        if (performanceDeviation) {
            val paceEfPool = if (efPool.size >= config.minComparables) efPool else pacePool
            val usualTerrain = median(paceEfPool.map { it.elevationPerKm })
            val terrainDiffers = usualTerrain != null && abs(target.elevationPerKm - usualTerrain) > config.elevationDifferenceMPerKm
            val terrainClassDiffers = paceEfPool.isNotEmpty() && dominant(paceEfPool.map { it.terrain }) != target.terrain
            val usualSurface = dominant(paceEfPool.map { it.surface })
            val surfaceDiffers = usualSurface != null && usualSurface != target.surface

            if (surfaceDiffers) {
                possible += Explanation(
                    ExplanationClass.POSSIBLE, Factor.SURFACE,
                    "Deze training was op %s; je vergelijkbare trainingen zijn op %s. Ondergrond beïnvloedt tempo en hartslag, dus de cijfers zijn niet één-op-één vergelijkbaar.".format(
                        NL, target.surface.text, usualSurface!!.text,
                    ),
                )
            }

            if (terrainDiffers || terrainClassDiffers) {
                val usual = usualTerrain ?: 0.0
                val sentence = "Deze training had %s hoogtemeters per km tegenover %s in je vergelijkbare trainingen.".format(
                    NL, m(target.elevationPerKm), m(usual),
                )
                val canCheckEf = hasEf && gapEfAvailable(target, efPool)
                val canCheckPace = hasPace && gapPaceAvailable(target, pacePool)
                when {
                    !target.hasGrade -> possible += Explanation(
                        ExplanationClass.POSSIBLE, Factor.TERRAIN,
                        "$sentence Zonder bruikbare hellingsdata kan de app niet controleren of het hoogteverschil de afwijking helemaal verklaart.",
                    )
                    // Confirming a terrain cause is a verdict: it needs the switch and HIGH-quality elevation on
                    // both the target and the comparison runs, never only the presence of GAP values.
                    !target.terrainConfirmable -> possible += Explanation(
                        ExplanationClass.POSSIBLE, Factor.TERRAIN,
                        "$sentence Zonder goedgekeurde hellingscorrectie kan de app niet controleren of het hoogteverschil de afwijking helemaal verklaart.",
                    )
                    // The deviation disappears once the hills are corrected: that is a confirmed explanation.
                    (canCheckEf && gapEfNormal(target, efPool, config)) ||
                        (canCheckPace && gapPaceNormal(target, pacePool, config)) -> confirmed += Explanation(
                        ExplanationClass.CONFIRMED, Factor.TERRAIN,
                        "$sentence Op hellingsgecorrigeerd tempo was je prestatie wel normaal: het hoogteverschil verklaart de afwijking.",
                    )
                    canCheckEf || canCheckPace -> possible += Explanation(
                        ExplanationClass.POSSIBLE, Factor.TERRAIN,
                        "$sentence De afwijking blijft ook op hellingsgecorrigeerd tempo bestaan, dus het terrein verklaart niet alles.",
                    )
                    else -> possible += Explanation(
                        ExplanationClass.POSSIBLE, Factor.TERRAIN,
                        "$sentence De hoogtedata van de vergelijkbare trainingen zijn niet goedgekeurd, dus de app kan niet controleren of het hoogteverschil de afwijking helemaal verklaart.",
                    )
                }
            }

            // Heat is the one direction that can explain a worse performance; a cold day is not turned into a cause.
            val usualTemp = median(paceEfPool.mapNotNull { it.tempC })
            val tempDiff = if (target.tempC != null && usualTemp != null) target.tempC - usualTemp else null
            if (tempDiff != null && tempDiff >= config.tempDifferenceC) {
                possible += Explanation(
                    ExplanationClass.POSSIBLE, Factor.TEMPERATURE,
                    "Het was %s °C warmer dan in je vergelijkbare trainingen (%s tegenover %s °C). Warmte verhoogt je hartslag bij hetzelfde tempo.".format(
                        NL, t(tempDiff), t(target.tempC!!), t(usualTemp!!),
                    ),
                )
            }

            // Wind is an external model estimate on the actual route; it can slow the pace and raise HR at that pace,
            // so it stays a possible explanation (never confirmed). Strong wind can also spread rep paces.
            val windSpeed = target.windSpeedKmh
            val windFrom = target.windFromDeg
            val windEffect = target.windPaceEffectSecondsPerKm
            val windReliable = target.windConfidence != WindConfidence.LOW
            val repWind = target.interval?.repWindNote
            val repWindVaries = target.interval?.repWindVaries == true
            var windExplained = false
            if (windSpeed != null && windFrom != null && windEffect != null &&
                windEffect >= Wind.NAMED_EFFECT_SECONDS_PER_KM && windReliable
            ) {
                val from = Wind.compassLabel(windFrom)
                val penalty = Format.decimal(windEffect, 0, unit = "s/km")
                val actualPace = 1000.0 / targetSpeed
                val adjustedPace = actualPace - windEffect
                val adjustedSentence = if (hasPace && paceMedian != null && adjustedPace > 0.0) {
                    val adjustedSpeed = 1000.0 / adjustedPace
                    val adjustedDelta = (adjustedSpeed - paceMedian) / paceMedian * 100.0
                    if (adjustedDelta >= -config.paceMeaningfulPct) {
                        " Op windgecorrigeerd tempo (${Format.paceFromSeconds(adjustedPace)}) was je tempo wel normaal."
                    } else {
                        " Ook op windgecorrigeerd tempo (${Format.paceFromSeconds(adjustedPace)}) bleef je trager dan je gewoonte."
                    }
                } else {
                    " Tegenwind drukt het tempo en kan je hartslag opdrijven."
                }
                val intervalSentence = when {
                    !hasInterval -> ""
                    repWind != null -> " $repWind"
                    else -> " Ook de tempo's van de intervallen kunnen door tegenwind drukken."
                }
                possible += Explanation(
                    ExplanationClass.POSSIBLE, Factor.WIND,
                    "Bij wind uit $from van ${Format.decimal(windSpeed, 1, unit = "km/u")} schat de app op deze route " +
                        "een temponadeel van ongeveer $penalty door tegenwind.$adjustedSentence$intervalSentence",
                )
                windExplained = true
            } else if (windSpeed != null && windFrom != null && windEffect != null &&
                windEffect >= Wind.NAMED_EFFECT_SECONDS_PER_KM && !windReliable
            ) {
                unknown += Explanation(
                    ExplanationClass.UNDETERMINED, Factor.WIND,
                    "De weergegevens wijzen op tegenwind die het tempo kan hebben gedrukt, maar de schatting op deze route is " +
                        "onzeker (weinig bruikbare GPS of alleen start–einde), dus de app kan het windeffect niet betrouwbaar bepalen.",
                )
            }
            if (hasInterval && !windExplained && repWind != null && repWindVaries) {
                possible += Explanation(
                    ExplanationClass.POSSIBLE, Factor.WIND,
                    repWind + " De wind kan de tempo's tussen de reps verschillen; dit is een app-schatting per rep " +
                        "uit je GPS-route en het externe weermodel, geen meting aan de loper.",
                )
            } else if (hasInterval && !windExplained && repWind == null && windSpeed != null && windFrom != null &&
                windSpeed >= Wind.NOTABLE_SPEED_KMH
            ) {
                possible += Explanation(
                    ExplanationClass.POSSIBLE, Factor.WIND,
                    "Er stond ${Format.decimal(windSpeed, 1, unit = "km/u")} wind uit ${Wind.compassLabel(windFrom)}. " +
                        "Als je tijdens de intervallen van richting veranderde, kan de wind de tempo's tussen de reps " +
                        "verschillen; de app kan dit niet per rep schatten zonder bruikbare GPS-route per rep.",
                )
            }

            // A much longer or shorter training changes the efficiency; say so instead of blaming the condition.
            val usualSeconds = median(paceEfPool.map { it.movingSeconds.toDouble() })
            if (usualSeconds != null && usualSeconds > 0) {
                val ratio = target.movingSeconds / usualSeconds
                if (ratio > 1.25 || ratio < 0.8) {
                    possible += Explanation(
                        ExplanationClass.POSSIBLE, Factor.DURATION,
                        "Deze training duurde %s minuten, je vergelijkbare trainingen %s. Op een andere duur hoort een ander tempo en een andere efficiëntie.".format(
                            NL, mins(target.movingSeconds / 60.0), mins(usualSeconds / 60.0),
                        ),
                    )
                }
            }

            if (context.hardDaysBefore != null && context.hardDaysBefore <= config.hardDaysLookback) {
                val days = context.hardDaysBefore
                possible += Explanation(
                    ExplanationClass.POSSIBLE, Factor.LOAD,
                    "Je deed %s eerder een zware training%s. Vermoeidheid daarvan kan je hartslag opdrijven en je tempo drukken.".format(
                        NL, if (days == 0) "diezelfde dag" else if (days == 1) "1 dag" else "$days dagen",
                        context.hardName?.let { " ($it)" } ?: "",
                    ),
                )
            }
            if (context.acuteWeeklyLoad != null && context.usualWeeklyLoad != null && context.usualWeeklyLoad > 0) {
                val excess = (context.acuteWeeklyLoad / context.usualWeeklyLoad - 1) * 100.0
                if (excess >= config.usualLoadExcessPct) {
                    possible += Explanation(
                        ExplanationClass.POSSIBLE, Factor.LOAD,
                        "Je belasting van de zeven dagen ervoor lag %s boven je gebruikelijke week. Een hoge belasting kan prestaties drukken.".format(
                            NL, pct(excess),
                        ),
                    )
                }
            }

            val before = context.morningBefore
            if (before != null && (before.verdict == MorningVerdict.MULTIPLE || before.verdict == MorningVerdict.SINGLE)) {
                val names = before.metrics.filter { it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG }.map { it.metric.label }
                possible += Explanation(
                    ExplanationClass.POSSIBLE, Factor.RECOVERY_BEFORE,
                    "Op de ochtend van deze training %s %s af van je eigen norm%s. Onvolledig herstel kan meespelen.".format(
                        NL, recoveryVerb(before.deviating), recoverySubject(before.deviating, before.judged),
                        if (names.isEmpty()) "" else " (" + names.joinToString(", ") + ")",
                    ),
                )
            }
        }

        if (deviatingRecovery.isNotEmpty()) {
            val (acutePossible, acuteUnknown) = AcuteLoadAssessor.explain(target, deviatingRecovery, context, config)
            possible += acutePossible
            unknown += acuteUnknown
        }

        // ------------------------------------------------ what the app cannot determine
        if (!target.hasStream) {
            unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.DATA,
                "Deze training heeft geen seconde-data, dus efficiëntie, hartslag bij tempo en intervalconsistentie zijn niet te beoordelen.",
            )
        } else {
            if (!target.hasHr) unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.DATA,
                "Er is geen hartslag gemeten, dus efficiëntie en hartslag bij tempo zijn niet te beoordelen.",
            )
            if (target.steadyEf == null && target.sessionType != SessionType.INTERVAL) unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.DATA,
                "Deze training heeft geen bruikbaar stabiel deel (te wisselend tempo, te kort of te heuvelachtig), dus efficiëntie is niet vergeleken.",
            )
            if (target.steadyEf != null && efPool.size < config.minComparables) unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.COMPARABLES,
                "Te weinig stabiele runs met dezelfde hartslag om de efficiëntie te vergelijken (n = %d, minstens %d nodig).".format(
                    NL, efPool.size, config.minComparables,
                ),
            )
            if (steady && hrPool.size < config.minComparables) unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.COMPARABLES,
                "Te weinig stabiele runs op hetzelfde tempo om de hartslag te vergelijken (n = %d, minstens %d nodig).".format(
                    NL, hrPool.size, config.minComparables,
                ),
            )
            if (target.sessionType != SessionType.INTERVAL && target.movingSeconds >= 600 && pacePool.size < config.minComparables) unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.COMPARABLES,
                "Te weinig eerdere trainingen van hetzelfde type en ongeveer dezelfde afstand om het tempo te vergelijken (n = %d, minstens %d nodig).".format(
                    NL, pacePool.size, config.minComparables,
                ),
            )
        }
        if (target.interval != null) {
            if (target.interval.signature == null) {
                unknown += Explanation(
                    ExplanationClass.UNDETERMINED, Factor.INTERVAL_STRUCTURE,
                    "De reps hadden geen herkenbare, gelijke opbouw, dus de app vergelijkt deze training niet met andere intervallen.",
                )
            } else if (intervalPool.size < config.minIntervalComparables) {
                unknown += Explanation(
                    ExplanationClass.UNDETERMINED, Factor.INTERVAL_STRUCTURE,
                    "Te weinig eerdere trainingen met dezelfde intervalopbouw (n = %d, minstens %d nodig).".format(
                        NL, intervalPool.size, config.minIntervalComparables,
                    ),
                )
            }
        }
        if (target.tempC == null) unknown += Explanation(
            ExplanationClass.UNDETERMINED, Factor.TEMPERATURE,
            "Er zijn geen temperatuurgegevens uit het weermodel om deze training te vergelijken (een eventuele meting op het horloge telt niet mee voor vergelijkingen), dus warmte kan niet als verklaring uitgesloten worden.",
        )
        if (performanceDeviation && target.surface != SurfaceClass.TREADMILL &&
            (target.windSpeedKmh == null || target.windFromDeg == null || target.windPaceEffectSecondsPerKm == null)
        ) {
            unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.WIND,
                "Er zijn geen bruikbare windgegevens voor deze training (geen wind in de weergegevens of geen bruikbare route), " +
                    "dus wind kan niet als verklaring gecontroleerd worden.",
            )
        }
        if (!context.recoveryKnown) unknown += Explanation(
            ExplanationClass.UNDETERMINED, Factor.DATA,
            "Er zijn geen herstelmetingen (HRV, rusthartslag, slaap of Body Battery), dus herstel voor en na de training zijn niet te beoordelen.",
        ) else if (context.morningBefore == null && target.date.isBefore(LocalDate.now())) {
            unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.RECOVERY_BEFORE,
                "Er zijn geen herstelmetingen van de ochtend van deze training.",
            )
        }
        if (!context.loadKnown) unknown += Explanation(
            ExplanationClass.UNDETERMINED, Factor.DATA,
            "Er zijn te weinig belastinggegevens van de dagen ervoor om vermoeidheid te beoordelen.",
        )
        if (performanceDeviation && confirmed.isEmpty() && possible.isEmpty()) {
            unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.DATA,
                "De app vindt geen verschil in terrein, ondergrond, temperatuur, wind, belasting of herstel dat de afwijking verklaart.",
            )
        }
        if (deviations.isNotEmpty()) {
            unknown += Explanation(
                ExplanationClass.UNDETERMINED, Factor.DATA,
                "Slaapkwaliteit, stress, voeding, een opkomende verkoudheid of een blessure ziet de app niet in deze cijfers.",
            )
        }

        // The app may only say "nothing to report" when it actually compared something.
        val judged = efPool.size >= config.minComparables || hrPool.size >= config.minComparables ||
            pacePool.size >= config.minComparables || intervalPool.size >= config.minIntervalComparables ||
            recoveryMornings.any { it.hasData }
        val comparable = maxOf(efPool.size, hrPool.size, pacePool.size)
        val headline = when {
            deviations.isNotEmpty() -> "Deze training wijkt af: " + deviations.joinToString(", ") { it.kind.title.replaceFirstChar { c -> c.lowercase() } } + "."
            !judged -> "Deze training is niet te beoordelen: er zijn te weinig gegevens om hem met je gewoonte te vergelijken."
            else -> "Geen sterke afwijking van je gebruikelijke trainingen."
        }
        val scope = when {
            !judged -> "Te weinig vergelijkbare trainingen of metingen om iets te zeggen."
            deviations.isNotEmpty() -> "Vergeleken met %d eerdere trainingen uit je eigen historiek (maximaal %d dagen terug).".format(NL, comparable, config.baselineDays)
            else -> "Vergeleken met %d eerdere trainingen uit je eigen historiek (maximaal %d dagen terug).".format(NL, comparable, config.baselineDays)
        }
        return RunExplanation(
            version = DeviationAlgorithm.VERSION,
            activityId = target.activityId,
            date = target.date,
            name = target.name,
            deviating = deviations.isNotEmpty(),
            judged = judged,
            headline = headline,
            scope = scope,
            deviations = deviations.sortedBy { it.kind.ordinal },
            confirmed = confirmed,
            possible = possible,
            undetermined = unknown,
            baselineFrom = baseline.minOfOrNull { it.date },
            baselineTill = baseline.maxOfOrNull { it.date },
            comparableRuns = comparable,
        )
    }

    /**
     * Explains every eligible run in the last [windowDays] days. Newest first. Runs the app cannot judge are counted
     * with their reason instead of being turned into "normal".
     */
    fun report(
        runs: List<DeviationRun>,
        contexts: Map<Long, DeviationContext> = emptyMap(),
        today: LocalDate,
        windowDays: Int = ExplainConfig().windowDays,
        config: ExplainConfig = ExplainConfig(),
    ): DeviationReport {
        val from = today.minusDays(windowDays - 1L)
        val inWindow = runs.filter { it.eligible && !it.date.isBefore(from) && !it.date.isAfter(today) }
        val explained = inWindow.map { explain(it, runs, contexts[it.activityId] ?: DeviationContext(), config) }
        val deviating = explained.filter { it.deviating }.sortedByDescending { it.date }
        val notJudged = explained.filter { !it.judged }.groupingBy { it.undetermined.firstOrNull()?.text ?: "onbekend" }.eachCount()
        return DeviationReport(
            version = DeviationAlgorithm.VERSION,
            today = today,
            windowDays = windowDays,
            runsInWindow = inWindow.size,
            deviatingRuns = deviating.size,
            withConfirmed = deviating.count { it.confirmed.isNotEmpty() },
            possibleOnly = deviating.count { it.confirmed.isEmpty() && it.possible.isNotEmpty() },
            unexplained = deviating.count { it.confirmed.isEmpty() && it.possible.isEmpty() },
            runs = deviating,
            notJudged = notJudged,
            normalRuns = explained.count { it.judged && !it.deviating },
        )
    }

    // ------------------------------------------------------------------ terrain checks

    /** Enough permission- and quality-confirmed GAP-EF values on the target and the comparison runs. */
    private fun gapEfAvailable(target: DeviationRun, efPool: List<DeviationRun>): Boolean =
        target.terrainConfirmable && target.steadyEfGap != null &&
            efPool.count { it.terrainConfirmable && it.steadyEfGap != null } >= 3

    /** Enough permission- and quality-confirmed GAP values on the target and the comparison runs. */
    private fun gapPaceAvailable(target: DeviationRun, pacePool: List<DeviationRun>): Boolean =
        target.terrainConfirmable && target.gapSpeed != null &&
            pacePool.count { it.terrainConfirmable && it.gapSpeed != null } >= 3

    /** True when the EF deviation disappears once the hills are corrected, using only eligible runs. */
    private fun gapEfNormal(target: DeviationRun, efPool: List<DeviationRun>, c: ExplainConfig): Boolean {
        val own = target.steadyEfGap ?: return false
        val eligible = efPool.filter { it.terrainConfirmable }
        val ref = median(eligible.mapNotNull { it.steadyEfGap }) ?: return false
        if (ref <= 0) return false
        return abs((own - ref) / ref * 100.0) < c.efMeaningfulPct
    }

    /** True when the pace deviation disappears once the hills are corrected, with the same eligibility as EF. */
    private fun gapPaceNormal(target: DeviationRun, pacePool: List<DeviationRun>, c: ExplainConfig): Boolean {
        val own = target.gapSpeed ?: return false
        val eligible = pacePool.filter { it.terrainConfirmable }
        val ref = median(eligible.mapNotNull { it.gapSpeed }) ?: return false
        if (ref <= 0) return false
        return abs((own - ref) / ref * 100.0) < c.paceMeaningfulPct
    }

    private fun comparableDistance(b: DeviationRun, target: DeviationRun): Boolean {
        if (b.distanceMeters <= 0 || target.distanceMeters <= 0) return false
        val ratio = b.distanceMeters / target.distanceMeters
        return ratio in 0.8..1.25
    }

    private fun speedClose(a: Double?, b: Double?, maxGapPct: Double): Boolean {
        if (a == null || b == null || b <= 0) return false
        return abs(a - b) / b * 100.0 <= maxGapPct
    }

    // ------------------------------------------------------------------ small helpers

    private fun <T> dominant(values: List<T>): T? =
        values.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<T, Int>> { it.value }.thenBy { it.key.toString() })
            .firstOrNull()?.key

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    private fun pct(value: Double): String = Format.percent(value, 1)
    private fun pp(value: Double): String = Format.decimal(value, 1)
    private fun bpm(value: Double): String = Format.decimal(value, 1)
    private fun m(value: Double): String = Format.decimal(value, 0)
    private fun t(value: Double): String = Format.decimal(value, 0)
    private fun mins(value: Double): String = Format.decimal(value, 0)

    /** "1 van de 4 herstelwaarden" / "2 van de 4 herstelwaarden", with the matching verb, so one value reads as Dutch. */
    private fun recoverySubject(deviating: Int, judged: Int): String = "$deviating van de $judged herstelwaarden"

    private fun recoveryVerb(deviating: Int): String = if (deviating == 1) "wijkt" else "wijken"

    private val NL_DATE = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("nl-BE"))

    private fun recoveryDeviationText(target: DeviationRun, mornings: List<MorningAfter>): String {
        val singleNext = mornings.size == 1 && mornings.first().morning == target.date.plusDays(1)
        val body = if (singleNext) {
            val m = mornings.first()
            val names = recoveryNames(m)
            "%s %s de ochtend erna af van je eigen norm%s.".format(
                NL, recoverySubject(m.deviating, m.judged), recoveryVerb(m.deviating),
                if (names.isEmpty()) "" else " (" + names.joinToString(", ") + ")",
            )
        } else {
            mornings.joinToString(" ") { m ->
                val names = recoveryNames(m)
                val whenText = if (m.morning == target.date.plusDays(1)) "de ochtend erna"
                else "op de ochtend van ${m.morning.format(NL_DATE)}"
                val sentence = if (m.morning == target.date.plusDays(1)) {
                    "${recoverySubject(m.deviating, m.judged)} ${recoveryVerb(m.deviating)} $whenText af van je eigen norm%s."
                } else {
                    "Op de ochtend van ${m.morning.format(NL_DATE)} ${recoveryVerb(m.deviating)} " +
                        "${recoverySubject(m.deviating, m.judged)} af van je eigen norm%s."
                }
                sentence.format(NL, if (names.isEmpty()) "" else " (" + names.joinToString(", ") + ")")
            }
        }
        val hasBattery = mornings.any { m ->
            m.metrics.any {
                (it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG) &&
                    it.metric == ResponseMetric.BODY_BATTERY
            }
        }
        return if (hasBattery) {
            body + " Body Battery is een samengestelde Garmin-score (onder meer HRV, slaap en stress) en telt niet als extra onafhankelijk bewijs."
        } else body
    }

    private fun recoveryNames(m: MorningAfter): List<String> =
        m.metrics.filter { it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG }.map { it.metric.label }

    /** EF in metres per heartbeat, the unit the Prestaties page shows. */
    private fun efNum(value: Double): String = Format.efMetres(value, 2)

    private fun pace(speed: Double): String {
        if (speed <= 0) return "-"
        val seconds = (1000.0 / speed).toInt()
        return "%d:%02d".format(NL, seconds / 60, seconds % 60)
    }
}
