package com.running.analysis

import com.running.physiology.ParameterOrigin
import com.running.physiology.Physiology
import com.running.physiology.PhysiologyParameter
import com.running.physiology.PhysiologyZones
import com.running.physiology.Reliability
import com.running.physiology.ZoneMethod

/** One tile on the physiology page: the value, where it comes from, and the form to override it. */
data class PhysiologyCard(
    val parameter: PhysiologyParameter,
    val key: String,
    val label: String,
    val value: String,
    val hasValue: Boolean,
    val source: String,
    val status: String,
    val asOf: String,
    val reliability: String,
    val reliabilityCss: String,
    val reliabilityTitle: String,
    val origin: String,
    val originCss: String,
    val isManual: Boolean,
    val note: String?,
    val manualText: String,
    val placeholder: String,
    val inputMode: String,
    val rangeHint: String,
    val help: String,
)

data class PhysiologyHero(
    val headline: String,
    val sub: String,
    val facts: List<Pair<String, String>>,
    val lines: List<String>,
    val method: List<String>,
    val tone: String,
    val badge: String,
    val badgeCss: String,
)

data class PhysiologyHrView(
    val method: String,
    val source: String,
    val note: String?,
    val rows: List<HrRow>,
    val methodValue: String,
)

data class HrRow(val zone: Int, val name: String, val range: String, val description: String)

data class PhysiologyPaceView(
    val source: String,
    val note: String,
    val rows: List<PaceRow>,
)

data class PaceRow(val name: String, val range: String, val pct: String, val description: String)

data class PhysiologyPage(
    val hero: PhysiologyHero,
    val cards: List<PhysiologyCard>,
    val hr: PhysiologyHrView?,
    val pace: PhysiologyPaceView?,
    val hrEmpty: String?,
    val paceEmpty: String?,
    val zoneMethodOptions: List<Pair<String, String>>,
    val manualCount: Int,
    val safety: String,
)

/** Builds the /physiology page from the resolved values. All wording lives here, not in the template. */
object PhysiologyPageBuilder {
    const val SAFETY = "Deze waarden zijn instellingen en schattingen, geen medische meting. Pijn of klachten wegen zwaarder dan elk getal."

    private data class Help(val placeholder: String, val inputMode: String, val help: String)

    private fun help(parameter: PhysiologyParameter): Help = when (parameter) {
        PhysiologyParameter.MAX_HR -> Help("bv. 199", "numeric", "De hoogste hartslag die je echt haalt. Eén all-out test of een 5 km-wedstrijd geeft een betere waarde dan een optelsom.")
        PhysiologyParameter.RESTING_HR -> Help("bv. 45", "numeric", "Meet 's ochtends voor het opstaan, drie dagen na elkaar, en neem het gemiddelde.")
        PhysiologyParameter.LACTATE_THRESHOLD_HR -> Help("bv. 185", "numeric", "De hartslag die je ongeveer een uur volhoudt. Garmin meet die soms; anders is een handmatige waarde een schatting.")
        PhysiologyParameter.CRITICAL_SPEED -> Help("bv. 4:00", "text", "Het tempo dat je theoretisch lang volhoudt, als mm:ss per kilometer. De app toont het ook als modelschatting.")
    }

