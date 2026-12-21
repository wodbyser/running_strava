package com.running.analysis

import com.running.race.EvolutionSource
import com.running.race.EvolutionVerdict
import com.running.race.GoalBand
import com.running.race.GoalEvolution
import com.running.race.Prediction
import com.running.race.RaceGoal
import com.running.strava.analysis.Format
import java.time.LocalDate
import java.util.Locale
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

data class PrepGoalView(
    val id: Long,
    val title: String,
    val distanceLabel: String,
    val standardDistance: String,
    val customKm: String,
    val dateIso: String,
    val dateText: String,
    val daysText: String,
    val targetText: String,
    val paceText: String,
    val targetInput: String,
    val name: String?,
    val status: String,
    val past: Boolean,
    val selected: Boolean,
    val matchText: String?,
)

data class PrepTileView(val label: String, val value: String, val sub: String, val css: String, val empty: Boolean)

data class PrepHeroView(val css: String, val headline: String, val sub: String, val facts: List<Pair<String, String>>, val lines: List<String>)

data class PrepEvolutionView(
    val headline: String,
    val lines: List<String>,
    val changeText: String?,
    val sourceText: String?,
    val goalSetText: String?,
    val hasChart: Boolean,
)

data class PrepPage(
    val hero: PrepHeroView,
    val hasGoal: Boolean,
    val goals: List<PrepGoalView>,
    val selectedId: Long?,
    val selection: List<Pair<Long, String>>,
    val evolution: PrepEvolutionView?,
    val tiles: List<PrepTileView>,
    val fitnessCss: String,
    val parts: List<PartView>,
    val recovery: BlockView?,
    val recoveryNote: String,
    val raceRows: List<OutcomeRowView>,
    val raceLead: String,
    val accuracyLines: List<String>,
    val honesty: List<String>,
    val charts: Map<String, Any?>,
    val coverage: List<String>,
    val goalHasTarget: Boolean = false,
)

/**
 * The preparation page (improvement plan 2.6): one goal race in the middle, with the current prediction, the goal, the
 * evolution towards it, the recent races, the training, the load and the recovery. Nothing here promises a schedule or
 * an improvement: the page shows what the data says and what the owner's own history did.
 */
object PrepPageBuilder {
    /** A goal is not a measurement: when it is missing the tile says so in its own words (improvement plan 3.6). */
    private const val NO_GOAL = "nog geen doel"

    private val STANDARD = listOf(5000.0, 10000.0, 21097.5, 42195.0)

    fun build(o: RaceOverview): PrepPage {
        val focus = o.focus
        val goal = focus?.goal
        val goals = o.goals.map { row(it, focus?.goal?.id) }
        val evolutionView = if (goal == null || o.evolution == null) null else evolutionOf(o.evolution, o, goal.targetSeconds != null)
        val forecast = focus?.forecast ?: goal?.let { g -> o.forecasts.firstOrNull { it.distanceMeters == g.distanceMeters } }
        val raceRows = if (goal == null) emptyList() else comparableRaces(o, goal)
        return PrepPage(
            hero(o, evolutionView),
            goal != null,
            goals,
            focus?.goal?.id,
            goals.map { it.id to it.title },
            evolutionView,
            if (goal == null) emptyList() else tiles(o, goal, forecast),
            RaceFmt.levelCss(o.fitness.level),
            o.fitness.parts.map { RacePageBuilder.partView(it) },
            recoveryBlock(o),
            "Herstel en fitheid staan los van elkaar: het eerste verandert in dagen, het tweede in weken. ${RaceText.SAFETY}",
            raceRows,
            raceLead(goal, raceRows.size),
            accuracyLines(o),
            honesty(),
            charts(o, goal),
            coverage(o),
            goal?.targetSeconds != null,
        )
    }

    private fun recoveryBlock(o: RaceOverview): BlockView? = o.recovery?.let { r ->
        BlockView(
            "Herstel op korte termijn (wedstrijdtempo)", r.level.text, RaceFmt.levelCss(r.level),
            r.parts.map {
                PartView(
                    it.title, it.stance.text,
                    when (it.stance) {
                        com.running.load.Stance.AGAINST -> "tone-bad"
                        com.running.load.Stance.FOR -> "tone-good"
                        else -> "tone-none"
                    },
                    it.detail,
                )
            },
        )
    }

