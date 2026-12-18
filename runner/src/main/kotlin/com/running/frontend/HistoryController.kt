package com.running.frontend

import com.running.analysis.DailySnapshotPageBuilder
import com.running.analysis.DailySnapshotService
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.LocalDate

/**
 * Read-only history of stored daily recommendations. Nothing is recalculated, written or backfilled: every value
 * comes from the immutable snapshot of the chosen day, and completed sessions are resolved by the ids stored in it.
 */
@Controller
class HistoryController(
    private val snapshots: DailySnapshotService,
    private val activities: ActivityRepository,
) {

    @GetMapping("/history")
    fun history(@RequestParam(name = "date", required = false) date: String?, model: Model): String {
        val raw = date?.trim().orEmpty()
        val parsed = if (raw.isEmpty()) null else runCatching { LocalDate.parse(raw) }.getOrNull()
        val invalid = raw.isNotEmpty() && parsed == null
        val page = DailySnapshotPageBuilder.build(snapshots.history(), parsed, invalid) { id -> activities.findById(id) }
        model.addAttribute("title", "Dagadvies-historiek")
        model.addAttribute("h", page)
        return "history"
    }
}
