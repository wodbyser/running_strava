package com.running.analysis

import com.running.garmin.recovery.DeviationBand
import com.running.garmin.recovery.HrvBasis
import com.running.load.MorningVerdict
import com.running.load.ResponseMetric
import com.running.plan.PlanDescription
import com.running.plan.PlanTargetPace
import com.running.plan.PlannedKind
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.EfficiencyComparison
import com.running.strava.analysis.Evenness
import com.running.strava.analysis.Format
import com.running.strava.analysis.IntervalAnalysis
import com.running.strava.analysis.TrainingAssessment
import com.running.strava.analysis.TrainingAssessment.Caveat
import com.running.strava.analysis.TrainingAssessment.IntensityVerdict
import com.running.strava.analysis.TrainingAssessment.PlanPaceVerdict
import com.running.strava.analysis.TrainingAssessment.RatingLevel
import com.running.strava.analysis.TrainingAssessment.RatingTone
import com.running.strava.analysis.performance.TerrainClass
import com.running.strava.analysis.speedMs
import com.running.strava.domain.Activity
import com.running.strava.domain.SessionType
import kotlin.math.abs
import kotlin.math.roundToInt

/** One tile with a judged aspect of the training. */
data class RatingPointView(
    val label: String,
    val value: String,
    val sub: String?,
    val tone: Tone,
    val estimate: Boolean = false,
    val tip: String? = null,
)

data class RatingRepRow(
    val number: Int,
    val distance: String,
    val time: String,
    val pace: String,
    val hr: String,
    val maxHr: String,
)

data class RatingLoad(
    val tiles: List<RatingPointView>,
    val lines: List<String>,
)

data class RatingHero(
    val levelCss: String,
    val levelLabel: String,
    val levelTone: Tone,
    val headline: String,
    val sub: String,
    val facts: List<Pair<String, String>>,
    val points: List<RatingPointView>,
    val conclusion: List<String>,
    val method: List<String>,
    val footnote: String,
)

data class TrainingRatingView(
    val sessionLabel: String,
    val hero: RatingHero,
    val repNote: String?,
    val repRows: List<RatingRepRow>,
    val load: RatingLoad,
    val caveats: List<String>,
    val analysis: List<RatingPointView>,
    val plan: PlanCompareView,
    val morning: MorningView,
)

/** The planned day next to what was actually run. [hasPlan] false still shows a short card: the feature is discoverable. */
data class PlanCompareView(
    val hasPlan: Boolean,
    val headline: String,
    val tone: Tone,
    val tiles: List<RatingPointView>,
    val lines: List<String>,
    val weekUrl: String,
    /** The plan in one line ("korte intervallen · 6 × 800 m · 3:55–4:05/km"), null without a plan. */
    val structure: String? = null,
    /** One row per planned repetition next to the lap paired with it; empty without a planned structure. */
    val repRows: List<PlanRepRowView> = emptyList(),
)

data class PlanRepRowView(
    val number: Int,
    val planned: String,
    val plannedPace: String,
    val actual: String,
    val actualPace: String,
    val verdict: String,
    val tone: Tone,
)

/** The Garmin values of the morning after the training, next to the owner's own norm. */
data class MorningView(
    val hasData: Boolean,
    val headline: String,
    val tone: Tone,
    val tiles: List<RatingPointView>,
    val note: String,
)

/**
 * Dutch wording for the training assessment page. The numbers come from [TrainingAssessment]; this object only
 * names and explains them. It never turns the data into a promise about fitness, injury or the value of a session:
 * the goal, the feeling, the weather and the rest of the training plan are not in the data.
 */
object TrainingRatingPageBuilder {

    private fun f(v: Double, digits: Int = 1) = Format.decimal(v, digits)
    private fun pct(v: Double, digits: Int = 1) = Format.percent(v, digits)
    private fun signedPct(v: Double, digits: Int = 1) = Format.percent(v, digits, signed = true)
    private fun pace(seconds: Double?) = Format.paceFromSeconds(seconds)

    /** Pace range with one shared unit: "5:18 – 5:30 /km". */
    private fun paceRange(from: Double?, to: Double?) = "${Format.paceFromSeconds(from, unit = false)} – ${pace(to)}"
    private fun km(meters: Double, digits: Int = 2) = Format.km(meters, digits)
    private fun meters(m: Double) = "${(m / 10).roundToInt() * 10} m"

    private fun tone(t: RatingTone) = when (t) {
        RatingTone.GOOD -> Tone.GOOD
        RatingTone.ATTENTION -> Tone.UNCERTAIN
        RatingTone.BAD -> Tone.BAD
        RatingTone.UNKNOWN -> Tone.NONE
    }

    private fun level(r: TrainingAssessment.Result): Triple<String, String, Tone> = when (r.level) {
        RatingLevel.SOUND -> Triple("hero-ok", "Uitvoering klopt", Tone.GOOD)
        RatingLevel.MIXED -> Triple("hero-warn", "Aandachtspunt", Tone.UNCERTAIN)
        RatingLevel.OFF -> Triple("hero-alert", "Wijkt af", Tone.BAD)
        RatingLevel.INSUFFICIENT -> Triple("hero-na", "Geen oordeel", Tone.NONE)
    }

    fun sessionLabel(t: SessionType): String = when (t) {
        SessionType.RACE -> "wedstrijd"
        SessionType.INTERVAL -> "intervaltraining"
        SessionType.TEMPO -> "tempotraining"
        SessionType.STRIDES -> "duurloop met versnellingen"
        SessionType.STEADY -> "duurloop zonder herkenbare structuur"
        SessionType.WALK -> "wandeling of gemengd"
    }

    /** The same types in one or two words, for a tile that has to fit next to another value. */
    private fun shortSession(t: SessionType): String = when (t) {
        SessionType.RACE -> "wedstrijd"
        SessionType.INTERVAL -> "interval"
        SessionType.TEMPO -> "tempo"
        SessionType.STRIDES -> "duurloop + versnellingen"
        SessionType.STEADY -> "duurloop"
        SessionType.WALK -> "wandeling"
    }

    fun build(activity: Activity, r: TrainingAssessment.Result): TrainingRatingView {
        val (css, label, tone) = level(r)
        val facts = facts(activity)
        val points = when (r.sessionType) {
            SessionType.INTERVAL -> intervalPoints(r)
            SessionType.TEMPO -> tempoPoints(r)
            SessionType.RACE -> racePoints(r)
            SessionType.STEADY, SessionType.STRIDES -> steadyPoints(r)
            SessionType.WALK -> emptyList()
        }
        val conclusion = conclusion(r)
        return TrainingRatingView(
            sessionLabel = sessionLabel(r.sessionType),
            hero = RatingHero(
                levelCss = css,
                levelLabel = label,
                levelTone = tone,
                headline = headline(activity, r),
                sub = sub(r),
                facts = facts,
                points = points,
                conclusion = conclusion,
                method = method(r),
                footnote = "Deze beoordeling gaat over de uitvoering van deze training, niet over je fitheid, je schema of je gevoel. " +
                    "Verband, geen oorzaak.",
            ),
            repNote = r.interval?.takeIf { it.reps.isNotEmpty() }?.let { repNote(it) },
            repRows = r.interval?.reps.orEmpty().map {
                RatingRepRow(
                    number = it.number,
                    distance = meters(it.distanceMeters),
                    time = Format.duration(it.seconds),
                    pace = pace(it.paceSecondsPerKm),
                    hr = it.avgHr?.let { h -> Format.hr(h, unit = false) } ?: "-",
                    maxHr = it.maxHr?.let { h -> Format.hr(h, unit = false) } ?: "-",
                )
            },
            load = load(r),
            caveats = caveats(r),
            analysis = analysisPoints(r),
            plan = planView(activity, r),
            morning = morningView(r),
        )
    }

    // ---------------------------------------------------------------- facts and headline

    private fun facts(a: Activity) = listOf(
        "Datum" to PerfDates.day(ActivityTime.localDate(a)),
        "Afstand" to km(a.distance.toDouble()),
        "Duur" to Format.duration(a.movingTime),
        "Gem. tempo" to Format.pace(a.speedMs()),
        "Gem. HR" to Format.hr(a.averageHeartrate),
        "Hoogtemeters" to Format.decimal(a.totalElevationGain.toDouble(), 0, unit = "m"),
    )

