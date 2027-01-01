package com.running.analysis

import com.running.strava.analysis.Format
import com.running.strava.analysis.performance.Agreement
import com.running.strava.analysis.performance.ComparableRuns
import com.running.strava.analysis.performance.Criterion
import com.running.strava.analysis.performance.RunProfile
import com.running.strava.analysis.terrain.Terrain
import com.running.strava.domain.SessionType
import com.running.weather.WeatherText
import com.running.weather.Wind

/** One measurement of a run with what it means and how it compares to your own recent runs. */
data class Metric(
    val label: String,
    val tip: String?,
    val value: String,
    val available: Boolean,
    val explanation: String,
    val context: String?,
)

data class CriterionHead(val short: String, val long: String)
data class CriterionCell(val symbol: String, val css: String, val title: String)
data class CmpFilterOption(val value: String, val label: String, val count: Int)

data class CmpRow(
    val id: Long,
    val date: String,
    /** ISO date, used by the list filter (never shown). */
    val iso: String,
    val distanceMeters: Double,
    val sport: String,
    val name: String,
    /** Interval-type key for the list filter, e.g. "1000 m", "3:00", "tempo:5000" or "mixed". */
    val intervalType: String?,
    val km: String,
    val pace: String,
    val gap: String,
    val hr: String,
    val ef: String,
    val drift: String,
    val cells: List<CriterionCell>,
    val agree: String,
    val self: Boolean,
)

data class RepRow(
    val number: Int,
    val distance: String,
    val time: String,
    val pace: String,
    val hr: String,
    val rest: String,
    val hrr: String,
    /** App-estimated wind on this rep's route: "tegen 15 s/km", "mee 8 s/km" or "zijwind". */
    val wind: String? = null,
    /** App-estimated wind-neutral pace for this rep, kept separate from the measured actual pace. */
    val windAdjustedPace: String? = null,
)

data class RunPage(
    val date: String,
    val facts: List<Tile>,
    val metrics: List<Metric>,
    val zoneShares: List<ZoneShare>?,
    val zoneNote: String,
    val intervalSignature: String?,
    val reps: List<RepRow>,
    val cmpHeads: List<CriterionHead>,
    val cmpRows: List<CmpRow>,
    val cmpSort: CmpSort,
    /** Sport options present in the comparable list, for the same filter as the compare-runs picker. */
    val cmpSports: List<CriterionHead>,
    /** Interval types present in the comparable list; empty outside interval and tempo sessions. */
    val cmpIntervalTypes: List<CmpFilterOption>,
    val cmpFrom: String,
    val cmpTill: String,
    val cmpMessage: String?,
    val hiddenCriteria: List<String>,
    /** Wind note for the intervals section: an estimated headwind/tailwind effect on this route, null when neutral. */
    val windNote: String? = null,
    /** Per-rep wind summary, so a headwind in the last reps is not hidden by a neutral whole-route average. */
    val repWindSummary: String? = null,
    /** True when at least one rep has an estimated wind value, so the table can show the wind column. */
    val hasRepWind: Boolean = false,
    /** True when the user explicitly enabled weather and wind on this page; off by default like before the feature. */
    val showWind: Boolean = false,
)

/** Ordering of the comparable runs on the run analysis page. */
enum class CmpSort { SIMILARITY, DATE }

object RunPageBuilder {
    private const val DECOUPLING_RULE = 5.0

    private val SHORT = mapOf(
        Criterion.HR to CriterionHead("HR ±5", "Gemiddelde hartslag binnen 5 bpm van deze run"),
        Criterion.ZONE to CriterionHead("Zone", "Gemiddelde hartslag in dezelfde hartslagzone"),
        Criterion.TEMPERATURE to CriterionHead("Temp.", "Temperatuur binnen 5 °C"),
        Criterion.START to CriterionHead("Start", "Startpunt binnen 1 km"),
        Criterion.ELEVATION to CriterionHead("Hoogte", "Hoogtemeters per km binnen 5 m van deze run"),
    )

