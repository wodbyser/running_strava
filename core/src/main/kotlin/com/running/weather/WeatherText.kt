package com.running.weather

import com.running.strava.analysis.Format
import kotlin.math.abs

/**
 * One Dutch wording for weather and wind, shared by the activity page, the run analysis page, the deviation
 * explanations and the AI prompt. All numbers use the central [Format] helpers (Dutch decimal comma).
 *
 * Weather comes from an external model at the start location/time, never from a sensor on the runner; the text says
 * so explicitly. The wind effect is an APP PROPOSAL, not a validated running model. When GPS quality or weather
 * resolution limits the estimate, the wording says so (no false precision).
 */
object WeatherText {
    /** Rounded component must be at least 1 km/u to support a headwind/tailwind label in the text. */
    private const val MIN_PRINTED_COMPONENT_KMH = 0.5

    /** Strava-style summary, e.g. "Regenachtig, 3 °C. Gevoelstemperatuur: -7 °C. Luchtvochtigheid: 94 %. Wind: 32,0 km/u vanuit ZO." */
    fun summary(weather: Weather): String = buildString {
        val condition = weather.condition.takeIf { it != WeatherCondition.UNKNOWN }?.label
        val temp = Format.temperature(weather.temperatureC, 0)
        append(if (condition != null) "$condition, $temp." else "$temp.")
        weather.apparentTemperatureC?.let { append(" Gevoelstemperatuur: ${Format.temperature(it, 0)}.") }
        weather.humidityPct?.let { append(" Luchtvochtigheid: ${Format.decimal(it, 0)} %.") }
        weather.windSpeedKmh?.let { speed ->
            val direction = weather.windDirectionDeg?.let { " vanuit ${Wind.compassLabel(it)}" } ?: ""
            append(" Wind: ${Format.decimal(speed, 1, unit = "km/u")}$direction.")
        }
        weather.windGustKmh?.let { gust ->
            if (weather.windSpeedKmh != null && gust > weather.windSpeedKmh!!) {
                append(" Windstoten tot ${Format.decimal(gust, 0, unit = "km/u")}.")
            }
        }
    }

    /** Short value for a metric tile: "Regenachtig, 3 °C · wind ZO 32,0 km/u". */
    fun short(weather: Weather): String {
        val condition = weather.condition.takeIf { it != WeatherCondition.UNKNOWN }?.label
        val temp = Format.temperature(weather.temperatureC, 0)
        val first = if (condition != null) "$condition, $temp" else temp
        val wind = weather.windSpeedKmh?.let { speed ->
            val dir = weather.windDirectionDeg?.let { Wind.compassLabel(it) + " " } ?: ""
            "wind $dir${Format.decimal(speed, 1, unit = "km/u")}"
        }
        return if (wind != null) "$first · $wind" else first
    }

    /** Short single-run value for the watch's Strava temperature stream, kept apart from the external weather. */
    fun sensorShort(tempC: Double): String = "${Format.temperature(tempC, 1)} (meting horloge)"

    /**
     * Single-run note for the watch's Strava temperature stream, with its source. This is a sensor measurement for
     * display on this run only; comparisons between runs use the external weather temperature.
     */
    fun sensorTemperature(tempC: Double): String =
        "Temperatuur op het horloge: ${Format.temperature(tempC, 1)} (Strava-temperatuurstroom, meting aan de loper; alleen voor deze run, niet gebruikt om runs te vergelijken)."

    /** Source line shown under the weather: external model, hourly value at the start, not a measurement at the runner. */
    fun sourceNote(weather: Weather): String = when (weather.source.uppercase()) {
        "OPEN_METEO" -> "Weerdata: Open-Meteo (extern weermodel), uurwaarde op het startpunt en startuur; geen meting aan de loper."
        else -> "Weerdata: ${weather.source} (extern), uurwaarde op het startpunt en startuur; geen meting aan de loper."
    }

