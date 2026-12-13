package com.running.analysis

import com.running.strava.analysis.performance.TerrainClass
import java.util.Locale
import com.running.strava.analysis.Format
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.RunAggregates
import com.running.strava.domain.Activity
import com.running.strava.domain.Lap
import com.running.strava.domain.LapClassifier
import com.running.strava.domain.SessionClassifier
import com.running.strava.domain.SessionType
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.ZonedDateTime

@Service
class CoachService(
    private val activityRepository: ActivityRepository,
    private val garminRepository: com.running.garmin.spi.GarminRepository? = null,
    private val overrides: PhysiologyOverrides? = null,
) {

    data class RunnerProfile(
        val type: String,
        val description: String,
        val weeklyVolume: String,
        val frequency: String,
        val avgPace: String,
        val avgHr: String,
        val avgCadence: String,
        val totalDistance: String,
        val totalTime: String,
        val totalRuns: Int,
        val trainingSince: String,
        val longestRun: String,
        val terrainPreference: String,
        val classification: String,
        val intervalFrequency: String,
        val avgIntervalPace: String,
    )

    fun runnerProfile(runs: List<Activity>): RunnerProfile {
        val now = ZonedDateTime.now()
        val lastYear = HrZones.maxHrWindow(runs, now)
        val window = if (runs.any { it.startDate.isAfter(now.minusYears(1)) }) WINDOW_12M else "alle data (geen runs in de laatste 12 maanden)"
        val lapsByActivity = activityRepository.findLapsForActivities(runs.map { it.id })
        return buildRunnerProfile(lastYear, runs, lapsByActivity, window)
    }

    private fun buildRunnerProfile(recent: List<Activity>, all: List<Activity>, lapsByActivity: Map<Long, List<Lap>>, window: String): RunnerProfile {
        if (recent.isEmpty()) {
            return RunnerProfile(
                type = "Onbekend", description = "Geen trainingsdata beschikbaar.",
                weeklyVolume = "-", frequency = "-", avgPace = "-", avgHr = "-", avgCadence = "-",
                totalDistance = "-", totalTime = "-", totalRuns = 0, trainingSince = "-",
                longestRun = "-", terrainPreference = "-", classification = "-",
                intervalFrequency = "-", avgIntervalPace = "-",
            )
        }

        val now = ZonedDateTime.now()
        val agg = RunAggregates.of(recent)
        val recentDist = agg.totalDistanceMeters
        val recentFirst = recent.minOf { it.startDate }
        val recentWeeks = Duration.between(recentFirst, now).toDays() / 7.0
        val weeklyKm = if (recentWeeks >= 1) recentDist / 1000 / recentWeeks else recentDist / 1000
        val runsPerWeek = recent.size.toDouble() / recentWeeks.coerceAtLeast(1.0)

        val avgElevPerKm = if (recentDist > 0) recent.sumOf { it.totalElevationGain.toDouble() } / (recentDist / 1000) else 0.0
        val terrainPref = when {
            avgElevPerKm < 5 -> "Vlak"
            avgElevPerKm < 15 -> "Heuvelachtig"
            else -> "Bergachtig"
        }

        val longestRun = all.maxByOrNull { it.distance }
        val longestRunStr = longestRun?.let { "%.2f km".format(Locale.ROOT, it.distance / 1000) } ?: "-"
        val totalDistance = all.sumOf { it.distance.toDouble() }
        val totalTime = all.sumOf { it.movingTime.toLong() }

        val firstDate = all.minOf { it.startDate }
        val monthsTraining = Duration.between(firstDate, now).toDays() / 30
        val trainingSince = if (monthsTraining >= 12) "${monthsTraining / 12}j ${monthsTraining % 12}mnd" else "${monthsTraining}mnd"

        val classification = when {
            weeklyKm < 15 -> "< 15 km/week"
            weeklyKm < 30 -> "15-30 km/week"
            weeklyKm < 50 -> "30-50 km/week"
            weeklyKm < 70 -> "50-70 km/week"
            else -> "≥ 70 km/week"
        }

        val paceStr = Format.pace(agg.avgSpeedMs)
        val avgHr = agg.avgHr
        val avgCadence = agg.avgCadenceSpm

        val baseline = PersonalBaselines.of(activityRepository, garminRepository, overrides)
        val intervalSessions = recent.filter { SessionClassifier.classify(lapsByActivity[it.id].orEmpty(), it.workoutType, TerrainClass.elevationPerKm(it), it, baseline) == SessionType.INTERVAL }
        val intervalSessionsPerWeek = intervalSessions.size / recentWeeks.coerceAtLeast(1.0)
        // Contiguous rep laps (auto-lap) count as one rep.
        val reps = intervalSessions.flatMap { a -> LapClassifier.realReps(lapsByActivity[a.id].orEmpty(), a.workoutType, TerrainClass.elevationPerKm(a), baseline) }
        val repTime = reps.sumOf { it.movingTime }
        val avgIntervalSpeed = if (repTime > 0) reps.sumOf { it.distance.toDouble() } / repTime else null
        val intervalPaceStr = Format.pace(avgIntervalSpeed)
        val intervalFrequencyStr = if (intervalSessions.isNotEmpty()) "%.1fx/week".format(Locale.ROOT, intervalSessionsPerWeek) else "Geen"

        val profileType = when {
            avgElevPerKm >= 15 -> "Berggeit"
            intervalSessionsPerWeek >= 0.4 && avgIntervalSpeed != null -> "Intervaltrainer"
            (agg.avgSpeedMs ?: 0.0) > 4.5 -> "Snelheidsduivel"
            (agg.avgSpeedMs ?: 0.0) > 3.5 -> "Tempoloper"
            weeklyKm >= 40 -> "Uithoudingsatleet"
            runsPerWeek >= 5 -> "Frequente loper"
            else -> "Allround loper"
        }

        val description = buildString {
            append("<p><strong>$profileType</strong> <span class=\"text-muted\">(app-label op basis van vaste vuistregels)</span> &mdash; ")
            append("Je loopt gemiddeld <strong>${"%.1f".format(Locale.ROOT, weeklyKm)} km</strong> per week ")
            append("over <strong>${"%.1f".format(Locale.ROOT, runsPerWeek)}x</strong> per week. ")
            append("Je gemiddelde tempo (totale afstand / totale tijd) is <strong>$paceStr</strong>")
            if (avgHr != null) append(" bij gemiddeld <strong>${Format.hr(avgHr)}</strong> (${agg.hrCount} van ${recent.size} runs met HR)")
            append(".</p>")
            append("<p>Je trainingsgebied is <strong>${terrainPref.lowercase()}</strong>")
            if (avgCadence != null) append(" met een cadans van <strong>${"%.0f".format(Locale.ROOT, avgCadence)} spm</strong> (stappen per minuut, beide voeten)")
            append(". Je langste run ooit is <strong>$longestRunStr</strong>. ")
            append("Je bent actief sinds <strong>$trainingSince</strong> ")
            append("met <strong>${all.size} runs</strong>, ")
            append("<strong>${"%.0f".format(Locale.ROOT, totalDistance / 1000)} km</strong> ")
            append("en <strong>${Format.duration(totalTime)}</strong> (u:mm:ss) bewegingstijd in totaal.</p>")
            if (intervalSessions.isNotEmpty()) {
                append("<p>De app herkende gemiddeld <strong>${"%.1f".format(Locale.ROOT, intervalSessionsPerWeek)}x</strong> per week ")
                append("een intervaltraining (automatisch herkend uit rondes), met een gemiddeld reptempo van <strong>$intervalPaceStr</strong>.</p>")
            } else {
                append("<p class=\"text-muted\">Geen intervaltrainingen herkend ($window; herkenning vereist rondes/laps).</p>")
            }
            append("<p class=\"text-muted\">Weekvolume-categorie: <strong>$classification</strong> &mdash; ")
            append("profiel gebaseerd op $window. Het profieltype is een app-label, geen wetenschappelijke classificatie.</p>")
        }

        return RunnerProfile(
            type = profileType,
            description = description,
            weeklyVolume = "%.1f km".format(Locale.ROOT, weeklyKm),
            frequency = "%.1fx/week".format(Locale.ROOT, runsPerWeek),
            avgPace = paceStr,
            avgHr = Format.hr(avgHr),
            avgCadence = avgCadence?.let { "%.0f spm".format(Locale.ROOT, it) } ?: "-",
            totalDistance = "%.1f km".format(Locale.ROOT, totalDistance / 1000),
            totalTime = Format.duration(totalTime),
            totalRuns = all.size,
            trainingSince = trainingSince,
            longestRun = longestRunStr,
            terrainPreference = terrainPref,
            classification = classification,
            intervalFrequency = intervalFrequencyStr,
            avgIntervalPace = intervalPaceStr,
        )
    }

    companion object {
        const val WINDOW_12M = "laatste 12 maanden"
    }
}