    fun build(snapshot: PhysiologySnapshot): PhysiologyPage {
        val cards = PhysiologyParameter.entries.map { parameter ->
            snapshot.value(parameter)?.let { card(it) } ?: missing(snapshot, parameter)
        }
        val manual = snapshot.values().count { it?.origin == ParameterOrigin.MANUAL }
        return PhysiologyPage(
            hero = hero(snapshot, manual),
            cards = cards,
            hr = snapshot.hrZones?.let { hr ->
                PhysiologyHrView(
                    method = hr.method.label,
                    source = hr.source,
                    note = hr.note,
                    rows = hr.rows.map { HrRow(it.zone, it.name, it.range, it.description) },
                    methodValue = (snapshot.zoneMethod ?: ZoneMethod.AUTO).name,
                )
            },
            pace = snapshot.paceZones?.let { pace ->
                PhysiologyPaceView(
                    source = pace.source,
                    note = pace.note ?: "",
                    rows = pace.rows.map { PaceRow(it.name, it.range, it.pct, it.description) },
                )
            },
            hrEmpty = if (snapshot.hrZones == null) {
                "Nog geen zones: de app heeft een max-HR nodig (uit Garmin, je runs of je eigen invoer)."
            } else {
                null
            },
            paceEmpty = if (snapshot.paceZones == null) {
                "Nog geen tempozones: daarvoor is een bruikbare kritische snelheid nodig. " +
                    (snapshot.criticalSpeedReason?.let { "Het model zegt nu: $it." } ?: "Stel je kritische snelheid hierboven zelf in.")
            } else {
                null
            },
            zoneMethodOptions = ZoneMethod.entries.map { it.name to it.shortLabel },
            manualCount = manual,
            safety = SAFETY,
        )
    }

    private fun hero(snapshot: PhysiologySnapshot, manual: Int): PhysiologyHero {
        val max = snapshot.maxHr
        val headline = when {
            max?.origin == ParameterOrigin.MANUAL -> "Je zones rusten op je eigen max-HR"
            max?.status == "Garmin-instelling" -> "Je zones komen uit Garmin"
            max != null -> "Je zones rusten op een schatting"
            manual > 0 -> "Je eigen waarden zijn het vertrekpunt"
            else -> "Nog geen bruikbare waarden"
        }
        val active = listOfNotNull(snapshot.maxHr, snapshot.restingHr, snapshot.lactateThresholdHr, snapshot.criticalSpeed)
        val facts = active.map { it.parameter.shortLabel to fact(it) }
        val lines = buildList {
            if (manual > 0) {
                add("$manual van de 4 waarden is handmatig. De app gebruikt ze in elke berekening, ook in de zones op de andere pagina's.")
            }
            if (max?.origin == ParameterOrigin.AUTOMATIC && max.status != "Garmin-instelling") {
                add("Je max-HR is nu een ${max.status.lowercase()}. Eén foute meting kan je zones verschuiven; klopt de waarde niet, stel ze dan zelf in.")
            }
            if (snapshot.restingHr == null) {
                add("Zonder rusthartslag kan de app geen Karvonen-zones maken. Garmin levert die meestal wel; anders vul je ze zelf in.")
            }
            if (snapshot.lactateThresholdHr == null) {
                add("De app kent je lactaatdrempel niet. Garmin bewaart die soms; zonder waarde blijven de drempelzones een benadering via je max-HR.")
            }
            if (snapshot.criticalSpeed == null && snapshot.criticalSpeedReason != null) {
                add("De kritische snelheid is nog niet bruikbaar: ${snapshot.criticalSpeedReason}.")
            }
            if (isEmpty(snapshot)) {
                add("Vul minstens je max-HR in. Zonder die waarde kan de app geen zones tonen.")
            }
        }
        val method = listOf(
            "De app gebruikt altijd dezelfde volgorde: een handmatige waarde wint van een Garmin-meting of -instelling, en die wint van een schatting.",
            "Zo verandert een override één waarde voor elke pagina, in plaats van alleen het getal op dit scherm.",
            "De betrouwbaarheid zegt hoe sterk de bron is, niet hoe goed je training gaat. Een handmatige waarde noemt de app eerlijk 'midden', want ze kan je invoer niet controleren.",
        )
        return PhysiologyHero(
            headline = headline,
            sub = "Max-HR, rusthartslag, lactaatdrempel en kritische snelheid zijn de basis van je zones. " +
                "Hier zie je per waarde waar ze vandaan komt, hoe zeker de app ervan is en wanneer ze laatst veranderde.",
            facts = facts,
            lines = lines,
            method = method,
            tone = when {
                max?.origin == ParameterOrigin.MANUAL -> "hero-ok"
                max?.status == "Garmin-instelling" -> ""
                max != null -> "hero-warn"
                manual > 0 -> "hero-ok"
                else -> ""
            },
            badge = when {
                max?.origin == ParameterOrigin.MANUAL -> "eigen max-HR"
                max?.status == "Garmin-instelling" -> "Garmin"
                max != null -> "automatisch"
                manual > 0 -> "deels handmatig"
                else -> "geen waarden"
            },
            badgeCss = when {
                max?.origin == ParameterOrigin.MANUAL -> "badge-ok"
                max?.status == "Garmin-instelling" -> "badge-calc"
                max != null -> "badge-est"
                manual > 0 -> "badge-ok"
                else -> "badge-other"
            },
        )
    }

