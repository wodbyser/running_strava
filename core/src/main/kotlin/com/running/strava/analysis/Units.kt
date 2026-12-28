package com.running.strava.analysis

import com.running.strava.domain.Activity
import java.util.Locale
import com.running.strava.domain.Lap
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Activity types treated as running everywhere in the app. */
val RUN_TYPES = setOf("Run", "TrailRun", "VirtualRun")

fun Activity.isRun(): Boolean = type in RUN_TYPES

/**
 * Lap speed for DISPLAY: distance / moving time in double precision. Strava's `average_speed` is the same
 * quantity but stored as a rounded Float, which made a lap line and a pooled pace differ by 1 s at the
 * half-second edge. Falls back to `averageSpeed` when time or distance is missing.
 */
fun Lap.speedMs(): Double =
    if (movingTime > 0 && distance > 0f) distance.toDouble() / movingTime else averageSpeed.toDouble()

/** Activity speed for display: distance / moving time (same definition as the aggregates). */
fun Activity.speedMs(): Double =
    if (movingTime > 0 && distance > 0f) distance.toDouble() / movingTime else averageSpeed.toDouble()

/** Strava `workout_type` for runs: 0 = default, 1 = race, 2 = long run, 3 = workout. */
object WorkoutType {
    const val RACE = 1
    const val LONG_RUN = 2
    const val WORKOUT = 3
}

/**
 * Single source of truth for number formatting shown to the user or put in AI prompts.
 * All values are rounded (never truncated) so the same input always renders the same way, and every
 * user-facing number uses Dutch notation: a decimal comma, a dot for thousands and a space before the unit.
 * Machine-readable values (JSON, CSV, form fields, URLs) never go through this object; they stay locale-independent.
 */
object Format {

    /** Dutch locale for every human-readable number: 3,2 · 1.234 · +3,2 %. */
    val NL: Locale = Locale.forLanguageTag("nl-BE")

    /** A count with the Dutch noun in singular (1) or plural: "1 nacht", "2 nachten". */
    fun plural(count: Number, singular: String, plural: String): String {
        val n = count.toLong()
        return "$n " + if (n == 1L) singular else plural
    }

    /** Dutch decimal number, optionally signed, grouped and followed by a unit. Missing, NaN and infinite
     * values become "-". With [trim] trailing zeroes after the decimal comma are dropped ("2,0" -> "2").
     */
    fun decimal(
        value: Double?,
        decimals: Int = 1,
        signed: Boolean = false,
        unit: String? = null,
        trim: Boolean = false,
    ): String {
        if (value == null || value.isNaN() || value.isInfinite()) return "-"
        val v = if (value == 0.0) 0.0 else value
        val pattern = "%" + (if (signed) "+" else "") + ",." + decimals + "f"
        var text = String.format(NL, pattern, v)
        // Java prints "-0" when a small negative number rounds to zero; show a plain zero instead.
        if (v < 0 && text.startsWith("-")) {
            val magnitude = text.substring(1)
            if (magnitude.all { it == '0' || it == ',' || it == '.' }) text = if (signed) "+$magnitude" else magnitude
        }
        if (trim && decimals > 0 && ',' in text) {
            text = text.trimEnd('0').trimEnd(',')
        }
        return if (unit.isNullOrEmpty()) text else "$text $unit"
    }

    /** A whole number with Dutch thousands separators: 1.234. Missing becomes "-". */
    fun integer(value: Number?, signed: Boolean = false, unit: String? = null): String {
        if (value == null) return "-"
        val v = value.toDouble()
        if (v.isNaN() || v.isInfinite()) return "-"
        val pattern = "%" + (if (signed) "+" else "") + ",d" + if (unit.isNullOrEmpty()) "" else " $unit"
        return String.format(NL, pattern, Math.round(v))
    }

    /** Percentage in Dutch notation: 3,2 % (or 3,2% with [space] off). */
    fun percent(value: Double?, decimals: Int = 1, signed: Boolean = false, space: Boolean = true): String {
        if (value == null || value.isNaN() || value.isInfinite()) return "-"
        return decimal(value, decimals, signed) + if (space) " %" else "%"
    }

    /** Pace in min/km from a speed in m/s, rounded to the nearest second, e.g. 4.68 m/s -> "3:34 /km". */
    fun pace(speedMs: Double?, unit: Boolean = true): String {
        if (speedMs == null || speedMs.isNaN() || speedMs <= 0.0 || speedMs.isInfinite()) return "-"
        return paceFromSeconds(1000.0 / speedMs, unit)
    }

    /** Pace from seconds per km, rounded to the nearest second. */
    fun paceFromSeconds(secondsPerKm: Double?, unit: Boolean = true): String {
        if (secondsPerKm == null || secondsPerKm.isNaN() || secondsPerKm <= 0.0 || secondsPerKm.isInfinite()) return "-"
        val s = secondsPerKm.roundToLong()
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" + if (unit) " /km" else ""
    }

