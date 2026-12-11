package com.running.physiology

import com.running.garmin.domain.GarminHeartRateZones
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.performance.CriticalSpeed
import com.running.strava.domain.Activity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The physiological values every other calculation rests on (improvement plan 2.4). [unit] is what the owner sees;
 * the stored value is always in that unit: bpm for the heart rates, metres per second for the critical speed.
 */
enum class PhysiologyParameter(val label: String, val unit: String, val shortLabel: String) {
    MAX_HR("Maximale hartslag", "bpm", "Max-HR"),
    RESTING_HR("Rusthartslag", "bpm", "Rust-HR"),
    LACTATE_THRESHOLD_HR("Lactaatdrempelhartslag", "bpm", "LTHR"),
    CRITICAL_SPEED("Kritische snelheid", "m/s", "Kritische snelheid"),
}

/** Whether the owner typed the value or the app/Garmin determined it. The one thing an override always changes. */
enum class ParameterOrigin(val label: String) {
    MANUAL("handmatig ingesteld"),
    AUTOMATIC("automatisch bepaald"),
}

/** How much the app trusts the value, in the owner's language. Never a claim about the owner's body. */
enum class Reliability(val label: String) {
    HIGH("hoog"),
    MEDIUM("midden"),
    LOW("laag"),
}

/** One manually entered value, as stored. [value] is in the parameter's own unit. */
data class ManualValue(val parameter: PhysiologyParameter, val value: Double, val updatedAt: Instant)

/**
 * One resolved parameter with everything the page has to show: the value, where it comes from, when it last changed,
 * how reliable the app thinks it is, and whether the owner set it himself. Only resolved values exist; a parameter
 * the app cannot determine is `null` and the page explains why.
 */
data class ParameterValue(
    val parameter: PhysiologyParameter,
    val value: Double,
    /** Where it comes from, in plain Dutch ("Garmin-meting", "95e percentiel van je runmaxima", ...). */
    val source: String,
    /** One short status like "Voorlopige schatting" or "Persoonlijke baseline". */
    val status: String,
    /** Last day the value changed or was measured; null when the source has no date. */
    val asOf: LocalDate?,
    val reliability: Reliability,
    val reliabilityText: String,
    val origin: ParameterOrigin,
    val note: String? = null,
) {
    /** The manual value as the form shows it, without losing the stored precision. */
    fun manualInput(): String = when (parameter) {
        PhysiologyParameter.CRITICAL_SPEED -> Physiology.secondsPerKm(value)?.let { Physiology.paceText(it) } ?: ""
        else -> value.roundToInt().toString()
    }
}

fun Double.roundToInt(): Int = kotlin.math.round(this).toInt()

/**
 * One central policy for the four physiological parameters: **manual beats measured, measured beats estimated.**
 * A wrong automatic value therefore never travels through every analysis: the owner overrides it in one place and
 * every page that asks this object uses the override.
 */
object Physiology {
    const val MIN_MAX_HR = 120.0
    const val MAX_MAX_HR = 230.0
    const val MIN_RESTING_HR = 30.0
    const val MAX_RESTING_HR = 120.0
    const val MIN_LTHR = 100.0
    const val MAX_LTHR = 220.0

    /** Manual critical speed, as pace: 2:00 to 15:00 per km. */
    const val FASTEST_PACE_SECONDS = 120.0
    const val SLOWEST_PACE_SECONDS = 900.0

    /** Days of Garmin resting-HR readings needed for a personal baseline. */
    const val RESTING_BASELINE_DAYS = 14

    fun isValid(parameter: PhysiologyParameter, value: Double?): Boolean {
        if (value == null) return false
        return when (parameter) {
            PhysiologyParameter.MAX_HR -> value in MIN_MAX_HR..MAX_MAX_HR
            PhysiologyParameter.RESTING_HR -> value in MIN_RESTING_HR..MAX_RESTING_HR
            PhysiologyParameter.LACTATE_THRESHOLD_HR -> value in MIN_LTHR..MAX_LTHR
            PhysiologyParameter.CRITICAL_SPEED -> value in metersPerSecond(SLOWEST_PACE_SECONDS)..metersPerSecond(FASTEST_PACE_SECONDS)
        }
    }

