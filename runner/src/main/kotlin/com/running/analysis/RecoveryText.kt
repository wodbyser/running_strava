package com.running.analysis

import com.running.garmin.recovery.Baseline
import com.running.garmin.recovery.BaselineResult
import com.running.garmin.recovery.BaselineStatus
import com.running.garmin.recovery.BodyBatteryResult
import com.running.garmin.recovery.DeviationBand
import com.running.garmin.recovery.MetricAnalysis
import com.running.garmin.recovery.NormSide
import com.running.garmin.recovery.PeriodMetricKind
import com.running.garmin.recovery.PeriodReport
import com.running.garmin.recovery.Readiness
import com.running.garmin.recovery.ReadinessBaseRate
import com.running.garmin.recovery.ReadinessBasis
import com.running.garmin.recovery.ReadinessComponent
import com.running.garmin.recovery.ReadinessDeviation
import com.running.garmin.recovery.ReadinessKind
import com.running.garmin.recovery.ReadinessSummary
import com.running.garmin.recovery.RecoveryPattern
import com.running.garmin.recovery.SleepAnalysis
import com.running.garmin.recovery.SleepPhaseAnalysis
import com.running.garmin.recovery.SleepPhaseItem
import com.running.garmin.recovery.SleepPhaseKind
import com.running.strava.analysis.Format
import com.running.garmin.recovery.RecoveryReport
import com.running.garmin.recovery.RecoveryWindows
import com.running.garmin.recovery.RestingHrSource
import com.running.garmin.recovery.SustainedDirection
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** Fact labels (docs/archive/GARMIN_API.md section 4.3). */
enum class RecoveryTag(val text: String, val css: String) {
    MEASURED("[gemeten]", "badge-ok"),
    COMPUTED("[berekend]", "badge-calc"),
    ESTIMATE("[app-schatting]", "badge-est"),
    NA("[onbeschikbaar]", "badge-calc"),
}

data class RecoveryRow(val label: String, val value: String, val reference: String, val deviation: String, val tag: RecoveryTag)

data class RecoverySection(val id: String, val title: String, val notes: List<String>, val rows: List<RecoveryRow>)

enum class HeroLevel(val label: String, val css: String) {
    WITHIN("Binnen je normen", "hero-ok"),
    SLIGHT("Licht afwijkend", "hero-warn"),
    CLEAR("Duidelijk afwijkend", "hero-alert"),
    INSUFFICIENT("Onvoldoende data", "hero-na"),
}

/** One spectrum bar. `position` is 0 to 100 on a scale of -3 to +3 robust SD, null without data. `side` marks a one-sided spectrum: resting heart rate keeps everything left of the norm green, sleep duration and Body Battery everything right of it. */
data class HeroComponent(
    val label: String,
    val value: String,
    val norm: String,
    val deviation: String,
    val css: String,
    val position: Double?,
    val aria: String,
    val axisMiddle: String = "eigen norm",
    val side: NormSide = NormSide.BOTH_SIDES,
)

data class Hero(
    val level: HeroLevel,
    val headline: String,
    val sub: String,
    val footnote: String,
    val conclusion: List<String>,
    val facts: List<Pair<String, String>>,
    val components: List<HeroComponent>,
    val method: List<String>,
)

data class RecoveryPage(
    val hero: Hero,
    val date: LocalDate,
    val isToday: Boolean,
    val algorithmVersion: String,
    val summary: String,
    val sections: List<RecoverySection>,
    val recentNights: List<String>,
    val safety: String,
)

/**
 * Dutch wording for the recovery page and the AI block. Deviations are reported in both directions; the text never says
 * higher or lower is better, and never says someone is ready or safe to train. One exception: resting heart rate is
 * one-sided, only a value above the own norm counts as deviating (owner decision 2026-11-16).
 */
object RecoveryText {
    const val SAFETY =
        "Geen medische beoordeling. Pijn of klachten wegen zwaarder dan elke score. " +
            "Normale waarden zijn geen bewijs dat een blessure of ziekte hersteld is."
    const val ESTIMATE_LEGEND =
        "Slaapfasen, Body Battery, stress en HRV zijn Garmin-schattingen, geen klinische metingen. " +
            "Eenheid en berekening van de HRV-waarde zijn niet bevestigd."

    private fun f(v: Double, digits: Int = 1) = Format.decimal(v, digits)
    private fun signed(v: Double) = Format.decimal(v, 1, signed = true)
    private fun hm(minutes: Double): String { val m = minutes.roundToInt(); return "${m / 60}:${(m % 60).toString().padStart(2, '0')} u" }
    private fun hmSeconds(s: Long): String = hm(s / 60.0)

    fun bandText(b: DeviationBand) = when (b) {
        DeviationBand.WITHIN -> "binnen eigen norm"
        DeviationBand.DEVIATING -> "afwijkend"
        DeviationBand.STRONG -> "sterk afwijkend"
    }

    fun directionText(deviation: Double) = if (deviation > 0) "hoger dan jouw eigen norm" else "lager dan jouw eigen norm"

    // ---------------------------------------------------------------- HRV: Garmin's own norm

    /** "Garmin-bereik 70 tot 79 ms (Garmin past dit zelf aan)": the norm that counts for HRV. */
    private fun garminRangeText(c: ReadinessComponent) =
        "Garmin-bereik ${f(c.garminLow ?: 0.0, 0)} tot ${f(c.garminUpper ?: 0.0, 0)} ms (Garmin past dit zelf aan)"

    /** "73 ms ligt binnen Garmins bereik", "68 ms ligt onder Garmins bereik (2 ms eronder)". */
    private fun garminVerdict(c: ReadinessComponent): String {
        val v = c.value ?: return "-"
        val low = c.garminLow ?: return "-"
        val upper = c.garminUpper ?: return "-"
        return when {
            v < low -> "${f(v, 0)} ms ligt onder Garmins bereik (${f(low - v, 0)} ms eronder)"
            v > upper -> "${f(v, 0)} ms ligt boven Garmins bereik (${f(v - upper, 0)} ms erboven)"
            else -> "${f(v, 0)} ms ligt binnen Garmins bereik"
        }
    }

    /** Compact: "binnen Garmins bereik 70 tot 79 ms" or "2 ms onder Garmins bereik van 70 tot 79 ms". */
    private fun garminShortVerdict(c: ReadinessComponent): String {
        val v = c.value ?: return "-"
        val low = c.garminLow ?: return "-"
        val upper = c.garminUpper ?: return "-"
        val range = "${f(low, 0)} tot ${f(upper, 0)} ms"
        return when {
            v < low -> "${f(low - v, 0)} ms onder Garmins bereik van $range"
            v > upper -> "${f(v - upper, 0)} ms boven Garmins bereik van $range"
            else -> "binnen Garmins bereik van $range"
        }
    }

