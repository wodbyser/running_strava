package com.running.analysis

import com.running.garmin.recovery.Baseline
import com.running.garmin.recovery.BaselineStatus
import com.running.garmin.recovery.DailySeries
import com.running.garmin.recovery.DeviationBand
import com.running.garmin.recovery.MetricAnalysis
import com.running.garmin.recovery.NormPoint
import com.running.garmin.recovery.NormSide
import com.running.garmin.recovery.PeriodMetricKind
import com.running.garmin.recovery.PeriodReport
import com.running.garmin.recovery.ReadinessBasis
import com.running.garmin.recovery.ReadinessComponent
import com.running.garmin.recovery.ReadinessKind
import com.running.garmin.recovery.RecoveryReport
import com.running.garmin.recovery.RecoveryWindows
import com.running.garmin.recovery.RestingHrSource
import com.running.garmin.recovery.SleepPhaseAnalysis
import com.running.garmin.recovery.SleepPhaseItem
import com.running.garmin.recovery.SleepPhaseKind
import com.running.garmin.recovery.SustainedDirection
import com.running.strava.analysis.Format
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** Small coloured label. Colours mean distance from your own norm, never good or bad. */
data class Pill(val text: String, val tone: Tone)

data class StageShare(val label: String, val pct: Double, val css: String)

data class NightBar(val label: String, val heightPct: Int, val text: String, val below: Boolean)

/** Position (0-100) of the day minimum, maximum and wake level on a 0-100 Body Battery scale. */
data class BatteryRange(val min: Int, val max: Int, val wake: Int?)

/** One row of the sleep-phase analysis inside the sleep card. */
data class SleepAnalysisRow(
    val label: String,
    val value: String,
    val reference: String,
    val points: String,
)

/** Local, transparent sleep-night analysis: weighted score, per-component rows and the general ranges used. */
data class SleepAnalysisView(
    val score: String,
    val qualifier: String,
    val qualifierTone: Tone,
    val observations: List<String>,
    val rows: List<SleepAnalysisRow>,
    val missingNote: String?,
    val generalNote: String,
    val method: List<String>,
)

data class MetricCard(
    val id: String,
    val title: String,
    val tip: String?,
    val kind: Kind,
    val value: String,
    val pill: Pill?,
    val norm: String?,
    val trend: String?,
    val facts: List<Pair<String, String>> = emptyList(),
    val norms: List<String> = emptyList(),
    val note: String? = null,
    val stages: List<StageShare> = emptyList(),
    val nights: List<NightBar> = emptyList(),
    val nightsTarget: Int? = null,
    val battery: BatteryRange? = null,
    val sleepAnalysis: SleepAnalysisView? = null,
)

/**
 * One cell of the recovery day table. [mark] is the word next to the colour (improvement plan 3.6): a coloured cell
 * alone is not readable for everyone, so "afwijkend" and "sterk afwijkend" are written too.
 */
data class DayCell(val text: String, val css: String, val mark: String? = null)

data class DayRow(val date: String, val cells: List<DayCell>)

data class PeriodTile(val label: String, val tip: String?, val value: String, val range: String, val change: String, val arrow: String, val available: Boolean)

data class RecoveryView(
    val cards: List<MetricCard>,
    val dayHeaders: List<String>,
    val dayRows: List<DayRow>,
    val charts: Map<String, Any?>,
    val tiles: List<PeriodTile> = emptyList(),
    val periodTitle: String? = null,
    val periodSub: String? = null,
)

/** Builds the redesigned Herstel page: cards, charts with the own-norm band, and a colour-coded day table. */
object RecoveryViewBuilder {
    private fun num(v: Double): String = Format.decimal(v, 1, trim = true)
    private fun pct(v: Double) = Format.percent(v, 0)
    private fun hm(minutes: Double): String { val m = minutes.roundToInt(); return "${m / 60}:${(m % 60).toString().padStart(2, '0')} u" }
    private fun signed(v: Double) = Format.decimal(v, 1, signed = true)
    private val DAYS = listOf("ma", "di", "wo", "do", "vr", "za", "zo")

    private fun shortDay(d: LocalDate) = "${DAYS[d.dayOfWeek.value - 1]} ${PerfDates.dayShort(d)}"

    fun tone(band: DeviationBand?) = when (band) {
        DeviationBand.WITHIN -> Tone.GOOD
        DeviationBand.DEVIATING -> Tone.UNCERTAIN
        DeviationBand.STRONG -> Tone.BAD
        null -> Tone.NONE
    }

    private fun pill(m: MetricAnalysis?): Pill? {
        val p = m?.primary ?: return null
        if (p.status != BaselineStatus.OK || p.deviation == null) return null
        val d = p.deviation!!
        val dir = if (d > 0) "hoger" else "lager"
        return when (p.band!!) {
            DeviationBand.WITHIN -> Pill("binnen je eigen norm", Tone.GOOD)
            DeviationBand.DEVIATING -> Pill("$dir dan normaal", Tone.UNCERTAIN)
            DeviationBand.STRONG -> Pill("duidelijk $dir dan normaal", Tone.BAD)
        }
    }

