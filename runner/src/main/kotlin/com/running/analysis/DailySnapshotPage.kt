package com.running.analysis

import com.running.coach.AdviceConfidence
import com.running.coach.AdviceKind
import com.running.coach.AdviceTone
import com.running.coach.DailyAdviceSnapshot
import com.running.coach.ReasonTone
import com.running.coach.SnapshotAdvice
import com.running.coach.SnapshotFact
import com.running.coach.SnapshotParameterFact
import com.running.coach.SnapshotPlanItem
import com.running.coach.SnapshotProvenance
import com.running.coach.SnapshotReadiness
import com.running.load.OwnLevel
import com.running.load.ReadinessLevel
import com.running.load.ReadinessType
import com.running.plan.PlannedKind
import com.running.physiology.PhysiologyParameter
import com.running.physiology.ZoneMethod
import com.running.strava.analysis.Format
import com.running.strava.domain.Activity
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** What the history page shows for one stored value: its trust label and the plain explanation behind it. */
data class SnapshotBadgeView(val css: String, val text: String, val help: String)

data class SnapshotFactView(
    val label: String,
    val value: String,
    val badge: SnapshotBadgeView,
    val note: String? = null,
)

data class SnapshotReasonView(val title: String, val detail: String, val css: String)

data class SnapshotCompletedView(
    val id: Long,
    val name: String,
    val detail: String,
    /** False when the activity is no longer present in the database; the snapshot keeps its id. */
    val found: Boolean,
)

data class SnapshotComparisonView(
    val planned: String,
    val plannedCss: String,
    val recommended: String,
    val done: String,
    val doneCss: String,
    val completed: List<SnapshotCompletedView>,
    val planDiffers: Boolean,
)

data class SnapshotReadinessView(val label: String, val level: String, val against: String)

data class SnapshotRowView(
    val iso: String,
    val dateText: String,
    val dateLong: String,
    val kind: String,
    val recommendation: String,
    val planned: String,
    val done: String,
    val advisorVersion: String,
    val loadVersion: String,
    val selected: Boolean,
)

data class SnapshotDetailView(
    val iso: String,
    val dateLong: String,
    val capturedAtText: String,
    val headline: String,
    val sub: String,
    val heroCss: String,
    val durationText: String?,
    val distanceText: String?,
    val alternativeText: String?,
    val goalText: String?,
    val planDiffers: Boolean,
    val conclusionLines: List<String>,
    val reasons: List<SnapshotReasonView>,
    val warnings: List<String>,
    val advisorVersion: String,
    val loadVersion: String,
    val comparison: SnapshotComparisonView,
    val loadFacts: List<SnapshotFactView>,
    val recoveryFacts: List<SnapshotFactView>,
    val readiness: List<SnapshotReadinessView>,
    val physiologyFacts: List<SnapshotFactView>,
    val planFacts: List<SnapshotFactView>,
    val painFacts: List<SnapshotFactView>,
    val method: List<String>,
)

data class DailySnapshotPage(
    val intro: String,
    val safety: String,
    val empty: Boolean,
    val emptyTitle: String,
    val emptyText: String,
    val invalidDate: Boolean,
    val requestedMissing: String?,
    val selected: SnapshotDetailView?,
    val rows: List<SnapshotRowView>,
)

/**
 * Turns stored [DailyAdviceSnapshot]s into the read-only history page. Nothing here recalculates an advice or a past
 * state: every number comes from the snapshot itself, and a completed session is looked up by the id recorded at
 * capture time. Missing values stay visibly missing with their own provenance.
 */
object DailySnapshotPageBuilder {
    private val ZONE: ZoneId = ZoneId.of("Europe/Brussels")

    const val INTRO = "Wat de app op eerdere dagen aanraadde, met de invoer erbij en hoe zeker die invoer was. " +
        "Nieuwste eerst; kies een dag om het advies van toen naast je planning en je training van die dag te zien."
    const val SAFETY = "Geen medische beoordeling. Pijn, ziekte en je eigen gevoel wegen zwaarder dan dit advies."