    /** The own median of HRV is no longer a verdict: it stays on the page as a reference next to Garmin's range. */
    private fun ownReferenceText(c: ReadinessComponent): String? =
        c.median?.let { "eigen mediaan ${f(it, 0)} ms" + if (c.n > 0) " (${c.n} dagen), ter vergelijking" else ", ter vergelijking" }

    fun deviationText(b: BaselineResult): String {
        val d = b.deviation ?: return "geen afwijking berekend"
        val band = b.band!!
        return if (band == DeviationBand.WITHIN) "${bandText(band)} (${signed(d)} SD)" else "${bandText(band)}: ${directionText(d)} (${signed(d)} SD)"
    }

    fun referenceText(b: BaselineResult, unit: String): String = when (b.status) {
        BaselineStatus.OK -> "mediaan ${f(b.median!!)} $unit, n=${b.n} van ${b.windowDays} dagen"
        BaselineStatus.INSUFFICIENT -> "onvoldoende data (n=${b.n} van ${b.windowDays} dagen, minimaal ${b.needed})"
    }

    fun trendText(m: MetricAnalysis, unit: String, w: RecoveryWindows = RecoveryWindows.DEFAULT): String {
        val t = m.trend
        val sustained = when (t.sustained) {
            SustainedDirection.HIGHER -> "aanhoudend hoger dan jouw eigen norm (${t.sustainedDaysHigher} van ${t.sustainedDaysEvaluated} dagen)"
            SustainedDirection.LOWER -> "aanhoudend lager dan jouw eigen norm (${t.sustainedDaysLower} van ${t.sustainedDaysEvaluated} dagen)"
            SustainedDirection.NONE -> "geen aanhoudende afwijking"
            SustainedDirection.INSUFFICIENT -> "onvoldoende data voor aanhoudende afwijking (${t.sustainedDaysEvaluated} van ${w.trendRecentDays} dagen, minimaal ${com.running.garmin.recovery.Baseline.minimumCount(w.trendRecentDays)})"
        }
        val level = if (t.status == BaselineStatus.OK) {
            "${w.trendRecentDays}-daagse mediaan ${f(t.recentMedian!!)} $unit tegenover ${w.trendBaselineDays}-daagse norm ${f(t.baselineMedian!!)} $unit (${signed(t.deviation!!)} SD); "
        } else "onvoldoende data voor ${w.trendRecentDays} tegenover ${w.trendBaselineDays} dagen (n=${t.recentN} en n=${t.baselineN}); "
        return level + sustained
    }

    private fun na(label: String, reason: String) = RecoveryRow(label, "onbeschikbaar", reason, "-", RecoveryTag.NA)

    /** Value, reference and deviation rows of one metric: measured value, own norm, and trend. */
    private fun metricRows(label: String, unit: String, m: MetricAnalysis, valueText: String, tag: RecoveryTag, noValueReason: String, w: RecoveryWindows = RecoveryWindows.DEFAULT): List<RecoveryRow> {
        if (m.value == null) return listOf(na(label, noValueReason))
        val p = m.primary
        val suffix = if (m.incomplete) " (onvolledig, dag nog bezig)" else ""
        return listOf(
            RecoveryRow(label + suffix, valueText, referenceText(p, unit), if (p.status == BaselineStatus.OK) deviationText(p) else "-", tag),
            RecoveryRow("$label: trend", "-", trendText(m, unit, w), "-", RecoveryTag.ESTIMATE),
        )
    }

    private fun windowRows(label: String, unit: String, m: MetricAnalysis) =
        m.windows.filter { it.windowDays != m.primary.windowDays }.map {
            RecoveryRow("$label: norm ${it.windowDays} d", "-", referenceText(it, unit), "-", RecoveryTag.COMPUTED)
        }

    fun component(kind: ReadinessKind) = when (kind) {
        ReadinessKind.HRV -> "HRV"
        ReadinessKind.RESTING_HR -> "rusthartslag"
        ReadinessKind.SLEEP -> "slaapduur"
        ReadinessKind.BODY_BATTERY -> "Body Battery bij ontwaken"
    }

    fun summaryText(r: RecoveryReport): String = summaryText(r.readiness)

    private fun deviationSentence(d: ReadinessDeviation, rd: Readiness): String {
        if (d.basis == ReadinessBasis.SLEEP_TARGET) {
            val t = rd.sleepTarget!!
            return "slaap onder je doel van ${hm(t.targetMinutes.toDouble())} (gemiddeld ${f(t.averageShortfallMinutes, 0)} min tekort per nacht over ${t.nights} nachten, ${bandText(d.band)})"
        }
        if (d.basis == ReadinessBasis.GARMIN_RANGE) {
            val c = rd.components.first { it.kind == d.kind }
            // "HRV 68 ms, 2 ms onder Garmins bereik van 70 tot 79 ms (afwijkend)"
            return "${component(d.kind)} ${f(c.value ?: 0.0, 0)} ms, ${garminShortVerdict(c)} (${bandText(d.band)})"
        }
        return "${component(d.kind)} ${directionText(d.deviation)} (${signed(d.deviation)} SD, ${bandText(d.band)})"
    }

    fun summaryText(rd: Readiness): String {
        val s = rd.summary
        if (!s.available) return "Onvoldoende data voor een samenvatting (${s.componentsWithData} van 4 componenten hebben data, minimaal 3). De componenten staan hieronder apart."
        val base = "${s.within} van ${s.componentsWithData} componenten binnen de norm"
        if (s.deviating.isEmpty()) return base
        return "$base, ${s.deviating.size} afwijkend: " + s.deviating.joinToString(", ") { deviationSentence(it, rd) }
    }