    fun build(
        report: RunReport,
        sort: CmpSort = CmpSort.SIMILARITY,
        sportOf: (Long) -> String = { "weg" },
        showWind: Boolean = false,
    ): RunPage {
        val a = report.run
        val t = report.typical
        val pace = Format.pace(a.distanceMeters / a.movingSeconds)
        val paceSeconds = if (a.distanceMeters > 0.0 && a.movingSeconds > 0) a.movingSeconds * 1000.0 / a.distanceMeters else null
        val notSteady = a.steadyFailure?.let { "Alleen voor stabiele runs; deze run telt niet mee: ${it.text}." }

        val facts = listOf(
            Tile("Afstand", Format.km(a.distanceMeters)),
            Tile("Gemiddeld tempo", pace, "bewegingstijd ${Format.duration(a.movingSeconds)}"),
            Tile("Gemiddelde hartslag", Format.hr(a.avgHr)),
            Tile("Sessietype", PerformanceText.typeText(a.sessionType), "automatisch herkend", "sessietype", estimate = true),
            Tile("Stabiele run?", if (a.steady) "ja" else "nee", a.steadyFailure?.text ?: "telt mee voor de trends", "stabiele-run", if (a.steady) Tone.GOOD else Tone.NONE),
            Tile("Hartslagdekking", PerformanceText.nv(if (a.hasStream) Format.percent(a.coverage * 100, 0) else "-"), if (a.hasStream) "minimum 90 % voor hartslaganalyses" else "geen detailmetingen", "hartslagdekking",
                if (!a.hasStream) Tone.NONE else if (a.coverage >= 0.9) Tone.GOOD else Tone.UNCERTAIN),
            Tile("Terreinklasse", a.terrain.text, "${Format.decimal(a.elevationPerKm, 1)} hoogtemeter per km", "terrein"),
            Tile("Ondergrond", a.surface.full, "${a.terrainSource.label} · zekerheid ${a.terrainConfidence.label}", "ondergrond",
                if (a.terrainConfirmed) Tone.GOOD else if (a.surface == Terrain.UNKNOWN) Tone.UNCERTAIN else Tone.NONE),
        )

        val ef = a.ef
        val metrics = buildList {
            add(Metric(
                "Efficiëntie (EF) van het stabiele deel", "ef",
                ef?.let { PerformanceText.efMetres(it.ef) + " per hartslag" } ?: PerformanceText.NO_MEASUREMENT, ef != null,
                "Hoeveel meter je per hartslag aflegde, gemeten na de eerste 10 minuten (${ef?.let { Format.decimal(it.windowMinutes, 0, unit = "minuten") } ?: "het stabiele deel"}). Hoger = efficiënter.",
                if (ef == null) notSteady else t?.efSameStratum?.let { "Jouw mediaan bij vergelijkbare hartslag (laatste ${t.days} dagen): ${PerformanceText.efMetres(it)} over ${t.nEf} runs." },
            ))
            add(Metric(
                "Efficiëntie op hellingsgecorrigeerd tempo", "gap",
                ef?.efGap?.let { PerformanceText.efMetres(it) + " per hartslag" } ?: PerformanceText.NO_MEASUREMENT, ef?.efGap != null,
                "Dezelfde efficiëntie, maar met het tempo omgerekend naar vlak terrein (GAP). Haalt het effect van heuvels weg.",
                if (ef == null) notSteady else if (ef.efGap == null) "Niet beschikbaar: geen bruikbare hellingsdata." else null,
            ))
            add(Metric(
                "GAP (hellingsgecorrigeerd tempo)", "gap",
                a.gap?.gapSpeed?.let { Format.pace(it) } ?: PerformanceText.NO_MEASUREMENT, a.gap?.gapSpeed != null,
                "Het tempo dat je met dezelfde inspanning op vlak terrein zou lopen. Bergop telt sneller, bergaf trager. Je echte gemiddelde tempo was $pace.",
                if (a.gap?.gapSpeed == null) "Niet beschikbaar: ${a.gap?.reason ?: if (a.hasStream) "te weinig bruikbare hartslag- of hellingsdata" else "geen detailmetingen"}." else null,
            ))
            val d = a.drift
            add(Metric(
                "Hartslagdrift", "drift",
                if (d != null && d.driftAvailable) "${PerformanceText.pct(d.driftPct)} (${Format.decimal(d.driftBpm, 0, signed = true, unit = "bpm")})" else "-", d != null && d.driftAvailable,
                "Hoeveel hoger je hartslag in de tweede helft lag dan in de eerste helft, bij hetzelfde tempo. Lager = gunstiger.",
                when {
                    d == null -> notSteady
                    !d.driftAvailable -> "Niet berekend: je tempo verschilde ${Format.percent(abs1(d.speedRatio), 1)} tussen beide helften (maximum 5 %). Kijk naar de ontkoppeling."
                    else -> t?.driftPct?.let { "Jouw mediaan (stabiele runs, laatste ${t.days} dagen): ${Format.percent(it, 1)}." }
                },
            ))
            add(Metric(
                "Ontkoppeling", "ontkoppeling",
                d?.let { PerformanceText.pct(it.decouplingPct) } ?: PerformanceText.NO_MEASUREMENT, d != null,
                "Hoeveel minder meter per hartslag je in de tweede helft had. 0 % = even efficiënt tot het einde. Vuistregel bij coaches: onder 5 % (niet gevalideerd).",
                if (d == null) notSteady else listOfNotNull(
                    if (d.decouplingPct > DECOUPLING_RULE) "Boven de vuistregel van 5 %." else "Onder de vuistregel van 5 %.",
                    t?.decouplingPct?.let { "Jouw mediaan: ${Format.percent(it, 1)}." },
                ).joinToString(" "),
            ))
            val dur = a.durability
            val durChange = dur?.takeIf { it.eligible }?.efChangeAt60Pct
            val durBaseline = dur?.baseline?.let { " (${it.text})" } ?: ""
            add(Metric(
                "Efficiëntie na een uur", "duurzaamheid",
                durChange?.let { Format.percent(100 + it, 0) + " van het basisblok" } ?: PerformanceText.NO_MEASUREMENT, durChange != null,
                "Je EF in het blok vanaf minuut 60, als percentage van het basisblok$durBaseline. 100 % = je bleef even efficiënt. " +
                    "Het basisblok is minuut 20-30 wanneer de run lang genoeg is en de hartslag betrouwbaar; anders minuut 10-20.",
                when {
                    !a.steady -> notSteady
                    dur == null -> "Niet berekend: geen detailmetingen."
                    !dur.eligible -> dur.reason?.replaceFirstChar { it.uppercase() }
                    durChange == null -> "Geen betrouwbaar blok op minuut 60: te veel ontbrekende data."
                    else -> listOfNotNull(
                        t?.efChangeAt60Pct?.let { "Jouw mediaan: ${Format.percent(100 + it, 0)} (${t.nDurability} runs)." },
                        dur.baselineReason?.replaceFirstChar { it.uppercase() },
                        dur.reliability?.notes?.takeIf { it.isNotEmpty() }?.joinToString("; ")?.replaceFirstChar { it.uppercase() },
                    ).joinToString(" ")
                },
            ))
            add(Metric(
                "Tempospreiding", "stabiele-run",
                a.evennessPct?.let { Format.percent(it, 1) } ?: PerformanceText.NO_MEASUREMENT, a.evennessPct != null,
                "De spreiding van je tempo over blokken van 5 minuten: (traagste − snelste) / gemiddelde. Dezelfde maat als op de vergelijkingspagina.",
                if (a.evennessPct == null) "Niet beschikbaar: te weinig detailmetingen." else null,
            ))
            if (showWind) {
                val sensorTemp = a.sensorTempC
                val weatherText = a.weather?.let { WeatherText.summary(it) + " " + WeatherText.sourceNote(it) }
                val sensorText = sensorTemp?.let { WeatherText.sensorTemperature(it) }
                add(Metric(
                    "Weer en wind", "weer",
                    a.weather?.let { WeatherText.short(it) }
                        ?: sensorTemp?.let { WeatherText.sensorShort(it) }
                        ?: PerformanceText.NO_MEASUREMENT,
                    a.weather != null || sensorTemp != null,
                    listOfNotNull(weatherText, sensorText).joinToString(" ").ifEmpty { "Geen weergegevens voor deze training." },
                    when {
                        a.weather == null -> null
                        a.windEffect == null -> "Geen bruikbare windrichting of route om het windeffect te schatten."
                        else -> WeatherText.windEffect(a.windEffect, paceSeconds)
                    },
                ))
            }
        }

        val set = report.zoneSet
        val shares = report.zoneSeconds?.let { secs ->
            val total = secs.sum()
            secs.mapIndexed { i, s ->
                val range = if (set == null) "" else if (i == 4) "vanaf ${set.floors[4]} bpm" else if (i == 0) "tot ${set.floors[1] - 1} bpm" else "${set.floors[i]}-${set.floors[i + 1] - 1} bpm"
                ZoneShare(i + 1, if (total > 0) s / total * 100 else 0.0, Format.decimal(s / 60, 0, unit = "min"), range)
            }
        }

        val reps = a.intervals?.reps.orEmpty().map { rep ->
            // Actual measured pace stays in its own column; the wind-adjusted pace is a separate app estimate
            // per rep from that rep's own GPS route, never corrected with the session-average wind effect.
            // Wind is only shown (and these strings only computed) when the user ticks the weather/wind checkbox.
            val repPaceSecondsPerKm = if (showWind && rep.speed > 0.0) 1000.0 / rep.speed else null
            val wind = rep.windEffect?.takeIf { showWind }
            val adjustedPace = if (repPaceSecondsPerKm != null && wind != null) {
                Wind.adjustedPaceSecondsPerKm(repPaceSecondsPerKm, wind).takeIf { it > 0.0 }
            } else {
                null
            }
            RepRow(
                rep.number, Format.decimal(rep.distanceMeters, 0, unit = "m"), Format.duration(rep.seconds), Format.pace(rep.speed), Format.hr(rep.avgHr),
                rep.recoverySeconds?.let { Format.duration(it) } ?: PerformanceText.NO_MEASUREMENT,
                rep.hrr?.let { "${Format.decimal(it.hrr60, 0, unit = "bpm")} (${it.protocol.text})" } ?: "- (${rep.hrrNote ?: "niet gemeten"})",
                wind?.let { WeatherText.repWindCell(it) },
                adjustedPace?.let { Format.paceFromSeconds(it) },
            )
        }

        val c = report.comparable
        val shown = Criterion.entries.filter { k ->
            c.matches.any { it.criteria[k] != Agreement.UNKNOWN }
        }
        val hidden = Criterion.entries.filter { it !in shown }.map { it.text }
        val matches = c.matches
        val rows = buildList {
            report.reference?.takeIf { matches.isNotEmpty() }?.let {
                add(row(it, null, shown, a.name, true, sportOf(it.activityId), report.intervalTypes[it.activityId]))
            }
            matches.forEach { m ->
                add(row(m.run, m, shown, report.names[m.run.activityId] ?: "", false, sportOf(m.run.activityId), report.intervalTypes[m.run.activityId]))
            }
        }
        val ordered = when (sort) {
            CmpSort.SIMILARITY -> rows
            // Same selection, newest first: the current run takes its own place in the chronology.
            CmpSort.DATE -> rows.sortedWith(compareByDescending<CmpRow> { it.iso }.thenByDescending { it.self })
        }
        val sports = linkedMapOf<String, String>()
        rows.forEach { s ->
            val label = when (s.sport) {
                "weg" -> "Weg"
                "trail" -> "Trail"
                "gemengd" -> "Gemengd weg en onverhard"
                "onbekend" -> "Onbekend"
                "loopband" -> "Loopband of virtueel"
                else -> s.sport
            }
            sports.putIfAbsent(s.sport, label)
        }
        val intervalTypes = linkedMapOf<String, CmpFilterOption>()
        if (a.sessionType == SessionType.INTERVAL || a.sessionType == SessionType.TEMPO) {
            rows.forEach { r ->
                val key = r.intervalType ?: return@forEach
                val existing = intervalTypes[key]
                intervalTypes[key] = if (existing == null) CmpFilterOption(key, intervalTypeLabel(key), 1)
                else existing.copy(count = existing.count + 1)
            }
        }
        val dates = rows.map { it.iso }.sorted()
        return RunPage(
            PerfDates.dayLong(a.date), facts, metrics, shares, report.zoneNote,
            a.intervals?.signature, reps, shown.map { SHORT.getValue(it) }, ordered, sort,
            sports.map { (v, label) -> CriterionHead(v, label) },
            if (intervalTypes.size > 1) intervalTypes.values.toList() else emptyList(),
            dates.firstOrNull() ?: "", dates.lastOrNull() ?: "",
            c.message?.replaceFirstChar { it.uppercase() }, hidden,
            a.windEffect?.takeIf { showWind }?.let { WeatherText.windNote(it, paceSeconds) },
            a.intervals?.repWind?.takeIf { showWind }?.let { WeatherText.repWindSummary(it) },
            reps.any { it.wind != null },
            showWind,
        )
    }

