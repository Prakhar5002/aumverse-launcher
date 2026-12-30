package com.prakhar.calmlauncher.ios

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.TextUtils
import android.util.SizeF
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.prakhar.calmlauncher.AppGridPicker
import com.prakhar.calmlauncher.AppEntry
import com.prakhar.calmlauncher.WidgetFrame
import com.prakhar.calmlauncher.WidgetStyle
import com.prakhar.calmlauncher.HomeUi
import com.prakhar.calmlauncher.NotificationDots
import com.prakhar.calmlauncher.SettingRow
import com.prakhar.calmlauncher.Shell
import kotlin.math.abs
import kotlin.math.ceil

/**
 * iPhone-style home: pages of icon grids, page dots, a 4-app dock, the phone's wallpaper,
 * jiggle mode (drag across pages / into the dock / onto an icon to make a folder), folders,
 * an App Library page and widgets placed in the grid. Layout logic lives in IosLayout (unit-tested).
 */
class IosUi(private val shell: Shell) : HomeUi {
    override val id = "ios"

    private val ctx get() = shell.activity
    private val prefs get() = shell.prefs
    private val main = Handler(Looper.getMainLooper())
    private val icons by lazy { IosIcons(ctx.applicationContext) }
    private val launcherApps by lazy { ctx.getSystemService(LauncherApps::class.java) }
    private val slop by lazy { ViewConfiguration.get(ctx).scaledTouchSlop }

    private var container: FrameLayout? = null
    private lateinit var root: FrameLayout
    private lateinit var dim: View
    private lateinit var pager: PagerView
    private lateinit var dots: LinearLayout
    private lateinit var dock: LinearLayout
    private var topBar: View? = null
    private var overlay: View? = null
    private var overlayOnClose: (() -> Unit)? = null

    private var layout: IosLayout? = null
    private var jiggle = false
    private val wiggles = ArrayList<ValueAnimator>()
    private var groups: List<LibGroup> = emptyList()
    /** Holds the App Library's Recents tile so it can be refreshed alone when Home shows again. */
    private var recentsSlot: FrameLayout? = null
    private var recentsShown: List<String> = emptyList()

    // sizes (px)
    private var gridHPx = 0
    private var iconPx = 0
    private var cellHPx = 0
    private var dockHPx = 0

    // ---------- lifecycle ----------

