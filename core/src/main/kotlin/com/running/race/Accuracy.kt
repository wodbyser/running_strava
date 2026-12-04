package com.running.race

import com.running.strava.analysis.RacePredictor
import kotlin.math.abs
import kotlin.math.ln

/** What the app predicted for one past race, using only anchors and a model fitted before the race day (walk-forward, design 2.4). */
data class RaceOutcome(
    val race: RaceRun,
    val trail: Boolean,
    val predictedSeconds: Double?,
    val anchorCount: Int,
    /** (actual - predicted) / predicted in %: positive = slower than predicted. */
    val errorPct: Double?,
    val baselineSeconds: Double?,
    val baselineErrorPct: Double?,
    /** The model that was chosen with only the races before this one (race-v4). */
    val model: RaceModel? = null,
) {
    val actualSeconds: Double get() = race.movingSeconds.toDouble()
}

data class AccuracySummary(
    val n: Int,
    val enough: Boolean,
    val needed: Int,
    val medianErrorPct: Double?,
    val minErrorPct: Double?,
    val maxErrorPct: Double?,
    /** Trimmed edges of the own errors used for the range: the [trimPct] percentile and its mirror (race-v3). */
    val rangeLowPct: Double?,
    val rangeHighPct: Double?,
    val trimPct: Double,
    /** Mean absolute errors on the races where the one-anchor baseline exists as well. */
    val nCompared: Int,
    val mainMaePct: Double?,
    val baselineMaePct: Double?,
    val closer: String?,
)

/** Where a distance's range comes from (race-v4). */
enum class RangeBasis(val text: String) {
    OWN_ERRORS("je eigen fouten bij vergelijkbare afstanden"),
    OWN_ERRORS_WIDENED("je eigen fouten, verbreed voor deze afstand"),
    ANCHOR_SPREAD("alleen de spreiding van je ankers"),
}

/** A distance-specific range and how it was made. */
data class DistanceRange(
    val lowSeconds: Double,
    val highSeconds: Double,
    val basis: RangeBasis,
    /** Number of own errors behind the range (0 for the anchor spread). */
    val n: Int,
)

object Accuracy {
    /** Every marked race, newest last. Trail races are listed without a prediction. */
    fun outcomes(runs: List<RaceRun>, windowDays: Int, maxHr: Int?, cfg: RaceConfig = RaceConfig.DEFAULT): List<RaceOutcome> {
        val races = Races.list(runs)
        return races.map { race ->
            if (Races.isTrail(race)) return@map RaceOutcome(race, true, null, 0, null, null, null)
            val anchors = Anchors.collect(runs, race.date, windowDays, maxHr)
            val model = RaceModelFitter.choose(runs, race.date, windowDays, maxHr, cfg).model
            val p = Prediction.predict(race.distanceMeters, anchors, model)
            val actual = race.movingSeconds.toDouble()
            val err = p?.let { (actual - it.rawSeconds) / it.rawSeconds * 100 }
            val last = races.lastOrNull { it.date.isBefore(race.date) && !Races.isTrail(it) }
            val ratio = last?.let { race.distanceMeters / it.distanceMeters }
            val base = if (last != null && ratio != null && ratio in RacePredictor.MIN_RATIO..RacePredictor.MAX_RATIO) {
                RacePredictor.riegel(last.movingSeconds.toDouble(), last.distanceMeters, race.distanceMeters)
            } else null
            RaceOutcome(race, false, p?.rawSeconds, p?.anchors?.size ?: 0, err, base, base?.let { (actual - it) / it * 100 }, model)
        }
    }

