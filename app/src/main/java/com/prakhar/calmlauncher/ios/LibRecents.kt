package com.prakhar.calmlauncher.ios

/**
 * The App Library's "Recents" tile, always first: new installs first (newest first), then apps opened lately,
 * then the most-opened ones. Unlike the category folders it repeats apps that also live in a folder.
 */
object LibRecents {
    const val TITLE = "Recents"
    const val LIMIT = 12
    /** An install counts as new for this long. */
    const val NEW_FOR_MS = 7L * 24 * 60 * 60 * 1000
    /** How many of the latest opens come before the most-used ones. */
    const val LATEST = 4

    /**
     * [installedAt]: key → first install time (ms) for every app that may show; [recent]: newest-first opens;
     * [counts]: key → times opened. Hidden apps are never in [installedAt], so they never show.
     */
    fun keys(installedAt: Map<String, Long>, recent: List<String>, counts: Map<String, Int>, now: Long, limit: Int = LIMIT): List<String> {
        val fresh = installedAt.filter { (_, t) -> t in (now - NEW_FOR_MS)..now }.entries.sortedByDescending { it.value }.map { it.key }
        val latest = recent.filter { it in installedAt }.take(LATEST)
        val most = counts.filter { (k, c) -> c > 0 && k in installedAt }.entries.sortedByDescending { it.value }.map { it.key }
        return (fresh + latest + most + recent.filter { it in installedAt }).distinct().take(limit)
    }
}