    private fun headline(a: Activity, r: TrainingAssessment.Result): String {
        if (r.level == RatingLevel.INSUFFICIENT) {
            return when {
                r.caveats.contains(Caveat.MANUAL_ENTRY) -> "Handmatig ingevoerd: geen oordeel"
                r.caveats.contains(Caveat.TREADMILL) -> "Loopband: geen oordeel"
                r.lapCount <= 1 -> "Geen rondes: geen oordeel"
                else -> "${sessionLabel(r.sessionType).replaceFirstChar { it.uppercase() }}: geen oordeel"
            }
        }
        val interval = r.interval
        val tempo = r.tempo
        return when (r.sessionType) {
            SessionType.INTERVAL -> {
                if (interval == null) return "Intervaltraining"
                val reps = repLabel(interval)
                when (r.level) {
                    RatingLevel.SOUND -> "$reps, gelijkmatig gelopen"
                    RatingLevel.MIXED -> "$reps, wisselend tempo"
                    RatingLevel.OFF -> when {
                        interval.paceFadeTone == RatingTone.BAD -> "$reps, tempo zakt weg"
                        interval.hrTrendTone == RatingTone.BAD -> "$reps, hartslag loopt op"
                        else -> "$reps, wisselend tempo"
                    }
                    RatingLevel.INSUFFICIENT -> if (interval.ladder) "Intervaltraining met ${interval.repCount} reps" else reps
                }
            }
            SessionType.TEMPO -> {
                if (tempo == null) return "Tempotraining"
                val block = "Tempoblok van ${km(tempo.meters)}"
                when {
                    r.level == RatingLevel.SOUND -> "$block, gelijkmatig"
                    r.level == RatingLevel.OFF && (tempo.halves.decouplingPct ?: 0.0) > TrainingAssessment.DECOUPLING_BAD_PCT ->
                        "$block, hartslag loopt sterk op"
                    r.level == RatingLevel.OFF -> "$block, tempo zakt weg"
                    r.level == RatingLevel.MIXED && (tempo.halves.decouplingPct ?: 0.0) > TrainingAssessment.DECOUPLING_ATTENTION_PCT ->
                        "$block, hartslag loopt op"
                    r.level == RatingLevel.MIXED -> "$block, tempo zakt wat weg"
                    else -> block
                }
            }
            SessionType.RACE -> {
                val race = r.race
                val fade = race?.halves?.fadePct
                when {
                    r.level == RatingLevel.SOUND -> "Wedstrijd, gelijkmatig gepacet"
                    fade != null && fade > 0 -> "Wedstrijd: tweede helft ${pct(fade, 0)} trager"
                    fade != null -> "Wedstrijd: tweede helft ${pct(abs(fade), 0)} sneller"
                    else -> "Wedstrijd van ${km(r.distanceMeters)}"
                }
            }
            SessionType.STEADY, SessionType.STRIDES -> {
                val steady = r.steady
                val base = "Duurloop van ${km(r.distanceMeters)}"
                when {
                    r.sessionType == SessionType.STRIDES -> "Duurloop met versnellingen"
                    r.level == RatingLevel.SOUND -> "$base, gelijkmatig"
                    r.level == RatingLevel.MIXED && (steady?.halves?.decouplingPct ?: 0.0) > TrainingAssessment.DECOUPLING_ATTENTION_PCT ->
                        "$base, hartslag loopt op"
                    r.level == RatingLevel.MIXED || r.level == RatingLevel.OFF -> "$base, wisselend tempo"
                    else -> base
                }
            }
            SessionType.WALK -> "Wandeling of gemengd: het gemiddelde tempo is te traag voor een hardloopsessie"
        }
    }

    private fun repLabel(i: TrainingAssessment.Interval): String {
        val size = when {
            i.timeBased && i.seconds != null -> Format.duration(i.seconds)
            i.distanceMeters != null -> meters(i.distanceMeters ?: 0.0)
            else -> "rep"
        }
        return "${i.repCount} × $size"
    }

    private fun sub(r: TrainingAssessment.Result): String {
        val goal = "De app kent het doel van deze training niet: of ze nuttig was voor je ontwikkeling hangt van je schema af."
        if (r.level == RatingLevel.INSUFFICIENT) {
            return "Daarom geeft de app geen oordeel: ${caveatReasons(r, limit = 2)}. $goal"
        }
        return when (r.sessionType) {
            SessionType.INTERVAL -> {
                val i = r.interval ?: return goal
                val cv = i.cvPct
                val typeText = "Dit is een training met ${i.type.label}."
                when (i.consistency) {
                    RatingTone.GOOD -> "De reps varieerden ${pct(cv ?: 0.0)} (variatiecoëfficiënt) rond ${pace(i.paceSecondsPerKm)} (${paceRange(i.paceMin, i.paceMax)}). $typeText Binnen ${pct(i.profile.cvGoodPct)} noemt de app ze gelijk. $goal"
                    RatingTone.ATTENTION -> "De reps varieerden ${pct(cv ?: 0.0)} (variatiecoëfficiënt) rond ${pace(i.paceSecondsPerKm)} (${paceRange(i.paceMin, i.paceMax)}). $typeText Dat is meer dan de ${pct(i.profile.cvGoodPct)} waarbinnen de app ze gelijk noemt. $goal"
                    RatingTone.BAD -> "De reps varieerden ${pct(cv ?: 0.0)} (variatiecoëfficiënt) rond ${pace(i.paceSecondsPerKm)} (${paceRange(i.paceMin, i.paceMax)}). $typeText Dat is zo groot dat de training niet meer als één gelijkmatige prikkel telt. $goal"
                    RatingTone.UNKNOWN -> "De app kan de spreiding tussen deze reps niet beoordelen: ${consistencyReason(r)}. $goal"
                }
            }
            SessionType.TEMPO -> {
                val t = r.tempo ?: return goal
                val dec = t.halves.decouplingPct
                val fade = t.halves.fadePct
                when {
                    dec != null && dec > TrainingAssessment.DECOUPLING_ATTENTION_PCT ->
                        "Je liep ${km(t.meters)} aan ${pace(t.paceSecondsPerKm)}, maar je efficiëntie daalde ${pct(dec)} tussen de helften. $goal"
                    fade != null && fade > TrainingAssessment.PACE_FADE_ATTENTION_PCT ->
                        "Je liep ${km(t.meters)} aan ${pace(t.paceSecondsPerKm)}; de tweede helft was ${pct(fade)} trager. $goal"
                    else -> "Je liep ${km(t.meters)} aan ${pace(t.paceSecondsPerKm)} met een gelijkmatig tempo en een stabiele hartslag. $goal"
                }
            }
            SessionType.RACE -> {
                val race = r.race
                val fade = race?.halves?.fadePct
                when {
                    fade == null -> "De app kon de twee helften van deze wedstrijd niet vergelijken. $goal"
                    fade > 0 -> "Eerste helft ${pace(race!!.firstHalfPace)}, tweede helft ${pace(race.secondHalfPace)}: ${pct(fade)} trager. $goal"
                    else -> "Eerste helft ${pace(race!!.firstHalfPace)}, tweede helft ${pace(race.secondHalfPace)}: ${pct(abs(fade))} sneller. $goal"
                }
            }
            SessionType.WALK -> "Wandelen en jog gemengd: geen oordeel over het tempo. $goal"
            SessionType.STEADY, SessionType.STRIDES -> {
                val s = r.steady
                val even = s?.evenness
                val dec = s?.halves?.decouplingPct
                when {
                    even == RatingTone.GOOD && dec != null && dec <= TrainingAssessment.DECOUPLING_ATTENTION_PCT ->
                        "Je tempo bleef gelijkmatig (${pct(s.spreadPct ?: 0.0)} spreiding) en je hartslag liep ${pct(abs(dec))} op tussen de helften. $goal"
                    even == RatingTone.ATTENTION || even == RatingTone.BAD ->
                        "Je tempo schommelde ${pct(s?.spreadPct ?: 0.0)} tussen de kilometers. Dat kan aan het terrein, de wind of je planning liggen. $goal"
                    dec != null && dec > TrainingAssessment.DECOUPLING_ATTENTION_PCT ->
                        "Je tempo bleef gelijk, maar je hartslag liep ${pct(dec)} op tussen de helften. $goal"
                    else -> "De app kon geen gelijkmatigheid of verval berekenen voor deze duurloop. $goal"
                }
            }
        }
    }

