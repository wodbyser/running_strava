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

    /** The app's today, from the same clock and zone as the load analysis, so the blocks agree with the other pages. */
    fun today(): LocalDate = loadService.today()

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

        /** The length a block gets when the user does not choose one. */
        const val DEFAULT_WEEKS = 6
        const val MIN_WEEKS = 2
        const val MAX_WEEKS = 26

        /** The [weeks] weeks before [raceDate], ending the day before the race. */
        fun before(raceDate: LocalDate, weeks: Int): DateRange = endingAt(raceDate.minusDays(1), weeks)

        /** The last [weeks] complete weeks: up to yesterday, because a day that is not over is not a training day. */
        fun upToToday(today: LocalDate, weeks: Int): DateRange = endingAt(today.minusDays(1), weeks)

        /**
         * A block of [weeks] weeks that ends on [till]: the length control never moves the last day of a block, so a race
         * block keeps ending the day before its race and a block "tot vandaag" keeps ending yesterday.
         */
        fun endingAt(till: LocalDate, weeks: Int): DateRange = DateRange(till.minusDays(weeks * 7L - 1), till)

        /** Both dates present, from <= till, at least [BlockCompare.MIN_DAYS] and at most [BlockCompare.MAX_DAYS] days. */
        fun valid(r: DateRange): Boolean {
            val from = r.from ?: return false
            val till = r.till ?: return false
            val days = ChronoUnit.DAYS.between(from, till) + 1
            return days in BlockCompare.MIN_DAYS..BlockCompare.MAX_DAYS
        }
    }
}
