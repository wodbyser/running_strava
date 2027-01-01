package com.running.weather

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class WindKind(val label: String) {
    HEADWIND("tegenwind"),
    TAILWIND("meewind"),
    CROSSWIND("zijwind"),
    CALM("windstil"),
    NEGLIGIBLE("nauwelijks tegen of mee"),
}

/** How the run heading of a [WindEffect] was obtained. */
enum class WindBasis(val label: String) {
    GPS_ROUTE("GPS-route"),
    STRAIGHT_HEADING("rechte koers"),
    START_TO_END_LINE("rechte lijn start–einde"),
}

/**
 * Confidence in a route-based wind estimate. This is about the calculation, not about the weather itself: the wind
 * always comes from an external hourly model at the start point, never from a sensor on the runner. GOOD means a
 * usable GPS route without large model cautions; LIMITED means a short/irregular GPS route, a long run on one hourly
 * value, or substantial gusts/crosswind that the pace formula does not model; LOW means too little usable GPS or a
 * straight start-to-end line instead of the actual route.
 */
enum class WindConfidence(val label: String) {
    GOOD("redelijk"),
    LIMITED("beperkt"),
    LOW("laag"),
}

/** A concrete reason the wind estimate is limited or uncertain; shown in the UI so no false precision is suggested. */
enum class WindLimit(val text: String) {
    START_TO_END_FALLBACK("Geschat uit de rechte lijn van start naar einde; bij rondjes of heen-en-terug kan dit sterk afwijken."),
    SHORT_OR_FEW_SEGMENTS("Weinig of korte bruikbare GPS-segmenten; de schatting is onzeker."),
    IRREGULAR_GPS("Onregelmatige GPS-route met grote sprongen; de schatting is onzeker."),
    CROSSWIND("Zijwind is niet in het tempoverschil verwerkt; de schatting is onzekerder."),
    GUSTY("Windstoten zijn niet in het tempoverschil verwerkt; de schatting is onzekerder."),
    START_HOUR_ONLY("Het weer is één uurwaarde op het startpunt; bij een lange training kan de wind onderweg veranderen."),
}

/**
 * The estimated effect of wind on one run, relative to the route actually run.
 *
 * [headwindKmh] is the distance-weighted headwind component along the course (positive = against the runner).
 * [paceEffectSecondsPerKm] is the estimated pace penalty in seconds per km (positive = the wind made the run
 * slower, negative = the wind helped). Both come from an APP PROPOSAL, not from a validated running model.
 *
 * [crosswindKmh] is the distance-weighted absolute crosswind component. It is reported so a strong side wind can
 * limit confidence, but it is deliberately NOT added to the pace penalty: doing that would need coefficients the app
 * cannot justify. [confidence] and [limits] describe how much the GPS route and weather resolution support the
 * estimate; the numeric effect is always still the same simple formula.
 */
data class WindEffect(
    val windSpeedKmh: Double,
    val windFromDeg: Double,
    val headwindKmh: Double,
    val paceEffectSecondsPerKm: Double,
    /** Route distance that fed the calculation; null when only a straight start-to-end line was available. */
    val routeMeters: Double? = null,
    val segments: Int = 1,
    /** Distance-weighted absolute crosswind component along the route (km/h); not part of the pace formula. */
    val crosswindKmh: Double = 0.0,
    /** How the heading was obtained; [WindBasis.START_TO_END_LINE] is a rough fallback, never an accurate route. */
    val basis: WindBasis = WindBasis.STRAIGHT_HEADING,
    /** Confidence in the route-based estimate from GPS quality and weather model resolution. */
    val confidence: WindConfidence = WindConfidence.GOOD,
    /** Why confidence is limited; empty when no model caution applies. */
    val limits: List<WindLimit> = emptyList(),
) {
    /**
     * Headwind/tailwind are named from the same pace-effect threshold as the per-rep summary; side wind is only
     * named when it is notable. Calm and negligible wind stay separate from both headwind/tailwind and crosswind.
     */
    val kind: WindKind get() = when {
        paceEffectSecondsPerKm >= Wind.NAMED_EFFECT_SECONDS_PER_KM -> WindKind.HEADWIND
        paceEffectSecondsPerKm <= -Wind.NAMED_EFFECT_SECONDS_PER_KM -> WindKind.TAILWIND
        crosswindKmh >= Wind.CROSSWIND_MIN_KMH && crosswindKmh >= windSpeedKmh * Wind.CROSSWIND_SHARE -> WindKind.CROSSWIND
        windSpeedKmh < Wind.CALM_WIND_KMH -> WindKind.CALM
        else -> WindKind.NEGLIGIBLE
    }
}