    private fun consistencyReason(r: TrainingAssessment.Result): String {
        val reason = r.interval?.reason
        return when {
            reason == IntervalAnalysis.Reason.MIXED_SIZES -> "er zijn te weinig reps van dezelfde lengte (onvolledige of gemengde reps)"
            reason == IntervalAnalysis.Reason.FEW_REPS -> "er zijn minder dan drie reps"
            reason == IntervalAnalysis.Reason.SHORT_REPS -> "de reps duren korter dan 60 seconden, waardoor GPS en hartslag te ruw zijn"
            reason == IntervalAnalysis.Reason.HILLY -> "het parcours is heuvelachtig, dus tempoverschillen komen uit het terrein"
            r.caveats.contains(Caveat.SHORT_REPS) -> "de reps duren korter dan 60 seconden, waardoor GPS en hartslag te ruw zijn"
            r.caveats.contains(Caveat.LADDER) -> "de reps hebben verschillende lengtes (ladder of piramide)"
            r.caveats.contains(Caveat.HILLY) -> "het parcours is heuvelachtig, dus tempoverschillen komen uit het terrein"
            r.caveats.contains(Caveat.FEW_REPS) -> "er zijn minder dan drie reps"
            else -> "er zijn te weinig bruikbare rondes"
        }
    }

    /** Short reason(s) why a verdict is missing, most important first. */
    private fun caveatReasons(r: TrainingAssessment.Result, limit: Int? = null): String {
        val priority = listOf(Caveat.MANUAL_ENTRY, Caveat.TREADMILL, Caveat.NO_LAPS, Caveat.NO_HR)
        val why = priority.mapNotNull { c -> if (r.caveats.contains(c)) caveatReason(c) else null }
            .ifEmpty { r.caveats.mapNotNull { caveatReason(it) } }
            .distinct()
            .let { if (limit == null) it else it.take(limit) }
        return if (why.isEmpty()) "de data is te beperkt" else why.joinToString("; ")
    }

    private fun caveatReason(c: Caveat): String? = when (c) {
        Caveat.NO_LAPS -> "er zijn geen rondes, dus de opbouw en het verval zijn niet te berekenen"
        Caveat.TREADMILL -> "op een loopband zijn tempo en afstand onbetrouwbaar"
        Caveat.MANUAL_ENTRY -> "de training is handmatig ingevoerd, zonder gemeten rondes of hartslag"
        Caveat.NO_HR -> "er is geen hartslag, dus de inspanning is niet van het tempo te scheiden"
        Caveat.VERY_SHORT -> "de training duurt korter dan 15 minuten"
        else -> null
    }

    // ---------------------------------------------------------------- points

    private fun intervalPoints(r: TrainingAssessment.Result): List<RatingPointView> {
        val i = r.interval ?: return emptyList()
        val recoveryUnit = when {
            i.recoveryLaps == 0 -> "geen pauze herkend"
            i.recoveryIsFloat -> "float, bewust matig"
            else -> "rustig"
        }
        val recoverySub = buildString {
            append("${pace(i.recoveryPace)} · $recoveryUnit")
            val trend = i.recoveryTrendSeconds
            if (i.recoveryVaries && trend != null) {
                append(" · pauzes ${signedSeconds(trend)} over de reps")
            }
        }
        return listOfNotNull(
            RatingPointView(
                "Variatie (CV)", i.cvPct?.let { pct(it) } ?: "-",
                if (i.cvPct != null) "${paceRange(i.paceMin, i.paceMax)} · ${i.type.label}" else consistencyReason(r),
                tone(i.consistency), estimate = true, tip = "gelijkmatigheid",
            ),
            RatingPointView(
                "Type interval", i.type.label,
                "CV-grens ${pct(i.profile.cvGoodPct)} · tempoverval vanaf ${pct(i.profile.paceFadeAttentionPct)}",
                Tone.NONE, estimate = true,
            ),
            RatingPointView("Reps", repLabel(i), "gemiddeld ${pace(i.paceSecondsPerKm)}", Tone.NONE),
            RatingPointView(
                "Tempoverval", i.paceFadePct?.let { signedPct(it) } ?: "-",
                "over alle vergelijkbare reps; positief = trager", tone(i.paceFadeTone), estimate = true,
            ),
            RatingPointView(
                "Hartslagverloop", i.hrTrendBpm?.let { signedBpm(it) } ?: "-",
                if (!i.profile.judgeHrTrend) "niet beoordeeld bij korte reps: de hartslag loopt achter"
                else "over alle reps; positief = hoger",
                tone(i.hrTrendTone), estimate = true, tip = "max-hartslag",
            ),
            RatingPointView(
                "Hartslag", i.avgHr?.let { "${Format.hr(it, unit = false)} bpm" } ?: "geen HR",
                hrSub(i.avgHr, i.maxHr, r.maxHrEstimate), Tone.NONE, tip = "max-hartslag",
            ),
            RatingPointView(
                "Herstel", if (i.recoveryLaps == 0) "-" else (i.recoverySeconds?.let { Format.duration(it) } ?: meters(i.recoveryMeters ?: 0.0)),
                if (i.recoveryLaps == 0) "geen herstelronde herkend" else recoverySub,
                tone(i.recoveryTone), estimate = true, tip = "herstel",
            ),
            RatingPointView(
                "Opbouw", if (i.warmupMeters > 0) "${km(i.warmupMeters)} in" else "geen warming-up",
                if (i.cooldownMeters > 0) "${km(i.cooldownMeters)} uit" else "geen cooling-down herkend",
                Tone.NONE, estimate = true,
            ),
        )
    }

    private fun tempoPoints(r: TrainingAssessment.Result): List<RatingPointView> {
        val t = r.tempo ?: return emptyList()
        val fade = t.halves.fadePct
        return listOfNotNull(
            RatingPointView(
                "Gelijkmatigheid", fade?.let { pct(abs(it)) } ?: "-",
                if (fade != null) "${Format.paceFromSeconds(t.halves.firstPace, unit = false)} → ${pace(t.halves.secondPace)}" else "te weinig rondes",
                if (fade == null) Tone.NONE else if (abs(fade) <= TrainingAssessment.PACE_FADE_ATTENTION_PCT) Tone.GOOD else Tone.UNCERTAIN,
                estimate = true, tip = "gelijkmatigheid",
            ),
            RatingPointView(
                "Tempoblok", km(t.meters), "${Format.duration(t.seconds)} · ${pace(t.paceSecondsPerKm)}", Tone.NONE,
            ),
            RatingPointView(
                "Hartslag", t.avgHr?.let { "${Format.hr(it, unit = false)} bpm" } ?: "geen HR",
                hrSub(t.avgHr, null, r.maxHrEstimate) + (t.halves.hrDriftBpm?.let { " · ${signedBpm(it)} tussen de helften" } ?: ""),
                Tone.NONE, tip = "max-hartslag",
            ),
            RatingPointView(
                "Ontkoppeling", t.halves.decouplingPct?.let { pct(it) } ?: "-",
                decouplingSub(t.halves),
                tone(decouplingTone(t.halves)), estimate = true, tip = "ontkoppeling",
            ),
            RatingPointView(
                "Opbouw", if (t.warmupMeters > 0) "${km(t.warmupMeters)} in" else "geen warming-up",
                if (t.cooldownMeters > 0) "${km(t.cooldownMeters)} uit" else "geen cooling-down herkend",
                Tone.NONE, estimate = true,
            ),
        )
    }

    private fun steadyPoints(r: TrainingAssessment.Result): List<RatingPointView> {
        val s = r.steady ?: return emptyList()
        return listOfNotNull(
            RatingPointView(
                "Gelijkmatigheid", s.spreadPct?.let { pct(it) } ?: "-",
                if (s.spreadPct != null) "${paceRange(s.paceMin, s.paceMax)}" else "te weinig rondes",
                tone(s.evenness), estimate = true, tip = "gelijkmatigheid",
            ),
            RatingPointView(
                "Tempo", pace(r.paceSecondsPerKm), "${km(r.distanceMeters)} in ${Format.duration(r.movingSeconds)}", Tone.NONE,
            ),
            RatingPointView(
                "Hartslag", r.avgHr?.let { "${Format.hr(it, unit = false)} bpm" } ?: "geen HR",
                hrSub(r.avgHr, r.maxHr, r.maxHrEstimate), Tone.NONE, tip = "max-hartslag",
            ),
            RatingPointView(
                "Ontkoppeling", s.halves.decouplingPct?.let { pct(it) } ?: "-",
                decouplingSub(s.halves),
                tone(decouplingTone(s.halves)), estimate = true, tip = "ontkoppeling",
            ),
            RatingPointView(
                "Terrein", Format.decimal(r.elevationPerKm, 0, unit = "m/km"),
                TerrainClass.of(r.elevationPerKm).text, Tone.NONE,
            ),
        )
    }