    /** HRV is judged against Garmin's balanced range, so its pill says so; the own median never decides. */
    private fun garminPill(c: ReadinessComponent, m: MetricAnalysis?): Pill? {
        if (c.basis != ReadinessBasis.GARMIN_RANGE) return pill(m)
        val band = c.band ?: return null
        val above = (c.value ?: return null) > (c.garminUpper ?: return null)
        return when (band) {
            DeviationBand.WITHIN -> Pill("binnen Garmins bereik", Tone.GOOD)
            DeviationBand.DEVIATING -> Pill(if (above) "boven Garmins bereik" else "onder Garmins bereik", Tone.UNCERTAIN)
            DeviationBand.STRONG -> Pill(if (above) "duidelijk boven Garmins bereik" else "duidelijk onder Garmins bereik", Tone.BAD)
        }
    }

    /** The norm line of the HRV card: Garmin's range, with the own median as an extra fact. */
    private fun garminNormLine(c: ReadinessComponent, m: MetricAnalysis?): String? {
        if (c.basis != ReadinessBasis.GARMIN_RANGE) {
            return normLine(m, { v -> "${num(v)} ms" })?.let { "$it · Garmin gaf geen balansbereik voor deze nacht, daarom je eigen mediaan." }
        }
        val low = num(c.garminLow ?: return null)
        val upper = num(c.garminUpper ?: return null)
        val v = c.value ?: return null
        val verdict = when {
            v < (c.garminLow ?: return null) -> "${num((c.garminLow ?: 0.0) - v)} ms onder Garmins bereik"
            v > (c.garminUpper ?: return null) -> "${num(v - (c.garminUpper ?: 0.0))} ms boven Garmins bereik"
            else -> "binnen Garmins bereik"
        }
        return "Garmin-bereik $low tot $upper ms (Garmin past dit zelf aan) · $verdict"
    }

    private fun normLine(m: MetricAnalysis?, fmt: (Double) -> String, side: NormSide = NormSide.BOTH_SIDES): String? {
        val p = m?.primary ?: return null
        return when (p.status) {
            BaselineStatus.OK -> "Eigen norm ${fmt(p.median!!)} (mediaan van ${p.n} dagen)" + (p.deviation?.let { d ->
                " · afwijking ${signed(d)} SD" + if (Baseline.outside(d, side) == 0.0) " (telt niet als afwijking)" else ""
            } ?: "")
            BaselineStatus.INSUFFICIENT -> "Nog geen eigen norm: ${p.n} van de ${p.needed} nodige dagen met data."
        }
    }

    private fun trendLine(m: MetricAnalysis?, fmt: (Double) -> String, w: RecoveryWindows): String? {
        val t = m?.trend ?: return null
        val level = if (t.status == BaselineStatus.OK) {
            val dev = t.deviation!!
            val word = when {
                abs(dev) < Baseline.DEVIATING_AT -> "vergelijkbaar"
                abs(dev) < Baseline.STRONG_AT -> if (dev > 0) "hoger" else "lager"
                else -> if (dev > 0) "duidelijk hoger" else "duidelijk lager"
            }
            "Laatste ${w.trendRecentDays} dagen: ${fmt(t.recentMedian!!)}, tegenover ${fmt(t.baselineMedian!!)} over de ${w.trendBaselineDays} dagen ervoor ($word)."
        } else "Te weinig dagen voor een trend over de laatste ${w.trendRecentDays} dagen."
        val sustained = when (t.sustained) {
            SustainedDirection.HIGHER -> " Aanhoudend hoger dan je eigen norm: ${t.sustainedDaysHigher} van de laatste ${t.sustainedDaysEvaluated} dagen."
            SustainedDirection.LOWER -> " Aanhoudend lager dan je eigen norm: ${t.sustainedDaysLower} van de laatste ${t.sustainedDaysEvaluated} dagen."
            else -> ""
        }
        return level + sustained
    }

    private fun norms(m: MetricAnalysis?, fmt: (Double) -> String): List<String> =
        m?.windows.orEmpty().map { w -> "${w.windowDays} dagen: " + if (w.status == BaselineStatus.OK) fmt(w.median!!) else "te weinig data" }

    private fun garminHrvStatus(s: String?) = when (s?.uppercase()) {
        null -> null
        "BALANCED" -> "in balans"
        "UNBALANCED" -> "uit balans"
        "LOW" -> "laag"
        "POOR" -> "zeer laag"
        "NONE" -> "nog geen status"
        else -> s.lowercase()
    }

    private fun qualifier(q: String?) = when (q?.uppercase()) {
        null -> null
        "EXCELLENT" -> "uitstekend"
        "GOOD" -> "goed"
        "FAIR" -> "redelijk"
        "POOR" -> "slecht"
        else -> q.lowercase()
    }

    // ---------------------------------------------------------------- day view

