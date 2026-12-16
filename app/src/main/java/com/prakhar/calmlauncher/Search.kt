package com.prakhar.calmlauncher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.Contacts
import android.provider.Settings
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/** One row in the app list / search results. */
sealed class Row {
    data class App(val app: AppEntry) : Row()
    data class Calc(val value: String) : Row()
    data class Setting(val label: String, val action: String) : Row()
    /** "Search in Settings for …" — opens the Settings app search. */
    data class SettingsSearch(val query: String) : Row()
    data class Contact(val name: String, val uri: Uri) : Row()
    data class Web(val query: String) : Row()
    /** "AumVerse Launcher settings" (search for launcher / aumverse / home screen). */
    object LauncherSettings : Row()
    /** Letter heading in the A–Z list (not clickable). */
    data class Header(val letter: String) : Row()
    /** One row of the grid layout: up to N apps side by side. */
    data class GridRow(val apps: List<AppEntry>) : Row()
    /** "Recent" strip at the top of the A–Z list. */
    data class Recent(val apps: List<AppEntry>) : Row()
}

/** Small expression evaluator for the search box: + - * / % ^ and brackets. No network, no library. */
object Calculator {
    private val allowed = Regex("^[0-9.+\\-*/x×÷%^() ]+$")
    private const val OPS = "+-*/x×÷%^"

    fun evaluate(input: String): String? {
        val s = input.trim()
        if (s.length < 3 || !allowed.matches(s) || s.none { it.isDigit() } || s.drop(1).none { it in OPS }) return null
        return try {
            val v = Parser(s.replace('x', '*').replace('×', '*').replace('÷', '/')).parse()
            if (v.isNaN() || v.isInfinite()) null else format(v)
        } catch (e: Exception) {
            null
        }
    }

    private fun format(v: Double): String =
        if (v == floor(v) && abs(v) < 1e15) v.toLong().toString()
        else BigDecimal(v).round(MathContext(10)).stripTrailingZeros().toPlainString()

    private class Parser(private val s: String) {
        private var i = 0
        fun parse(): Double { val v = expr(); skip(); require(i == s.length); return v }
        private fun skip() { while (i < s.length && s[i] == ' ') i++ }
        private fun peek(): Char? { skip(); return if (i < s.length) s[i] else null }
        private fun expr(): Double {
            var v = term()
            while (true) when (peek()) {
                '+' -> { i++; v += term() }
                '-' -> { i++; v -= term() }
                else -> return v
            }
        }
        private fun term(): Double {
            var v = power()
            while (true) when (peek()) {
                '*' -> { i++; v *= power() }
                '/' -> { i++; v /= power() }
                '%' -> { i++; v %= power() }
                else -> return v
            }
        }
        private fun power(): Double {
            val b = unary()
            return if (peek() == '^') { i++; b.pow(power()) } else b
        }
        private fun unary(): Double = when (peek()) {
            '-' -> { i++; -unary() }
            '+' -> { i++; unary() }
            else -> primary()
        }
        private fun primary(): Double {
            if (peek() == '(') {
                i++
                val v = expr()
                require(peek() == ')'); i++
                return v
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            require(i > start)
            return s.substring(start, i).toDouble()
        }
    }
}

/**
 * Settings search: ~70 public Settings pages with everyday keywords. Results are ranked (label prefix >
 * keyword prefix > word inside), multi-word queries work ("dark mode"), and pages this phone can't open
 * are skipped so there are no dead links. Pure in-memory matching: nothing is queried in the background.
 */
object SettingShortcuts {
    private class S(val label: String, val action: String, vararg val words: String)