    private fun row(g: GoalView, selected: Long?): PrepGoalView {
        val event = g.goal
        val daysText = when {
            g.past -> "voorbij"
            g.daysToGo == 0L -> "vandaag"
            else -> "nog ${RaceFmt.days(g.daysToGo)}"
        }
        val status = when {
            g.past -> g.matchedRace?.let { "Gemeten: ${RaceFmt.measured(it)}" } ?: "Voorbij, geen wedstrijd gevonden op deze datum"
            g.feasibility != null -> g.feasibility.band.text
            event.targetSeconds == null -> "Geen doeltijd ingevuld"
            else -> "Nog geen voorspelling om mee te vergelijken"
        }
        return PrepGoalView(
            event.id,
            event.name ?: RaceFmt.distanceLabel(event.distanceMeters),
            RaceFmt.distanceLabel(event.distanceMeters),
            standardDistance(event.distanceMeters),
            customKm(event.distanceMeters),
            event.date.toString(),
            PerfDates.day(event.date),
            daysText,
            event.targetSeconds?.let { RaceFmt.time(it.toDouble()) } ?: NO_GOAL,
            event.targetPaceSecondsPerKm?.let { RaceFmt.pace(it) } ?: NO_GOAL,
            event.targetSeconds?.let { Format.duration(it) } ?: "",
            event.name,
            status,
            g.past,
            event.id == selected,
            if (g.past && g.matchedRace != null) "Gevonden in je Strava-data: ${g.matchedRace.name}" else null,
        )
    }

    private fun standardDistance(m: Double): String = STANDARD.firstOrNull { abs(it - m) < 1.0 }?.let { distanceOption(it) } ?: "custom"

    private fun distanceOption(m: Double): String = when {
        abs(m - 5000.0) < 1 -> "5000"
        abs(m - 10000.0) < 1 -> "10000"
        abs(m - 21097.5) < 1 -> "21097.5"
        else -> "42195"
    }

    private fun customKm(m: Double): String = "%.2f".format(Locale.ROOT, m / 1000).trimEnd('0').trimEnd('.')