    override fun attach(container: FrameLayout) {
        this.container = container
        root = FrameLayout(ctx)
        container.addView(root, FrameLayout.LayoutParams(-1, -1))
        dim = View(ctx)
        root.addView(dim, FrameLayout.LayoutParams(-1, -1))
        pager = PagerView(ctx).apply {
            onPageChanged = { renderDots(); updateDockForPage() }
            onScroll = { if (search == null) applyBackdrop(swiping = true) }
            // iOS-style interactive swipe down: the search screen follows the finger, then completes or springs back.
            onSwipeDownStart = {
                val lib = isLibraryPage(page)
                when {
                    jiggle -> {}
                    // User's choice per screen: notifications shade instead of search (drag/end then do nothing: no search open).
                    if (lib) prefs.iosSwipeLibraryShade else prefs.iosSwipeHomeShade -> shell.expandNotifications()
                    else -> openIosSearch(if (lib) IosSearch.Mode.LIBRARY else IosSearch.Mode.SPOTLIGHT, interactive = com.prakhar.calmlauncher.Motion.on)
                }
            }
            // Swipe up on a home page: the user's choice (nothing by default, like iOS).
            canSwipeUp = { !jiggle && prefs.iosSwipeUp != 0 && !isLibraryPage(page) && !isTodayPage(page) }
            onSwipeUp = {
                // A long-press may have started edit mode during this same touch: then do nothing.
                if (!jiggle) when (prefs.iosSwipeUp) {
                    1 -> if (prefs.iosAppLibrary) setPage(childCount - 1)
                    2 -> openIosSearch(IosSearch.Mode.SPOTLIGHT)
                }
            }
            isOnWidget = { x, y -> widgetViews.any { v -> v.isShown && hitsScreen(v, x, y) } }
            onSwipeDownDrag = { dy -> if (search != null && com.prakhar.calmlauncher.Motion.on) setSearchProgress(dy / shell.dp(220f)) }
            onSwipeDownEnd = { vy -> if (search != null && com.prakhar.calmlauncher.Motion.on) settleSearch(open = searchP > 0.35f || vy > 1200f) }
            // On the App Library, swipe down opens search only at the top; otherwise it scrolls back up.
            canSwipeDown = {
                when {
                    isLibraryPage(page) -> (libraryScroll?.scrollY ?: 0) == 0
                    isTodayPage(page) -> (today?.scrollY ?: 0) == 0
                    else -> true
                }
            }
        }
        root.addView(pager)
        dots = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        root.addView(dots)
        dock = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = shell.dp(30f); setColor(Color.argb(70, 255, 255, 255)) }
        }
        root.addView(dock)
        root.post { if (this.container != null) { measureAndLoad(); render() } }
    }

    override fun detach() {
        closeIosSearchNow()
        clearBackdrop()
        stopJiggle(render = false)
        closeOverlay()
        container?.removeAllViews()
        container = null
        main.removeCallbacksAndMessages(null)
    }

    /** Widgets on a home page or in the Today View: they only update while the host is listening. */
    private fun hasWidgets() = layout?.widgetIds()?.isNotEmpty() == true || prefs.iosTodayItems.contains("w:")

    override fun onStart() {
        if (hasWidgets()) try { shell.widgetHost.startListening() } catch (e: Exception) {}
    }

    override fun onStop() {
        stopJiggle(render = true)
        closeOverlay()
    }

    /** Keys we last drew icons for, so a package change only re-renders the apps that changed. */
    private var lastKeys: Set<String> = emptySet()

    override fun onAppsChanged() {
        val now = shell.apps.map { it.key }.toSet()
        icons.evict((lastKeys - now) + (now - lastKeys) + changedKeys())
        lastKeys = now
        libraryCache = null
        if (layout == null || container == null) return
        reconcile()
        render()
    }

    /** Notification dots: only flip the red badges on/off; nothing is rebuilt (widgets don't flicker). */
    override fun onDotsChanged() {
        if (container == null || jiggle) return
        val pkgs = if (prefs.notificationDots) NotificationDots.packages else emptySet()
        for ((v, pkgList) in badgeOwners) {
            v.visibility = if (pkgList.any { it in pkgs }) View.VISIBLE else View.GONE
        }
    }

    /** Red badge view → the packages it represents (one app, or every app in a folder). */
    private val badgeOwners = HashMap<View, List<String>>()

    /** Apps whose package was updated in place (same key, new icon): tracked via package-change timestamps. */
    private val lastUpdate = HashMap<String, Long>()

    private fun changedKeys(): Set<String> {
        val pm = ctx.packageManager
        val out = HashSet<String>()
        for (a in shell.apps) {
            if (!a.isMainUser) continue
            val t = try { pm.getPackageInfo(a.component.packageName, 0).lastUpdateTime } catch (e: Exception) { continue }
            val prev = lastUpdate.put(a.key, t)
            if (prev != null && prev != t) out += a.key
        }
        return out
    }

    /** App Library page; its grouping costs binder calls per app, so it's built once per app-set change. */
    private var libraryCache: View? = null

    /** Put an app on the iOS home screen (from App Library, search or the app list). false = already there. */
    override fun addToHome(app: AppEntry): Boolean {
        val l = layout ?: return false
        val (next, page) = l.withAppInFirstFreeSpot(app.key)
        if (page < 0) return false
        layout = next; save(); render()
        shell.toast("Added to Home Screen · page ${page + 1}")
        return true
    }

    override fun onBack(): Boolean {
        if (search != null) { closeIosSearch(); return true }
        libDrag?.cancel(); today?.cancelDrag()
        if (overlay != null) { closeOverlay(); return true }
        if (jiggle) { stopJiggle(); return true }
        // Back from the App Library returns to the first home page (as on iPhone).
        val libraryOpen = prefs.iosAppLibrary && ::pager.isInitialized && pager.childCount > 1 && pager.page == pager.childCount - 1
        if (libraryOpen || (::pager.isInitialized && isTodayPage(pager.page))) { pager.setPage(homeFirst); return true }
        return false
    }

    /** Checklist of apps for Spotlight's "Suggested Apps" (up to 10, kept in the order they were ticked). */
    private fun pickSuggestedApps() {
        val hidden = prefs.hidden
        val all = shell.apps.filter { it.key !in hidden }.sortedBy { it.label.lowercase() }
        val picked = prefs.iosSuggested.filter { k -> all.any { it.key == k } }.toMutableList()
        val checked = BooleanArray(all.size) { all[it].key in picked }
        val dialog = android.app.AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Suggested apps (up to 10)")
            .setMultiChoiceItems(all.map { it.label }.toTypedArray(), checked) { d, which, isChecked ->
                val key = all[which].key
                if (isChecked) {
                    if (picked.size >= 10) {
                        (d as android.app.AlertDialog).listView.setItemChecked(which, false)
                        checked[which] = false
                        shell.toast("Up to 10 suggested apps")
                    } else picked += key
                } else picked -= key
            }
            .setPositiveButton("Done") { _, _ -> prefs.iosSuggested = picked; shell.openSettings() }
            .setNeutralButton("Clear") { _, _ -> prefs.iosSuggested = emptyList(); shell.openSettings() }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
    }

    private var todayDay = -1

    override fun onResume() {
        // Today View: fresh battery every time home shows; rebuild only when the date changed (widgets stay live).
        val day = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
        if (todayDay != -1 && day != todayDay) today?.refresh() else today?.updateBattery()
        todayDay = day
        refreshRecentsTile()
    }

    override fun onHomePressed() {
        com.prakhar.calmlauncher.WidgetStyleEditor.dismissOpen() // its preview borrows a widget's live view
        libDrag?.cancel(); today?.cancelDrag() // a folder or widget mid-drag must not land wherever the finger is lifted later
        closeIosSearchNow()
        closeOverlay()
        if (jiggle) stopJiggle()
        if (::pager.isInitialized) {
            // Coming back from an app the launcher isn't on screen yet: jump, so it doesn't appear on the old page
            // (e.g. App Library) and slide across. Home pressed while already here keeps the slide.
            val animate = ctx.hasWindowFocus()
            pager.setPage(homeFirst, animate)
            if (!animate) applyBackdrop() // home's own dim/blur from the first frame
            // render() (from stopJiggle) re-posts the old page; land on page 1 after it (without restarting the slide).
            pager.post { if (pager.page != homeFirst) { pager.setPage(homeFirst, animate); if (!animate) applyBackdrop() } }
        }
    }

    // ---------- iOS search screens (Spotlight on home, App Library search) ----------

    private var search: IosSearch? = null
    private var libraryScroll: ScrollView? = null
    private var libDrag: LibDragLayer? = null
    /** Scroll position to restore when the App Library is rebuilt after an edit (not after leaving it). */
    private var keepLibraryScroll = 0
    private var hiddenForSearch: List<View> = emptyList()

    /** 0 = home, 1 = search fully open. Drives the iOS-style transition both ways. */
    private var searchP = 0f
    private var searchAnim: android.animation.ValueAnimator? = null
    private var lastBlurPx = -1

    /**
     * Open a search screen. [interactive] = a swipe is in progress and will drive [setSearchProgress];
     * otherwise (tap on the capsule) it animates open by itself.
     */
    private fun openIosSearch(mode: IosSearch.Mode, interactive: Boolean = false) {
        if (search != null) return
        closeOverlay()
        val s = IosSearch(ctx, shell, icons, mode, onLongApp = { a -> libAppMenu(a) }, onClose = { closeIosSearch() })
        s.onDismissDrag = { up -> setSearchProgress(1f - up / shell.dp(220f)) }
        s.onDismissEnd = { vy -> settleSearch(open = !(searchP < 0.7f || vy < -1200f)) }
        root.addView(s.view, FrameLayout.LayoutParams(-1, -1))
        search = s
        hiddenForSearch = listOf<View>(pager, dock, dots).filter { it.visibility == View.VISIBLE }
        shell.setImeListener { px -> search?.setKeyboard(px) }
        lastBlurPx = -1
        setSearchProgress(0f)
        if (!interactive) settleSearch(open = true)
    }

    /** Close with the reverse transition (tap on empty space, Cancel, Back). */
    private fun closeIosSearch() = settleSearch(open = false)

    /** Apply one frame of the transition. */
    private fun setSearchProgress(p0: Float) {
        val s = search ?: return
        val p = p0.coerceIn(0f, 1f)
        searchP = p
        // Search fades in while sliding down from just above (iOS); home fades and recedes slightly.
        s.view.alpha = p
        s.view.translationY = -shell.dp(36f) * (1f - p)
        val scale = 1f - 0.06f * p
        hiddenForSearch.forEach {
            it.visibility = if (p >= 1f) View.INVISIBLE else View.VISIBLE
            it.alpha = 1f - p; it.scaleX = scale; it.scaleY = scale
        }
        val blur = blurSupported()
        shell.setCover(Color.argb(((if (blur) 120 else 200) * p).toInt(), 0, 0, 0))
        if (blur) {
            // Blur ramps with the gesture; updated in small steps (each change is a window update).
            val target = (shell.dp(40f) * p).toInt()
            if (lastBlurPx < 0 || kotlin.math.abs(target - lastBlurPx) >= shell.dp(4f).toInt() || p == 0f || p == 1f) {
                ctx.window.setBackgroundBlurRadius(maxOf(target, if (p == 0f) 0 else 1)); lastBlurPx = target
            }
        }
    }

    /** Finish the transition to open or closed (animated unless animations are off). */
    private fun settleSearch(open: Boolean) {
        val s = search ?: return
        searchAnim?.cancel()
        val target = if (open) 1f else 0f
        if (!open) {
            shell.setImeListener(null)
            ctx.window.insetsController?.hide(android.view.WindowInsets.Type.ime())
        }
        val done = {
            if (open) s.focus() else finishCloseSearch()
        }
        if (!com.prakhar.calmlauncher.Motion.on || searchP == target) { setSearchProgress(target); done(); return }
        searchAnim = android.animation.ValueAnimator.ofFloat(searchP, target).apply {
            // Time scales with the distance left, so finishing a nearly complete swipe is quick.
            duration = ((if (open) 280f else 240f) * kotlin.math.abs(target - searchP).coerceAtLeast(0.35f)).toLong()
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { setSearchProgress(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) done() }
            })
            start()
        }
    }

    private fun finishCloseSearch() {
        val s = search ?: return
        search = null
        searchAnim?.cancel(); searchAnim = null
        root.removeView(s.view)
        hiddenForSearch.forEach { it.visibility = View.VISIBLE; it.alpha = 1f; it.scaleX = 1f; it.scaleY = 1f }
        hiddenForSearch = emptyList()
        shell.setImeListener(null)
        shell.setCover(null)
        applyBackdrop() // back to the iOS home's own dim/blur
    }

    /** Immediate close (Home button, leaving the iOS UI). */
    private fun closeIosSearchNow() {
        if (search == null) return
        searchAnim?.cancel()
        ctx.window.insetsController?.hide(android.view.WindowInsets.Type.ime())
        finishCloseSearch()
    }

    // ---------- wallpaper dim + blur (whole window, including status and navigation bar areas) ----------

    private fun blurSupported(): Boolean =
        ctx.getSystemService(android.view.WindowManager::class.java).isCrossWindowBlurEnabled

    private val backdrop = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
    private var backdropBlurPx = -1

    /**
     * Wallpaper dim + blur. The App Library and Today View go darker and blurrier (as on iPhone) so their
     * labels and widgets stay readable on any wallpaper; it eases in with the swipe towards them.
     */
    private fun applyBackdrop(swiping: Boolean = false) {
        val w = ctx.window
        val blur = blurSupported()
        val e = sidePageAmount()
        val baseDim = prefs.iosWallpaperDim.coerceIn(0, 60) / 100f
        val baseBlur = prefs.iosWallpaperBlur.coerceIn(0, 40).toFloat()
        // Always clearly darker than home (and darker still without blur, where darkness alone gives contrast).
        val sideDim = maxOf(if (blur) SIDE_DIM else SIDE_DIM_NO_BLUR, baseDim + SIDE_EXTRA_DIM).coerceAtMost(SIDE_MAX_DIM)
        val dim = baseDim + (sideDim - baseDim) * e
        backdrop.color = Color.argb((dim * 255).toInt(), 0, 0, 0)
        if (w.decorView.background !== backdrop) w.setBackgroundDrawable(backdrop)
        val sideBlur = maxOf(SIDE_BLUR_DP, baseBlur + SIDE_EXTRA_BLUR_DP)
        val px = if (blur) shell.dp(baseBlur + (sideBlur - baseBlur) * e).toInt() else 0
        // Each blur change is a window update: while swiping, only in 4dp steps (and always at the ends).
        // Otherwise always set it: search and the app drawer change the window blur too.
        if (!swiping || backdropBlurPx < 0 || kotlin.math.abs(px - backdropBlurPx) >= shell.dp(4f).toInt() || e == 0f || e == 1f) {
            if (!swiping || px != backdropBlurPx) w.setBackgroundBlurRadius(px)
            backdropBlurPx = px
        }
    }

    /** 1 on the App Library or Today View, 0 on home pages, in between while swiping. */
    private fun sidePageAmount(): Float {
        if (!::pager.isInitialized || pager.width == 0) return 0f
        val pos = pager.scrollX.toFloat() / pager.width
        var e = 0f
        for (i in 0 until pager.childCount) if (isLibraryPage(i) || isTodayPage(i)) e = maxOf(e, 1f - kotlin.math.abs(pos - i))
        return e.coerceIn(0f, 1f)
    }

    override fun onDrawerClosed() = applyBackdrop()

    private fun clearBackdrop() {
        ctx.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        ctx.window.setBackgroundBlurRadius(0) // no blur cost behind Minimal
        backdropBlurPx = -1
    }

    // ---------- sizes + loading ----------

    private fun measureAndLoad() {
        val h = root.height
        val scale = prefs.iosIconScale.coerceIn(70, 130) / 100f
        iconPx = shell.dp(58f * scale).toInt()
        val labelPx = if (prefs.iosShowLabels) shell.dp(18f).toInt() else 0
        cellHPx = iconPx + labelPx + shell.dp(20f).toInt()
        dockHPx = iconPx + shell.dp(26f).toInt()
        val bottomArea = (if (prefs.iosDock) dockHPx + shell.dp(14f).toInt() else shell.dp(8f).toInt()) + shell.dp(24f).toInt()
        val gridH = h - bottomArea - shell.dp(12f).toInt()
        val rows = (gridH / cellHPx).coerceIn(4, 7)
        gridHPx = gridH
        // Pager is full height so the App Library can use the whole screen; home grids sit in the top gridH.
        (pager.layoutParams as FrameLayout.LayoutParams).apply { width = -1; height = -1; topMargin = shell.dp(12f).toInt() }
        (dots.layoutParams as FrameLayout.LayoutParams).apply {
            width = -1; height = shell.dp(24f).toInt(); gravity = Gravity.BOTTOM
            bottomMargin = if (prefs.iosDock) dockHPx + shell.dp(14f).toInt() else shell.dp(8f).toInt()
        }
        (dock.layoutParams as FrameLayout.LayoutParams).apply {
            width = -1; height = dockHPx; gravity = Gravity.BOTTOM
            val m = shell.dp(12f).toInt(); leftMargin = m; rightMargin = m; bottomMargin = shell.dp(8f).toInt()
        }
        dock.visibility = if (prefs.iosDock) View.VISIBLE else View.GONE
        applyBackdrop()
        val cols = prefs.iosColumns.coerceIn(4, 5)
        var l = IosLayout.fromJson(prefs.iosLayout)
        if (l == null) {
            l = seed(cols, rows)
            prefs.iosKnown = shell.apps.map { it.key }.toSet()
        } else {
            l = l.adaptedTo(cols, rows) // keeps the arrangement unless the column count changed
        }
        layout = l
        reconcile()
        save()
        lastKeys = shell.apps.map { it.key }.toSet()
        changedKeys() // record current update times
        // onStart ran before the layout existed (cold start / style switch / restore): start widgets now.
        if (hasWidgets()) try { shell.widgetHost.startListening() } catch (e: Exception) {}
        root.requestLayout()
    }

    private fun seed(cols: Int, rows: Int): IosLayout {
        val pm = ctx.packageManager
        fun pkgFor(i: Intent) = try { pm.resolveActivity(i, 0)?.activityInfo?.packageName } catch (e: Exception) { null }
        val mainApps = shell.apps.filter { it.isMainUser && it.key !in prefs.hidden }
        val dockPkgs = listOf(
            pkgFor(Intent(Intent.ACTION_DIAL)),
            pkgFor(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)),
            pkgFor(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))),
            pkgFor(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
        )
        val dockKeys = dockPkgs.mapNotNull { p -> mainApps.firstOrNull { it.component.packageName == p }?.key }.distinct()
        val favs = prefs.favourites.filter { k -> mainApps.any { it.key == k } }
        val others = mainApps.sortedBy { it.label.lowercase() }.map { it.key }
        return IosLayout.seed(cols, rows, dockKeys, favs, others)
    }

    /**
     * Uninstalls leave; fresh installs join the last page (if enabled). Paused work profiles keep their cells, and so
     * does an app that is still installed but briefly missing from the list (it is being updated).
     */
    private fun reconcile() {
        var l = layout ?: return
        val present = shell.apps.map { it.key }.toSet()
        val liveSerials = present.map { it.substringAfterLast('#') }.toSet()
        for (k in l.allAppKeys()) {
            if (k !in present && k.substringAfterLast('#') in liveSerials && !stillInstalled(k)) l = l.withoutApp(k)
        }
        val known = prefs.iosKnown
        val fresh = shell.apps.filter { it.key !in known }
        if (prefs.iosNewAppsToHome) for (a in fresh) if (a.isMainUser) l = l.withNewApp(a.key)
        if (fresh.isNotEmpty()) prefs.iosKnown = known + fresh.map { it.key }
        // Widgets whose app was uninstalled: free their space and their id (they can't show or be removed otherwise).
        val mgr = AppWidgetManager.getInstance(ctx)
        for (id in l.widgetIds()) if (mgr.getAppWidgetInfo(id) == null) {
            l = l.withoutWidget(id)
            try { shell.widgetHost.deleteAppWidgetId(id) } catch (e: Exception) {}
            prefs.widgetStyles = prefs.widgetStyles - id
        }
        layout = l
        save()
    }

    private fun save() { layout?.let { prefs.iosLayout = it.toJson() } }

    private fun stillInstalled(key: String): Boolean = try {
        val um = ctx.getSystemService(android.os.UserManager::class.java)
        val user = um.getUserForSerialNumber(key.substringAfterLast('#').toLong())
        user != null && launcherApps.isPackageEnabled(key.substringBefore('/'), user)
    } catch (e: Exception) {
        false
    }

    override fun onKeysRenamed() {
        libraryCache = null
        if (layout != null) layout = IosLayout.fromJson(prefs.iosLayout) ?: layout
    }

    // ---------- rendering ----------

    private fun render() {
        val l = layout ?: return
        if (iconPx == 0) return
        // Remember which page we're on in home-page terms (Today = -1, App Library = last), then rebuild.
        val first = pager.childCount == 0
        val wasLibrary = !first && isLibraryPage(pager.page)
        val currentHome = if (first) 0 else pager.page - renderedTodayStart
        cells.clear()
        widgetViews.clear()
        badgeOwners.clear()
        pager.removeAllViews()
        renderedTodayStart = todayStart
        if (todayStart == 1) {
            val t = today ?: IosToday(ctx, shell).also { today = it; it.onArm = { pager.gesturesHeld = true } }
            (t.view.parent as? ViewGroup)?.removeView(t.view)
            pager.addView(t.view)
        }
        l.pages.forEachIndexed { pi, p -> pager.addView(pageView(pi, p)) }
        if (jiggle) pager.addView(pageView(l.pages.size, Page(emptyList()))) // room to drag onto a new page
        else if (prefs.iosAppLibrary) {
            val lib = libraryCache ?: libraryView().also { libraryCache = it }
            (lib.parent as? ViewGroup)?.removeView(lib)
            pager.addView(lib)
        }
        val target = when {
            wasLibrary && isLibraryPage(pager.childCount - 1) -> pager.childCount - 1
            currentHome < 0 -> 0 // was on Today: stay there (or the first home page if Today is off)
            else -> (currentHome + todayStart).coerceAtMost(pager.childCount - 1)
        }
        pager.post { pager.setPage(target, animate = false); updateDockForPage() }
        renderDots()
        renderDock()
        renderTopBar()
        if (jiggle) startWiggle()
    }

    private fun pageView(pi: Int, page: Page): View {
        val wrap = FrameLayout(ctx)
        wrap.addView(gridView(pi, page), FrameLayout.LayoutParams(-1, gridHPx))
        return wrap
    }

    private fun gridView(pi: Int, page: Page): View {
        val l = layout!!
        val grid = IosGridView(ctx, l.cols, l.rows)
        val gd = android.view.GestureDetector(ctx, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { if (!jiggle) shell.lockScreen(); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (jiggle) stopJiggle(); return true }
            override fun onLongPress(e: MotionEvent) { if (!jiggle) startJiggle() }
        })
        grid.setOnTouchListener { _, ev -> gd.onTouchEvent(ev) }
        val hidden = prefs.hidden
        for (item in page.items) {
            val v: View? = when (item) {
                is AppItem -> shell.byKey(item.key)?.takeIf { it.key !in hidden }?.let { appCell(it, Pos(pi, item.x, item.y)) }
                is FolderItem -> folderCell(item, Pos(pi, item.x, item.y))
                is WidgetItem -> widgetCell(item)
            }
            if (v != null) grid.addView(v, GridLp(item.x, item.y, item.w, item.h))
        }
        return grid
    }

    private fun labelView(text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 12f
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setShadowLayer(4f, 0f, 1f, Color.argb(140, 0, 0, 0))
        setPadding(shell.dp(2f).toInt(), shell.dp(5f).toInt(), shell.dp(2f).toInt(), 0)
    }

    /** Icon (+ badge / remove button) with an optional name underneath. */
    private fun iconCell(bitmapView: ImageView, label: String, showDot: Boolean, onRemove: (() -> Unit)?, badgePkgs: List<String> = emptyList()): LinearLayout {
        val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val frame = FrameLayout(ctx).apply { tag = TAG_WIGGLE; clipChildren = false; clipToPadding = false }
        val badge = shell.dp(20f).toInt()
        frame.addView(bitmapView, FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER))
        if (badgePkgs.isNotEmpty() && !jiggle) {
            val dot = BadgeView(ctx, Color.rgb(255, 59, 48), false).apply { visibility = if (showDot) View.VISIBLE else View.GONE }
            frame.addView(dot, FrameLayout.LayoutParams(shell.dp(14f).toInt(), shell.dp(14f).toInt(), Gravity.TOP or Gravity.END))
            badgeOwners[dot] = badgePkgs
        }
        if (jiggle && onRemove != null) {
            frame.addView(BadgeView(ctx, Color.argb(230, 200, 200, 205), true).apply { setOnClickListener { onRemove() } },
                FrameLayout.LayoutParams(badge, badge, Gravity.TOP or Gravity.START))
        }
        val side = iconPx + shell.dp(10f).toInt()
        cell.addView(frame, LinearLayout.LayoutParams(side, side))
        if (prefs.iosShowLabels) cell.addView(labelView(label), LinearLayout.LayoutParams(-1, -2))
        return cell
    }

    private fun appCell(app: AppEntry, pos: Pos): View {
        val img = ImageView(ctx).apply { setImageBitmap(icons.bitmap(app)) }
        val dot = prefs.notificationDots && app.component.packageName in NotificationDots.packages
        return iconCell(img, app.label, dot, { confirmRemove("Remove “${app.label}” from Home Screen?") { layout = layout?.removedFromHome(app.key); save(); render() } }, listOf(app.component.packageName)).apply {
            tag = pos
            cells[this] = pos
            setOnClickListener { if (!jiggle) shell.launch(app) }
            setOnLongClickListener { lift(pos, this, img, app.label); true }
        }
    }

    private fun folderCell(f: FolderItem, pos: Pos): View? {
        val apps = f.keys.mapNotNull { shell.byKey(it) }.filter { it.key !in prefs.hidden }
        if (apps.isEmpty()) return null
        val img = ImageView(ctx).apply { setImageBitmap(icons.folder(apps)) }
        val dot = prefs.notificationDots && apps.any { it.component.packageName in NotificationDots.packages }
        return iconCell(img, f.name, dot, {
            confirmRemove("Remove folder “${f.name}” from Home Screen?") {
                var l = layout ?: return@confirmRemove
                for (k in f.keys) l = l.removedFromHome(k)
                layout = l; save(); render()
            }
        }, apps.map { it.component.packageName }).apply {
            tag = pos
            cells[this] = pos
            setOnClickListener { if (!jiggle) openFolder(f.id) }
            setOnLongClickListener { lift(pos, this, img, f.name); true }
        }
    }

    /** "−" in edit mode asks first (one stray tap shouldn't empty a page). Apps stay in the App Library. */
    private var lastConfirmAt = 0L

    private fun confirmRemove(title: String, action: String = "Remove from Home Screen", onYes: () -> Unit) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastConfirmAt < 700) return // a quick double tap opens one box, not two
        lastConfirmAt = now
        shell.menu(title, arrayOf(action, "Cancel")) { if (it == 0) onYes() }
    }

    /** iOS-style sizes, offered only when the widget allows them (Android tells us its resize range). */
    private fun resizeWidget(w: WidgetItem, info: AppWidgetProviderInfo) {
        val l = layout ?: return
        val pad = shell.dp(12f).toInt() // the widget draws inside 6dp margins on each side
        val cw = (root.width / l.cols).coerceAtLeast(1)
        val ch = (gridHPx / l.rows).coerceAtLeast(1)
        fun areaW(cellsW: Int) = cellsW * cw - pad
        fun areaH(cellsH: Int) = cellsH * ch - pad
        val minW = if (info.minResizeWidth > 0) info.minResizeWidth else info.minWidth
        val minH = if (info.minResizeHeight > 0) info.minResizeHeight else info.minHeight
        val horiz = info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0
        val vert = info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0
        // The size it was added at (same rule as addWidget), so a resize can always be undone.
        val original = kotlin.math.ceil(info.minWidth / cw.toDouble()).toInt().coerceIn(1, l.cols) to
            kotlin.math.ceil(info.minHeight / ch.toDouble()).toInt().coerceIn(1, l.rows)
        val all = listOf(
            "Small" to (2 to 2), "Medium" to (l.cols to 2), "Large" to (l.cols to 4), "Extra large" to (l.cols to 6),
            // Widgets that only stretch sideways (search bars, one-row widgets) keep their height.
            "Narrow" to (2 to w.h), "Wide" to (l.cols to w.h),
            "Original size" to original,
        ).filter { (_, s) -> s.second <= l.rows }.distinctBy { it.second }
        val ok = all.filter { (_, s) ->
            val (sw, sh) = s
            (horiz || sw == w.w) && (vert || sh == w.h) &&
                areaW(sw) >= minW * 0.8f && areaH(sh) >= minH * 0.8f &&
                (info.maxResizeWidth == 0 || areaW(sw) <= info.maxResizeWidth + cw) &&
                (info.maxResizeHeight == 0 || areaH(sh) <= info.maxResizeHeight + ch)
        }
        if (ok.none { it.second != (w.w to w.h) }) { shell.toast("This widget has a fixed size"); return }
        shell.menu(shell.widgetName(info), ok.map { (n, s) -> "$n (${s.first}×${s.second})" + if (s == (w.w to w.h)) "  ✓" else "" }.toTypedArray()) { i ->
            val (sw, sh) = ok[i].second
            applyResize(w.widgetId, sw, sh) // follows the widget if it had to move page
        }
    }



    /**
     * Edit-mode badges on a widget: "−" top-left, ⤢ top-right. Each sits in an invisible 44dp tap area just inside
     * the widget's corner (not on the screen edge), so it's easy to hit even while the widget wiggles.
     */
    private fun addWidgetBadges(wrap: FrameLayout, onRemove: () -> Unit, onResize: (() -> Unit)?) {
        val target = shell.dp(44f).toInt()
        fun tapArea(visual: View, visualDp: Float, gravity: Int, onTap: () -> Unit) = wrap.addView(FrameLayout(ctx).apply {
            addView(visual, FrameLayout.LayoutParams(shell.dp(visualDp).toInt(), shell.dp(visualDp).toInt(), Gravity.CENTER))
            setOnClickListener { onTap() }
            contentDescription = visual.contentDescription
        }, FrameLayout.LayoutParams(target, target, gravity))
        tapArea(BadgeView(ctx, Color.argb(230, 200, 200, 205), true).apply { contentDescription = "Remove widget" }, 24f, Gravity.TOP or Gravity.START, onRemove)
        if (onResize != null) tapArea(resizeBadge {}.apply { isClickable = false }, 28f, Gravity.TOP or Gravity.END, onResize)
    }

    private fun removeWidget(w: WidgetItem) = confirmRemove("Remove widget?", "Remove widget") {
        layout = layout?.withoutWidget(w.widgetId); save()
        shell.widgetHost.deleteAppWidgetId(w.widgetId)
        prefs.widgetStyles = prefs.widgetStyles - w.widgetId
        render()
    }

    /** Long-press on a widget (One UI style): its settings, edit mode, or remove. */
    private fun widgetMenu(w: WidgetItem, info: AppWidgetProviderInfo, frame: View) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        opts += "Widget settings" to { openWidgetSettings(w, info, frame.width, frame.height) }
        if (!jiggle) opts += "Edit Home Screen" to { startJiggle() }
        opts += "Remove widget" to { removeWidget(w) }
        shell.menu(shell.widgetName(info), opts.map { it.first }.toTypedArray()) { opts[it].second() }
    }

    private fun openWidgetSettings(w: WidgetItem, info: AppWidgetProviderInfo, pw: Int, ph: Int) {
        val canReconfigure = info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
        com.prakhar.calmlauncher.WidgetStyleEditor(
            ctx, shell.widgetHost, w.widgetId, info, pw.coerceAtLeast(shell.dp(120f).toInt()), ph.coerceAtLeast(shell.dp(80f).toInt()),
            WidgetStyle.decode(prefs.widgetStyles[w.widgetId]),
            onReconfigure = if (canReconfigure) ({ shell.reconfigureWidget(w.widgetId) }) else null,
            onSize = { resizeWidget(w, info) },
            onSave = { st -> prefs.widgetStyles = prefs.widgetStyles + (w.widgetId to st.encode()) },
            onClose = { render() }, // the preview borrowed the live widget view: show it on Home again
        ).show()
    }

    /** Resize in the layout; if it no longer fits its page it moves — follow it there. */
    private fun applyResize(widgetId: Int, sw: Int, sh: Int) {
        val before = layout ?: return
        val next = before.withWidgetResized(widgetId, sw, sh) ?: return
        layout = next; save(); render()
        val oldPage = before.pages.indexOfFirst { p -> p.items.any { it is WidgetItem && it.widgetId == widgetId } }
        val newPage = next.pages.indexOfFirst { p -> p.items.any { it is WidgetItem && it.widgetId == widgetId } }
        if (newPage >= 0 && newPage != oldPage) {
            pager.post { pager.setPage(homeFirst + newPage) }
            shell.toast("Moved to page ${newPage + 1} to fit")
        }
    }

    /** The ⤢ edit-mode badge: a drawn diagonal double arrow (the font glyph renders tiny on many phones). */
    private fun resizeBadge(onTap: () -> Unit): View = object : View(ctx) {
        private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat(); val i = w * 0.3f; val o = w - i; val head = w * 0.17f
            pen.strokeWidth = w * 0.08f
            c.drawLine(i, o, o, i, pen)
            c.drawLine(o, i, o - head, i, pen); c.drawLine(o, i, o, i + head, pen)
            c.drawLine(i, o, i + head, o, pen); c.drawLine(i, o, i, o - head, pen)
        }
    }.apply {
        background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.argb(230, 200, 200, 205)) }
        contentDescription = "Resize widget"
        setOnClickListener { onTap() }
    }

    private fun widgetCell(w: WidgetItem): View? {
        val info = AppWidgetManager.getInstance(ctx).getAppWidgetInfo(w.widgetId) ?: return null
        val host = shell.widgetHost.createView(ctx.applicationContext, w.widgetId, info)
        val l = layout!!
        val cw = (root.width / l.cols)
        val d = ctx.resources.displayMetrics.density
        val ch = (gridHPx / l.rows).coerceAtLeast(1)
        host.updateAppWidgetSize(android.os.Bundle(), listOf(SizeF(cw * w.w / d, ch * w.h / d)))
        val wrap = FrameLayout(ctx).apply { tag = TAG_WIGGLE_WIDE }
        val pad = shell.dp(6f).toInt()
        // The widget sits in a frame that catches long-press (→ menu) and carries its saved style.
        lateinit var frame: WidgetFrame
        frame = WidgetFrame(ctx, editing = { jiggle }) { widgetMenu(w, info, frame) }
        frame.addView(host, FrameLayout.LayoutParams(-1, -1))
        WidgetStyle.decode(prefs.widgetStyles[w.widgetId])?.let { WidgetStyle.apply(frame, it, WidgetStyle.wallpaperColour(ctx)) }
        wrap.addView(frame, FrameLayout.LayoutParams(-1, -1).apply { setMargins(pad, pad, pad, pad) })
        if (jiggle) addWidgetBadges(wrap, onRemove = { removeWidget(w) }, onResize = { resizeWidget(w, info) })
        widgetViews += wrap
        return wrap
    }

    private fun isLibraryPage(p: Int) = !jiggle && prefs.iosAppLibrary && pager.childCount > 1 && p == pager.childCount - 1

    /** Today View sits at index 0 when shown (not while editing the home screen). */
    private val todayStart get() = if (prefs.iosToday && !jiggle) 1 else 0
    private var renderedTodayStart = 0
    private var today: IosToday? = null
    private fun isTodayPage(p: Int) = renderedTodayStart == 1 && p == 0
    /** First home page's index in the pager. */
    private val homeFirst get() = renderedTodayStart

    /** iPhone hides the dock and page dots on the App Library page. */
    private fun updateDockForPage() {
        val lib = isLibraryPage(pager.page) || isTodayPage(pager.page)
        val target = if (lib) 0f else 1f
        for (v in listOf<View>(dock, dots)) {
            if (v === dock && !prefs.iosDock) continue
            v.animate().cancel()
            if (!lib) v.visibility = View.VISIBLE
            v.animate().alpha(target).setDuration(180).withEndAction { if (isLibraryPage(pager.page) || isTodayPage(pager.page)) v.visibility = View.INVISIBLE }.start()
        }
    }

    private fun renderDots() {
        dots.removeAllViews()
        if (jiggle) return // the edit bar takes this spot
        // One dot per home page; the App Library gets none (as on iOS).
        val n = pager.childCount - renderedTodayStart - if (prefs.iosAppLibrary && pager.childCount > 1) 1 else 0
        if (n <= 1) return
        val size = shell.dp(7f).toInt()
        for (i in 0 until n) {
            dots.addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (i + renderedTodayStart == pager.page) Color.WHITE else Color.argb(110, 255, 255, 255))
                }
            }, LinearLayout.LayoutParams(size, size).apply { val m = shell.dp(4f).toInt(); leftMargin = m; rightMargin = m })
        }
    }

    private fun renderDock() {
        dock.removeAllViews()
        val l = layout ?: return
        val hidden = prefs.hidden
        l.dock.forEachIndexed { i, key ->
            val app = shell.byKey(key)?.takeIf { it.key !in hidden } ?: return@forEachIndexed
            val img = ImageView(ctx).apply { setImageBitmap(icons.bitmap(app)) }
            val frame = FrameLayout(ctx).apply { tag = TAG_WIGGLE }
            frame.addView(img, FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER))
            if (!jiggle) {
                val on = prefs.notificationDots && app.component.packageName in NotificationDots.packages
                val dot = BadgeView(ctx, Color.rgb(255, 59, 48), false).apply { visibility = if (on) View.VISIBLE else View.GONE }
                frame.addView(dot, FrameLayout.LayoutParams(shell.dp(14f).toInt(), shell.dp(14f).toInt(), Gravity.TOP or Gravity.END))
                badgeOwners[dot] = listOf(app.component.packageName)
            } else {
                val b = shell.dp(20f).toInt()
                frame.addView(BadgeView(ctx, Color.argb(230, 200, 200, 205), true).apply {
                    setOnClickListener { confirmRemove("Remove “${app.label}” from Home Screen?") { layout = layout?.removedFromHome(app.key); save(); render() } }
                }, FrameLayout.LayoutParams(b, b, Gravity.TOP or Gravity.START))
            }
            val pos = Pos(Pos.DOCK, i, 0)
            frame.tag = TAG_WIGGLE
            cells[frame] = pos
            frame.setOnClickListener { if (!jiggle) shell.launch(app) }
            frame.setOnLongClickListener { lift(pos, frame, img, app.label); true }
            dock.addView(frame, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private fun renderTopBar() {
        topBar?.let { root.removeView(it) }
        topBar = null
        if (!jiggle) return
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun pill(text: String, onClick: () -> Unit) = TextView(ctx).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val ph = shell.dp(16f).toInt(); val pv = shell.dp(8f).toInt()
            setPadding(ph, pv, ph, pv)
            background = GradientDrawable().apply { cornerRadius = shell.dp(18f); setColor(Color.argb(110, 60, 60, 67)) }
            setOnClickListener { onClick() }
        }
        bar.addView(pill("+") { addWidget() })
        bar.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(pill("Settings") { shell.openSettings() })
        bar.addView(View(ctx), LinearLayout.LayoutParams(shell.dp(10f).toInt(), 1))
        bar.addView(pill("Done") { stopJiggle() })
        // Sits where the page dots are (above the dock) so it never covers the first row of apps.
        val m = shell.dp(14f).toInt()
        val bottom = (dots.layoutParams as FrameLayout.LayoutParams).bottomMargin
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(m, 0, m, bottom) })
        topBar = bar
    }

    // ---------- jiggle mode ----------

    private fun startJiggle() {
        if (jiggle) return
        jiggle = true
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        render()
    }

    private fun stopJiggle(render: Boolean = true) {
        if (!jiggle) return
        jiggle = false
        wiggles.forEach { it.cancel() }
        wiggles.clear()
        if (render) render()
    }

    /** Wiggle every icon frame; animators exist only while jiggle mode is on. */
    private fun startWiggle() {
        wiggles.forEach { it.cancel() }
        wiggles.clear()
        val targets = ArrayList<View>()
        fun collect(v: View) {
            if (v.tag == TAG_WIGGLE || v.tag == TAG_WIGGLE_WIDE) targets += v
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(pager); collect(dock)
        targets.forEachIndexed { i, v ->
            // Widgets rock far less than icons: on a big card the same angle swings its corners (and badges) a long way.
            val a = if (v.tag == TAG_WIGGLE_WIDE) 0.5f else 2.2f
            wiggles += ObjectAnimator.ofFloat(v, View.ROTATION, -a, a).apply {
                duration = 130
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                startDelay = ((i * 37) % 120).toLong()
                start()
            }
        }
    }

    // ---------- drag (long-press lifts; moving drags; releasing in place shows the quick menu) ----------

    private class Drag(val from: Pos, val source: View, val ghost: ImageView, val label: String) {
        var startX = 0f
        var startY = 0f
        var moved = false
        var target: Pos? = null
        var folderTarget: Pos? = null
        var pendingFolder: Runnable? = null
        var pendingFlip: Runnable? = null
    }

    private var drag: Drag? = null

    /** Every draggable cell on screen → its position (pages + dock). Rebuilt on each render. */
    private val cells = HashMap<View, Pos>()
    /** Widgets currently shown on home pages (for "does this touch start on a widget?"). */
    private val widgetViews = ArrayList<View>()

    private fun hitsScreen(v: View, x: Float, y: Float): Boolean {
        val r = android.graphics.Rect()
        return v.getGlobalVisibleRect(r) && r.contains(x.toInt(), y.toInt())
    }
    private var candidate: View? = null
    private var downRawX = 0f
    private var downRawY = 0f

    private fun cellAt(rawX: Float, rawY: Float): View? {
        val r = android.graphics.Rect()
        return cells.keys.firstOrNull { v -> v.isShown && v.getGlobalVisibleRect(r) && r.contains(rawX.toInt(), rawY.toInt()) }
    }

    private fun firstImage(v: View): ImageView? {
        if (v is ImageView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) firstImage(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun lift(pos: Pos, cell: View, img: ImageView, label: String) {
        val ghost = ImageView(ctx).apply { setImageDrawable(img.drawable); alpha = 0.95f; scaleX = 1.12f; scaleY = 1.12f }
        root.addView(ghost, FrameLayout.LayoutParams(iconPx, iconPx))
        val loc = IntArray(2); img.getLocationOnScreen(loc)
        val rl = IntArray(2); root.getLocationOnScreen(rl)
        ghost.x = (loc[0] - rl[0]).toFloat(); ghost.y = (loc[1] - rl[1]).toFloat()
        ghost.visibility = View.INVISIBLE
        drag = Drag(pos, cell, ghost, label).apply { startX = lastRawX; startY = lastRawY }
        cell.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private var lastRawX = 0f
    private var lastRawY = 0f
    private var sentCancel = false

    override fun onTouch(ev: MotionEvent): Boolean {
        lastRawX = ev.rawX; lastRawY = ev.rawY
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            sentCancel = false
            downRawX = ev.rawX; downRawY = ev.rawY
            candidate = if (jiggle && drag == null) cellAt(ev.rawX, ev.rawY) else null
        }
        if (drag == null && jiggle && ev.actionMasked == MotionEvent.ACTION_MOVE) {
            val c = candidate
            if (c != null && (abs(ev.rawX - downRawX) > slop || abs(ev.rawY - downRawY) > slop)) {
                val pos = cells[c]; val img = firstImage(c)
                if (pos != null && img != null) {
                    lastRawX = downRawX; lastRawY = downRawY
                    lift(pos, c, img, "")
                }
                candidate = null
            }
        }
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) candidate = null
        val d = drag ?: return false
        val rl = IntArray(2); root.getLocationOnScreen(rl)
        val x = ev.rawX - rl[0]; val y = ev.rawY - rl[1]
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!d.moved && (abs(ev.rawX - d.startX) > slop || abs(ev.rawY - d.startY) > slop)) {
                    d.moved = true
                    if (!jiggle) { jiggle = true; render(); reattachDrag(d) }
                    d.ghost.visibility = View.VISIBLE
                    d.source.alpha = 0.25f
                    if (!sentCancel) { sentCancel = true; cancelChildren(ev) }
                }
                if (d.moved) {
                    d.ghost.x = x - iconPx / 2f
                    d.ghost.y = y - iconPx / 2f
                    trackHover(d, x, y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                endDrag(d, commit = ev.actionMasked == MotionEvent.ACTION_UP)
            }
        }
        return d.moved || ev.actionMasked != MotionEvent.ACTION_MOVE
    }

    /** After re-render (entering jiggle), the dragged cell is a new view; find it again by its Pos tag. */
    private fun reattachDrag(d: Drag) {
        root.post {
            cells.entries.firstOrNull { it.value == d.from }?.key?.alpha = 0.25f
            d.ghost.bringToFront()
        }
    }

    private fun cancelChildren(ev: MotionEvent) {
        val c = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
        root.dispatchTouchEvent(c)
        c.recycle()
    }

    private fun posAt(x: Float, y: Float): Pos? {
        val l = layout ?: return null
        if (prefs.iosDock && y > dock.top && y < dock.bottom) {
            val n = (l.dock.size + 1).coerceAtMost(IosLayout.DOCK_MAX)
            val slot = ((x - dock.left) / (dock.width.toFloat() / n.coerceAtLeast(1))).toInt().coerceIn(0, n - 1)
            return Pos(Pos.DOCK, slot, 0)
        }
        if (y < pager.top || y > pager.top + gridHPx) return null
        val page = pager.page
        if (page > l.pages.size) return null
        val cw = pager.width / l.cols.toFloat()
        val ch = gridHPx / l.rows.toFloat()
        return Pos(page, (x / cw).toInt().coerceIn(0, l.cols - 1), ((y - pager.top) / ch).toInt().coerceIn(0, l.rows - 1))
    }

    private fun trackHover(d: Drag, x: Float, y: Float) {
        val l = layout ?: return
        // Edge → flip page after a short hold.
        val edge = shell.dp(28f)
        val dir = when { x < edge -> -1; x > root.width - edge -> 1; else -> 0 }
        if (dir == 0) { d.pendingFlip?.let { main.removeCallbacks(it) }; d.pendingFlip = null }
        else if (d.pendingFlip == null) {
            d.pendingFlip = Runnable { pager.setPage(pager.page + dir); d.pendingFlip = null }.also { main.postDelayed(it, 600) }
        }
        val t = posAt(x, y)
        if (t != d.target) {
            d.target = t
            d.pendingFolder?.let { main.removeCallbacks(it) }
            d.pendingFolder = null
            d.folderTarget = null
            if (t != null && t.page >= 0 && t != d.from) {
                val under = l.itemAt(t.page, t.x, t.y)
                if (under is AppItem || under is FolderItem) {
                    d.pendingFolder = Runnable { d.folderTarget = t; root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                        .also { main.postDelayed(it, 400) }
                }
            }
        }
    }

    private fun endDrag(d: Drag, commit: Boolean) {
        drag = null
        d.pendingFolder?.let { main.removeCallbacks(it) }
        d.pendingFlip?.let { main.removeCallbacks(it) }
        root.removeView(d.ghost)
        d.source.alpha = 1f
        if (!commit) { render(); return }
        if (!d.moved) { if (!jiggle) quickMenu(d.from) else render(); return }
        val l = layout ?: return
        val t = d.target
        layout = when {
            t == null -> l
            d.folderTarget == t && t != d.from -> {
                val under = l.itemAt(t.page, t.x, t.y)
                val name = (under as? AppItem)?.let { folderNameFor(it.key) } ?: "Folder"
                l.makeFolder(d.from, t, name)
            }
            else -> l.move(d.from, t)
        }
        save()
        render()
    }

    private fun folderNameFor(key: String): String =
        groups.firstOrNull { key in it.keys }?.title ?: "Folder"

    private fun quickMenu(pos: Pos) {
        val l = layout ?: return
        val item = if (pos.page == Pos.DOCK) l.dock.getOrNull(pos.x)?.let { AppItem(it, 0, 0) } else l.itemAt(pos.page, pos.x, pos.y)
        when (item) {
            is AppItem -> {
                val app = shell.byKey(item.key) ?: return
                val mindful = app.key in prefs.mindful
                val opts = arrayOf("Edit Home Screen", "Remove from Home Screen",
                    if (mindful) "Turn off pause before opening" else "Pause before opening", "App info", "Uninstall")
                shell.menu(app.label, opts) { w ->
                    when (w) {
                        0 -> startJiggle()
                        1 -> { layout = layout?.removedFromHome(app.key); save(); render() }
                        2 -> prefs.mindful = if (mindful) prefs.mindful - app.key else prefs.mindful + app.key
                        3 -> launcherApps.startAppDetailsActivity(app.component, app.user, null, null)
                        4 -> shell.uninstall(app)
                    }
                }
            }
            is FolderItem -> shell.menu(item.name, arrayOf("Edit Home Screen", "Rename folder")) { w ->
                if (w == 0) startJiggle() else openFolder(item.id, focusName = true)
            }
            else -> startJiggle()
        }
    }

    // ---------- folders + overlays ----------

    /** [wrap] can put a layer around the panel's scroll view (App Library folders use it for drag and drop). */
    private fun panel(title: View, content: View, onClose: (() -> Unit)? = null, wrap: ((ScrollView) -> View)? = null): ScrollView {
        closeOverlay()
        val scrim = FrameLayout(ctx).apply {
            setBackgroundColor(Color.argb(140, 0, 0, 0))
            isClickable = true
            setOnClickListener { closeOverlay() }
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            val p = shell.dp(18f).toInt(); setPadding(p, p, p, p)
            background = GradientDrawable().apply { cornerRadius = shell.dp(34f); setColor(Color.argb(225, 40, 40, 46)) }
        }
        box.addView(title, LinearLayout.LayoutParams(-1, -2))
        val sv = ScrollView(ctx).apply { addView(content) }
        box.addView(wrap?.invoke(sv) ?: sv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = shell.dp(12f).toInt() })
        val w = (root.width * 0.86f).toInt()
        scrim.addView(box, FrameLayout.LayoutParams(w, -2, Gravity.CENTER))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        overlay = scrim
        overlayOnClose = onClose
        return sv
    }

    private fun closeOverlay() {
        val o = overlay ?: return
        overlay = null
        if (o.findFocus() is EditText) ctx.window.insetsController?.hide(android.view.WindowInsets.Type.ime()) // e.g. Back from the app picker's search
        overlayOnClose?.invoke()
        overlayOnClose = null
        (o.parent as? ViewGroup)?.removeView(o)
    }

    /**
     * Grid of app cells for a panel; [onLong] gives per-app long-press actions. With [drag], a hold goes through
     * that layer instead (hold = [onLong], hold + drag = reorder) and the cells become its tiles.
     */
    private fun appsGrid(apps: List<AppEntry>, drag: LibDragLayer? = null, onLong: (AppEntry) -> Any?): View {
        val cells = ArrayList<View>()
        val cols = 3
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        apps.chunked(cols).forEach { rowApps ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until cols) {
                val a = rowApps.getOrNull(i)
                val cell: View = if (a == null) View(ctx) else iconCell(ImageView(ctx).apply { setImageBitmap(icons.bitmap(a)) }, a.label, false, null).apply {
                    setPadding(0, shell.dp(8f).toInt(), 0, shell.dp(8f).toInt())
                    setOnClickListener { closeOverlay(); shell.launch(a) }
                    if (drag == null) setOnLongClickListener { onLong(a); true }
                    else { drag.onHold(this) { onLong(a) as? android.app.Dialog }; cells += this }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            col.addView(row)
        }
        drag?.tiles = cells
        return col
    }

    private fun openFolder(folderId: String, focusName: Boolean = false) {
        val l = layout ?: return
        val f = l.pages.flatMap { it.items }.filterIsInstance<FolderItem>().firstOrNull { it.id == folderId } ?: return
        val apps = f.keys.mapNotNull { shell.byKey(it) }.filter { it.key !in prefs.hidden }
        val name = EditText(ctx).apply {
            setText(f.name)
            setTextColor(Color.WHITE)
            textSize = 22f
            gravity = Gravity.CENTER
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val grid = appsGrid(apps) { a ->
            shell.menu(a.label, arrayOf("Move to Home Screen", "App info", "Uninstall")) { w ->
                when (w) {
                    0 -> {
                        val page = (pager.page - homeFirst).coerceIn(0, (layout?.pages?.size ?: 1) - 1)
                        layout = layout?.removeFromFolder(f.id, a.key, Pos(page, -1, -1)); save(); closeOverlay(); render()
                    }
                    1 -> launcherApps.startAppDetailsActivity(a.component, a.user, null, null)
                    2 -> shell.uninstall(a)
                }
            }
        }
        panel(name, grid, onClose = {
            val newName = name.text.toString().trim()
            if (newName.isNotEmpty() && newName != f.name) { layout = layout?.renameFolder(f.id, newName); save(); render() }
        })
        if (focusName) name.requestFocus()
    }

    // ---------- App Library ----------

    private fun buildGroups(): List<LibGroup> {
        val libs = shell.apps.filter { it.key !in prefs.hidden }.map { a ->
            val cat = try { launcherApps.getApplicationInfo(a.component.packageName, 0, a.user).category } catch (e: Exception) { -1 }
            LibApp(a.key, a.label, cat, !a.isMainUser)
        }
        return AppCategories.arranged(AppCategories.ordered(AppCategories.group(libs, libFolders(), libMoved(), libDeleted()), libOrder()), libAppOrder())
    }

    /**
     * App Library surfaces (search bar, New Folder, category boxes): dark glass with a faint edge, so they
     * stay readable on any wallpaper (the old light grey washed out on bright ones).
     */
    private fun libGlass(radius: Float) = GradientDrawable().apply {
        cornerRadius = radius
        setColor(Color.argb(185, 18, 18, 22))
        setStroke(shell.dp(1f).toInt(), Color.argb(34, 255, 255, 255))
    }

    /** Frosted-glass capsule: translucent body, soft top highlight, thin light rim. */
    private fun searchGlass(): android.graphics.drawable.Drawable {
        val r = shell.dp(23f)
        val body = GradientDrawable().apply {
            cornerRadius = r
            setColor(Color.argb(150, 28, 30, 38))
            setStroke(shell.dp(1f).toInt(), Color.argb(80, 255, 255, 255))
        }
        val shine = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(55, 255, 255, 255), Color.argb(0, 255, 255, 255))).apply {
            cornerRadius = r
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(body, shine))
    }

    private fun libraryView(): View {
        groups = buildGroups()
        val d = ctx.resources.displayMetrics.density
        val m = LibraryMetrics.forWidth(ctx.resources.displayMetrics.widthPixels / d) // iOS proportions
        fun px(v: Float) = (v * d).toInt()
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        libraryScroll = scroll
        val drag = LibDragLayer(ctx, scroll)
        libDrag = drag
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, shell.dp(24f).toInt())
        }
        // iOS-style search capsule: centred icon + label on frosted glass (tinted dark enough for bright wallpapers).
        // Like iOS it stays put while the folders scroll under it, blurred (Android 12+), so it floats above them.
        val capsule = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = searchGlass()
            addView(ImageView(ctx).apply {
                setImageResource(com.prakhar.calmlauncher.R.drawable.ic_search)
                imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            }, LinearLayout.LayoutParams(shell.dp(20f).toInt(), shell.dp(20f).toInt()).apply { rightMargin = shell.dp(8f).toInt() })
            addView(TextView(ctx).apply {
                text = "App Library"; setTextColor(Color.WHITE); textSize = 20f
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
                setShadowLayer(3f, 0f, 1f, Color.argb(90, 0, 0, 0))
            })
            setOnClickListener { openIosSearch(IosSearch.Mode.LIBRARY) }
        }
        // iOS: 46pt tall, same side margin as the tiles, ~32pt above the first row (kept as room at the top).
        val capTop = shell.dp(20f).toInt()
        val capH = shell.dp(46f).toInt()
        col.addView(View(ctx), LinearLayout.LayoutParams(-1, capTop + capH + shell.dp(32f).toInt()))
        // Category tiles, then a "New Folder" tile at the end (keeps the iOS spacing under the search bar).
        val folderTiles = groups.map { libraryTile(it, m) }
        // Recents comes first and stays first: it isn't one of the draggable folders.
        recentsShown = if (prefs.iosLibRecents) recentKeys() else emptyList()
        recentsSlot = if (recentsShown.isEmpty()) null else FrameLayout(ctx).apply { addView(recentsTile(recentsShown, m)) }
        val tiles: List<View> = listOfNotNull(recentsSlot) + folderTiles + newFolderTile(m)
        tiles.chunked(2).forEach { pair ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(px(m.side), 0, px(m.side), 0) }
            pair.forEachIndexed { i, v ->
                row.addView(v, LinearLayout.LayoutParams(px(m.tile), -2).apply { if (i == 1) leftMargin = px(m.gap) })
            }
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = shell.dp(16f).toInt() })
        }
        scroll.addView(col)
        val keep = keepLibraryScroll
        keepLibraryScroll = 0
        if (keep > 0) scroll.post { scroll.scrollTo(0, keep) }
        // Hold a folder and drag it onto another folder's place; New Folder stays last.
        drag.tiles = folderTiles
        drag.onArm = { pager.gesturesHeld = true }
        drag.onDrop = { from, to ->
            saveLibOrder(AppCategories.reorder(groups.map { it.title }, from, to, libOrder()))
            drag.post { refreshLibrary() } // rebuild after this touch is done (the layer handling it gets replaced)
        }
        drag.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val glass = FrameLayout(ctx).apply {
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, v.height / 2f)
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // What's under the capsule, blurred: the scrolling folders drawn again, offset to the capsule's spot.
            val under = object : View(ctx) {
                override fun onDraw(c: android.graphics.Canvas) {
                    val g = parent as? View ?: return
                    c.translate(-g.left.toFloat(), -(g.top + scroll.scrollY).toFloat())
                    col.draw(c)
                }
            }
            under.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(shell.dp(22f), shell.dp(22f), android.graphics.Shader.TileMode.CLAMP))
            glass.addView(under, FrameLayout.LayoutParams(-1, -1))
            scroll.setOnScrollChangeListener { _, _, _, _, _ -> under.invalidate() }
            col.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> under.invalidate() }
        }
        glass.addView(capsule, FrameLayout.LayoutParams(-1, -1))
        drag.addView(glass, FrameLayout.LayoutParams(-1, capH).apply {
            topMargin = capTop; leftMargin = px(m.side); rightMargin = px(m.side)
        })
        return drag
    }

    /** iOS category label under a tile: 12pt, slightly dimmed white. */
    private fun libLabel(text: String) = labelView(text).apply {
        textSize = 12f
        setTextColor(Color.argb(235, 255, 255, 255))
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        setPadding(paddingLeft, shell.dp(7f).toInt(), paddingRight, 0)
    }

    /** iOS App Library tile: 3 large icons + a quad of minis that opens the whole group. */
    private fun libraryTile(
        g: LibGroup,
        m: LibraryMetrics,
        onOpen: () -> Unit = { openLibGroup(g.title) },
        onHold: () -> android.app.Dialog = { libFolderMenu(g.title) },
    ): View {
        val d = ctx.resources.displayMetrics.density
        fun px(v: Float) = (v * d).toInt()
        val apps = g.keys.mapNotNull { shell.byKey(it) }
        val tile = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = px(m.pad); setPadding(p, p, p, p)
            background = libGlass(px(m.tile * 0.18f).toFloat())
        }
        val big = px(m.icon)
        val slots = ArrayList<View>()
        apps.take(if (apps.size > 4) 3 else 4).forEach { a ->
            slots += ImageView(ctx).apply {
                setImageBitmap(icons.bitmap(a))
                setOnClickListener { shell.launch(a) }
                contentDescription = a.label
            } // a hold anywhere on the tile is the folder's (menu or drag); app menus are inside the opened folder
        }
        if (apps.size > 4) {
            // Four minis in the last slot, like iOS (gap ≈ 10% of an icon).
            val miniGap = (big * 0.1f).toInt()
            val mini = (big - miniGap) / 2
            val quad = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            apps.drop(3).take(4).chunked(2).forEachIndexed { ri, two ->
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                two.forEachIndexed { ci, a ->
                    r.addView(ImageView(ctx).apply { setImageBitmap(icons.bitmap(a)) }, LinearLayout.LayoutParams(mini, mini).apply { if (ci == 1) leftMargin = miniGap })
                }
                quad.addView(r, LinearLayout.LayoutParams(-2, -2).apply { if (ri == 1) topMargin = miniGap })
            }
            quad.setOnClickListener { onOpen() }
            slots += quad
        }
        while (slots.size < 4) slots += View(ctx) // every tile is the same 2×2 square, like iOS
        slots.chunked(2).forEachIndexed { ri, two ->
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            two.forEachIndexed { ci, v -> r.addView(v, LinearLayout.LayoutParams(big, big).apply { if (ci == 1) leftMargin = px(m.iconGap) }) }
            box.addView(r, LinearLayout.LayoutParams(-2, -2).apply { if (ri == 1) topMargin = px(m.iconGap) })
        }
        tile.addView(box, LinearLayout.LayoutParams(px(m.tile), px(m.tile)))
        tile.addView(libLabel(shown(g.title)), LinearLayout.LayoutParams(-1, -2))
        libDrag?.onHold(tile) { onHold() }
        // Tap the tile's empty space or its name: open the folder (an empty folder of yours: pick its apps).
        val open = View.OnClickListener { if (apps.isNotEmpty()) onOpen() else if (libFolders().any { it.title == g.title }) pickLibFolderApps(g.title) }
        box.setOnClickListener(open); tile.setOnClickListener(open)
        return tile
    }



    // ---------- App Library: Recents ----------

    /** New installs (newest first), then the latest and most-opened apps; never hidden ones. See [LibRecents]. */
    private fun recentKeys(): List<String> {
        val visible = shell.apps.filter { it.key !in prefs.hidden }.map { it.key }.toSet()
        val installedAt = HashMap<String, Long>()
        val um = ctx.getSystemService(android.os.UserManager::class.java)
        for (user in um.userProfiles) {
            val serial = um.getSerialNumberForUser(user)
            val infos = try { launcherApps.getActivityList(null, user) } catch (e: Exception) { emptyList() }
            for (info in infos) {
                val key = "${info.componentName.flattenToShortString()}#$serial"
                if (key in visible) installedAt[key] = info.firstInstallTime
            }
        }
        return LibRecents.keys(installedAt, prefs.recentApps, prefs.allCounts(), System.currentTimeMillis())
    }

    private fun recentsTile(keys: List<String>, m: LibraryMetrics): View =
        libraryTile(LibGroup(LibRecents.TITLE, keys), m, onOpen = { openRecents() }, onHold = { recentsMenu() })

    /** After an app was opened (Home shows again), redraw just the Recents tile if its apps changed. */
    private fun refreshRecentsTile() {
        if (libraryCache == null || !prefs.iosLibRecents) return // not built yet, or off: nothing to update
        val keys = recentKeys()
        if (keys == recentsShown) return
        val slot = recentsSlot
        if (slot == null || keys.isEmpty()) { refreshLibrary(); return } // the tile appears or goes: full rebuild
        recentsShown = keys
        val d = ctx.resources.displayMetrics.density
        slot.removeAllViews()
        slot.addView(recentsTile(keys, LibraryMetrics.forWidth(ctx.resources.displayMetrics.widthPixels / d)))
    }

    private fun openRecents() {
        val apps = recentKeys().mapNotNull { shell.byKey(it) }
        panel(labelView(LibRecents.TITLE).apply { textSize = 20f }, appsGrid(apps) { a -> libAppMenu(a) })
    }

    private fun recentsMenu(): android.app.Dialog = shell.menu(LibRecents.TITLE, arrayOf("Remove Recents")) {
        prefs.iosLibRecents = false
        refreshLibrary()
        shell.toast("Recents removed. Turn it back on in Settings.")
    }

    private fun showHidden() {
        val hidden = prefs.hidden
        val apps = shell.apps.filter { it.key in hidden }.sortedBy { it.label.lowercase() }
        val content: View = if (apps.isEmpty()) TextView(ctx).apply {
            text = "No hidden apps.\nLong-press an app to hide it."
            setTextColor(Color.argb(200, 255, 255, 255)); textSize = 15f; gravity = Gravity.CENTER
            setPadding(shell.dp(16f).toInt(), shell.dp(24f).toInt(), shell.dp(16f).toInt(), shell.dp(24f).toInt())
        } else appsGrid(apps) { a ->
            shell.menu(a.label, arrayOf("Unhide", "App info", "Uninstall")) { w ->
                when (w) {
                    0 -> {
                        prefs.hidden = prefs.hidden - a.key
                        closeOverlay(); shell.hiddenChanged()
                        shell.toast("${a.label} is visible again")
                    }
                    1 -> launcherApps.startAppDetailsActivity(a.component, a.user, null, null)
                    2 -> shell.uninstall(a)
                }
            }
        }
        panel(labelView("Hidden").apply { textSize = 20f }, content)
    }

    /** An App Library folder opened in full. Hold an app and drag it to rearrange the folder. */
    private fun openLibGroup(title: String, scrollY: Int = 0) {
        val g = groups.firstOrNull { it.title == title } ?: return
        val apps = g.keys.mapNotNull { shell.byKey(it) }
        var drag: LibDragLayer? = null
        val sv = panel(labelView(shown(title)).apply { textSize = 20f }, View(ctx), wrap = { sv ->
            LibDragLayer(ctx, sv).also { drag = it; it.addView(sv, FrameLayout.LayoutParams(-1, -2)) }
        })
        val layer = drag ?: return
        sv.removeAllViews()
        sv.addView(appsGrid(apps, layer) { a -> libAppMenu(a) })
        layer.onDrop = { from, to ->
            val shownKeys = apps.map { it.key }
            // The two apps exchange places; apps not listed here (hidden ones) keep a place after them.
            val keys = AppCategories.swapped(shownKeys, from, to) + libAppOrder()[title].orEmpty().filter { it !in shownKeys }
            saveLibAppOrder(libAppOrder() + (title to keys))
            val y = sv.scrollY
            sv.post { // after this touch is done: the panel handling it is replaced
                closeOverlay()
                refreshLibrary()
                openLibGroup(title, y) // reopen with the new order, where the user was
            }
        }
        // Drag an app out of the panel: the folder fades away and the app can be dropped on any folder tile.
        layer.onEscape = { i, x, y -> apps.getOrNull(i)?.let { startEscape(it, x, y) } }
        layer.onEscapedMove = { x, y -> moveEscape(x, y) }
        layer.onEscapedDrop = { x, y, dropped -> endEscape(title, x, y, dropped) }
        if (scrollY > 0) sv.post { sv.scrollTo(0, scrollY) }
    }

    // ---------- App Library: an app dragged out of an open folder ----------

    private var escapeApp: AppEntry? = null
    private var escapeGhost: ImageView? = null
    private var escapeX = 0f
    private var escapeY = 0f

    /** Scrolls the library while the app is held near the top or bottom of the screen. */
    private val escapeScroll = object : Runnable {
        override fun run() {
            if (escapeGhost == null) return
            val h = root.height
            val step = when {
                escapeY < h * 0.15f -> -shell.dp(10f).toInt()
                escapeY > h * 0.85f -> shell.dp(10f).toInt()
                else -> 0
            }
            if (step != 0) { libraryScroll?.scrollBy(0, step); libDrag?.highlight(libDrag?.indexAtScreen(escapeX, escapeY) ?: -1) }
            root.postOnAnimation(this)
        }
    }

    private fun startEscape(a: AppEntry, rawX: Float, rawY: Float) {
        escapeApp = a
        // The panel stays attached (it still owns this touch) but disappears.
        overlay?.animate()?.alpha(0f)?.setDuration(150)?.start()
        val size = shell.dp(64f).toInt()
        escapeGhost = ImageView(ctx).apply {
            setImageBitmap(icons.bitmap(a))
            scaleX = 1.1f; scaleY = 1.1f
            elevation = shell.dp(8f)
        }.also { root.addView(it, FrameLayout.LayoutParams(size, size)) }
        moveEscape(rawX, rawY)
        root.postOnAnimation(escapeScroll)
    }

    private fun moveEscape(rawX: Float, rawY: Float) {
        val g = escapeGhost ?: return
        escapeX = rawX; escapeY = rawY
        val r = IntArray(2); root.getLocationOnScreen(r)
        g.x = rawX - r[0] - g.width / 2f
        g.y = rawY - r[1] - g.height / 2f
        libDrag?.highlight(libDrag?.indexAtScreen(rawX, rawY) ?: -1)
    }

    /** Drop on a folder tile = move the app there; anywhere else = nothing changes. */
    private fun endEscape(from: String, rawX: Float, rawY: Float, dropped: Boolean) {
        val a = escapeApp
        val i = if (dropped) libDrag?.indexAtScreen(rawX, rawY) ?: -1 else -1
        val target = groups.getOrNull(i)?.title
        root.removeCallbacks(escapeScroll)
        escapeGhost?.let { root.removeView(it) }
        escapeGhost = null; escapeApp = null
        libDrag?.highlight(-1)
        // Finish after this touch event: the panel being removed is the one delivering it.
        root.post {
            closeOverlay()
            if (a != null && target != null && target != from) moveAppToFolder(a, target)
        }
    }

    /** Last tile: create your own App Library folder. */
    private fun newFolderTile(m: LibraryMetrics): View {
        val d = ctx.resources.displayMetrics.density
        fun px(v: Float) = (v * d).toInt()
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(FrameLayout(ctx).apply {
                background = libGlass(px(m.tile * 0.18f).toFloat())
                addView(TextView(ctx).apply {
                    text = "＋"; setTextColor(Color.argb(220, 255, 255, 255)); textSize = 40f; gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener { newLibFolder() }
                // Secret: hold for 1.5 s → PIN → hidden apps. A normal tap still makes a folder; scrolling cancels.
                val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
                var downX = 0f; var downY = 0f; var fired = false
                val secret = Runnable {
                    fired = true
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    com.prakhar.calmlauncher.HiddenLock.unlock(ctx, prefs) { showHidden() }
                }
                setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; fired = false; v.isPressed = true; v.postDelayed(secret, com.prakhar.calmlauncher.HOLD_MS) }
                        android.view.MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(ev.x - downX) > slop || kotlin.math.abs(ev.y - downY) > slop) { v.removeCallbacks(secret); v.isPressed = false }
                        android.view.MotionEvent.ACTION_UP -> { v.removeCallbacks(secret); if (v.isPressed && !fired) v.performClick(); v.isPressed = false }
                        android.view.MotionEvent.ACTION_CANCEL -> { v.removeCallbacks(secret); v.isPressed = false }
                    }
                    true
                }
            }, LinearLayout.LayoutParams(px(m.tile), px(m.tile)))
            addView(libLabel("New Folder"), LinearLayout.LayoutParams(-1, -2))
        }
    }

    // ---------- App Library: app menu + the user's own folders ----------

    private fun libAppMenu(a: AppEntry): android.app.Dialog {
        val inFolder = buildGroups().firstOrNull { a.key in it.keys }?.title
        val opts = ArrayList<Pair<String, () -> Unit>>()
        opts += "Add to Home Screen" to { if (!addToHome(a)) shell.toast("Already on Home Screen") }
        opts += "Move to folder…" to { moveToLibFolder(a) }
        if (inFolder != null) opts += "Remove from \"${shown(inFolder)}\"" to {
            // Out of every folder; still in search, and "Move to folder…" puts it back.
            closeOverlay()
            saveLibMoved(libMoved() + (a.key to AppCategories.NO_FOLDER))
            saveLibFolders(libFolders().map { LibGroup(it.title, it.keys - a.key) })
            shell.toast("${a.label} isn't in a folder now. Find it with search.")
        }
        opts += "Hide app" to {
            // Leaves no trace on screen; seen again only with the hidden-apps PIN.
            prefs.hidden = prefs.hidden + a.key
            shell.hiddenChanged()
            shell.toast("${a.label} hidden")
        }
        opts += "App info" to { launcherApps.startAppDetailsActivity(a.component, a.user, null, null) }
        opts += "Uninstall" to { shell.uninstall(a) }
        return shell.menu(a.label, opts.map { it.first }.toTypedArray()) { opts[it].second() }
    }

    private fun libFolders(): List<LibGroup> {
        val saved = try {
            val arr = org.json.JSONArray(prefs.iosLibFolders ?: "[]")
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val ks = o.optJSONArray("ks")
                LibGroup(o.optString("n").ifBlank { return@mapNotNull null }, (0 until (ks?.length() ?: 0)).map { ks!!.getString(it) })
            }
        } catch (e: Exception) {
            emptyList()
        }
        // Older versions (and old backups) allowed a folder named like a built-in one, e.g. "Work": rename it
        // once, since folders are told apart by name. Written straight to prefs: this runs while rendering.
        val fixed = AppCategories.uniqueTitles(saved, AppCategories.builtIn + AppCategories.builtIn.map { shown(it) })
        if (fixed != saved) prefs.iosLibFolders = foldersJson(fixed)
        return fixed
    }

    private fun foldersJson(list: List<LibGroup>) = org.json.JSONArray().apply {
        list.forEach { g -> put(org.json.JSONObject().put("n", g.title).put("ks", org.json.JSONArray(g.keys))) }
    }.toString()

    private fun libMoved(): Map<String, String> = try {
        val o = org.json.JSONObject(prefs.iosLibMoved ?: "{}")
        o.keys().asSequence().associateWith { o.getString(it) }
    } catch (e: Exception) {
        emptyMap()
    }

    /**
     * Saves only; the caller re-renders (via saveLibFolders). Entries for apps not visible right now are kept:
     * a paused work profile or a backup restored before reinstalling must not lose its folder choices.
     */
    private fun saveLibMoved(map: Map<String, String>) {
        prefs.iosLibMoved = org.json.JSONObject(map).toString()
    }

    private fun saveLibFolders(list: List<LibGroup>) {
        prefs.iosLibFolders = foldersJson(list)
        refreshLibrary()
    }

    private fun libOrder(): List<String> = try {
        val arr = org.json.JSONArray(prefs.iosLibOrder ?: "[]")
        (0 until arr.length()).map { arr.getString(it) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun libAppOrder(): Map<String, List<String>> = try {
        val o = org.json.JSONObject(prefs.iosLibAppOrder ?: "{}")
        o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } } }
    } catch (e: Exception) {
        emptyMap()
    }

    private fun saveLibAppOrder(map: Map<String, List<String>>) {
        prefs.iosLibAppOrder = org.json.JSONObject(map.mapValues { org.json.JSONArray(it.value) }).toString()
    }

    private fun saveLibOrder(titles: List<String>) {
        prefs.iosLibOrder = org.json.JSONArray(titles).toString()
    }

    /** Rebuild the App Library after an edit, staying where the user was scrolled. */
    private fun refreshLibrary() {
        keepLibraryScroll = libraryScroll?.scrollY ?: 0
        libraryCache = null
        render()
    }

    /**
     * [own] = a name this folder may take even though it's reserved (a built-in going back to its own title).
     * [onRevive] = called with a built-in's title when the name is one that's hidden now (empty or deleted),
     * instead of refusing a name the user can't see; without it such names are refused as before.
     */
    private fun askName(title: String, initial: String, own: String? = null, onRevive: ((String, String) -> Unit)? = null, onOk: (String) -> Unit) {
        val input = EditText(ctx).apply {
            setText(initial); isSingleLine = true; hint = "Folder name"
            val p = shell.dp(24f).toInt(); setPadding(p, p / 2, p, p / 2)
        }
        android.app.AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setView(input)
            .setPositiveButton("OK") { _, _ ->
                val n = input.text.toString().trim()
                val hidden = if (onRevive != null && n.isNotEmpty()) {
                    AppCategories.hiddenBuiltIn(n, buildGroups().map { it.title }, ::shown)
                } else null
                when {
                    n.isEmpty() -> {}
                    hidden != null && libFolders().none { it.title.equals(n, true) } -> onRevive!!(hidden, n)
                    takenNames().any { it.equals(n, true) } && !n.equals(initial, true) && !n.equals(own, true) -> shell.toast("A folder named \"$n\" already exists")
                    else -> onOk(n)
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun newLibFolder(then: ((String) -> Unit)? = null) {
        askName("New folder", "", onRevive = { title, typed ->
            // Same name as a built-in that's hidden (empty or deleted): bring that one back, no second folder.
            reviveBuiltIn(title, typed)
            refreshLibrary()
            if (then != null) then(title) else pickLibFolderApps(title)
        }) { name ->
            saveLibFolders(libFolders() + LibGroup(name, emptyList()))
            if (then != null) then(name) else pickLibFolderApps(name)
        }
    }

    /** Un-delete built-in [title] and show it under the name the user typed (its own title drops any rename). */
    private fun reviveBuiltIn(title: String, typed: String) {
        saveLibDeleted(libDeleted() - title)
        saveLibNames(if (typed.equals(title, true)) libNames() - title else libNames() + (title to typed))
    }

    /**
     * Your folder [custom] renamed to a built-in's name while that built-in is hidden: it becomes that built-in,
     * keeping its apps, place and app order (folders are told apart by name, so two can't share one).
     */
    private fun adoptBuiltIn(custom: String, title: String, typed: String) {
        val mine = libFolders().firstOrNull { it.title == custom } ?: return
        reviveBuiltIn(title, typed)
        saveLibMoved(libMoved() + mine.keys.associateWith { title })
        saveLibOrder(AppCategories.renamedInOrder(libOrder(), groups.map { it.title }, custom, title))
        val apps = libAppOrder()[custom]
        saveLibAppOrder(libAppOrder() - custom - title + (if (apps != null) mapOf(title to apps) else emptyMap()))
        saveLibFolders(libFolders().filterNot { it.title == custom })
    }

    /**
     * Full-screen picker for one of your folders: every app with its icon, the folder it's in now, and a tick.
     * Ticked apps move here (leaving any other folder); unticked ones that were here end up in no folder.
     */
    private fun pickLibFolderApps(name: String) {
        val apps = shell.apps.filter { it.key !in prefs.hidden }.sortedBy { it.label.lowercase() }
        val mine = libFolders().any { it.title == name }
        // A built-in's apps are whatever lands in it now (its category plus moves); a custom folder's are saved.
        val current = (if (mine) libFolders().firstOrNull { it.title == name }?.keys
            else buildGroups().firstOrNull { it.title == name }?.keys)?.toSet() ?: emptySet()
        // Where each app is now, so ticking one plainly means moving it here.
        val folderOf = buildGroups().filter { it.title != name }.flatMap { g -> g.keys.map { it to shown(g.title) } }.toMap()
        fun closePicker() {
            ctx.window.insetsController?.hide(android.view.WindowInsets.Type.ime())
            closeOverlay()
        }
        val page = AppGridPicker.build(
            ctx, { shell.dp(it).toInt() }, shown(name), apps,
            initial = apps.map { it.key }.filter { it in current },
            icon = { android.graphics.drawable.BitmapDrawable(ctx.resources, icons.bitmap(it)) },
            caption = { a -> if (a.key in current) "This folder" else folderOf[a.key] ?: "No folder" },
            onCancel = { closePicker() },
        ) { pickedList ->
            closePicker()
            val picked = pickedList.toSet()
            // Hidden apps aren't listed, so they can't be "unticked": they stay in this folder.
            val chosen = apps.map { it.key }.filter { it in picked } + current.filter { it in prefs.hidden }
            // Unticked apps that were listed leave the folder; apps not installed right now keep their place.
            val dropped = current.filter { k -> apps.any { it.key == k } } - chosen.toSet()
            if (mine) {
                saveLibMoved(libMoved() - chosen.toSet() + dropped.associateWith { AppCategories.NO_FOLDER })
                saveLibFolders(libFolders().map { g ->
                    if (g.title == name) LibGroup(g.title, chosen) else LibGroup(g.title, g.keys - chosen.toSet())
                })
            } else {
                // Built-in: a move puts an app here; a custom folder would win over the move, so ticked apps leave those.
                saveLibMoved(libMoved() + chosen.associateWith { name } + dropped.associateWith { AppCategories.NO_FOLDER })
                saveLibFolders(libFolders().map { g -> LibGroup(g.title, g.keys - chosen.toSet()) })
            }
        }
        closeOverlay()
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        overlay = page // Back and Home close it like other overlays (nothing saved)
    }

    /** Any folder is a target: the user's own and the built-in groups (even empty ones), minus where it is now. */
    private fun moveToLibFolder(a: AppEntry) {
        val custom = libFolders().map { it.title }
        val current = buildGroups().firstOrNull { a.key in it.keys }?.title
        val targets = (custom + (AppCategories.builtIn - libDeleted())).filter { it != current }
        shell.pickFrom("Move ${a.label} to", (targets.map { shown(it) } + "New folder…").toTypedArray()) { w ->
            if (w < targets.size) moveAppToFolder(a, targets[w]) else newLibFolder { moveAppToFolder(a, it) }
        }
    }

    private fun moveAppToFolder(a: AppEntry, target: String) {
        closeOverlay() // an open group panel would still list the app in its old place
        val toCustom = libFolders().any { it.title == target }
        // A custom folder wins over a move, so leaving one means clearing it; a move is only kept for built-ins.
        saveLibMoved(if (toCustom) libMoved() - a.key else libMoved() + (a.key to target))
        saveLibFolders(libFolders().map { g ->
            if (g.title == target) LibGroup(g.title, (g.keys - a.key) + a.key) else LibGroup(g.title, g.keys - a.key)
        })
        shell.toast("Moved to \"${shown(target)}\"")
    }

    /** Every folder: rename and delete; your own folders also pick their apps. */
    private fun libFolderMenu(name: String): android.app.Dialog {
        if (libFolders().none { it.title == name }) {
            return shell.menu(shown(name), arrayOf("Rename", "Add or remove apps", "Delete folder")) { w ->
                when (w) {
                    0 -> askName("Rename folder", shown(name), own = name) { n ->
                        // Built-ins keep their identity (category, order, moves); only the name shown changes.
                        saveLibNames(if (n == name) libNames() - name else libNames() + (name to n))
                        refreshLibrary()
                    }
                    1 -> pickLibFolderApps(name)
                    2 -> confirmDeleteFolder(name)
                }
            }
        }
        return shell.menu(name, arrayOf("Rename", "Add or remove apps", "Delete folder")) { w ->
            when (w) {
                0 -> askName("Rename folder", name, onRevive = { title, typed -> adoptBuiltIn(name, title, typed) }) { n ->
                    // Keep its place and app order; drop anything left from an old folder that had the new name.
                    saveLibOrder(libOrder().filter { it != n }.map { if (it == name) n else it })
                    val apps = libAppOrder()[name]
                    saveLibAppOrder(libAppOrder() - name - n + (if (apps != null) mapOf(n to apps) else emptyMap()))
                    saveLibFolders(libFolders().map { if (it.title == name) LibGroup(n, it.keys) else it })
                }
                1 -> pickLibFolderApps(name)
                2 -> confirmDeleteFolder(name)
            }
        }
    }

    /** The name a folder shows: built-ins can be renamed without changing what they are. */
    private fun shown(title: String) = libNames()[title] ?: title

    /** Names a new or renamed folder can't use: every shown name, and every built-in's own title. */
    private fun takenNames() = libFolders().map { it.title } + AppCategories.builtIn + AppCategories.builtIn.map { shown(it) }

    private fun libNames(): Map<String, String> = try {
        val o = org.json.JSONObject(prefs.iosLibNames ?: "{}")
        o.keys().asSequence().associateWith { o.getString(it) }
    } catch (e: Exception) {
        emptyMap()
    }

    private fun saveLibNames(map: Map<String, String>) {
        prefs.iosLibNames = org.json.JSONObject(map).toString()
    }

    /** Deleting a folder never uninstalls anything: its apps are just in no folder (search still finds them). */
    private fun confirmDeleteFolder(name: String) {
        val keys = groups.firstOrNull { it.title == name }?.keys.orEmpty()
        confirmRemove("Delete \"${shown(name)}\"?", "Delete folder") {
            val mine = libFolders().firstOrNull { it.title == name }
            if (mine != null) {
                // Its apps (hidden ones too) are in no folder now; its place and app order go with it.
                saveLibMoved(libMoved() + (keys + mine.keys).associateWith { AppCategories.NO_FOLDER })
                saveLibOrder(libOrder() - name)
                saveLibAppOrder(libAppOrder() - name)
                saveLibFolders(libFolders().filterNot { it.title == name })
            } else {
                saveLibDeleted(libDeleted() + name)
                refreshLibrary()
            }
            if (keys.isNotEmpty()) shell.toast("Folder deleted. Its apps are still installed; find them with search.")
        }
    }

    private fun libDeleted(): Set<String> = try {
        val arr = org.json.JSONArray(prefs.iosLibDeleted ?: "[]")
        (0 until arr.length()).map { arr.getString(it) }.toSet()
    } catch (e: Exception) {
        emptySet()
    }

    private fun saveLibDeleted(titles: Set<String>) {
        prefs.iosLibDeleted = org.json.JSONArray(titles.toList()).toString()
    }

    // ---------- widgets ----------

    private fun addWidget() {
        layout ?: return
        shell.pickWidget { id, info ->
            val cur = layout ?: return@pickWidget
            val cw = (root.width / cur.cols).coerceAtLeast(1)
            val w = ceil(info.minWidth / cw.toDouble()).toInt().coerceIn(1, cur.cols)
            val cellH = (gridHPx / cur.rows).coerceAtLeast(1)
            val h = ceil(info.minHeight / cellH.toDouble()).toInt().coerceIn(1, cur.rows) // any size, up to a full page
            if (!placeWidget(id, info.provider.flattenToShortString(), w, h)) {
                shell.widgetHost.deleteAppWidgetId(id)
                shell.toast("No space for this widget")
                return@pickWidget
            }
            try { shell.widgetHost.startListening() } catch (e: Exception) {}
        }
    }

    /** Put a widget on the current page if it fits, else another page, else a new page; show where it landed. */
    private fun placeWidget(id: Int, provider: String, w: Int, h: Int): Boolean {
        val cur = layout ?: return false
        val start = (pager.page - homeFirst).coerceIn(0, cur.pages.size - 1)
        val order = listOf(start) + cur.pages.indices.filter { it != start } + listOf(cur.pages.size)
        val (page, placed) = order.firstNotNullOfOrNull { p -> cur.withWidget(p, id, provider, w, h)?.let { p to it } } ?: return false
        layout = placed
        save()
        render()
        if (page != start) pager.post { pager.setPage(homeFirst + page) }
        return true
    }

    // ---------- settings ----------


    private fun relayout() {
        if (container == null) return
        measureAndLoad()
        render()
    }

    override fun settingsRows(): List<SettingRow> = listOf(
        SettingRow.Section("Home screen"),
        SettingRow.Slider("Icon size", 70, 130, prefs.iosIconScale, "%") { prefs.iosIconScale = it; icons.clear(); relayout() },
        SettingRow.Toggle("Show app names", null, prefs.iosShowLabels) { prefs.iosShowLabels = it; relayout() },
        SettingRow.Nav("Columns", "${prefs.iosColumns}") {
            shell.menu("Columns", arrayOf("4 columns", "5 columns")) { prefs.iosColumns = if (it == 1) 5 else 4; relayout(); shell.openSettings() }
        },
        SettingRow.Toggle("Dock", "Up to ${IosLayout.DOCK_MAX} apps at the bottom", prefs.iosDock) { prefs.iosDock = it; relayout() },
        SettingRow.Section("App Library"),
        SettingRow.Toggle("App Library", "Last page with apps grouped by category", prefs.iosAppLibrary) { prefs.iosAppLibrary = it; libraryCache = null; render() },
        SettingRow.Action("Restore deleted folders") {
            val gone = libDeleted()
            if (gone.isEmpty()) shell.toast("No built-in folders are deleted")
            else { saveLibDeleted(emptySet()); refreshLibrary(); shell.toast("Restored ${gone.joinToString { shown(it) }}") }
        },
        SettingRow.Toggle("Today View", "Widgets page to the left of your first home page", prefs.iosToday) { prefs.iosToday = it; render() },
        SettingRow.Section("Widgets"),
        SettingRow.Action("Add widget") { shell.closeSettings(); addWidget() },
        SettingRow.Section("Gestures"),
        SettingRow.Nav("Swipe up on Home", when (prefs.iosSwipeUp) {
            1 -> if (prefs.iosAppLibrary) "App Library" else "App Library (turned off)"
            2 -> "Search"
            else -> "Nothing"
        }) {
            // Only offer App Library while it exists; values stay 0 = nothing, 1 = App Library, 2 = search.
            val opts = if (prefs.iosAppLibrary) listOf("Nothing" to 0, "App Library" to 1, "Search" to 2) else listOf("Nothing" to 0, "Search" to 2)
            shell.menu("Swipe up on Home", opts.map { it.first }.toTypedArray()) { prefs.iosSwipeUp = opts[it].second; shell.openSettings() }
        },
        SettingRow.Nav("Swipe down on Home", if (prefs.iosSwipeHomeShade) "Notifications" else "Search") {
            shell.menu("Swipe down on Home", arrayOf("Search", "Notifications")) { prefs.iosSwipeHomeShade = it == 1; shell.openSettings() }
        },
        SettingRow.Nav("Swipe down on App Library", if (prefs.iosSwipeLibraryShade) "Notifications" else "Search") {
            shell.menu("Swipe down on App Library", arrayOf("Search", "Notifications")) { prefs.iosSwipeLibraryShade = it == 1; shell.openSettings() }
        },
        SettingRow.Nav("Suggested apps", prefs.iosSuggested.size.let { if (it == 0) "Off · pick up to 10 for search" else "$it in search" }) { pickSuggestedApps() },
        SettingRow.Toggle("Recents in App Library", "New installs first, then apps you open lately and most", prefs.iosLibRecents) {
            prefs.iosLibRecents = it; refreshLibrary()
        },
        SettingRow.Nav("New apps go to", if (prefs.iosNewAppsToHome) "Home Screen" else "App Library only") {
            shell.menu("New apps go to", arrayOf("Home Screen", "App Library only")) { prefs.iosNewAppsToHome = it == 0; shell.openSettings() }
        },
        SettingRow.Section("Wallpaper"),
        SettingRow.Slider("Dimming", 0, 60, prefs.iosWallpaperDim, "%") { prefs.iosWallpaperDim = it; applyBackdrop() },
        if (blurSupported()) SettingRow.Slider("Blur", 0, 40, prefs.iosWallpaperBlur) { prefs.iosWallpaperBlur = it; applyBackdrop() }
        else SettingRow.Nav("Blur", "Not supported on this phone") {},
        SettingRow.Section("Edit"),
        SettingRow.Action("Edit Home Screen") { shell.closeSettings(); startJiggle() },
        SettingRow.Action("Reset iOS layout", destructive = true) {
            shell.menu("Reset iOS layout?", arrayOf("Reset (folders and arrangement are lost)", "Cancel")) {
                if (it == 0) {
                    layout?.widgetIds()?.forEach { id -> shell.widgetHost.deleteAppWidgetId(id) }
                    prefs.widgetStyles = prefs.widgetStyles - (layout?.widgetIds().orEmpty()).toSet()
                    prefs.iosLayout = null; relayout()
                }
            }
        },
    )

    companion object {
        /** App Library / Today View backdrop: at least this dark (0..1) and blurred (dp), and always more than home. */
        private const val SIDE_DIM = 0.45f
        private const val SIDE_DIM_NO_BLUR = 0.62f
        private const val SIDE_EXTRA_DIM = 0.2f
        private const val SIDE_MAX_DIM = 0.8f
        private const val SIDE_BLUR_DP = 30f
        private const val SIDE_EXTRA_BLUR_DP = 15f

        private const val TAG_WIGGLE = "wiggle"
        private const val TAG_WIGGLE_WIDE = "wiggle-wide"
    }
}
