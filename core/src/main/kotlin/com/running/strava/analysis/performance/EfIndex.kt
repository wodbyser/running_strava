package com.running.strava.analysis.performance

import com.running.evidence.Conclusions
import com.running.evidence.Evidence
import com.running.evidence.EvidenceStats
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.EfficiencyFactor
import com.running.strava.analysis.terrain.Terrain
import java.time.LocalDate
import java.time.YearMonth

enum class Stratum(val text: String) {
    ZONE_1_2("zone 1-2"),
    ZONE_3("zone 3"),
    ZONE_4_PLUS("zone 4 en hoger"),
    ;

    companion object {
        fun of(avgHr: Double, set: HrZoneSet): Stratum = when (set.zoneOf(Math.round(avgHr).toInt())) {
            1, 2 -> ZONE_1_2
            3 -> ZONE_3
            else -> ZONE_4_PLUS
        }
    }
}

/** Result of the steady window of one run (#16). Distances and times are those of the window W. */
data class EfRun(
    val activityId: Long,
    val date: LocalDate,
    val distanceMeters: Double,
    val seconds: Double,
    val avgHr: Double,
    val ef: Double,
    val efGap: Double?,
    val tempC: Double?,
    val elevationPerKm: Double,
    /** Shared elevation assessment of the run; null when it was not assessed (old cached or test data). */
    val elevationAssessment: ElevationAssessment? = null,
    /** Flat-equivalent distance behind [efGap] (Σ distance × factor) for pooling across runs. */
    val gapDistanceMeters: Double? = null,
    /** Terrain class of the run; mixed classes in one comparison never drive GAP-EF. */
    val surface: Terrain = Terrain.UNKNOWN,
) {
    val avgSpeed: Double get() = distanceMeters / seconds
    val windowMinutes: Double get() = seconds / 60
}

data class EfTrend(
    val stratum: Stratum,
    val windowDays: Int,
    val nA: Int,
    val nB: Int,
    val pooledA: Double?,
    val pooledB: Double?,
    val medianEfA: Double?,
    val medianEfB: Double?,
    val medianSpeedA: Double?,
    val medianSpeedB: Double?,
    val medianHrA: Double?,
    val medianHrB: Double?,
    val tempA: Double?,
    val tempB: Double?,
    val medianElevA: Double?,
    val medianElevB: Double?,
    val changePct: Double?,
    val status: EfVerdict.Status,
    /** The verdict was limited to UNCERTAIN because the temperature differed too much between the windows. */
    val tempCapped: Boolean,
    val evidence: Evidence = Evidence.INSUFFICIENT,
    val effectG: Double? = null,
    val pValue: Double? = null,
    /** Holm-adjusted p-value over the EF-trend family shown together on the performance page. */
    val pAdjusted: Double? = null,
    /** True when an equivalence test shows the change stays inside ±the practical band. */
    val equivalent: Boolean = false,
    /** Metric selected for the whole cohort by [TerrainComparison]. */
    val metric: ComparisonMetric = ComparisonMetric.ORDINARY_EF,
    val fallbackReason: String? = TerrainComparison.FEATURE_OFF,
    /** Some observations have usable GAP data and some do not. Never a reason to mix metrics in the test. */
    val mixedAvailability: Boolean = false,
    val eligibleGapA: Int = 0,
    val eligibleGapB: Int = 0,
    val eligibleOrdinaryA: Int = 0,
    val eligibleOrdinaryB: Int = 0,
    /** Terrain class this comparison is restricted to; ROAD/TRAIL/MIXED/UNKNOWN are never mixed. */
    val cohort: Terrain? = null,
    /** Runs of another terrain class that did not take part in this comparison. */
    val excludedOtherTerrain: Int = 0,
) {
    val direction: Direction get() = when (status) {
        EfVerdict.Status.IMPROVED -> Direction.HIGHER
        EfVerdict.Status.DECLINED -> Direction.LOWER
        EfVerdict.Status.BELOW_THRESHOLD -> Direction.BELOW_THRESHOLD
        EfVerdict.Status.STABLE -> Direction.STABLE
        EfVerdict.Status.UNCERTAIN -> Direction.UNCERTAIN
        EfVerdict.Status.INSUFFICIENT_DATA -> Direction.INSUFFICIENT
    }
}

data class EfMonth(val month: String, val stratum: Stratum, val medianEf: Double?, val runs: Int)

/** #16 aerobic efficiency index and #17 trends: EF of the steady window, compared inside one HR stratum only. */
object EfIndex {

    private fun ordinarySample(r: EfRun) = EfficiencyFactor.Sample(r.distanceMeters, r.seconds, r.avgHr)