    private fun racePoints(r: TrainingAssessment.Result): List<RatingPointView> {
        val race = r.race ?: return emptyList()
        val fade = race.halves.fadePct
        return listOfNotNull(
            RatingPointView("Eerste helft", "${pace(race.firstHalfPace)}", null, Tone.NONE),
            RatingPointView("Tweede helft", "${pace(race.secondHalfPace)}", null, Tone.NONE),
            RatingPointView(
                "Verschil", fade?.let { signedPct(it) } ?: "-",
                "positief = tweede helft trager", tone(race.pacing), estimate = true, tip = "pacing",
            ),
            RatingPointView(
                "Hartslag", r.avgHr?.let { "${Format.hr(it, unit = false)} bpm" } ?: "geen HR",
                hrSub(r.avgHr, r.maxHr, r.maxHrEstimate), Tone.NONE, tip = "max-hartslag",
            ),
        )
    }

    private fun decouplingTone(h: TrainingAssessment.Halves): RatingTone {
        val d = h.decouplingPct
        return when {
            d == null || !h.comparable -> RatingTone.UNKNOWN
            d > TrainingAssessment.DECOUPLING_BAD_PCT -> RatingTone.BAD
            d > TrainingAssessment.DECOUPLING_ATTENTION_PCT -> RatingTone.ATTENTION
            else -> RatingTone.GOOD
        }
    }

    private fun decouplingSub(h: TrainingAssessment.Halves): String {
        val d = h.decouplingPct
        return when {
            d == null -> "niet te berekenen"
            !h.comparable -> "tempo verschilde te veel tussen de helften"
            d > TrainingAssessment.DECOUPLING_BAD_PCT -> "boven de vuistregel van 10 %"
            d > TrainingAssessment.DECOUPLING_ATTENTION_PCT -> "boven de vuistregel van 5 %"
            else -> "onder de vuistregel van 5 %"
        }
    }

    private fun hrSub(avg: Double?, max: Double?, maxEstimate: Int?): String {
        if (avg == null) return "geen hartslagband"
        val parts = mutableListOf<String>()
        if (max != null) parts += "max ${Format.hr(max, unit = false)}"
        if (maxEstimate != null) parts += "${Format.percent(avg / maxEstimate * 100, 0)} van je geschatte max (${maxEstimate})"
        else parts += "geen betrouwbare max-HR-schatting"
        return parts.joinToString(" · ")
    }

    private fun signedBpm(v: Double) = Format.decimal(v, 0, signed = true, unit = "bpm")
    private fun signedSeconds(v: Double) = Format.decimal(v, 0, signed = true, unit = "s")

    private fun repNote(i: TrainingAssessment.Interval): String = buildString {
        append("De app herkent ${i.repCount} reps")
        if (i.timeBased) append(" op tijd") else i.distanceMeters?.let { append(" van ${meters(it)}") }
        if (i.recoveryIsFloat) append(" met floats ertussen (cruise-interval)")
        if (i.excludedReps > 0) append("; ${i.comparableRepCount} daarvan zijn vergelijkbaar en tellen mee in de cijfers")
        append(". De rol van elke ronde is een automatische herkenning; de volledige rondes staan op de trainingspagina.")
    }

    // ---------------------------------------------------------------- automatic analysis

    private fun analysisPoints(r: TrainingAssessment.Result): List<RatingPointView> {
        val plan = r.plan
        val execution = when {
            plan == null -> RatingPointView(
                "Uitvoering", "geen plan",
                "Vul je weekplanning in om de uitvoering aan je doel te toetsen.", Tone.NONE,
            )
            plan.paceVerdict != PlanPaceVerdict.NO_TARGET && plan.hasPaceBand &&
                plan.paceVerdict == PlanPaceVerdict.ON_PLAN -> RatingPointView(
                "Uitvoering", "binnen plan",
                "plan ${planPace(plan)} · gelopen ${pace(plan.judgedPaceSecondsPerKm)}",
                Tone.GOOD,
            )
            plan.paceVerdict != PlanPaceVerdict.NO_TARGET && plan.paceDeltaPct != null -> RatingPointView(
                "Uitvoering",
                if (abs(plan.paceDeltaPct!!) < 0.05) "precies op plan" else signedPct(plan.paceDeltaPct!!),
                "plan ${planPace(plan)} · gelopen ${pace(plan.judgedPaceSecondsPerKm)}",
                tone(plan.paceTone),
            )
            else -> RatingPointView(
                "Uitvoering", plan.plannedKind.label.lowercase(),
                if (plan.kindMatches == false) "de app herkent ${sessionLabel(plan.actualType)}" else "geen doeltempo ingevuld",
                when (plan.kindMatches) {
                    true -> Tone.GOOD
                    false -> Tone.UNCERTAIN
                    null -> Tone.NONE
                },
            )
        }

        val intensity = when (plan?.intensity ?: IntensityVerdict.UNKNOWN) {
            IntensityVerdict.HEAVIER -> RatingPointView(
                "Intensiteit", "zwaarder",
                intensitySub(plan!!),
                Tone.UNCERTAIN,
            )
            IntensityVerdict.AS_PLANNED -> RatingPointView(
                "Intensiteit", "zoals gepland",
                intensitySub(plan!!),
                Tone.GOOD,
            )
            IntensityVerdict.LIGHTER -> RatingPointView(
                "Intensiteit", "lichter",
                intensitySub(plan!!),
                Tone.NONE,
            )
            IntensityVerdict.UNKNOWN -> RatingPointView(
                "Intensiteit", "-",
                "geen plan of vergelijkbare trainingen om de inspanning aan te toetsen", Tone.NONE,
            )
        }

        val i = r.interval
        val intervals = if (i != null) {
            RatingPointView(
                "Intervallen", i.cvPct?.let { pct(it) } ?: "-",
                if (i.cvPct != null) "${paceRange(i.paceMin, i.paceMax)} · ${i.type.label}" else consistencyReason(r),
                tone(i.consistency), estimate = true, tip = "gelijkmatigheid",
            )
        } else {
            RatingPointView("Intervallen", "n.v.t.", "geen intervaltraining herkend", Tone.NONE)
        }

        val fatigue = when {
            i?.paceFadePct != null -> RatingPointView(
                "Vermoeidheid", signedPct(i.paceFadePct!!),
                if (i.paceFadePct!! > 0) "tempo zakte weg over de reps" else "tempo werd sneller over de reps",
                tone(i.paceFadeTone), estimate = true, tip = "gelijkmatigheid",
            )
            r.tempo?.halves?.decouplingPct != null -> RatingPointView(
                "Vermoeidheid", pct(r.tempo!!.halves.decouplingPct!!),
                "efficiëntieverlies tussen de helften van het tempoblok",
                tone(decouplingTone(r.tempo!!.halves)), estimate = true, tip = "ontkoppeling",
            )
            r.steady?.halves?.decouplingPct != null -> RatingPointView(
                "Vermoeidheid", pct(r.steady!!.halves.decouplingPct!!),
                if (r.steady!!.halves.comparable) "efficiëntieverlies tussen de helften" else "tempo verschilde te veel tussen de helften",
                tone(decouplingTone(r.steady!!.halves)), estimate = true, tip = "ontkoppeling",
            )
            else -> RatingPointView("Vermoeidheid", "-", "te weinig data voor een verval", Tone.NONE)
        }

        val ef = r.efficiency
        val efficiency = if (ef?.changePct != null) {
            RatingPointView(
                "Efficiëntie", signedPct(ef.changePct!!),
                "${f(ef.metersPerHeartbeat, 2)} m per hartslag · mediaan van ${ef.matches} vergelijkbare trainingen",
                tone(ef.tone), estimate = true, tip = "efficientie",
            )
        } else {
            RatingPointView(
                "Efficiëntie", "-",
                efficiencyReason(ef), Tone.NONE, estimate = true, tip = "efficientie",
            )
        }

        val morning = r.morning
        val recovery = if (morning != null && morning.hasData) {
            RatingPointView(
                "Herstel", "${morning.deviating} van ${morning.judged}",
                "waarden buiten je eigen norm · ${morningLabel(morning.verdict).lowercase()}",
                if (morning.deviating > 0) Tone.UNCERTAIN else Tone.NONE,
                tip = "ochtend",
            )
        } else {
            RatingPointView("Herstel", "-", "geen Garmin-meting van de volgende ochtend", Tone.NONE, tip = "ochtend")
        }

        return listOf(execution, intensity, intervals, fatigue, efficiency, recovery)
    }