/**
 * Wind on a run: one formula and one set of constants for every page and explanation.
 *
 * Wind direction is meteorological (the direction the wind comes FROM), matching Strava and Open-Meteo. A run
 * heading straight into the wind has a positive headwind component; a run with the wind in the back has a negative
 * component. The pace correction is an APP PROPOSAL (class D), not validated science:
 * - +3.0 s/km per m/s headwind (about 0.83 s/km per km/h);
 * - -1.5 s/km per m/s tailwind (the benefit is half the penalty).
 *
 * On a route with turns the effect is averaged per GPS segment, weighted by distance. A closed loop therefore does
 * not simply cancel out: the slower headwind part lasts longer, which the asymmetric penalty captures.
 *
 * RESEARCHED RELATIONSHIPS (context, not fitted here): aerodynamic drag grows roughly with the square of relative
 * air speed (F_drag = 0.5 * rho * Cd * A * v^2), and running studies (Pugh 1970/1971; Davies 1980) show a measurable
 * extra oxygen cost/pace loss in headwind and only a partial benefit in tailwind, with the size depending on running
 * speed, body size and posture.
 *
 * MODEL ASSUMPTIONS AND LIMITS (why these coefficients stay an app proposal):
 * - wind is a steady hourly value from an external model at the start point, not measured along the route. Open-Meteo
 *   provides it at 10 m height (`wind_speed_10m`, `wind_direction_10m`, `wind_gusts_10m`) and it is not adjusted to
 *   the runner's height (roughly 1.5 m). Wind is generally weaker near the ground, so using the 10 m value unchanged
 *   likely overstates the estimated effect at the runner on open routes, and the wind at the runner can differ;
 * - the linear headwind/tailwind coefficients above do not depend on running speed, air density, body size/position or
 *   drag area, and ignore the extra drag of a crosswind;
 * - gusts are shown and can lower [WindEffect.confidence], but are not converted into a pace effect;
 * - a route estimate needs enough GPS movement; short GPS segments, large jumps, and a straight start-to-end fallback
 *   lower confidence or are flagged as unreliable rather than presented as precise.
 * No better validated running-specific model with the inputs the app has was found, so the formula is kept unchanged
 * and its limits are made explicit instead of inventing new coefficients.
 */