    /** The GAP sample uses the same GAP-EF value; the equivalent distance is only for pooling across runs. */
    private fun gapSample(r: EfRun): EfficiencyFactor.Sample? {
        val gap = r.efGap ?: return null
        val gapDistance = r.gapDistanceMeters ?: (gap * r.avgHr * r.seconds).takeIf { it > 0 } ?: return null
        return EfficiencyFactor.Sample(gapDistance, r.seconds, r.avgHr)
    }

    private fun pooled(runs: List<EfRun>, metric: ComparisonMetric = ComparisonMetric.ORDINARY_EF): Double? =
        when (metric) {
            ComparisonMetric.ORDINARY_EF -> EfficiencyFactor.pooled(runs.map(::ordinarySample))
            ComparisonMetric.GAP_EF -> EfficiencyFactor.pooled(runs.mapNotNull(::gapSample))
        }

    private fun values(runs: List<EfRun>, metric: ComparisonMetric): List<Double> =
        when (metric) {
            ComparisonMetric.ORDINARY_EF -> runs.map { it.ef }
            ComparisonMetric.GAP_EF -> runs.mapNotNull { it.efGap }
        }

    /** Runs of [stratum] whose date is in (today - [fromDaysBack], today - [toDaysBack]]. */
    private fun window(runs: List<Pair<EfRun, Stratum>>, stratum: Stratum, today: LocalDate, fromDaysBack: Long, toDaysBack: Long) =
        runs.filter { (r, s) -> s == stratum && r.date.isAfter(today.minusDays(fromDaysBack)) && !r.date.isAfter(today.minusDays(toDaysBack)) }
            .map { it.first }

    fun trend(
        runs: List<Pair<EfRun, Stratum>>,
        stratum: Stratum,
        today: LocalDate,
        windowDays: Int,
        config: PerformanceConfig = PerformanceConfig.DEFAULT,
        terrainAware: Boolean = false,
    ): EfTrend {
        val allA = window(runs, stratum, today, windowDays * 2L, windowDays.toLong())
        val allB = window(runs, stratum, today, windowDays.toLong(), 0)
        // Compare like with like: one terrain class per trend. The most recent window decides which class, so a
        // switch from road to trail shows the trail trend; runs from another class never mix into the comparison.
        val cohort = com.running.strava.analysis.terrain.TerrainCohort.dominant(
            (if (allB.isNotEmpty()) allB else allA).map { it.surface },
        )
        val a = if (cohort == null) allA else allA.filter { it.surface == cohort }
        val b = if (cohort == null) allB else allB.filter { it.surface == cohort }
        val excludedOther = (allA.size + allB.size) - (a.size + b.size)
        val obsA = a.map { MetricObservation(it.ef, it.efGap, it.elevationAssessment, it.surface) }
        val obsB = b.map { MetricObservation(it.ef, it.efGap, it.elevationAssessment, it.surface) }
        // One metric for both windows of this comparison: never EF in one and GAP-EF in the other.
        val selection = TerrainComparison.select(obsA + obsB, terrainAware)
        val metric = selection.metric
        val verdict = EfVerdict.evaluate(pooled(a, metric), pooled(b, metric), values(a, metric), values(b, metric), config.minRunsTrend)
        val tA = Stats.median(a.mapNotNull { it.tempC })
        val tB = Stats.median(b.mapNotNull { it.tempC })
        val capped = tA != null && tB != null && kotlin.math.abs(tA - tB) > config.maxTempGapC &&
            (verdict.status == EfVerdict.Status.IMPROVED || verdict.status == EfVerdict.Status.DECLINED)
        val eligibleGapA = a.count { it.elevationAssessment?.gapCompatible == true && it.efGap != null }
        val eligibleGapB = b.count { it.elevationAssessment?.gapCompatible == true && it.efGap != null }
        return EfTrend(
            stratum = stratum, windowDays = windowDays, nA = a.size, nB = b.size,
            pooledA = pooled(a, metric), pooledB = pooled(b, metric),
            medianEfA = Stats.median(values(a, metric)), medianEfB = Stats.median(values(b, metric)),
            medianSpeedA = Stats.median(a.map { it.avgSpeed }), medianSpeedB = Stats.median(b.map { it.avgSpeed }),
            medianHrA = Stats.median(a.map { it.avgHr }), medianHrB = Stats.median(b.map { it.avgHr }),
            tempA = tA, tempB = tB,
            medianElevA = Stats.median(a.map { it.elevationPerKm }), medianElevB = Stats.median(b.map { it.elevationPerKm }),
            changePct = verdict.changePct,
            status = if (capped) EfVerdict.Status.UNCERTAIN else verdict.status,
            tempCapped = capped,
            evidence = if (capped) Evidence.INDICATION else verdict.evidence,
            effectG = verdict.effectG,
            pValue = verdict.pValue,
            equivalent = !capped && verdict.equivalent,
            metric = metric,
            fallbackReason = selection.fallbackReason,
            mixedAvailability = selection.mixedAvailability,
            eligibleGapA = eligibleGapA,
            eligibleGapB = eligibleGapB,
            eligibleOrdinaryA = a.size,
            eligibleOrdinaryB = b.size,
            cohort = cohort,
            excludedOtherTerrain = excludedOther,
        )
    }