    private fun hero(o: RaceOverview, evolution: PrepEvolutionView?): PrepHeroView {
        val focus = o.focus
        if (focus == null) {
            return PrepHeroView(
                "tone-neutral",
                "Nog geen doelwedstrijd",
                "Kies hieronder een wedstrijd om te volgen. De app zet dan je voorspelling, je doel, je training, je belasting en je herstel naast elkaar.",
                emptyList(), emptyList(),
            )
        }
        val goal = focus.goal
        val title = (goal.name ?: RaceFmt.distanceLabel(goal.distanceMeters)) + " op " + PerfDates.day(goal.date)
        val head = when {
            focus.past -> "$title, voorbij"
            focus.daysToGo == 0L -> "$title, vandaag"
            else -> "$title, nog ${RaceFmt.days(focus.daysToGo)}"
        }
        val forecast = focus.forecast ?: o.forecasts.firstOrNull { it.distanceMeters == goal.distanceMeters }
        val prediction = forecast?.prediction
        val sub = when {
            focus.past -> focus.matchedRace?.let { race ->
                "Gemeten: ${RaceFmt.measured(race)} (${RaceFmt.pace(race.movingSeconds.toDouble() / (race.distanceMeters / 1000))} per km)." +
                    if (RaceFmt.differsFromAnnounced(race.distanceMeters, goal.distanceMeters)) " Aangekondigd was ${RaceFmt.distanceLabel(goal.distanceMeters)}; het gemeten parcours was ${if (race.distanceMeters < goal.distanceMeters) "korter" else "langer"}, dus dit is geen officiële uitslag over ${RaceFmt.distanceLabel(goal.distanceMeters)}." else ""
            } ?: "Deze wedstrijd is voorbij; er staat geen gemarkeerde wedstrijd op die datum in je gegevens."
            prediction == null -> "Voor deze afstand zijn er nog te weinig ankers voor een voorspelling. Je doel en je training staan er wel."
            else -> "Je huidige voorspelling is ${RaceFmt.time(prediction.seconds)}" +
                (if (forecast.rangeLowSeconds != null && forecast.rangeHighSeconds != null) " (bandbreedte ${RaceFmt.time(forecast.rangeLowSeconds)} tot ${RaceFmt.time(forecast.rangeHighSeconds)})" else "") + "."
        }
        val facts = ArrayList<Pair<String, String>>()
        facts += (if (focus.past) "Aangekondigde afstand" else "Afstand") to RaceFmt.distanceLabel(goal.distanceMeters)
        facts += "Datum" to PerfDates.dayLong(goal.date)
        facts += "Doel" to (goal.targetSeconds?.let { RaceFmt.time(it.toDouble()) } ?: "geen doeltijd")
        goal.targetPaceSecondsPerKm?.let { facts += "Doeltempo" to "${RaceFmt.pace(it)} per km" }
        prediction?.let { facts += "Voorspelling" to RaceFmt.time(it.seconds) }

        val lines = ArrayList<String>()
        if (focus.past) {
            focus.matchedRace?.let { race ->
                val predicted = o.outcomes.firstOrNull { it.race.id == race.id }?.predictedSeconds
                lines += if (predicted == null) "Voor deze wedstrijd bestond er geen voorspelling van vóór de dag."
                else "Voorspeld vóór de wedstrijd: ${RaceFmt.time(RacePredictorRound.round(predicted))}, gelopen: " +
                    "${RaceFmt.time(race.movingSeconds.toDouble())} (${RaceFmt.pct((race.movingSeconds - predicted) / predicted * 100)})."
            }
        } else {
            lines += RacePageBuilder.feasibilityLines(focus.feasibility, goal.targetSeconds)
        }
        evolution?.let { view -> (view.changeText ?: view.lines.firstOrNull())?.let { lines += it } }
        return PrepHeroView(
            when {
                focus.past -> "tone-neutral"
                focus.feasibility == null -> "tone-none"
                focus.feasibility.band == GoalBand.INSIDE -> "tone-neutral"
                else -> "tone-uncertain"
            },
            head, sub, facts, lines,
        )
    }

    private fun tiles(o: RaceOverview, goal: RaceGoal, forecast: DistanceForecast?): List<PrepTileView> {
        val prediction = forecast?.prediction
        val tiles = ArrayList<PrepTileView>()
        tiles += if (prediction == null) {
            PrepTileView("Voorspelling nu", PerformanceText.NO_MEASUREMENT, "Te weinig ankers voor een voorspelling", "tone-none", true)
        } else {
            PrepTileView(
                "Voorspelling nu", RaceFmt.time(prediction.seconds),
                if (forecast.rangeLowSeconds != null && forecast.rangeHighSeconds != null) {
                    "Bandbreedte ${RaceFmt.time(forecast.rangeLowSeconds)} tot ${RaceFmt.time(forecast.rangeHighSeconds)}"
                } else {
                    "Zonder bandbreedte: te weinig ankers voor een spreiding"
                },
                "tone-none", false,
            )
        }
        val targetSeconds = goal.targetSeconds
        tiles += if (targetSeconds == null) {
            PrepTileView("Je doel", NO_GOAL, "Vul een doeltijd in om je doel tegenover de voorspelling te zien", "tone-none", true)
        } else {
            PrepTileView("Je doel", RaceFmt.time(targetSeconds.toDouble()), "${RaceFmt.pace(goal.targetPaceSecondsPerKm)} per km", "tone-none", false)
        }
        val feas = o.focus?.takeIf { it.goal.id == goal.id }?.feasibility
        tiles += if (feas == null) {
            PrepTileView("Doel tegenover voorspelling", NO_GOAL, "Vul een doeltijd in en zorg voor een voorspelling", "tone-none", true)
        } else {
            PrepTileView(
                "Doel tegenover voorspelling",
                if (feas.needPct < 0) "${RaceFmt.d1(abs(feas.needPct))} % sneller nodig" else "${RaceFmt.d1(abs(feas.needPct))} % ruimte",
                feas.band.text + (feas.gapPct?.let { " (${RaceFmt.pct(it)} tegenover de rand)" } ?: ""),
                if (feas.band == GoalBand.INSIDE) "tone-good" else "tone-uncertain", false,
            )
        }
        tiles += PrepTileView(
            "Tot de start",
            when {
                o.focus?.past == true -> "voorbij"
                o.focus?.daysToGo == 0L -> "vandaag"
                else -> RaceFmt.days(o.focus?.daysToGo ?: 0)
            },
            PerfDates.dayLong(goal.date), "tone-none", false,
        )
        tiles += if (o.loadPct == null) {
            PrepTileView("Belasting laatste 7 dagen", PerformanceText.NO_MEASUREMENT, "Te weinig dagen met hartslag om te vergelijken", "tone-none", true)
        } else {
            PrepTileView("Belasting laatste 7 dagen", Format.percent(o.loadPct, 0), "van je gemiddelde week van de 4 weken daarvoor", "tone-none", false)
        }
        tiles += if (o.daysSinceHard == null) {
            PrepTileView("Laatste harde sessie", PerformanceText.NO_MEASUREMENT, "Geen harde sessie gevonden", "tone-none", true)
        } else {
            PrepTileView(
                "Laatste harde sessie",
                when (o.daysSinceHard) {
                    0 -> "vandaag"
                    1 -> "1 dag geleden"
                    else -> "${o.daysSinceHard} dagen geleden"
                },
                "Harde sessies tellen mee voor je herstel", "tone-none", false,
            )
        }
        return tiles
    }

