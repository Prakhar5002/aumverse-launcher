package com.prakhar.calmlauncher

import org.json.JSONArray
import org.json.JSONObject

/**
 * Removes every trace of hidden apps from a settings backup, so the exported file can't reveal which apps are
 * hidden. App keys appear as: items of "\n"-joined lists (favourites, recents), set members, "app:<key>"
 * shortcuts, plain values (swipe targets), JSON array items, JSON object names, and iOS layout app items {"k": key}.
 */
object BackupScrub {

    /** [v] without hidden apps; null means "leave this setting out of the backup". */
    fun value(v: Any?, hidden: Set<String>): Any? {
        if (hidden.isEmpty()) return v
        return when (v) {
            is Set<*> -> v.map { it.toString() }.filter { !isHidden(it, hidden) }.toSet()
            is String -> string(v, hidden)
            else -> v
        }
    }

    private fun isHidden(s: String, hidden: Set<String>) = s in hidden || (s.startsWith("app:") && s.removePrefix("app:") in hidden)

    private fun string(s: String, hidden: Set<String>): String? {
        if (hidden.none { it in s }) return s // the common case: nothing to remove
        val t = s.trim()
        if (t.startsWith("{")) runCatching { return array(JSONArray().put(JSONObject(t)), hidden).optJSONObject(0)?.toString() }
        if (t.startsWith("[")) runCatching { return array(JSONArray(t), hidden).toString() }
        val kept = s.split('\n').filter { !isHidden(it, hidden) }
        return if (kept.isEmpty()) null else kept.joinToString("\n")
    }

    private fun obj(o: JSONObject, hidden: Set<String>): JSONObject {
        val out = JSONObject()
        for (k in o.keys()) {
            if (k in hidden) continue // e.g. {key: folder} maps
            out.put(k, any(o.get(k), hidden) ?: continue)
        }
        return out
    }

    private fun array(a: JSONArray, hidden: Set<String>): JSONArray {
        val out = JSONArray()
        for (i in 0 until a.length()) {
            val e = a.get(i)
            if (e is String && isHidden(e, hidden)) continue
            if (e is JSONObject && e.optString("k") in hidden) continue // an iOS home-screen app item
            out.put(any(e, hidden) ?: continue)
        }
        return out
    }

    private fun any(e: Any?, hidden: Set<String>): Any? = when (e) {
        is JSONObject -> obj(e, hidden)
        is JSONArray -> array(e, hidden)
        is String -> if (isHidden(e, hidden)) null else e
        else -> e
    }
}
