package com.running.strava.analysis.terrain

import com.running.strava.domain.Activity
import java.util.Locale

/**
 * The ground a run was made on, independent of how Strava registered the activity and independent of its elevation
 * profile ([com.running.strava.analysis.performance.TerrainClass] is the height profile: flat/rolling/hilly).
 *
 * - ROAD: mainly paved roads.
 * - TRAIL: mainly unpaved paths, forest tracks or trails.
 * - MIXED: a meaningful combination of road and unpaved terrain.
 * - UNKNOWN: not enough reliable information. Never silently treated as ROAD, unless the owner set a stored default
 *   for new activities ([TerrainSource.DEFAULT]); that is shown as a default choice, not as a measurement.
 */
enum class Terrain(val label: String, val full: String) {
    ROAD("weg", "Weg / verhard"),
    TRAIL("trail", "Trail / onverhard"),
    MIXED("gemengd", "Gemengd weg en onverhard"),
    UNKNOWN("onbekend", "Onbekend terrein"),
    ;

    /** True when the surface is known. UNKNOWN is its own cohort and is never compared with a known class. */
    val known: Boolean get() = this != UNKNOWN
}

/**
 * Technical difficulty of the ground, kept apart from [Terrain]: a wide, flat forest track is TRAIL and can be
 * NON_TECHNICAL. A trail is never automatically TECHNICAL.
 */
enum class Technicality(val label: String) {
    NON_TECHNICAL("niet technisch"),
    TECHNICAL("technisch"),
    UNKNOWN("onbekend"),
}

/** Where a [TerrainClassification] came from. Ordered by priority in [TerrainClassifier]. */
enum class TerrainSource(val label: String) {
    /** The user confirmed or overrode it by hand. Always wins and is never overwritten. */
    MANUAL("handmatig bevestigd"),
    /** Explicit Strava metadata: `sport_type = TrailRun` (or the legacy `type = TrailRun` when `sport_type` is absent). */
    STRAVA("Strava-metadata"),
    /** Automatic derivation from reliable map data (OSM). */
    OSM("kaartgegevens (OSM)"),
    /**
     * A stored default choice for new activities, set once by the owner (see TerrainSettings). It only applies
     * where no other source exists and is never treated as a measurement or as a manual confirmation.
     * It is derived on read: rows store [NONE] with a non-null [Terrain], because existing databases have a
     * check constraint on the stored source values that `ddl-auto: update` does not extend.
     */
    DEFAULT("standaardkeuze"),
    /** No source could classify the terrain; it stays UNKNOWN, unless a terrain is stored as the new-activity default. */
    NONE("geen bron"),
}

enum class TerrainConfidence(val label: String) {
    HIGH("hoog"),
    MEDIUM("middel"),
    LOW("laag"),
    NONE("geen"),
}

/** A manual decision stored for one activity. Both values are stored so a manual choice stays manual forever. */
data class TerrainOverride(
    val terrain: Terrain,
    val technicality: Technicality = Technicality.UNKNOWN,
)

/**
 * A non-binding hint about the terrain. [binding] is only true when a reliability-gated method (OSM) produced it;
 * a title hint is never binding and never becomes the classification on its own.
 */
data class TerrainSuggestion(
    val terrain: Terrain,
    val reason: String,
    val binding: Boolean = false,
    val confidence: TerrainConfidence = TerrainConfidence.LOW,
)

data class TerrainClassification(
    val terrain: Terrain,
    val technicality: Technicality,
    val source: TerrainSource,
    val confidence: TerrainConfidence,
    /** True when the user confirmed or overrode it by hand. */
    val confirmed: Boolean,
    val suggestion: TerrainSuggestion? = null,
    val evidence: List<String> = emptyList(),
) {
    val trailLike: Boolean get() = terrain == Terrain.TRAIL || terrain == Terrain.MIXED

    /** Short line for activity pages and lists. */
    fun describe(): String = buildString {
        append(terrain.full)
        if (terrain != Terrain.UNKNOWN && terrain != Terrain.ROAD) append(", ").append(technicality.label)
        append(" (").append(source.label)
        if (confidence != TerrainConfidence.NONE) append(", zekerheid ").append(confidence.label)
        append(")")
    }
}

