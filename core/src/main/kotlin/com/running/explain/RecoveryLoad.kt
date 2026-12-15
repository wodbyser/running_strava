package com.running.explain

import com.running.garmin.recovery.DeviationBand
import com.running.load.ClassResponse
import com.running.load.LoadStats
import com.running.load.MorningAfter
import com.running.load.MorningMetric
import com.running.load.RecoveryTime
import com.running.load.ResponseMetric
import com.running.load.SessionClass
import com.running.load.Verdict
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One training as the recovery-load link needs it. The internal load ([trimp]) and the hard flag come from the existing
 * load analysis ([com.running.load.LoadSession] and [com.running.load.HardSessions]); nothing is recalculated here.
 * A missing heart rate leaves [trimp] null, while duration, distance and session class stay usable.
 */
data class DeviationLoad(
    val activityId: Long,
    val date: LocalDate,
    val name: String,
    val cls: SessionClass,
    val isRun: Boolean,
    val movingSeconds: Int,
    val distanceMeters: Double,
    val startedAt: LocalDateTime? = null,
    val sport: String = "",
    val avgHr: Double? = null,
    val trimp: Double? = null,
    val hard: Boolean = false,
)

/** Why a training counts as a relevant acute load. Race/interval/tempo carry intensity, long run duration. */
enum class AcuteLoadBasis(val label: String) {
    RACE("intensieve wedstrijd"),
    INTERVAL("intensieve intervaltraining"),
    TEMPO("tempotraining"),
    LONG_RUN("lange duurloop"),
    HIGH_LOAD("zware training"),
    LONG_DURATION("lange inspanning"),
}

/** Acute (the following night, within 36 h when timestamps are known) against a longer lasting effect (up to 72 h). */
enum class RecoveryLoadEffect { ACUTE, PROLONGED }

data class LoadBaseline(val durationP90Seconds: Double?, val sampleSize: Int)

data class RelevantLoad(
    val load: DeviationLoad,
    val basis: AcuteLoadBasis,
    /** Calendar mornings between the activity date and the recovery morning; fallback when exact times are missing. */
    val nightsBefore: Int,
    /** Hours between activity start and wake-up time; null when either timestamp is missing. */
    val hoursBefore: Double?,
    val effect: RecoveryLoadEffect,
)

/**
 * Links a deviating recovery morning to preceding training load without inventing a cause.
 *
 * Reuse and honesty rules:
 * - Session class, hard flag and TRIMP come from the existing load analysis; this object adds no second load model.
 * - Race, interval, tempo and long run are relevant by class (from the app's own session classification). Other
 *   sessions are relevant through the existing hard-session rule, or, when heart rate is missing, when their duration
 *   is above the owner's own 90th percentile (only with enough history, the same minimum as HardSessions).
 * - Timing uses the actual activity start and Garmin wake-up time when both exist (acute up to 36 h, longer up to 72 h);
 *   otherwise it falls back to the morning dates with a three-morning window. A fixed "one calendar day" rule is not used.
 * - The relation is at most a POSSIBLE explanation. It is never confirmed: a training that happened does not prove it
 *   caused the recovery deviation.
 * - Historical patterns come from [ResponseAnalyzer] (isolated comparable sessions, minimum sample). When there are too
 *   few, the general physiological explanation still stands and the app says the personal history was not enough.
 */
object AcuteLoadAssessor {
    private val ROOT = Locale.ROOT
    private val NL = Locale.forLanguageTag("nl-BE")
    private val dateFormat = DateTimeFormatter.ofPattern("EEEE d MMMM", NL)

    fun baseline(loads: List<DeviationLoad>, before: LocalDate, config: ExplainConfig): LoadBaseline {
        val durations = loads
            .filter { it.isRun && it.movingSeconds > 0 && (it.startedAt?.toLocalDate() ?: it.date).isBefore(before) }
            .map { it.movingSeconds.toDouble() }
        val p90 = if (durations.size >= config.minLoadHistory) {
            LoadStats.percentile(durations, config.durationPercentile)
        } else null
        return LoadBaseline(p90, durations.size)
    }