    private fun intensitySub(plan: TrainingAssessment.PlanComparison): String {
        val hr = plan.comparableHr
        val hrDelta = plan.hrDeltaBpm
        val paceDelta = plan.paceDeltaPct
        return when {
            hr != null && hrDelta != null ->
                "gem. HR ${Format.hr(hr + hrDelta, unit = false)} tegenover ${Format.hr(hr, unit = false)} bij ${plan.comparableRuns} vergelijkbare trainingen"
            paceDelta != null && plan.targetPaceSecondsPerKm != null ->
                "tempo ${signedPct(paceDelta)} tegenover je doeltempo"
            else -> "geen vergelijkbare trainingen met hartslag"
        }
    }

    private fun efficiencyReason(ef: EfficiencyComparison.Result?): String = when (ef?.reason) {
        EfficiencyComparison.Reason.NOT_ENOUGH_HISTORY -> "te weinig eerdere trainingen in de laatste 180 dagen"
        EfficiencyComparison.Reason.NOT_ENOUGH_MATCHES -> "te weinig vergelijkbare trainingen (${ef.matches} van minstens ${EfficiencyComparison.MIN_MATCHES})"
        EfficiencyComparison.Reason.NO_HR -> "geen hartslag, dus geen efficiëntie te berekenen"
        else -> "geen vergelijkbare trainingen met hartslag"
    }

    private fun planView(activity: Activity, r: TrainingAssessment.Result): PlanCompareView {
        val plan = r.plan
        val weekUrl = "/plan?week=" + ActivityTime.localDate(activity).with(java.time.DayOfWeek.MONDAY)
        if (plan == null) {
            return PlanCompareView(
                hasPlan = false,
                headline = "Geen plan voor deze dag",
                tone = Tone.NONE,
                tiles = emptyList(),
                lines = listOf(
                    "De app kan je uitvoering alleen aan een plan toetsen als je op deze dag iets gepland hebt. " +
                        "Bij intervallen en tempo's kun je in de weekplanning ook de opbouw en het tempo per herhaling invullen; " +
                        "die vergelijkt de app dan met je rondes.",
                    "Een plan is een voornemen, geen opdracht; je mag er altijd van afwijken.",
                ),
                weekUrl = weekUrl,
            )
        }
        val plannedKm = plan.plannedDistanceKm?.let { km(it * 1000) } ?: "geen afstand"
        val actualKm = km(r.distanceMeters)
        val target = planPace(plan)
        val judged = plan.judgedPaceSecondsPerKm
        val paceTile = if (target != null && judged != null) {
            RatingPointView(
                "Tempo", "$target → ${pace(judged)}",
                when {
                    plan.paceVerdict == PlanPaceVerdict.ON_PLAN && plan.hasPaceBand -> "binnen de band die je plande"
                    plan.paceDeltaSeconds != null && abs(plan.paceDeltaSeconds!!) < 1 -> "geen verschil"
                    plan.paceDeltaPct == null -> "geen verschil"
                    else -> "verschil ${signedPct(plan.paceDeltaPct!!)}"
                },
                tone(plan.paceTone),
            )
        } else {
            RatingPointView(
                "Tempo", "geen doeltempo",
                "vul een tempo in bij je weekplanning om de uitvoering aan het tempo te toetsen", Tone.NONE,
            )
        }
        val distanceTile = RatingPointView(
            "Afstand", "$plannedKm → $actualKm",
            when {
                plan.distanceDeltaPct != null ->
                    if (abs(plan.distanceDeltaPct!!) < 0.5) "geen verschil" else "verschil ${signedPct(plan.distanceDeltaPct!!)}"
                plan.distanceFromReps -> "je plande alleen de herhalingen, niet de hele training"
                else -> "geen afstand gepland"
            },
            if (plan.distanceDeltaPct == null) Tone.NONE else if (abs(plan.distanceDeltaPct!!) <= 10) Tone.GOOD else Tone.UNCERTAIN,
        )
        val typeTile = RatingPointView(
            "Type", "${plan.plannedKind.label} → ${shortSession(plan.actualType)}",
            when (plan.kindMatches) {
                true -> "dezelfde soort training"
                false -> "de app herkent een andere training"
                null -> "niet te vergelijken"
            },
            when (plan.kindMatches) {
                true -> Tone.GOOD
                false -> Tone.UNCERTAIN
                null -> Tone.NONE
            },
        )
        val repsTile = plan.reps?.let { repsView(it) }
        val repRows = plan.reps?.rows.orEmpty().map { repRowView(it) }
        val severe = plan.paceVerdict == PlanPaceVerdict.OFF || plan.kindMatches == false
        val okay = plan.paceVerdict == PlanPaceVerdict.ON_PLAN && plan.kindMatches != false
        val headline = when {
            plan.kindMatches == false -> "Andere training dan gepland"
            plan.paceVerdict == PlanPaceVerdict.OFF -> "Wijkt af van je plan"
            plan.paceVerdict == PlanPaceVerdict.SLIGHTLY_OFF -> "Week licht af van je plan"
            plan.paceVerdict == PlanPaceVerdict.ON_PLAN -> "Dicht bij je plan"
            else -> "Type klopt, tempo niet te toetsen"
        }
        val tone = when {
            severe -> Tone.UNCERTAIN
            okay -> Tone.GOOD
            else -> Tone.NONE
        }
        val lines = buildList {
            if (plan.plannedKind.isRest) {
                add("Je had een rustdag gepland, maar de app ziet wel een training. Dat is geen fout: een plan is een voornemen.")
            }
            if (plan.kindMatches == false && !plan.plannedKind.isRest) {
                add("Je plan zei ${plan.plannedKind.label.lowercase()}, de app herkent ${sessionLabel(plan.actualType)}. " +
                    "De herkenning komt uit je rondes, dus bij heuvels of korte reps kan ze fout zijn.")
            }
            val delta = plan.paceDeltaPct
            if (delta != null && judged != null) {
                val band = plan.hasPaceBand
                add(
                    when {
                        band && plan.paceVerdict == PlanPaceVerdict.ON_PLAN ->
                            "Je liep ${pace(judged)} en bleef daarmee binnen je band van ${planPace(plan)}."
                        band ->
                            "Je liep ${pace(judged)}, buiten je band van ${planPace(plan)}: " +
                                (if (delta > 0) "${pct(delta)} trager dan de langzame kant." else "${pct(abs(delta))} sneller dan de snelle kant.")
                        else ->
                            "Je liep ${pace(judged)} tegenover een doeltempo van ${planPace(plan)}: " +
                                if (delta > 0) "${pct(delta)} trager." else "${pct(abs(delta))} sneller."
                    },
                )
            } else if (target == null) {
                add("Er stond geen tempo in je plan. Vul dat in bij je weekplanning om de uitvoering aan het tempo te toetsen.")
            }
            val reps = plan.reps
            if (reps != null && reps.actualReps != null && reps.repCountMatches == false) {
                add("Je plande ${reps.plannedReps} herhalingen, de app herkent er ${reps.actualReps}. " +
                    "Bij heuvels, korte reps of een andere indeling kan de herkenning afwijken.")
            }
            if (reps != null && reps.compared > 0) {
                add("${reps.withinBand} van de ${reps.compared} herhalingen met een gepland tempo liep je binnen je band.")
            }
            if (reps != null && reps.recoveryDeltaSeconds != null && abs(reps.recoveryDeltaSeconds!!) >= 15) {
                add("Je pauzes duurden gemiddeld ${seconds(reps.actualRecoverySeconds!!)}, gepland was ${seconds(reps.plannedRecoverySeconds!!)}.")
            }
            if (plan.intensity == IntensityVerdict.HEAVIER) {
                add("De inspanning lag hoger dan gepland. " + intensitySub(plan) + ".")
            } else if (plan.intensity == IntensityVerdict.LIGHTER) {
                add("De inspanning lag lager dan gepland. " + intensitySub(plan) + ".")
            }
            val interval = r.interval
            if (interval?.fadeExplainedByRecovery == true && interval.paceFadePct != null && interval.paceFadePct!! > 0) {
                add("De pauzes tussen de reps werden korter, dus een deel van het tempoverval komt daarvandaan.")
            }
            if (r.caveats.contains(Caveat.HILLY)) {
                add("Het parcours was heuvelachtig: een deel van het tempoverschil komt uit het terrein, niet uit je inspanning.")
            }
            if (r.morning?.hasData == true && r.morning!!.deviating > 0) {
                add("De ochtend na de training weken ${r.morning!!.deviating} van ${r.morning!!.judged} herstelwaarden af van je eigen norm. " +
                    "Dat kan met de training te maken hebben, maar ook met slaap, stress of het weer.")
            }
            if (plan.plannedKind.isRest || plan.kindMatches == false) add("Wat de app hier niet kan beoordelen: je doel, je gevoel (RPE), het weer en je schema.")
        }
        return PlanCompareView(
            hasPlan = true,
            headline = headline,
            tone = tone,
            tiles = listOfNotNull(typeTile, distanceTile, paceTile, repsTile),
            lines = lines,
            weekUrl = weekUrl,
            structure = plan.plannedStructure,
            repRows = repRows,
        )
    }

