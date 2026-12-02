package com.running.pain

import java.time.LocalDate

/**
 * The pain journal (#64). One row is one moment the owner wrote something down: where it hurt, how much (0 to 10),
 * whether it was getting better, and when he felt it. Rows are never averaged into a score and never turned into a
 * prediction: the journal describes what was logged, and the load analysis only describes what happened around it.
 */
enum class PainSpot(val label: String) {
    SHIN("scheen"),
    CALF("kuit"),
    ACHILLES("achillespees"),
    HEEL("hiel"),
    FOOT("voet"),
    ANKLE("enkel"),
    KNEE("knie"),
    THIGH("dij"),
    GROIN("lies"),
    HIP("heup"),
    BACK("rug"),
    OTHER("andere plek"),
    ;

    /**
     * Spots where the pain sits on or right next to a bone or tendon. Only used to show the caution line: such pain is
     * worth a professional look. It says nothing about what is going on.
     */
    val nearBone: Boolean get() = this == SHIN || this == HEEL || this == FOOT || this == ACHILLES

    companion object {
        fun parse(raw: String?): PainSpot? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

enum class PainTrend(val label: String) {
    BETTER("gaat beter"),
    SAME("blijft gelijk"),
    WORSE("wordt erger"),
    ;

    companion object {
        fun parse(raw: String?): PainTrend? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** When the pain was there. Pain in rest or when walking is the reason for the caution line, not a diagnosis. */
enum class PainWhen(val label: String) {
    RUNNING("tijdens of na het lopen"),
    WALKING("bij stappen"),
    REST("in rust"),
    ;

    companion object {
        fun parse(raw: String?): PainWhen? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class PainEntry(
    val id: Long,
    val date: LocalDate,
    val spot: PainSpot,
    /** 0 to 10, what the owner chose. 0 means "no pain" and is allowed because that is the scale that was asked for. */
    val severity: Int,
    val trend: PainTrend?,
    val whenItHurts: PainWhen?,
    val note: String?,
) {
    init {
        require(severity in MIN_SEVERITY..MAX_SEVERITY) { "severity must be $MIN_SEVERITY..$MAX_SEVERITY" }
    }

    /**
     * True when the entry itself gives a reason to have it looked at by a professional: pain at rest or when walking,
     * or pain on a bone/tendon spot at 4 or more. The app never decides that; it only shows the caution line.
     */
    val worthChecking: Boolean
        get() = severity > 0 && (whenItHurts == PainWhen.REST || whenItHurts == PainWhen.WALKING || (spot.nearBone && severity >= 4))

    companion object {
        const val MIN_SEVERITY = 0
        const val MAX_SEVERITY = 10
    }
}

/** Everything the journal stores. Implemented in `runner` by a JPA entity; `core` stays free of Spring. */
interface PainRepository {
    /** Newest first. */
    fun findAll(): List<PainEntry>

    fun findBetween(from: LocalDate, to: LocalDate): List<PainEntry>

    fun save(
        date: LocalDate,
        spot: PainSpot,
        severity: Int,
        trend: PainTrend?,
        whenItHurts: PainWhen?,
        note: String?,
    ): PainEntry

    fun delete(id: Long)
}