/**
 * Terrain and GAP suitability are two separate decisions. This is the only rule that turns the terrain classification
 * into a GAP restriction; the elevation quality gate ([com.running.strava.analysis.performance.ElevationGate]) stays
 * the other, unchanged, half.
 *
 * - ROAD and UNKNOWN surface: the terrain says nothing about technical difficulty, so the elevation gate decides.
 * - TRAIL and MIXED are only GAP-compatible when the technicality is explicitly NON_TECHNICAL. TECHNICAL blocks GAP
 *   even with HIGH elevation quality, and UNKNOWN is not treated as NON_TECHNICAL.
 */
object TerrainGap {
    fun blocksGap(c: TerrainClassification): Boolean = blocksGap(c.terrain, c.technicality)

    fun blocksGap(terrain: Terrain, technicality: Technicality): Boolean = when {
        technicality == Technicality.TECHNICAL -> true
        terrain == Terrain.TRAIL || terrain == Terrain.MIXED -> technicality != Technicality.NON_TECHNICAL
        else -> false
    }

    /** True when the run has ground that can make the comparison harder on the legs (used for the comparison caution). */
    fun technicalOrUnknown(c: TerrainClassification): Boolean = when {
        c.technicality == Technicality.TECHNICAL -> true
        c.terrain == Terrain.TRAIL || c.terrain == Terrain.MIXED -> c.technicality != Technicality.NON_TECHNICAL
        else -> false
    }
}

/**
 * The one terrain classification of the app. Precedence:
 * 1. manual override (always wins, also over Strava and OSM);
 * 2. explicit Strava metadata (`sportType = TrailRun`, or legacy `type = TrailRun` when `sportType` is missing);
 * 3. OSM-derived terrain, only when its reliability gate passed (see [com.running.strava.analysis.terrain.OsmTerrain]);
 * 4. a stored default choice for new activities ([TerrainSource.DEFAULT]), never a measurement;
 * 5. otherwise UNKNOWN, with at most a non-binding suggestion from the title or an unreliable OSM reading.
 *
 * A plain Strava `Run` is never ROAD by itself. A title never proves ROAD or TRAIL.
 */
object TerrainClassifier {
    /**
     * The classification stored on an activity can be read back without a repository: `resolve` honours a manual
     * override first, then a stored reliable OSM result, and otherwise classifies from Strava metadata and title.
     */
    fun resolve(activity: Activity, osm: OsmTerrainAssessment? = null): TerrainClassification {
        val stored = activity.terrain
        if (stored != null && activity.terrainConfirmed) {
            return classify(activity, TerrainOverride(stored, activity.technicality ?: Technicality.UNKNOWN), null)
        }
        // Explicit Strava trail metadata outranks a stored automatic OSM result (manual, then Strava, then OSM).
        // `stravaTrail` honours `sport_type` first and only falls back to the legacy `type` when `sport_type` is absent.
        if (TerrainClassifier.stravaTrail(activity)) {
            return classify(activity, null, null)
        }
        val storedSource = activity.terrainSource
        // A stored new-activity default is persisted as NONE with a terrain (existing DB check constraints do not
        // accept a new enum value); only the derived classification calls it DEFAULT.
        val storedDefault = stored != null && storedSource == TerrainSource.NONE && !activity.terrainConfirmed
        val storedOsm = stored != null && storedSource == TerrainSource.OSM
        if ((storedDefault || storedOsm) && (osm == null || !osm.reliable)) {
            return TerrainClassification(
                terrain = stored,
                technicality = activity.technicality ?: Technicality.UNKNOWN,
                source = if (storedDefault) TerrainSource.DEFAULT else TerrainSource.OSM,
                confidence = activity.terrainConfidence ?: TerrainConfidence.MEDIUM,
                confirmed = false,
                suggestion = null,
                evidence = listOf(if (storedDefault) "default_stored" else "osm_stored"),
            )
        }
        return classify(activity, override = null, osm = osm)
    }

    /**
     * Words that hint at a trail-like run. Matched case-insensitively at the start of a word, so `trail`, `trailrun`
     * and `trailtocht` match while `trainer` does not. A hint only ever produces a suggestion, never a classification:
     * an event name or a location with "trail" in it stays a false positive the user can reject.
     */
    val TITLE_KEYWORDS: List<String> = listOf(
        "trail", "trailrun", "trailrunning", "trailtocht", "bosloop", "boslopen", "bosparcours",
        "onverhard", "offroad", "off-road", "veldloop", "crosscountry", "cross-country", "bergloop", "duinloop",
    )

    fun titleHint(name: String?): String? {
        val text = name?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (text.isEmpty()) return null
        return TITLE_KEYWORDS.firstOrNull { keyword ->
            Regex("(?<![a-z])" + Regex.escape(keyword)).containsMatchIn(text)
        }
    }