    /** Duration as "H:MM:SS" (>= 1 h) or "M:SS", never dropping seconds. */
    fun duration(totalSeconds: Number?): String {
        if (totalSeconds == null) return "-"
        val t = totalSeconds.toDouble()
        if (t.isNaN() || t < 0) return "-"
        val sec = t.roundToLong()
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
        else "$m:${s.toString().padStart(2, '0')}"
    }

    /** Heart rate as a whole number of bpm, or "-" when missing. No decimal is shown when it is not measured. */
    fun hr(bpm: Number?, unit: Boolean = true): String {
        if (bpm == null || bpm.toDouble().isNaN()) return "-"
        return "${bpm.toDouble().roundToInt()}" + if (unit) " bpm" else ""
    }

    /** Distance in km with 2 decimals by default: 10,5 km. */
    fun km(meters: Number, decimals: Int = 2): String = decimal(meters.toDouble() / 1000, decimals, unit = "km")

    /** Distance already expressed in km, e.g. weekly volume or a race distance from a plan. */
    fun kmValue(km: Double?, decimals: Int = 1, trim: Boolean = false, unit: Boolean = true): String =
        decimal(km, decimals, unit = if (unit) "km" else null, trim = trim)

    /** Temperature in degrees Celsius: 12,4 °C. */
    fun temperature(celsius: Double?, decimals: Int = 1): String = decimal(celsius, decimals, unit = "°C")

    /** Efficiency factor as a decimal number: 0,021. */
    fun ef(value: Double?, decimals: Int = 4): String = decimal(value, decimals)

    /** Efficiency factor in metres per heartbeat: 21,34 m. Easier to read than 0,021. */
    fun efMetres(ef: Double?, decimals: Int = 2): String = decimal(ef?.times(60), decimals, unit = "m")

    /** Training load: a whole number unless a caller explicitly asks for decimals. */
    fun load(value: Double?, decimals: Int = 0): String = decimal(value, decimals)

    private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)

    /** Date as "dd/MM/yyyy", or "-" when missing. */
    fun date(date: LocalDate?): String = date?.format(DATE) ?: "-"

    /** ISO "yyyy-MM-dd" (as sent by date inputs) reformatted to "dd/MM/yyyy"; other input is returned unchanged. */
    fun date(iso: String): String = try { date(LocalDate.parse(iso.trim())) } catch (e: DateTimeException) { iso }
}

/**
 * Strava reports running cadence per foot ("rpm", ~80-90 for runners). Runners and coaches use steps per
 * minute of both feet (~160-180). We convert once, here, for every run-type activity/lap.
 */
object Cadence {
    fun toSpm(perFoot: Number?, activityType: String): Double? {
        if (perFoot == null) return null
        val v = perFoot.toDouble()
        if (v.isNaN() || v <= 0.0) return null
        return if (activityType in RUN_TYPES) v * 2 else v
    }

    fun formatSpm(perFoot: Number?, activityType: String, unit: Boolean = true): String {
        val spm = toSpm(perFoot, activityType) ?: return "-"
        return "${spm.roundToInt()}" + if (unit) (if (activityType in RUN_TYPES) " spm" else " rpm") else ""
    }
}

/**
 * Strava stores `start_date` in UTC and a `timezone` string like "(GMT+01:00) Europe/Brussels".
 * All user-facing dates and all day/week/month grouping must use the activity's own local time, otherwise
 * a Monday 00:30 run lands in the previous week.
 */
object ActivityTime {
    private val zoneCache = java.util.concurrent.ConcurrentHashMap<String, ZoneId>()

    fun zoneOf(timezone: String?, fallback: ZoneId = ZoneId.systemDefault()): ZoneId {
        if (timezone.isNullOrBlank()) return fallback
        return zoneCache.getOrPut(timezone) { parseZone(timezone) ?: fallback }
    }

    private fun parseZone(tz: String): ZoneId? {
        val idPart = tz.substringAfter(") ", "").trim()
        if (idPart.isNotEmpty()) {
            try { return ZoneId.of(idPart) } catch (_: DateTimeException) { }
        }
        val offset = Regex("""GMT([+-]\d{2}):(\d{2})""").find(tz)
        if (offset != null) {
            try { return ZoneOffset.of("${offset.groupValues[1]}:${offset.groupValues[2]}") } catch (_: DateTimeException) { }
        }
        try { return ZoneId.of(tz.trim()) } catch (_: DateTimeException) { }
        return null
    }

    fun local(activity: Activity): ZonedDateTime = activity.startDate.withZoneSameInstant(zoneOf(activity.timezone))

    fun localDate(activity: Activity) = local(activity).toLocalDate()
}