object Wind {
    const val HEADWIND_SECONDS_PER_KM_PER_MS = 3.0
    const val TAILWIND_SECONDS_PER_KM_PER_MS = 1.5
    /** From this estimated pace effect the wind is named as a factor (APP PROPOSAL). */
    const val NAMED_EFFECT_SECONDS_PER_KM = 6.0
    /** From this wind speed wind may be named as a possible factor for interval spread (APP PROPOSAL). */
    const val NOTABLE_SPEED_KMH = 15.0
    /** Shorter start-to-end displacement than this is treated as a loop without a usable single bearing. */
    const val MIN_DISPLACEMENT_M = 200.0
    /** Below these limits the GPS route is too short or sparse to support a reliable wind average. */
    const val MIN_RELIABLE_SEGMENTS = 5
    const val MIN_RELIABLE_ROUTE_M = 150.0
    /** Below these preferred limits the route estimate is possible but marked as limited. */
    const val PREFERRED_SEGMENTS = 20
    const val PREFERRED_ROUTE_M = 500.0
    /** Gusts at least this multiple of the mean wind (or this much stronger) make the hourly value uncertain. */
    const val GUST_RATIO = 1.5
    const val GUST_DIFFERENCE_KMH = 15.0
    /** Notable side wind that the linear pace formula does not model. */
    const val CROSSWIND_MIN_KMH = 8.0
    const val CROSSWIND_SHARE = 0.5
    /** Below this wind speed the wind counts as calm rather than a negligible effect. */
    const val CALM_WIND_KMH = 1.0
    /** Runs longer than this span more than the single hourly weather value at the start. */
    const val SINGLE_HOUR_AFTER_SECONDS = 90 * 60
    private const val MIN_SEGMENT_M = 0.5
    private const val MAX_SEGMENT_M = 500.0
    private const val EARTH_RADIUS_M = 6_371_000.0

    private val COMPASS_8 = listOf("N", "NO", "O", "ZO", "Z", "ZW", "W", "NW")

    /** Compass label (8 points, Dutch abbreviations) for the direction the wind comes from. */
    fun compassLabel(fromDeg: Double): String {
        val normalized = ((fromDeg % 360.0) + 360.0) % 360.0
        val index = ((normalized + 22.5) / 45.0).toInt() % 8
        return COMPASS_8[index]
    }

