package com.prakhar.calmlauncher.ios

import android.content.pm.ApplicationInfo

/** Input for App Library grouping (built from AppEntry + ApplicationInfo by the UI). */
data class LibApp(val key: String, val label: String, val category: Int, val installedAt: Long, val isWork: Boolean)

data class LibGroup(val title: String, val keys: List<String>)

/**
 * iOS-style App Library groups from Android's own app categories. Fixed order; empty groups omitted.
 * "Recently Added" (last 14 days, newest first, max 8) repeats apps that also appear in their category.
 */
object AppCategories {
    private const val RECENT_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
    private const val RECENT_MAX = 8

    private val order: List<Pair<String, Set<Int>>> = listOf(
        "Social" to setOf(ApplicationInfo.CATEGORY_SOCIAL),
        "Entertainment" to setOf(ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE),
        "Productivity" to setOf(ApplicationInfo.CATEGORY_PRODUCTIVITY),
        "Maps & Navigation" to setOf(ApplicationInfo.CATEGORY_MAPS),
        "News" to setOf(ApplicationInfo.CATEGORY_NEWS),
        "Games" to setOf(ApplicationInfo.CATEGORY_GAME),
        "Accessibility" to setOf(ApplicationInfo.CATEGORY_ACCESSIBILITY),
    )

    /**
     * [custom] = the user's own App Library folders (shown right after "Recently Added", even when empty).
     * Apps filed in a custom folder leave the automatic categories; keys of uninstalled apps are dropped.
     */
    fun group(apps: List<LibApp>, now: Long, custom: List<LibGroup> = emptyList()): List<LibGroup> {
        val out = ArrayList<LibGroup>()
        val recent = apps.filter { !it.isWork && now - it.installedAt in 0..RECENT_WINDOW_MS }
            .sortedByDescending { it.installedAt }.take(RECENT_MAX).map { it.key }
        if (recent.isNotEmpty()) out += LibGroup("Recently Added", recent)
        val present = apps.associateBy { it.key }
        val mine = custom.map { g -> LibGroup(g.title, g.keys.filter { it in present }.sortedBy { present[it]!!.label.lowercase() }) }
        out += mine
        val filed = mine.flatMap { it.keys }.toSet()
        val personal = apps.filterNot { it.isWork || it.key in filed }
        val known = order.flatMap { it.second }.toSet()
        for ((title, cats) in order) {
            val keys = personal.filter { it.category in cats }.sortedBy { it.label.lowercase() }.map { it.key }
            if (keys.isNotEmpty()) out += LibGroup(title, keys)
        }
        val work = apps.filter { it.isWork && it.key !in filed }.sortedBy { it.label.lowercase() }.map { it.key }
        if (work.isNotEmpty()) out += LibGroup("Work", work)
        val other = personal.filter { it.category !in known }.sortedBy { it.label.lowercase() }.map { it.key }
        if (other.isNotEmpty()) out += LibGroup("Other", other)
        return out
    }
}