    /** The planned repetitions next to what the lap analysis recognised, as one tile. */
    private fun repsView(reps: TrainingAssessment.RepComparison): RatingPointView {
        val planned = "${reps.plannedReps} herhalingen · ${km(reps.plannedTotalMeters)}"
        val actual = reps.actualReps?.let { "$it herkend" + (reps.actualTotalMeters?.let { m -> " · ${km(m)}" } ?: "") }
        val tone = when {
            actual == null -> Tone.NONE
            reps.repCountMatches == false -> Tone.UNCERTAIN
            reps.totalDeltaPct != null && abs(reps.totalDeltaPct!!) > 10 -> Tone.UNCERTAIN
            reps.compared > 0 && reps.withinBand < reps.compared -> Tone.UNCERTAIN
            reps.repCountMatches == true -> Tone.GOOD
            else -> Tone.NONE
        }
        val sub = when {
            actual == null -> "geen herhalingen in de rondes herkend"
            reps.compared > 0 -> "$actual · ${reps.withinBand} van ${reps.compared} binnen je tempo"
            else -> actual
        }
        return RatingPointView("Opbouw", planned, sub, tone)
    }

    private fun repRowView(row: TrainingAssessment.RepRow): PlanRepRowView {
        val planned = meters(row.plannedMeters)
        val plannedPace = PlanDescription.paceRange(row.paceFastSecondsPerKm, row.paceSlowSecondsPerKm)?.let { "$it/km" } ?: "-"
        val actual = row.actualMeters?.let { meters(it) } ?: "niet herkend"
        val actualPace = row.actualPaceSecondsPerKm?.let { pace(it) } ?: "-"
        val delta = row.deltaSeconds
        val verdict = when {
            row.actualMeters == null -> "niet gevonden in je rondes"
            delta == null -> "geen tempo gepland"
            delta == 0.0 -> "binnen je tempo"
            delta < 0 -> "${abs(delta).roundToInt()} s/km te snel"
            else -> "${delta.roundToInt()} s/km te traag"
        }
        val tone = when {
            row.actualMeters == null -> Tone.UNCERTAIN
            delta == null -> Tone.NONE
            delta == 0.0 -> Tone.GOOD
            abs(delta) <= TrainingAssessment.PLAN_PACE_ATTENTION_SECONDS -> Tone.NONE
            else -> Tone.UNCERTAIN
        }
        return PlanRepRowView(row.number, planned, plannedPace, actual, actualPace, verdict, tone)
    }

    private fun seconds(value: Double): String = PlanDescription.duration(value.roundToInt())

    /** "4:00–4:20/km" or "4:10/km", null when the plan had no pace. */
    private fun planPace(plan: TrainingAssessment.PlanComparison): String? {
        val fast = plan.paceFastSecondsPerKm
        val slow = plan.paceSlowSecondsPerKm
        return when {
            fast == null && slow == null -> null
            fast != null && slow != null && fast < slow ->
                "${Format.paceFromSeconds(fast, unit = false)}–${pace(slow)}"
            else -> pace(fast ?: slow)
        }
    }

    private fun morningView(r: TrainingAssessment.Result): MorningView {
        val m = r.morning
        if (m == null || !m.hasData) {
            return MorningView(
                hasData = false,
                headline = "Geen herstelmeting van de volgende ochtend",
                tone = Tone.NONE,
                tiles = emptyList(),
                note = "De app leest HRV, rusthartslag, slaapduur en Body Battery bij het opstaan uit Garmin. " +
                    "Zonder die metingen zegt ze niets over je herstel.",
            )
        }
        val tiles = m.metrics.map { metric ->
            val band = metric.band
            RatingPointView(
                metric.metric.label,
                metricValue(metric),
                metricSub(metric),
                if (band == null || band == DeviationBand.WITHIN) Tone.NONE else Tone.UNCERTAIN,
            )
        }
        val tone = if (m.deviating > 0) Tone.UNCERTAIN else Tone.NONE
        return MorningView(
            hasData = true,
            headline = morningLabel(m.verdict),
            tone = tone,
            tiles = tiles,
            note = "Eén ochtend is geen bewijs: slaap, stress, het weer en een toevallig slechte nacht spelen mee. " +
                "De app zegt alleen hoe ver de waarden van je eigen norm lagen, niet wat de oorzaak is. " +
                "Kleur betekent hier afstand tot je norm, niet goed of slecht.",
        )
    }

    private fun morningLabel(verdict: MorningVerdict): String = when (verdict) {
        MorningVerdict.WITHIN -> "Binnen je eigen norm"
        MorningVerdict.SINGLE -> "Eén waarde wijkt af"
        MorningVerdict.MULTIPLE -> "Meerdere waarden wijken af"
        MorningVerdict.UNKNOWN -> "Onvoldoende metingen"
    }

    private fun metricValue(metric: com.running.load.MorningMetric): String = when (metric.metric) {
        ResponseMetric.HRV -> metric.value?.let { "${f(it, 0)} ms" } ?: "-"
        ResponseMetric.RESTING_HR -> metric.value?.let { "${f(it, 0)} bpm" } ?: "-"
        ResponseMetric.SLEEP -> metric.value?.let { clockDuration(it) } ?: "-"
        ResponseMetric.BODY_BATTERY -> metric.value?.let { "${f(it, 0)} punten" } ?: "-"
    }

    /** "5:50 u", the shape the recovery page uses for a night, instead of a raw h:mm:ss. */
    private fun clockDuration(minutes: Double): String {
        val m = kotlin.math.round(minutes).toInt()
        return "${m / 60}:${(m % 60).toString().padStart(2, '0')} u"
    }

    private fun metricSub(metric: com.running.load.MorningMetric): String {
        val parts = mutableListOf<String>()
        metric.median?.let {
            parts += when (metric.metric) {
                ResponseMetric.HRV -> "eigen mediaan ${f(it, 0)} ms"
                ResponseMetric.RESTING_HR -> "eigen mediaan ${f(it, 0)} bpm"
                ResponseMetric.SLEEP -> "eigen mediaan ${clockDuration(it)}"
                ResponseMetric.BODY_BATTERY -> "eigen mediaan ${f(it, 0)} punten"
            }
        }
        metric.diff?.let {
            parts += when (metric.metric) {
                ResponseMetric.HRV -> "verschil ${signed(it, "ms")}"
                ResponseMetric.RESTING_HR -> "verschil ${signed(it, "bpm")}"
                ResponseMetric.SLEEP -> "verschil ${signed(it, "min")}"
                ResponseMetric.BODY_BATTERY -> "verschil ${signed(it, "punten")}"
            }
        }
        if (metric.metric == ResponseMetric.HRV && metric.basis != null) {
            when (metric.basis) {
                HrvBasis.GARMIN_RANGE -> parts += "Garmin-band"
                HrvBasis.OWN_NORM -> parts += "eigen norm"
                null -> {}
            }
        }
        return if (parts.isEmpty()) "geen norm" else parts.joinToString(" · ")
    }

    private fun signed(value: Double, unit: String) = Format.decimal(value, 0, signed = true, unit = unit)

    // ---------------------------------------------------------------- load

