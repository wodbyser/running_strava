package com.running.frontend

import com.running.analysis.HistoryPage
import com.running.analysis.HistoryPageBuilder
import com.running.analysis.PerfDates
import com.running.analysis.PrepPage
import com.running.analysis.PrepPageBuilder
import com.running.analysis.RaceFmt
import com.running.analysis.RaceGlossary
import com.running.analysis.RaceGoalCardBuilder
import com.running.analysis.RaceHistoryReport
import com.running.analysis.RaceOverview
import com.running.analysis.RacePage
import com.running.analysis.RacePageBuilder
import com.running.analysis.RaceService
import com.running.analysis.RaceText
import com.running.analysis.RaceWindowSettings
import com.running.race.RaceAlgorithm
import com.running.race.RaceGoalRepository
import com.running.race.RaceWindows
import com.running.strava.usecase.sync.SyncStravaData
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import org.springframework.web.util.UriComponentsBuilder
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * Race pages. The pages and the JSON are read only; goals are saved and deleted, and the Strava re-read is started, with POST only.
 */
@Controller
class RaceController(
    private val service: RaceService,
    private val goals: RaceGoalRepository,
    private val syncStravaData: SyncStravaData,
    private val caps: com.running.tenant.web.TenantCapabilities,
    private val markers: ChartMarkers,
) {
    data class RaceData(val overview: RaceOverview, val history: RaceHistoryReport, val charts: Map<String, Any?> = emptyMap())

    /** The pace chart window: the period unless the user typed a `chart` window by hand. */
    private fun raceWindows(params: Map<String, String>, explicit: RaceWindows): RaceWindows {
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val chartSpec = RaceWindowSettings.SPEC_BY_KEY.getValue("chart")
        val periodFrom = PeriodChoice.range(period, params["from"], params["till"]).from
        val periodWeeks = periodFrom?.let { (ChronoUnit.DAYS.between(it, LocalDate.now()) / 7 + 1).toInt() } ?: chartSpec.max
        return if (params["chart"].isNullOrBlank()) explicit.copy(chartWeeks = periodWeeks.coerceIn(chartSpec.min, chartSpec.max)) else explicit
    }

    /** The preparation evolution window: the period unless the user typed a `progress` window by hand. */
    private fun prepWindows(params: Map<String, String>, explicit: RaceWindows): RaceWindows {
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val progressSpec = RaceWindowSettings.SPEC_BY_KEY.getValue("progress")
        val periodFrom = PeriodChoice.range(period, params["from"], params["till"]).from
        val periodDays = periodFrom?.let { (ChronoUnit.DAYS.between(it, LocalDate.now()) + 1).toInt() } ?: progressSpec.max
        return if (params["progress"].isNullOrBlank()) explicit.copy(progressDays = periodDays.coerceIn(progressSpec.min, progressSpec.max)) else explicit
    }

    /** The section entry the topbar points at: with a goal race on the calendar, Wedstrijd opens on Voorbereiding. */
    @GetMapping("/race/entry")
    fun entry(): String {
        val today = LocalDate.now()
        val hasGoal = goals.findAll().any { !it.date.isBefore(today) }
        return if (hasGoal) "redirect:/race/prep" else "redirect:/race"
    }

    @GetMapping("/race")
    fun overview(model: Model, @RequestParam params: Map<String, String>): String {
        // The period you look at (improvement plan 3.3) sets how many weeks the pace chart shows. A "chart" window typed in
        // by hand under "Instellingen voor deze berekening" keeps winning.
        val explicit = RaceWindowSettings.from(params)
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val w = raceWindows(params, explicit)
        val goalId = params["goal"]?.trim()?.toLongOrNull()
        val o = try { service.overview(w, goalId) } catch (e: Exception) { return loadError(model, "Voorspelling en pacing", "race", "/race", e) }
        val page: RacePage = RacePageBuilder.build(o)
        model.addAttribute("stravaUsed", caps.stravaUsed())
        model.addAttribute("title", "Wedstrijd")
        model.addAttribute("intro", RaceText.INTRO)
        model.addAttribute("safety", RaceText.SAFETY)
        model.addAttribute("predictionNote", RaceText.PREDICTION_NOTE)
        model.addAttribute("courseNote", RaceText.COURSE_NOTE)
        model.addAttribute("calmNote", RaceText.CALM_NOTE)
        model.addAttribute("candidateNote", RaceText.CANDIDATE_NOTE)
        model.addAttribute("p", page)
        model.addAttribute("goalCard", RaceGoalCardBuilder.build(o.goals, o.focus?.goal?.id, o.today))
        model.addAttribute("g", RaceGlossary.terms)
        model.addAttribute("glossary", RaceGlossary.forPage("/race"))
        model.addAttribute("today", o.today.toString())
        model.addAttribute("todayText", PerfDates.dayLong(o.today))
        val raceGoalKeep = o.focus?.goal?.id?.let { mapOf("goal" to it.toString()) }.orEmpty()
        windowModel(model, w, "/race", raceGoalKeep)
        val typed = RaceWindowSettings.changed(explicit).filterKeys { it != "chart" || !params["chart"].isNullOrBlank() }.mapValues { it.value.toString() }
        val keep = typed + raceGoalKeep + listOfNotNull(
            params["period"]?.takeIf { it.isNotBlank() }?.let { "period" to period },
            params["from"]?.takeIf { it.isNotBlank() }?.let { "from" to it },
            params["till"]?.takeIf { it.isNotBlank() }?.let { "till" to it },
        )
        model.addAttribute("keep", keep)
        model.addAttribute("periodKeep", typed + raceGoalKeep)
        model.addAttribute("windowsChanged", typed.isNotEmpty())
        model.addAttribute("periodValue", period)
        model.addAttribute("periodFrom", params["from"]?.takeIf { it.isNotBlank() })
        model.addAttribute("periodTill", params["till"]?.takeIf { it.isNotBlank() })
        model.addAttribute("pickAction", "/race")
        model.addAttribute("painMarkers", markers.pain())
        model.addAttribute("prepPage", url("/race/prep", w))
        model.addAttribute("otherPage", url("/race/history", w))
        model.addAttribute("version", o.algorithmVersion)
        return "race"
    }

    /**
     * The preparation page (improvement plan 2.6). One goal race in the middle; `goal` picks another one, including a
     * past goal, so the owner can compare it with the race that was run.
     */
    @GetMapping("/race/prep")
    fun prep(model: Model, @RequestParam params: Map<String, String>): String {
        // The period you look at (improvement plan 3.3) sets how many days the evolution chart shows; a typed "progress"
        // window under "Instellingen voor deze berekening" keeps winning.
        val explicit = RaceWindowSettings.from(params)
        val period = PeriodChoice.normalize(params["period"]?.takeIf { it.isNotBlank() } ?: DEFAULT_PERIOD)
        val w = prepWindows(params, explicit)
        val goalId = params["goal"]?.trim()?.toLongOrNull()
        val o = try { service.overview(w, goalId) } catch (e: Exception) { return loadError(model, "Voorbereiding", "prep", "/race/prep", e) }
        val page: PrepPage = PrepPageBuilder.build(o)
        model.addAttribute("stravaUsed", caps.stravaUsed())
        model.addAttribute("title", "Voorbereiding")
        model.addAttribute("intro", RaceText.PREP_INTRO)
        model.addAttribute("safety", RaceText.SAFETY)
        model.addAttribute("p", page)
        model.addAttribute("goalCard", RaceGoalCardBuilder.build(o.goals, o.focus?.goal?.id, o.today))
        model.addAttribute("g", RaceGlossary.terms)
        model.addAttribute("glossary", RaceGlossary.forPage("/race/prep"))
        model.addAttribute("today", o.today.toString())
        model.addAttribute("todayText", PerfDates.dayLong(o.today))
        windowModel(model, w, "/race/prep", o.focus?.goal?.id?.let { mapOf("goal" to it.toString()) }.orEmpty())
        val goalKeep = o.focus?.goal?.id?.let { mapOf("goal" to it.toString()) }.orEmpty()
        val typed = RaceWindowSettings.changed(explicit).filterKeys { it != "progress" || !params["progress"].isNullOrBlank() }.mapValues { it.value.toString() }
        model.addAttribute("keep", typed + goalKeep + listOfNotNull(
            params["period"]?.takeIf { it.isNotBlank() }?.let { "period" to period },
            params["from"]?.takeIf { it.isNotBlank() }?.let { "from" to it },
            params["till"]?.takeIf { it.isNotBlank() }?.let { "till" to it },
        ))
        model.addAttribute("periodKeep", typed + goalKeep)
        model.addAttribute("pickAction", "/race/prep")
        model.addAttribute("windowsChanged", typed.isNotEmpty())
        model.addAttribute("periodValue", period)
        model.addAttribute("periodFrom", params["from"]?.takeIf { it.isNotBlank() })
        model.addAttribute("periodTill", params["till"]?.takeIf { it.isNotBlank() })
        model.addAttribute("raceMarkers", markers.races())
        model.addAttribute("painMarkers", markers.pain())
        model.addAttribute("planPage", url("/race", w))
        model.addAttribute("historyPage", url("/race/history", w))
        model.addAttribute("otherPage", url("/race/history", w))
        model.addAttribute("version", o.algorithmVersion)
        return "race-prep"
    }

    @GetMapping("/race/history")
    fun history(model: Model, @RequestParam params: Map<String, String>): String {
        val w = RaceWindowSettings.from(params)
        val r = try { service.history(w) } catch (e: Exception) { return loadError(model, "Terugblik op wedstrijden", "history", "/race/history", e) }
        val page: HistoryPage = HistoryPageBuilder.build(r)
        model.addAttribute("title", "Terugblik op wedstrijden")
        model.addAttribute("intro", RaceText.INTRO_HISTORY)
        model.addAttribute("safety", RaceText.SAFETY)
        model.addAttribute("association", RaceText.ASSOCIATION)
        model.addAttribute("p", page)
        model.addAttribute("g", RaceGlossary.terms)
        model.addAttribute("glossary", RaceGlossary.forPage("/race/history"))
        windowModel(model, w, "/race/history")
        model.addAttribute("planPage", url("/race", w))
        model.addAttribute("prepPage", url("/race/prep", w))
        model.addAttribute("otherPage", url("/race", w))
        model.addAttribute("version", r.algorithmVersion)
        return "race-history"
    }

    /** A designed error state: the page keeps its head and tabs, says what failed and offers a retry. Nothing internal is shown. */
    private fun loadError(model: Model, title: String, tab: String, path: String, e: Exception): String {
        log.warn("Race page {} could not be built: {}", path, e.javaClass.simpleName)
        model.addAttribute("title", title)
        model.addAttribute("tab", tab)
        model.addAttribute("retryUrl", path)
        model.addAttribute("safety", RaceText.SAFETY)
        return "race-error"
    }

    @GetMapping("/race/data")
    @ResponseBody
    fun data(@RequestParam params: Map<String, String>): RaceData {
        val explicit = RaceWindowSettings.from(params)
        if (params["view"] == "prep") {
            val w = prepWindows(params, explicit)
            val o = service.overview(w, params["goal"]?.trim()?.toLongOrNull())
            return RaceData(o, service.history(w), PrepPageBuilder.build(o).charts)
        }
        val w = raceWindows(params, explicit)
        val o = service.overview(w)
        return RaceData(o, service.history(w), RacePageBuilder.build(o).charts)
    }

    @PostMapping("/race/goal")
    fun addGoal(
        @RequestParam distance: String,
        @RequestParam(required = false) custom: String?,
        @RequestParam date: String,
        @RequestParam(required = false) target: String?,
        @RequestParam(required = false) pace: String?,
        @RequestParam(required = false) name: String?,
        @RequestParam(required = false) back: String?,
        ra: RedirectAttributes,
    ): String {
        val parsed = readGoal(distance, custom, date, target, pace, name)
        val error = parsed.second ?: if (goals.findAll().size >= MAX_GOALS) "Er staan al $MAX_GOALS doelen. Verwijder er eerst een." else null
        if (error != null || parsed.first == null) {
            ra.addFlashAttribute("flashMessage", error ?: "Het doel begrijp ik niet.")
            ra.addFlashAttribute("flashType", "error")
            return "redirect:" + backOrPlan(back)
        }
        val saved = goals.save(parsed.first!!.meters, parsed.first!!.day, parsed.first!!.seconds, parsed.first!!.name)
        ra.addFlashAttribute("flashMessage", "Doel opgeslagen.")
        ra.addFlashAttribute("flashType", "success")
        return "redirect:" + backOrPlan(back, saved.id)
    }

    /** Changes an existing goal (improvement plan 2.6: set, change and remove). */
    @PostMapping("/race/goal/{id}")
    fun editGoal(
        @PathVariable id: Long,
        @RequestParam distance: String,
        @RequestParam(required = false) custom: String?,
        @RequestParam date: String,
        @RequestParam(required = false) target: String?,
        @RequestParam(required = false) pace: String?,
        @RequestParam(required = false) name: String?,
        @RequestParam(required = false) back: String?,
        ra: RedirectAttributes,
    ): String {
        val parsed = readGoal(distance, custom, date, target, pace, name)
        if (parsed.second != null || parsed.first == null) {
            ra.addFlashAttribute("flashMessage", parsed.second ?: "Het doel begrijp ik niet.")
            ra.addFlashAttribute("flashType", "error")
            return "redirect:" + backOrPlan(back, id)
        }
        val updated = goals.update(id, parsed.first!!.meters, parsed.first!!.day, parsed.first!!.seconds, parsed.first!!.name)
        if (updated == null) {
            ra.addFlashAttribute("flashMessage", "Dat doel bestaat niet meer. Ververs de pagina.")
            ra.addFlashAttribute("flashType", "error")
            return "redirect:" + backOrPlan(back)
        }
        ra.addFlashAttribute("flashMessage", "Doel aangepast.")
        ra.addFlashAttribute("flashType", "success")
        return "redirect:" + backOrPlan(back, id)
    }

    private data class GoalRequest(val meters: Double, val day: LocalDate, val seconds: Int?, val name: String?)

    /**
     * Reads and checks the goal form. The finishtime and the race pace are two ways to say the same thing; when both are
     * filled in they have to agree, otherwise the app would silently pick one (improvement plan 2.6).
     */
    private fun readGoal(distance: String, custom: String?, date: String, target: String?, pace: String?, name: String?): Pair<GoalRequest?, String?> {
        val meters = if (distance == "custom") custom?.trim()?.replace(',', '.')?.toDoubleOrNull()?.times(1000) else distance.toDoubleOrNull()
        val day = try { LocalDate.parse(date.trim()) } catch (e: DateTimeParseException) { null }
        val timeSeconds = RaceFmt.parseTime(target)
        val paceSeconds = RaceFmt.parsePaceKm(pace)
        val error = when {
            meters == null || meters < 1000 || meters > 100_000 -> "Kies een afstand tussen 1 en 100 km."
            day == null -> "Vul een geldige datum in."
            !target.isNullOrBlank() && (timeSeconds == null || timeSeconds < 60) -> "De doeltijd begrijp ik niet. Typ bijvoorbeeld 19:00 of 1:45:00."
            !pace.isNullOrBlank() && paceSeconds == null -> "Het doeltempo begrijp ik niet. Typ minuten:seconden per km, bijvoorbeeld 4:30."
            else -> null
        }
        if (error != null || meters == null || day == null) return null to error
        val fromPace = paceSeconds?.let { Math.round(meters / 1000 * it).toInt() }
        if (timeSeconds != null && fromPace != null && Math.abs(timeSeconds - fromPace) > maxOf(5, (timeSeconds * 0.01).toInt())) {
            val km = meters / 1000
            return null to "De doeltijd en het doeltempo spreken elkaar tegen: ${RaceFmt.time(timeSeconds.toDouble())} op ${RaceFmt.distanceLabel(meters)} " +
                "is ${RaceFmt.pace(timeSeconds / km)} per km, geen ${RaceFmt.pace(fromPace / km)}. Vul er één van de twee in."
        }
        return GoalRequest(meters, day, timeSeconds ?: fromPace, name) to null
    }

    /** The page that posted the form, so the preparation page keeps its own flow. Only the two known pages are accepted. */
    private fun backOrPlan(back: String?, goalId: Long? = null): String {
        val base = if (back?.trim() == "/race/prep") "/race/prep" else "/race"
        val query = if (base == "/race/prep" && goalId != null) "?goal=$goalId" else ""
        return base + query + "#doel"
    }

    @PostMapping("/race/goal/{id}/delete")
    fun deleteGoal(@PathVariable id: Long, @RequestParam(required = false) back: String?, ra: RedirectAttributes): String {
        goals.delete(id)
        ra.addFlashAttribute("flashMessage", "Doel verwijderd.")
        ra.addFlashAttribute("flashType", "success")
        return "redirect:" + backOrPlan(back)
    }

    /** Re-reads every Strava activity summary once, so race markings on old activities arrive (design P5-6). */
    @PostMapping("/race/strava-recheck")
    fun recheck(ra: RedirectAttributes): String {
        if (!caps.stravaUsed()) {
            ra.addFlashAttribute("flashMessage", "Je account gebruikt geen Strava, dus er is niets opgehaald.")
            ra.addFlashAttribute("flashType", "warning")
            return "redirect:/race#kandidaten"
        }
        val result = syncStravaData.executeFull()
        ra.addFlashAttribute(
            "flashMessage",
            "Markeringen opnieuw opgehaald: ${result.activitiesFetched} activiteiten bekeken, ${result.updatedActivities} bijgewerkt, ${result.newActivities} nieuw" +
                (if (result.errors.isNotEmpty()) ", ${result.errors.size} fout(en)" else "") + ".",
        )
        ra.addFlashAttribute("flashType", if (result.errors.isEmpty()) "success" else "warning")
        ra.addFlashAttribute("flashErrors", result.errors.take(20))
        return "redirect:/race#kandidaten"
    }

    private fun windowModel(model: Model, w: RaceWindows, path: String, extra: Map<String, String> = emptyMap()) {
        val changed = RaceWindowSettings.changed(w)
        model.addAttribute("spec", RaceWindowSettings.SPEC_BY_KEY)
        model.addAttribute("wv", RaceWindowSettings.values(w))
        model.addAttribute("keep", changed.mapValues { it.value.toString() } + extra)
        model.addAttribute("windowsChanged", changed.isNotEmpty())
        model.addAttribute("resetUrl", path)
        model.addAttribute("formAction", path)
    }

    private fun url(path: String, w: RaceWindows): String {
        val b = UriComponentsBuilder.fromPath(path)
        RaceWindowSettings.changed(w).forEach { (k, v) -> b.queryParam(k, v) }
        return b.encode().build().toUriString()
    }

    companion object {
        private val log = org.slf4j.LoggerFactory.getLogger(RaceController::class.java)
        const val MAX_GOALS = 20
        const val DEFAULT_PERIOD = "1y"
        val VERSION = RaceAlgorithm.VERSION
    }
}
