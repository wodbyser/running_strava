package com.running.analysis

import com.running.load.DayLoad
import com.running.pain.PainAnalysis
import com.running.pain.PainDay
import com.running.pain.PainEntry
import com.running.pain.PainLoad
import com.running.pain.PainRepository
import com.running.pain.PainSpot
import com.running.pain.PainSummary
import com.running.pain.PainTrend
import com.running.pain.PainWeek
import com.running.pain.PainWhen
import org.springframework.stereotype.Service
import java.time.LocalDate

/** What the pain page needs: the journal rows, the load/recovery around each row and a day series for the chart. */
data class PainReport(
    val today: LocalDate,
    val from: LocalDate,
    val to: LocalDate,
    val windowDays: Int,
    /** Newest first, inside the chosen window. */
    val entries: List<PainEntry>,
    /** Per entry id, the 7 days before that entry against the owner's usual week. */
    val contexts: Map<Long, PainWeek>,
    val days: List<PainDay>,
    val summary: PainSummary,
    /** All rows ever logged, including those outside the window. */
    val totalEntries: Int,
    val firstEver: LocalDate?,
    val lastEver: LocalDate?,
    /** Only the days of the window that the load analysis knows, by date. */
    val loadByDay: Map<LocalDate, DayLoad>,
    val hasLoad: Boolean,
)

/**
 * Reads and writes the pain journal and couples each row to the training data around it, descriptively. Nothing is
 * cached: a log must show up immediately. The expensive load analysis is the same one the Belasting page uses.
 */
@Service
class PainService(
    private val repository: PainRepository,
    private val loadService: LoadService,
) {
    fun today(): LocalDate = loadService.today()

    fun report(windowDays: Int): PainReport {
        val snapshot = loadService.snapshot()
        val today = snapshot.today
        val from = today.minusDays(windowDays - 1L)
        val all = repository.findAll()
        val inWindow = PainAnalysis.between(all, from, today)
        val byDate = HashMap<LocalDate, PainWeek>()
        val contexts = inWindow.associate { entry ->
            entry.id to byDate.getOrPut(entry.date) {
                PainLoad.weekBefore(snapshot.days, entry.date, series = snapshot.series)
            }
        }
        return PainReport(
            today = today,
            from = from,
            to = today,
            windowDays = windowDays,
            entries = inWindow,
            contexts = contexts,
            days = PainAnalysis.days(inWindow),
            summary = PainAnalysis.summary(inWindow, today),
            totalEntries = all.size,
            firstEver = all.minOfOrNull { it.date },
            lastEver = all.maxOfOrNull { it.date },
            loadByDay = snapshot.days.filter { !it.date.isBefore(from) && !it.date.isAfter(today) }.associateBy { it.date },
            hasLoad = snapshot.days.any { it.trimp != null } || snapshot.days.any { it.runKm > 0 },
        )
    }

    /** Only for the markers on the Belasting page: no load analysis of its own. */
    fun between(from: LocalDate, to: LocalDate): List<PainEntry> = repository.findBetween(from, to)

    /** Newest first, for the short line on the Belasting page. */
    fun recent(today: LocalDate, days: Int): List<PainEntry> =
        PainAnalysis.recent(repository.findAll(), today, days)

    fun log(
        date: LocalDate?,
        spot: PainSpot?,
        severity: Int?,
        trend: PainTrend?,
        whenItHurts: PainWhen?,
        note: String?,
    ): SaveResult {
        val today = today()
        val errors = buildList {
            if (date == null) {
                add("De datum begrijp ik niet. Kies een datum uit de kalender.")
            } else if (date.isAfter(today)) {
                add("Je kunt geen pijn loggen voor een dag die nog moet komen.")
            } else if (date.isBefore(today.minusYears(5))) {
                add("Die datum ligt te ver in het verleden. De app bewaart hooguit 5 jaar terug.")
            }
            if (spot == null) add("Kies een plek waar het pijn doet.")
            if (severity == null) {
                add("Vul in hoeveel pijn het deed, van 0 tot 10.")
            } else if (severity !in PainEntry.MIN_SEVERITY..PainEntry.MAX_SEVERITY) {
                add("De pijn moet tussen ${PainEntry.MIN_SEVERITY} en ${PainEntry.MAX_SEVERITY} liggen.")
            }
        }
        if (errors.isNotEmpty()) return SaveResult(errors, null)
        return SaveResult(emptyList(), repository.save(date!!, spot!!, severity!!, trend, whenItHurts, note))
    }

    fun delete(id: Long) = repository.delete(id)

    data class SaveResult(val errors: List<String>, val entry: PainEntry?) {
        val ok: Boolean get() = entry != null
    }
}