    fun page(r: RecoveryReport, sleepTargetMinutes: Int): RecoveryPage {
        val w = r.windows
        val nd = w.normDays
        val sections = mutableListOf<RecoverySection>()

        sections += RecoverySection("readiness", "Herstel: componenten", listOf("Geen score en geen weging tussen componenten: er bestaan geen gevalideerde gewichten. Recente belasting is nog geen component.", "HRV wordt tegenover Garmins eigen balansbereik gelegd, de andere componenten tegenover je eigen mediaan."),
            r.readiness.components.map { c ->
                when {
                    c.basis == ReadinessBasis.GARMIN_RANGE -> RecoveryRow(component(c.kind), f(c.value!!), garminRangeText(c), garminVerdict(c), RecoveryTag.ESTIMATE)
                    c.value == null -> na(component(c.kind), "geen waarde voor deze dag (eigen norm: n=${c.n} van $nd dagen)")
                    !c.hasData -> na(component(c.kind), "onvoldoende data voor een eigen norm (n=${c.n} van $nd dagen)")
                    else -> RecoveryRow(component(c.kind), f(c.value!!), "mediaan ${f(c.median!!)}, n=${c.n} van $nd dagen", "${bandText(c.band!!)}" + if (c.band != DeviationBand.WITHIN) ": ${directionText(c.deviation!!)}" else "", RecoveryTag.ESTIMATE)
                }
            })

        val h = r.hrv
        val hrvComponent = r.readiness.components.first { it.kind == ReadinessKind.HRV }
        val hrvRows = mutableListOf<RecoveryRow>()
        hrvRows += when {
            h.lastNightAvg == null -> na("HRV nachtgemiddelde", "geen HRV voor deze nacht")
            hrvComponent.basis == ReadinessBasis.GARMIN_RANGE ->
                RecoveryRow("HRV nachtgemiddelde", "${h.lastNightAvg} ms", garminRangeText(hrvComponent), garminVerdict(hrvComponent), RecoveryTag.MEASURED)
            else -> metricRows("HRV nachtgemiddelde", "ms", h.metric, h.lastNightAvg?.let { "$it ms" } ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.MEASURED, "geen HRV voor deze nacht", w = w).first()
        }
        hrvRows += listOfNotNull(
            hrvComponent.median?.let { RecoveryRow("HRV: eigen mediaan", "-", referenceText(h.metric.primary, "ms"), "ter vergelijking, weegt niet mee in de conclusie", RecoveryTag.COMPUTED) },
            RecoveryRow("HRV: trend", "-", trendText(h.metric, "ms", w), "-", RecoveryTag.ESTIMATE),
        )
        hrvRows += windowRows("HRV", "ms", h.metric)
        hrvRows += listOfNotNull(
            h.weeklyAvg?.let { RecoveryRow("Garmin weekgemiddelde", "$it ms", "-", "-", RecoveryTag.MEASURED) },
            if (h.garminBalancedLow != null && h.garminBalancedUpper != null)
                RecoveryRow("Garmin-bereik (balanced)", "${h.garminBalancedLow} tot ${h.garminBalancedUpper} ms", "-", h.garminStatus ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.MEASURED) else null,
        )
        sections += RecoverySection("hrv", "HRV (Garmin, nachtgemiddelde)", listOf(ESTIMATE_LEGEND, "De conclusie legt HRV naast Garmins balansbereik van die nacht. Dat bereik past Garmin zelf aan en is een langdurige eigen norm, dus de app heeft er geen 28 dagen eigen geschiedenis voor nodig. Je eigen mediaan staat ernaast als referentie en telt niet mee."), hrvRows)

        val rr = r.restingHr
        val rhrRows = when (rr.source) {
            RestingHrSource.GARMIN -> metricRows("Rusthartslag", "bpm", rr.metric!!, "${rr.value} bpm", RecoveryTag.MEASURED, "", w = w) +
                windowRows("Rusthartslag", "bpm", rr.metric!!) + RecoveryRow("Bron", "Garmin", "-", "-", RecoveryTag.MEASURED)
            RestingHrSource.MANUAL -> listOf(
                RecoveryRow("Rusthartslag", "${rr.value} bpm", "geen basislijn (alleen handmatige waarde)", "-", RecoveryTag.MEASURED),
                RecoveryRow("Bron", "handmatig ingevoerd", "-", "-", RecoveryTag.MEASURED),
            )
            RestingHrSource.NONE -> listOf(na("Rusthartslag", "geen Garmin-waarde en geen handmatige waarde"))
        }
        sections += RecoverySection("rhr", "Rusthartslag", listOf("Meetmethode van Garmin (slaapgebaseerd of niet) is niet bevestigd. Alleen een waarde boven je eigen norm telt als afwijkend; een lagere rusthartslag is geen signaal."), rhrRows)

        val s = r.sleep
        val n = s.night
        val sleepRows = mutableListOf<RecoveryRow>()
        sleepRows += metricRows("Slaapduur", "min", s.duration, n?.durationSeconds?.let { hmSeconds(it.toLong()) } ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.MEASURED, "geen slaapduur voor deze nacht", w = w)
        sleepRows += if (n?.awakeSharePercent != null) metricRows("Wakker-aandeel", "%", s.awakeShare, "${f(n.awakeSharePercent!!)} %", RecoveryTag.COMPUTED, "", w = w)
            else listOf(na("Wakker-aandeel", "ontbrekende waarden; aantal keer wakker wordt niet opgeslagen"))
        if (n == null || n.stagesHidden) {
            sleepRows += na("Slaapfasen", if (n == null) "geen nacht" else "meer dan 10 % van de nacht niet meetbaar (${f(n.unmeasurableSharePercent ?: 0.0)} %)")
        } else if (n.deepSharePercent != null) {
            sleepRows += metricRows("Diepe slaap (Garmin-schatting)", "%", s.deepShare, "${f(n.deepSharePercent!!)} %", RecoveryTag.COMPUTED, "", w = w)
            sleepRows += RecoveryRow("Diepe slaap: indicatieve referentie", "${s.deepReferenceLowPercent} tot ${s.deepReferenceHighPercent} %", "los van slaaptekort", "-", RecoveryTag.ESTIMATE)
            n.lightSharePercent?.let { sleepRows += RecoveryRow("Lichte slaap (Garmin-schatting)", "${f(it)} %", "-", "-", RecoveryTag.COMPUTED) }
            n.remSharePercent?.let { sleepRows += RecoveryRow("REM (Garmin-schatting)", "${f(it)} %", "-", "-", RecoveryTag.COMPUTED) }
        }
        sleepRows += n?.overallScore?.let { RecoveryRow("Garmin slaapscore", "$it" + (n.overallQualifier?.let { q -> " ($q)" } ?: ""), "naast, niet in de plaats van, de analyse hierboven", "-", RecoveryTag.MEASURED) }
            ?: na("Garmin slaapscore", "geen score")
        val reg = s.regularity
        sleepRows += if (reg.status == BaselineStatus.OK)
            RecoveryRow("Regelmaat (laatste ${w.regularityNights} nachten)", "inslapen SD ${f(reg.startSdMinutes!!, 0)} min, ontwaken SD ${f(reg.endSdMinutes!!, 0)} min", "n=${reg.nights} nachten, tijden in Europe/Brussels", "-", RecoveryTag.COMPUTED)
        else na("Regelmaat", "onvoldoende data (n=${reg.nights} nachten, minimaal ${reg.needed})")
        sections += RecoverySection("sleep", "Slaapkwaliteit", listOf("De aparte analyse van de slaapfasen geeft een indicatieve beoordeling; slaapfasen zijn Garmin-schattingen."), sleepRows)

        val d = r.sleepDebt
        val debtRows = if (d.status == BaselineStatus.OK) listOfNotNull(
            RecoveryRow("Geschat slaaptekort (${w.debtNights} nachten)", hmSeconds(d.shortfallSeconds!!), "doel ${hm(sleepTargetMinutes.toDouble())} per nacht, ${d.nightsWithData} van ${w.debtNights} nachten met data", "${d.nightsBelowTarget?.let { Format.plural(it, "nacht", "nachten") } ?: "-"} onder het doel", RecoveryTag.COMPUTED),
            RecoveryRow("Netto saldo (tweede getal)", (if (d.netBalanceSeconds!! < 0) "-" else "+") + hmSeconds(abs(d.netBalanceSeconds!!)), "lange nachten vullen het tekort hierboven niet aan", "-", RecoveryTag.COMPUTED),
            d.garminSleepNeedBaseline?.let { RecoveryRow("Garmin slaapbehoefte", "$it", "eenheid niet bevestigd, niet gebruikt in de berekening", "-", RecoveryTag.MEASURED) },
        ) else listOf(na("Geschat slaaptekort", "onvoldoende data (n=${d.nightsWithData} van ${w.debtNights} nachten, minimaal ${d.nightsNeeded})"))
        sections += RecoverySection("debt", "Slaaptekort", listOf("Doel van de eigenaar. Diepe slaap veroorzaakt nooit slaaptekort. Dutjes tellen niet mee."), debtRows)

        sections += RecoverySection("bb", "Body Battery (Garmin-schatting)", listOf("Alleen een patroon, geen oorzaak."), bbRows(r.bodyBattery, w))

        val st = r.stress
        val stressRows = metricRows("Gemiddeld stressniveau", "punten", st.avgLevelMetric, st.avgLevel?.toString() ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.MEASURED, "geen stressdata", w = w) +
            when {
                st.highSharePercent != null -> metricRows("Aandeel gemiddeld/hoog stress", "%", st.highShareMetric, "${f(st.highSharePercent!!)} %", RecoveryTag.COMPUTED, "", w = w)
                st.tooShort -> listOf(na("Aandeel gemiddeld/hoog stress", "te weinig meetduur (${f(st.measuredHours ?: 0.0)} u, minimaal 8 u)"))
                else -> listOf(na("Aandeel gemiddeld/hoog stress", "geen stressdata"))
            }
        sections += RecoverySection("stress", "Stress (Garmin-schatting)", listOf("Er is geen stressreeks binnen de dag beschikbaar. Geen verband met trainingen getoond."), stressRows)

        val recent = r.recentNights.map {
            "${it.date}: HRV ${it.hrv?.let { v -> "$v ms" } ?: PerformanceText.NO_MEASUREMENT}, rusthartslag ${it.restingHr?.let { v -> "$v bpm" } ?: PerformanceText.NO_MEASUREMENT}, slaap ${it.sleepMinutes?.let { m -> hm(m.toDouble()) } ?: PerformanceText.NO_MEASUREMENT}"
        }
        return RecoveryPage(hero(r, sleepTargetMinutes), r.date, r.isToday, r.algorithmVersion, summaryText(r), sections, recent, SAFETY)
    }

