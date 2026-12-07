package com.running.load

import com.running.strava.analysis.WeeklyVolume
import java.time.LocalDate

/**
 * The same load can come from very different training. Two sessions with the same TRIMP can still tax the body in
 * another way: many calm kilometres mostly load the legs mechanically, short intervals mostly the heart and lungs.
 *
 * - [cardio]: the heart-rate-based TRIMP of the runs (points).
 * - [mechanical]: an ESTIMATE from distance, speed and climbing. GPS and heart rate cannot measure impact forces,
 *   so this is explicitly not a measurement. Unit: "punten" (one flat kilometre at your own easy pace is 1).
 * - [hardMinutes]: time in zone 4 and 5 (when zone data exists).
 * - [minutes]: total moving time of the runs.
 */
data class LoadComponentPeriod(
    val from: LocalDate,
    val to: LocalDate,
    val cardio: Double,
    val mechanical: Double,
    val hardMinutes: Double,
    val minutes: Double,
    val km: Double,
    val elevation: Double,
    val runs: Int,
    /** True when every run of the period had zone data, so [hardMinutes] covers the whole period. */
    val hardKnown: Boolean,
) {
    val hours: Double get() = minutes / 60.0
    val hardShare: Double? get() = if (minutes > 0 && hardKnown) hardMinutes / minutes else null
    val empty: Boolean get() = runs == 0
}

/**
 * The four load components, from the sessions the load analysis already has. Pure: no Spring, no database.
 *
 * Mechanical is deliberately simple and one-directional: more kilometres, more climbing and running faster than your
 * own easy pace all add up. It is a dose, not a prediction of injury, and it has no unit.
 */
object LoadComponents {
    /** Speed and hill factors are capped so one odd reading (a downhill sprint, a GPS spike) cannot dominate. */
    const val MIN_SPEED_FACTOR = 0.70
    const val MAX_SPEED_FACTOR = 1.60
    const val MAX_HILL_FACTOR = 2.0

    /** Mechanical points of one run: kilometres x speed factor x hill factor. */
    fun mechanical(session: LoadSession, referencePaceSecPerKm: Double?): Double {
        if (!session.isRun || session.distanceMeters <= 0 || session.movingSeconds <= 0) return 0.0
        val km = session.distanceMeters / 1000.0
        val pace = session.movingSeconds / km
        val speed = if (referencePaceSecPerKm != null && referencePaceSecPerKm > 0 && pace > 0) {
            (referencePaceSecPerKm / pace).coerceIn(MIN_SPEED_FACTOR, MAX_SPEED_FACTOR)
        } else {
            1.0
        }
        val hillPerKm = session.elevationGain / km
        val hill = (1.0 + hillPerKm / 100.0).coerceAtMost(MAX_HILL_FACTOR)
        return km * speed * hill
    }

    /**
     * The owner's easy pace in seconds per km: the median of the easy runs of at least 3 km in the [days] before
     * [before]. Null when there are fewer than [minRuns], so an unknown reference never silently becomes 1.0 in the
     * comparison; [mechanical] then uses the neutral factor 1.0 for the speed part.
     */
    fun referencePace(sessions: List<LoadSession>, before: LocalDate, days: Int = 90, minRuns: Int = 5): Double? {
        val paces = sessions.filter {
            it.isRun && it.cls == SessionClass.EASY && it.distanceMeters >= 3000 &&
                it.date.isBefore(before) && !it.date.isBefore(before.minusDays(days.toLong()))
        }.map { it.movingSeconds / (it.distanceMeters / 1000.0) }
        return if (paces.size >= minRuns) LoadStats.median(paces) else null
    }

    /** The four components over [from]..[to] (inclusive), runs only. */
    fun of(sessions: List<LoadSession>, from: LocalDate, to: LocalDate, referencePaceSecPerKm: Double?): LoadComponentPeriod {
        val runs = sessions.filter { it.isRun && !it.date.isBefore(from) && !it.date.isAfter(to) }
        val known = runs.filter { it.hardSeconds != null }
        return LoadComponentPeriod(
            from = from,
            to = to,
            cardio = runs.sumOf { it.trimp ?: 0.0 },
            mechanical = runs.sumOf { mechanical(it, referencePaceSecPerKm) },
            hardMinutes = known.sumOf { it.hardSeconds!! } / 60.0,
            minutes = runs.sumOf { it.movingSeconds.toDouble() } / 60.0,
            km = runs.sumOf { it.distanceMeters } / 1000.0,
            elevation = runs.sumOf { it.elevationGain },
            runs = runs.size,
            hardKnown = runs.isNotEmpty() && known.size == runs.size,
        )
    }

    /** One period per calendar week that has at least one run, using the same week start as the rest of the page. */
    fun weeks(sessions: List<LoadSession>, referencePaceSecPerKm: Double?): List<LoadComponentPeriod> =
        sessions.filter { it.isRun }.groupBy { WeeklyVolume.weekStart(it.date) }.toSortedMap()
            .map { (start, _) -> of(sessions, start, start.plusDays(6), referencePaceSecPerKm) }

    /** Median of each component over the weeks that ended before [before] and are not older than [weeksBack] weeks. */
    fun usual(
        weeks: List<LoadComponentPeriod>,
        before: LocalDate,
        weeksBack: Int,
        minWeeks: Int = 4,
    ): LoadComponentPeriod? {
        val from = before.minusWeeks(weeksBack.toLong())
        val usable = weeks.filter { it.to.isBefore(before) && !it.to.isBefore(from) && it.runs > 0 }
        if (usable.size < minWeeks) return null
        fun med(select: (LoadComponentPeriod) -> Double) = LoadStats.median(usable.map(select)) ?: 0.0
        val withZones = usable.filter { it.hardKnown }
        return LoadComponentPeriod(
            from = from, to = before.minusDays(1),
            cardio = med { it.cardio },
            mechanical = med { it.mechanical },
            hardMinutes = if (withZones.size >= minWeeks) LoadStats.median(withZones.map { it.hardMinutes }) ?: 0.0 else 0.0,
            minutes = med { it.minutes },
            km = med { it.km },
            elevation = med { it.elevation },
            runs = 0,
            hardKnown = withZones.size >= minWeeks,
        )
    }
}
