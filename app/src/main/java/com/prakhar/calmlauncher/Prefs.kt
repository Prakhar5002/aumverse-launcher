package com.prakhar.calmlauncher

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** SharedPreferences wrapper. Writes are async (apply). Also handles backup/restore as JSON. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("calm", Context.MODE_PRIVATE)
    private val counts = context.getSharedPreferences("calm_counts", Context.MODE_PRIVATE)

    init { dropLegacy() }

    /** Settings no longer used (removed AumVerse clock/weather widgets, retired options): cleared on start and after a restore. */
    private fun dropLegacy() {
        val legacy = listOf("weather_forecast", "weather_forecast_at", "world_zones", "show_icons", "clock_dy")
        if (legacy.any { sp.contains(it) }) sp.edit().apply { legacy.forEach { remove(it) } }.apply()
    }

    var favourites: List<String>
        get() = safe("") { sp.getString(FAV, "") }.orEmpty().split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString(FAV, v.joinToString("\n")).apply()

    var hidden: Set<String>
        get() = safe(emptySet()) { sp.getStringSet(HIDDEN, emptySet()) }!!.toSet()
        set(v) = sp.edit().putStringSet(HIDDEN, v).apply()

    /** Apps that show a short "pause" before opening. */
    var mindful: Set<String>
        get() = safe(emptySet()) { sp.getStringSet(MINDFUL, emptySet()) }!!.toSet()
        set(v) = sp.edit().putStringSet(MINDFUL, v).apply()

    var autoKeyboard by bool("auto_keyboard", false)
    /** The first-run "Choose your home" card was answered (or skipped because the launcher was already set up). */
    var onboarded by bool("onboarded", false)
    /** The first-run card is showing: if Android rebuilds the screen meanwhile, show it again. */
    var welcomePending by bool("welcome_pending", false)
    /**
     * Version 1.2.2 changed several Minimal defaults. Users updating from an older version keep what they had:
     * every setting they never touched is written with its old default, once. New installs skip this.
     */
    fun keepPreviousDefaults(swipeNone: String, rightCorner: String, clockLayoutTop: Int) {
        if (safe(true) { sp.getBoolean(DEFAULTS_V2, false) }) return
        val ed = sp.edit()
        fun keep(key: String, put: () -> Unit) { if (!sp.contains(key)) put() }
        keep("clock_style") { ed.putInt("clock_style", 0) }                       // Stacked (now Flip)
        keep("minimal_wallpaper") { ed.putBoolean("minimal_wallpaper", false) }   // black home (now wallpaper)
        keep("minimal_wallpaper_dim") { ed.putInt("minimal_wallpaper_dim", 60) }
        keep("minimal_wallpaper_blur") { ed.putInt("minimal_wallpaper_blur", 0) } // there was no blur
        keep("icon_size") { ed.putInt("icon_size", 100) }
        keep("drawer_grid") { ed.putInt("drawer_grid", 0) }                       // list (now grid)
        keep("auto_keyboard") { ed.putBoolean("auto_keyboard", true) }
        keep("corner_right") { ed.putString("corner_right", rightCorner) }        // Focus mode (now Camera)
        keep("swipe_left") { ed.putString("swipe_left", swipeNone) }              // unset used to do nothing
        keep("swipe_right") { ed.putString("swipe_right", swipeNone) }
        keep("clock_top") { ed.putInt("clock_top", clockLayoutTop) }              // clock where the layout puts it
        ed.putBoolean(DEFAULTS_V2, true).apply()
    }

    /** A new install starts on the current defaults: nothing to keep from an older version. */
    fun markDefaultsCurrent() = sp.edit().putBoolean(DEFAULTS_V2, true).apply()

    /** Nothing saved yet: a brand-new install (read before anything else writes). */
    fun isFresh(): Boolean = safe(false) { sp.all.isEmpty() }
    /** 0 = off, 1 = white (themed), 2 = original colour. Default: original (testing). */
    var iconMode by int("icon_mode", 2)
    var showBattery by bool("show_battery", true)
    var showScreenTime by bool("show_screen_time", false)
    var notificationDots by bool("notification_dots", false)
    var contactsInSearch by bool("contacts_in_search", false)

    var swipeLeft by string("swipe_left")
    /** Size the user picked for a widget, by widget id ("12=180;15=m"): Minimal height in dp, Today View s/m/l. */
    /** Per-widget frame (WidgetStyle.encode()), by widget id. Device-specific like the ids themselves. */
    var widgetStyles: Map<Int, String>
        get() = (safe(null) { sp.getString(WIDGET_STYLES, null) } ?: "").split(';').mapNotNull {
            val (k, v) = it.split('=').takeIf { p -> p.size == 2 } ?: return@mapNotNull null
            k.toIntOrNull()?.let { id -> id to v }
        }.toMap()
        set(v) = sp.edit().putString(WIDGET_STYLES, v.entries.joinToString(";") { "${it.key}=${it.value}" }).apply()

    var widgetSizes: Map<Int, String>
        get() = (safe(null) { sp.getString(WIDGET_SIZES, null) } ?: "").split(';').mapNotNull {
            val (k, v) = it.split('=').takeIf { p -> p.size == 2 } ?: return@mapNotNull null
            k.toIntOrNull()?.let { id -> id to v }
        }.toMap()
        set(v) = sp.edit().putString(WIDGET_SIZES, v.entries.joinToString(";") { "${it.key}=${it.value}" }).apply()
    /** Swipe up on Home. Minimal: 0 = app list, 1 = search. iOS: 0 = nothing, 1 = App Library, 2 = search (Spotlight). */
    var homeSwipeUp by int("home_swipe_up", 0)
    var iosSwipeUp by int("ios_swipe_up", 0)
    var swipeRight by string("swipe_right")

    /** Index into FONT_FAMILIES / SIZES in MainActivity. */
    var font by int("font", 1)
    var textSize by int("text_size", 1)
    /** Index into MainActivity.CLOCK_STYLES (0 = Stacked, 4 = Flip…; the retired 2 = Words reads as Stacked). */
    var clockStyle: Int
        get() = safe(4) { sp.getInt("clock_style", 4) }.let { if (it == 2) 0 else it } // Words was removed → Stacked; default Flip
        set(v) = sp.edit().putInt("clock_style", v).apply()
    /** Clock digits: thickness (font weight 100–900; 0 = the style's own) and width (percent, 100 = normal). */
    var clockWeight by int("clock_weight", 0)
    var clockStretch by int("clock_stretch", 100)

    /** Active home UI: "minimal" (default) or "ios". Unknown values fall back to minimal. */
    var uiStyle: String
        get() = normalizeStyle(safe(null) { sp.getString("ui_style", null) })
        set(v) = sp.edit().putString("ui_style", normalizeStyle(v)).apply()

    // iOS UI settings
    var iosLayout by string("ios_layout")
    var iosColumns by int("ios_columns", 4)
    var iosIconScale by int("ios_icon_scale", 100)
    var iosShowLabels by bool("ios_show_labels", true)
    var iosDock by bool("ios_dock", true)
    var iosAppLibrary by bool("ios_app_library", true)
    /** App Library starts with a "Recents" tile: new installs, then recently and often opened apps. */
    var iosLibRecents by bool("ios_lib_recents", true)
    /** iOS Today View (widgets page left of the first home page) and its items ("date", "battery", "w:<id>"). */
    var iosToday by bool("ios_today", true)
    /** iOS swipe down: true = notifications shade, false = search (Spotlight / App Library search). */
    var iosSwipeHomeShade by bool("ios_swipe_home_shade", false)
    var iosSwipeLibraryShade by bool("ios_swipe_library_shade", false)
    /** Apps listed under "Suggested Apps" in iOS Spotlight (empty = section off), in the order picked. Max 10. */
    var iosSuggested: List<String>
        get() = safe("") { sp.getString("ios_suggested", "") }.orEmpty().split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("ios_suggested", v.take(10).joinToString("\n")).apply()
    var iosTodayItems: String
        get() = safe(null) { sp.getString("ios_today_items", null) } ?: "date,battery"
        set(v) = sp.edit().putString("ios_today_items", v).apply()
    var iosNewAppsToHome by bool("ios_new_apps_to_home", true)
    var iosWallpaperDim by int("ios_wallpaper_dim", 0)
    /** Wallpaper blur radius in dp (0 = off). Needs Android cross-window blur support. */
    var iosWallpaperBlur by int("ios_wallpaper_blur", 0)
    /** User's own App Library folders: JSON [{"n":name,"ks":[keys]}]. */
    var iosLibFolders by string("ios_lib_folders")
    /** Apps the user moved between built-in App Library groups: JSON {key: group title}. */
    var iosLibMoved by string("ios_lib_moved")
    /** App Library folder order from drag and drop: JSON [titles]. */
    var iosLibOrder by string("ios_lib_order")
    /** App order inside App Library folders from drag and drop: JSON {title: [keys]}. */
    var iosLibAppOrder by string("ios_lib_app_order")
    /** Built-in App Library folders the user deleted: JSON [titles]. */
    var iosLibDeleted by string("ios_lib_deleted")
    /** New names the user gave built-in App Library folders: JSON {built-in title: name}. */
    var iosLibNames by string("ios_lib_names")
    /** Every launchable app key seen at the last app-list load; used to spot an app whose launcher activity changed. */
    var appKeys: Set<String>
        get() = safe(emptySet()) { sp.getStringSet("app_keys", emptySet()) }!!.toSet()
        set(v) = sp.edit().putStringSet("app_keys", v).apply()

    /** Rewrites every saved setting that mentions an app key in [map] (see [KeyRename]). */
    fun renameKeys(map: Map<String, String>) {
        if (map.isEmpty()) return
        val ed = sp.edit()
        for ((k, v) in sp.all) when (v) {
            is String -> KeyRename.inText(v, map).let { if (it != v) ed.putString(k, it) }
            is Set<*> -> { val s = v.map { it.toString() }.toSet(); KeyRename.inSet(s, map).let { if (it != s) ed.putStringSet(k, it) } }
        }
        ed.commit()
    }

    /** App keys the iOS UI has already seen, so it can tell a fresh install from an app removed from home. */
    var iosKnown: Set<String>
        get() = safe(emptySet()) { sp.getStringSet("ios_known", emptySet()) }!!.toSet()
        set(v) = sp.edit().putStringSet("ios_known", v).apply()
    /** Home favourites: text size in sp (icons follow it) and a spacing step (index into SPACING in MainActivity). */
    var homeAppSp by int("home_app_sp", 26)
    var homeSpacing by int("home_spacing", 3)
    var homeAlphaBar by bool("home_alpha_bar", true)
    /** Minimal: show the phone wallpaper behind home (dimmed) instead of plain black. */
    var minimalWallpaper by bool("minimal_wallpaper", true)
    /** Clock size on Minimal home, percent (auto-fit may still shrink it to keep apps on screen). */
    var clockScale by int("clock_scale", 100)
    /** Clock block offset on Minimal home, dp (clamped to the free space when applied). */
    var clockDx by int("clock_dx", 0)
    /** Clock block's top on home, dp from the top of home; -1 = default (layout) position. */
    var clockTop by int("clock_top", -1)
    /** Home apps block: sideways offset (dp) and top (dp from home top; -1 = default). */
    var favX by int("fav_x", 0)
    var favTop by int("fav_top", -1)
    /** App icon size for home apps and the list layout, percent. */
    var iconSize by int("icon_size", 120)
    var showRecents by bool("show_recents", true)
    /** Animations on (default) or off to save battery / GPU work. */
    var animations by bool("animations", true)
    /** Index into [ClockTheme.NAMES]; 0 = Auto (picked from the wallpaper). */
    var clockColor by int("clock_color", 0)
    /** Recently opened app keys, newest first (see [Recents]). */
    var recentApps: List<String>
        get() = safe("") { sp.getString("recent_apps", "") }.orEmpty().split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("recent_apps", v.joinToString("\n")).apply()
    var minimalWallpaperDim by int("minimal_wallpaper_dim", 45)
    /** Minimal home wallpaper blur in dp (0 = off). Needs Android cross-window blur support. */
    var minimalWallpaperBlur by int("minimal_wallpaper_blur", 12)
    /** Focus mode keeps the screen on always (true) or only while charging (false). */
    var focusAlwaysOn by bool("focus_always_on", true)
    /** Strict lock = Android app pinning (also blocks Recents; Android asks to confirm every time). */
    var focusStrictLock by bool("focus_strict_lock", false)
    /** Focus mode is open (cleared only by Exit): pressing Home brings it back. */
    var focusActive by bool("focus_active", false)
    /** Boot count when Focus was turned on; after a reboot Focus is no longer "on". */
    var focusBoot by int("focus_boot", -1)
    /** Last page shown on Focus mode's right side (calendar, timer, media, widgets…). */
    var focusPage by int("focus_page", 0)
    /** Focus mode left side: 0 = digital clock, 1 = analog face. */
    var focusClockPage by int("focus_clock_page", 0)
    /** Pomodoro state, see [Pomodoro.encode]. */
    var focusPomodoro by string("focus_pomodoro")
    /** Widget ids on Focus mode's own widget host. Device-specific, so never exported. */
    var focusWidgets: List<Int>
        get() = safe("") { sp.getString(FOCUS_WIDGETS, "") }.orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        set(v) = sp.edit().putString(FOCUS_WIDGETS, v.joinToString(",")).apply()
    /** App list layout: 0 = list, 4 or 5 = grid with that many columns. */
    var drawerGrid by int("drawer_grid", 4)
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
        get() = safe("") { sp.getString(WIDGETS, "") }.orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        set(v) = sp.edit().putString(WIDGETS, v.joinToString(",")).apply()

    // ---- launch counts, for "most used first" in search ----
    fun bump(key: String) = counts.edit().putInt(key, counts.getInt(key, 0) + 1).apply()
    fun allCounts(): Map<String, Int> = counts.all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()

    // ---- backup / restore ----
    fun export(): String = JSONObject()
        .put("app", "calm-launcher").put("version", 1)
        // Hidden apps leave no trace: not in lists, layouts, recents or launch counts.
        .put("settings", dump(sp, skip = PRIVATE_KEYS, hidden = hidden))
        .put("counts", dump(counts, skip = hidden, hidden = hidden))
        .toString(2)

    /** Throws on a file that isn't a Calm backup, so the caller can show an error. */
    fun import(text: String) {
        val o = JSONObject(text)
        require(o.optString("app") == "calm-launcher") { "Not an AumVex backup" }
        load(sp, o.getJSONObject("settings"), keep = PRIVATE_KEYS)
        o.optJSONObject("counts")?.let { load(counts, it, keep = emptySet()) }
        dropLegacy() // an old backup may bring retired settings back
    }

    private fun dump(p: SharedPreferences, skip: Set<String>, hidden: Set<String>): JSONObject {
        val out = JSONObject()
        for ((k, raw) in p.all) {
            if (k in skip) continue
            val v = BackupScrub.value(raw, hidden) ?: continue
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

    /** A stored value of the wrong type (e.g. from a bad backup) reads as the default instead of crashing. */
    private inline fun <T> safe(def: T, read: () -> T): T = try { read() } catch (e: ClassCastException) { def }

    /** Clear Focus mode right now (synchronous): used when the app is crashing, so Home can't loop back into Focus. */
    fun clearFocusNow() { sp.edit().putBoolean("focus_active", false).commit() }

    // ---- tiny property delegates ----
    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = safe(def) { sp.getBoolean(key, def) }
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            sp.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, def: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = safe(def) { sp.getInt(key, def) }
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) =
            sp.edit().putInt(key, value).apply()
    }

    /** Hidden-apps PIN as "salt:hash" (see [HiddenPin]); never exported in backups. */
    var hiddenPin by string(HIDDEN_PIN)
    /** Wrong PIN attempts in a row, and the time (ms) until which PIN entry is locked; survive app restarts. */
    var hiddenFails by int(HIDDEN_FAILS, 0)
    /** Start a PIN lockout of [ms]. Saved as "wall-clock end|boot count|elapsed-time end". */
    fun lockHidden(ms: Long, boot: Int) = sp.edit().putString(HIDDEN_LOCK_UNTIL,
        "${System.currentTimeMillis() + ms}|$boot|${android.os.SystemClock.elapsedRealtime() + ms}").apply()

    fun clearHiddenLock() = sp.edit().remove(HIDDEN_LOCK_UNTIL).apply()

    /**
     * Milliseconds of PIN lockout left. Within the same boot the phone's uptime clock is used, so changing the
     * date/time can't end it early; after a restart it falls back to the wall clock.
     */
    fun hiddenLockLeft(boot: Int): Long {
        val parts = (safe(null) { sp.getString(HIDDEN_LOCK_UNTIL, null) } ?: return 0L).split('|')
        val wall = parts.getOrNull(0)?.toLongOrNull() ?: return 0L
        val sameBoot = parts.getOrNull(1)?.toIntOrNull() == boot
        val elapsed = parts.getOrNull(2)?.toLongOrNull()
        return if (sameBoot && elapsed != null) elapsed - android.os.SystemClock.elapsedRealtime()
        else wall - System.currentTimeMillis()
    }

    private fun string(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, String?> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): String? = safe(null) { sp.getString(key, null) }
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String?) =
            sp.edit().putString(key, value).apply()
    }

    companion object {
        fun normalizeStyle(raw: String?): String = if (raw == "ios") "ios" else "minimal"
        private const val FAV = "favourites"
        private const val DEFAULTS_V2 = "defaults_v2"
        private const val HIDDEN = "hidden"
        private const val MINDFUL = "mindful"
        private const val WIDGETS = "widgets"
        private const val FOCUS_WIDGETS = "focus_widgets"
        private const val HIDDEN_PIN = "hidden_pin"
        private const val HIDDEN_FAILS = "hidden_fails"
        private const val WIDGET_SIZES = "widget_sizes"
        private const val WIDGET_STYLES = "widget_styles"
        private const val HIDDEN_LOCK_UNTIL = "hidden_lock_until"
        /**
         * Never written to a backup file, and this phone's own values are kept on restore:
         * widget ids (device-specific), and the hidden-apps list + PIN + lockout (private: a backup must
         * neither reveal which apps are hidden nor un-hide them).
         */
        private val PRIVATE_KEYS = setOf(WIDGETS, FOCUS_WIDGETS, "ios_today_items", HIDDEN, HIDDEN_PIN, HIDDEN_FAILS, HIDDEN_LOCK_UNTIL, WIDGET_SIZES, WIDGET_STYLES)
    }
}
