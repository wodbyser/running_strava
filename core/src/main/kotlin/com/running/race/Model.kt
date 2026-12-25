package com.running.race

import com.running.strava.analysis.Format
import com.running.strava.analysis.RacePredictor
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Which model produced a prediction (race-v4). The point estimate is the median of the single-anchor Riegel predictions; this says
 * whether recent anchors weighed more and whether the exponent is the personal fit or the standard 1.06.
 */
data class RaceModel(
    val exponent: Double = RacePredictor.RIEGEL_EXPONENT,
    val weighting: RacePredictor.Weighting = RacePredictor.Weighting.PLAIN,
    val personal: Boolean = false,
    val timeConstantDays: Double = 42.0,
) {
    val label: String
        get() = when {
            personal -> "persoonlijk gekalibreerd"
            weighting == RacePredictor.Weighting.RECENCY -> "recentere ankers wegen zwaarder"
            else -> "standaard Riegel (1,06)"
        }

    val exponentText: String get() = Format.decimal(exponent, 3)

    val predictor: RacePredictor.Model get() = RacePredictor.Model(exponent, weighting, timeConstantDays)

    companion object {
        val DEFAULT = RaceModel()
    }
}

/** Mean and median error of one candidate model on the walk-forward races. */
data class ModelScore(val n: Int, val maePct: Double?, val medianErrorPct: Double?) {
    companion object {
        val EMPTY = ModelScore(0, null, null)
    }
}

/**
 * The model chosen for [RaceModelFitter.asOf] and the walk-forward comparison behind it. The comparison predicts every past road race
 * from anchors and races dated before that race only, so it is a real out-of-sample check and not an in-sample fit.
 */
data class ModelChoice(
    val model: RaceModel,
    val races: Int,
    val plainFixed: ModelScore,
    val recencyFixed: ModelScore,
    val plainPersonal: ModelScore,
    val recencyPersonal: ModelScore,
    val personalPairs: Int,
    val personalRaces: Int,
    val personalEnough: Boolean,
    /** The exponent that was fitted for today (1.06 when the profile is too thin). */
    val personalExponent: Double,
    /** Minimum number of road races the fit needs, for the text on the page. */
    val minPersonalRaces: Int,
) {
    val enough: Boolean get() = races > 0 && plainFixed.n > 0

    /** Share by which the recency weighting beats the plain median (positive = better), or null when there is nothing to compare. */
    val recencyGainPct: Double?
        get() {
            val a = plainFixed.maePct ?: return null
            val b = recencyFixed.maePct ?: return null
            return if (a <= 0.0) null else (a - b) / a * 100
        }

    /** Share by which the personal exponent beats the fixed 1.06 with the chosen weighting (positive = better). */
    val personalGainPct: Double?
        get() {
            val base = if (model.weighting == RacePredictor.Weighting.RECENCY) recencyFixed else plainFixed
            val cand = if (model.weighting == RacePredictor.Weighting.RECENCY) recencyPersonal else plainPersonal
            val a = base.maePct ?: return null
            val b = cand.maePct ?: return null
            return if (a <= 0.0) null else (a - b) / a * 100
        }
}

/**
 * Fits and chooses the race model (race-v4). Nothing is fitted in-sample: the personal exponent and the weighting are chosen by
 * walk-forward comparison on the runner's own road races. A more complex model is only used when it was actually better.
 */
object RaceModelFitter {

    /** The model to use for a prediction on [asOf], with the walk-forward comparison that selected it. */
    fun choose(
        runs: List<RaceRun>,
        asOf: LocalDate,
        windowDays: Int,
        maxHr: Int?,
        cfg: RaceConfig = RaceConfig.DEFAULT,
    ): ModelChoice {
        val races = Races.list(runs).filter { it.date.isBefore(asOf) && !Races.isTrail(it) }
        val errors = HashMap<Candidate, MutableList<Double>>()
        Candidate.entries.forEach { errors[it] = ArrayList() }

        races.forEach { race ->
            val anchors = Anchors.collect(runs, race.date, windowDays, maxHr)
            val fit = exponent(runs, race.date, cfg)
            for (candidate in Candidate.entries) {
                val model = RaceModel(
                    exponent = if (candidate.personal && fit.enough) fit.exponent else RacePredictor.RIEGEL_EXPONENT,
                    weighting = if (candidate.recency) RacePredictor.Weighting.RECENCY else RacePredictor.Weighting.PLAIN,
                    personal = candidate.personal && fit.enough,
                    timeConstantDays = cfg.recencyTimeConstantDays,
                )
                val p = Prediction.predict(race.distanceMeters, anchors, model) ?: continue
                errors.getValue(candidate) += (race.movingSeconds - p.rawSeconds) / p.rawSeconds * 100
            }
        }

        val scores = Candidate.entries.associateWith { score(errors.getValue(it)) }
        val currentFit = exponent(runs, asOf, cfg)
        val enough = scores.getValue(Candidate.PLAIN_FIXED).n >= cfg.minModelRaces
        val recency = enough && better(scores.getValue(Candidate.RECENCY_FIXED), scores.getValue(Candidate.PLAIN_FIXED), 0.0)
        val base = scores.getValue(if (recency) Candidate.RECENCY_FIXED else Candidate.PLAIN_FIXED)
        val personalCandidate = if (recency) Candidate.RECENCY_PERSONAL else Candidate.PLAIN_PERSONAL
        val personal = enough && currentFit.enough && currentFit.exponent > RacePredictor.RIEGEL_EXPONENT + 1e-9 &&
            better(scores.getValue(personalCandidate), base, cfg.personalGainPct)
        return ModelChoice(
            model = RaceModel(
                exponent = if (personal) currentFit.exponent else RacePredictor.RIEGEL_EXPONENT,
                weighting = if (recency) RacePredictor.Weighting.RECENCY else RacePredictor.Weighting.PLAIN,
                personal = personal,
                timeConstantDays = cfg.recencyTimeConstantDays,
            ),
            races = scores.getValue(Candidate.PLAIN_FIXED).n,
            plainFixed = scores.getValue(Candidate.PLAIN_FIXED),
            recencyFixed = scores.getValue(Candidate.RECENCY_FIXED),
            plainPersonal = scores.getValue(Candidate.PLAIN_PERSONAL),
            recencyPersonal = scores.getValue(Candidate.RECENCY_PERSONAL),
            personalPairs = currentFit.pairs,
            personalRaces = currentFit.races,
            personalEnough = currentFit.enough,
            personalExponent = currentFit.exponent,
            minPersonalRaces = cfg.minPersonalRaces,
        )
    }

