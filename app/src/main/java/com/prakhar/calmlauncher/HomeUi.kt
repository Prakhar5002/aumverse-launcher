package com.prakhar.calmlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.view.MotionEvent
import android.widget.FrameLayout

/** One row on the Settings screen. Each UI contributes its own rows; the shell adds the General ones. */
sealed class SettingRow {
    /** Group title; starts a new rounded card. */
    data class Section(val title: String) : SettingRow()
    /** Opens a picker / dialog; [value] is shown under the title (current choice). */
    data class Nav(val title: String, val value: String? = null, val onClick: () -> Unit) : SettingRow()
    data class Toggle(val title: String, val subtitle: String? = null, val checked: Boolean, val onChange: (Boolean) -> Unit) : SettingRow()
    data class Slider(val title: String, val min: Int, val max: Int, val value: Int, val unit: String = "", val onChange: (Int) -> Unit) : SettingRow()
    data class Action(val title: String, val destructive: Boolean = false, val onClick: () -> Unit) : SettingRow()
    /** Opens a sub-page of settings (the main page lists these, so it stays short). */
    data class Page(val title: String, val subtitle: String, val icon: Int, val rows: () -> List<SettingRow>) : SettingRow()
}

/**
 * What a home UI can use from the launcher shell (MainActivity): app data, icons, settings,
 * launching (incl. "pause before opening"), the shared app list / search, menus and system actions.
 */
interface Shell {
    val activity: Activity
    val prefs: Prefs
    val icons: IconCache
    val apps: List<AppEntry>
    val widgetHost: AppWidgetHost
    fun byKey(key: String?): AppEntry?
    fun launch(app: AppEntry)
    fun appMenu(app: AppEntry)
    /** System uninstall screen; work-profile apps open App info instead (the launcher can't remove them). */
    fun uninstall(app: AppEntry)
    fun openAppList()
    fun openSearch()
    fun openSettings()
    fun closeSettings()
    fun expandNotifications()
    fun lockScreen()
    /** Shows a list menu; returns it so a caller can close it (e.g. when a held item starts dragging). */
    fun menu(title: String, items: Array<String>, onPick: (Int) -> Unit): android.app.Dialog
    /** Like [menu] for lists of names (apps, widgets, folders): no action icons or red rows from the wording. */
    fun pickFrom(title: String, items: Array<String>, onPick: (Int) -> Unit): android.app.Dialog
    fun pickApp(title: String, onPick: (String?) -> Unit)
    fun toast(msg: String)
    fun dp(v: Float): Float
    fun pickWidget(onBound: (Int, android.appwidget.AppWidgetProviderInfo) -> Unit)
    /** Open the widget app's own settings screen for an existing widget; false if it has none. */
    fun reconfigureWidget(widgetId: Int): Boolean
    fun widgetName(info: android.appwidget.AppWidgetProviderInfo): String
    /** Colour painted behind everything incl. status/nav bars while a UI shows a full-screen layer (null = none). */
    fun setCover(color: Int?)
    /** Keyboard height above the nav bar (px), reported while set; null to stop. */
    fun setImeListener(listener: ((Int) -> Unit)?)
    /** Hidden apps changed: refresh every list (home, app list, search). */
    fun hiddenChanged()
}

/**
 * A swappable home screen ("minimal", "ios"). The shell attaches exactly one at a time.
 * detach() must undo everything attach()/onResume() registered (receivers, callbacks, animators).
 */
interface HomeUi {
    val id: String
    fun attach(container: FrameLayout)
    fun detach()
    fun onStart() {}
    fun onResume() {}
    fun onPause() {}
    fun onStop() {}
    fun onAppsChanged() {}
    /** Saved settings were rewritten because apps changed their launcher activity: reload anything held in memory. */
    fun onKeysRenamed() {}
    fun onDotsChanged() {}
    /** true = handled (closed an overlay). On plain home return false: Back must never leave the launcher. */
    fun onBack(): Boolean = false

    /** The app list just closed: restore this UI's own wallpaper treatment (dim/blur) if it has one. */
    fun onDrawerClosed() {}
    fun onHomePressed() {}
    /** Put this app on the UI's home screen; false if it was already there (or the UI has no such concept). */
    fun addToHome(app: AppEntry): Boolean = false
    /** true = consumed; the shell then skips its default dispatch. */
    fun onTouch(ev: MotionEvent): Boolean = false
    fun settingsRows(): List<SettingRow>
}