    /** Dutch label for an interval-type key (rep size, tempo block size or mixed). */
    private fun intervalTypeLabel(key: String): String = when {
        key == "mixed" -> "Gemengd"
        key.startsWith("tempo:") -> {
            val metres = key.removePrefix("tempo:").toIntOrNull()
            if (metres == null) "Tempoblok" else "Tempoblok " + Format.decimal(metres / 1000.0, 1, unit = "km", trim = true)
        }
        else -> key
    }

    private fun abs1(ratio: Double) = kotlin.math.abs(ratio - 1) * 100

    private fun row(p: RunProfile, m: ComparableRuns.Match?, shown: List<Criterion>, name: String, self: Boolean, sport: String, intervalType: String?) = CmpRow(
        id = p.activityId, date = PerfDates.day(p.date), iso = p.date.toString(),
        distanceMeters = p.distanceMeters, sport = sport, name = name, intervalType = intervalType, km = Format.km(p.distanceMeters), pace = Format.pace(p.speed),
        gap = p.gapSpeed?.let { Format.pace(it) } ?: PerformanceText.NO_MEASUREMENT, hr = Format.hr(p.avgHr), ef = PerformanceText.efMetres(p.efWindow),
        drift = p.driftPct?.let { Format.percent(it, 1, signed = true) } ?: PerformanceText.NO_MEASUREMENT,
        cells = shown.map { k ->
            when (m?.criteria?.get(k)) {
                null -> CriterionCell("", "crit-self", "")
                Agreement.AGREE -> CriterionCell("✓", "crit-yes", SHORT.getValue(k).long + ": ja")
                Agreement.DIFFER -> CriterionCell("✗", "crit-no", SHORT.getValue(k).long + ": nee")
                Agreement.UNKNOWN -> CriterionCell("?", "crit-unknown", SHORT.getValue(k).long + ": onbekend")
            }
        },
        agree = m?.let { "${it.agreeing}/${shown.size}" } ?: "",
        self = self,
    )
}