    private fun isEmpty(snapshot: PhysiologySnapshot) = snapshot.values().all { it == null }

    private fun fact(value: com.running.physiology.ParameterValue): String = when (value.parameter) {
        PhysiologyParameter.CRITICAL_SPEED -> Physiology.paceText(Physiology.secondsPerKm(value.value))?.plus(" /km") ?: PerformanceText.NO_MEASUREMENT
        else -> "${value.value.toInt()} bpm"
    }

    private fun card(value: com.running.physiology.ParameterValue): PhysiologyCard {
        val h = help(value.parameter)
        return PhysiologyCard(
            parameter = value.parameter,
            key = key(value.parameter),
            label = value.parameter.label,
            value = fact(value),
            hasValue = true,
            source = value.source,
            status = value.status,
            asOf = value.asOf?.let { PerfDates.day(it) } ?: "onbekend",
            reliability = value.reliability.label,
            reliabilityCss = reliabilityCss(value.reliability),
            reliabilityTitle = value.reliabilityText,
            origin = value.origin.label,
            originCss = if (value.origin == ParameterOrigin.MANUAL) "badge-calc" else "badge-other",
            isManual = value.origin == ParameterOrigin.MANUAL,
            note = value.note,
            manualText = if (value.origin == ParameterOrigin.MANUAL) value.manualInput() else "",
            placeholder = h.placeholder,
            inputMode = h.inputMode,
            rangeHint = Physiology.rangeText(value.parameter),
            help = h.help,
        )
    }

    private fun missing(snapshot: PhysiologySnapshot, parameter: PhysiologyParameter): PhysiologyCard {
        val h = help(parameter)
        val reason = when (parameter) {
            PhysiologyParameter.MAX_HR -> "Geen hartslagdata en geen Garmin-instelling. Stel je max-HR zelf in."
            PhysiologyParameter.RESTING_HR -> "Geen Garmin-rusthartslag en niets ingesteld."
            PhysiologyParameter.LACTATE_THRESHOLD_HR -> "Garmin bewaart geen lactaatdrempel voor jou. Een eigen waarde is de enige bron."
            PhysiologyParameter.CRITICAL_SPEED -> snapshot.criticalSpeedReason?.let { "Het model is nog niet bruikbaar: $it." }
                ?: "Nog geen bruikbare schatting. Stel je kritische snelheid zelf in."
        }
        return PhysiologyCard(
            parameter = parameter,
            key = key(parameter),
            label = parameter.label,
            value = "onbekend",
            hasValue = false,
            source = reason,
            status = "Geen waarde",
            asOf = "-",
            reliability = "onbekend",
            reliabilityCss = "badge-est",
            reliabilityTitle = "Zonder waarde kan de app niets zeggen over de betrouwbaarheid.",
            origin = "automatisch bepaald",
            originCss = "badge-other",
            isManual = false,
            note = null,
            manualText = "",
            placeholder = h.placeholder,
            inputMode = h.inputMode,
            rangeHint = Physiology.rangeText(parameter),
            help = h.help,
        )
    }

    private fun key(parameter: PhysiologyParameter) = parameter.name.lowercase().replace('_', '-')

    private fun reliabilityCss(reliability: Reliability) = when (reliability) {
        Reliability.HIGH -> "badge-ok"
        Reliability.MEDIUM -> "badge-calc"
        Reliability.LOW -> "badge-est"
    }
}
