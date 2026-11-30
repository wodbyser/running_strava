package com.running.analysis

import com.running.load.BlockCompare
import com.running.load.BlockStats
import com.running.load.DailyLoad
import com.running.load.HardSessions
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.RUN_TYPES
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A race marked on Strava (workout type 1), as the blocks page needs it. */
data class BlockRace(val id: Long, val date: LocalDate, val name: String, val distanceMeters: Double, val movingSeconds: Int)

data class BlockResult(
    val a: BlockStats,
    val b: BlockStats,
    val raceA: BlockRace?,
    val raceB: BlockRace?,
    val fitness: PeriodComparisonService.ComparisonResult,
)

/**
 * Two training blocks side by side (#74, #75): load and recovery from the load analysis, fitness from the period comparison.
 * Computes on demand and stores nothing.
 */
@Service
class BlockService(
    private val activityRepository: ActivityRepository,
    private val loadService: LoadService,
    private val periodComparisonService: PeriodComparisonService,
) {
    fun hasData(): Boolean = activityRepository.findAll().isNotEmpty()

    /** Races, oldest first. Only runs the owner marked as a race on Strava count. */
    fun races(): List<BlockRace> =
        activityRepository.findAll()
            .filter { it.type in RUN_TYPES && it.workoutType == 1 && it.distance > 0 && it.movingTime > 0 && !it.isFlagged && !it.isManual }
            .map { BlockRace(it.id, ActivityTime.localDate(it), it.name, it.distance.toDouble(), it.movingTime) }
            .sortedBy { it.date }

    /** The race a block leads up to: on a day inside the block or up to [RACE_GAP_DAYS] days after it. */
    fun raceOf(from: LocalDate, till: LocalDate, races: List<BlockRace>): BlockRace? =
        races.lastOrNull { !it.date.isBefore(from) && !it.date.isAfter(till.plusDays(RACE_GAP_DAYS)) }

    fun compare(a: DateRange, b: DateRange, labelA: String, labelB: String, races: List<BlockRace> = races()): BlockResult {
        val snapshot = loadService.snapshot()
        val daily = DailyLoad.trimpMap(snapshot.days.filter { it.date != snapshot.today })
        // Without a heart rate reference the load analysis has no sessions; volume and session types still exist then.
        val sessions = snapshot.sessions.ifEmpty { loadService.runSessions() }
        val hard = HardSessions.ids(sessions)
        fun block(r: DateRange) = BlockCompare.analyze(r.from!!, r.till!!, sessions, daily, snapshot.series, hard)
        val blockA = block(a)
        val blockB = block(b)
        return BlockResult(
            a = blockA,
            b = blockB,
            raceA = raceOf(blockA.from, blockA.till, races),
            raceB = raceOf(blockB.from, blockB.till, races),
            fitness = periodComparisonService.compare(a, b, labelA, labelB),
        )
    }

    companion object {
        const val RACE_GAP_DAYS = 3L
        const val DEFAULT_WEEKS = 8
        const val MIN_WEEKS = 2
        const val MAX_WEEKS = 26

        /** The [weeks] weeks before [raceDate], ending the day before the race. */
        fun before(raceDate: LocalDate, weeks: Int): DateRange = DateRange(raceDate.minusWeeks(weeks.toLong()), raceDate.minusDays(1))

        /** Both dates present, from <= till, at least [BlockCompare.MIN_DAYS] and at most [BlockCompare.MAX_DAYS] days. */
        fun valid(r: DateRange): Boolean {
            val from = r.from ?: return false
            val till = r.till ?: return false
            val days = ChronoUnit.DAYS.between(from, till) + 1
            return days in BlockCompare.MIN_DAYS..BlockCompare.MAX_DAYS
        }
    }
}
