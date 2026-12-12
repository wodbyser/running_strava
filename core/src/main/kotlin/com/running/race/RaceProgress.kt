package com.running.race

import com.running.load.LoadStats
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Where the points behind [GoalEvolution] come from. */
enum class EvolutionSource {
    FROZEN,
    WALK_FORWARD,
}

/** Whether the prediction for one distance got faster, stayed the same or got slower. */
enum class EvolutionVerdict {
    FASTER,
    STABLE,
    SLOWER,
    TOO_SHORT,
    NO_DATA,
}

data class EvolutionPoint(val date: LocalDate, val seconds: Double)

/**
 * The evolution of the prediction for one goal distance (improvement plan 2.6). The frozen daily predictions are used
 * when there are enough of them, otherwise the weekly walk-forward series. A verdict is only given when the change is
 * larger than [RaceReadiness.TREND_LIMIT_PCT], the same limit the fitness block uses, so a few days of noise never
 * becomes "you improved".
 */
data class GoalEvolution(
    val distanceMeters: Double,
    val from: LocalDate,
    /** The weekly line for the chart, one point per Monday. */
    val weekly: List<EvolutionPoint>,
    /** The frozen daily dots, never recalculated. */
    val frozen: List<EvolutionPoint>,
    val source: EvolutionSource?,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    /** Median of the first (up to three) points of the source and of the last ones. */
    val firstSeconds: Double?,
    val lastSeconds: Double?,
    /** (last / first - 1) * 100: negative means the prediction got faster. */
    val changePct: Double?,
    val weeks: Double?,
    val thresholdPct: Double,
    /** What the app asked before it gave a direction, so the copy can name the same numbers as the rule. */
    val minFrozenPoints: Int,
    val minFrozenDays: Int,
    val minWeeks: Int,
    val verdict: EvolutionVerdict,
    /** The day the goal was entered, so the chart can show whether the change came before or after that. */
    val goalSetOn: LocalDate?,
) {
    val hasLine: Boolean get() = weekly.isNotEmpty()
    val hasFrozen: Boolean get() = frozen.isNotEmpty()

    /** True only when the direction is bigger than the noise limit. */
    val clear: Boolean get() = verdict == EvolutionVerdict.FASTER || verdict == EvolutionVerdict.SLOWER
}

object RaceProgress {
    private const val MAX_EDGE_POINTS = 3

    fun build(
        goal: RaceGoal,
        log: List<LoggedPrediction>,
        weekly: List<WeekPrediction>,
        today: LocalDate,
        from: LocalDate,
        cfg: RaceConfig = RaceConfig.DEFAULT,
    ): GoalEvolution {
        val tolerance = goal.distanceMeters * cfg.goalMatchTolerance
        val frozenPoints = log.filter {
            !it.date.isBefore(from) && !it.date.isAfter(today) && abs(it.distanceMeters - goal.distanceMeters) <= tolerance
        }.sortedBy { it.date }.map { EvolutionPoint(it.date, it.seconds) }
        val weeklyPoints = weekly.mapNotNull { w -> w.seconds[goal.distanceMeters]?.let { EvolutionPoint(w.weekStart, it) } }
            .filter { !it.date.isBefore(from) && !it.date.isAfter(today) }

        val frozenEnough = frozenPoints.size >= cfg.progressMinPoints && spanDays(frozenPoints) >= cfg.progressMinDays
        val weeklyEnough = weeklyPoints.size >= cfg.progressMinWeeks
        val (points, source) = when {
            frozenEnough -> frozenPoints to EvolutionSource.FROZEN
            weeklyEnough -> weeklyPoints to EvolutionSource.WALK_FORWARD
            weeklyPoints.isNotEmpty() -> weeklyPoints to EvolutionSource.WALK_FORWARD
            frozenPoints.isNotEmpty() -> frozenPoints to EvolutionSource.FROZEN
            else -> emptyList<EvolutionPoint>() to null
        }
        val threshold = RaceReadiness.TREND_LIMIT_PCT
        val enough = frozenEnough || weeklyEnough
        if (!enough || points.size < 2) {
            val verdict = if (points.isEmpty()) EvolutionVerdict.NO_DATA else EvolutionVerdict.TOO_SHORT
            return abstain(goal, from, weeklyPoints, frozenPoints, source, threshold, cfg.progressMinPoints, cfg.progressMinDays, cfg.progressMinWeeks, verdict)
        }

        val edge = (points.size / 2).coerceIn(1, MAX_EDGE_POINTS)
        val first = LoadStats.median(points.take(edge).map { it.seconds })
        val last = LoadStats.median(points.takeLast(edge).map { it.seconds })
        if (first == null || last == null || first <= 0) {
            return abstain(
                goal, from, weeklyPoints, frozenPoints, source, threshold, cfg.progressMinPoints, cfg.progressMinDays, cfg.progressMinWeeks,
                EvolutionVerdict.TOO_SHORT,
            )
        }
        val change = (last / first - 1) * 100
        val days = ChronoUnit.DAYS.between(points.first().date, points.last().date)
        val weeks = days / 7.0
        return GoalEvolution(
            distanceMeters = goal.distanceMeters,
            from = from,
            weekly = weeklyPoints,
            frozen = frozenPoints,
            source = source,
            firstDate = points.first().date,
            lastDate = points.last().date,
            firstSeconds = first,
            lastSeconds = last,
            changePct = change,
            weeks = weeks,
            thresholdPct = threshold,
            minFrozenPoints = cfg.progressMinPoints,
            minFrozenDays = cfg.progressMinDays,
            minWeeks = cfg.progressMinWeeks,
            verdict = when {
                change <= -threshold -> EvolutionVerdict.FASTER
                change >= threshold -> EvolutionVerdict.SLOWER
                else -> EvolutionVerdict.STABLE
            },
            goalSetOn = goal.createdAt,
        )
    }

    /** A result without a direction, with the reason why. */
    private fun abstain(
        goal: RaceGoal,
        from: LocalDate,
        weekly: List<EvolutionPoint>,
        frozen: List<EvolutionPoint>,
        source: EvolutionSource?,
        threshold: Double,
        minFrozenPoints: Int,
        minFrozenDays: Int,
        minWeeks: Int,
        verdict: EvolutionVerdict,
    ) = GoalEvolution(
        distanceMeters = goal.distanceMeters,
        from = from,
        weekly = weekly,
        frozen = frozen,
        source = source,
        firstDate = null,
        lastDate = null,
        firstSeconds = null,
        lastSeconds = null,
        changePct = null,
        weeks = null,
        thresholdPct = threshold,
        minFrozenPoints = minFrozenPoints,
        minFrozenDays = minFrozenDays,
        minWeeks = minWeeks,
        verdict = verdict,
        goalSetOn = goal.createdAt,
    )

    private fun spanDays(points: List<EvolutionPoint>): Long =
        if (points.size < 2) 0 else ChronoUnit.DAYS.between(points.first().date, points.last().date)
}