    private val METHOD = listOf(
        "De app bewaart één snapshot per dag, kort na een start of deploy of op de ingestelde tijd. " +
            "Op een dag zonder snapshot blijft die dag leeg; de app vult eerdere dagen niet in.",
        "Een snapshot is onveranderlijk. Hij bewaart het advies met de invoer waarop het rustte, de versies van het " +
            "dagadvies en van de belasting, en verwijzingen naar de geplande sessie en de trainingen van die dag.",
        "De herkomst zegt hoe zeker een waarde is: gemeten door je horloge of Garmin, berekend met een vaste formule, " +
            "een schatting van de app (of door jou ingevuld), of onbeschikbaar. Een ontbrekende waarde telt nooit als nul.",
        "Een latere training of planning verandert een oude snapshot niet. Zo zie je wat de app toen werkelijk " +
            "aanraadde, los van wat er later binnenkwam.",
        "Gepland, aanbevolen en gedaan zijn drie verschillende dingen. Een afwijking is geen fout; de app haalt een " +
            "gemiste training niet in en verplaatst geen sessies.",
    )

    fun build(
        history: List<DailyAdviceSnapshot>,
        requestedDate: LocalDate?,
        invalidDate: Boolean,
        activityLookup: (Long) -> Activity?,
    ): DailySnapshotPage {
        val ordered = history.sortedByDescending { it.date }
        val selected = requestedDate?.let { d -> ordered.firstOrNull { it.date == d } } ?: ordered.firstOrNull()
        val missing = if (requestedDate != null && ordered.none { it.date == requestedDate }) PerfDates.day(requestedDate) else null
        if (ordered.isEmpty()) {
            return DailySnapshotPage(
                intro = INTRO,
                safety = SAFETY,
                empty = true,
                emptyTitle = "Nog geen dagadvies bewaard",
                emptyText = "De app bewaart één snapshot per dag zodra ze start, deployt of op de ingestelde tijd draait. " +
                    "Op dagen dat de app niet draaide is niets bewaard; de app vult die dagen niet achteraf in.",
                invalidDate = invalidDate,
                requestedMissing = missing,
                selected = null,
                rows = emptyList(),
            )
        }
        val rows = ordered.map { s ->
            val advice = s.advice
            val plan = dayPlan(s)
            SnapshotRowView(
                iso = s.date.toString(),
                dateText = PerfDates.day(s.date),
                dateLong = PerfDates.dayLong(s.date),
                kind = kindLabel(advice.kind),
                recommendation = recommendationText(advice),
                planned = plan?.let { planText(it) } ?: "Niets gepland",
                done = completed(advice, activityLookup).first,
                advisorVersion = s.advisorVersion,
                loadVersion = s.loadVersion,
                selected = selected?.date == s.date,
            )
        }
        return DailySnapshotPage(
            intro = INTRO,
            safety = SAFETY,
            empty = false,
            emptyTitle = "",
            emptyText = "",
            invalidDate = invalidDate,
            requestedMissing = missing,
            selected = selected?.let { detail(it, activityLookup) },
            rows = rows,
        )
    }

