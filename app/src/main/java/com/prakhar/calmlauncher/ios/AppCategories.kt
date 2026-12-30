package com.prakhar.calmlauncher.ios

import android.content.pm.ApplicationInfo

/** Input for App Library grouping (built from AppEntry + ApplicationInfo by the UI). */
data class LibApp(val key: String, val label: String, val category: Int, val isWork: Boolean)

data class LibGroup(val title: String, val keys: List<String>)

/**
 * iOS-style App Library groups from Android's own app categories. Fixed order; empty groups omitted.
 * An app is in at most one group (so there's no "Recently Added", which would repeat apps shown elsewhere);
 * apps the user took out of every folder are in none, and are found through search.
 */
object AppCategories {
    private val order: List<Pair<String, Set<Int>>> = listOf(
        "Social" to setOf(ApplicationInfo.CATEGORY_SOCIAL),
        "Entertainment" to setOf(ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE),
        "Productivity" to setOf(ApplicationInfo.CATEGORY_PRODUCTIVITY),
        "Maps & Navigation" to setOf(ApplicationInfo.CATEGORY_MAPS),
        "News" to setOf(ApplicationInfo.CATEGORY_NEWS),
        "Games" to setOf(ApplicationInfo.CATEGORY_GAME),
        "Accessibility" to setOf(ApplicationInfo.CATEGORY_ACCESSIBILITY),
    )

    private const val WORK = "Work"
    private const val OTHER = "Other"

    /** [moved] value for an app the user took out of every folder. */
    const val NO_FOLDER = ""

    /** Every automatic group, in display order. Apps can be moved into any of them (empty ones included). */
    val builtIn: List<String> = order.map { it.first } + WORK + OTHER

    /**
     * [custom] = the user's own App Library folders (shown first, even when empty).
     * [moved] = app key → built-in group the user moved it to (overrides Android's category), or [NO_FOLDER].
     * [deleted] = built-in groups the user deleted: their apps (now and future) are in no folder.
     * An app lands in at most one group: a custom folder first (the earliest one, if saved data lists it twice),
     * then a move, then its own category (work apps → "Work", unknown → "Other"). Keys of uninstalled apps are dropped.
     */
    fun group(
        apps: List<LibApp>,
        custom: List<LibGroup> = emptyList(),
        moved: Map<String, String> = emptyMap(),
        deleted: Set<String> = emptySet(),
    ): List<LibGroup> {
        val out = ArrayList<LibGroup>()
        val present = apps.associateBy { it.key }
        val filed = HashSet<String>()
        for (g in custom) {
            val keys = g.keys.filter { it in present && filed.add(it) } // add() is false for an app already filed
            out += LibGroup(g.title, keys.sortedBy { present[it]!!.label.lowercase() })
        }
        val byTitle = apps.filterNot { it.key in filed }.groupBy { a ->
            val m = moved[a.key]
            if (m == NO_FOLDER) NO_FOLDER else m?.takeIf { it in builtIn } ?: when {
                a.isWork -> WORK
                else -> order.firstOrNull { a.category in it.second }?.first ?: OTHER
            }
        }
        for (title in builtIn - deleted) {
            val keys = byTitle[title].orEmpty().sortedBy { it.label.lowercase() }.map { it.key }
            if (keys.isNotEmpty()) out += LibGroup(title, keys)
        }
        return out
    }

    /**
     * The user's drag-and-drop order: groups named in [order] come first, in that order; the rest (e.g. a
     * folder made after the last drag) keep their default order after them.
     */
    fun ordered(groups: List<LibGroup>, order: List<String>): List<LibGroup> {
        val pos = order.withIndex().associate { it.value to it.index }
        return groups.withIndex()
            .sortedWith(compareBy({ pos[it.value.title] ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
    }

    /**
     * New saved order after dropping the tile at [from] onto [to]: the two swap places. Folders not on screen
     * (e.g. empty built-ins) stay in the list, after the shown ones, so they have a place when they fill up again.
     */
    fun reorder(shown: List<String>, from: Int, to: Int, saved: List<String>): List<String> =
        (swapped(shown, from, to) + saved + builtIn).distinct()

    /** [list] with the items at [a] and [b] exchanged (drag one onto the other); out-of-range indices change nothing. */
    fun <T> swapped(list: List<T>, a: Int, b: Int): List<T> {
        if (a !in list.indices || b !in list.indices || a == b) return list
        return list.toMutableList().apply { this[a] = list[b]; this[b] = list[a] }
    }

    /** Apps inside each group in the user's dragged order; apps not in the saved list follow, A to Z. */
    fun arranged(groups: List<LibGroup>, appOrder: Map<String, List<String>>): List<LibGroup> = groups.map { g ->
        val saved = appOrder[g.title] ?: return@map g
        val pos = saved.withIndex().associate { it.value to it.index }
        LibGroup(g.title, g.keys.withIndex().sortedWith(compareBy({ pos[it.value] ?: Int.MAX_VALUE }, { it.index })).map { it.value })
    }

    /**
     * Saved folder order after folder [from] becomes [to] (renamed, or turned into a built-in): [to] takes
     * [from]'s place. If nothing was dragged yet, [shown] (today's on-screen order) is saved so it can't jump.
     */
    fun renamedInOrder(saved: List<String>, shown: List<String>, from: String, to: String): List<String> {
        val base = if (from in saved) saved else (shown + saved).distinct()
        return base.filter { it != to }.map { if (it == from) to else it }
    }

    /**
     * The built-in group [name] refers to (its own title or the name it's shown under, case-insensitive), if that
     * group isn't on screen now ([visible] = titles shown) because it's empty or deleted. Lets "New folder" bring
     * it back rather than refuse a name the user can't see anywhere.
     */
    fun hiddenBuiltIn(name: String, visible: Collection<String>, shownName: (String) -> String): String? {
        val n = name.trim()
        return builtIn.firstOrNull { t -> (t.equals(n, true) || shownName(t).equals(n, true)) && t !in visible }
    }

    /**
     * Gives each custom folder a name no other folder has (case-insensitive), adding " 2", " 3"… where a name is
     * [reserved] (a built-in folder's) or already used by an earlier custom folder. Unchanged list if all are unique.
     */
    fun uniqueTitles(custom: List<LibGroup>, reserved: Collection<String>): List<LibGroup> {
        val used = reserved.map { it.lowercase() }.toMutableSet()
        return custom.map { g ->
            var title = g.title
            var n = 2
            while (title.lowercase() in used) title = "${g.title} ${n++}"
            used += title.lowercase()
            if (title == g.title) g else LibGroup(title, g.keys)
        }
    }
}