    fun day(r: RecoveryReport, sleepTargetMinutes: Int): RecoveryView {
        val w = r.windows
        val ms = { v: Double -> "${num(v)} ms" }
        val bpm = { v: Double -> "${num(v)} bpm" }
        val points = { v: Double -> num(v) }
        val pctF = { v: Double -> "${num(v)} %" }
        val incomplete = " (dag nog bezig)"
        val cards = mutableListOf<MetricCard>()

        val h = r.hrv
        val hrvComponent = r.readiness.components.first { it.kind == ReadinessKind.HRV }
        cards += MetricCard(
            "hrv", "HRV", "hrv", Kind.MEASURED, h.lastNightAvg?.let { "$it ms" } ?: "geen meting",
            garminPill(hrvComponent, h.metric), garminNormLine(hrvComponent, h.metric), trendLine(h.metric, ms, w),
            listOfNotNull(
                if (h.garminBalancedLow != null && h.garminBalancedUpper != null) "Garmin-bereik" to "${h.garminBalancedLow} tot ${h.garminBalancedUpper} ms" else null,
                garminHrvStatus(h.garminStatus)?.let { "Garmin-status" to it },
                h.weeklyAvg?.let { "Garmin weekgemiddelde" to "$it ms" },
                hrvComponent.median?.let { "Eigen mediaan" to "${num(it)} ms over ${hrvComponent.n} dagen (referentie)" },
            ),
            norms(h.metric, ms),
            "Nachtgemiddelde volgens Garmin. De conclusie beoordeelt HRV tegenover Garmins eigen balansbereik van deze nacht; je eigen mediaan staat eronder als referentie en weegt niet mee.",
        )

        val rr = r.restingHr
        cards += MetricCard(
            "rhr", "Rusthartslag", "rusthartslag", Kind.MEASURED, rr.value?.let { "$it bpm" } ?: "geen meting",
            pill(rr.metric), normLine(rr.metric, bpm, NormSide.HIGHER_ONLY) ?: if (rr.source == RestingHrSource.MANUAL) "Handmatig ingevoerde waarde: zonder geschiedenis is er geen eigen norm." else null,
            trendLine(rr.metric, bpm, w),
            listOf("Bron" to when (rr.source) { RestingHrSource.GARMIN -> "Garmin"; RestingHrSource.MANUAL -> "handmatig ingevoerd"; RestingHrSource.NONE -> "geen" }),
            norms(rr.metric, bpm),
            note = "Alleen een hogere rusthartslag dan je eigen norm telt als afwijkend; een lagere is geen signaal.",
        )

        val s = r.sleep
        val n = s.night
        val stages = if (n != null && !n.stagesHidden && n.deepSharePercent != null) {
            val sleepShare = 100.0 - (n.awakeSharePercent ?: 0.0)
            listOfNotNull(
                n.deepSharePercent?.let { StageShare("Diep", it * sleepShare / 100, "stage-deep") },
                n.lightSharePercent?.let { StageShare("Licht", it * sleepShare / 100, "stage-light") },
                n.remSharePercent?.let { StageShare("REM", it * sleepShare / 100, "stage-rem") },
                n.awakeSharePercent?.let { StageShare("Wakker", it, "stage-awake") },
            )
        } else emptyList()
        val reg = s.regularity
        cards += MetricCard(
            "sleep", "Slaap", null, Kind.MEASURED, n?.durationSeconds?.let { hm(it / 60.0) } ?: "geen meting",
            pill(s.duration), normLine(s.duration, ::hm, NormSide.LOWER_ONLY), trendLine(s.duration, ::hm, w),
            listOfNotNull(
                n?.overallScore?.let { "Garmin-slaapscore" to "$it" + (qualifier(n.overallQualifier)?.let { q -> " ($q)" } ?: "") },
                n?.deepSharePercent?.let { "Diepe slaap" to "${pct(it)} van de slaap (indicatief ${s.deepReferenceLowPercent}-${s.deepReferenceHighPercent} %)" },
                n?.awakeSharePercent?.let { "Wakker in bed" to pct(it) },
                if (reg.status == BaselineStatus.OK) "Regelmaat (${w.regularityNights} nachten)" to
                    "inslapen schommelt ±${Format.decimal(reg.startSdMinutes, 0, unit = "min")}, opstaan ±${Format.decimal(reg.endSdMinutes, 0, unit = "min")}" else null,
            ),
            norms(s.duration, ::hm),
            when {
                n == null -> "Alleen een kortere slaap dan je eigen norm telt als afwijkend; langer is geen signaal."
                n.stagesHidden -> "Slaapfasen niet getoond: meer dan 10 % van de nacht was niet meetbaar. Alleen een kortere slaap dan je eigen norm telt als afwijkend; langer is geen signaal."
                else -> "Slaapfasen zijn een schatting van Garmin. Alleen een kortere slaap dan je eigen norm telt als afwijkend; langer is geen signaal."
            },
            stages = stages,
            sleepAnalysis = sleepAnalysis(r, sleepTargetMinutes),
        )

        val d = r.sleepDebt
        val last7 = r.daily.sleepMinutes.takeLast(w.debtNights)
        val maxMin = (last7.mapNotNull { it.value } + sleepTargetMinutes.toDouble()).maxOrNull() ?: sleepTargetMinutes.toDouble()
        cards += MetricCard(
            "debt", "Slaaptekort (doel ${hm(sleepTargetMinutes.toDouble())})", "slaaptekort", Kind.CALCULATED,
            if (d.status == BaselineStatus.OK) "${hm(d.shortfallSeconds!! / 60.0)} tekort" else "te weinig nachten",
            d.target?.let { t ->
                when (t.band) {
                    DeviationBand.WITHIN -> Pill("binnen je doel", Tone.GOOD)
                    DeviationBand.DEVIATING -> Pill("onder je doel", Tone.UNCERTAIN)
                    DeviationBand.STRONG -> Pill("duidelijk onder je doel", Tone.BAD)
                }
            },
            if (d.status == BaselineStatus.OK) "Over de laatste ${w.debtNights} nachten: ${d.nightsBelowTarget} ${if (d.nightsBelowTarget == 1) "nacht" else "nachten"} korter dan je doel."
            else "Minstens ${d.nightsNeeded} nachten met data nodig (nu ${d.nightsWithData}).",
            null,
            listOfNotNull(
                d.netBalanceSeconds?.let { "Netto saldo" to (if (it < 0) "-" else "+") + hm(abs(it) / 60.0) },
                d.target?.let { "Gemiddeld tekort" to "${Format.decimal(it.averageShortfallMinutes, 0)} min per nacht" },
            ),
            note = "Lange nachten compenseren korte nachten niet; dutjes tellen niet mee.",
            nights = last7.map { p ->
                val v = p.value
                NightBar(shortDay(p.date), if (v == null) 0 else (v / maxMin * 100).roundToInt(), v?.let { hm(it) } ?: "geen meting", v != null && v < sleepTargetMinutes)
            },
            nightsTarget = (sleepTargetMinutes / maxMin * 100).roundToInt(),
        )

        val b = r.bodyBattery
        cards += MetricCard(
            "bb", "Body Battery bij ontwaken", "body-battery", Kind.ESTIMATE, b.wakeLevel?.toString() ?: "geen meting",
            pill(b.wakeLevelMetric), normLine(b.wakeLevelMetric, points, NormSide.LOWER_ONLY), trendLine(b.wakeLevelMetric, points, w),
            listOfNotNull(
                b.recharge?.let { "Opgeladen tijdens de slaap" to signed(it.toDouble()).removeSuffix(",0") + " punten" + (pill(b.rechargeMetric)?.let { p -> " (${p.text})" } ?: "") },
                b.charged?.let { (if (r.isToday) "Opgeladen vandaag" else "Opgeladen die dag") to "$it" + if (b.incomplete) incomplete else "" },
                b.drained?.let { (if (r.isToday) "Verbruikt vandaag" else "Verbruikt die dag") to "$it" + if (b.incomplete) incomplete else "" },
            ),
            norms(b.wakeLevelMetric, points),
            note = "Alleen een lagere Body Battery bij het ontwaken dan je eigen norm telt als afwijkend; hoger is geen signaal.",
            battery = if (b.minValue != null && b.maxValue != null) BatteryRange(b.minValue!!, b.maxValue!!, b.wakeLevel) else null,
        )

        val st = r.stress
        cards += MetricCard(
            "stress", "Stress", "stress", Kind.ESTIMATE, st.avgLevel?.toString() ?: "geen meting",
            if (st.incomplete) Pill("dag nog bezig", Tone.NONE) else pill(st.avgLevelMetric), normLine(st.avgLevelMetric, points, NormSide.HIGHER_ONLY), trendLine(st.avgLevelMetric, points, w),
            listOfNotNull(
                when {
                    st.highSharePercent != null -> "Tijd met gemiddelde of hoge stress" to pct(st.highSharePercent!!) + (pill(st.highShareMetric)?.let { p -> " (${p.text})" } ?: "")
                    st.tooShort -> "Tijd met gemiddelde of hoge stress" to "te weinig meettijd (${Format.decimal(st.measuredHours ?: 0.0, 0, unit = "u")})"
                    else -> null
                },
            ),
            norms(st.avgLevelMetric, points),
            if (st.incomplete) "Vandaag is nog bezig: de stress van vandaag wordt nog niet met je norm vergeleken. Alleen een hogere gemiddelde stress dan je eigen norm telt als afwijkend; lager is geen signaal."
            else "Alleen een hogere gemiddelde stress dan je eigen norm telt als afwijkend; lager is geen signaal.",
        )

        val (headers, rows) = dayTable(r.daily, w.tableDays)
        return RecoveryView(cards, headers, rows, charts(r.daily.last(w.chartDays), sleepTargetMinutes, highlightLast = true))
    }

