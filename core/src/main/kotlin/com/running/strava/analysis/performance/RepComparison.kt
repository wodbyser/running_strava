package com.running.strava.analysis.performance

/**
 * Sequential comparison of interval reps for runs with the same rep size ("1000 m", "3:00"). Runs with a different
 * rep size or a mixed structure are never pooled: only the reps of the main size count and those are numbered from 1,
 * so an excluded warm-up or off-size rep does not shift the sequence. A run that did fewer reps simply does not take
 * part in the later reps.
 */
object RepComparison {
    enum class Status { WINNER, SHARED, NO_DIFFERENCE, TOO_FEW }

    data class Run(
        val id: Long,
        /** Rep size without the count, e.g. "1000 m" or "3:00"; null for a mixed or unknown structure. */
        val type: String?,
        /** Comparable reps of the main size, numbered 1 to n. [Rep.number] must follow that order. */
        val reps: List<Rep>,
    )

    data class Rep(
        val number: Int,
        val distanceMeters: Double,
        val seconds: Int,
        /** Speed in m/s. */
        val speed: Double,
        val paceSecondsPerKm: Double,
        val avgHr: Double?,
    )

    data class Row(
        val number: Int,
        /** Run id -> rep for the runs that did this rep, in the order of the group's runs. */
        val cells: Map<Long, Rep>,
        /** Fastest speed in m/s and its pace; null when no run has a speed. */
        val bestSpeed: Double?,
        val bestPace: Double?,
        /** Runs within the measurement noise of the fastest; empty unless [status] is WINNER or SHARED. */
        val winners: Set<Long>,
        val status: Status,
    )

    data class Group(
        val type: String,
        /** Run ids in the order they were given. */
        val runs: List<Long>,
        val repCount: Int,
        val rows: List<Row>,
    )

    data class Result(
        val groups: List<Group>,
        /** Runs that were not compared rep by rep (other or mixed rep size, or fewer than two reps). */
        val skipped: List<Long>,
    )

    fun compare(runs: List<Run>): Result {
        val eligible = runs.filter { it.type != null && it.reps.size >= 2 }
        val groups = eligible.groupBy { it.type!! }
            .entries
            .filter { it.value.size >= RunComparison.MIN_RUNS }
            .sortedWith(
                compareByDescending<Map.Entry<String, List<Run>>> { it.value.size }
                    .thenBy { entry -> runs.indexOfFirst { it.id == entry.value.first().id } },
            )
            .map { (type, list) ->
                val ids = list.map { it.id }.toSet()
                val ordered = runs.filter { it.id in ids }
                val repCount = ordered.maxOf { it.reps.size }
                val rows = (1..repCount).map { number ->
                    val cells = linkedMapOf<Long, Rep>()
                    ordered.forEach { run ->
                        run.reps.getOrNull(number - 1)?.let { rep ->
                            if (rep.speed > 0) cells[run.id] = rep
                        }
                    }
                    val best = cells.values.maxOfOrNull { it.speed }
                    if (best == null || cells.size < RunComparison.MIN_RUNS) {
                        Row(number, cells, best, best?.let { 1000 / it }, emptySet(), Status.TOO_FEW)
                    } else {
                        val winners = cells.filterValues { RunComparison.tied(RunComparison.CompareAspect.REP_SPEED, it.speed, best) }.keys
                        val status = when {
                            winners.size == cells.size -> Status.NO_DIFFERENCE
                            winners.size == 1 -> Status.WINNER
                            else -> Status.SHARED
                        }
                        Row(number, cells, best, 1000 / best, if (status == Status.NO_DIFFERENCE) emptySet() else winners, status)
                    }
                }
                Group(type, ordered.map { it.id }, repCount, rows)
            }
        val kept = groups.flatMap { it.runs }.toSet()
        return Result(groups, runs.map { it.id }.filter { it !in kept })
    }
}
