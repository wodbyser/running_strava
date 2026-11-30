package com.running.frontend

import com.running.analysis.BlockRace
import com.running.analysis.BlockService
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
    ): String {
        val w = (weeks ?: BlockService.DEFAULT_WEEKS).coerceIn(BlockService.MIN_WEEKS, BlockService.MAX_WEEKS)
        val races = service.races()
        val defaults = defaults(races, w, LocalDate.now())
        val askedA = DateRange(date(fromA), date(tillA))
        val askedB = DateRange(date(fromB), date(tillB))
        val asked = listOf(fromA, tillA, fromB, tillB).any { !it.isNullOrBlank() }
        val a = askedA.takeIf { BlockService.valid(it) } ?: defaults.first
        val b = askedB.takeIf { BlockService.valid(it) } ?: defaults.second

        model.addAttribute("title", "Blokken vergelijken")
        model.addAttribute("fromA", a.from.toString())
        model.addAttribute("tillA", a.till.toString())
        model.addAttribute("fromB", b.from.toString())
        model.addAttribute("tillB", b.till.toString())
        model.addAttribute("weeks", w)
        model.addAttribute("minWeeks", BlockService.MIN_WEEKS)
        model.addAttribute("maxWeeks", BlockService.MAX_WEEKS)
        model.addAttribute("minDays", BlockCompare.MIN_DAYS)
        model.addAttribute("maxDays", BlockCompare.MAX_DAYS)
        model.addAttribute("customBlocks", asked)
        model.addAttribute("rangeFixed", asked && (askedA != a || askedB != b))
        model.addAttribute("picks", BlocksPage.picks(races, w, a.from.toString(), a.till.toString(), b.from.toString(), b.till.toString()))
        model.addAttribute("note", BlocksPage.NOTE)

        val hasData = service.hasData()
        model.addAttribute("hasData", hasData)
        if (!hasData) return "blocks"

        val result = service.compare(a, b, "Blok A", "Blok B", races)
        model.addAttribute("v", BlocksPage.of(result))
        return "blocks"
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