    private fun detail(s: DailyAdviceSnapshot, activityLookup: (Long) -> Activity?): SnapshotDetailView {
        val a = s.advice
        val c = s.context
        val plan = dayPlan(s)
        val (doneText, completed) = completed(a, activityLookup)
        val kind = kindLabel(a.kind)
        val duration = durationText(a.minutesLow, a.minutesHigh)
        val distance = distanceText(a.kmLow, a.kmHigh)
        val confidenceText = confidenceText(a.confidence)
        val ruleText = DailyAdvicePageBuilder.ruleText(a.rule)
        val lines = buildList {
            add("Beslissende regel: $ruleText")
            add("Betrouwbaarheid: $confidenceText")
            if (a.planDiffers) add("Het advies week af van je eigen planning voor deze dag.")
        }
        return SnapshotDetailView(
            iso = s.date.toString(),
            dateLong = PerfDates.dayLong(s.date),
            capturedAtText = PerfDates.dayTime(s.capturedAt.atZone(ZONE).toLocalDateTime()),
            headline = kind,
            sub = a.lead,
            heroCss = heroCss(a.tone),
            durationText = duration,
            distanceText = distance,
            alternativeText = a.alternative?.text,
            goalText = a.goal?.let { g ->
                val label = when {
                    g.distanceMeters >= 42_000 -> "marathon"
                    g.distanceMeters >= 21_000 -> "halve marathon"
                    g.distanceMeters >= 1_000 -> Format.decimal(g.distanceMeters / 1000.0, 1) + " km"
                    else -> Format.decimal(g.distanceMeters, 0, unit = "m")
                }
                val name = if (g.name.isNullOrBlank()) label else "${g.name} ($label)"
                "$name op ${PerfDates.day(g.date)}"
            },
            planDiffers = a.planDiffers,
            conclusionLines = lines,
            reasons = a.reasons.map { SnapshotReasonView(it.title, it.detail, reasonCss(it.tone)) },
            warnings = a.warnings,
            advisorVersion = s.advisorVersion,
            loadVersion = s.loadVersion,
            comparison = SnapshotComparisonView(
                planned = plan?.let { planText(it) } ?: "Niets gepland",
                plannedCss = if (plan == null) "tone-none" else "",
                recommended = recommendationText(a),
                done = if (completed.isEmpty()) "Nog niets" else doneText,
                doneCss = if (completed.isEmpty()) "tone-none" else "",
                completed = completed,
                planDiffers = a.planDiffers,
            ),
            loadFacts = listOf(
                fact("Acute belasting (${c.load.acuteDays} dagen, punten)", c.load.acute) { number(it, 1) },
                c.load.chronicPerWeek?.takeIf { it.value != null }?.let { weekly ->
                    fact("Gemiddelde week (${c.load.chronicDays} dagen, punten)", weekly) { number(it, 1) }
                } ?: run {
                    val label = "Som van je belasting over ${c.load.chronicDays} dagen"
                    fact(label, c.load.chronic.copy(source = label)) { number(it, 1) }
                },
                fact("Verschil met je gemiddelde week", c.load.differencePct) { signedPercent(it) },
                fact("Eigen band van je belasting", c.load.level) { level ->
                    runCatching { OwnLevel.valueOf(level).text }.getOrDefault(level)
                },
                fact("Actieve vermoeidheidssignalen", c.load.activeSignals) { "$it van 6" },
                fact("Signalen met genoeg data", c.load.signalsWithData) { it.toString() },
                SnapshotFactView(
                    "Algoritmeversie belasting", c.load.algorithmVersion,
                    badge(SnapshotProvenance.CALCULATED), "De belastingregels die dit cijfer maakten",
                ),
            ),
            recoveryFacts = listOf(
                fact("Afwijkende herstelwaarden", c.recovery.deviatingComponents) { Format.plural(it, "waarde", "waarden") },
                fact("Sterk afwijkende herstelwaarden", c.recovery.strongComponents) { listText(it) },
                fact("Slaaptekort", c.recovery.sleepShortfallMinutes) { minutes(it) },
                fact("Actieve vermoeidheidssignalen", c.recovery.activeSignals) { "$it van 6" },
                fact("Actieve signalen", c.recovery.signalNames) { listText(it) },
            ),
            readiness = c.recovery.readiness.map { it.toView() },
            physiologyFacts = physiologyFacts(c.physiology.parameters) + listOf(
                fact("Hartslagzones", c.physiology.hrZonesAvailable) { yesNo(it) },
                fact("Tempozones", c.physiology.paceZonesAvailable) { yesNo(it) },
                SnapshotFactView(
                    "Methode zones",
                    c.physiology.zoneMethod?.let { ZoneMethod.parse(it)?.label ?: it }
                        ?: "onbekend",
                    badge(if (c.physiology.zoneMethod == null) SnapshotProvenance.UNKNOWN else SnapshotProvenance.CALCULATED),
                    "De gekozen manier om hartslagzones te bepalen",
                ),
            ),
            planFacts = planFacts(s, plan),
            painFacts = listOf(
                fact("Pijnmelding", c.pain.alert) { it.ifBlank { "onbekend" } },
                fact("Ernst (0 tot 10)", c.pain.severity) { it.toString() },
                fact("Notitie", c.pain.note) { it.ifBlank { "onbekend" } },
            ),
            method = METHOD,
        )
    }

