package com.running.strava.analysis.performance

/** #25 durability and #26 long run fatigue. Both cut a run into 10 minute blocks / thirds after the warm-up. */
object DurabilityProfile {
    const val BLOCK_SECONDS = 600.0
    const val MIN_BLOCK_VALID_SHARE = 0.80
    /** The reference block must be more complete than an ordinary block: it decides every percentage on the page. */
    const val MIN_BASELINE_VALID_SHARE = 0.90
    const val MINUTE_60_BLOCK = 5
    const val LATE_BASELINE_BLOCK = 1
    /** Below this median temperature the heart rate can be lower than usual; the run is then flagged, not rejected. */
    const val COLD_TEMP_C = 5.0
    /** More dropped heart rate than this makes the late baseline too uncertain; the early block is used instead. */
    const val MAX_HR_DROPOUT_SHARE = 0.05

    /** The block every percentage is measured against. Minute 20-30 is preferred; minute 10-20 is the fallback. */
    enum class Baseline(val text: String) {
        EARLY("minuut 10-20"),
        LATE("minuut 20-30"),
    }

    /** Why a steady run has no durability result. The page shows this instead of a silent dash. */
    enum class Skip(val text: String) {
        TOO_SHORT("te kort"),
        NO_BASELINE("geen betrouwbaar basisblok"),
        NO_MINUTE_60("geen betrouwbaar blok op minuut 60"),
    }

    data class HrReliability(
        val coverage: Double,
        val dropoutShare: Double,
        val medianTempC: Double?,
    ) {
        val cold: Boolean get() = medianTempC != null && medianTempC < COLD_TEMP_C
        val reliable: Boolean get() = coverage >= 0.90 && dropoutShare <= MAX_HR_DROPOUT_SHARE

        /** Concrete reasons the late baseline is not used, in plain Dutch. Empty when the data are reliable. */
        val notes: List<String>
            get() = buildList {
                if (coverage < 0.90) add("hartslagdekking ${"%.0f".format(java.util.Locale.ROOT, coverage * 100)} % (minimum 90 %)")
                if (dropoutShare > MAX_HR_DROPOUT_SHARE) add("${"%.0f".format(java.util.Locale.ROOT, dropoutShare * 100)} % van de hartslagmetingen viel weg")
                if (cold) add("koude run (mediaan ${"%.0f".format(java.util.Locale.ROOT, medianTempC!!)} °C); je hartslag kan lager liggen")
            }
    }

    data class Block(
        val index: Int,
        val startMinute: Double,
        val speed: Double,
        val hr: Double,
        val ef: Double,
        val cadenceSpm: Double?,
        val meanGradePct: Double?,
        val validSeconds: Double = 0.0,
        val elapsedSeconds: Double = 0.0,
    ) {
        /** Valid time as a share of the elapsed time the block spans; a pause lowers it. */
        val validShare: Double get() = if (elapsedSeconds > 0) validSeconds / elapsedSeconds else 0.0
    }

    data class Run(
        /** False when the run is too short, has no reliable baseline or no reliable block at minute 60. */
        val eligible: Boolean,
        val blocks: List<Block>,
        /** EF per counted block as % of the baseline block. */
        val efRelativePct: List<Double>,
        /** EF of the block starting at minute 60 against the baseline block, in %. Null when either block is missing. */
        val efChangeAt60Pct: Double?,
        val baseline: Baseline? = null,
        val baselineStartMinute: Double? = null,
        /** Why the early block was used instead of minute 20-30; null when the preferred baseline was reliable. */
        val baselineReason: String? = null,
        val skip: Skip? = null,
        /** Plain Dutch explanation for [skip], shown on the run page. */
        val reason: String? = null,
        val reliability: HrReliability? = null,
    )

    /** A block counts when its valid time is at least 80 % of the elapsed time it spans. */
    fun blocks(cleanSamples: List<Sample>, warmupSeconds: Double): List<Block> =
        Series.blocks(Series.afterWarmup(cleanSamples, warmupSeconds), warmupSeconds, BLOCK_SECONDS).mapIndexedNotNull { _, s ->
            val valid = Series.seconds(s)
            if (valid < BLOCK_SECONDS * 0.95) return@mapIndexedNotNull null
            val elapsed = s.last().t - (s.first().t - s.first().dt)
            if (elapsed <= 0 || valid / elapsed < MIN_BLOCK_VALID_SHARE) return@mapIndexedNotNull null
            val idx = ((s.first().clock - warmupSeconds - 1e-9) / BLOCK_SECONDS).toInt()
            Block(
                index = idx,
                startMinute = (s.first().clock - s.first().dt) / 60,
                speed = Series.avgSpeed(s) ?: return@mapIndexedNotNull null,
                hr = Series.avgHr(s) ?: return@mapIndexedNotNull null,
                ef = Series.ef(s) ?: return@mapIndexedNotNull null,
                cadenceSpm = Series.avgCadence(s),
                meanGradePct = Series.avgGrade(s),
                validSeconds = valid,
                elapsedSeconds = elapsed,
            )
        }

