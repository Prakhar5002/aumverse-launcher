package com.prakhar.calmlauncher

/**
 * App keys are "pkg/cls#userSerial". Some apps change their launcher activity (an update, or an icon swap done
 * with activity-aliases), which changes the key. Without this, the launcher saw "app removed" + "new app added":
 * the app left its folder and landed on the Home Screen. This finds such renames and rewrites saved settings.
 */
object KeyRename {

    /** The part that stays the same across a rename: package and user, "pkg#serial". */
    fun owner(key: String): String = key.substringBefore('/') + "#" + key.substringAfterLast('#')

    /**
     * Old key → new key, for each package+user that lost exactly one key and gained exactly one since [saved].
     * Anything less clear (several launcher activities changed at once) is left alone.
     */
    fun plan(saved: Set<String>, present: Set<String>): Map<String, String> {
        val gone = (saved - present).groupBy(::owner)
        val added = (present - saved).groupBy(::owner)
        return gone.mapNotNull { (o, olds) ->
            val news = added[o] ?: return@mapNotNull null
            if (olds.size == 1 && news.size == 1) olds[0] to news[0] else null
        }.toMap()
    }

    /** A saved value with every whole key from [map] replaced (lists, "app:<key>", JSON, plain values). */
    fun inText(s: String, map: Map<String, String>): String {
        var out = s
        for ((old, new) in map) {
            if (old !in out) continue
            // A key ends before a non-digit (so "#1" never matches inside "#10") and starts after a non-key char.
            out = Regex("(?<![A-Za-z0-9_.$])" + Regex.escape(old) + "(?![0-9])").replace(out, Regex.escapeReplacement(new))
        }
        return out
    }

    fun inSet(set: Set<String>, map: Map<String, String>): Set<String> = set.map { inText(it, map) }.toSet()
}
