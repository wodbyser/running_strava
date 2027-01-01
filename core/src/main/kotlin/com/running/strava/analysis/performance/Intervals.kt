package com.running.strava.analysis.performance

import com.running.strava.analysis.Cadence
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.IntervalAnalysis
import com.running.strava.analysis.speedMs
import com.running.strava.domain.Activity
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.strava.domain.LapClassifier
import com.running.strava.domain.LapKind
import com.running.strava.domain.PersonalBaseline
import com.running.strava.domain.SessionClassifier
import com.running.strava.domain.SessionType
import com.running.strava.domain.WorkoutStructure
import com.running.weather.RepWind
import com.running.weather.RepWindStats
import com.running.weather.Weather
import com.running.weather.Wind
import com.running.weather.WindEffect
import kotlin.math.abs

enum class RecoveryProtocol(val text: String) {
    STANDING("staand"),
    WALKING("wandelen"),
    JOGGING("joggen"),
}

/** #28 heart rate recovery after a rep end. Proxy only (design 3.10). Protocol classes are never mixed. */
object HeartRateRecovery {
    /** Representative effort heart rate: the average of the last 30 s of the rep, not only its final 15 s. */
    const val END_WINDOW_SECONDS = 30.0
    const val AVG_SECONDS = 5.0
    const val RECOVERY_SECONDS = 60.0
    const val MAX_GAP_SECONDS = 5.0
    const val MAX_SAMPLE_INTERVAL_SECONDS = 5.0
    /** The end window must be covered by samples; otherwise the average is not representative. */
    const val MIN_END_COVERAGE = 0.80
    /** Below this median temperature the heart rate can be lower than usual; the measurement is flagged. */
    const val COLD_TEMP_C = 5.0

    data class Measurement(
        val endSecond: Double,
        /** Average heart rate over the last 30 s of the rep: the representative end value. */
        val hrEnd: Double,
        val hr60: Double,
        val hrr60: Double,
        val protocol: RecoveryProtocol,
        /** Highest 5 s average in the last 30 s; only used to check that the rep was hard enough. */
        val hrEndPeak: Double = hrEnd,
        val cold: Boolean = false,
        val tempC: Double? = null,
    )

    sealed interface Outcome {
        data class Ok(val measurement: Measurement) : Outcome
        data class Rejected(val reason: String) : Outcome
    }