    private fun evolutionOf(e: GoalEvolution, o: RaceOverview, hasTarget: Boolean): PrepEvolutionView {
        val label = RaceFmt.distanceLabel(e.distanceMeters)
        val frozenCount = e.frozen.size
        val weeklyCount = e.weekly.size
        val sourceText = when (e.source) {
            EvolutionSource.FROZEN -> "Bron: de voorspellingen die de app elke dag vastlegde (${frozenCount} dagen). Die zijn achteraf niet herberekend."
            EvolutionSource.WALK_FORWARD -> "Bron: de wekelijkse herberekening met alleen de gegevens van dat moment (${weeklyCount} weken)."
            null -> null
        }
        val goalSetText = e.goalSetOn?.let { set ->
            if (set.isBefore(e.from)) "Je stelde dit doel in op ${PerfDates.day(set)}, voor de periode hieronder."
            else "Je stelde dit doel in op ${PerfDates.day(set)}."
        }
        val lines = ArrayList<String>()
        val headline: String
        val changeText: String? = when (e.verdict) {
            EvolutionVerdict.FASTER, EvolutionVerdict.SLOWER, EvolutionVerdict.STABLE -> {
                val direction = when (e.verdict) {
                    EvolutionVerdict.FASTER -> "sneller"
                    EvolutionVerdict.SLOWER -> "trager"
                    else -> "verschil"
                }
                val from = pointDate(e, e.firstDate!!)
                val till = pointDate(e, e.lastDate!!)
                "Van ${RaceFmt.time(RacePredictorRound.round(e.firstSeconds!!))} ($from) naar ${RaceFmt.time(RacePredictorRound.round(e.lastSeconds!!))} ($till): " +
                    "${RaceFmt.d1(abs(e.changePct ?: 0.0))} % $direction in ${weeksText(e.weeks ?: 0.0)}."
            }
            else -> null
        }
        when (e.verdict) {
            EvolutionVerdict.FASTER, EvolutionVerdict.SLOWER, EvolutionVerdict.STABLE -> {
                headline = when (e.verdict) {
                    EvolutionVerdict.FASTER -> "Je voorspelling werd sneller"
                    EvolutionVerdict.SLOWER -> "Je voorspelling werd trager"
                    else -> "Je voorspelling blijft nagenoeg gelijk"
                }
                lines += if (e.clear) {
                    "Dat verschil is groter dan de ${RaceFmt.d1(e.thresholdPct)} % die de app als grens voor dagelijkse ruis aanhoudt, dus de richting is in je eigen cijfers zichtbaar."
                } else {
                    "Dat is kleiner dan de ${RaceFmt.d1(e.thresholdPct)} % die de app als grens voor dagelijkse ruis aanhoudt. Je ziet dus geen duidelijke verandering."
                }
                val mae = o.accuracy.mainMaePct
                val change = abs(e.changePct ?: 0.0)
                if (o.accuracy.enough && mae != null && mae > 0) {
                    lines += "Onthoud de schaal: bij je eerdere wedstrijden zat de voorspelling er gemiddeld ${RaceFmt.d1(mae)} % naast. " +
                        if (change < mae) "Het verschil van ${RaceFmt.d1(change)} % is kleiner dan die fout, dus het zegt nog weinig."
                        else "Het verschil van ${RaceFmt.d1(change)} % is groter dan die fout, maar het blijft een schatting."
                }
                val need = o.focus?.feasibility?.needPct
                if (need != null && need < 0 && e.verdict != EvolutionVerdict.FASTER) {
                    lines += "Je doel vraagt nog ${RaceFmt.d1(abs(need))} % verbetering tegenover je huidige voorspelling."
                }
            }
            EvolutionVerdict.TOO_SHORT -> {
                headline = "Nog te kort om iets te zeggen"
                lines += "Er zijn ${frozenCount} vastgelegde dagen en ${weeklyCount} weken met een voorspelling voor $label. Voor een richting vraagt de app " +
                    "${e.minFrozenPoints} vastgelegde dagen over ${e.minFrozenDays} dagen, of ${e.minWeeks} weken. Kom terug als er meer is."
            }
            EvolutionVerdict.NO_DATA -> {
                headline = "Nog geen evolutie om te tonen"
                lines += "De app vond voor $label geen voorspelling in deze periode. Dat komt door te weinig ankers (wedstrijden, snelste stukken of harde runs) in de gekozen periode."
            }
        }
        if (e.hasFrozen && e.source == EvolutionSource.WALK_FORWARD && frozenCount > 0) {
            lines += "De stippen zijn de voorspellingen die de app al elke dag vastlegde; die reeks is nog te kort om de richting te bepalen."
        }
        if (e.hasLine || e.hasFrozen) {
            lines += if (hasTarget) "In de grafiek is omhoog sneller. De streepjeslijn is je doeltempo." else "In de grafiek is omhoog sneller."
        }
        return PrepEvolutionView(headline, lines, changeText, sourceText, goalSetText, e.hasLine || e.hasFrozen)
    }