    /** Confidence and concrete limits of the route-based wind estimate, in plain Dutch; null when there are none. */
    fun windLimitsNote(effect: WindEffect): String? {
        if (effect.limits.isEmpty() && effect.confidence == WindConfidence.GOOD) return null
        val level = when (effect.confidence) {
            WindConfidence.GOOD -> null
            WindConfidence.LIMITED -> "Beperkte schatting."
            WindConfidence.LOW -> "Onzekere schatting."
        }
        return (listOfNotNull(level) + effect.limits.map { it.text }).joinToString(" ")
    }

    /** One sentence about the estimated wind effect on the route, plus the wind-neutral pace when available. */
    fun windEffect(effect: WindEffect, actualPaceSecondsPerKm: Double? = null): String {
        val from = Wind.compassLabel(effect.windFromDeg)
        val speed = Format.decimal(effect.windSpeedKmh, 1, unit = "km/u")
        val penalty = Format.decimal(abs(effect.paceEffectSecondsPerKm), 0, unit = "s/km")
        // Only print the averaged headwind/tailwind component when it agrees with the label, so an out-and-back
        // route with zero or opposite average component never reads "0 km/u tegen" or "-3 km/u tegen".
        fun component(value: Double, unit: String): String? =
            value.takeIf { it > 0.0 }?.let { Format.decimal(it, 0, unit = unit) }
        val base = when (effect.kind) {
            WindKind.HEADWIND -> {
                val against = component(effect.headwindKmh, "km/u")
                if (against != null && effect.headwindKmh >= MIN_PRINTED_COMPONENT_KMH) {
                    "Tegenwind uit $from ($speed): gemiddeld $against tegen op deze route. " +
                        "De app schat een temponadeel van ongeveer $penalty."
                } else {
                    "Wisselende wind uit $from ($speed): langs de route zowel tegen- als meewind. " +
                        "De app schat netto een temponadeel van ongeveer $penalty."
                }
            }
            WindKind.TAILWIND -> {
                val with = component(-effect.headwindKmh, "km/u")
                if (with != null && -effect.headwindKmh >= MIN_PRINTED_COMPONENT_KMH) {
                    "Meewind uit $from ($speed): gemiddeld $with mee op deze route. " +
                        "De app schat een tempovoordeel van ongeveer $penalty."
                } else {
                    "Wisselende wind uit $from ($speed): langs de route zowel tegen- als meewind. " +
                        "De app schat netto een tempovoordeel van ongeveer $penalty."
                }
            }
            WindKind.CROSSWIND ->
                "Wind uit $from ($speed): overwegend zijwind op deze route " +
                    "(gemiddeld ${Format.decimal(effect.crosswindKmh, 0, unit = "km/u")} opzij); " +
                    "zijwind telt niet mee in het tempoverschil en langs de route kan dit verschillen."
            WindKind.CALM ->
                "Windstil (${Format.decimal(effect.windSpeedKmh, 1, unit = "km/u")}): geen noemenswaardig windeffect op het tempo."
            WindKind.NEGLIGIBLE ->
                "Wind uit $from ($speed): op deze route nauwelijks tegen- of meewind " +
                    "(geschat tempoverschil ${Format.decimal(effect.paceEffectSecondsPerKm, 0, signed = true, unit = "s/km")})."
        }
        val namedEffect = effect.kind == WindKind.HEADWIND || effect.kind == WindKind.TAILWIND
        val withAdjusted = if (namedEffect && actualPaceSecondsPerKm != null && actualPaceSecondsPerKm > 0.0) {
            val adjusted = Wind.adjustedPaceSecondsPerKm(actualPaceSecondsPerKm, effect)
            if (adjusted > 0.0) "$base Windgecorrigeerd tempo: ${Format.paceFromSeconds(adjusted)}." else base
        } else {
            base
        }
        val limits = windLimitsNote(effect)
        return if (limits != null) "$withAdjusted $limits" else withAdjusted
    }

    /** The same effect as a short note for the intervals section, including any limitation; null for a clean neutral wind. */
    fun windNote(effect: WindEffect, actualPaceSecondsPerKm: Double?): String? {
        val neutral = effect.kind == WindKind.CROSSWIND || effect.kind == WindKind.CALM || effect.kind == WindKind.NEGLIGIBLE
        if (neutral && effect.confidence == WindConfidence.GOOD && effect.limits.isEmpty()) return null
        return windEffect(effect, actualPaceSecondsPerKm)
    }