    private fun bbRows(b: BodyBatteryResult, w: RecoveryWindows): List<RecoveryRow> {
        val rows = mutableListOf<RecoveryRow>()
        rows += metricRows("Niveau bij ontwaken", "punten", b.wakeLevelMetric, b.wakeLevel?.toString() ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.MEASURED, "geen meetpunt binnen 15 minuten van het ontwaken", w = w)
        rows += metricRows("Herstel tijdens de slaap", "punten", b.rechargeMetric, b.recharge?.let { signed(it.toDouble()) } ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.COMPUTED, "geen meetpunt rond inslapen en ontwaken (binnen 15 minuten)", w = w)
        b.maxValue?.let { rows += RecoveryRow("Dagmaximum", "$it", "-", "-", RecoveryTag.MEASURED) }
        b.minValue?.let { rows += RecoveryRow("Dagminimum", "$it", "-", "-", RecoveryTag.MEASURED) }
        rows += metricRows("Opgeladen", "punten", b.chargedMetric, b.charged?.toString() ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.MEASURED, "geen waarde", w = w)
        rows += metricRows("Verbruikt", "punten", b.drainedMetric, b.drained?.toString() ?: PerformanceText.NO_MEASUREMENT, RecoveryTag.MEASURED, "geen waarde", w = w)
        return rows
    }

    // ---------------------------------------------------------------- hero: conclusion at a glance

    fun heroLevel(r: RecoveryReport): HeroLevel = heroLevel(r.readiness.summary)

    /** The one conclusion: a single deviating value is an ordinary fluctuation, several together or one strong one is a pattern. */
    fun heroLevel(s: ReadinessSummary): HeroLevel = when (s.pattern) {
        RecoveryPattern.INSUFFICIENT -> HeroLevel.INSUFFICIENT
        RecoveryPattern.NONE -> HeroLevel.WITHIN
        RecoveryPattern.SINGLE -> HeroLevel.SLIGHT
        RecoveryPattern.MULTIPLE -> HeroLevel.CLEAR
    }

    private fun bandCss(b: DeviationBand?) = when (b) {
        DeviationBand.WITHIN -> "hero-ok"
        DeviationBand.DEVIATING -> "hero-warn"
        DeviationBand.STRONG -> "hero-alert"
        null -> "hero-na"
    }

    private fun metricOf(r: RecoveryReport, k: ReadinessKind): MetricAnalysis? = when (k) {
        ReadinessKind.HRV -> r.hrv.metric
        ReadinessKind.RESTING_HR -> r.restingHr.metric
        ReadinessKind.SLEEP -> r.sleep.duration
        ReadinessKind.BODY_BATTERY -> r.bodyBattery.wakeLevelMetric
    }

    private fun dayValue(r: RecoveryReport, k: ReadinessKind): String = when (k) {
        ReadinessKind.HRV -> r.hrv.lastNightAvg?.let { "$it ms" }
        ReadinessKind.RESTING_HR -> r.restingHr.value?.let { "$it bpm" }
        ReadinessKind.SLEEP -> r.sleep.night?.durationSeconds?.let { hmSeconds(it.toLong()) }
        ReadinessKind.BODY_BATTERY -> r.bodyBattery.wakeLevel?.toString()
    } ?: PerformanceText.NO_MEASUREMENT

    private fun dayNorm(k: ReadinessKind, median: Double): String = when (k) {
        ReadinessKind.HRV -> "${f(median, 0)} ms"
        ReadinessKind.RESTING_HR -> "${f(median, 0)} bpm"
        ReadinessKind.SLEEP -> hm(median)
        ReadinessKind.BODY_BATTERY -> f(median, 0)
    }