    /** Relevant trainings before [morning], nearest first. */
    fun links(
        loads: List<DeviationLoad>,
        morning: MorningAfter,
        baseline: LoadBaseline,
        config: ExplainConfig,
    ): List<RelevantLoad> = loads.mapNotNull { load ->
        val basis = basis(load, baseline, config) ?: return@mapNotNull null
        val timing = timing(load, morning, config) ?: return@mapNotNull null
        val startDate = load.startedAt?.toLocalDate() ?: load.date
        val nights = java.time.temporal.ChronoUnit.DAYS.between(startDate, morning.morning).toInt()
        RelevantLoad(load, basis, nights, timing.first, timing.second)
    }.sortedWith(compareBy<RelevantLoad>({ it.nightsBefore }, { -rank(it.basis) }, { it.load.activityId }))

    /**
     * Builds the recovery part of the explanations. Returns the possible lines and the honest "not to be determined"
     * lines; the caller adds the measured deviation itself.
     */
    fun explain(
        target: DeviationRun,
        deviatingMornings: List<MorningAfter>,
        context: DeviationContext,
        config: ExplainConfig,
    ): Pair<List<Explanation>, List<Explanation>> {
        if (deviatingMornings.isEmpty()) return emptyList<Explanation>() to emptyList()
        val baseline = baseline(context.acuteLoad, target.date, config)
        val raw = deviatingMornings.map { m -> m to links(context.acuteLoad, m, baseline, config) }
        val linked = raw.filter { it.second.isNotEmpty() }
        val possible = ArrayList<Explanation>()
        val undetermined = ArrayList<Explanation>()

        val aligned = linked.filter { alignsWithRecoveryResponse(it.first) }
        if (linked.isNotEmpty() && aligned.isEmpty()) {
            val names = deviatingMornings.flatMap { deviatingMetricNames(it) }.distinct().joinToString(", ")
            undetermined += Explanation(
                ExplanationClass.UNDETERMINED, Factor.ACUTE_LOAD,
                "De afwijkende herstelwaarden%s passen niet bij het gebruikelijke patroon van een mogelijke herstelreactie " +
                    "(lagere HRV, hogere rusthartslag, lagere slaapduur of lagere Body Battery), dus de app koppelt de inspanning " +
                    "er niet aan.".format(ROOT, if (names.isEmpty()) "" else " ($names)"),
            )
            return possible to undetermined
        }

        if (aligned.isNotEmpty()) {
            val morning = aligned.minByOrNull { it.first.morning }!!.first
            val allLinks = aligned.flatMap { it.second }
                .groupBy { it.load.activityId }
                .map { (_, list) -> list.minWithOrNull(compareBy<RelevantLoad>({ it.nightsBefore }, { -rank(it.basis) }))!! }
                .sortedWith(compareBy<RelevantLoad>({ it.nightsBefore }, { -rank(it.basis) }, { it.load.activityId }))
            val primary = allLinks.first()
            val text = buildText(
                target = target,
                morning = morning,
                allLinks = allLinks,
                primary = primary,
                context = context,
                config = config,
            )
            possible += Explanation(
                ExplanationClass.POSSIBLE, Factor.ACUTE_LOAD, text,
                runs = allLinks.map { it.load.activityId }.distinct(),
            )
            return possible to undetermined
        }

        // No relevant training found: say why honestly. Never leave the user with an unexplained "nothing".
        val morningDates = deviatingMornings.map { it.morning }
        val hasLoads = context.acuteLoad.isNotEmpty()
        val anySessionInWindow = hasLoads && context.acuteLoad.any { load ->
            val d = load.startedAt?.toLocalDate() ?: load.date
            morningDates.any { m ->
                !d.isBefore(m.minusDays(config.recoveryLoadLookbackDays.toLong())) && d.isBefore(m)
            }
        }
        val text = when {
            !context.loadKnown || !hasLoads ->
                "Er zijn geen bruikbare gegevens over trainingen in de dagen voorafgaand aan deze afwijkende " +
                    "herstelwaarden, dus de app kan niet bepalen of inspanning meespeelde."
            !anySessionInWindow ->
                "Er was geen training in de ${config.recoveryLoadLookbackDays} dagen voorafgaand aan deze afwijkende " +
                    "herstelwaarden, dus de app kan de afwijking niet aan een inspanning koppelen."
            else ->
                "Er was geen relevante intensieve of langdurige training in de ${config.recoveryLoadLookbackDays} dagen " +
                    "voorafgaand aan deze afwijkende herstelwaarden, dus de app kan de afwijking niet aan een inspanning koppelen."
        }
        undetermined += Explanation(ExplanationClass.UNDETERMINED, Factor.ACUTE_LOAD, text)
        return possible to undetermined
    }

