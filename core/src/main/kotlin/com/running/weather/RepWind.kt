package com.running.weather

import kotlin.math.abs

/** Direction of the wind along one interval rep, estimated from the GPS route of that rep. */
enum class RepWindKind {
    HEADWIND,
    TAILWIND,
    NEUTRAL,
}

/** One uninterrupted range of consecutive reps with the same estimated wind direction. */
data class RepWindGroup(
    val fromRep: Int,
    val toRep: Int,
    val kind: RepWindKind,
    /** Mean estimated pace effect in s/km of the reps in this group (positive = headwind slowed the rep). */
    val avgPaceEffectSecondsPerKm: Double,
)

/**
 * Estimated wind per rep of an interval session. This is the same [Wind] proposal as the whole-run estimate, but
 * applied to the GPS route of each rep separately, so a session with tailwind in the first reps and headwind in the
 * last reps does not cancel out to "neutral" in the summary. Each rep uses only its own GPS slice; the whole-run
 * average wind effect is never subtracted from an individual rep, and confidence is tracked per rep.
 */
data class RepWindStats(
    val totalReps: Int,
    val measuredReps: Int,
    val headwindReps: Int,
    val tailwindReps: Int,
    val neutralReps: Int,
    /** Mean penalty in s/km over the headwind reps (positive). */
    val avgHeadwindPenaltySecondsPerKm: Double?,
    /** Mean benefit in s/km over the tailwind reps (positive). */
    val avgTailwindBenefitSecondsPerKm: Double?,
    /** Largest minus smallest estimated pace effect across the measured reps (s/km). */
    val spreadSecondsPerKm: Double?,
    val groups: List<RepWindGroup>,
    /** Measured reps whose own GPS route gave a LOW-confidence wind estimate. */
    val lowConfidenceReps: Int = 0,
    /** Measured reps whose own GPS route gave a LIMITED-confidence wind estimate. */
    val limitedConfidenceReps: Int = 0,
) {
    /** The wind materially differed between the reps (at least the naming threshold). */
    val variesAcrossReps: Boolean
        get() = (spreadSecondsPerKm ?: 0.0) >= Wind.NAMED_EFFECT_SECONDS_PER_KM &&
            (headwindReps + tailwindReps) > 0
}

object RepWind {
    /**
     * The rep uses the same naming threshold as the whole-run summary ([WindEffect.kind]): headwind/tailwind only
     * from `Wind.NAMED_EFFECT_SECONDS_PER_KM`; crosswind, calm and negligible effects count as neutral.
     */
    fun kindOf(effect: WindEffect): RepWindKind = when (effect.kind) {
        WindKind.HEADWIND -> RepWindKind.HEADWIND
        WindKind.TAILWIND -> RepWindKind.TAILWIND
        WindKind.CROSSWIND, WindKind.CALM, WindKind.NEGLIGIBLE -> RepWindKind.NEUTRAL
    }

    /** Summarises the per-rep effects in rep order; missing effects (no GPS route) stay unmeasured. */
    fun summarize(effects: List<WindEffect?>): RepWindStats {
        val measured = effects.filterNotNull()
        val headwind = measured.filter { kindOf(it) == RepWindKind.HEADWIND }
        val tailwind = measured.filter { kindOf(it) == RepWindKind.TAILWIND }
        val neutral = measured.filter { kindOf(it) == RepWindKind.NEUTRAL }
        val groups = ArrayList<RepWindGroup>()
        var groupStart = -1
        var groupKind: RepWindKind? = null
        var groupEffects = ArrayList<WindEffect>()

        fun closeGroup() {
            val kind = groupKind ?: return
            if (groupStart < 0 || groupEffects.isEmpty()) return
            groups += RepWindGroup(
                fromRep = groupStart + 1,
                toRep = groupStart + groupEffects.size,
                kind = kind,
                avgPaceEffectSecondsPerKm = groupEffects.sumOf { it.paceEffectSecondsPerKm } / groupEffects.size,
            )
        }

        effects.forEachIndexed { i, effect ->
            if (effect == null) {
                closeGroup()
                groupStart = -1
                groupKind = null
                groupEffects = ArrayList()
                return@forEachIndexed
            }
            val kind = kindOf(effect)
            if (groupKind != kind || groupStart + groupEffects.size != i) {
                closeGroup()
                groupStart = i
                groupKind = kind
                groupEffects = ArrayList()
            }
            groupEffects += effect
        }
        closeGroup()

        return RepWindStats(
            totalReps = effects.size,
            measuredReps = measured.size,
            headwindReps = headwind.size,
            tailwindReps = tailwind.size,
            neutralReps = neutral.size,
            avgHeadwindPenaltySecondsPerKm = headwind.takeIf { it.isNotEmpty() }
                ?.sumOf { abs(it.paceEffectSecondsPerKm) }?.div(headwind.size),
            avgTailwindBenefitSecondsPerKm = tailwind.takeIf { it.isNotEmpty() }
                ?.sumOf { abs(it.paceEffectSecondsPerKm) }?.div(tailwind.size),
            spreadSecondsPerKm = measured.takeIf { it.size >= 2 }
                ?.let { list -> list.maxOf { it.paceEffectSecondsPerKm } - list.minOf { it.paceEffectSecondsPerKm } },
            groups = groups,
            lowConfidenceReps = measured.count { it.confidence == WindConfidence.LOW },
            limitedConfidenceReps = measured.count { it.confidence == WindConfidence.LIMITED },
        )
    }
}