    private fun spectrumPosition(deviation: Double) = (deviation.coerceIn(-3.0, 3.0) + 3.0) / 6.0 * 100.0

    /** Shared by the day and the period view. */
    private fun buildHero(
        rd: Readiness,
        value: (ReadinessKind) -> String,
        facts: List<Pair<String, String>>,
        sustained: List<String>,
        debtLine: String?,
        scopeText: String,
        footnote: String,
        noValueWords: String,
        calibration: String? = null,
    ): Hero {
        val s = rd.summary
        val level = heroLevel(s)
        val comps = rd.components.map { c ->
            val label = component(c.kind).replaceFirstChar { it.uppercase() }
            if (!c.hasData) {
                val why = if (c.value == null) noValueWords else "onvoldoende data voor een eigen norm"
                HeroComponent(label, value(c.kind), "-", why, "hero-na", null, "$label: $why")
            } else if (c.basis == ReadinessBasis.GARMIN_RANGE) {
                // HRV: the green zone is Garmin's balanced range of that day, so the bar and the conclusion always agree.
                val verdict = garminVerdict(c)
                val ownText = ownReferenceText(c)
                HeroComponent(
                    label, value(c.kind), garminRangeText(c),
                    verdict + if (ownText != null) " · $ownText" else "",
                    bandCss(c.band), spectrumPosition(c.deviation!!),
                    "$label: ${value(c.kind)}, $verdict, groene zone is Garmins bereik ${f(c.garminLow ?: 0.0, 0)} tot ${f(c.garminUpper ?: 0.0, 0)} ms" +
                        (ownText?.let { ", $it" } ?: ""),
                    axisMiddle = "Garmin-bereik",
                )
            } else {
                val dev = c.deviation!!
                val words = if (c.band == DeviationBand.WITHIN) "binnen eigen norm" else "${bandText(c.band!!)}, ${directionText(dev)}"
                val norm = "norm ${dayNorm(c.kind, c.median!!)}"
                HeroComponent(
                    label, value(c.kind), norm, "$words (${signed(dev)} SD)", bandCss(c.band), spectrumPosition(dev),
                    "$label: ${value(c.kind)}, eigen $norm, $words", side = c.kind.side,
                )
            }
        }.toMutableList()

        rd.sleepTarget?.let { t ->
            val words = if (t.band == DeviationBand.WITHIN) "binnen je doel" else "${bandText(t.band)}: onder je doel"
            val avg = "${f(t.averageShortfallMinutes, 0)} min tekort per nacht"
            comps += HeroComponent("Slaaptekort (doel ${hm(t.targetMinutes.toDouble())})", avg, "gemiddelde over ${t.nights} nachten", "$words (${signed(t.deviation)} SD)", bandCss(t.band),
                (t.deviation.coerceIn(-3.0, 3.0) + 3.0) / 6.0 * 100.0, "Slaaptekort: $avg over ${t.nights} nachten, $words")
        }

        val conclusion = mutableListOf<String>()
        if (!s.available) {
            conclusion += "Er is te weinig data voor een conclusie: ${s.componentsWithData} van 4 componenten hebben een waarde en een norm of doel (minimaal 3 nodig). Bekijk hieronder per component wat ontbreekt."
        } else {
            val deviatingKinds = s.deviating.map { it.kind }.toSet()
            val within = rd.components.filter { c -> (c.hasData || (c.kind == ReadinessKind.SLEEP && rd.sleepTarget != null)) && c.kind !in deviatingKinds }.map { component(it.kind) }
            if (within.isNotEmpty()) conclusion += "Binnen je normen${if (rd.sleepTarget != null && ReadinessKind.SLEEP !in deviatingKinds) " (slaap ook binnen je doel)" else ""}: ${within.joinToString(", ")}."
            if (s.deviating.isNotEmpty()) conclusion += "Afwijkend: " + s.deviating.joinToString("; ") { deviationSentence(it, rd) } + "."
        }
        if (sustained.isNotEmpty()) conclusion += "Over de laatste dagen: ${sustained.joinToString("; ")}."
        debtLine?.let { conclusion += it }
        conclusion += "Dit is een patroon in je eigen cijfers, geen diagnose. Hoe je je voelt weegt zwaarder dan deze cijfers. Voor rusthartslag telt alleen een waarde boven je eigen norm; een lagere is geen afwijking."

        val method = listOf(
            scopeText,
            HRV_METHOD,
            "Slaap wordt tweemaal beoordeeld: tegenover je eigen norm en tegenover je doel. Slaaptekort = gemiddeld aantal minuten per nacht onder je doel (lange nachten compenseren niet): onder ${f(Baseline.DEVIATING_AT * SLEEP_BAND, 0)} min is binnen doel, ${f(Baseline.DEVIATING_AT * SLEEP_BAND, 0)} tot ${f(Baseline.STRONG_AT * SLEEP_BAND, 0)} min afwijkend, vanaf ${f(Baseline.STRONG_AT * SLEEP_BAND, 0)} min sterk afwijkend. De grootste afwijking van beide telt voor de conclusie.",
            "Conclusie: alles binnen norm en doel = \"Binnen je normen\". Eén component afwijkend = \"Licht afwijkend\": dat is een gewone schommeling. Twee of meer afwijkend, of één sterk afwijkend = \"Duidelijk afwijkend\": dan bewegen meerdere waarden of één waarde ver dezelfde richting uit. Minder dan 3 componenten met data = \"Onvoldoende data\".",
            "Geen getal en geen weging: er bestaan geen gevalideerde gewichten tussen HRV, rusthartslag, slaap en Body Battery. De drempels zijn app-schattingen zonder externe validatie.",
            "Recente trainingsbelasting is nog geen onderdeel. Garmin-waarden zoals HRV, slaapfasen en Body Battery zijn Garmin-schattingen.",
        ) + listOfNotNull(calibration)
        return Hero(level, level.label, summaryText(rd), footnote, conclusion, facts, comps, method)
    }

    private const val HRV_METHOD =
        "HRV wordt niet tegenover je eigen mediaan gelegd maar tegenover Garmins eigen balansbereik van die dag (Garmin past " +
            "dat bereik zelf aan). Binnen dat bereik is binnen je norm; vanaf een kwart van de bereikbreedte erbuiten afwijkend " +
            "en vanaf drie kwart sterk afwijkend. Dat is dezelfde 1,5 en 2,5 stap als bij de andere waarden, met een halve " +
            "bereikbreedte als één eenheid. Je eigen mediaan staat ernaast als referentie en weegt niet mee: bij een heel " +
            "stabiele HRV wordt een verschil van een paar ms anders al snel één SD."

    private val SLEEP_BAND = SleepAnalysis.TARGET_BAND_MINUTES.toInt()