    /** The accepted range in the parameter's own unit, for the hint under the form. */
    fun rangeText(parameter: PhysiologyParameter): String = when (parameter) {
        PhysiologyParameter.MAX_HR -> "${MIN_MAX_HR.roundToInt()}–${MAX_MAX_HR.roundToInt()} bpm"
        PhysiologyParameter.RESTING_HR -> "${MIN_RESTING_HR.roundToInt()}–${MAX_RESTING_HR.roundToInt()} bpm"
        PhysiologyParameter.LACTATE_THRESHOLD_HR -> "${MIN_LTHR.roundToInt()}–${MAX_LTHR.roundToInt()} bpm"
        PhysiologyParameter.CRITICAL_SPEED -> "2:00–15:00 per km"
    }

    fun metersPerSecond(secondsPerKm: Double): Double = 1000.0 / secondsPerKm

    fun secondsPerKm(metersPerSecond: Double?): Double? =
        metersPerSecond?.takeIf { it > 0 }?.let { 1000.0 / it }

    /** "4:00" from seconds per km, the form the owner knows. */
    fun paceText(secondsPerKm: Double?): String? = secondsPerKm?.takeIf { it > 0 }?.let {
        val rounded = kotlin.math.round(it).toInt()
        "${rounded / 60}:${(rounded % 60).toString().padStart(2, '0')}"
    }

    private fun manualDate(manual: ManualValue, zone: ZoneId): LocalDate =
        manual.updatedAt.atZone(zone).toLocalDate()