    private fun basis(load: DeviationLoad, baseline: LoadBaseline, config: ExplainConfig): AcuteLoadBasis? {
        // Duration x intensity matters: a race flag or high heart rate on a token effort is not acute load.
        if (load.movingSeconds < config.minAcuteLoadSeconds) return null
        return when {
            load.cls == SessionClass.RACE -> AcuteLoadBasis.RACE
            load.cls == SessionClass.INTERVAL -> AcuteLoadBasis.INTERVAL
            load.cls == SessionClass.TEMPO -> AcuteLoadBasis.TEMPO
            load.cls == SessionClass.LONG -> AcuteLoadBasis.LONG_RUN
            load.hard -> AcuteLoadBasis.HIGH_LOAD
            // Without heart rate the load rule cannot judge intensity; fall back to the owner's own long-duration tail.
            load.trimp == null && load.isRun && load.movingSeconds > 0 &&
                baseline.durationP90Seconds != null && load.movingSeconds >= baseline.durationP90Seconds ->
                AcuteLoadBasis.LONG_DURATION
            else -> null
        }
    }

    private fun timing(
        load: DeviationLoad,
        morning: MorningAfter,
        config: ExplainConfig,
    ): Pair<Double?, RecoveryLoadEffect>? {
        val started = load.startedAt
        val measured = morning.measuredAt
        if (started != null && measured != null) {
            val hours = Duration.between(started, measured).toMinutes() / 60.0
            if (hours <= 0 || hours > config.recoveryLoadWindowHours) return null
            val effect = if (hours <= config.recoveryLoadAcuteHours) RecoveryLoadEffect.ACUTE else RecoveryLoadEffect.PROLONGED
            return hours to effect
        }
        val startDate = started?.toLocalDate() ?: load.date
        val nights = java.time.temporal.ChronoUnit.DAYS.between(startDate, morning.morning).toInt()
        if (nights < 1 || nights > config.recoveryLoadLookbackDays) return null
        return null to (if (nights == 1) RecoveryLoadEffect.ACUTE else RecoveryLoadEffect.PROLONGED)
    }

    private fun rank(basis: AcuteLoadBasis): Int = when (basis) {
        AcuteLoadBasis.RACE -> 6
        AcuteLoadBasis.INTERVAL -> 5
        AcuteLoadBasis.TEMPO -> 4
        AcuteLoadBasis.LONG_RUN -> 3
        AcuteLoadBasis.HIGH_LOAD -> 2
        AcuteLoadBasis.LONG_DURATION -> 1
    }

    /** A fatigue-type recovery reaction: lower HRV, higher resting HR, shorter sleep or lower waking Body Battery. */
    fun alignsWithRecoveryResponse(morning: MorningAfter): Boolean =
        morning.metrics.any { m ->
            val d = delta(m) ?: return@any false
            m.band != null && m.band != DeviationBand.WITHIN && when (m.metric) {
                ResponseMetric.HRV -> d < 0
                ResponseMetric.RESTING_HR -> d > 0
                ResponseMetric.SLEEP -> d < 0
                ResponseMetric.BODY_BATTERY -> d < 0
            }
        }

    fun deviatingMetricNames(morning: MorningAfter): List<String> =
        morning.metrics.filter { it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG }.map { it.metric.label }

    private fun delta(m: MorningMetric): Double? =
        m.diff ?: if (m.value != null && m.median != null) m.value - m.median else null