    fun measure(stream: ActivityStream, endSecond: Double, maxHr: Int?): Outcome {
        val time = stream.time ?: return Outcome.Rejected("geen tijdstroom")
        val hr = stream.heartrate ?: return Outcome.Rejected("geen hartslagstroom")
        val dist = stream.distance ?: return Outcome.Rejected("geen afstandsstroom")
        val n = minOf(time.size, hr.size, dist.size)
        if (n < 2) return Outcome.Rejected("te weinig samples")
        val intervals = (1 until n).map { (time[it] - time[it - 1]).toDouble() }.filter { it > 0 }
        val median = Stats.median(intervals)
        if (median == null || median > MAX_SAMPLE_INTERVAL_SECONDS) return Outcome.Rejected("samplefrequentie te laag (mediaan ${median?.toInt()} s)")

        val e = endSecond
        val lo = e - END_WINDOW_SECONDS
        val hi = e + RECOVERY_SECONDS + 3
        val idx = (0 until n).filter { time[it] >= lo && time[it] <= hi }
        if (idx.isEmpty()) return Outcome.Rejected("geen samples rond het einde van de rep")
        val points = listOf(lo) + idx.map { time[it].toDouble() } + listOf(hi)
        if (points.zipWithNext().any { (a, b) -> b - a > MAX_GAP_SECONDS }) return Outcome.Rejected("gat in de hartslagdata groter dan 5 s")
        if (idx.any { hr[it] < CleanRun.MIN_HR || hr[it] > CleanRun.MAX_HR }) return Outcome.Rejected("hartslag buiten 40-230 bpm")

        val endIdx = idx.filter { time[it] <= e }
        if (endIdx.isEmpty()) return Outcome.Rejected("geen samples vlak voor het einde van de rep")

        /** Time-weighted average of the samples between [from] and [to]. */
        fun average(from: Double, to: Double): Double? {
            var sum = 0.0
            var seconds = 0.0
            for (j in idx) {
                val t1 = time[j].toDouble()
                val t0 = if (j > 0) time[j - 1].toDouble() else t1
                val a = maxOf(t0, from)
                val b = minOf(t1, to)
                if (b > a) {
                    sum += hr[j] * (b - a)
                    seconds += b - a
                }
            }
            return if (seconds > 0) sum / seconds else null
        }

        val hrEnd = average(lo, e) ?: return Outcome.Rejected("geen hartslagdekking in de laatste 30 s van de rep")
        val covered = idx.filter { time[it].toDouble() in lo..e }.sumOf { j ->
            val t1 = time[j].toDouble()
            val t0 = if (j > 0) time[j - 1].toDouble() else t1
            maxOf(0.0, minOf(t1, e) - maxOf(t0, lo))
        }
        if (covered / END_WINDOW_SECONDS < MIN_END_COVERAGE) return Outcome.Rejected("te weinig hartslagdekking in de laatste 30 s van de rep")
        val stuckWindow = idx.filter { time[it] >= e - END_WINDOW_SECONDS && time[it] <= e + RECOVERY_SECONDS }
        if (stuckWindow.map { hr[it] }.distinct().size <= 1) return Outcome.Rejected("hartslag lijkt vast te hangen rond het einde van de rep")

        // The peak in the same 30 s window says whether the rep was hard, while hrEnd says how high the heart rate really was.
        val peakIdx = idx.filter { time[it] > e - END_WINDOW_SECONDS && time[it] <= e }
        val hrEndPeak = if (peakIdx.isEmpty()) hrEnd else peakIdx.maxOf { j ->
            val w = peakIdx.filter { time[it] > time[j] - AVG_SECONDS && time[it] <= time[j] }
            w.map { hr[it].toDouble() }.average()
        }

        val after = idx.filter { time[it] >= e + 57 && time[it] <= e + 63 }
        if (after.isEmpty()) return Outcome.Rejected("geen samples 60 s na de rep")
        val hr60 = after.map { hr[it].toDouble() }.average()

        if (maxHr != null && hrEndPeak < maxHr * HrZones.HARD_EFFORT_FRACTION) {
            return Outcome.Rejected("rep te licht (piek-HR in de laatste 30 s onder 85 % van max-HR)")
        }

        fun distAt(t: Double): Double {
            var k = 0
            while (k + 1 < n && time[k + 1] <= t) k++
            if (k + 1 >= n) return dist[n - 1].toDouble()
            val t0 = time[k].toDouble(); val t1 = time[k + 1].toDouble()
            val d0 = dist[k].toDouble(); val d1 = dist[k + 1].toDouble()
            return if (t1 > t0) d0 + (d1 - d0) * (t - t0) / (t1 - t0) else d0
        }
        val speeds = (0 until 6).map { s -> (distAt(e + 10.0 * (s + 1)) - distAt(e + 10.0 * s)) / 10.0 }
        val protocol = when {
            speeds.all { it < 0.5 } -> RecoveryProtocol.STANDING
            speeds.all { it < 2.0 } -> RecoveryProtocol.WALKING
            else -> RecoveryProtocol.JOGGING
        }
        val tempC = stream.temp?.takeIf { it.size >= n }?.let { temp ->
            Stats.median(endIdx.map { temp[it].toDouble() })
        }
        val cold = tempC != null && tempC < COLD_TEMP_C
        return Outcome.Ok(Measurement(e, hrEnd, hr60, hrEnd - hr60, protocol, hrEndPeak, cold, tempC))
    }

    data class Summary(
        val protocol: RecoveryProtocol,
        val n: Int,
        val medianHrr60: Double?,
        val enough: Boolean,
        /** Measurements taken below 5 °C; cold can lower the heart rate and its recovery. */
        val coldN: Int = 0,
    )

    fun summarize(measurements: List<Measurement>, minN: Int): List<Summary> =
        RecoveryProtocol.entries.map { p ->
            val m = measurements.filter { it.protocol == p }
            Summary(p, m.size, Stats.median(m.map { it.hrr60 }), m.size >= minN, m.count { it.cold })
        }
}