    /**
     * Max HR: a manual value wins; otherwise Garmin's own setting; otherwise the p95 estimate of the per-run maxima
     * ([HrZones.estimateMaxHr]), which is a lower bound and therefore called an estimate.
     */
    fun maxHr(
        runs: List<Activity>,
        garminRows: List<GarminHeartRateZones>,
        manual: ManualValue?,
        now: ZonedDateTime,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ParameterValue? {
        if (manual != null && isValid(PhysiologyParameter.MAX_HR, manual.value)) {
            return ParameterValue(
                parameter = PhysiologyParameter.MAX_HR,
                value = manual.value.roundToInt().toDouble(),
                source = "Door jou ingesteld",
                status = "Handmatige waarde",
                asOf = manualDate(manual, zone),
                reliability = Reliability.MEDIUM,
                reliabilityText = "Jij koos deze waarde; de app kan ze niet controleren",
                origin = ParameterOrigin.MANUAL,
                note = "Deze waarde vervangt de Garmin-instelling en de schatting op elke pagina.",
            )
        }
        val row = HrZones.garminSetting(garminRows)
        if (row?.maxHr != null && row.maxHr > 0) {
            return ParameterValue(
                parameter = PhysiologyParameter.MAX_HR,
                value = row.maxHr.toDouble(),
                source = "Garmin-instelling (${if (row.sport.equals("RUNNING", true)) "hardlopen" else "standaard"})",
                status = "Garmin-instelling",
                asOf = row.syncedAt?.let { LocalDate.ofInstant(it, zone) },
                reliability = Reliability.MEDIUM,
                reliabilityText = "Overgenomen uit Garmin; Garmin meet je max-HR niet, jij vult ze daar in",
                origin = ParameterOrigin.AUTOMATIC,
                note = null,
            )
        }
        val window = HrZones.maxHrWindow(runs, now)
        val perRun = window.mapNotNull { it.maxHeartrate?.toInt() }
        val estimate = HrZones.estimateMaxHr(perRun) ?: return null
        val lastDay = window.maxOfOrNull { ActivityTime.localDate(it) }
        val robust = perRun.size >= HrZones.SPIKE_PROOF_MIN_RUNS
        val rawMax = perRun.maxOrNull()
        return ParameterValue(
            parameter = PhysiologyParameter.MAX_HR,
            value = estimate.toDouble(),
            source = if (robust) {
                "95e percentiel van je runmaxima (${perRun.size} runs, laatste 12 maanden)"
            } else {
                "Hoogste gemeten max-HR (${perRun.size} run${if (perRun.size == 1) "" else "s"})"
            },
            status = if (robust) "Automatische schatting" else "Voorlopige schatting",
            asOf = lastDay,
            reliability = if (robust) Reliability.MEDIUM else Reliability.LOW,
            reliabilityText = if (robust) {
                "Een lower bound met genoeg runs: één uitschieter kan de schatting niet meer zetten, een echte test kan hoger uitkomen"
            } else {
                "Minder dan ${HrZones.SPIKE_PROOF_MIN_RUNS} runs: één uitschieter kan de schatting nog meetrekken. " +
                    "Klopt de waarde niet, stel je max-HR dan zelf in."
            },
            origin = ParameterOrigin.AUTOMATIC,
            note = if (rawMax != null && rawMax > estimate) {
                "De hoogste gemeten waarde ($rawMax bpm) is genegeerd als mogelijke meetpiek."
            } else {
                null
            },
        )
    }

    /**
     * Resting HR: a manual value wins; otherwise Garmin's zone setting, otherwise the median of the last 28 days of
     * Garmin resting-HR readings (a personal baseline), otherwise the value the owner once entered on Profiel.
     */
    fun restingHr(
        garminRows: List<GarminHeartRateZones>,
        garminDaily: List<Pair<LocalDate, Int>>,
        manual: ManualValue?,
        legacyManual: Int?,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ParameterValue? {
        if (manual != null && isValid(PhysiologyParameter.RESTING_HR, manual.value)) {
            return ParameterValue(
                parameter = PhysiologyParameter.RESTING_HR,
                value = manual.value.roundToInt().toDouble(),
                source = "Door jou ingesteld",
                status = "Handmatige waarde",
                asOf = manualDate(manual, zone),
                reliability = Reliability.MEDIUM,
                reliabilityText = "Jij koos deze waarde; de app kan ze niet controleren",
                origin = ParameterOrigin.MANUAL,
                note = "Deze waarde vervangt de Garmin-baseline op elke pagina.",
            )
        }
        val row = garminRows.firstOrNull { it.sport.equals("RUNNING", true) && (it.restingHr ?: 0) > 0 }
            ?: garminRows.firstOrNull { it.sport.equals("DEFAULT", true) && (it.restingHr ?: 0) > 0 }
        if (row?.restingHr != null && isValid(PhysiologyParameter.RESTING_HR, row.restingHr.toDouble())) {
            return ParameterValue(
                parameter = PhysiologyParameter.RESTING_HR,
                value = row.restingHr.toDouble(),
                source = "Garmin-instelling (${if (row.sport.equals("RUNNING", true)) "hardlopen" else "standaard"})",
                status = "Garmin-instelling",
                asOf = row.syncedAt?.let { LocalDate.ofInstant(it, zone) },
                reliability = Reliability.MEDIUM,
                reliabilityText = "Overgenomen uit Garmin; de meting erachter is niet zichtbaar",
                origin = ParameterOrigin.AUTOMATIC,
            )
        }
        val recent = garminDaily.filter { it.first.isAfter(today.minusDays(28)) && !it.first.isAfter(today) }
            .filter { it.second in MIN_RESTING_HR.toInt()..MAX_RESTING_HR.toInt() }
            .sortedBy { it.first }
        if (recent.size >= 3) {
            val median = median(recent.map { it.second.toDouble() })
            val last = recent.last().first
            val high = recent.size >= RESTING_BASELINE_DAYS
            return ParameterValue(
                parameter = PhysiologyParameter.RESTING_HR,
                value = median.roundToInt().toDouble(),
                source = "Mediaan van je Garmin-rusthartslag (${recent.size} ochtenden, laatste 28 dagen)",
                status = if (high) "Persoonlijke baseline" else "Voorlopige baseline",
                asOf = last,
                reliability = if (high) Reliability.HIGH else Reliability.MEDIUM,
                reliabilityText = if (high) {
                    "Veel ochtenden samen; één slechte nacht verschuift de mediaan niet"
                } else {
                    "Minder dan $RESTING_BASELINE_DAYS ochtenden; nog gevoelig voor één slechte nacht"
                },
                origin = ParameterOrigin.AUTOMATIC,
            )
        }
        if (legacyManual != null && isValid(PhysiologyParameter.RESTING_HR, legacyManual.toDouble())) {
            return ParameterValue(
                parameter = PhysiologyParameter.RESTING_HR,
                value = legacyManual.toDouble(),
                source = "Vroeger door jou ingesteld op Profiel",
                status = "Handmatige waarde",
                asOf = null,
                reliability = Reliability.MEDIUM,
                reliabilityText = "Door jou ingesteld; de datum van die invoer is niet bewaard",
                origin = ParameterOrigin.MANUAL,
                note = "Stel de waarde op deze pagina opnieuw in, dan staat de datum er ook bij.",
            )
        }
        return null
    }

    /** Lactate-threshold HR: a manual value wins, otherwise Garmin's own lactate-threshold measurement. */
    fun lactateThresholdHr(
        garminRows: List<GarminHeartRateZones>,
        manual: ManualValue?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ParameterValue? {
        if (manual != null && isValid(PhysiologyParameter.LACTATE_THRESHOLD_HR, manual.value)) {
            return ParameterValue(
                parameter = PhysiologyParameter.LACTATE_THRESHOLD_HR,
                value = manual.value.roundToInt().toDouble(),
                source = "Door jou ingesteld",
                status = "Handmatige waarde",
                asOf = manualDate(manual, zone),
                reliability = Reliability.MEDIUM,
                reliabilityText = "Jij koos deze waarde; de app kan ze niet controleren",
                origin = ParameterOrigin.MANUAL,
                note = "Deze waarde vervangt de Garmin-drempel op deze pagina.",
            )
        }
        val row = garminRows.firstOrNull { it.sport.equals("RUNNING", true) && (it.lactateThresholdHr ?: 0) > 0 }
            ?: garminRows.firstOrNull { it.sport.equals("DEFAULT", true) && (it.lactateThresholdHr ?: 0) > 0 }
        val lthr = row?.lactateThresholdHr ?: return null
        if (!isValid(PhysiologyParameter.LACTATE_THRESHOLD_HR, lthr.toDouble())) return null
        return ParameterValue(
            parameter = PhysiologyParameter.LACTATE_THRESHOLD_HR,
            value = lthr.toDouble(),
            source = "Garmin (lactaatdrempel, ${if (row.sport.equals("RUNNING", true)) "hardlopen" else "standaard"})",
            status = "Garmin-meting",
            asOf = row.syncedAt?.let { LocalDate.ofInstant(it, zone) },
            reliability = Reliability.HIGH,
            reliabilityText = "Garmin bepaalde deze drempel uit je trainingen; de app meet geen lactaat",
            origin = ParameterOrigin.AUTOMATIC,
        )
    }

    /**
     * Critical speed: a manual value wins, otherwise the validated model fit from the best efforts. The app never
     * shows an unvalidated fit ([CriticalSpeed.Assessment.usableFit]).
     */
    fun criticalSpeed(
        assessment: CriticalSpeed.Assessment?,
        manual: ManualValue?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ParameterValue? {
        if (manual != null && isValid(PhysiologyParameter.CRITICAL_SPEED, manual.value)) {
            return ParameterValue(
                parameter = PhysiologyParameter.CRITICAL_SPEED,
                value = manual.value,
                source = "Door jou ingesteld",
                status = "Handmatige waarde",
                asOf = manualDate(manual, zone),
                reliability = Reliability.MEDIUM,
                reliabilityText = "Jij koos deze waarde; de app kan ze niet controleren",
                origin = ParameterOrigin.MANUAL,
                note = "Deze waarde vervangt het model in de tempozones.",
            )
        }
        val fit = assessment?.usableFit ?: return null
        val last = fit.anchors.maxOfOrNull { it.date }
        return ParameterValue(
            parameter = PhysiologyParameter.CRITICAL_SPEED,
            value = fit.csMs,
            source = "Model uit je beste inspanningen (${fit.anchors.size} ankers)",
            status = "Modelschatting",
            asOf = last,
            reliability = Reliability.MEDIUM,
            reliabilityText = "Gecontroleerd met de fout op eerdere inspanningen, maar geen directe meting",
            origin = ParameterOrigin.AUTOMATIC,
            note = "Geen lactaatmeting: het model schat de snelheid die je theoretisch lang volhoudt.",
        )
    }

    /** Median of a non-empty list; null for an empty one. */
    fun median(values: List<Double>): Double {
        val s = values.sorted()
        if (s.isEmpty()) return 0.0
        val middle = s.size / 2
        return if (s.size % 2 == 1) s[middle] else (s[middle - 1] + s[middle]) / 2.0
    }
}