    // ---------------------------------------------------------------- sleep-phase analysis

    internal fun sleepPhaseLabel(kind: SleepPhaseKind) = RecoveryText.sleepPhaseLabel(kind)

    private fun ownNormText(item: SleepPhaseItem, fmt: (Double) -> String): String {
        val own = item.ownMedian
        return if (own != null) "eigen norm ${fmt(own)} (n=${item.ownN})"
        else "eigen norm nog niet beschikbaar (${item.ownN} van ${item.ownNeeded} nachten)"
    }

    private fun sleepItemValue(item: SleepPhaseItem): String = when (item.kind) {
        SleepPhaseKind.DURATION -> item.value?.let { hm(it) } ?: PerformanceText.NO_MEASUREMENT
        SleepPhaseKind.DEEP, SleepPhaseKind.LIGHT, SleepPhaseKind.REM, SleepPhaseKind.AWAKE ->
            item.value?.let { pct(it) } ?: PerformanceText.NO_MEASUREMENT
        SleepPhaseKind.REGULARITY ->
            if (item.startSdMinutes != null && item.endSdMinutes != null)
                "±${Format.decimal(item.startSdMinutes, 0)} / ±${Format.decimal(item.endSdMinutes, 0)} min"
            else "te weinig nachten"
    }

    private fun adultRangeHours(): String =
        "${Format.decimal(SleepPhaseAnalysis.ADULT_SLEEP_MIN_MINUTES / 60, 0)}–${Format.decimal(SleepPhaseAnalysis.ADULT_SLEEP_MAX_MINUTES / 60, 0)} u"