    /**
     * Baseline minute 20-30 when the run is long enough and the heart rate is reliable; minute 10-20 otherwise.
     * The first 20 minutes often still contain warm-up drift: the heart rate is still rising, so the early EF is
     * too high and the decline at minute 60 looked worse than it was. Historical validation on the owner's runs is
     * in `docs/improvement-plan.md` §1.10.
     */
    fun analyze(
        clean: CleanedRun,
        warmupSeconds: Double,
        minValidSeconds: Double = 75 * 60.0,
        preferLateBaseline: Boolean = true,
    ): Run {
        if (clean.validSeconds < minValidSeconds) {
            val minutes = "%.0f".format(java.util.Locale.ROOT, clean.validSeconds / 60)
            val needed = "%.0f".format(java.util.Locale.ROOT, minValidSeconds / 60)
            return Run(
                false, emptyList(), emptyList(), null, skip = Skip.TOO_SHORT,
                reason = "Deze run duurde $minutes min (geldig gemeten); minimaal $needed min nodig voor een betrouwbare duurzaamheidsanalyse.",
            )
        }
        val blocks = blocks(clean.samples, warmupSeconds)
        val total = clean.samples.size + clean.dropped.values.sum()
        val dropout = if (total > 0) (clean.dropped["hr-dropout"] ?: 0).toDouble() / total else 0.0
        val reliability = HrReliability(clean.coverage, dropout, Series.medianTemp(clean.samples))

        val early = blocks.firstOrNull { it.index == 0 }
        val late = blocks.firstOrNull { it.index == LATE_BASELINE_BLOCK }
        val lateUsable = preferLateBaseline && late != null && late.validShare >= MIN_BASELINE_VALID_SHARE && reliability.reliable
        val baseline = when {
            lateUsable -> late
            early != null && early.validShare >= MIN_BASELINE_VALID_SHARE -> early
            late != null && late.validShare >= MIN_BLOCK_VALID_SHARE -> late
            early != null && early.validShare >= MIN_BLOCK_VALID_SHARE -> early
            else -> null
        }
        val baselineReason = when {
            baseline == null || lateUsable -> null
            !preferLateBaseline -> "basis minuut 20-30 staat uit; basis is minuut 10-20"
            !reliability.reliable -> "te weinig betrouwbare hartslag voor basis minuut 20-30; basis is minuut 10-20"
            late != null && late.validShare < MIN_BASELINE_VALID_SHARE -> "minuut 20-30 was te onvolledig; basis is minuut 10-20"
            else -> "minuut 20-30 ontbreekt; basis is minuut 10-20"
        }
        if (baseline == null) {
            return Run(
                false, blocks, emptyList(), null, skip = Skip.NO_BASELINE,
                reason = "Geen betrouwbaar basisblok in minuut 10-30: te veel ontbrekende hartslag of pauzes.",
                reliability = reliability,
            )
        }
        val rel = blocks.map { it.ef / baseline.ef * 100 }
        val baselineKind = if (baseline.index == LATE_BASELINE_BLOCK) Baseline.LATE else Baseline.EARLY
        val at60 = blocks.firstOrNull { it.index == MINUTE_60_BLOCK }
        if (at60 == null) {
            return Run(
                false, blocks, rel, null, baselineKind, baseline.startMinute, baselineReason,
                Skip.NO_MINUTE_60, "Geen betrouwbaar blok op minuut 60: te veel ontbrekende data.", reliability,
            )
        }
        val change = (at60.ef - baseline.ef) / baseline.ef * 100
        return Run(
            true, blocks, rel, change, baselineKind, baseline.startMinute, baselineReason,
            reliability = reliability,
        )
    }
}

object LongRun {
    const val MIN_MINUTES = 75
    const val MEDIAN_FACTOR = 1.5
    const val SLOWER_SHARE_LIMIT = 0.05
    const val GRADE_DIFF_LIMIT_PCT = 2.0

    /** Strava `workout_type` 2, or at least 75 minutes and 1.5x the median run duration of the last 90 days. PROPOSAL. */
    fun isLongRun(workoutType: Int?, movingSeconds: Int, medianMovingSeconds: Double?): Boolean =
        workoutType == 2 ||
            (movingSeconds >= MIN_MINUTES * 60 && medianMovingSeconds != null && movingSeconds >= MEDIAN_FACTOR * medianMovingSeconds)

    data class Thirds(
        val speedChangePct: Double,
        val hrChangeBpm: Double,
        val hrChangePct: Double,
        val efChangePct: Double,
        val cadenceChangeSpm: Double?,
        val slowerShare: Double,
        val gradeAbs1: Double?,
        val gradeAbs3: Double?,
        /** EF comparison is not trustworthy because the terrain of the first and last third differs. */
        val terrainDiffers: Boolean,
        val validMinutes: Double,
    )

    fun thirds(cleanSamples: List<Sample>, warmupSeconds: Double): Thirds? {
        val w = Series.afterWarmup(cleanSamples, warmupSeconds)
        if (w.isEmpty()) return null
        val parts = Series.parts(w, 3)
        val t1 = parts[0]
        val t3 = parts[2]
        val s1 = Series.avgSpeed(t1) ?: return null
        val s3 = Series.avgSpeed(t3) ?: return null
        val hr1 = Series.avgHr(t1) ?: return null
        val hr3 = Series.avgHr(t3) ?: return null
        val ef1 = Series.ef(t1) ?: return null
        val ef3 = Series.ef(t3) ?: return null
        val c1 = Series.avgCadence(t1)
        val c3 = Series.avgCadence(t3)
        val slower = w.filter { it.speed < s1 * (1 - 0.05) }.sumOf { it.dt } / Series.seconds(w)
        val g1 = Series.avgAbsGrade(t1)
        val g3 = Series.avgAbsGrade(t3)
        return Thirds(
            speedChangePct = (s3 - s1) / s1 * 100,
            hrChangeBpm = hr3 - hr1,
            hrChangePct = (hr3 - hr1) / hr1 * 100,
            efChangePct = (ef3 - ef1) / ef1 * 100,
            cadenceChangeSpm = if (c1 != null && c3 != null) c3 - c1 else null,
            slowerShare = slower,
            gradeAbs1 = g1,
            gradeAbs3 = g3,
            terrainDiffers = g1 != null && g3 != null && kotlin.math.abs(g3 - g1) > GRADE_DIFF_LIMIT_PCT,
            validMinutes = Series.seconds(cleanSamples) / 60,
        )
    }
}