    private fun buildText(
        target: DeviationRun,
        morning: MorningAfter,
        allLinks: List<RelevantLoad>,
        primary: RelevantLoad,
        context: DeviationContext,
        config: ExplainConfig,
    ): String {
        val metricPhrase = deviatingMetricPhrase(morning)
        val compositeNote = if (morning.metrics.any {
                (it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG) &&
                    it.metric == ResponseMetric.BODY_BATTERY
            }) {
            " Body Battery is een samengestelde Garmin-score (onder meer HRV, slaap en stress) en telt niet als extra onafhankelijk bewijs."
        } else ""
        val metricsSentence = if (metricPhrase.isBlank()) "" else " Afwijkend: $metricPhrase.$compositeNote"

        val body = if (allLinks.size > 1) {
            val list = allLinks.joinToString("; ") { link ->
                val period = if (link.nightsBefore == 1) "1 ochtend ervoor" else "${link.nightsBefore} ochtenden ervoor"
                "${describeLoad(link)} ($period)"
            }
            "De combinatie van meerdere relevante inspanningen in korte tijd kan de afwijkende herstelwaarden mee verklaren: " +
                "$list. De opstapeling van acute belasting en de timing passen bij een mogelijk aanhoudende herstelreactie. " +
                "Dat is fysiologisch plausibel, maar geen bewijs dat deze trainingen de oorzaak waren."
        } else {
            val link = primary
            val timingText = when {
                link.effect == RecoveryLoadEffect.PROLONGED ->
                    "enkele dagen na de inspanning (${link.nightsBefore} ochtend${if (link.nightsBefore == 1) "" else "en"} later)"
                link.nightsBefore == 1 -> "tijdens de daaropvolgende nacht"
                else -> "de ochtend erna"
            }
            val intensityReason = when (link.basis) {
                AcuteLoadBasis.RACE, AcuteLoadBasis.INTERVAL, AcuteLoadBasis.TEMPO ->
                    if (link.effect == RecoveryLoadEffect.ACUTE) {
                        "De hoge inspanningsintensiteit en de timing passen bij een mogelijke acute herstelreactie."
                    } else {
                        "De hoge inspanningsintensiteit en de timing passen bij een mogelijk langer aanhoudend hersteleffect."
                    }
                AcuteLoadBasis.LONG_RUN ->
                    if (link.effect == RecoveryLoadEffect.ACUTE) {
                        "De lange duur van de inspanning vormt een relevante belasting; de timing past bij een mogelijke acute herstelreactie."
                    } else {
                        "De lange duur van de inspanning vormt een relevante belasting; de timing past bij een mogelijk langer aanhoudend hersteleffect."
                    }
                AcuteLoadBasis.HIGH_LOAD ->
                    "De acute trainingsbelasting lag boven je gebruikelijke niveau en de timing past bij een mogelijke herstelreactie."
                AcuteLoadBasis.LONG_DURATION ->
                    "De duur van de inspanning lag boven je gebruikelijke trainingsduur en de timing past bij een mogelijke herstelreactie."
            }
            "${capitalize(describeLoadWithBasis(link))} kan hebben bijgedragen aan de afwijkende herstelwaarden $timingText. " +
                "$intensityReason Dat is fysiologisch plausibel, maar de app kan niet bewijzen dat de training de oorzaak was."
        }

        val history = historyText(primary, morning, context)
        val recoveryTime = recoveryTimeText(primary.load.cls, context)
        return buildString {
            append(body)
            append(metricsSentence)
            if (history != null) append(" ").append(history)
            if (recoveryTime != null) append(" ").append(recoveryTime)
        }
    }

    private fun describeLoadWithBasis(link: RelevantLoad): String =
        "${link.basis.label} van ${datePhrase(link.load)}${loadDetails(link.load)}"

    private fun describeLoad(link: RelevantLoad): String =
        "${link.basis.label} van ${datePhrase(link.load)}${loadDetails(link.load)}"

    private fun datePhrase(load: DeviationLoad): String {
        val date = load.startedAt?.toLocalDate() ?: load.date
        val day = runCatching { dateFormat.format(date) }.getOrDefault(date.toString())
        val dayPart = when (val started = load.startedAt) {
            null -> day
            else -> {
                val part = when (started.hour) {
                    in 5..11 -> " in de ochtend"
                    in 12..17 -> " in de middag"
                    in 18..23 -> " in de avond"
                    else -> " 's nachts"
                }
                day + part
            }
        }
        return dayPart
    }

    private fun loadDetails(load: DeviationLoad): String {
        val items = ArrayList<String>()
        val hasDistance = load.distanceMeters > 0
        val hasDuration = load.movingSeconds > 0
        when {
            hasDistance && hasDuration && load.isRun ->
                items += "${km(load.distanceMeters)} in ${duration(load.movingSeconds)}"
            else -> {
                if (hasDistance) items += km(load.distanceMeters)
                if (hasDuration) items += "duur ${duration(load.movingSeconds)}"
            }
        }
        if (load.isRun && hasDistance && hasDuration) {
            items += "gemiddeld ${pace(load.distanceMeters / load.movingSeconds)}"
        }
        if (load.avgHr != null && load.avgHr > 0) items += "${hr(load.avgHr)} bpm"
        if (load.name.isNotBlank()) items.add(0, load.name.trim())
        return if (items.isEmpty()) "" else " (" + items.joinToString(", ") + ")"
    }