    private fun sleepItemReference(item: SleepPhaseItem, targetMinutes: Int): String = when (item.kind) {
        SleepPhaseKind.DURATION ->
            "doel ${hm(targetMinutes.toDouble())} · algemeen ${adultRangeHours()} · ${ownNormText(item, ::hm)}"
        SleepPhaseKind.DEEP ->
            "indicatief ${SleepPhaseAnalysis.DEEP_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.DEEP_TYPICAL_HIGH.toInt()} % · ${ownNormText(item) { pct(it) }}"
        SleepPhaseKind.LIGHT ->
            "gebruikelijk ${SleepPhaseAnalysis.LIGHT_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.LIGHT_TYPICAL_HIGH.toInt()} % · ${ownNormText(item) { pct(it) }}"
        SleepPhaseKind.REM ->
            "gebruikelijk ${SleepPhaseAnalysis.REM_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.REM_TYPICAL_HIGH.toInt()} % · ${ownNormText(item) { pct(it) }}"
        SleepPhaseKind.AWAKE ->
            "richtlijn ${Format.decimal(SleepPhaseAnalysis.AWAKE_TYPICAL_MAX, 0)} % of minder · ${ownNormText(item) { pct(it) }}"
        SleepPhaseKind.REGULARITY ->
            "inslapen / opstaan · richtlijn gemiddeld ±${Format.decimal(SleepPhaseAnalysis.REGULARITY_TYPICAL_MAX_SD_MINUTES, 0)} min of minder (${item.ownN} nachten)"
    }