    private fun pointDate(e: GoalEvolution, d: LocalDate): String =
        if (e.source == EvolutionSource.WALK_FORWARD) "week van ${PerfDates.day(d)}" else PerfDates.day(d)

    private fun weeksText(weeks: Double): String {
        val rounded = Math.round(weeks * 10) / 10.0
        if (abs(rounded - 1.0) < 0.001) return "1 week"
        return if (abs(rounded - Math.round(rounded)) < 0.05) "${Math.round(rounded)} weken"
        else Format.decimal(rounded, 1, unit = "weken")
    }

    private fun comparableRaces(o: RaceOverview, goal: RaceGoal): List<OutcomeRowView> =
        o.outcomes.filter { !it.trail && it.race.distanceMeters > 0 && (goal.distanceMeters / it.race.distanceMeters) in (1 / 1.5)..1.5 }
            .sortedByDescending { it.race.startEpochSeconds }
            .map { outcome ->
                val error = outcome.errorPct
                OutcomeRowView(
                    outcome.race.id, PerfDates.day(outcome.race.date), outcome.race.name, RaceFmt.kmMeasured(outcome.race.distanceMeters),
                    outcome.predictedSeconds?.let { p -> RaceFmt.time(RacePredictorRound.round(p)) } ?: PerformanceText.NO_MEASUREMENT, RaceFmt.time(outcome.actualSeconds),
                    error?.let { v -> RaceFmt.pct(v) } ?: PerformanceText.NO_MEASUREMENT, if (error == null) "" else if (error < 0) "tone-good" else "tone-uncertain",
                    if (outcome.predictedSeconds == null) "geen voorspelling vóór deze wedstrijd" else null,
                )
            }