    /** The band explanation shared by the day and the period hero, so the numbers never drift apart. */
    private val SD_SCOPE =
        "De afwijking wordt uitgedrukt in robuuste standaarddeviatie (SD): onder ${f(Baseline.DEVIATING_AT)} SD is binnen je norm, " +
            "${f(Baseline.DEVIATING_AT)} tot ${f(Baseline.STRONG_AT)} SD afwijkend, vanaf ${f(Baseline.STRONG_AT)} SD sterk afwijkend. " +
            "Voor rusthartslag telt alleen een waarde boven je norm, voor slaapduur en Body Battery alleen een waarde eronder."

    /** "Op je eigen geschiedenis: van de laatste 214 ochtenden ... 18 % ... 4 %": the calibration of the bands, shown not hidden. */
    private fun calibrationLine(b: ReadinessBaseRate?): String? {
        if (b == null || !b.available) return null
        return "Op je eigen geschiedenis: van de laatste ${b.mornings} ochtenden met minstens 3 waarden had ${b.pct(b.oneOrMore)} % minstens één waarde buiten de norm en " +
            "${b.pct(b.twoOrMore)} % twee of meer. Zo zie je of een waarschuwing gewoon is of uitzonderlijk."
    }

    fun hero(r: RecoveryReport, sleepTargetMinutes: Int): Hero {
        val sustained = ReadinessKind.entries.mapNotNull { k ->
            val t = metricOf(r, k)?.trend ?: return@mapNotNull null
            when (t.sustained) {
                SustainedDirection.HIGHER -> "${component(k)} aanhoudend hoger dan je eigen norm (${t.sustainedDaysHigher} van ${t.sustainedDaysEvaluated} dagen)"
                SustainedDirection.LOWER -> "${component(k)} aanhoudend lager dan je eigen norm (${t.sustainedDaysLower} van ${t.sustainedDaysEvaluated} dagen)"
                else -> null
            }
        }
        val d = r.sleepDebt
        val debtLine = if (d.status == BaselineStatus.OK)
            "Geschat slaaptekort over ${r.windows.debtNights} nachten: ${hmSeconds(d.shortfallSeconds!!)} (doel ${hm(sleepTargetMinutes.toDouble())} per nacht, ${d.nightsBelowTarget?.let { Format.plural(it, "nacht", "nachten") } ?: "-"} eronder)." else null
        return buildHero(
            r.readiness, { dayValue(r, it) },
            listOf("Dag" to PerfDates.dayLong(r.date) + if (r.isToday) " (vandaag)" else "", "Componenten met data" to "${r.readiness.summary.componentsWithData} van 4", "Eigen norm" to "mediaan van ${r.windows.normDays} dagen (niet voor HRV)"),
            sustained, debtLine,
            "Rusthartslag, slaapduur en Body Battery vergelijken de waarde van deze dag met de mediaan van je ${r.windows.normDays} vorige dagen. $SD_SCOPE",
            "Algoritme ${r.algorithmVersion}." + if (r.isToday) " Vandaag: stress en Body Battery van vandaag zijn onvolledig en tellen niet mee in normen." else "",
            "geen waarde voor deze dag",
            calibrationLine(r.readinessBaseRate),
        )
    }

    // ---------------------------------------------------------------- week and month view

    data class PeriodPage(
        val hero: Hero,
        val title: String,
        val subtitle: String,
        val rows: List<RecoveryRow>,
        val dayHeaders: List<String>,
        val dayRows: List<List<String>>,
        val notes: List<String>,
    )

    private fun periodLabel(k: PeriodMetricKind) = when (k) {
        PeriodMetricKind.HRV -> "HRV nachtgemiddelde (ms)"
        PeriodMetricKind.RESTING_HR -> "Rusthartslag (bpm)"
        PeriodMetricKind.SLEEP_DURATION -> "Slaapduur"
        PeriodMetricKind.BODY_BATTERY_WAKE -> "Body Battery bij ontwaken"
        PeriodMetricKind.STRESS_AVG -> "Gemiddeld stressniveau"
    }

    fun periodPage(r: PeriodReport, sleepTargetMinutes: Int): PeriodPage {
        val sleep = { v: Double -> hm(v) }
        val rows = r.metrics.map { m ->
            val fmt: (Double) -> String = if (m.kind == PeriodMetricKind.SLEEP_DURATION) sleep else { v -> f(v) }
            val tag = RecoveryTag.COMPUTED
            val delta = m.difference
            if (m.status == BaselineStatus.INSUFFICIENT) {
                RecoveryRow(periodLabel(m.kind), "onbeschikbaar", "onvoldoende data (n=${m.n} van ${r.windowDays} dagen, minimaal ${m.needed})", "-", RecoveryTag.NA)
            } else {
                val diff = when {
                    delta == null -> "vorige periode: onvoldoende data (n=${m.previousN})"
                    m.kind == PeriodMetricKind.SLEEP_DURATION -> "vorige periode ${fmt(m.previousMedian!!)}, verschil ${if (delta < 0) "-" else "+"}${hm(abs(delta))}"
                    else -> "vorige periode ${fmt(m.previousMedian!!)}, verschil ${signed(delta)}"
                }
                RecoveryRow(periodLabel(m.kind), "mediaan ${fmt(m.median!!)}", "bereik ${fmt(m.min!!)} tot ${fmt(m.max!!)}, n=${m.n} van ${r.windowDays} dagen", diff, tag)
            }
        }.toMutableList()
        val d = r.sleepDebt
        rows += if (d.status == BaselineStatus.OK)
            RecoveryRow("Geschat slaaptekort", hmSeconds(d.shortfallSeconds!!), "doel ${hm(sleepTargetMinutes.toDouble())} per nacht, ${d.nightsWithData} nachten met data", "${d.nightsBelowTarget?.let { Format.plural(it, "nacht", "nachten") } ?: "-"} onder het doel; netto saldo ${if (d.netBalanceSeconds!! < 0) "-" else "+"}${hmSeconds(abs(d.netBalanceSeconds!!))}", RecoveryTag.COMPUTED)
        else na("Geschat slaaptekort", "onvoldoende data (n=${d.nightsWithData} van ${r.windowDays} nachten, minimaal ${d.needed})")
        val dash = { v: Int? -> v?.toString() ?: PerformanceText.NO_MEASUREMENT }
        val dayRows = r.days.map { listOf(it.date.toString(), dash(it.hrv), dash(it.restingHr), it.sleepMinutes?.let { m -> hm(m.toDouble()) } ?: PerformanceText.NO_MEASUREMENT, dash(it.bodyBatteryWake), dash(it.stressAvg)) }
        val unit = { k: ReadinessKind ->
            val pk = when (k) { ReadinessKind.HRV -> PeriodMetricKind.HRV; ReadinessKind.RESTING_HR -> PeriodMetricKind.RESTING_HR; ReadinessKind.SLEEP -> PeriodMetricKind.SLEEP_DURATION; ReadinessKind.BODY_BATTERY -> PeriodMetricKind.BODY_BATTERY_WAKE }
            val m = r.metrics.first { it.kind == pk }
            val med = m.median
            if (med == null) "-" else when (k) {
                ReadinessKind.HRV -> "${f(med, 0)} ms"
                ReadinessKind.RESTING_HR -> "${f(med, 0)} bpm"
                ReadinessKind.SLEEP -> hm(med)
                ReadinessKind.BODY_BATTERY -> f(med, 0)
            }
        }
        val periodDebtLine = if (d.status == BaselineStatus.OK)
            "Geschat slaaptekort in deze periode: ${hmSeconds(d.shortfallSeconds!!)} (doel ${hm(sleepTargetMinutes.toDouble())} per nacht, ${d.nightsWithData} nachten met data, ${d.nightsBelowTarget} eronder)." else null
        val hero = buildHero(
            r.readiness, unit,
            listOf("Periode" to PerfDates.range(r.from, r.to), "Componenten met data" to "${r.readiness.summary.componentsWithData} van 4", "Eigen norm" to "mediaan van de ${r.windows.normDays} dagen vóór de periode (niet voor HRV)"),
            emptyList(), periodDebtLine,
            "Rusthartslag, slaapduur en Body Battery vergelijken de mediaan van de dagen met data in deze periode met de mediaan van de ${r.windows.normDays} dagen vóór de periode. $SD_SCOPE",
            "Algoritme ${r.algorithmVersion}.",
            "te weinig dagen met data in deze periode",
        )
        return PeriodPage(
            hero,
            "Laatste ${r.windowDays} dagen: ${PerfDates.range(r.from, r.to)}",
            "Vergeleken met de ${r.windowDays} dagen daarvoor (${PerfDates.range(r.previousFrom, r.previousTo)}).",
            rows, listOf("Dag", "HRV (ms)", "Rusthartslag (bpm)", "Slaap", "Body Battery ontwaken", "Stress gem."), dayRows,
            listOf("Mediaan van de dagen met data. Het verschil met de vorige periode is een berekend verschil, geen oordeel: hoger of lager zegt op zich niets over herstel.",
                "Een rusthartslag telt enkel als Garmin-waarde. Stress van vandaag telt niet mee (dag is niet af)."),
        )
    }