    private fun sleepAnalysis(r: RecoveryReport, targetMinutes: Int): SleepAnalysisView? {
        val report = SleepPhaseAnalysis.analyze(r.sleep, targetMinutes) ?: return null
        val night = r.sleep.night ?: return null
        val rows = report.items.map { item ->
            SleepAnalysisRow(
                sleepPhaseLabel(item.kind),
                sleepItemValue(item),
                sleepItemReference(item, targetMinutes),
                item.points?.let { "${Format.decimal(it, 1)} / 10" } ?: "geen score",
            )
        }
        val observations = mutableListOf<String>()
        fun add(text: String) {
            if (text !in observations) observations += text
        }
        report.items.forEach { item ->
            val pts = item.points
            val v = item.value
            if (pts != null && v != null && pts < 8.0) {
                when (item.kind) {
                    SleepPhaseKind.DURATION -> if (v < targetMinutes) add(
                        "Slaapduur ${hm(v)} is ${Format.decimal(targetMinutes - v, 0, unit = "min")} korter dan je doel van ${hm(targetMinutes.toDouble())}.",
                    )
                    SleepPhaseKind.DEEP -> if (v < SleepPhaseAnalysis.DEEP_TYPICAL_LOW) add(
                        "Diepe slaap ${pct(v)} ligt onder het indicatieve bereik van ${SleepPhaseAnalysis.DEEP_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.DEEP_TYPICAL_HIGH.toInt()} %.",
                    )
                    SleepPhaseKind.LIGHT -> when {
                        v > SleepPhaseAnalysis.LIGHT_TYPICAL_HIGH -> add(
                            "Lichte slaap ${pct(v)} ligt boven het gebruikelijke bereik van ${SleepPhaseAnalysis.LIGHT_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.LIGHT_TYPICAL_HIGH.toInt()} %.",
                        )
                        v < SleepPhaseAnalysis.LIGHT_TYPICAL_LOW -> add(
                            "Lichte slaap ${pct(v)} ligt onder het gebruikelijke bereik van ${SleepPhaseAnalysis.LIGHT_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.LIGHT_TYPICAL_HIGH.toInt()} %.",
                        )
                    }
                    SleepPhaseKind.REM -> if (v < SleepPhaseAnalysis.REM_TYPICAL_LOW) add(
                        "REM ${pct(v)} ligt onder het gebruikelijke bereik van ${SleepPhaseAnalysis.REM_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.REM_TYPICAL_HIGH.toInt()} %.",
                    )
                    SleepPhaseKind.AWAKE -> if (v > SleepPhaseAnalysis.AWAKE_TYPICAL_MAX) add(
                        "Wakker in bed ${pct(v)} ligt boven de richtlijn van ${Format.decimal(SleepPhaseAnalysis.AWAKE_TYPICAL_MAX, 0)} % of minder.",
                    )
                    SleepPhaseKind.REGULARITY -> if (v > SleepPhaseAnalysis.REGULARITY_TYPICAL_MAX_SD_MINUTES) add(
                        "De slaaptijden schommelen gemiddeld ±${Format.decimal(v, 0, unit = "min")}; de richtlijn is ±${Format.decimal(SleepPhaseAnalysis.REGULARITY_TYPICAL_MAX_SD_MINUTES, 0, unit = "min")} of minder.",
                    )
                }
            }
            if (item.belowOwnNorm) {
                val text = when (item.kind) {
                    SleepPhaseKind.DURATION -> "Slaapduur ligt duidelijk onder je eigen mediaan."
                    SleepPhaseKind.DEEP -> "Diepe slaap ligt duidelijk onder je eigen mediaan."
                    SleepPhaseKind.LIGHT -> "Lichte slaap ligt duidelijk boven je eigen mediaan."
                    SleepPhaseKind.REM -> "REM ligt duidelijk onder je eigen mediaan."
                    SleepPhaseKind.AWAKE -> "Wakker in bed ligt duidelijk boven je eigen mediaan."
                    SleepPhaseKind.REGULARITY -> null
                }
                if (text != null) add(text)
            }
        }
        if (observations.isEmpty()) add("Alle beschikbare onderdelen vallen binnen de gebruikelijke ranges en je eigen norm.")

        val missingNote = if (!report.phasesAvailable) {
            if (night.stagesHidden) "Slaapfasen zijn niet beoordeeld: meer dan 10 % van de nacht was niet meetbaar. De score gebruikt alleen de onderdelen met data."
            else "Slaapfasen zijn niet beoordeeld: niet alle fasen zijn gemeten. De score gebruikt alleen de onderdelen met data."
        } else null

        val generalNote = "Een slaapcyclus duurt ongeveer 90 tot 110 minuten; een nacht heeft meestal 4 tot 6 cycli. " +
            "Diepe slaap valt vooral in de eerste helft van de nacht, REM vooral later. Garmin schat de fasen en levert de totalen per nacht, " +
            "niet de losse cycli. Gebruikelijke verdeling bij volwassenen: diep 15–20 %, licht 45–55 %, REM 20–25 %, wakker in bed 5 % of minder. " +
            "Eén nacht schommelt; de ranges zijn indicatief en geen medische norm."

        val f1 = { v: Double -> Format.decimal(v, 1) }
        val method = listOf(
            "De score is een gewogen gemiddelde op 10: slaapduur ${Format.decimal(SleepPhaseAnalysis.WEIGHT_DURATION * 100, 0)} %, " +
                "diepe slaap ${Format.decimal(SleepPhaseAnalysis.WEIGHT_DEEP * 100, 0)} %, REM ${Format.decimal(SleepPhaseAnalysis.WEIGHT_REM * 100, 0)} %, " +
                "lichte slaap ${Format.decimal(SleepPhaseAnalysis.WEIGHT_LIGHT * 100, 0)} %, wakker in bed ${Format.decimal(SleepPhaseAnalysis.WEIGHT_AWAKE * 100, 0)} % " +
                "en regelmaat ${Format.decimal(SleepPhaseAnalysis.WEIGHT_REGULARITY * 100, 0)} %. Onderdelen zonder data tellen niet mee; hun gewicht wordt evenredig over de andere verdeeld.",
            "Slaapduur: 10 vanaf je doel, ${f1(1.0)} punt minder per ${Format.decimal(SleepPhaseAnalysis.DURATION_MINUTES_PER_POINT, 0)} minuten eronder. " +
                "Algemeen advies voor volwassenen is ${adultRangeHours()}.",
            "Diepe slaap en REM: 10 vanaf de ondergrens van de gebruikelijke range (${Format.decimal(SleepPhaseAnalysis.DEEP_TYPICAL_LOW, 0)} % en ${Format.decimal(SleepPhaseAnalysis.REM_TYPICAL_LOW, 0)} %), " +
                "1 punt minder per procentpunt eronder; meer is geen aftrek. Lichte slaap: 10 tussen ${Format.decimal(SleepPhaseAnalysis.LIGHT_TYPICAL_LOW, 0)} en ${Format.decimal(SleepPhaseAnalysis.LIGHT_TYPICAL_HIGH, 0)} %, " +
                "${f1(SleepPhaseAnalysis.LIGHT_PERCENT_PER_POINT)} punt minder per procentpunt erbuiten.",
            "Wakker in bed: 10 tot ${Format.decimal(SleepPhaseAnalysis.AWAKE_TYPICAL_MAX, 0)} %, ${f1(SleepPhaseAnalysis.AWAKE_PERCENT_PER_POINT)} punt minder per procentpunt erboven.",
            "Regelmaat: 10 bij een gemiddelde schommeling van ±${Format.decimal(SleepPhaseAnalysis.REGULARITY_TYPICAL_MAX_SD_MINUTES, 0)} minuten of minder, " +
                "${f1(SleepPhaseAnalysis.REGULARITY_MINUTES_PER_POINT)} punt minder per minuut erboven.",
            "Je eigen norm: ligt een nacht meer dan ${f1(Baseline.DEVIATING_AT)} SD aan de ongunstige kant van je eigen 28-daagse mediaan, dan gaat er ${f1(SleepPhaseAnalysis.OWN_DEVIATING_PENALTY)} punt af; " +
                "meer dan ${f1(Baseline.STRONG_AT)} SD: ${f1(SleepPhaseAnalysis.OWN_STRONG_PENALTY)} punt. Dit geldt voor slaapduur, diepe slaap, REM, lichte slaap (omhoog) en wakker in bed (omhoog).",
            "De ranges en de weging zijn indicatief en niet klinisch gevalideerd. Slaapfasen zijn Garmin-schattingen.",
        )
        val (qualifier, tone) = when {
            report.score >= 8.5 -> "zeer goed" to Tone.GOOD
            report.score >= 7.0 -> "goed" to Tone.GOOD
            report.score >= 5.5 -> "redelijk" to Tone.UNCERTAIN
            else -> "matig" to Tone.BAD
        }
        return SleepAnalysisView(
            Format.decimal(report.score, 1), qualifier, tone, observations, rows, missingNote, generalNote, method,
        )
    }