    /** Explicit Strava trail metadata. `sport_type` is authoritative; `type` only counts when `sport_type` is absent. */
    fun stravaTrail(activity: Activity): Boolean {
        val sport = activity.sportType?.takeIf { it.isNotBlank() }
        return if (sport != null) sport == "TrailRun" else activity.type == "TrailRun"
    }

    fun classify(
        activity: Activity,
        override: TerrainOverride? = null,
        osm: OsmTerrainAssessment? = null,
    ): TerrainClassification {
        val titleHint = titleHint(activity.name)
        if (override != null) {
            return TerrainClassification(
                terrain = override.terrain,
                technicality = override.technicality,
                source = TerrainSource.MANUAL,
                confidence = TerrainConfidence.HIGH,
                confirmed = true,
                suggestion = null,
                evidence = buildList {
                    add("manual")
                    titleHint?.let { add("title_hint:$it") }
                },
            )
        }
        val stravaTrail = stravaTrail(activity)
        if (stravaTrail) {
            return TerrainClassification(
                terrain = Terrain.TRAIL,
                technicality = Technicality.UNKNOWN,
                source = TerrainSource.STRAVA,
                confidence = TerrainConfidence.HIGH,
                confirmed = false,
                suggestion = null,
                evidence = buildList {
                    add("strava_trail_run")
                    titleHint?.let { add("title_hint:$it") }
                },
            )
        }
        val reliableOsm = osm?.takeIf { it.reliable && it.terrain != Terrain.UNKNOWN }
        if (reliableOsm != null) {
            // A title hint that clearly contradicts reliable map data is a reason not to classify automatically.
            val conflict = titleHint != null && reliableOsm.terrain == Terrain.ROAD
            if (!conflict) {
                return TerrainClassification(
                    terrain = reliableOsm.terrain,
                    technicality = Technicality.UNKNOWN,
                    source = TerrainSource.OSM,
                    confidence = reliableOsm.confidence,
                    confirmed = false,
                    suggestion = null,
                    evidence = listOf("osm:" + reliableOsm.reasons.joinToString(",")),
                )
            }
            return TerrainClassification(
                terrain = Terrain.UNKNOWN,
                technicality = Technicality.UNKNOWN,
                source = TerrainSource.NONE,
                confidence = TerrainConfidence.NONE,
                confirmed = false,
                suggestion = TerrainSuggestion(
                    terrain = reliableOsm.terrain,
                    reason = "kaartgegevens wijzen op ${reliableOsm.terrain.label}, maar de naam noemt \"$titleHint\": controleer",
                    binding = false,
                    confidence = reliableOsm.confidence,
                ),
                evidence = listOf("title_conflict:osm", "title_hint:$titleHint"),
            )
        }
        val suggestion = when {
            osm != null && osm.terrain != Terrain.UNKNOWN && !osm.reliable ->
                TerrainSuggestion(
                    terrain = osm.terrain,
                    reason = "kaartgegevens onvoldoende betrouwbaar (${osm.reasons.joinToString(", ")})",
                    binding = false,
                    confidence = TerrainConfidence.LOW,
                )
            titleHint != null ->
                TerrainSuggestion(
                    terrain = Terrain.TRAIL,
                    reason = "naam bevat \"$titleHint\"",
                    binding = false,
                    confidence = TerrainConfidence.LOW,
                )
            osm != null && osm.terrain == Terrain.UNKNOWN && osm.reasons.isNotEmpty() ->
                TerrainSuggestion(
                    terrain = Terrain.UNKNOWN,
                    reason = "kaartgegevens niet bruikbaar: ${osm.reasons.joinToString(", ")}",
                    binding = false,
                    confidence = TerrainConfidence.NONE,
                )
            else -> null
        }
        return TerrainClassification(
            terrain = Terrain.UNKNOWN,
            technicality = Technicality.UNKNOWN,
            source = TerrainSource.NONE,
            confidence = TerrainConfidence.NONE,
            confirmed = false,
            suggestion = suggestion,
            evidence = listOfNotNull(titleHint?.let { "title_hint:$it" }, osm?.let { "osm_unreliable" }),
        )
    }
}

/** Cohort rules: ROAD, TRAIL, MIXED and UNKNOWN are four separate groups; none of them may be mixed with another. */
object TerrainCohort {
    fun compatible(a: Terrain, b: Terrain): Boolean = a == b

