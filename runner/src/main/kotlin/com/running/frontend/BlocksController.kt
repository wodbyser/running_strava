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

    @GetMapping("/blocks")
    fun blocks(
        model: Model,
        @RequestParam fromA: String? = null,
        @RequestParam tillA: String? = null,
        @RequestParam fromB: String? = null,
        @RequestParam tillB: String? = null,
        @RequestParam weeks: Int? = null,
        /** Set by the "block length" form: keep the races of the current blocks and move their start with the new length. */
        @RequestParam w: Boolean? = null,
    ): String {
        val weeksWanted = (weeks ?: BlockService.DEFAULT_WEEKS).coerceIn(BlockService.MIN_WEEKS, BlockService.MAX_WEEKS)
        val races = service.races()
        val defaults = defaults(races, weeksWanted, LocalDate.now())
        val askedA = DateRange(date(fromA), date(tillA))
        val askedB = DateRange(date(fromB), date(tillB))
        val asked = listOf(fromA, tillA, fromB, tillB).any { !it.isNullOrBlank() }
        var a = askedA.takeIf { BlockService.valid(it) } ?: defaults.first
        var b = askedB.takeIf { BlockService.valid(it) } ?: defaults.second
        // Only the block length changed: both current blocks keep their race and get the new start.
        if (w == true) {
            a = raceOf(askedA, races)?.let { BlockService.before(it.date, weeksWanted) } ?: a
            b = raceOf(askedB, races)?.let { BlockService.before(it.date, weeksWanted) } ?: b
        }

        model.addAttribute("title", "Blokken vergelijken")
        model.addAttribute("fromA", a.from.toString())
        model.addAttribute("tillA", a.till.toString())
        model.addAttribute("fromB", b.from.toString())
        model.addAttribute("tillB", b.till.toString())
        model.addAttribute("weeks", weeksWanted)
        model.addAttribute("minWeeks", BlockService.MIN_WEEKS)
        model.addAttribute("maxWeeks", BlockService.MAX_WEEKS)
        model.addAttribute("minDays", BlockCompare.MIN_DAYS)
        model.addAttribute("maxDays", BlockCompare.MAX_DAYS)
        model.addAttribute("customBlocks", asked)
        model.addAttribute("rangeFixed", asked && w != true && (askedA != a || askedB != b))
        model.addAttribute("note", BlocksPage.NOTE)
        model.addAttribute("swapUrl", BlocksPage.url(b.from.toString(), b.till.toString(), a.from.toString(), a.till.toString(), weeksWanted))
        model.addAttribute("glossary", BlocksGlossary.all)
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
        model.addAttribute("picks", BlocksPage.picks(
            races, weeksWanted, a.from.toString(), a.till.toString(), b.from.toString(), b.till.toString(),
            activeA = result.raceA?.id, activeB = result.raceB?.id,
        ))
        return "blocks"
    }

    private fun raceOf(r: DateRange, races: List<BlockRace>): BlockRace? {
        val from = r.from ?: return null
        val till = r.till ?: return null
        return if (BlockService.valid(r)) service.raceOf(from, till, races) else null
    }

    /** B = the weeks before the latest race, A = the weeks before the race before it; without races the last weeks against the weeks before. */
    private fun defaults(races: List<BlockRace>, weeks: Int, today: LocalDate): Pair<DateRange, DateRange> {
        val b = if (races.isNotEmpty()) BlockService.before(races.last().date, weeks)
        else DateRange(today.minusWeeks(weeks.toLong()), today.minusDays(1))
        val a = if (races.size >= 2) BlockService.before(races[races.size - 2].date, weeks)
        else DateRange(b.from!!.minusWeeks(weeks.toLong()), b.from!!.minusDays(1))
        return a to b
    }

    private fun date(v: String?): LocalDate? = v?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