    private fun raceLead(goal: RaceGoal?, n: Int): String = when {
        goal == null -> "Kies eerst een doelwedstrijd."
        n == 0 -> "Je hebt nog geen gemarkeerde wedstrijd op ongeveer deze afstand. De voorspelling rust dan alleen op trainingen en snelste stukken."
        n == 1 -> "Eén eerdere wedstrijd op ongeveer deze afstand, met de voorspelling van vóór die dag. Eén punt zegt nog weinig over een patroon."
        else -> "$n eerdere wedstrijden op ongeveer deze afstand, elk met de voorspelling van vóór die dag."
    }

    private fun accuracyLines(o: RaceOverview): List<String> {
        val acc = o.accuracy
        val out = ArrayList<String>()
        out += RaceText.recomputedHeadline(acc)
        out += RaceText.loggedLine(o.loggedSummary)
        return out
    }

    private fun honesty(): List<String> = listOf(
        RaceText.PREP_PROMISE,
        "De doeltijd is wat je zelf invult. De voorspelling, de bandbreedte en het doelverschil komen uit je eigen ankers en uit je eigen fouten bij eerdere wedstrijden.",
        Prediction.NOTE,
        "Een richting in je voorspelling is geen garantie voor de wedstrijddag: weer, parcours, de dag zelf en je gezondheid maken het verschil.",
    )

    private fun charts(o: RaceOverview, goal: RaceGoal?): Map<String, Any?> {
        val evo = o.evolution ?: return emptyMap()
        if (goal == null) return emptyMap()
        val points = (evo.weekly.map { it.date } + evo.frozen.map { it.date }).distinct().sorted()
        if (points.isEmpty()) return emptyMap()
        val first = points.first()
        val days = ChronoUnit.DAYS.between(first, points.last()).toInt() + 1
        val dates = (0 until days).map { first.plusDays(it.toLong()) }
        val index = dates.withIndex().associate { it.value to it.index }
        val perKm = evo.distanceMeters / 1000
        val line = arrayOfNulls<Double>(dates.size)
        evo.weekly.forEach { point -> index[point.date]?.let { line[it] = point.seconds / perKm } }
        val dots = arrayOfNulls<Double>(dates.size)
        evo.frozen.forEach { point -> index[point.date]?.let { dots[it] = point.seconds / perKm } }
        val goalPace = goal.targetPaceSecondsPerKm
        val all = line.filterNotNull() + dots.filterNotNull() + listOfNotNull(goalPace)
        val step = paceStep((all.maxOrNull() ?: 0.0) - (all.minOrNull() ?: 0.0))
        val min = floor(((all.minOrNull() ?: 0.0) - step / 2) / step) * step
        val max = ceil(((all.maxOrNull() ?: 0.0) + step / 2) / step) * step
        return mapOf(
            "labels" to dates.map { it.toString() },
            "predicted" to line.toList(),
            "frozen" to dots.toList(),
            "goal" to goalPace,
            "min" to min,
            "max" to max,
            "step" to step,
            "distance" to RaceFmt.distanceLabel(evo.distanceMeters),
        )
    }

    /** A round tick step (seconds per km) that gives about four to seven ticks. */
    private fun paceStep(range: Double): Double =
        listOf(2.0, 5.0, 10.0, 15.0, 30.0, 60.0).firstOrNull { range / it <= 6 } ?: 120.0

    private fun coverage(o: RaceOverview): List<String> = listOf(
        "${o.runCount} runs bekeken, waarvan ${o.raceCount} gemarkeerd als wedstrijd op Strava.",
        "${o.anchors.size} ankers in de laatste ${o.windows.anchorDays} dagen.",
        "Elke keer dat je deze pagina opent met de standaardperiodes, legt de app je voorspelling voor deze afstand vast. Zo groeit de evolutie met echte, niet herberekende punten.",
        "Alleen wedstrijden die je zelf op Strava als wedstrijd markeert tellen als wedstrijd. Trailwedstrijden tellen niet mee voor wegvoorspellingen.",
    )
}