    // ---------------------------------------------------------------- shared: day table and charts

    private fun cell(p: NormPoint?, fmt: (Double) -> String): DayCell {
        val v = p?.value ?: return DayCell(PerformanceText.NO_MEASUREMENT, "cell-none")
        val outside = deviationOf(p)?.let { Baseline.outside(it, p.side) }
        val css = when {
            outside == null -> "cell-none"
            outside < Baseline.DEVIATING_AT -> "cell-ok"
            outside < Baseline.STRONG_AT -> "cell-warn"
            else -> "cell-alert"
        }
        return DayCell(
            fmt(v), css,
            when (css) {
                "cell-warn" -> "afwijkend"
                "cell-alert" -> "sterk afwijkend"
                else -> null
            },
        )
    }

    /**
     * The deviation of one chart/table point in norm units: half range widths outside Garmin's HRV range when that range
     * exists, otherwise robust SD against the own median. The one formula for the table colour and the chart dots.
     */
    private fun deviationOf(p: NormPoint): Double? {
        val v = p.value ?: return null
        val low = p.bandLow
        val high = p.bandHigh
        return when {
            low != null && high != null && high > low -> (v - (low + high) / 2) / ((high - low) / 2)
            p.median != null && p.sd != null && p.sd!! > 0 -> (v - p.median!!) / p.sd!!
            else -> null
        }
    }

    private fun dayTable(daily: DailySeries, lastDays: Int?): Pair<List<String>, List<DayRow>> {
        val headers = listOf("Dag", "HRV", "Rusthartslag", "Slaap", "Body Battery bij ontwaken", "Stress")
        val dates = daily.hrv.map { it.date }.let { if (lastDays != null) it.takeLast(lastDays) else it }
        fun at(list: List<NormPoint>, d: LocalDate) = list.firstOrNull { it.date == d }
        val rows = dates.reversed().map { d ->
            DayRow(shortDay(d), listOf(
                cell(at(daily.hrv, d)) { "${num(it)} ms" },
                cell(at(daily.restingHr, d)) { "${num(it)} bpm" },
                cell(at(daily.sleepMinutes, d), ::hm),
                cell(at(daily.bodyBatteryWake, d)) { num(it) },
                cell(at(daily.stressAvg, d)) { num(it) },
            ))
        }
        return headers to rows
    }

    private fun DailySeries.last(n: Int) = DailySeries(hrv.takeLast(n), restingHr.takeLast(n), sleepMinutes.takeLast(n), bodyBatteryWake.takeLast(n), stressAvg.takeLast(n))

    private fun round1(v: Double?) = v?.let { Math.round(it * 10) / 10.0 }

    private fun chartSeries(points: List<NormPoint>, scale: Double = 1.0): Map<String, Any?> {
        // The green band is the norm itself: Garmin's range for HRV, otherwise median ± DEVIATING_AT robust SD, so a dot
        // inside the band and a dot that counts as within the norm are the same thing.
        fun bandLow(p: NormPoint): Double? = p.bandLow ?: p.median?.let { m -> p.sd?.let { m - it * Baseline.DEVIATING_AT } }
        fun bandHigh(p: NormPoint): Double? = p.bandHigh ?: p.median?.let { m -> p.sd?.let { m + it * Baseline.DEVIATING_AT } }
        // One-sided (resting heart rate): everything below the upper norm is within norm, so the green band runs down to
        // just under the lowest point. Sleep and Body Battery are one-sided the other way and run up.
        val side = points.firstOrNull()?.side ?: NormSide.BOTH_SIDES
        val floor = if (side == NormSide.HIGHER_ONLY) (points.mapNotNull { it.value } + points.mapNotNull { bandLow(it) }).minOrNull()?.minus(1.0) else null
        val ceiling = if (side == NormSide.LOWER_ONLY) (points.mapNotNull { it.value } + points.mapNotNull { bandHigh(it) }).maxOrNull()?.plus(1.0) else null
        return mapOf(
            "values" to points.map { round1(it.value?.div(scale)) },
            "low" to points.map { round1(bandLow(it)?.div(scale)) },
            "high" to points.map { round1(bandHigh(it)?.div(scale)) },
            "fillLow" to points.map { p ->
                val lo = bandLow(p)
                if (lo == null) null else round1((floor ?: lo).div(scale))
            },
            "fillHigh" to points.map { p ->
                val hi = bandHigh(p)
                if (hi == null) null else round1((ceiling ?: hi).div(scale))
            },
            "median" to points.map { round1(it.median?.div(scale)) },
            // The deviation in norm units, so the dot colour can never disagree with the table colour.
            "deviation" to points.map { deviationOf(it) },
            "side" to side.name,
        )
    }