    /**
     * Correct a family of EF trends together with Holm ([EvidenceStats.holm]) and reclassify each verdict with the
     * one evidence rule ([Conclusions.afterHolm]). The caller decides which trends are one family: all EF comparisons
     * shown together on the performance page. The point estimate, effect size and raw p-value stay as they were;
     * only a significance-based class (and the status derived from it) that does not survive the correction is lowered.
     */
    fun correct(trends: List<EfTrend>): List<EfTrend> {
        val adjusted = EvidenceStats.holm(trends.map { it.pValue })
        return trends.mapIndexed { i, t ->
            val pAdj = adjusted[i]
            val evidence = Conclusions.afterHolm(t.evidence, t.pValue, pAdj)
            val status = when {
                evidence == t.evidence -> t.status
                t.tempCapped -> t.status
                evidence == Evidence.INDICATION && (t.status == EfVerdict.Status.IMPROVED || t.status == EfVerdict.Status.DECLINED) ->
                    EfVerdict.Status.UNCERTAIN
                evidence == Evidence.NO_DIFFERENCE && t.status == EfVerdict.Status.BELOW_THRESHOLD ->
                    EfVerdict.Status.STABLE
                else -> t.status
            }
            t.copy(status = status, evidence = evidence, pAdjusted = pAdj)
        }
    }

    fun monthly(runs: List<Pair<EfRun, Stratum>>): List<EfMonth> =
        runs.groupBy { YearMonth.from(it.first.date) to it.second }
            .toSortedMap(compareBy({ it.first }, { it.second.ordinal }))
            .map { (key, list) -> EfMonth(key.first.toString(), key.second, Stats.median(list.map { it.first.ef }), list.size) }
}

/** #21: four slow indicators side by side. A way of presenting, not a score: no number, no weights (rule 6). */
object FitnessView {
    enum class Favourable { WHEN_HIGHER, WHEN_LOWER }

    data class Indicator(
        val key: String,
        val title: String,
        val direction: Direction,
        val favourable: Favourable,
        val meaning: String,
        val nA: Int,
        val nB: Int,
        val detail: String,
    ) {
        /** True favourable, false unfavourable, null when there is no direction. */
        val isFavourable: Boolean? get() = when (direction) {
            Direction.HIGHER -> favourable == Favourable.WHEN_HIGHER
            Direction.LOWER -> favourable == Favourable.WHEN_LOWER
            else -> null
        }
    }

    data class Summary(
        val indicators: List<Indicator>,
        val favourable: Int,
        val unfavourable: Int,
        val stable: Int,
        /** Measured differences under the practical threshold: neither favourable nor unfavourable. */
        val belowThreshold: Int,
        val uncertain: Int,
        val insufficient: Int,
        val hasSummary: Boolean,
        val text: String,
    )

    const val MIN_INDICATORS = 2

    fun summarize(indicators: List<Indicator>): Summary {
        val fav = indicators.count { it.isFavourable == true }
        val unfav = indicators.count { it.isFavourable == false }
        val stable = indicators.count { it.direction == Direction.STABLE }
        val small = indicators.count { it.direction == Direction.BELOW_THRESHOLD }
        val uncertain = indicators.count { it.direction == Direction.UNCERTAIN }
        val insufficient = indicators.count { it.direction == Direction.INSUFFICIENT }
        val withVerdict = indicators.size - insufficient
        val has = withVerdict >= MIN_INDICATORS
        val text = if (has) {
            "Van ${indicators.size} indicatoren: $fav in gunstige richting, $unfav in ongunstige richting, $stable zonder " +
                "verschil, $small met een klein verschil onder de drempel, $uncertain met een indicatie, $insufficient met " +
                "onvoldoende data."
        } else {
            "Onvoldoende data voor een samenvatting (minstens $MIN_INDICATORS indicatoren met een oordeel nodig, nu $withVerdict)."
        }
        return Summary(indicators, fav, unfav, stable, small, uncertain, insufficient, has, text)
    }
}
