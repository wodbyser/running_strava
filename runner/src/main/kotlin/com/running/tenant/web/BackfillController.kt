package com.running.tenant.web

import com.running.tenant.BackfillPhase
import com.running.tenant.TenantBackfill
import com.running.tenant.TenantModes
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ResponseBody

/** Progress of the first Strava fetch (design §10.4). Plain counts, nothing of the training content. */
@Controller
@ConditionalOnProperty("app.multi-user.enabled", havingValue = "true")
class BackfillController(private val modes: TenantModes, private val backfill: TenantBackfill) {
    data class BackfillProgressView(
        val phase: String,
        val active: Boolean,
        val activities: Int,
        val runs: Int,
        val runsWithDetail: Int,
        val percent: Int,
    )

    @GetMapping("/backfill")
    fun progress(model: Model): String {
        val user = tenantUser(modes)
        if (!modes.mode(user.tenantId).usesStrava) return "redirect:/"
        val progress = view()
        model.addAttribute("phase", progress.phase)
        model.addAttribute("active", progress.active)
        model.addAttribute("activities", progress.activities)
        model.addAttribute("runs", progress.runs)
        model.addAttribute("runsWithDetail", progress.runsWithDetail)
        model.addAttribute("percent", progress.percent)
        return "backfill"
    }

    /** Small read-only poll for the progress page, so it updates in place instead of reloading every 10 seconds. */
    @GetMapping("/backfill/progress")
    @ResponseBody
    fun progressJson(): BackfillProgressView = view()

    private fun view(): BackfillProgressView {
        val progress = backfill.progress()
        return BackfillProgressView(
            phase = progress.phase.name,
            active = progress.phase == BackfillPhase.QUEUED || progress.phase == BackfillPhase.RUNNING,
            activities = progress.activities,
            runs = progress.runs,
            runsWithDetail = progress.runsWithDetail,
            percent = if (progress.runs == 0) 0 else progress.runsWithDetail * 100 / progress.runs,
        )
    }
}