/** #27 interval performance. Reps are "automatisch herkend" (LapClassifier heuristic). */
object IntervalPerformance {
    data class Rep(
        val number: Int,
        val distanceMeters: Double,
        val seconds: Int,
        val speed: Double,
        val avgHr: Double?,
        val maxHr: Double?,
        val cadenceSpm: Double?,
        val recoverySeconds: Int?,
        val hrr: HeartRateRecovery.Measurement?,
        val hrrNote: String?,
        /** True when the rep belongs to the main (same-size) group used for the signature and statistics. */
        val comparable: Boolean = true,
        /** App-estimated wind effect on this rep's own GPS route; null without weather or a usable route. */
        val windEffect: WindEffect? = null,
    )

    data class Session(
        /** E.g. "6 x 1000 m" or "6 x 3:00"; null for ladders and mixed rep sizes (never pooled). */
        val signature: String?,
        val reps: List<Rep>,
        /** Robust pace trend over all comparable reps (positive = slower later), not first versus last. */
        val paceFadePct: Double?,
        /** Fastest-to-slowest spread, kept as context next to the coefficient of variation. */
        val repPaceSpreadPct: Double?,
        /** Coefficient of variation of the comparable rep paces: the metric the consistency verdict uses. */
        val repPaceCvPct: Double?,
        /** Robust heart-rate trend over all comparable reps (positive = higher later). */
        val hrTrendBpm: Double?,
        val type: IntervalAnalysis.Type,
        val profile: IntervalAnalysis.Profile,
        val comparableRepCount: Int,
        val excludedReps: Int,
        val recoveryTrendSeconds: Double?,
        val recoveryVaries: Boolean,
        val hasStatistics: Boolean,
        /** Wind per rep from each rep's GPS route, so tailwind in the first reps and headwind in the last stays visible. */
        val repWind: RepWindStats? = null,
    )

    const val MIN_REPS_FOR_STATISTICS = IntervalAnalysis.MIN_COMPARABLE_REPS

