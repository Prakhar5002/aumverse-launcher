package com.prakhar.calmlauncher

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** SharedPreferences wrapper. Writes are async (apply). Also handles backup/restore as JSON. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("calm", Context.MODE_PRIVATE)
    private val counts = context.getSharedPreferences("calm_counts", Context.MODE_PRIVATE)

    var favourites: List<String>
        get() = sp.getString(FAV, "").orEmpty().split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString(FAV, v.joinToString("\n")).apply()

    var hidden: Set<String>
        get() = sp.getStringSet(HIDDEN, emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet(HIDDEN, v).apply()

    /** Apps that show a short "pause" before opening. */
    var mindful: Set<String>
        get() = sp.getStringSet(MINDFUL, emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet(MINDFUL, v).apply()

    var autoKeyboard by bool("auto_keyboard", true)
    var showIcons by bool("show_icons", true)
    /** 0 = off, 1 = white (themed), 2 = original colour. Default: original (testing). */
    var iconMode by int("icon_mode", 2)
    var showBattery by bool("show_battery", true)
    var showScreenTime by bool("show_screen_time", false)
    var notificationDots by bool("notification_dots", false)
    var contactsInSearch by bool("contacts_in_search", false)

    var swipeLeft by string("swipe_left")
    var swipeRight by string("swipe_right")

    /** Index into FONT_FAMILIES / SIZES in MainActivity. */
    var font by int("font", 1)
    var textSize by int("text_size", 1)
    /** 0 = Stacked, 1 = Classic, 2 = Words. */
    var clockStyle by int("clock_style", 0)
    /** Home favourites: text size in sp (icons follow it) and a spacing step (index into SPACING in MainActivity). */
    var homeAppSp by int("home_app_sp", 26)
    var homeSpacing by int("home_spacing", 3)
    /** App list layout: 0 = list, 4 or 5 = grid with that many columns. */
    var drawerGrid by int("drawer_grid", 0)
    /** Corner button actions (see CornerAction in MainActivity); "app:<key>" opens that app. */
    var cornerLeft by string("corner_left")
    var cornerRight by string("corner_right")

    // Weather (Modern / Weather clock styles). City typed by the user; no location permission.
    var weatherCity by string("weather_city")
    var weatherLat by string("weather_lat")
    var weatherLon by string("weather_lon")
    var weatherCache by string("weather_cache") // "tempC|code|isDay|fetchedAtMillis"

    /** Widget ids bound to our AppWidgetHost. Device-specific, so never exported. */
    var widgets: List<Int>
        get() = sp.getString(WIDGETS, "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        set(v) = sp.edit().putString(WIDGETS, v.joinToString(",")).apply()

    // ---- launch counts, for "most used first" in search ----
    fun bump(key: String) = counts.edit().putInt(key, counts.getInt(key, 0) + 1).apply()
    fun allCounts(): Map<String, Int> = counts.all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()

    // ---- backup / restore ----
    fun export(): String = JSONObject()
        .put("app", "calm-launcher").put("version", 1)
        .put("settings", dump(sp, skip = setOf(WIDGETS)))
        .put("counts", dump(counts, skip = emptySet()))
        .toString(2)

    /** Throws on a file that isn't a Calm backup, so the caller can show an error. */
    fun import(text: String) {
        val o = JSONObject(text)
        require(o.optString("app") == "calm-launcher") { "Not an AumVerse Launcher backup" }
        load(sp, o.getJSONObject("settings"), keep = setOf(WIDGETS))
        o.optJSONObject("counts")?.let { load(counts, it, keep = emptySet()) }
    }

    private fun dump(p: SharedPreferences, skip: Set<String>): JSONObject {
        val out = JSONObject()
        for ((k, v) in p.all) {
            if (k in skip) continue
            val e = JSONObject()
            when (v) {
                is String -> e.put("s", v)
                is Boolean -> e.put("b", v)
                is Int -> e.put("i", v)
                is Long -> e.put("l", v)
                is Set<*> -> e.put("set", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            out.put(k, e)
        }
        return out
    }

    private fun load(p: SharedPreferences, o: JSONObject, keep: Set<String>) {
        val ed = p.edit()
        p.all.keys.filter { it !in keep }.forEach { ed.remove(it) }
        for (k in o.keys()) {
            if (k in keep) continue
            val e = o.getJSONObject(k)
            when {
                e.has("s") -> ed.putString(k, e.getString("s"))
                e.has("b") -> ed.putBoolean(k, e.getBoolean("b"))
                e.has("i") -> ed.putInt(k, e.getInt("i"))
                e.has("l") -> ed.putLong(k, e.getLong("l"))
                e.has("set") -> {
                    val a = e.getJSONArray("set")
                    ed.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet())
                }
            }
        }
        ed.commit()
    }

    // ---- tiny property delegates ----
    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            sp.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, def: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getInt(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) =
            sp.edit().putInt(key, value).apply()
    }

    private fun string(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, String?> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getString(key, null)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String?) =
            sp.edit().putString(key, value).apply()
    }

    private companion object {
        const val FAV = "favourites"
        const val HIDDEN = "hidden"
        const val MINDFUL = "mindful"
        const val WIDGETS = "widgets"
    }
}