    /** Initial great-circle bearing in degrees from the first point to the second (0 = north, 90 = east). */
    fun bearingDegrees(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Double {
        val phi1 = Math.toRadians(fromLat)
        val phi2 = Math.toRadians(toLat)
        val dLambda = Math.toRadians(toLon - fromLon)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Headwind component in km/h: positive when the wind comes from the direction the runner is heading. */
    fun headwindKmh(windFromDeg: Double, windSpeedKmh: Double, runBearingDeg: Double): Double =
        windSpeedKmh * cos(Math.toRadians(windFromDeg - runBearingDeg))

    /** Signed crosswind component in km/h (magnitude is the side-wind speed; sign is which side). */
    fun crosswindComponentKmh(windFromDeg: Double, windSpeedKmh: Double, runBearingDeg: Double): Double =
        windSpeedKmh * sin(Math.toRadians(windFromDeg - runBearingDeg))

    /** Estimated pace penalty in seconds per km for a headwind component in km/h (negative = tailwind helps). */
    fun pacePenaltySecondsPerKm(headwindKmh: Double): Double {
        val ms = headwindKmh / 3.6
        return if (ms >= 0.0) ms * HEADWIND_SECONDS_PER_KM_PER_MS else ms * TAILWIND_SECONDS_PER_KM_PER_MS
    }

    /** Wind effect on one straight heading. Null when wind speed or direction is missing. */
    fun straightEffect(windSpeedKmh: Double?, windFromDeg: Double?, runBearingDeg: Double?): WindEffect? {
        if (windSpeedKmh == null || windFromDeg == null || runBearingDeg == null) return null
        val headwind = headwindKmh(windFromDeg, windSpeedKmh, runBearingDeg)
        val crosswind = abs(crosswindComponentKmh(windFromDeg, windSpeedKmh, runBearingDeg))
        return WindEffect(
            windSpeedKmh = windSpeedKmh,
            windFromDeg = windFromDeg,
            headwindKmh = headwind,
            paceEffectSecondsPerKm = pacePenaltySecondsPerKm(headwind),
            crosswindKmh = crosswind,
            basis = WindBasis.STRAIGHT_HEADING,
        )
    }

    /**
     * Wind effect on a run, using the GPS route when it has enough movement. Returns null when the weather has no
     * usable wind or when GPS points are present but yield no usable segment (rather than pretending a straight line
     * describes the route). Only when there is no GPS route at all does it fall back to the straight line between
     * start and end, and that fallback is explicitly marked [WindConfidence.LOW] with
     * [WindLimit.START_TO_END_FALLBACK] because it is unreliable for loops and out-and-back routes.
     *
     * [durationSeconds] lets a long run add the single-start-hour limitation; it does not change the formula.
     */
    fun routeEffect(
        weather: Weather?,
        latlng: List<List<Double>>?,
        startLatlng: List<Double>? = null,
        endLatlng: List<Double>? = null,
        durationSeconds: Int? = null,
    ): WindEffect? {
        val model = weather ?: return null
        val speed = model.windSpeedKmh ?: return null
        val from = model.windDirectionDeg ?: return null
        val route = routeSegments(latlng)
        if (route.segments.isNotEmpty()) {
            var weightedPenalty = 0.0
            var weightedHeadwind = 0.0
            var weightedCrosswind = 0.0
            var total = 0.0
            route.segments.forEach { seg ->
                val headwind = headwindKmh(from, speed, seg.bearingDeg)
                val penalty = pacePenaltySecondsPerKm(headwind)
                val crosswind = abs(crosswindComponentKmh(from, speed, seg.bearingDeg))
                weightedPenalty += penalty * seg.meters
                weightedHeadwind += headwind * seg.meters
                weightedCrosswind += crosswind * seg.meters
                total += seg.meters
            }
            if (total > 0.0) {
                val crosswindAvg = weightedCrosswind / total
                val limits = ArrayList<WindLimit>()
                var confidence = routeConfidence(route, total, limits)
                val modelConfidence = weatherLimitsConfidence(model, speed, crosswindAvg, durationSeconds, limits)
                if (confidenceRank(modelConfidence) < confidenceRank(confidence)) confidence = modelConfidence
                return WindEffect(
                    windSpeedKmh = speed,
                    windFromDeg = from,
                    headwindKmh = weightedHeadwind / total,
                    paceEffectSecondsPerKm = weightedPenalty / total,
                    routeMeters = total,
                    segments = route.segments.size,
                    crosswindKmh = crosswindAvg,
                    basis = WindBasis.GPS_ROUTE,
                    confidence = confidence,
                    limits = limits.distinct(),
                )
            }
        }
        // A GPS stream with points but no usable segment is a failed route, not a reason to guess a straight line.
        if (latlng != null && latlng.size >= 2) return null
        val start = validPoint(startLatlng)
        val end = validPoint(endLatlng)
        if (start != null && end != null) {
            val meters = distanceMeters(start[0], start[1], end[0], end[1])
            if (meters >= MIN_DISPLACEMENT_M) {
                val bearing = bearingDegrees(start[0], start[1], end[0], end[1])
                val base = straightEffect(speed, from, bearing) ?: return null
                val limits = mutableListOf(WindLimit.START_TO_END_FALLBACK)
                weatherLimitsConfidence(model, speed, base.crosswindKmh, durationSeconds, limits)
                return base.copy(
                    routeMeters = meters,
                    segments = 1,
                    basis = WindBasis.START_TO_END_LINE,
                    confidence = WindConfidence.LOW,
                    limits = limits.distinct(),
                )
            }
        }
        return null
    }

    /** Estimated wind-neutral pace in seconds per km from the actual pace and the wind effect. */
    fun adjustedPaceSecondsPerKm(actualSecondsPerKm: Double, effect: WindEffect): Double =
        actualSecondsPerKm - effect.paceEffectSecondsPerKm

    /** Estimated wind-neutral speed in m/s from an observed speed and the wind effect. */
    fun adjustedSpeedMs(actualSpeedMs: Double, effect: WindEffect): Double {
        if (actualSpeedMs <= 0.0) return actualSpeedMs
        val adjustedPace = adjustedPaceSecondsPerKm(1000.0 / actualSpeedMs, effect)
        return if (adjustedPace > 0.0) 1000.0 / adjustedPace else actualSpeedMs
    }

    private data class Segment(val bearingDeg: Double, val meters: Double)
    private data class RouteData(val segments: List<Segment>, val rejectedJumps: Int)

    private fun routeConfidence(route: RouteData, totalMeters: Double, limits: MutableList<WindLimit>): WindConfidence {
        var confidence = WindConfidence.GOOD
        val count = route.segments.size
        if (count < MIN_RELIABLE_SEGMENTS || totalMeters < MIN_RELIABLE_ROUTE_M) {
            confidence = WindConfidence.LOW
            limits += WindLimit.SHORT_OR_FEW_SEGMENTS
        } else if (count < PREFERRED_SEGMENTS || totalMeters < PREFERRED_ROUTE_M) {
            confidence = WindConfidence.LIMITED
            limits += WindLimit.SHORT_OR_FEW_SEGMENTS
        }
        if (route.rejectedJumps > 0 && (route.rejectedJumps >= 3 || route.rejectedJumps * 10 > count)) {
            if (confidence == WindConfidence.GOOD) confidence = WindConfidence.LIMITED
            limits += WindLimit.IRREGULAR_GPS
        }
        return confidence
    }

    /** Weather-model cautions that do not change the numeric formula but limit how precise the estimate is. */
    private fun weatherLimitsConfidence(
        weather: Weather,
        speed: Double,
        crosswindKmh: Double,
        durationSeconds: Int?,
        limits: MutableList<WindLimit>,
    ): WindConfidence {
        var confidence = WindConfidence.GOOD
        val gust = weather.windGustKmh
        if (gust != null && (gust >= speed * GUST_RATIO || gust - speed >= GUST_DIFFERENCE_KMH)) {
            confidence = WindConfidence.LIMITED
            limits += WindLimit.GUSTY
        }
        if (speed > 0.0 && crosswindKmh >= CROSSWIND_MIN_KMH && crosswindKmh >= speed * CROSSWIND_SHARE) {
            if (confidence == WindConfidence.GOOD) confidence = WindConfidence.LIMITED
            limits += WindLimit.CROSSWIND
        }
        if (durationSeconds != null && durationSeconds > SINGLE_HOUR_AFTER_SECONDS) {
            if (confidence == WindConfidence.GOOD) confidence = WindConfidence.LIMITED
            limits += WindLimit.START_HOUR_ONLY
        }
        return confidence
    }

    private fun confidenceRank(confidence: WindConfidence): Int = when (confidence) {
        WindConfidence.GOOD -> 2
        WindConfidence.LIMITED -> 1
        WindConfidence.LOW -> 0
    }

    private fun routeSegments(latlng: List<List<Double>>?): RouteData {
        if (latlng == null || latlng.size < 2) return RouteData(emptyList(), 0)
        val out = ArrayList<Segment>(latlng.size - 1)
        var rejectedJumps = 0
        var prev = validPoint(latlng.first())
        for (i in 1 until latlng.size) {
            val next = validPoint(latlng[i]) ?: continue
            val p = prev
            if (p != null) {
                val meters = distanceMeters(p[0], p[1], next[0], next[1])
                when {
                    meters > MAX_SEGMENT_M -> rejectedJumps++
                    meters >= MIN_SEGMENT_M -> out += Segment(bearingDegrees(p[0], p[1], next[0], next[1]), meters)
                }
            }
            prev = next
        }
        return RouteData(out, rejectedJumps)
    }

    private fun validPoint(p: List<Double>?): List<Double>? {
        if (p == null || p.size < 2) return null
        val lat = p[0]
        val lon = p[1]
        if (!lat.isFinite() || !lon.isFinite() || lat == 0.0 || lon == 0.0) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return p
    }

    /** Great-circle distance in metres. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lon2 - lon1)
        val a = sin(dPhi / 2) * sin(dPhi / 2) + cos(phi1) * cos(phi2) * sin(dLambda / 2) * sin(dLambda / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
    }
}
