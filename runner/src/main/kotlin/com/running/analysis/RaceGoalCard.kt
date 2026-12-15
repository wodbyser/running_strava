package com.running.analysis

import com.running.strava.analysis.Format
import java.time.LocalDate
import java.util.Locale

/**
 * The one goal-race card, shown on Wedstrijd and on Voorbereiding (improvement plan 3.2). Both pages used to render the
 * same goal in their own shape ("Doelen" against "Doelwedstrijd"); one fragment fed by this view keeps them identical.
 */
data class GoalCardRow(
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

data class RaceGoalCard(
    val rows: List<GoalCardRow>,
    val selectedId: Long?,
    val selection: List<Pair<Long, String>>,
    val todayIso: String,
) {
    val empty: Boolean get() = rows.isEmpty()
}

object RaceGoalCardBuilder {
    private val STANDARD = listOf(5000.0, 10000.0, 21097.5, 42195.0)

    fun build(goals: List<GoalView>, selectedId: Long?, today: LocalDate): RaceGoalCard {
        val rows = goals.map { g -> row(g, selectedId) }
        return RaceGoalCard(rows, selectedId, rows.map { it.id to it.title }, today.toString())
    }

    private fun row(g: GoalView, selected: Long?): GoalCardRow {
        val event = g.goal
        val daysText = when {
            g.past -> "voorbij"
            g.daysToGo == 0L -> "vandaag"
            else -> "nog ${RaceFmt.days(g.daysToGo)}"
        }
        val status = when {
            g.past -> g.matchedRace?.let { "Gelopen: ${RaceFmt.time(it.movingSeconds.toDouble())}" }
                ?: "Voorbij, geen wedstrijd gevonden op deze datum"
            g.feasibility != null -> g.feasibility.band.text
            event.targetSeconds == null -> "Geen doeltijd ingevuld"
            else -> "Nog geen voorspelling om mee te vergelijken"
        }
        return GoalCardRow(
            id = event.id,
            title = event.name ?: RaceFmt.distanceLabel(event.distanceMeters),
            distanceLabel = RaceFmt.distanceLabel(event.distanceMeters),
            standardDistance = standardDistance(event.distanceMeters),
            customKm = customKm(event.distanceMeters),
            dateIso = event.date.toString(),
            dateText = PerfDates.dayLong(event.date),
            daysText = daysText,
            targetText = event.targetSeconds?.let { RaceFmt.time(it.toDouble()) } ?: "nog geen doel",
            paceText = event.targetPaceSecondsPerKm?.let { RaceFmt.pace(it) } ?: "nog geen doel",
            targetInput = event.targetSeconds?.let { Format.duration(it) } ?: "",
            name = event.name,
            status = status,
            past = g.past,
            selected = event.id == selected,
            matchText = if (g.past && g.matchedRace != null) "Gevonden in je Strava-data: ${g.matchedRace.name}" else null,
        )
    }

    private fun standardDistance(meters: Double): String = when {
        STANDARD.any { kotlin.math.abs(it - meters) < 1.0 } -> "%.0f".format(Locale.ROOT, meters)
        else -> "custom"
    }

    private fun customKm(meters: Double): String =
        if (STANDARD.any { kotlin.math.abs(it - meters) < 1.0 }) "" else "%.2f".format(Locale.ROOT, meters / 1000)
}
