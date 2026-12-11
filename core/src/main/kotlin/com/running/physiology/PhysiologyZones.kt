package com.running.physiology

import com.running.garmin.domain.GarminHeartRateZones
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.performance.HrZoneSet
import com.running.strava.analysis.performance.ZoneSource

/** How the HR zones are built. Auto picks Garmin's zones unless the owner overrode the max HR. */
enum class ZoneMethod(val label: String, val shortLabel: String) {
    AUTO("Automatisch (Garmin, tenzij je de max-HR zelf instelt)", "Automatisch"),
    GARMIN("Garmin-zones", "Garmin"),
    PCT_MAX("% van de max-HR", "% max-HR"),
    KARVONEN("Karvonen (hartslagreserve)", "Karvonen"),
    ;

    companion object {
        fun parse(raw: String?): ZoneMethod? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class ZoneRow(val zone: Int, val name: String, val description: String, val min: Int, val max: Int, val range: String)

data class HrZoneView(
    val method: ZoneMethod,
    val methodLabel: String,
    val source: String,
    val rows: List<ZoneRow>,
    /** Why the app could or could not use the owner's preference. */
    val note: String?,
)

data class PaceZoneRow(val name: String, val description: String, val fast: Double, val slow: Double, val range: String, val pct: String)

data class PaceZoneView(
    val source: String,
    val criticalSpeedMs: Double,
    val rows: List<PaceZoneRow>,
    val note: String?,
)

object PhysiologyZones {
    /**
     * The one place that decides which zone set the app uses, so the page and every analysis agree. A manual max HR
     * switches the automatic choice to the app's %HRmax zones, because otherwise the override would only change a
     * number on the page while the zones kept following Garmin's wrong value. An explicit preference that has no data
     * falls back to what is possible; [hr] explains that in a note.
     */
    fun hrSet(
        preference: ZoneMethod?,
        garminRows: List<GarminHeartRateZones>,
        maxHrBpm: Int?,
        restingHrBpm: Int?,
        manualMaxHr: Boolean,
    ): HrZoneSet? {
        val method = preference ?: ZoneMethod.AUTO
        val garmin = HrZoneSet.garmin(garminRows)
        val app = maxHrBpm?.let { HrZoneSet.app(it) }
        val karvonen = if (maxHrBpm != null && restingHrBpm != null && restingHrBpm < maxHrBpm) {
            HrZoneSet.karvonen(maxHrBpm, restingHrBpm)
        } else {
            null
        }
        return when (method) {
            ZoneMethod.GARMIN -> garmin ?: app
            ZoneMethod.PCT_MAX -> app
            ZoneMethod.KARVONEN -> karvonen ?: garmin ?: app
            ZoneMethod.AUTO -> when {
                manualMaxHr && app != null -> app
                garmin != null -> garmin
                else -> app
            }
        }
    }

    /**
     * Five HR zones from the resolved values, with the source and a note for the physiology page.
     */
    fun hr(
        preference: ZoneMethod?,
        garminRows: List<GarminHeartRateZones>,
        maxHr: ParameterValue?,
        restingHr: ParameterValue?,
        manualMaxHr: Boolean,
    ): HrZoneView? {
        val set = hrSet(
            preference,
            garminRows,
            maxHr?.value?.roundToInt(),
            restingHr?.value?.roundToInt(),
            manualMaxHr,
        ) ?: return null
        val chosen = when (set.source) {
            ZoneSource.GARMIN -> ZoneMethod.GARMIN
            ZoneSource.APP -> ZoneMethod.PCT_MAX
            ZoneSource.KARVONEN -> ZoneMethod.KARVONEN
        }

        val rows = when (chosen) {
            ZoneMethod.GARMIN -> set.floors.mapIndexed { i, floor ->
                val upper = if (i == 4) null else set.floors[i + 1] - 1
                ZoneRow(i + 1, HrNames.NAMES[i], HrNames.DESCRIPTIONS[i], floor, upper ?: floor, range(floor, upper))
            }
            ZoneMethod.PCT_MAX -> zones(HrZones.pctMax(maxHr!!.value.roundToInt()))
            ZoneMethod.KARVONEN -> zones(HrZones.karvonen(maxHr!!.value.roundToInt(), restingHr!!.value.roundToInt()))
            ZoneMethod.AUTO -> emptyList()
        }
        val source = when (chosen) {
            ZoneMethod.GARMIN -> "Garmin-zones (${if (garminRows.any { it.sport.equals("RUNNING", true) }) "hardlopen" else "standaard"}), zoals Garmin ze nu instelt"
            ZoneMethod.PCT_MAX -> "% van je ${if (manualMaxHr) "handmatige" else "geschatte"} max-HR (${maxHr!!.value.roundToInt()} bpm)"
            ZoneMethod.KARVONEN -> "Karvonen met je rusthartslag ${restingHr!!.value.roundToInt()} bpm en max-HR ${maxHr!!.value.roundToInt()} bpm"
            ZoneMethod.AUTO -> ""
        }
        val note = when {
            preference == ZoneMethod.GARMIN && chosen == ZoneMethod.PCT_MAX ->
                "Garmin heeft geen volledige zones bewaard; de app gebruikt daarom % van je max-HR."
            preference == ZoneMethod.GARMIN && manualMaxHr ->
                "Let op: je handmatige max-HR wordt hier niet gebruikt, want je koos zelf de Garmin-zones."
            preference == ZoneMethod.KARVONEN && chosen != ZoneMethod.KARVONEN && (restingHr == null || maxHr == null) ->
                "Karvonen heeft een max-HR en een rusthartslag nodig. Een van beide ontbreekt; de app gebruikt de zones hieronder."
            preference == ZoneMethod.KARVONEN && chosen != ZoneMethod.KARVONEN && restingHr != null && maxHr != null ->
                "Je rusthartslag ligt niet onder je max-HR; Karvonen kan dan geen zones maken. De app gebruikt de zones hieronder."
            manualMaxHr && chosen == ZoneMethod.PCT_MAX ->
                "De zones volgen je handmatige max-HR, niet de zones die Garmin zelf instelde."
            else -> null
        }
        return HrZoneView(chosen, chosen.label, source, rows, note)
    }

    private fun zones(list: List<HrZones.Zone>): List<ZoneRow> = list.map {
        ZoneRow(it.zone, it.name, it.description, it.minBpm, it.maxBpm, "${it.minBpm}–${it.maxBpm} bpm")
    }

    private fun range(floor: Int, upper: Int?): String = if (upper == null) "$floor bpm en hoger" else "$floor–$upper bpm"

    /**
     * Pace zones from the critical speed, as a share of the CS speed. The app's own model, not a measured threshold:
     * CS is the speed the runner can hold for roughly 30 to 60 minutes, so 100 % CS is the threshold zone.
     */
    val PACE_BOUNDS = listOf(0.70, 0.80, 0.88, 1.00, 1.08)
    private val PACE_NAMES = listOf("Herstel", "Duur", "Steady", "Drempel", "Interval", "Repetitie")
    private val PACE_DESCRIPTIONS = listOf(
        "Zeer rustig; herstel tussen trainingen.",
        "Rustige duurlopen, de aerobe basis.",
        "Stevige duurloop, net onder de drempel.",
        "Rond je kritische snelheid: tempolopen en drempelwerk.",
        "Korter dan de drempel; intervallen van enkele minuten.",
        "Korte, snelle reps; snelheid, geen duur.",
    )
    private val PACE_PCT = listOf("< 70 % CS", "70–80 % CS", "80–88 % CS", "88–100 % CS", "100–108 % CS", "> 108 % CS")

    fun pace(criticalSpeed: ParameterValue?): PaceZoneView? {
        val cs = criticalSpeed ?: return null
        val rows = (0..5).map { i ->
            val slower = if (i == 0) null else cs.value * PACE_BOUNDS[i - 1]
            val faster = if (i == 5) null else cs.value * PACE_BOUNDS[i]
            val fastPace = Physiology.secondsPerKm(faster) ?: 0.0
            val slowPace = Physiology.secondsPerKm(slower) ?: Double.MAX_VALUE
            PaceZoneRow(
                name = PACE_NAMES[i],
                description = PACE_DESCRIPTIONS[i],
                fast = fastPace,
                slow = slowPace,
                range = when {
                    i == 0 -> "trager dan ${Physiology.paceText(fastPace)} /km"
                    i == 5 -> "sneller dan ${Physiology.paceText(slowPace)} /km"
                    else -> "${Physiology.paceText(fastPace)}–${Physiology.paceText(slowPace)} /km"
                },
                pct = PACE_PCT[i],
            )
        }
        val source = if (criticalSpeed.origin == ParameterOrigin.MANUAL) {
            "Je handmatige kritische snelheid (${Physiology.paceText(Physiology.secondsPerKm(cs.value))} /km)"
        } else {
            "Je kritische snelheid uit het model (${Physiology.paceText(Physiology.secondsPerKm(cs.value))} /km)"
        }
        return PaceZoneView(
            source,
            cs.value,
            rows,
            "De grenzen zijn een model van de app (percentages van je kritische snelheid), geen gemeten tempo- of lactaatdrempel.",
        )
    }
}

private object HrNames {
    val NAMES = listOf("Herstel", "Duur", "Matig", "Drempel", "VO2max")
    val DESCRIPTIONS = listOf(
        "Zeer licht: herstellopen, warming-up en cooling-down.",
        "Licht: rustige duurlopen, aerobe basis.",
        "Matig: steady duurloop; rond marathontempo voor veel lopers.",
        "Zwaar: tempolopen rond de (lactaat)drempel.",
        "Zeer zwaar: korte intervallen richting maximale inspanning.",
    )
}