    /** Shared Dutch labels for the sleep-phase analysis (the card and the AI prompt). */
    fun sleepPhaseLabel(kind: SleepPhaseKind) = when (kind) {
        SleepPhaseKind.DURATION -> "Slaapduur"
        SleepPhaseKind.DEEP -> "Diepe slaap"
        SleepPhaseKind.LIGHT -> "Lichte slaap"
        SleepPhaseKind.REM -> "REM"
        SleepPhaseKind.AWAKE -> "Wakker in bed"
        SleepPhaseKind.REGULARITY -> "Regelmaat"
    }

    private fun sleepItemText(item: SleepPhaseItem): String = when (item.kind) {
        SleepPhaseKind.DURATION -> item.value?.let { hm(it) } ?: PerformanceText.NO_MEASUREMENT
        SleepPhaseKind.DEEP, SleepPhaseKind.LIGHT, SleepPhaseKind.REM, SleepPhaseKind.AWAKE ->
            item.value?.let { "${f(it)} %" } ?: PerformanceText.NO_MEASUREMENT
        SleepPhaseKind.REGULARITY -> {
            val start = item.startSdMinutes
            val end = item.endSdMinutes
            if (start != null && end != null) "inslapen SD ${f(start, 0)} min, ontwaken SD ${f(end, 0)} min"
            else "te weinig nachten"
        }
    }

    private fun sleepItemOwnNorm(item: SleepPhaseItem): String {
        val median = item.ownMedian
        if (median != null) {
            val value = if (item.kind == SleepPhaseKind.DURATION) hm(median) else "${f(median)} %"
            return "eigen mediaan $value (n=${item.ownN})"
        }
        return if (item.kind == SleepPhaseKind.REGULARITY) "n=${item.ownN} nachten (minimaal ${item.ownNeeded})"
        else "eigen norm nog niet beschikbaar (${item.ownN} van ${item.ownNeeded} nachten)"
    }

    /** The local sleep-phase analysis as prompt lines, shared by the Herstel prompt and the sleep prompt. */
    fun sleepPhasePromptLines(r: RecoveryReport, sleepTargetMinutes: Int): List<String> {
        val analysis = SleepPhaseAnalysis.analyze(r.sleep, sleepTargetMinutes) ?: return listOf(
            "- Lokale slaapfasenanalyse: niet beschikbaar (geen slaapduur en/of bruikbare fasen voor deze nacht).",
        )
        val lines = mutableListOf<String>()
        lines += "- Lokale slaapfasenanalyse ${RecoveryTag.COMPUTED.text} (indicatief, niet klinisch gevalideerd; Garmin-fasen zijn schattingen): ${f(analysis.score)} / 10."
        analysis.items.forEach { item ->
            val points = item.points?.let { "${f(it)} / 10" } ?: "geen score"
            val own = sleepItemOwnNorm(item)
            val penalty = if (item.ownPenalty > 0) ", eigen-normcorrectie -${f(item.ownPenalty)} punt" else ""
            lines += "- Component ${sleepPhaseLabel(item.kind)}: ${sleepItemText(item)}; score $points; $own$penalty."
        }
        if (!analysis.phasesAvailable) {
            lines += "- Niet alle slaapfasen zijn beoordeeld: fasen zonder data tellen niet mee en hun gewicht gaat evenredig naar de onderdelen met data."
        }
        return lines
    }

    private fun sleepRangesText(): String =
        "Algemene indicatieve ranges voor volwassenen (geen medische norm): diep ${SleepPhaseAnalysis.DEEP_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.DEEP_TYPICAL_HIGH.toInt()} %, " +
            "licht ${SleepPhaseAnalysis.LIGHT_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.LIGHT_TYPICAL_HIGH.toInt()} %, " +
            "REM ${SleepPhaseAnalysis.REM_TYPICAL_LOW.toInt()}–${SleepPhaseAnalysis.REM_TYPICAL_HIGH.toInt()} %, " +
            "wakker in bed ${SleepPhaseAnalysis.AWAKE_TYPICAL_MAX.toInt()} % of minder, slaapduur " +
            "${f(SleepPhaseAnalysis.ADULT_SLEEP_MIN_MINUTES / 60, 0)}–${f(SleepPhaseAnalysis.ADULT_SLEEP_MAX_MINUTES / 60, 0)} u, " +
            "regelmaat gemiddeld ±${SleepPhaseAnalysis.REGULARITY_TYPICAL_MAX_SD_MINUTES.toInt()} min of minder."

