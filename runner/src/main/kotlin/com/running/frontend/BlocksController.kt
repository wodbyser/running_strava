package com.running.frontend

import com.running.analysis.BlockRace
import com.running.analysis.BlockService
import com.running.analysis.BlocksGlossary
import com.running.analysis.BlocksPage
import com.running.load.BlockCompare
import com.running.strava.analysis.DateRange
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.LocalDate

/** "Blokken vergelijken": two training blocks (for example the weeks before two races) side by side. Read only, computed on demand. */
@Controller
class BlocksController(private val service: BlockService) {

    /** A block as the user asked for it: the dates from the URL, and whether the end had to be moved to yesterday. */
    private data class Asked(val range: DateRange, val capped: Boolean)

    @GetMapping("/blocks")
    fun blocks(
        model: Model,
        @RequestParam fromA: String? = null,
        @RequestParam tillA: String? = null,
        @RequestParam fromB: String? = null,
        @RequestParam tillB: String? = null,
        @RequestParam weeks: String? = null,
        /** Set by the block-length control: both blocks keep their last day and only their start moves. */
        @RequestParam w: String? = null,
    ): String {
        val today = service.today()
        // A day that is not over is not a training day, so no block runs past yesterday (same rule as the load analysis).
        val lastDay = today.minusDays(1)
        val weeksWanted = (weeks?.trim()?.toIntOrNull() ?: BlockService.DEFAULT_WEEKS)
            .coerceIn(BlockService.MIN_WEEKS, BlockService.MAX_WEEKS)
        val races = service.races()
        val defaults = defaults(races, weeksWanted, today)
        val askedA = asked(fromA, tillA, lastDay)
        val askedB = asked(fromB, tillB, lastDay)
        val datesAskedA = !fromA.isNullOrBlank() || !tillA.isNullOrBlank()
        val datesAskedB = !fromB.isNullOrBlank() || !tillB.isNullOrBlank()
        var a = askedA.range.takeIf { BlockService.valid(it) } ?: defaults.first
        var b = askedB.range.takeIf { BlockService.valid(it) } ?: defaults.second
        // Only the block length changed: the race (or today) a block ends on stays, the start moves with the new length.
        if (w?.trim() == "true") {
            a = a.till?.let { BlockService.endingAt(it, weeksWanted) } ?: a
            b = b.till?.let { BlockService.endingAt(it, weeksWanted) } ?: b
        }
        // A block that was asked for but could not be used: say so instead of silently showing the default.
        val fixed = w?.trim() != "true" &&
            ((datesAskedA && askedA.range != a) || (datesAskedB && askedB.range != b))

        model.addAttribute("title", "Blokken vergelijken")
        model.addAttribute("fromA", a.from.toString())
        model.addAttribute("tillA", a.till.toString())
        model.addAttribute("fromB", b.from.toString())
        model.addAttribute("tillB", b.till.toString())
        model.addAttribute("weeks", weeksWanted)
        model.addAttribute("defaultWeeks", BlockService.DEFAULT_WEEKS)
        model.addAttribute("minWeeks", BlockService.MIN_WEEKS)
        model.addAttribute("maxWeeks", BlockService.MAX_WEEKS)
        model.addAttribute("minDays", BlockCompare.MIN_DAYS)
        model.addAttribute("maxDays", BlockCompare.MAX_DAYS)
        model.addAttribute("customBlocks", a != defaults.first || b != defaults.second)
        model.addAttribute("rangeFixed", fixed)
        model.addAttribute("cappedEnd", !fixed && (askedA.capped || askedB.capped))
        model.addAttribute("note", BlocksPage.NOTE)
        model.addAttribute("swapUrl", BlocksPage.url(b.from.toString(), b.till.toString(), a.from.toString(), a.till.toString(), weeksWanted))
        model.addAttribute("glossary", BlocksGlossary.all)
        model.addAttribute("nowPick", BlocksPage.now(
            weeksWanted, today, a.from.toString(), a.till.toString(), b.from.toString(), b.till.toString(),
        ))
        model.addAttribute("picks", BlocksPage.picks(
            races, weeksWanted, a.from.toString(), a.till.toString(), b.from.toString(), b.till.toString(),
        ))

        val hasData = service.hasData()
        model.addAttribute("hasData", hasData)
        if (!hasData) {
            val af = a.from
            val bf = b.from
            val aFirst = af != null && bf != null && !af.isAfter(bf)
            model.addAttribute("headA", BlocksPage.head(null, null, if (aFirst) "vroeger" else "recenter", a.from, a.till))
            model.addAttribute("headB", BlocksPage.head(null, null, if (aFirst) "recenter" else "vroeger", b.from, b.till))
            return "blocks"
        }

        val result = service.compare(a, b, "Blok A", "Blok B", races)
        val v = BlocksPage.of(result)
        model.addAttribute("v", v)
        model.addAttribute("headA", v.headA)
        model.addAttribute("headB", v.headB)
        return "blocks"
    }

    /** B = the weeks before the latest race, A = the weeks before the race before it; without races the last weeks against the weeks before. */
    private fun defaults(races: List<BlockRace>, weeks: Int, today: LocalDate): Pair<DateRange, DateRange> {
        val b = if (races.isNotEmpty()) BlockService.before(races.last().date, weeks) else BlockService.upToToday(today, weeks)
        val a = if (races.size >= 2) BlockService.before(races[races.size - 2].date, weeks)
        else DateRange(b.from!!.minusWeeks(weeks.toLong()), b.from!!.minusDays(1))
        return a to b
    }

    /** Reads one block from the URL. An end date in the future is pulled back to yesterday instead of producing an empty block. */
    private fun asked(from: String?, till: String?, lastDay: LocalDate): Asked {
        val tillDate = date(till)
        val capped = tillDate != null && tillDate.isAfter(lastDay)
        return Asked(DateRange(date(from), if (capped) lastDay else tillDate), capped)
    }

    private fun date(v: String?): LocalDate? = v?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