    private fun dayPlan(s: DailyAdviceSnapshot): SnapshotPlanItem? =
        s.context.plan.day ?: s.context.plan.week.firstOrNull { it.date == s.date }

    private fun planFacts(s: DailyAdviceSnapshot, plan: SnapshotPlanItem?): List<SnapshotFactView> = buildList {
        add(
            SnapshotFactView(
                "Gepland voor deze dag",
                plan?.let { planText(it) } ?: "Niets gepland",
                badge(plan?.provenance ?: SnapshotProvenance.CALCULATED),
                "Je eigen weekplanning zoals die bij de snapshot bekend was",
            ),
        )
        s.context.plan.week.forEach { item ->
            add(
                SnapshotFactView(
                    "Plan ${PerfDates.dayShort(item.date)}",
                    planText(item),
                    badge(item.provenance),
                    "Je eigen planregel in de week van de snapshot",
                ),
            )
        }
        s.context.plan.upcomingRaces.forEach { item ->
            add(
                SnapshotFactView(
                    "Wedstrijd in je plan ${PerfDates.dayShort(item.date)}",
                    planText(item),
                    badge(item.provenance),
                    "Een wedstrijd in je eigen planning buiten deze week",
                ),
            )
        }
    }

    private fun physiologyFacts(parameters: List<SnapshotParameterFact>): List<SnapshotFactView> = parameters.map { p ->
        val parameter = runCatching { PhysiologyParameter.valueOf(p.parameter) }.getOrNull()
        val label = parameter?.label ?: p.parameter
        val unit = parameter?.unit.orEmpty()
        val decimals = if (parameter == PhysiologyParameter.CRITICAL_SPEED) 2 else 1
        val value = p.value?.let { v ->
            if (unit.isBlank()) Format.decimal(v, decimals) else Format.decimal(v, decimals, unit = unit)
        } ?: "onbekend"
        val note = listOfNotNull(
            p.status,
            p.source,
            p.asOf?.let { "op " + PerfDates.day(it) },
            p.origin?.takeIf { it == "MANUAL" }?.let { "handmatig ingesteld" },
        ).joinToString(" · ").ifBlank { p.parameter }
        SnapshotFactView(label, value, badge(p.provenance), note)
    }

    private fun completed(
        advice: SnapshotAdvice,
        activityLookup: (Long) -> Activity?,
    ): Pair<String, List<SnapshotCompletedView>> {
        if (advice.completedActivityIds.isEmpty()) return "Nog niets" to emptyList()
        val resolved = advice.completedActivityIds.distinct().map { id -> id to activityLookup(id) }
        val views = resolved.map { (id, activity) ->
            if (activity == null) {
                SnapshotCompletedView(id, "Training $id", "Niet meer beschikbaar in de database", false)
            } else {
                SnapshotCompletedView(
                    id = id,
                    name = activity.name,
                    detail = Format.decimal(activity.distance / 1000.0, 1) + " km · " +
                        activity.movingTime / 60 + " min",
                    found = true,
                )
            }
        }
        val found = resolved.mapNotNull { it.second }
        val names = found.joinToString(", ") { it.name }.ifBlank { "Niet meer beschikbaar" }
        val summary = buildList {
            if (found.isNotEmpty()) {
                add(names)
                val km = found.sumOf { it.distance.toDouble() } / 1000.0
                val minutes = found.sumOf { it.movingTime } / 60
                add(Format.decimal(km, 1) + " km")
                add("$minutes min")
            }
            val missing = resolved.count { it.second == null }
            if (missing > 0) add("$missing niet meer beschikbaar")
        }.joinToString(" · ")
        return summary to views
    }

    private fun SnapshotReadiness.toView(): SnapshotReadinessView {
        val typeLabel = runCatching { ReadinessType.valueOf(type).label }.getOrDefault(type)
        val levelLabel = runCatching { ReadinessLevel.valueOf(level).text }.getOrDefault(level)
        return SnapshotReadinessView(typeLabel, levelLabel, if (against == 0) "geen tegensignalen" else "$against tegen")
    }