    private val all = listOf(
        // Connections
        S("Wi-Fi", Settings.ACTION_WIFI_SETTINGS, "wifi", "wi-fi", "wireless", "internet", "network", "hotspot nearby"),
        S("Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS, "bluetooth", "bt", "headphones", "earbuds", "pair", "buds", "watch"),
        S("Mobile networks", Settings.ACTION_WIRELESS_SETTINGS, "mobile data", "mobile network", "sim", "cellular", "5g", "4g", "lte", "network mode"),
        S("Roaming", Settings.ACTION_DATA_ROAMING_SETTINGS, "roaming", "international"),
        S("Network operators", Settings.ACTION_NETWORK_OPERATOR_SETTINGS, "operator", "carrier", "jio", "airtel", "vi"),
        S("Data usage", Settings.ACTION_DATA_USAGE_SETTINGS, "data usage", "data saver", "data limit"),
        S("Hotspot & tethering", "android.settings.TETHER_SETTINGS", "hotspot", "tether", "tethering", "share internet"),
        S("Airplane mode", Settings.ACTION_AIRPLANE_MODE_SETTINGS, "airplane", "flight", "aeroplane"),
        S("NFC", Settings.ACTION_NFC_SETTINGS, "nfc"),
        S("Tap & pay", Settings.ACTION_NFC_PAYMENT_SETTINGS, "tap to pay", "contactless", "payment", "gpay", "wallet"),
        S("VPN", Settings.ACTION_VPN_SETTINGS, "vpn", "private dns"),
        S("Cast / Smart View", Settings.ACTION_CAST_SETTINGS, "cast", "smart view", "mirror", "screen mirroring", "tv"),
        // Display
        S("Display", Settings.ACTION_DISPLAY_SETTINGS, "display", "brightness", "screen", "screen timeout", "timeout", "refresh rate", "120hz", "resolution", "edge"),
        S("Dark mode", "android.settings.DARK_THEME_SETTINGS", "dark mode", "dark theme", "night mode", "light mode"),
        S("Eye comfort / Night light", Settings.ACTION_NIGHT_DISPLAY_SETTINGS, "eye comfort", "night light", "blue light", "eye", "warm"),
        S("Font & text size", "android.settings.TEXT_READING_SETTINGS", "font", "font size", "text size", "bold text", "display size", "zoom"),
        S("Screen saver", Settings.ACTION_DREAM_SETTINGS, "screen saver", "screensaver", "dream"),
        S("Auto-rotate", "android.settings.AUTO_ROTATE_SETTINGS", "rotate", "rotation", "auto rotate"),
        S("Wallpaper", "android.intent.action.SET_WALLPAPER", "wallpaper", "background", "lock screen wallpaper"),
        // Sound & notifications
        S("Sound & vibration", Settings.ACTION_SOUND_SETTINGS, "sound", "volume", "ringtone", "vibration", "vibrate", "silent", "mute", "notification sound", "alarm sound"),
        S("Notifications", "android.settings.ALL_APPS_NOTIFICATION_SETTINGS", "notifications", "notification", "app notifications", "badges"),
        S("Do Not Disturb / Modes", "android.settings.ZEN_MODE_SETTINGS", "dnd", "do not disturb", "focus", "modes", "sleep mode", "bedtime"),
        // Battery & device care
        S("Battery", Intent.ACTION_POWER_USAGE_SUMMARY, "battery", "power", "battery usage", "charging", "battery health"),
        S("Battery saver", Settings.ACTION_BATTERY_SAVER_SETTINGS, "battery saver", "power saving", "power saver", "low power"),
        S("Battery optimisation", Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, "battery optimization", "battery optimisation", "background usage", "sleeping apps"),
        S("Storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "storage", "space", "free up", "memory", "clean"),
        S("SD card", Settings.ACTION_MEMORY_CARD_SETTINGS, "sd card", "memory card"),
        // Apps
        S("Apps", Settings.ACTION_APPLICATION_SETTINGS, "apps", "applications", "app info", "uninstall", "force stop"),
        S("All apps", Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS, "all apps", "installed apps", "system apps"),
        S("Default apps", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, "default apps", "default browser", "default", "sms app", "phone app"),
        S("Home app (launcher)", Settings.ACTION_HOME_SETTINGS, "home app", "launcher", "home screen app"),
        S("Display over other apps", Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "overlay", "draw over", "appear on top", "bubble"),
        S("Modify system settings", Settings.ACTION_MANAGE_WRITE_SETTINGS, "modify system", "write settings"),
        S("Install unknown apps", Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "unknown apps", "unknown sources", "sideload", "install apk"),
        S("Usage access", Settings.ACTION_USAGE_ACCESS_SETTINGS, "usage access", "usage data"),
        S("Notification access", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, "notification access", "notification listener"),
        S("Do Not Disturb access", Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, "dnd access"),
        // Security & privacy
        S("Security & privacy", Settings.ACTION_SECURITY_SETTINGS, "security", "lock screen", "screen lock", "pin", "password", "pattern", "find my mobile", "secure folder"),
        S("Privacy", Settings.ACTION_PRIVACY_SETTINGS, "privacy", "permissions", "permission manager", "camera access", "mic access"),
        S("Fingerprint & face", Settings.ACTION_BIOMETRIC_ENROLL, "fingerprint", "face", "face unlock", "biometrics", "biometric"),
        S("Location", Settings.ACTION_LOCATION_SOURCE_SETTINGS, "location", "gps", "location services"),
        // Accounts & general
        S("Accounts & sync", Settings.ACTION_SYNC_SETTINGS, "accounts", "account", "sync", "google account", "samsung account", "backup"),
        S("Add account", Settings.ACTION_ADD_ACCOUNT, "add account"),
        S("Date & time", Settings.ACTION_DATE_SETTINGS, "date", "time", "time zone", "timezone", "24 hour", "clock"),
        S("Language", Settings.ACTION_LOCALE_SETTINGS, "language", "languages", "region", "hindi", "english"),
        S("Keyboard", Settings.ACTION_INPUT_METHOD_SETTINGS, "keyboard", "samsung keyboard", "gboard", "input"),
        S("Physical keyboard", Settings.ACTION_HARD_KEYBOARD_SETTINGS, "physical keyboard", "hardware keyboard"),
        S("Personal dictionary", Settings.ACTION_USER_DICTIONARY_SETTINGS, "dictionary", "personal dictionary"),
        S("Voice input", Settings.ACTION_VOICE_INPUT_SETTINGS, "voice input", "speech", "text to speech"),
        S("Accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS, "accessibility", "talkback", "magnification", "hearing", "vision", "color correction", "grayscale"),
        S("Captions", Settings.ACTION_CAPTIONING_SETTINGS, "captions", "subtitles", "live caption"),
        S("Printing", Settings.ACTION_PRINT_SETTINGS, "print", "printer", "printing"),
        S("Software update", "android.settings.SYSTEM_UPDATE_SETTINGS", "update", "software update", "system update", "os update", "one ui"),
        S("Developer options", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "developer", "developer options", "usb debugging", "adb", "animation scale"),
        S("About phone", Settings.ACTION_DEVICE_INFO_SETTINGS, "about", "about phone", "phone info", "model", "imei", "software information", "build number", "android version"),
        S("Regulatory info", Settings.ACTION_SHOW_REGULATORY_INFO, "regulatory", "certification"),
        S("Settings", Settings.ACTION_SETTINGS, "settings"),
    )

    /** Matches ranked best-first, limited to pages this phone can open. */
    fun match(context: Context, query: String, limit: Int = 5): List<Row.Setting> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val pm = context.packageManager
        return all.mapNotNull { s ->
            val label = s.label.lowercase()
            val score = when {
                label.startsWith(q) -> 0
                s.words.any { it.startsWith(q) } -> 1
                label.split(' ', '/', '&', '-').any { it.startsWith(q) } -> 2
                s.words.any { w -> w.split(' ').any { it.startsWith(q) } } -> 3
                q.contains(' ') && s.words.any { it.contains(q) } -> 3
                else -> -1
            }
            if (score < 0) null else s to score
        }
            .sortedBy { it.second }
            .map { it.first }
            .filter { pm.resolveActivity(Intent(it.action), 0) != null }
            .distinctBy { it.label }
            .take(limit)
            .map { Row.Setting(it.label, it.action) }
    }

    /** Opens the Settings app's own search (falls back to Settings home). */
    /** Settings search, opened with [query] already in its search box (the "query" extra). */
    fun settingsSearchIntent(query: String? = null): Intent = Intent(Settings.ACTION_APP_SEARCH_SETTINGS).apply {
        if (!query.isNullOrBlank()) putExtra(android.app.SearchManager.QUERY, query)
    }
}

/** Contacts in search. Runs a single filtered query per keystroke, only when the user enabled it. */
object ContactSearch {
    fun find(context: Context, query: String): List<Row.Contact> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val out = ArrayList<Row.Contact>()
        try {
            val uri = Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI, Uri.encode(q))
            context.contentResolver.query(
                uri, arrayOf(Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY), null, null, null,
            )?.use { c ->
                while (c.moveToNext() && out.size < 4) {
                    val name = c.getString(2) ?: continue
                    out += Row.Contact(name, Contacts.getLookupUri(c.getLong(0), c.getString(1)))
                }
            }
        } catch (e: Exception) {
            // provider unavailable: just show no contacts
        }
        return out
    }
}

/** Recently opened apps for the top of the app list: newest first, no duplicates, capped. */
object Recents {
    const val MAX = 8

    fun push(list: List<String>, key: String): List<String> = (listOf(key) + list.filter { it != key }).take(MAX)

    /** Only apps still installed and not hidden, up to [limit]. */
    fun visible(list: List<String>, installed: Set<String>, hidden: Set<String>, limit: Int): List<String> =
        list.filter { it in installed && it !in hidden }.take(limit)
}