    fun analyze(
        laps: List<Lap>,
        workoutType: Int?,
        stream: ActivityStream?,
        maxHr: Int?,
        elevationPerKm: Double? = null,
        activity: Activity? = null,
        baseline: PersonalBaseline? = null,
        weather: Weather? = null,
    ): Session? {
        if (SessionClassifier.classify(laps, workoutType, elevationPerKm, activity, baseline) != SessionType.INTERVAL) return null
        val kinds = LapClassifier.classify(laps, workoutType, elevationPerKm, baseline)
        val efforts = LapClassifier.repEfforts(laps, kinds).filter { it.lap.movingTime >= LapClassifier.MIN_REP_SECONDS }
        if (efforts.isEmpty()) return null

        // Recovery laps after each rep: between this rep and the next, or the single lap after the last rep.
        fun recoveryAfter(index: Int): List<Lap> {
            val effort = efforts[index]
            val nextStart = efforts.getOrNull(index + 1)?.first
            val endExclusive = nextStart ?: (effort.last + 2).coerceAtMost(laps.size)
            return (effort.last + 1 until endExclusive)
                .filter { kinds[it] == LapKind.EASY || kinds[it] == LapKind.FLOAT || kinds[it] == LapKind.TEMPO }
                .map { laps[it] }
        }
        val recoveryLaps = efforts.indices.flatMap { recoveryAfter(it) }
        val recoverySecondsPerRep = efforts.indices.map { i ->
            recoveryAfter(i).sumOf { it.movingTime }.takeIf { it > 0 }
        }

        val analysis = IntervalAnalysis.analyze(
            reps = efforts.map { it.lap },
            recoverySecondsPerRep = recoverySecondsPerRep,
            recoveryLaps = recoveryLaps,
            hilly = elevationPerKm != null && elevationPerKm > LapClassifier.HILLY_ELEVATION_PER_KM,
        )

        val usedLaps = analysis.reps.map { it.lap }
        val time = stream?.time
        val latlng = stream?.latlng
        // Wind per rep from the GPS points inside that rep's lap, using the same Wind formula as the whole run.
        // Slicing by lap startIndex/endIndex is only valid when latlng is index-aligned with the time stream (the
        // parser drops missing GPS points); otherwise leave the per-rep wind unknown instead of shifting the route.
        val repWindEffects: List<WindEffect?> =
            if (stream != null && weather != null && time != null && time.isNotEmpty() &&
                latlng != null && latlng.size == time.size
            ) {
                efforts.map { e ->
                    val from = e.lap.startIndex.coerceIn(0, latlng.size - 1)
                    val to = laps[e.last].endIndex.coerceIn(0, latlng.size - 1)
                    if (to > from) {
                        Wind.routeEffect(weather, latlng.subList(from, to + 1), durationSeconds = e.lap.movingTime)
                    } else {
                        null
                    }
                }
            } else {
                efforts.map { null }
            }
        val reps = efforts.mapIndexed { i, e ->
            val lap = e.lap
            var hrr: HeartRateRecovery.Measurement? = null
            var note: String? = null
            if (stream != null && time != null && time.isNotEmpty()) {
                val end = time[minOf(laps[e.last].endIndex, time.size - 1).coerceAtLeast(0)].toDouble()
                when (val o = HeartRateRecovery.measure(stream, end, maxHr)) {
                    is HeartRateRecovery.Outcome.Ok -> hrr = o.measurement
                    is HeartRateRecovery.Outcome.Rejected -> note = o.reason
                }
            } else note = "geen stroomdata"
            Rep(
                number = i + 1, distanceMeters = lap.distance.toDouble(), seconds = lap.movingTime, speed = lap.speedMs(),
                avgHr = lap.averageHeartrate?.toDouble(), maxHr = lap.maxHeartrate?.toDouble(),
                cadenceSpm = Cadence.toSpm(lap.averageCadence, "Run"),
                recoverySeconds = recoverySecondsPerRep[i],
                hrr = hrr, hrrNote = note,
                comparable = usedLaps.any { it === lap },
                windEffect = repWindEffects.getOrNull(i),
            )
        }
        val stats = analysis.comparable
        return Session(
            signature = signatureOf(analysis.reps.map { it.lap }),
            reps = reps,
            paceFadePct = analysis.paceFadePct,
            repPaceSpreadPct = analysis.rangePct,
            repPaceCvPct = analysis.cvPct,
            hrTrendBpm = analysis.hrTrendBpm,
            type = analysis.type,
            profile = analysis.profile,
            comparableRepCount = analysis.reps.size,
            excludedReps = analysis.excludedReps,
            recoveryTrendSeconds = analysis.recoveryTrendSeconds,
            recoveryVaries = analysis.recoveryVaries,
            hasStatistics = stats,
            repWind = RepWind.summarize(repWindEffects).takeIf { it.measuredReps > 0 },
        )
    }

    private fun within(values: List<Double>): Boolean {
        val m = Stats.median(values) ?: return false
        return m > 0 && values.all { abs(it - m) / m <= WorkoutStructure.SAME_SIZE_TOLERANCE }
    }

    fun signature(reps: List<Rep>): String? =
        signatureFrom(reps.map { it.distanceMeters }, reps.map { it.seconds.toDouble() })

    /** The size of the reps without their count: "5 x 1000 m" -> "1000 m", "6 x 3:00" -> "3:00"; null for a mixed structure. */
    fun typeOf(signature: String?): String? =
        signature?.substringAfter(" x ", "")?.takeIf { it.isNotBlank() }

    /** Signature from the comparable rep laps, so an incomplete or warm-up rep of another size is ignored. */
    fun signatureOf(laps: List<Lap>): String? =
        signatureFrom(laps.map { it.distance.toDouble() }, laps.map { it.movingTime.toDouble() })

    /** One definition of "6 x 1000 m" / "6 x 3:00", used by both callers. */
    private fun signatureFrom(dist: List<Double>, dur: List<Double>): String? = when {
        within(dist) -> "${dist.size} x ${(Math.round(Stats.median(dist)!! / 50.0) * 50)} m"
        within(dur) -> Stats.median(dur)!!.let { "${dur.size} x ${(it / 60).toInt()}:${(it.toInt() % 60).toString().padStart(2, '0')}" }
        else -> null
    }
}