    /** One table cell for a rep's estimated wind: "tegen 15 s/km", "mee 8 s/km" or a neutral label, with confidence marker. */
    fun repWindCell(effect: WindEffect): String {
        val base = when (RepWind.kindOf(effect)) {
            RepWindKind.HEADWIND -> "tegen ${Format.decimal(abs(effect.paceEffectSecondsPerKm), 0, unit = "s/km")}"
            RepWindKind.TAILWIND -> "mee ${Format.decimal(abs(effect.paceEffectSecondsPerKm), 0, unit = "s/km")}"
            RepWindKind.NEUTRAL -> when (effect.kind) {
                WindKind.CROSSWIND -> "zijwind"
                WindKind.CALM -> "windstil"
                else -> "nauwelijks"
            }
        }
        val marker = when (effect.confidence) {
            WindConfidence.GOOD -> ""
            WindConfidence.LIMITED -> " (beperkt)"
            WindConfidence.LOW -> " (onzeker)"
        }
        return base + marker
    }

    /**
     * Plain sentence for the estimated wind per interval rep, so a session with tailwind in the first reps and
     * headwind in the last reps is not hidden by the whole-route average. Null when fewer than one rep has a route.
     */
    fun repWindSummary(stats: RepWindStats?): String? {
        if (stats == null || stats.measuredReps == 0) return null
        val coverage = if (stats.measuredReps < stats.totalReps) " (${stats.measuredReps} van ${stats.totalReps} reps bepaald)" else ""
        val body = if (stats.groups.size <= 4) {
            stats.groups.joinToString("; ") { group ->
                val range = if (group.fromRep == group.toRep) "rep ${group.fromRep}" else "rep ${group.fromRep}–${group.toRep}"
                "$range ${groupLabel(group.kind, group.avgPaceEffectSecondsPerKm)}"
            }
        } else {
            listOfNotNull(
                stats.headwindReps.takeIf { it > 0 }?.let { n ->
                    val avg = stats.avgHeadwindPenaltySecondsPerKm?.let { " (gem. ${Format.decimal(it, 0, unit = "s/km")} nadeel)" } ?: ""
                    "$n van de ${stats.measuredReps} reps tegenwind$avg"
                },
                stats.tailwindReps.takeIf { it > 0 }?.let { n ->
                    val avg = stats.avgTailwindBenefitSecondsPerKm?.let { " (gem. ${Format.decimal(it, 0, unit = "s/km")} voordeel)" } ?: ""
                    "$n van de ${stats.measuredReps} reps meewind$avg"
                },
                stats.neutralReps.takeIf { it > 0 }?.let { n -> "$n ${if (n == 1) "rep" else "reps"} nauwelijks tegen of mee" },
            ).joinToString("; ")
        }
        val confidence = buildString {
            if (stats.lowConfidenceReps > 0) {
                append(" ${stats.lowConfidenceReps} van de ${stats.measuredReps} reps onzeker.")
            }
            if (stats.limitedConfidenceReps > 0) {
                append(" ${stats.limitedConfidenceReps} van de ${stats.measuredReps} reps beperkt.")
            }
        }
        return "Wind per rep (geschat uit je GPS-route)$coverage: $body.$confidence"
    }

    private fun groupLabel(kind: RepWindKind, avgPaceEffectSecondsPerKm: Double): String = when (kind) {
        RepWindKind.HEADWIND -> "tegenwind (gem. ${Format.decimal(abs(avgPaceEffectSecondsPerKm), 0, unit = "s/km")} nadeel)"
        RepWindKind.TAILWIND -> "meewind (gem. ${Format.decimal(abs(avgPaceEffectSecondsPerKm), 0, unit = "s/km")} voordeel)"
        RepWindKind.NEUTRAL -> "nauwelijks tegen of mee"
    }
}