    /** A personal exponent fitted on the road races before [asOf], shrunk towards 1.06 and kept inside 1.06-1.12. */
    fun exponent(runs: List<RaceRun>, asOf: LocalDate, cfg: RaceConfig = RaceConfig.DEFAULT): ExponentFit {
        val from = asOf.minusDays(cfg.exponentProfileDays.toLong())
        val races = Races.list(runs).filter {
            it.date.isBefore(asOf) && !it.date.isBefore(from) && !Races.isTrail(it) &&
                it.distanceMeters >= 3000.0 && it.distanceMeters <= 50_000.0 && it.movingSeconds > 0
        }
        val slopes = ArrayList<Pair<Double, Double>>()
        var min = Double.MAX_VALUE
        var max = 0.0
        for (i in races.indices) for (j in i + 1 until races.size) {
            val a = races[i]
            val b = races[j]
            val short = if (a.distanceMeters <= b.distanceMeters) a else b
            val long = if (a.distanceMeters <= b.distanceMeters) b else a
            val ratio = long.distanceMeters / short.distanceMeters
            if (ratio < 1.5) continue
            val slope = ln(long.movingSeconds.toDouble() / short.movingSeconds) / ln(ratio)
            val weight = sqrt(
                exp(-ChronoUnit.DAYS.between(a.date, asOf).toDouble() / cfg.exponentTimeConstantDays) *
                    exp(-ChronoUnit.DAYS.between(b.date, asOf).toDouble() / cfg.exponentTimeConstantDays),
            )
            slopes += slope to weight
            min = minOf(min, short.distanceMeters)
            max = maxOf(max, long.distanceMeters)
        }
        val span = if (max > 0.0) max / min else 1.0
        if (slopes.size < cfg.minExponentPairs || races.size < cfg.minPersonalRaces || span < cfg.minExponentSpan) {
            return ExponentFit(RacePredictor.RIEGEL_EXPONENT, slopes.size, races.size, span, false)
        }
        val raw = RacePredictor.weightedMedian(slopes.map { it.first }, slopes.map { it.second })
        val shrunk = RacePredictor.RIEGEL_EXPONENT + (raw - RacePredictor.RIEGEL_EXPONENT) * slopes.size / (slopes.size + cfg.exponentShrinkPairs)
        return ExponentFit(shrunk.coerceIn(1.06, 1.12), slopes.size, races.size, span, true)
    }

    private fun score(errors: List<Double>): ModelScore {
        if (errors.isEmpty()) return ModelScore.EMPTY
        return ModelScore(
            errors.size,
            errors.sumOf { abs(it) } / errors.size,
            com.running.load.LoadStats.median(errors),
        )
    }

    /** True when [candidate] is at least [gainPct] percent better than [base]. */
    private fun better(candidate: ModelScore, base: ModelScore, gainPct: Double): Boolean {
        val b = base.maePct ?: return false
        val c = candidate.maePct ?: return false
        if (candidate.n != base.n || base.n == 0) return false
        return c < b * (1 - gainPct / 100)
    }

    private enum class Candidate(val recency: Boolean, val personal: Boolean) {
        PLAIN_FIXED(false, false),
        RECENCY_FIXED(true, false),
        PLAIN_PERSONAL(false, true),
        RECENCY_PERSONAL(true, true),
    }
}

/** Result of [RaceModelFitter.exponent]. [enough] is false when the race profile is too short or too narrow. */
data class ExponentFit(
    val exponent: Double,
    val pairs: Int,
    val races: Int,
    val span: Double,
    val enough: Boolean,
)