    private fun load(r: TrainingAssessment.Result): RatingLoad {
        val l = r.load
        val avg7 = l.kmAverage7
        val change = l.changePct
        val tiles = buildList {
            add(
                RatingPointView(
                    "Laatste 7 dagen", "${f(l.kmLast7)} km",
                    if (avg7 != null) "gem. ${f(avg7)} km per 7 dagen in de 4 weken ervoor (${signedPct(change ?: 0.0)})"
                    else "geen eerdere runs om mee te vergelijken",
                    Tone.NONE,
                ),
            )
            add(
                RatingPointView(
                    "Runs", "${l.runsLast7}",
                    if (l.hardSessions7 == 0) "geen zware sessie" else "waarvan ${l.hardSessions7} zware ${if (l.hardSessions7 == 1) "sessie" else "sessies"}",
                    Tone.NONE,
                ),
            )
            add(
                RatingPointView(
                    "Langste run", l.longestKm28?.let { "${f(it)} km" } ?: "-",
                    "in de 28 dagen tot deze training", Tone.NONE,
                ),
            )
            add(
                RatingPointView(
                    "Vorige zware sessie",
                    when (val d = l.daysSinceHard) {
                        null -> "geen in 35 dagen"
                        0L -> "zelfde dag"
                        1L -> "1 dag ervoor"
                        else -> "$d dagen ervoor"
                    },
                    "interval, tempo of wedstrijd", Tone.NONE,
                ),
            )
        }
        val lines = buildList {
            if (change != null) {
                add(
                    "Je laatste 7 dagen waren ${pct(abs(change))} ${if (change >= 0) "meer" else "minder"} kilometers dan je gemiddelde van de 4 weken ervoor. " +
                        "Dat is een beschrijving, geen oordeel: de app kent je schema niet.",
                )
            } else {
                add("Er zijn te weinig eerdere runs om je weekvolume mee te vergelijken.")
            }
            if (l.hardSessions7 > 1) {
                add("Deze training is je ${ordinal(l.hardSessions7)} zware sessie in 7 dagen (interval, tempo of wedstrijd).")
            }
            val daysSince = l.daysSinceAnyRun
            if (daysSince != null) {
                add("Tussen deze training en je vorige run zat ${if (daysSince == 0L) "geen dag" else Format.plural(daysSince, "dag", "dagen")}.")
            }
        }
        return RatingLoad(tiles, lines)
    }

    private fun ordinal(n: Int) = when (n) {
        1 -> "1e"
        2 -> "2e"
        3 -> "3e"
        4 -> "4e"
        5 -> "5e"
        6 -> "6e"
        7 -> "7e"
        8 -> "8e"
        9 -> "9e"
        else -> "${n}e"
    }

    // ---------------------------------------------------------------- conclusion and method

    private fun conclusion(r: TrainingAssessment.Result): List<String> {
        if (r.level == RatingLevel.INSUFFICIENT) {
            return listOf(
                "De app geeft geen oordeel over deze training: de gegevens die daarvoor nodig zijn, ontbreken. " +
                    "De lijst onder deze kaart zegt precies welke.",
                "Wat de app niet kan beoordelen: je doel, je gevoel (RPE), het weer, je slaap, pijn of klachten, je schoenen en je voeding. Die staan niet in de data.",
            )
        }
        val lines = mutableListOf<String>()
        when (r.sessionType) {
            SessionType.INTERVAL -> {
                val i = r.interval ?: return emptyList()
                val comparableText = if (i.excludedReps > 0) {
                    " De app vergeleek ${i.comparableRepCount} van de ${i.repCount} reps: onvolledige of andersoortige reps tellen niet mee."
                } else {
                    ""
                }
                lines += when (i.consistency) {
                    RatingTone.GOOD -> "De ${i.comparableRepCount} reps varieerden ${pct(i.cvPct ?: 0.0)} (variatiecoëfficiënt) rond ${pace(i.paceSecondsPerKm)}. Voor ${i.type.label} noemt de app ze gelijk tot ${pct(i.profile.cvGoodPct)}.$comparableText"
                    RatingTone.ATTENTION -> "De reps varieerden ${pct(i.cvPct ?: 0.0)} (variatiecoëfficiënt). Dat is meer dan de ${pct(i.profile.cvGoodPct)} waarbinnen de app ${i.type.label} gelijk noemt, maar minder dan de ${pct(i.profile.cvAttentionPct)} waarboven ze wisselend heten.$comparableText"
                    RatingTone.BAD -> "De reps varieerden ${pct(i.cvPct ?: 0.0)} (variatiecoëfficiënt). Zo groot is het verschil dat de training niet meer als één gelijkmatige prikkel telt.$comparableText"
                    RatingTone.UNKNOWN -> "Over de spreiding tussen de reps geeft de app geen oordeel: ${consistencyReason(r)}."
                }
                val fade = i.paceFadePct
                if (fade != null && abs(fade) > i.profile.paceFadeAttentionPct) {
                    lines += if (fade > 0) {
                        "Het tempo zakte over de reeks reps ${pct(fade)} weg (trend over alle vergelijkbare reps, niet alleen de eerste tegenover de laatste)." +
                            if (i.fadeExplainedByRecovery) " De pauzes werden tegelijk korter, dus dat verklaart een deel van het verval." else ""
                    } else {
                        "Het tempo werd over de reeks reps ${pct(abs(fade))} sneller: je bouwde de training op."
                    }
                }
                val hr = i.hrTrendBpm
                if (hr != null && i.hrTrendTone != RatingTone.UNKNOWN && hr > i.profile.hrRiseAttentionBpm) {
                    lines += "Je hartslag liep over de reps ${signedBpm(hr)} op. Dat is een ander signaal dan een tempoverval: het tempo kan gelijk blijven terwijl de inspanning oploopt." +
                        if (i.hrTrendTone == RatingTone.BAD) " De stijging is groot genoeg om als aandachtspunt te tellen." else ""
                }
                if (i.recoveryLaps > 0) {
                    val trend = i.recoveryTrendSeconds
                    val varies = if (i.recoveryVaries && trend != null) {
                        " De pauzes verschilden wel: ${signedSeconds(trend)} over de reeks."
                    } else {
                        ""
                    }
                    lines += if (i.recoveryIsFloat) {
                        "Tussen de reps liep je ${km(i.recoveryMeters ?: 0.0)} aan ${pace(i.recoveryPace)}: dat is een float (matig tempo) en geen volledige rust. Dat hoort bij cruise-intervallen." + varies
                    } else {
                        "Tussen de reps zat gemiddeld ${Format.duration(i.recoverySeconds)} aan ${pace(i.recoveryPace)}, dus duidelijk rustiger dan de reps." + varies
                    }
                } else {
                    lines += "De app herkent geen aparte herstelrondes tussen de reps. Zonder pauzes is dit eerder een aaneengesloten snelle blok dan een intervaltraining."
                }
                if (i.avgHr != null) {
                    lines += "Je hartslag in de reps was gemiddeld ${Format.hr(i.avgHr, unit = false)} bpm" +
                        (i.maxHr?.let { ", met uitschieters tot ${Format.hr(it, unit = false)} bpm" } ?: "") +
                        ". Bij korte reps loopt de hartslag achter op de inspanning, dus dat cijfer is een onderschatting van de piekinspanning."
                } else {
                    lines += "Zonder hartslag kan de app de inspanning niet los van het tempo beoordelen."
                }
            }
            SessionType.TEMPO -> {
                val t = r.tempo ?: return emptyList()
                val fade = t.halves.fadePct
                lines += "Je tempoblok was ${km(t.meters)} aan gemiddeld ${pace(t.paceSecondsPerKm)}." +
                    (fade?.let { " De tweede helft was ${pct(abs(it))} ${if (it > 0) "trager" else "sneller"}." } ?: "")
                val dec = t.halves.decouplingPct
                if (dec != null && t.halves.comparable) {
                    lines += "Je efficiëntie (meter per hartslag) daalde ${pct(dec)} tussen de helften. " +
                        if (dec <= TrainingAssessment.DECOUPLING_ATTENTION_PCT) {
                            "Dat blijft onder de vuistregel van 5 %."
                        } else {
                            "Dat is boven de vuistregel van 5 %; warmte, terrein en een korte warming-up kunnen dat ook veroorzaken."
                        }
                } else {
                    lines += "Ontkoppeling is niet berekend: het tempo verschilde te veel tussen de helften, of er is te weinig hartslag."
                }
                if (t.avgHr != null) {
                    lines += "Je hartslag in het blok was gemiddeld ${Format.hr(t.avgHr, unit = false)} bpm" +
                        (t.halves.hrDriftBpm?.let { " (${signedBpm(it)} tussen de helften)" } ?: "") + "."
                }
                lines += "Of dit blok op de juiste intensiteit lag, hangt af van je doel en je drempel. De app kent geen lactaatdrempel en geen schema."
            }
            SessionType.RACE -> {
                val race = r.race
                val fade = race?.halves?.fadePct
                if (race != null && fade != null) {
                    lines += if (fade > 0) {
                        "Je tweede helft was ${pct(fade)} trager dan de eerste (${pace(race.firstHalfPace)} → ${pace(race.secondHalfPace)}). Een positieve split; dat is een pacing-observatie, geen verdict over je wedstrijd."
                    } else {
                        "Je tweede helft was ${pct(abs(fade))} sneller dan de eerste (${pace(race.firstHalfPace)} → ${pace(race.secondHalfPace)}). Een negatieve split."
                    }
                }
                if (r.avgHr != null) {
                    lines += "Je gemiddelde hartslag was ${Format.hr(r.avgHr, unit = false)} bpm" +
                        (r.maxHr?.let { ", met een max van ${Format.hr(it, unit = false)} bpm" } ?: "") + "."
                }
                lines += "Een wedstrijd beoordeelt de app alleen op pacing en hartslag. Of je alles gaf, hoe de benen voelden en wat het parcours deed, zit niet in de data."
            }
            SessionType.WALK -> {}
            SessionType.STEADY, SessionType.STRIDES -> {
                val s = r.steady
                val spread = s?.spreadPct
                if (s != null && spread != null) {
                    lines += "Je tempo schommelde ${pct(spread)} tussen de kilometers (${paceRange(s.paceMin, s.paceMax)})." +
                        if (s.evenness == RatingTone.GOOD) " Dat is gelijkmatig." else " Dat kan aan het terrein, de wind of je planning liggen."
                }
                val dec = s?.halves?.decouplingPct
                if (s != null && dec != null && s.halves.comparable) {
                    lines += "Je efficiëntie daalde ${pct(dec)} tussen de eerste en tweede helft." +
                        if (dec <= TrainingAssessment.DECOUPLING_ATTENTION_PCT) " Dat blijft onder de vuistregel van 5 %." else " Dat is boven de vuistregel van 5 %; warmte en terrein spelen mee."
                }
                val pctMax = r.avgHrPctMax
                val maxEst = r.maxHrEstimate
                if (pctMax != null && maxEst != null) {
                    val judgement = when {
                        pctMax < 75 -> "Dat hoort bij een rustige duurloop."
                        pctMax < 85 -> "Dat is een stevige duurloop, geen herstel."
                        else -> "Dat is hoog voor een duurloop zonder structuur."
                    }
                    lines += "Je gemiddelde hartslag was ${Format.hr(r.avgHr, unit = false)} bpm, ${f(pctMax, 0)} % van je geschatte max ($maxEst). $judgement"
                } else if (r.avgHr == null) {
                    lines += "Zonder hartslag zegt het tempo alleen niets over je inspanning."
                } else {
                    lines += "Zonder betrouwbare max-HR-schatting kan de app je hartslag niet indelen."
                }
                lines += "Als dit een rustige duurloop moest zijn, telt vooral dat je tempo en hartslag laag bleven. Als het een bewust stevige loop was, zegt deze beoordeling daar niets over."
            }
        }
        lines += "Wat de app niet kan beoordelen: je doel, je gevoel (RPE), het weer, je slaap, pijn of klachten, je schoenen en je voeding. Die staan niet in de data."
        return lines
    }