    private fun sleepMethodText(): String =
        "Opbouw score ${RecoveryTag.COMPUTED.text}: gewichten slaapduur ${f(SleepPhaseAnalysis.WEIGHT_DURATION * 100, 0)} %, " +
            "diep ${f(SleepPhaseAnalysis.WEIGHT_DEEP * 100, 0)} %, REM ${f(SleepPhaseAnalysis.WEIGHT_REM * 100, 0)} %, " +
            "licht ${f(SleepPhaseAnalysis.WEIGHT_LIGHT * 100, 0)} %, wakker in bed ${f(SleepPhaseAnalysis.WEIGHT_AWAKE * 100, 0)} %, " +
            "regelmaat ${f(SleepPhaseAnalysis.WEIGHT_REGULARITY * 100, 0)} %. Eigen-normcorrectie: ≥${f(Baseline.DEVIATING_AT)} SD aan de ongunstige kant van je 28-daagse mediaan kost " +
            "${f(SleepPhaseAnalysis.OWN_DEVIATING_PENALTY)} punt, ≥${f(Baseline.STRONG_AT)} SD kost ${f(SleepPhaseAnalysis.OWN_STRONG_PENALTY)} punt."

    /**
     * The `<slaap>` block of the focused sleep-phase prompt. Values, ranges, own norm, weights and labels; no raw
     * payloads or identifiers. Slaapfasen are Garmin estimates and the score is an app choice, never a medical verdict.
     */
    fun sleepPromptBlock(r: RecoveryReport, sleepTargetMinutes: Int): String = buildString {
        val n = r.sleep.night
        val reg = r.sleep.regularity
        appendLine("<slaap datum=\"${r.date}\" doel=\"${hm(sleepTargetMinutes.toDouble())}\">")
        appendLine("Slaapfasen van deze nacht (bron: Garmin-slaapgegevens en de slaapanalyse van de app).")
        if (n == null) {
            appendLine("- Geen Garmin-slaapgegevens voor deze nacht.")
        } else {
            appendLine("- Slaapduur ${RecoveryTag.MEASURED.text}: ${n.durationSeconds?.let { hmSeconds(it.toLong()) } ?: PerformanceText.NO_MEASUREMENT}.")
            n.overallScore?.let { score ->
                appendLine("- Garmin-slaapscore ${RecoveryTag.MEASURED.text}: $score" + (n.overallQualifier?.let { " ($it)" } ?: "") + ".")
            }
            if (n.stagesHidden) {
                appendLine("- Slaapfasen: niet getoond; ${f(n.unmeasurableSharePercent ?: 0.0)} % van de nacht was niet meetbaar (grens ${SleepAnalysis.UNMEASURABLE_LIMIT_PERCENT.toInt()} %).")
            } else {
                appendLine("- Slaapfasen (Garmin-schatting) ${RecoveryTag.ESTIMATE.text}: diep ${n.deepSharePercent?.let { "${f(it)} %" } ?: PerformanceText.NO_MEASUREMENT}, " +
                    "licht ${n.lightSharePercent?.let { "${f(it)} %" } ?: PerformanceText.NO_MEASUREMENT}, " +
                    "REM ${n.remSharePercent?.let { "${f(it)} %" } ?: PerformanceText.NO_MEASUREMENT}, " +
                    "wakker in bed ${n.awakeSharePercent?.let { "${f(it)} %" } ?: PerformanceText.NO_MEASUREMENT}.")
            }
            val startSd = reg.startSdMinutes
            val endSd = reg.endSdMinutes
            appendLine("- Regelmaat ${RecoveryTag.COMPUTED.text}: " +
                if (reg.status == BaselineStatus.OK && startSd != null && endSd != null)
                    "inslapen SD ${f(startSd, 0)} min, ontwaken SD ${f(endSd, 0)} min (n=${reg.nights} nachten)."
                else "onvoldoende data (n=${reg.nights} van ${reg.needed} nachten).")
        }
        appendLine()
        sleepPhasePromptLines(r, sleepTargetMinutes).forEach { appendLine(it) }
        appendLine("- Slaapcycli: een cyclus duurt ongeveer 90 tot 110 minuten; een nacht heeft meestal 4 tot 6 cycli. Diepe slaap valt vooral in de eerste helft van de nacht, REM vooral later. Garmin levert totalen per nacht, geen losse cycli.")
        appendLine("- ${sleepRangesText()}")
        appendLine("- ${sleepMethodText()}")
        val recent = r.recentNights.filter { it.sleepMinutes != null }
        if (recent.isNotEmpty()) {
            appendLine("Slaapduur laatste 7 dagen ${RecoveryTag.MEASURED.text} (Garmin): " +
                recent.joinToString(", ") { "${it.date} ${hm(it.sleepMinutes!!.toDouble())}" } + ".")
        }
        appendLine("Vraag aan de AI: leg uit wat deze slaapfasen-analyse wel en niet zegt, welke onderdelen opvallen en wat de gebruiker zelf kan nagaan of proberen. Geen medische beoordeling.")
        appendLine("Niet in de data: hoe de gebruiker zich voelt, slaapmiddelen, cafeïne, alcohol, temperatuur of geluid in de slaapkamer; zeg 'niet bepaalbaar uit deze data' als een conclusie daarvan afhangt.")
        appendLine(SAFETY)
        appendLine("</slaap>")
    }

    /** The `<herstel>` block of a copy-paste prompt. Values, norms, deviations, n and labels; no raw payloads, no identifiers. */
    fun promptBlock(r: RecoveryReport, sleepTargetMinutes: Int): String = buildString {
        val p = page(r, sleepTargetMinutes)
        appendLine("<herstel algoritme=\"${p.algorithmVersion}\" datum=\"${p.date}\">")
        appendLine("Samenvatting ${AiAnalysisService.TAG_ESTIMATE}: ${p.summary}")
        p.sections.forEach { sec ->
            appendLine("${sec.title}:")
            sec.rows.forEach { row ->
                appendLine("- ${row.label}: ${row.value}; ${row.reference}; ${row.deviation} ${row.tag.text}")
            }
        }
        if (r.sleep.night != null) {
            appendLine("Slaapfasen-analyse:")
            sleepPhasePromptLines(r, sleepTargetMinutes).forEach { appendLine(it) }
        }
        appendLine("Laatste 7 dagen ${AiAnalysisService.TAG_MEASURED}:")
        p.recentNights.forEach { appendLine("- $it") }
        appendLine(SAFETY)
        appendLine("</herstel>")
    }
}