    fun summary(outcomes: List<RaceOutcome>, cfg: RaceConfig = RaceConfig.DEFAULT): AccuracySummary {
        val errors = outcomes.mapNotNull { it.errorPct }
        val both = outcomes.filter { it.errorPct != null && it.baselineErrorPct != null }
        val main = both.takeIf { it.isNotEmpty() }?.map { abs(it.errorPct!!) }?.average()
        val base = both.takeIf { it.isNotEmpty() }?.map { abs(it.baselineErrorPct!!) }?.average()
        val enough = errors.size >= cfg.minOwnErrorRaces
        val trim = cfg.rangeTrimPct.coerceIn(0.0, 49.0) / 100
        return AccuracySummary(
            errors.size, enough, cfg.minOwnErrorRaces,
            com.running.load.LoadStats.median(errors), errors.minOrNull(), errors.maxOrNull(),
            com.running.load.LoadStats.percentile(errors, trim), com.running.load.LoadStats.percentile(errors, 1 - trim), cfg.rangeTrimPct,
            both.size, main, base,
            if (main == null || base == null) null else if (main <= base) "main" else "baseline",
        )
    }

    /**
     * A range for one target distance (race-v4). The own walk-forward errors are used per distance band, so a 10 km and a marathon no
     * longer get the same margin. With fewer than [RaceConfig.minBandErrors] comparable races the band is widened for the distance gap;
     * with fewer than [RaceConfig.minOwnErrorRaces] errors in total the anchor spread is the only basis. The prediction is always inside.
     */
    fun distanceRange(
        targetMeters: Double,
        predictionSeconds: Double,
        outcomes: List<RaceOutcome>,
        anchors: List<RaceAnchor>,
        cfg: RaceConfig = RaceConfig.DEFAULT,
        model: RaceModel = RaceModel(),
    ): DistanceRange? {
        val all = outcomes.mapNotNull { o -> o.errorPct?.let { o.race.distanceMeters to it } }
        if (all.size >= cfg.minOwnErrorRaces) {
            val comparable = all.filter { (d, _) ->
                d > 0 && (targetMeters / d) in (1 / cfg.rangeBandRatio)..cfg.rangeBandRatio
            }
            val useComparable = comparable.size >= cfg.minBandErrors
            val band = if (useComparable) comparable else all
            val trim = cfg.rangeTrimPct.coerceIn(0.0, 49.0) / 100
            val lowPct = com.running.load.LoadStats.percentile(band.map { it.second }, trim) ?: return null
            val highPct = com.running.load.LoadStats.percentile(band.map { it.second }, 1 - trim) ?: return null
            val gap = if (useComparable) 0.0 else medianDistanceGap(targetMeters, band.map { it.first })
            val extra = cfg.rangeWidenPctPerDoubling * gap
            val low = predictionSeconds * (1 + (lowPct - extra) / 100)
            val high = predictionSeconds * (1 + (highPct + extra) / 100)
            return DistanceRange(
                minOf(low, predictionSeconds), maxOf(high, predictionSeconds),
                if (useComparable) RangeBasis.OWN_ERRORS else RangeBasis.OWN_ERRORS_WIDENED, band.size,
            )
        }
        val usable = anchors.filter {
            it.distanceMeters > 0 && it.seconds >= RacePredictor.MIN_VALID_SECONDS && it.seconds <= RacePredictor.MAX_VALID_SECONDS &&
                (targetMeters / it.distanceMeters) in RacePredictor.MIN_RATIO..RacePredictor.MAX_RATIO
        }
        if (usable.size < RacePredictor.MIN_ANCHORS) return null
        // The spread uses the same exponent as the prediction, so both describe the same model.
        val predictions = usable.map { RacePredictor.riegel(it.seconds, it.distanceMeters, targetMeters, model.exponent) }
        return DistanceRange(
            minOf(predictions.min(), predictionSeconds), maxOf(predictions.max(), predictionSeconds), RangeBasis.ANCHOR_SPREAD, 0,
        )
    }

    /** log2 of the distance gap between the target and the median distance of the errors, in doublings. */
    private fun medianDistanceGap(targetMeters: Double, distances: List<Double>): Double {
        if (distances.isEmpty() || targetMeters <= 0) return 0.0
        val median = com.running.load.LoadStats.median(distances) ?: return 0.0
        if (median <= 0) return 0.0
        return abs(ln(targetMeters / median)) / ln(2.0)
    }
}