    private fun method(r: TrainingAssessment.Result): List<String> {
        val lines = mutableListOf<String>()
        lines += "Soort training en opbouw herkent de app uit de rondes (tempo per ronde, met hartslag als controle), niet uit de naam. " +
            "Dat is een heuristiek en kan fout zijn bij heuvels, een loopband, korte reps of GPS-fouten."
        when (r.sessionType) {
            SessionType.INTERVAL -> lines += "Variatie tussen de reps = de variatiecoëfficiënt van de reptempo's (standaardafwijking / gemiddelde). " +
                "Het verval is de trend over alle vergelijkbare reps samen (mediaan van de hellingen tussen elk paar reps), niet het verschil tussen de eerste en de laatste rep. " +
                "De app beoordeelt tempo en hartslag apart en gebruikt per intervaltype eigen grenzen: korte snelheid, middellange intervallen (VO2max) en lange tempo-intervallen. " +
                "Reps van een andere lengte (warming-up, cooling-down, onvolledig of een tweede set) tellen niet mee in de cijfers. " +
                "Bij reps korter dan 60 seconden, minder dan drie vergelijkbare reps, een ladder of heuvelachtig terrein geeft de app geen oordeel over de variatie."
            SessionType.WALK -> {}
            SessionType.TEMPO, SessionType.STEADY, SessionType.STRIDES -> lines += "Gelijkmatigheid = de spreiding van het tempo over de segmenten (rondes, of blokken van 5 minuten): (traagste − snelste) / gemiddelde. " +
                "Tot ${pct(Evenness.GOOD_PCT)} noemt de app een run gelijkmatig, tot ${pct(Evenness.ATTENTION_PCT)} een aandachtspunt. " +
                "Ontkoppeling = het verschil in efficiëntie (meter per hartslag) tussen de eerste en tweede helft. " +
                "Vuistregel: onder 5 % is gebruikelijk, boven 10 % duidelijk. De app berekent ze alleen als het tempo in beide helften binnen 5 % blijft."
            SessionType.RACE -> lines += "Pacing = het tempo van de tweede helft tegenover de eerste. Positief betekent trager, negatief sneller. " +
                "De app vergelijkt de helften op basis van de rondes."
        }
        lines += "Hartslag in % van je max gebruikt een schatting: het 95e percentiel van je hoogste hartslag per run van de laatste 12 maanden. " +
            "Dat is geen max-HR-test; je echte max kan hoger liggen."
        lines += "De laadcontext vergelijkt de laatste 7 dagen met de 28 dagen ervoor. Ze telt runs, zware sessies (interval, tempo of wedstrijd) en de langste run. " +
            "Dat is een beschrijving van je week, geen oordeel en geen blessurerisico."
        lines += "De app rekent met de gemiddelden per ronde, niet met de seconde-per-seconde-stroom. Binnen een ronde kunnen tempo en hartslag dus nog variëren."
        return lines
    }

    // ---------------------------------------------------------------- caveats

    private fun caveats(r: TrainingAssessment.Result): List<String> = r.caveats.mapNotNull {
        when (it) {
            Caveat.NO_LAPS -> "Geen rondes: de app kan de opbouw, de gelijkmatigheid en het verval niet berekenen. Je ziet alleen de samenvatting van Strava."
            Caveat.NO_HR -> "Geen hartslag: de app kan de inspanning niet aan het tempo koppelen."
            Caveat.TREADMILL -> "Loopband: tempo en afstand zijn onbetrouwbaar, dus de app geeft geen beoordeling."
            Caveat.MANUAL_ENTRY -> "Handmatig ingevoerd: er zijn geen gemeten rondes of hartslag."
            Caveat.SHORT_REPS -> "Reps korter dan 60 seconden: GPS en hartslag zijn te ruw voor een oordeel over de gelijkmatigheid."
            Caveat.HILLY -> "Heuvelachtig (meer dan 15 hoogtemeter per km): tempoverschillen komen uit het terrein, niet uit de inspanning."
            Caveat.FEW_REPS -> "Minder dan drie reps: de spreiding zegt te weinig voor een oordeel."
            Caveat.LADDER -> "Ladder of piramide met ongelijke reps: de tempo's zijn niet onderling te vergelijken."
            Caveat.TIME_BASED -> "Tijdsgebaseerde reps: de afstand per rep verschilt, het tempo blijft vergelijkbaar."
            Caveat.VERY_SHORT -> "Korter dan 15 minuten: te kort om iets over een trainingseffect te zeggen."
            Caveat.NO_MAX_HR -> "Geen max-HR-schatting: de app kan je hartslag niet als percentage van je max tonen."
            Caveat.LAP_AVERAGES_ONLY -> null // already explained in the method section
            Caveat.NO_HISTORY -> "Geen eerdere runs gevonden: de laadcontext ontbreekt."
        }
    }
}