    /** The largest group; ties resolve in the order ROAD, TRAIL, MIXED, UNKNOWN. */
    fun dominant(terrains: List<Terrain>): Terrain? {
        if (terrains.isEmpty()) return null
        val counts = terrains.groupingBy { it }.eachCount()
        val order = listOf(Terrain.ROAD, Terrain.TRAIL, Terrain.MIXED, Terrain.UNKNOWN)
        return order.maxWithOrNull(compareBy<Terrain> { counts[it] ?: 0 }.thenBy { -order.indexOf(it) })
    }

    /** Short Dutch note that says within which terrain class a comparison was made. */
    fun note(cohort: Terrain, included: Int, excludedOther: Int): String {
        val base = "Vergeleken binnen terreinklasse ${cohort.label} ($included runs)."
        return if (excludedOther > 0) "$base $excludedOther runs uit een andere of onbekende terreinklasse deden niet mee." else base
    }
}

/** The terrain fields as stored on one activity row. Kept together so adapter and tests share the same mapping. */
data class StoredTerrain(
    val terrain: Terrain? = null,
    val technicality: Technicality? = null,
    val source: TerrainSource? = null,
    val confidence: TerrainConfidence? = null,
    val confirmed: Boolean = false,
) {
    companion object {
        fun of(a: Activity) = StoredTerrain(a.terrain, a.technicality, a.terrainSource, a.terrainConfidence, a.terrainConfirmed)

        val EMPTY = StoredTerrain()
    }
}

/**
 * Sync rules for terrain fields. A manual confirmation is never overwritten by a Strava sync or automatic detection:
 * an incoming activity from Strava carries no terrain fields, so the stored choice stays. A new explicit manual save
 * (incoming confirmed) replaces the old choice; a stored automatic OSM result survives a sync that has no terrain.
 */
object TerrainPersistence {
    fun merge(incoming: StoredTerrain, existing: StoredTerrain?): StoredTerrain {
        if (incoming.confirmed && incoming.terrain != null) return incoming
        if (existing?.confirmed == true && existing.terrain != null) return existing
        return if (incoming.terrain != null) incoming else existing ?: incoming
    }
}

/** One historical activity that may be classified wrongly, with the reason the user sees on the review page. */
data class TerrainReviewCandidate(
    val activity: Activity,
    val classification: TerrainClassification,
    val reasons: List<String>,
    /** True when the trail hint comes from the title, so these come first on the review page. */
    val titleHint: Boolean,
)

/**
 * Historical review (plan 2.3 §4): lists runs that may be misclassified without changing anything automatically.
 * The name is only a signal, so a title hint never classifies a run on its own; it puts the run on the list and the
 * user confirms or changes it. Runs already confirmed by hand are left out.
 */
object TerrainReview {
    fun candidates(activities: List<Activity>): List<TerrainReviewCandidate> = activities.mapNotNull { a ->
        if (a.terrainConfirmed) return@mapNotNull null
        val hint = TerrainClassifier.titleHint(a.name)
        val stravaTrail = TerrainClassifier.stravaTrail(a)
        if (hint == null && !stravaTrail) return@mapNotNull null
        val c = TerrainClassifier.resolve(a)
        val reasons = buildList {
            if (hint != null) add("naam bevat \"$hint\"")
            if (stravaTrail) add("Strava registreerde sport_type TrailRun")
            add("huidige classificatie: ${c.terrain.label} (${c.source.label})")
        }
        TerrainReviewCandidate(a, c, reasons, titleHint = hint != null)
    }.sortedWith(compareByDescending<TerrainReviewCandidate> { it.titleHint }.thenByDescending { it.activity.startDate })

    /** All runs without a known terrain class, for the bulk classification view. Excludes manual confirmations. */
    fun unknown(activities: List<Activity>): List<TerrainReviewCandidate> = activities.mapNotNull { a ->
        if (a.terrainConfirmed) return@mapNotNull null
        val c = TerrainClassifier.resolve(a)
        if (c.terrain != Terrain.UNKNOWN) return@mapNotNull null
        val hint = TerrainClassifier.titleHint(a.name)
        val reasons = buildList {
            if (hint != null) add("naam bevat \"$hint\" (alleen een signaal)")
            add("terreinklasse onbekend: kies of bevestig hieronder")
        }
        TerrainReviewCandidate(a, c, reasons, titleHint = hint != null)
    }.sortedWith(compareByDescending<TerrainReviewCandidate> { it.titleHint }.thenByDescending { it.activity.startDate })
}