    private fun deviatingMetricPhrase(morning: MorningAfter): String =
        morning.metrics
            .filter { it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG }
            .mapNotNull { m ->
                val d = delta(m) ?: return@mapNotNull null
                val direction = when (m.metric) {
                    ResponseMetric.HRV -> if (d < 0) "lager dan je norm" else "hoger dan je norm"
                    ResponseMetric.RESTING_HR -> if (d > 0) "hoger dan je norm" else "lager dan je norm"
                    ResponseMetric.SLEEP -> if (d < 0) "korter dan je norm" else "langer dan je norm"
                    ResponseMetric.BODY_BATTERY -> if (d < 0) "lager dan je norm" else "hoger dan je norm"
                }
                "${m.metric.label} $direction"
            }
            .joinToString(" en ")

    private fun historyText(link: RelevantLoad, morning: MorningAfter, context: DeviationContext): String? {
        val cls = link.load.cls
        val history: ClassResponse = context.recoveryHistory.firstOrNull { it.cls == cls } ?: return null
        if (!history.enough) return null
        val deviating = morning.metrics
            .filter { it.band == DeviationBand.DEVIATING || it.band == DeviationBand.STRONG }
            .map { it.metric }
            .toSet()
        val parts = deviating.mapNotNull { metric ->
            val stat = history.metrics.firstOrNull { it.metric == metric }
                ?.mornings?.firstOrNull { it.morning == link.nightsBefore } ?: return@mapNotNull null
            if (stat.verdict != Verdict.DIFFERENT || stat.medianDiff == null) return@mapNotNull null
            val diff = stat.medianDiff
            val direction = when (metric) {
                ResponseMetric.RESTING_HR -> if (diff > 0) "hoger" else "lager"
                ResponseMetric.SLEEP -> if (diff < 0) "korter" else "langer"
                else -> if (diff < 0) "lager" else "hoger"
            }
            "${metric.label} gemiddeld ${num(abs(diff))} ${metric.unit} $direction"
        }
        if (parts.isEmpty()) return null
        return "Ook in je eigen historiek weken je herstelwaarden na eerdere ${classWord(cls)} gemiddeld af " +
            "(${parts.joinToString("; ")}; n = ${history.isolated}). Dat is een verband in je eigen gegevens, geen bewijs van oorzaak."
    }

    private fun recoveryTimeText(cls: SessionClass, context: DeviationContext): String? {
        val time = context.recoveryTimes.firstOrNull { it.cls == cls }?.time ?: return null
        val word = classWord(cls)
        return when (time) {
            is RecoveryTime.Mornings -> when (time.mornings) {
                1 -> "In je eigen historiek waren HRV en rusthartslag na een $word de volgende ochtend weer binnen je norm."
                else -> "In je eigen historiek duurde het na een $word doorgaans ${time.mornings} ochtenden voordat HRV en rusthartslag weer binnen je norm waren."
            }
            is RecoveryTime.Longer ->
                "In je eigen historiek duurde het na een $word doorgaans langer dan ${time.horizon} ochtenden voordat HRV en rusthartslag weer binnen je norm waren."
            else -> null
        }
    }

    private fun classWord(cls: SessionClass): String = when (cls) {
        SessionClass.RACE -> "wedstrijd"
        SessionClass.INTERVAL -> "intervaltraining"
        SessionClass.TEMPO -> "tempotraining"
        SessionClass.LONG -> "lange duurloop"
        SessionClass.EASY -> "rustige training"
        SessionClass.OTHER -> "andere training"
    }

    private fun capitalize(text: String): String =
        text.replaceFirstChar { if (it.isLowerCase()) it.titlecase(ROOT) else it.toString() }

    private fun km(meters: Double): String = "%.1f km".format(ROOT, meters / 1000.0).replace('.', ',')

    private fun duration(seconds: Int): String {
        if (seconds >= 3600) {
            return "%d:%02d:%02d".format(ROOT, seconds / 3600, (seconds % 3600) / 60, seconds % 60)
        }
        return "%d:%02d".format(ROOT, seconds / 60, seconds % 60)
    }

    private fun pace(speed: Double): String {
        if (speed <= 0) return "-"
        val seconds = (1000.0 / speed).roundToInt().coerceAtLeast(0)
        return "%d:%02d/km".format(ROOT, seconds / 60, seconds % 60)
    }

    private fun hr(value: Double): String = if (abs(value - value.roundToInt()) < 0.05) value.roundToInt().toString() else "%.1f".format(ROOT, value)

    private fun num(value: Double): String =
        if (abs(value - value.roundToInt()) < 0.05) value.roundToInt().toString()
        else "%.1f".format(ROOT, value).replace('.', ',')
}
