package com.running.analysis

/**
 * Everything the AI panel needs for one page (improvement plan 3.5): one title, one prompt text and a file name for
 * the download. One route feeds the panel, so every page speaks the same shape.
 */
data class PromptContext(
    val title: String,
    val text: String,
    val downloadName: String,
)

/** One page the panel knows. The key travels through the URL (`GET /ai/prompt?page=...`); it never reaches the AI. */
enum class PromptPage(val key: String) {
    TODAY("today"),
    WEEK("week"),
    PLAN("plan"),
    NEXT_TRAINING("nextTraining"),
    COMPARE_RUNS("compareRuns"),
    COMPARE_PERIODS("comparePeriods"),
    BLOCKS("blocks"),
    ACTIVITY("activity"),
    LOAD("load"),
    LOAD_RESPONSE("loadResponse"),
    RECOVERY("recovery"),
    PERFORMANCE("performance"),
    PATTERNS("patterns"),
    RACE("race"),
    PAIN("pain"),
    DEVIATIONS("deviations"),
    SLEEP("sleep"),
    ;

    companion object {
        fun of(key: String?): PromptPage? = entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}