    private fun charts(daily: DailySeries, sleepTargetMinutes: Int, highlightLast: Boolean): Map<String, Any?> = mapOf(
        "labels" to daily.hrv.map { PerfDates.dayShort(it.date) },
        "dates" to daily.hrv.map { it.date.toString() },
        "titles" to daily.hrv.map { shortDay(it.date) + " " + it.date.year },
        "highlight" to highlightLast,
        "deviatingAt" to Baseline.DEVIATING_AT,
        "strongAt" to Baseline.STRONG_AT,
        "hrv" to chartSeries(daily.hrv),
        "rhr" to chartSeries(daily.restingHr),
        "sleep" to chartSeries(daily.sleepMinutes, 60.0),
        "bb" to chartSeries(daily.bodyBatteryWake),
        "stress" to chartSeries(daily.stressAvg),
        "sleepTarget" to sleepTargetMinutes / 60.0,
    )

    // ---------------------------------------------------------------- week and month

    fun period(r: PeriodReport, sleepTargetMinutes: Int): RecoveryView {
        fun fmt(k: PeriodMetricKind): (Double) -> String = when (k) {
            PeriodMetricKind.HRV -> { v -> "${num(v)} ms" }
            PeriodMetricKind.RESTING_HR -> { v -> "${num(v)} bpm" }
            PeriodMetricKind.SLEEP_DURATION -> ::hm
            PeriodMetricKind.BODY_BATTERY_WAKE, PeriodMetricKind.STRESS_AVG -> { v -> num(v) }
        }
        fun label(k: PeriodMetricKind) = when (k) {
            PeriodMetricKind.HRV -> "HRV"
            PeriodMetricKind.RESTING_HR -> "Rusthartslag"
            PeriodMetricKind.SLEEP_DURATION -> "Slaap per nacht"
            PeriodMetricKind.BODY_BATTERY_WAKE -> "Body Battery bij ontwaken"
            PeriodMetricKind.STRESS_AVG -> "Stress"
        }
        fun tip(k: PeriodMetricKind) = when (k) {
            PeriodMetricKind.HRV -> "hrv"
            PeriodMetricKind.BODY_BATTERY_WAKE -> "body-battery"
            PeriodMetricKind.STRESS_AVG -> "stress"
            else -> null
        }
        val tiles = r.metrics.map { m ->
            val f = fmt(m.kind)
            if (m.status != BaselineStatus.OK) {
                PeriodTile(label(m.kind), tip(m.kind), "geen meting", "te weinig dagen met data (${m.n} van ${m.needed})", "", "", false)
            } else {
                val diff = m.difference
                val change = when {
                    diff == null -> "vorige periode: te weinig data"
                    m.kind == PeriodMetricKind.SLEEP_DURATION -> "${if (diff < 0) "-" else "+"}${hm(abs(diff))} tegenover de vorige ${r.windowDays} dagen (${f(m.previousMedian!!)})"
                    else -> "${signed(diff)} tegenover de vorige ${r.windowDays} dagen (${f(m.previousMedian!!)})"
                }
                val arrow = when {
                    diff == null || abs(diff) < 0.5 -> "→"
                    diff > 0 -> "↑"
                    else -> "↓"
                }
                PeriodTile(label(m.kind), tip(m.kind), f(m.median!!), "van ${f(m.min!!)} tot ${f(m.max!!)} · ${m.n} dagen", change, arrow, true)
            }
        }.toMutableList()
        val d = r.sleepDebt
        tiles += if (d.status == BaselineStatus.OK) PeriodTile(
            "Slaaptekort (doel ${hm(sleepTargetMinutes.toDouble())})", "slaaptekort", hm(d.shortfallSeconds!! / 60.0),
            "${d.nightsBelowTarget} van ${d.nightsWithData} nachten korter dan je doel",
            "netto saldo ${if (d.netBalanceSeconds!! < 0) "-" else "+"}${hm(abs(d.netBalanceSeconds!!) / 60.0)}", "", true,
        ) else PeriodTile("Slaaptekort", "slaaptekort", "geen meting", "te weinig nachten met data (${d.nightsWithData} van ${d.needed})", "", "", false)

        val (headers, rows) = dayTable(r.daily, null)
        val title = "Laatste ${r.windowDays} dagen: ${PerfDates.range(r.from, r.to)}"
        val sub = "Mediaan per dag, vergeleken met de ${r.windowDays} dagen daarvoor (${PerfDates.range(r.previousFrom, r.previousTo)})."
        return RecoveryView(emptyList(), headers, rows, charts(r.daily, sleepTargetMinutes, highlightLast = false), tiles, title, sub)
    }
}