    private fun <T> fact(label: String, f: SnapshotFact<T>, format: (T) -> String): SnapshotFactView {
        val value = f.value?.let { runCatching { format(it) }.getOrNull() } ?: "onbekend"
        return SnapshotFactView(label, value, badge(f.provenance), f.source)
    }

    private fun badge(p: SnapshotProvenance): SnapshotBadgeView = when (p) {
        SnapshotProvenance.MEASURED ->
            SnapshotBadgeView("badge-calc", "gemeten", "Rechtstreeks gemeten door je horloge of Garmin.")
        SnapshotProvenance.CALCULATED ->
            SnapshotBadgeView("badge-calc", "berekend", "Met een vaste formule berekend uit je gemeten of ingevulde gegevens.")
        SnapshotProvenance.ESTIMATED ->
            SnapshotBadgeView("badge-est", "app-schatting", "Een schatting van de app of door jou ingevuld, met meer onzekerheid.")
        SnapshotProvenance.UNKNOWN ->
            SnapshotBadgeView("badge-calc", "onbeschikbaar", "Niet bekend bij het maken van dit advies; nooit als nul geteld.")
    }

    private fun kindLabel(name: String) = runCatching { AdviceKind.valueOf(name).label }.getOrDefault(name)

    private fun heroCss(name: String) = when (runCatching { AdviceTone.valueOf(name) }.getOrNull()) {
        AdviceTone.OK -> "hero-ok"
        AdviceTone.ATTENTION -> "hero-warn"
        AdviceTone.URGENT -> "hero-alert"
        else -> "hero-na"
    }

    private fun reasonCss(name: String) = when (runCatching { ReasonTone.valueOf(name) }.getOrNull()) {
        ReasonTone.KEY -> "tone-key"
        ReasonTone.SUPPORT -> "tone-good"
        ReasonTone.CAUTION -> "tone-bad"
        else -> "tone-none"
    }

    private fun confidenceText(name: String) = when (runCatching { AdviceConfidence.valueOf(name) }.getOrNull()) {
        AdviceConfidence.NORMAL -> "De app had genoeg gegevens voor dit advies."
        AdviceConfidence.CAUTION -> "Voorzichtig advies: een meting ontbrak of een deel van de gegevens pleitte tegen de training."
        else -> "Nog te weinig gegevens voor een onderbouwd advies."
    }

    private fun recommendationText(a: SnapshotAdvice): String =
        listOfNotNull(kindLabel(a.kind), distanceText(a.kmLow, a.kmHigh), durationText(a.minutesLow, a.minutesHigh))
            .joinToString(" · ")

    private fun durationText(low: Int?, high: Int?): String? = when {
        low == null && high == null -> null
        high == null || low == high -> "$low min"
        else -> "$low–$high min"
    }

    private fun distanceText(low: Double?, high: Double?): String? = when {
        low == null && high == null -> null
        high == null || low == null || abs(low - high) < 0.05 -> Format.decimal(low ?: high, 1) + " km"
        else -> Format.decimal(low, 1) + "–" + Format.decimal(high, 1) + " km"
    }

    private fun planText(item: SnapshotPlanItem): String {
        val kind = runCatching { PlannedKind.valueOf(item.kind).label }.getOrDefault(item.kind)
        val km = item.distanceKm?.let { " (" + Format.decimal(it, 1) + " km)" }.orEmpty()
        val note = item.note?.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
        return kind + km + note
    }

    private fun number(value: Double, decimals: Int) = Format.decimal(value, decimals)

    private fun signedPercent(value: Double) = Format.decimal(value, 1, signed = true) + " %"

    private fun minutes(value: Double) = Format.decimal(value, 0) + " min"

    private fun listText(values: List<String>) = values.joinToString(", ").ifBlank { "geen" }

    private fun yesNo(value: Boolean) = if (value) "beschikbaar" else "niet beschikbaar"
}
