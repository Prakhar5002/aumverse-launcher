package com.prakhar.calmlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.SearchManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SectionIndexer
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import com.prakhar.calmlauncher.ios.IosUiFactory
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import kotlin.math.abs
import kotlin.math.max

/**
 * Calm launcher: Niagara-style favourites on a Minimalist-style black, text-only home screen.
 *
 * Battery rules this file follows:
 *  - Nothing runs while the launcher is off screen. Battery %, screen time and notification dots are
 *    read when home appears; widgets only receive updates while home is visible (host stops on onStop).
 *  - Optional features that need a system service (dots, double-tap lock) are off until turned on.
 *  - No icons, no animations, no network.
 */
class MainActivity : Activity(), Shell {

    override lateinit var prefs: Prefs
    private lateinit var repo: AppRepo
    private lateinit var launcherApps: LauncherApps
    private lateinit var widgetManager: AppWidgetManager
    override lateinit var widgetHost: AppWidgetHost
    override lateinit var icons: IconCache

    private lateinit var home: View
    private lateinit var root: View
    private lateinit var uiContainer: FrameLayout
    private lateinit var drawer: View
    private lateinit var clockBox: View
    private val analogFace by lazy { AnalogDateView(this) }
    private val dotFace by lazy { DotMatrixClockView(this) }
    private val lcdFace by lazy { LcdClockView(this) }
    private lateinit var clockHour: TextClock
    private lateinit var clockMin: TextClock
    private lateinit var clockClassic: TextClock
    private lateinit var accent: View
    private lateinit var card: View
    private lateinit var cardTime: TextClock
    private lateinit var cardDate: TextClock
    private lateinit var cardWeather: View
    private lateinit var cardIcon: WeatherIconView
    private lateinit var cardTemp: TextView
    private lateinit var cardCity: TextView
    private lateinit var flipBox: View
    private lateinit var flipHour: TextClock
    private lateinit var flipMin: TextClock
    private lateinit var minimalBox: View
    private lateinit var minimalHour: TextClock
    private lateinit var minimalMin: TextClock
    private lateinit var circleBox: View
    private lateinit var ring: RingView
    private lateinit var circleTime: TextClock
    private lateinit var circleDate: TextClock
    private lateinit var circleBattery: TextView
    private var weatherFetching = false
    private lateinit var cardDivider: View
    private lateinit var cardStats: View
    private lateinit var cardBatteryGroup: View
    private lateinit var cardBatteryIcon: BatteryIconView
    private lateinit var cardBattery: TextView
    private lateinit var cardStatsSep: View
    private lateinit var cardScreenGroup: View
    private lateinit var cardScreen: TextView
    private lateinit var date: TextClock
    private lateinit var info: TextView
    private lateinit var widgetBox: LinearLayout
    private lateinit var favBox: LinearLayout
    private lateinit var btnLeft: android.widget.ImageButton
    private lateinit var btnRight: android.widget.ImageButton
    private var torchId: String? = null
    private var torchOn = false
    private lateinit var gap: View
    private lateinit var hint: TextView
    private lateinit var list: ListView
    private lateinit var search: EditText
    private lateinit var searchFab: View
    private lateinit var infoChips: LinearLayout
    private lateinit var homeAlpha: AlphabetBar
    private var letterPanel: View? = null
    private lateinit var alphabet: AlphabetBar
    private lateinit var gestures: GestureDetector

    private val adapter = RowAdapter()
    private val main = Handler(Looper.getMainLooper())
    override var apps: List<AppEntry> = emptyList()
        private set
    override val activity: Activity get() = this

    /** The active home UI. Minimal lives in this file (see MinimalAdapter); other UIs are separate classes. */
    private val minimalUi = MinimalAdapter()
    private var ui: HomeUi = minimalUi
    private val isMinimal get() = ui === minimalUi
    private var appsDirty = true
    private var resumed = false
    /** Asked Android to make us the home app during this app session (once per launch, never nags). */
    private var askedHomeRole = false

    private fun isDefaultHome(): Boolean = try {
        getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_HOME)
    } catch (e: Exception) { true }

    /** Android's own "Set as default home app?" prompt; falls back to the system screen if it can't be shown. */
    private fun requestDefaultHome() {
        askedHomeRole = true
        try {
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME) && !rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)) {
                @Suppress("DEPRECATION")
                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), REQ_HOME_ROLE)
                return
            }
        } catch (e: Exception) {}
        safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
    }
    private var drawerOpen = false
    private var touchOnWidget = false
    private var drawerOpenedMidGesture = false
    private var pendingWidgetId = -1
    private var infoSeq = 0
    /**
     * A launcher must never let Back leave home: the system would push this task to the background and
     * show whatever home task is behind it (e.g. One UI Home). Back only closes the app list; on home it does nothing.
     */
    private val backCallback = OnBackInvokedCallback {
        when {
            welcome != null -> welcome?.back(); tour != null -> tour?.finish()
            closeFavPicker() -> {}
            clockMoving -> endClockMove()
            settingsOpen -> if (settingsScreen?.back() != true) closeSettings()
            letterPanel != null -> closeLetterPanel()
            drawerOpen -> closeDrawer()
            else -> ui.onBack()
        }
    }

    /** Event-driven: the system calls this only when packages change. Zero cost while idle. */
    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = markDirty()
        override fun onPackageAdded(packageName: String, user: UserHandle) = markDirty()
        override fun onPackageChanged(packageName: String, user: UserHandle) = markDirty()
        override fun onPackagesAvailable(p: Array<out String>, user: UserHandle, replacing: Boolean) = markDirty()
        override fun onPackagesUnavailable(p: Array<out String>, user: UserHandle, replacing: Boolean) = markDirty()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        // First run: offer the UI chooser. Anyone who already has settings (an update) is treated as set up.
        val firstRun = !prefs.onboarded && (prefs.isFresh() || prefs.welcomePending) // pending: rebuilt mid-welcome
        if (!firstRun && !prefs.onboarded) prefs.onboarded = true
        // Updating from an older version: settings the user never changed keep their old defaults.
        if (firstRun) prefs.markDefaultsCurrent()
        else prefs.keepPreviousDefaults(SWIPE_NONE, CornerAction.FOCUS.id, CLOCK_TOP_LAYOUT)
        repo = AppRepo(this)
        launcherApps = getSystemService(LauncherApps::class.java)
        widgetManager = AppWidgetManager.getInstance(this)
        widgetHost = AppWidgetHost(applicationContext, WIDGET_HOST_ID)
        icons = IconCache(this, getColor(R.color.text))

        root = findViewById(R.id.root)
        uiContainer = findViewById(R.id.uiContainer)
        home = findViewById(R.id.home)
        drawer = findViewById(R.id.drawer)
        clockBox = findViewById(R.id.clockBox)
        // Drawn clock faces (added in code; one visible at a time like the XML ones).
        (clockBox as LinearLayout).apply {
            addView(analogFace, LinearLayout.LayoutParams(-2, -2))
            addView(dotFace, LinearLayout.LayoutParams(-2, -2))
            addView(lcdFace, LinearLayout.LayoutParams(-2, -2))
        }
        clockHour = findViewById(R.id.clockHour)
        clockMin = findViewById(R.id.clockMin)
        clockClassic = findViewById(R.id.clockClassic)
        accent = findViewById(R.id.accent)
        card = findViewById(R.id.card)
        cardTime = findViewById(R.id.cardTime)
        cardDate = findViewById(R.id.cardDate)
        cardWeather = findViewById(R.id.cardWeather)
        cardIcon = findViewById(R.id.cardIcon)
        cardTemp = findViewById(R.id.cardTemp)
        cardCity = findViewById(R.id.cardCity)
        flipBox = findViewById(R.id.flipBox)
        flipHour = findViewById(R.id.flipHour)
        flipMin = findViewById(R.id.flipMin)
        minimalBox = findViewById(R.id.minimalBox)
        minimalHour = findViewById(R.id.minimalHour)
        minimalMin = findViewById(R.id.minimalMin)
        circleBox = findViewById(R.id.circleBox)
        ring = findViewById(R.id.ring)
        circleTime = findViewById(R.id.circleTime)
        circleDate = findViewById(R.id.circleDate)
        circleBattery = findViewById(R.id.circleBattery)
        cardDivider = findViewById(R.id.cardDivider)
        cardStats = findViewById(R.id.cardStats)
        cardBatteryGroup = findViewById(R.id.cardBatteryGroup)
        cardBatteryIcon = findViewById(R.id.cardBatteryIcon)
        cardBattery = findViewById(R.id.cardBattery)
        cardStatsSep = findViewById(R.id.cardStatsSep)
        cardScreenGroup = findViewById(R.id.cardScreenGroup)
        cardScreen = findViewById(R.id.cardScreen)
        cardWeather.setOnClickListener {
            if (prefs.weatherCity == null) askCity() else webSearch("weather ${prefs.weatherCity}")
        }
        date = findViewById(R.id.date)
        info = findViewById(R.id.info)
        widgetBox = findViewById(R.id.widgets)
        favBox = findViewById(R.id.favs)
        btnLeft = findViewById(R.id.btnLeft)
        btnRight = findViewById(R.id.btnRight)
        btnLeft.setOnClickListener { runCorner(leftAction()) }
        btnRight.setOnClickListener { runCorner(rightAction()) }
        btnLeft.setOnLongClickListener { pickCorner(left = true); true }
        btnRight.setOnLongClickListener { pickCorner(left = false); true }
        gap = findViewById(R.id.gap)
        hint = findViewById(R.id.hint)
        list = findViewById(R.id.list)
        search = findViewById(R.id.search)
        alphabet = findViewById(R.id.alphabet)
        alphabet.compact = true
        // Browsing starts a third of the way down (thumb reach); rows scroll up into the space and fade.
        list.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) applyListTopSpace() }
        searchFab = findViewById(R.id.searchFab)
        infoChips = findViewById(R.id.infoChips)
        searchFab.setOnClickListener { startSearch() }
        secretHold(searchFab) { HiddenLock.unlock(this, prefs) { hiddenAppsSheet() } } // hold 1.5 s → PIN → hidden apps
        Motion.userEnabled = prefs.animations
        homeAlpha = findViewById(R.id.homeAlpha)
        // Auto clock colour follows wallpaper changes.
        try { android.app.WallpaperManager.getInstance(this).addOnColorsChangedListener(wallpaperColorsListener, main) } catch (e: Exception) {}
        home.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (!clockMoving) home.post { applyClockOffset() } }
        homeAlpha.showBubble = false
        homeAlpha.compact = true // same compact, thumb-reach index as the app list
        homeAlpha.onPick = { i -> homeAlpha.letters.getOrNull(i)?.let { showLetterPanel(it) } }
        homeAlpha.onRelease = { letterPanelLetter?.let { openListAtLetter(it) } }
        alphabet.onPick = { i ->
            window.insetsController?.hide(WindowInsets.Type.ime()) // more room while browsing by letter
            list.setSelection(adapter.getPositionForSection(i))
        }

        // Edge-to-edge (enforced on Android 15): pad for status bar, nav bar and keyboard.
        // Edge-to-edge (enforced on Android 15): pad for status/nav bars. Only the app list makes room for the
        // keyboard — if the whole screen shrank, favourites refreshed while the keyboard was up (e.g. a notification
        // changing a dot) were auto-fitted to the smaller space and stayed small after the list closed.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            drawer.setPadding(drawer.paddingLeft, drawer.paddingTop, drawer.paddingRight, (ime.bottom - bars.bottom).coerceAtLeast(0))
            if (drawerOpen) onKeyboardChanged(insets.isVisible(WindowInsets.Type.ime()))
            imeListener?.invoke((ime.bottom - bars.bottom).coerceAtLeast(0))
            WindowInsets.CONSUMED
        }
        // Safety net: whenever the home area changes height, re-fit the favourites to the real space.
        home.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (isMinimal && bottom - top != oldBottom - oldTop && bottom - top > 0) home.post { fitHome() }
        }

        clockBox.setOnClickListener { safeStart(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        clockBox.setOnLongClickListener { startClockMove(); true } // edit mode (move clock, wallpaper, widgets, settings)
        date.setOnClickListener {
            safeStart(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))
        }
        // Long-press empty space: edit mode with a Done button (Settings is one tap from there), not Settings directly.
        home.setOnLongClickListener { startClockMove(); true }

        list.adapter = adapter
        defaultSelector // capture before any change
        list.setOnItemClickListener { _, _, pos, _ -> adapter.getItem(pos).let { if (it !is Row.Header) open(it) } }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val row = adapter.getItem(pos)
            if (row is Row.App) { appMenu(row.app); true } else false
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                adapter.filter(s?.toString().orEmpty())
                applyListTopSpace()
            }
        })
        // Keyboard "Go" runs the top result (app, calculator, setting, contact or web search).
        search.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO) { adapter.first()?.let { open(it) }; true } else false
        }

        // Always registered (not only while the app list is open) so Back can never leave the launcher.
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
        gestures = GestureDetector(this, HomeGestures())
        launcherApps.registerCallback(packageCallback, main)
        applyStyle()
        refresh()
        applyListLayout()
        renderWidgets()
        // Start in the saved UI style (Minimal by default).
        applyWallpaperFor(minimalUi)
        if (prefs.uiStyle != minimalUi.id) {
            minimalUi.detach()
            ui = IosUiFactory.create(this)
            applyWallpaperFor(ui)
            ui.attach(uiContainer)
        }
        if (firstRun) showWelcome()
    }

    // ---------- first run: choose a UI ----------

    private var welcome: WelcomeScreen? = null

    /** Full-screen card over the live home: picking a style switches the real home behind it. */
    private fun showWelcome() {
        val w = WelcomeScreen(this, ui.id, onPick = { switchStyle(it) }, onDone = { finishWelcome() })
        welcome = w
        prefs.welcomePending = true
        (window.decorView as ViewGroup).addView(w.view, FrameLayout.LayoutParams(-1, -1)) // edge to edge, over the bars
    }

    private fun finishWelcome() {
        val w = welcome ?: return
        welcome = null
        (window.decorView as ViewGroup).removeView(w.view)
        prefs.onboarded = true
        prefs.welcomePending = false
        showTour(askHomeAfter = true) // a few tips for the chosen UI, then make AumVex the home app
    }

    private var tour: TourScreen? = null

    /** Three quick tips for the current UI over the live home (first run, or Settings → Show the quick tour). */
    private fun showTour(askHomeAfter: Boolean = false) {
        if (tour != null) return
        val t = TourScreen(this, ui.id) {
            tour?.let { (window.decorView as ViewGroup).removeView(it.view) }
            tour = null
            if (askHomeAfter && !isDefaultHome()) requestDefaultHome()
        }
        tour = t
        (window.decorView as ViewGroup).addView(t.view, FrameLayout.LayoutParams(-1, -1))
        t.view.requestApplyInsets() // added after start-up: ask for the bar sizes so the card clears the gesture bar
    }

    // ---------- gestures ----------

    /**
     * Home: swipe up = app list, swipe down = notifications, swipe left/right = chosen apps,
     * double-tap = lock. App list: swipe down at the top = close.
     */
    private inner class HomeGestures : GestureDetector.SimpleOnGestureListener() {
        private val minDist = dp(80f)
        override fun onDown(e: MotionEvent) = true

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (drawerOpen) return false
            lockScreen()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val start = e1 ?: return false
            val dy = e2.y - start.y
            val dx = e2.x - start.x
            val vertical = abs(dy) >= abs(dx)
            if (drawerOpen) {
                if (vertical && dy > minDist && vy > 500f && !list.canScrollVertically(-1)) { closeDrawer(); return true }
                return false
            }
            if (vertical) {
                if (abs(dy) < minDist || abs(vy) < 500f) return false
                if (dy < 0) { if (prefs.homeSwipeUp == 1) openSearch() else openDrawer() } else expandNotifications()
            } else {
                if (abs(dx) < minDist || abs(vx) < 500f) return false
                swipeApp(if (dx > 0) prefs.swipeRight else prefs.swipeLeft, if (dx > 0) "right" else "left")
            }
            return true
        }
    }

    // ---------- drag to rearrange home favourites ----------

    private var dragView: View? = null
    private var dragApp: AppEntry? = null
    private var dragFrom = -1
    private var dragTo = -1
    private var dragCount = 0
    private var dragStartY = 0f
    private var dragMoved = false
    private var dragNeedsCancel = false
    private var lastRawY = 0f
    private val touchSlop by lazy { android.view.ViewConfiguration.get(this).scaledTouchSlop }

    /** Long-press lifts the app; moving reorders it, releasing in place opens the app menu instead. */
    private fun startFavDrag(v: View, app: AppEntry, index: Int, count: Int) {
        dragView = v; dragApp = app; dragFrom = index; dragTo = index; dragCount = count
        dragStartY = lastRawY; dragMoved = false; dragNeedsCancel = true
        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        v.animate().scaleX(1.06f).scaleY(1.06f).alpha(0.9f).setDuration(120).start()
        v.elevation = dp(6f)
    }

    private fun handleFavDrag(v: View, ev: MotionEvent) {
        val dy = ev.rawY - dragStartY
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (abs(dy) > touchSlop) dragMoved = true
                v.translationY = dy
                // Where would the lifted row land? Count the other rows whose middle is above its centre.
                val centre = v.top + v.height / 2f + dy
                var to = 0
                for (i in 0 until favBox.childCount) {
                    if (i == dragFrom) continue
                    val c = favBox.getChildAt(i)
                    if (c.top + c.height / 2f < centre) to++
                }
                if (to != dragTo) {
                    dragTo = to
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    // Slide the rows in between to open a gap.
                    for (i in 0 until favBox.childCount) {
                        if (i == dragFrom) continue
                        val shift = when {
                            dragFrom < dragTo && i in (dragFrom + 1)..dragTo -> -v.height.toFloat()
                            dragFrom > dragTo && i in dragTo until dragFrom -> v.height.toFloat()
                            else -> 0f
                        }
                        favBox.getChildAt(i).animate().translationY(shift).setDuration(140).start()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> endFavDrag(ev.actionMasked == MotionEvent.ACTION_UP)
        }
    }

    private fun endFavDrag(commit: Boolean) {
        val v = dragView ?: return
        val app = dragApp
        val from = dragFrom; val to = dragTo; val moved = dragMoved; val count = dragCount
        dragView = null; dragApp = null
        for (i in 0 until favBox.childCount) favBox.getChildAt(i).animate().cancel()
        for (i in 0 until favBox.childCount) favBox.getChildAt(i).translationY = 0f
        v.scaleX = 1f; v.scaleY = 1f; v.alpha = 1f; v.elevation = 0f
        if (!commit) return
        if (!moved) { if (app != null) favouriteMenu(app, from, count); return }
        if (to != from) {
            val favs = prefs.favourites.filter { byKey(it) != null }.toMutableList()
            if (from in favs.indices) { favs.add(to.coerceIn(0, favs.size - 1), favs.removeAt(from)); setFavourites(favs) }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastRawY = ev.rawY
        // No home gestures under overlays (settings, letter panel, first-run card, tour, favourites picker).
        if (settingsOpen || letterPanel != null || welcome != null || tour != null || favPicker != null) return super.dispatchTouchEvent(ev)
        clockMoveBar?.let { bar ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && hit(bar, ev)) moveOnBar = true
            if (moveOnBar) { if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) moveOnBar = false; return super.dispatchTouchEvent(ev) }
            handleClockDrag(ev); return true
        }
        // Non-Minimal UIs handle their own home gestures; the app list (drawer) keeps the shared ones.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) drawerOpenedMidGesture = false
        if (!isMinimal && !drawerOpen) {
            val consumed = ui.onTouch(ev)
            val r = if (consumed) true else super.dispatchTouchEvent(ev)
            if (drawerOpen) drawerOpenedMidGesture = true // e.g. iOS swipe-down search opened during this touch
            return r
        }
        // The rest of the swipe that opened the list must not be read as "close it" (gestures never saw its DOWN).
        if (drawerOpenedMidGesture) return super.dispatchTouchEvent(ev)
        dragView?.let { v ->
            // First event after the lift: cancel the row's own press so it doesn't also count as a tap.
            if (dragNeedsCancel) {
                dragNeedsCancel = false
                val c = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(c)
                c.recycle()
            }
            handleFavDrag(v, ev)
            return true
        }
        // Touches that start on a widget belong to the widget (no swipe/double-tap handling).
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            touchOnWidget = !drawerOpen && (
                (homeAlpha.visibility == View.VISIBLE && hit(homeAlpha, ev) && ev.rawX > resources.displayMetrics.widthPixels - dp(48f) &&
                    ev.rawY >= homeAlphaIndexTopOnScreen() - dp(26f)) ||
                    (widgetBox.childCount > 0 && hit(widgetBox, ev)) ||
                    ((btnLeft.visibility == View.VISIBLE && hit(btnLeft, ev)) || (btnRight.visibility == View.VISIBLE && hit(btnRight, ev)))
                )
        }
        // A swipe that started on a favourite must not also count as a tap on it.
        if (!touchOnWidget && gestures.onTouchEvent(ev) && ev.actionMasked == MotionEvent.ACTION_UP) {
            ev.action = MotionEvent.ACTION_CANCEL
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun hit(v: View, ev: MotionEvent): Boolean {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return ev.rawX >= loc[0] && ev.rawX < loc[0] + v.width && ev.rawY >= loc[1] && ev.rawY < loc[1] + v.height
    }

    // ---------- lifecycle ----------

    override fun onStart() {
        super.onStart()
        if (isMinimal && prefs.widgets.isNotEmpty()) widgetHost.startListening() // widgets update only while visible
        ui.onStart()
    }

    override fun onResume() {
        super.onResume()
        // Focus mode is still on (only Exit ends it): Home lands here, so go straight back to it.
        // …but only within the same boot: after a restart Focus is off (it shouldn't ambush you days later).
        if (prefs.focusActive && prefs.focusBoot != bootCount(this)) prefs.focusActive = false
        if (prefs.focusActive) { safeStart(Intent(this, FocusActivity::class.java)); }
        // Opened from the app list but not the home app yet: offer Android's prompt once per launch.
        else if (welcome == null && tour == null && !askedHomeRole && !isDefaultHome()) window.decorView.post { if (!isFinishing && welcome == null && tour == null) requestDefaultHome() } // first run asks after the chooser
        resumed = true
        if (appsDirty) refresh() else if (isMinimal) renderFavourites()
        if (isMinimal) {
            updateInfo()
            updateWeather()
            startClockTick()
            applyCornerButtons()
        }
        ui.onResume()
        refreshSettings() // e.g. came back from a permission screen
        NotificationDots.onChange = { if (isMinimal) renderFavourites() else ui.onDotsChanged() }
    }

    override fun onPause() {
        resumed = false
        ui.onPause()
        stopClockTick()
        try { cameraManager.unregisterTorchCallback(torchCallback) } catch (e: Exception) {}
        NotificationDots.onChange = null
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        try { widgetHost.stopListening() } catch (e: Exception) {}
        ui.onStop()
        closeDrawer() // come back to a clean home screen
    }

    @Deprecated("Legacy back path; kept so Back can never finish the launcher on any device")
    @Suppress("DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() {
        when { welcome != null -> welcome?.back(); tour != null -> tour?.finish(); closeFavPicker() -> {}; clockMoving -> endClockMove(); settingsOpen -> if (settingsScreen?.back() != true) closeSettings(); letterPanel != null -> closeLetterPanel(); drawerOpen -> closeDrawer(); else -> ui.onBack() } // never call super
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tour?.finish() // Home skips the tips
        closeFavPicker()
        endClockMove()
        closeSettings()
        closeLetterPanel()
        closeDrawer() // Home pressed while the list is open
        ui.onHomePressed()
    }

    override fun onDestroy() {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
        launcherApps.unregisterCallback(packageCallback)
        try { android.app.WallpaperManager.getInstance(this).removeOnColorsChangedListener(wallpaperColorsListener) } catch (e: Exception) {}
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------- data ----------

    private fun markDirty() {
        appsDirty = true
        icons.clear()
        if (resumed) refresh()
    }

    private fun refresh() {
        apps = repo.load()
        appsDirty = false
        // An app that changed its launcher activity keeps its place (folder, page, hidden, pinned…) instead of
        // looking like an uninstall plus a brand-new app.
        val present = apps.map { it.key }.toSet()
        val saved = prefs.appKeys
        val renamed = if (saved.isEmpty()) emptyMap() else KeyRename.plan(saved, present)
        if (renamed.isNotEmpty()) { prefs.renameKeys(renamed); ui.onKeysRenamed() }
        if (present != saved) prefs.appKeys = present
        val hidden = prefs.hidden
        adapter.setApps(apps.filter { it.key !in hidden })
        if (isMinimal) renderFavourites() else ui.onAppsChanged()
        applyHomeAlpha()
    }

    override fun byKey(key: String?) = if (key == null) null else apps.firstOrNull { it.key == key }

    // ---------- look ----------

    private fun family() = Typeface.create(FONT_FAMILIES[prefs.font.coerceIn(FONT_FAMILIES.indices)], Typeface.NORMAL)

    private fun applyStyle() {
        val f = prefs.font
        val clockFace = if (f <= 1) Typeface.create("sans-serif-thin", Typeface.NORMAL) else family()
        clockHour.typeface = clockFace
        clockMin.typeface = clockFace
        clockClassic.typeface = clockFace
        val style = prefs.clockStyle
        fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        show(clockHour, style == STYLE_STACKED)
        show(clockMin, style == STYLE_STACKED)
        show(clockClassic, style == STYLE_CLASSIC)
        show(card, style == STYLE_MODERN || style == STYLE_WEATHER)
        show(flipBox, style == STYLE_FLIP)
        show(minimalBox, style == STYLE_MINIMAL)
        show(circleBox, style == STYLE_CIRCLE)
        show(analogFace, style == STYLE_ANALOG)
        show(dotFace, style == STYLE_DOTS)
        show(lcdFace, style == STYLE_LCD)
        // Card, circle and analog styles carry their own date; the others use the accent line + date row below.
        val ownDate = style == STYLE_MODERN || style == STYLE_WEATHER || style == STYLE_CIRCLE || style == STYLE_ANALOG
        show(accent, !ownDate)
        show(date, !ownDate)
        card.setBackgroundResource(if (style == STYLE_WEATHER) R.drawable.card_weather else R.drawable.card_modern)
        val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val custom = f > 1
        cardTime.typeface = if (custom) family() else light
        circleTime.typeface = if (custom) family() else light
        flipHour.typeface = if (custom) family() else medium
        flipMin.typeface = if (custom) family() else medium
        minimalHour.typeface = if (custom) family() else Typeface.create("sans-serif-thin", Typeface.NORMAL)
        minimalMin.typeface = if (custom) family() else medium
        applyClockShape()
        applyClockColor()
        updateClockTick()
        updateWeather()
        updateInfo()
        date.typeface = family()
        info.typeface = family()
        hint.typeface = family()
        search.typeface = family()
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, LIST_SIZES[prefs.textSize.coerceIn(LIST_SIZES.indices)])
        // Placeholder stays small and quiet whatever the list text size; typed text keeps the bigger size.
        search.hint = android.text.SpannableString(getString(R.string.search_hint)).apply {
            setSpan(android.text.style.AbsoluteSizeSpan(14, true), 0, length, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        }
        adapter.notifyDataSetChanged()
        renderFavourites()
    }

    /** Time digits on the text styles: chosen thickness (font weight) and width (horizontal stretch). */
    private fun applyClockShape() {
        val w = prefs.clockWeight
        val sx = prefs.clockStretch.coerceIn(CLOCK_STRETCH_MIN, CLOCK_STRETCH_MAX) / 100f
        listOf(clockHour, clockMin, clockClassic, cardTime, circleTime, flipHour, flipMin, minimalHour, minimalMin).forEach { tv ->
            if (w > 0) tv.typeface = Typeface.create(tv.typeface ?: Typeface.DEFAULT, w.coerceIn(100, 900), false)
            tv.textScaleX = sx
        }
        lcdFace.thickness = if (w > 0) w / 400f else 1f // 400 = the LCD's usual look
        lcdFace.stretch = sx
    }

    private fun renderFavourites() {
        favBox.removeAllViews()
        // Home holds at most MAX_FAVOURITES; older saves with more are trimmed once (first ones kept).
        if (prefs.favourites.size > MAX_FAVOURITES) prefs.favourites = prefs.favourites.take(MAX_FAVOURITES)
        val favs = prefs.favourites.mapNotNull { shownByKey(it) } // hidden apps leave the home screen too
        val dots = if (prefs.notificationDots) NotificationDots.packages else emptySet()
        val size = prefs.homeAppSp.coerceIn(HOME_SP_MIN, HOME_SP_MAX).toFloat()
        val tf = family()
        favs.forEachIndexed { index, app ->
            val tv = TextView(this).apply {
                text = if (app.component.packageName in dots) withDot(app.label) else app.label
                typeface = tf
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                setTextColor(homeText())
                setPadding(0, dp(10f).toInt(), 0, dp(10f).toInt())
                isSingleLine = true
                tag = app
                gravity = android.view.Gravity.CENTER_VERTICAL
                setOnClickListener { launch(app) }
                setOnLongClickListener { startFavDrag(this, app, index, favs.size); true } // drag to reorder, or release for the menu
            }
            favBox.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        hint.visibility = if (favs.isEmpty()) View.VISIBLE else View.GONE
        hint.setOnClickListener { pickFavourites() }
        fitHome()
    }

    // ---------- auto-fit: shrink clock / app text / spacing only as much as needed ----------

    /** Fit levels: clock size (sp), favourite text scale, favourite padding (dp), clock→apps gap (dp). */
    private class Fit(val clockSp: Float, val favScale: Float, val padDp: Float, val gapDp: Float)

    private val fits = listOf(
        Fit(112f, 1.00f, 17f, 40f),
        Fit(96f, 0.94f, 15f, 32f),
        Fit(84f, 0.88f, 13f, 26f),
        Fit(72f, 0.82f, 11f, 22f),
        Fit(60f, 0.76f, 9f, 18f),
        Fit(52f, 0.70f, 7f, 14f),
        Fit(48f, 0.66f, 5f, 12f),
    )

    /** Measures the home column at each level (no drawing in between) and keeps the first that fits. */
    private fun fitHome() {
        val h = home.height
        val w = home.width
        if (h == 0 || w == 0) { home.post { if (home.height > 0) fitHome() }; return }
        val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        for (f in fits) {
            applyFit(f)
            home.measure(wSpec, hSpec)
            if (home.measuredHeight <= h) break
        }
        home.requestLayout()
    }

    private fun applyFit(f: Fit) {
        // User's clock size on top of the auto-fit level (auto-fit still shrinks it if apps would overflow).
        val clockSp = f.clockSp * prefs.clockScale.coerceIn(CLOCK_SCALE_MIN, CLOCK_SCALE_MAX) / 100f
        clockHour.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSp)
        clockMin.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSp)
        (clockMin.layoutParams as LinearLayout.LayoutParams).topMargin = -dp(18f * clockSp / 112f).toInt()
        clockClassic.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSp * 0.75f)
        // New styles scale with the same factor.
        val k = clockSp / 112f
        analogFace.scale = k
        dotFace.scale = k
        lcdFace.scale = k
        cardTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 58f * maxOf(k, 0.7f))
        flipHour.setTextSize(TypedValue.COMPLEX_UNIT_SP, 84f * k)
        flipMin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 84f * k)
        minimalHour.setTextSize(TypedValue.COMPLEX_UNIT_SP, 150f * k)
        minimalMin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 104f * k)
        (minimalMin.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
            marginStart = dp(118f * k).toInt()
            topMargin = dp(78f * k).toInt()
        }
        circleBox.layoutParams.apply { val side = dp(230f * maxOf(k, 0.62f)).toInt(); width = side; height = side }
        circleTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 50f * maxOf(k, 0.62f))
        gap.layoutParams.height = dp(f.gapDp).toInt()
        val favSp = prefs.homeAppSp.coerceIn(HOME_SP_MIN, HOME_SP_MAX) * f.favScale
        val pad = dp(f.padDp * SPACING[prefs.homeSpacing.coerceIn(SPACING.indices)]).toInt()
        for (i in 0 until favBox.childCount) {
            (favBox.getChildAt(i) as TextView).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, favSp)
                setPadding(0, pad, 0, pad)
                setIcon(this, tag as? AppEntry, favSp)
            }
        }
    }

    private fun withDot(label: String): CharSequence {
        val s = SpannableString("$label  ●")
        val at = label.length + 2
        s.setSpan(RelativeSizeSpan(0.35f), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        s.setSpan(ForegroundColorSpan(DOT_COLOR), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    /** App icon (white or original colour) to the left of the label, sized to the text. Null removes it (icons off / non-app rows). */
    private fun setIcon(tv: TextView, app: AppEntry?, textSp: Float) {
        val mode = prefs.iconMode
        if (app == null || mode == 0) { tv.setCompoundDrawablesRelative(null, null, null, null); return }
        // Full-colour icons read better slightly larger than the white glyphs.
        val scale = (if (mode == 2) 1.3f else 1.05f) * prefs.iconSize.coerceIn(70, 160) / 100f
        val size = (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSp, resources.displayMetrics) * scale).toInt()
        val src = if (mode == 2) icons.getOriginal(app) else icons.get(app)
        val d = src.constantState?.newDrawable(resources)?.mutate() ?: src
        d.setBounds(0, 0, size, size)
        tv.compoundDrawablePadding = (size * 0.5f).toInt()
        tv.setCompoundDrawablesRelative(d, null, null, null)
    }

    /** Battery now; screen time computed off the main thread (one query, only when home appears). */
    private val cardStyle get() = prefs.clockStyle == STYLE_MODERN || prefs.clockStyle == STYLE_WEATHER

    /**
     * Battery + screen time. Card styles show them inside the card (icon row); other styles use the text line.
     * Battery is read once here; screen time is one query on a background thread. Nothing is polled.
     */
    private fun updateInfo() {
        val bm = getSystemService(android.os.BatteryManager::class.java)
        val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        ring.progress = pct / 100f
        circleBattery.text = if (charging) "⚡ $pct%" else "$pct%"
        cardBatteryIcon.set(pct / 100f, charging)
        cardBattery.text = if (charging) "$pct% · charging" else "$pct%"

        val wantTime = prefs.showScreenTime
        val hasAccess = wantTime && HomeInfo.hasUsageAccess(this)
        if (cardStyle) {
            showInfo(emptyList())
            showCardStats(prefs.showBattery, wantTime)
            if (wantTime) cardScreen.text = if (hasAccess) "…" else "needs access"
        } else {
            showCardStats(false, false)
            val parts = mutableListOf<String>()
            if (prefs.showBattery && prefs.clockStyle != STYLE_CIRCLE) parts += HomeInfo.battery(this) // circle shows it already
            showInfo(if (wantTime && !hasAccess) parts + "screen time: needs access" else parts)
        }
        if (!hasAccess) return
        val seq = ++infoSeq
        Thread {
            val time = HomeInfo.formatDuration(HomeInfo.screenTimeToday(applicationContext))
            main.post {
                if (seq != infoSeq) return@post
                if (cardStyle) {
                    cardScreen.text = time
                } else {
                    val parts = mutableListOf<String>()
                    if (prefs.showBattery && prefs.clockStyle != STYLE_CIRCLE) parts += HomeInfo.battery(this)
                    showInfo(parts + "$time screen time")
                }
            }
        }.start()
    }

    private fun showCardStats(battery: Boolean, time: Boolean) {
        fun vis(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        vis(cardBatteryGroup, battery)
        vis(cardScreenGroup, time)
        vis(cardStatsSep, battery && time)
        vis(cardStats, battery || time)
        vis(cardDivider, battery || time)
    }

    /** Battery / screen time as chips (icon + text) instead of a faint text line. */
    private var lastInfoParts: List<String> = emptyList()

    /** Re-colour the chips (wallpaper/dim changed) without re-reading battery or screen time. */
    private fun restyleInfo() { if (lastInfoParts.isNotEmpty()) showInfo(lastInfoParts) }

    private fun showInfo(parts: List<String>) {
        lastInfoParts = parts
        info.visibility = View.GONE
        infoChips.removeAllViews()
        val onWall = prefs.minimalWallpaper
        parts.forEach { part ->
            val (kind, text) = when {
                part.endsWith("screen time") -> StatusIconView.Kind.TIMER to part.removeSuffix(" screen time")
                part.startsWith("screen time") -> StatusIconView.Kind.TIMER to "needs access"
                else -> StatusIconView.Kind.BATTERY to part.substringBefore(" ")
            }
            val pct = part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            val icon = if (kind == StatusIconView.Kind.BATTERY) StatusIconView(this, kind, pct, part.contains("charging"))
            else StatusIconView(this, kind)
            infoChips.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(10f).toInt(), dp(6f).toInt(), dp(12f).toInt(), dp(6f).toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(16f)
                    setColor(homeSurface())
                }
                addView(icon, LinearLayout.LayoutParams(dp(16f).toInt(), dp(16f).toInt()))
                addView(TextView(this@MainActivity).apply {
                    this.text = text; textSize = 13f; typeface = family()
                    setTextColor(getColor(R.color.text)); setPadding(dp(6f).toInt(), 0, 0, 0)
                })
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8f).toInt() })
        }
        infoChips.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
        applyClockColor()
        fitHome()
    }

    // ---------- corner buttons: configurable actions ----------

    /** id is what's stored in prefs; "app:<key>" (not listed here) opens a chosen app. */
    private enum class CornerAction(val id: String, val label: String, val icon: Int) {
        NONE("none", "None (hide button)", 0),
        PHONE("phone", "Phone", R.drawable.ic_call),
        QUICK("quick", "Quick settings (action centre)", R.drawable.ic_action_center),
        NOTIFICATIONS("notifications", "Notifications", R.drawable.ic_bell),
        FLASH("flash", "Flashlight", R.drawable.ic_flashlight),
        DND("dnd", "Do Not Disturb", R.drawable.ic_dnd),
        FINDER("finder", "Finder (search the phone)", R.drawable.ic_search),
        SEARCH("search", "AumVex search (apps, contacts, web)", R.drawable.ic_search),
        CAMERA("camera", "Camera", R.drawable.ic_camera),
        LOCK("lock", "Lock screen", R.drawable.ic_lock),
        ASSISTANT("assistant", "Google Assistant / Gemini", R.drawable.ic_mic),
        FOCUS("focus", "Focus mode", R.drawable.ic_focus),
        APP("app", "An app…", 0);

        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
    }

    private fun leftAction() = prefs.cornerLeft ?: CornerAction.PHONE.id
    private fun rightAction() = prefs.cornerRight ?: CornerAction.CAMERA.id

    private fun applyCornerButtons() {
        if (!isMinimal) { btnLeft.visibility = View.GONE; btnRight.visibility = View.GONE; return }
        val left = leftAction()
        val right = rightAction()
        setupCorner(btnLeft, left)
        setupCorner(btnRight, right)
        styleCornerButtons()
        val any = left != CornerAction.NONE.id || right != CornerAction.NONE.id
        // Keep the home column clear of the buttons.
        val bottom = if (any) dp(22f + 52f + 18f).toInt() else dp(32f).toInt()
        if (home.paddingBottom != bottom) { home.setPadding(home.paddingLeft, home.paddingTop, home.paddingRight, bottom); fitHome() }
        // Torch state is only tracked while a corner shows the flashlight and home is visible.
        val wantsTorch = left == CornerAction.FLASH.id || right == CornerAction.FLASH.id
        try { cameraManager.unregisterTorchCallback(torchCallback) } catch (e: Exception) {}
        if (wantsTorch && resumed) {
            if (torchId == null) torchId = findTorch()
            try { cameraManager.registerTorchCallback(torchCallback, main) } catch (e: Exception) {}
        }
        refreshCornerState()
        if (clockMoving) { btnLeft.visibility = View.GONE; btnRight.visibility = View.GONE } // edit mode keeps them hidden
    }

    private fun setupCorner(btn: android.widget.ImageButton, id: String) {
        val action = if (id.startsWith("app:")) CornerAction.APP else CornerAction.of(id) ?: CornerAction.NONE
        btn.visibility = if (action == CornerAction.NONE || drawerOpen) View.GONE else View.VISIBLE
        btn.setPadding(dp(15f).toInt(), dp(15f).toInt(), dp(15f).toInt(), dp(15f).toInt())
        if (action == CornerAction.APP) {
            val app = shownByKey(id.removePrefix("app:"))
            if (app == null) { btn.visibility = View.GONE; return }
            btn.setImageDrawable(if (prefs.iconMode == 1) icons.get(app) else icons.getOriginal(app))
            btn.imageTintList = null
            btn.setPadding(dp(11f).toInt(), dp(11f).toInt(), dp(11f).toInt(), dp(11f).toInt())
            btn.contentDescription = app.label
        } else if (action != CornerAction.NONE) {
            btn.setImageResource(action.icon)
            btn.contentDescription = action.label
        }
    }

    /** Light "active" look for toggles that are on (torch, DND). Read when home appears / regains focus. */
    private fun refreshCornerState() {
        for ((btn, id) in listOf(btnLeft to leftAction(), btnRight to rightAction())) {
            if (id.startsWith("app:")) continue
            val active = when (id) {
                CornerAction.FLASH.id -> torchOn
                CornerAction.DND.id -> dndOn()
                else -> false
            }
            btn.isActivated = active
            btn.imageTintList = android.content.res.ColorStateList.valueOf(if (active) Color.BLACK else getColor(R.color.text))
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshCornerState() // e.g. DND toggled from the quick panel
    }

    private fun runCorner(id: String) {
        if (id.startsWith("app:")) { byKey(id.removePrefix("app:"))?.let { launch(it) }; return }
        when (CornerAction.of(id)) {
            CornerAction.PHONE -> safeStart(Intent(Intent.ACTION_DIAL))
            CornerAction.QUICK -> expandQuickSettings()
            CornerAction.NOTIFICATIONS -> expandNotifications()
            CornerAction.FLASH -> toggleTorch()
            CornerAction.DND -> toggleDnd()
            CornerAction.FINDER -> openFinder()
            CornerAction.SEARCH -> openSearch()
            CornerAction.CAMERA -> safeStart(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            CornerAction.LOCK -> lockScreen()
            CornerAction.ASSISTANT -> safeStart(Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            CornerAction.FOCUS -> openFocus()
            else -> {}
        }
    }

    private fun pickCorner(left: Boolean) {
        val all = CornerAction.entries
        val current = if (left) leftAction() else rightAction()
        val labels = all.map { a ->
            val on = if (a == CornerAction.APP) current.startsWith("app:") else a.id == current
            a.label + if (on) "  ✓" else "" // the action sheet shows a trailing ✓ as a tick
        }.toTypedArray()
        menu(if (left) "Bottom-left button" else "Bottom-right button", labels) { which ->
            val a = all[which]
            if (a == CornerAction.APP) {
                pickApp("Button opens") { key ->
                    val v = if (key == null) CornerAction.NONE.id else "app:$key"
                    if (left) prefs.cornerLeft = v else prefs.cornerRight = v
                    applyCornerButtons()
                    refreshSettings()
                }
            } else {
                if (left) prefs.cornerLeft = a.id else prefs.cornerRight = a.id
                applyCornerButtons()
                refreshSettings()
                if (a == CornerAction.DND && !dndAccess()) askDndAccess()
                if (a == CornerAction.LOCK && !LockService.isEnabled) lockScreen()
            }
        }
    }

    private fun cornerLabel(id: String): String =
        if (id.startsWith("app:")) shownByKey(id.removePrefix("app:"))?.label ?: "None" else CornerAction.of(id)?.label?.substringBefore(" (") ?: "None"

    // --- flashlight (no CAMERA permission needed) ---

    private val cameraManager by lazy { getSystemService(android.hardware.camera2.CameraManager::class.java) }

    private val torchCallback = object : android.hardware.camera2.CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchId) { torchOn = enabled; refreshCornerState() }
        }
    }

    private fun findTorch(): String? = try {
        cameraManager.cameraIdList.firstOrNull { id ->
            val c = cameraManager.getCameraCharacteristics(id)
            c.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                c.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
                android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
        }
    } catch (e: Exception) {
        null
    }

    private fun toggleTorch() {
        val id = torchId ?: findTorch().also { torchId = it } ?: run { toast("No flashlight on this device"); return }
        try {
            cameraManager.setTorchMode(id, !torchOn)
            torchOn = !torchOn
            refreshCornerState()
        } catch (e: Exception) {
            toast("Flashlight is busy (camera in use)")
        }
    }

    // --- Do Not Disturb ---

    private val notificationManager get() = getSystemService(android.app.NotificationManager::class.java)
    private fun dndAccess() = notificationManager.isNotificationPolicyAccessGranted
    private fun dndOn() = notificationManager.currentInterruptionFilter > android.app.NotificationManager.INTERRUPTION_FILTER_ALL

    private fun askDndAccess() {
        toast("Allow Do Not Disturb access for AumVex")
        safeStart(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    }

    private fun toggleDnd() {
        if (!dndAccess()) { askDndAccess(); return }
        val on = !dndOn()
        notificationManager.setInterruptionFilter(
            if (on) android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY else android.app.NotificationManager.INTERRUPTION_FILTER_ALL,
        )
        toast(if (on) "Do Not Disturb on" else "Do Not Disturb off")
        refreshCornerState()
    }

    // --- Finder: Samsung's on-device search; falls back to AumVex search elsewhere ---

    private fun openFinder() {
        val samsung = Intent().setClassName("com.sec.android.app.launcher", "com.sec.android.app.launcher.search.SearchActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(samsung)
        } catch (e: Exception) {
            runCorner(CornerAction.SEARCH.id)
        }
    }

    /** Opens the full Quick Settings panel (Samsung: the quick panel). Same hidden API as notifications. */
    @SuppressLint("WrongConstant", "PrivateApi")
    private fun expandQuickSettings() {
        try {
            val service = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandSettingsPanel").invoke(service)
        } catch (t: Throwable) {
            expandNotifications()
        }
    }

    // ---------- clock style + weather ----------

    private val usesWeather get() = prefs.clockStyle == STYLE_MODERN || prefs.clockStyle == STYLE_WEATHER

    /** Shows cached weather; refreshes in the background only if a weather style is on and the cache is >1h old. */
    private fun updateWeather() {
        if (!usesWeather) return
        val city = prefs.weatherCity
        if (city == null) {
            cardIcon.kind = WeatherIconView.Kind.NONE
            cardTemp.text = "--°"
            cardCity.text = "Set city"
            return
        }
        cardCity.text = city
        val parts = prefs.weatherCache?.split('|')
        val fetchedAt = parts?.getOrNull(3)?.toLongOrNull() ?: 0L
        if (parts != null && parts.size == 4) {
            cardTemp.text = "${parts[0]}°"
            cardIcon.kind = Weather.kind(parts[1].toInt(), parts[2] == "1")
        }
        val lat = prefs.weatherLat?.toDoubleOrNull() ?: return
        val lon = prefs.weatherLon?.toDoubleOrNull() ?: return
        if (weatherFetching || System.currentTimeMillis() - fetchedAt < WEATHER_TTL_MS) return
        weatherFetching = true
        Thread {
            val now = try { Weather.current(lat, lon) } catch (e: Exception) { null }
            main.post {
                weatherFetching = false
                if (now != null) {
                    prefs.weatherCache = "${now.tempC}|${now.code}|${if (now.isDay) 1 else 0}|${System.currentTimeMillis()}"
                    if (usesWeather) updateWeather()
                }
            }
        }.start()
    }

    private fun askCity() {
        val input = EditText(this).apply {
            hint = "City, e.g. Pune"
            setText(prefs.weatherCity.orEmpty())
            isSingleLine = true
            setPadding(dp(24f).toInt(), dp(16f).toInt(), dp(24f).toInt(), dp(16f).toInt())
        }
        AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Weather city")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isEmpty()) return@setPositiveButton
                Thread {
                    val place = try { Weather.geocode(q) } catch (e: Exception) { null }
                    main.post {
                        if (place == null) { toast("Couldn't find \"$q\" (check spelling or internet)"); return@post }
                        prefs.weatherCity = place.name
                        prefs.weatherLat = place.lat.toString()
                        prefs.weatherLon = place.lon.toString()
                        prefs.weatherCache = null
                        updateWeather()
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- word clock ----------

    /** Minute tick only while home is visible and a drawn style (Analog, Dots, LCD) is on; the rest use TextClock. */
    private var tickRegistered = false
    private val tickReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) = updateClockTick()
    }

    private fun startClockTick() {
        val needs = prefs.clockStyle in TICK_STYLES
        if (!needs || !resumed || tickRegistered) { if (!needs) stopClockTick(); updateClockTick(); return }
        registerReceiver(tickReceiver, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        tickRegistered = true
        updateClockTick()
    }

    private fun stopClockTick() {
        if (!tickRegistered) return
        unregisterReceiver(tickReceiver)
        tickRegistered = false
    }

    private fun updateClockTick() {
        editOutline?.invalidate() // the clock's width can change with the minute
        when (prefs.clockStyle) {
            STYLE_ANALOG -> { analogFace.invalidate(); return }
            STYLE_DOTS -> { dotFace.invalidate(); return }
            STYLE_LCD -> { lcdFace.update(); return }
        }
    }

    private val defaultSelector by lazy { list.selector }

    /** Grid rows mustn't get the whole-row press highlight; cells show their own ripple. */
    private fun applyListLayout() {
        list.selector = if (prefs.drawerGrid > 0) android.graphics.drawable.ColorDrawable(Color.TRANSPARENT) else defaultSelector
        adapter.reload()
    }

    // ---------- drawer ----------

    private fun openDrawer(searchMode: Boolean = prefs.autoKeyboard) {
        if (drawerOpen) return
        drawerOpen = true
        homeAlpha.visibility = View.GONE
        closeLetterPanel()
        adapter.counts = prefs.allCounts()
        search.setText("")
        list.setSelection(0)
        // Wallpaper shows through the app list too, blurred so icons and names stay clear; plain black otherwise.
        val showWall = !isMinimal || prefs.minimalWallpaper
        val blur = showWall && blurSupported()
        if (blur) window.setBackgroundBlurRadius(dp(36f).toInt())
        drawerCover = when {
            !showWall -> Color.BLACK
            !blur -> Color.argb(205, 0, 0, 0) // no blur on this phone: dim harder instead
            isMinimal && homeOnLight() -> Color.argb(200, 0, 0, 0) // light wallpaper: white names need a dark base
            isMinimal -> Color.argb(90, 0, 0, 0) // on top of home's own dim
            else -> Color.argb(140, 0, 0, 0)
        }
        drawer.setBackgroundColor(Color.TRANSPARENT) // the root paints it, edge to edge
        drawer.visibility = View.VISIBLE
        applyRootCover()
        list.post { applyListTopSpace(); list.setSelection(0) } // list only has a height once visible
        // Browse mode (floating button, no bar) unless the list should open straight into search.
        setSearchBar(searchMode)
        home.visibility = View.INVISIBLE
        uiContainer.visibility = View.INVISIBLE // iOS pages mustn't show through
        btnLeft.visibility = View.GONE
        btnRight.visibility = View.GONE
        if (searchMode) startSearch()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        window.insetsController?.hide(WindowInsets.Type.ime())
        search.clearFocus()
        search.setText("")
        drawer.visibility = View.GONE
        applyRootCover()
        searchFab.animate().cancel(); searchFab.visibility = View.GONE
        search.visibility = View.GONE
        uiContainer.visibility = View.VISIBLE
        applyMinimalBlur()
        ui.onDrawerClosed() // iOS re-applies its own dim/blur
        home.visibility = if (isMinimal) View.VISIBLE else View.GONE // never reveal Minimal under another UI
        applyCornerButtons()
        applyHomeAlpha()
    }

    // ---------- opening things ----------

    private fun open(row: Row) {
        when (row) {
            is Row.App -> launch(row.app)
            is Row.Calc -> {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("result", row.value))
                toast("Copied ${row.value}")
            }
            is Row.Setting -> safeStart(Intent(row.action))
            is Row.Contact -> safeStart(Intent(Intent.ACTION_VIEW, row.uri))
            is Row.Web -> webSearch(row.query)
            is Row.SettingsSearch -> {
                // Opens Settings search with the text already typed in.
                try { startActivity(SettingShortcuts.settingsSearchIntent(row.query)) } catch (e: Exception) { safeStart(Intent(Settings.ACTION_SETTINGS)) }
            }
            is Row.LauncherSettings -> { closeDrawer(); settingsMenu() }
            is Row.Recent -> {} // its cells handle their own taps
            is Row.Header, is Row.GridRow -> {} // headings aren't tappable; grid cells handle their own taps
        }
    }

    override fun launch(app: AppEntry) {
        if (app.key in prefs.mindful) mindfulLaunch(app) else start(app)
    }

    private fun start(app: AppEntry) {
        window.insetsController?.hide(WindowInsets.Type.ime())
        try {
            launcherApps.startMainActivity(app.component, app.user, null, null)
            prefs.bump(app.key)
            prefs.recentApps = Recents.push(prefs.recentApps, app.key)
        } catch (e: Exception) {
            toast("Can't open ${app.label}")
            markDirty()
        }
    }

    /** A 5-second pause before a distracting app opens. Timer exists only while the dialog is shown. */
    private fun mindfulLaunch(app: AppEntry) {
        var left = 5
        val dialog = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Take a breath")
            .setMessage("Opening ${app.label} in $left…")
            .setNegativeButton("Don't open", null)
            .create()
        val tick = object : Runnable {
            override fun run() {
                left--
                if (left <= 0) { dialog.dismiss(); start(app) }
                else { dialog.setMessage("Opening ${app.label} in $left…"); main.postDelayed(this, 1000) }
            }
        }
        dialog.setOnDismissListener { main.removeCallbacks(tick) }
        dialog.show()
        main.postDelayed(tick, 1000)
    }

    /** An app for a shortcut (swipe / corner button / favourite) — never a hidden one. */
    private fun shownByKey(key: String?) = byKey(key)?.takeIf { it.key !in prefs.hidden }

    /** Swipe left/right on home: null = the default (left dials, right opens the camera), [SWIPE_NONE] = nothing. */
    private fun swipeApp(key: String?, side: String) {
        if (key == null) { runCorner(if (side == "left") CornerAction.PHONE.id else CornerAction.CAMERA.id); return }
        if (key == SWIPE_NONE) return // the user chose "Nothing"
        val app = shownByKey(key)
        if (app == null) toast("Long-press home → Settings → Swipe $side opens") else launch(app)
    }

    private fun swipeLabel(key: String?, left: Boolean) = when (key) {
        null -> if (left) "Phone" else "Camera"
        else -> shownByKey(key)?.label ?: "Nothing"
    }

    private fun webSearch(q: String) {
        try {
            startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q))
        } catch (e: Exception) {
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
        }
    }

    // ---------- double-tap to lock ----------

    override fun lockScreen() {
        if (LockService.lock()) return
        AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Double-tap to lock")
            .setMessage(
                "Android only lets launchers turn the screen off through an accessibility service.\n\n" +
                    "Turn on \"AumVex: double-tap to lock\" in Accessibility → Installed apps. It only locks the " +
                    "screen and reads nothing on it.",
            )
            .setPositiveButton("Open settings") { _, _ -> safeStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNegativeButton("Not now", null)
            .show()
    }

    // ---------- grayscale ----------

    private fun isGrayscale() =
        Settings.Secure.getInt(contentResolver, DALTONIZER_ENABLED, 0) == 1 &&
            Settings.Secure.getInt(contentResolver, DALTONIZER, -1) == 0

    private fun toggleGrayscale() {
        val on = !isGrayscale()
        try {
            Settings.Secure.putInt(contentResolver, DALTONIZER, 0)
            Settings.Secure.putInt(contentResolver, DALTONIZER_ENABLED, if (on) 1 else 0)
            toast(if (on) "Grayscale on" else "Grayscale off")
        } catch (e: SecurityException) {
            AlertDialog.Builder(this, DIALOG_THEME)
                .setTitle("One-time setup")
                .setMessage(
                    "Grayscale needs a permission that can only be granted from a computer, once:\n\n" +
                        "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS",
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    // ---------- notification dots ----------

    private val dotsComponent get() = ComponentName(this, NotificationDots::class.java)

    private fun setDots(on: Boolean) {
        prefs.notificationDots = on
        packageManager.setComponentEnabledSetting(
            dotsComponent,
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        if (!on) NotificationDots.publish(emptySet())
        if (on && !getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(dotsComponent)) {
            explainAccess(
                "Allow notification access?",
                "Notification dots only need to know which apps have notifications. AumVex never reads what they say, and nothing leaves your phone.",
                onAllow = {
                    try {
                        startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, dotsComponent.flattenToString()),
                        )
                    } catch (e: Exception) {
                        safeStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                },
                onDecline = { setDots(false); refreshSettings() },
            )
        }
        renderFavourites()
    }

    // ---------- widgets ----------

    private fun addWidget() {
        pickWidget { id, _ -> prefs.widgets = prefs.widgets + id; widgetHost.startListening(); renderWidgets() }
    }

    /** iOS widget IDs on this phone just before a restore (see afterRestore). */
    private var restoreOldIosWidgets: List<Int> = emptyList()

    /** Who receives the next bound widget (Minimal slot or an iOS page). */
    private var widgetCallback: ((Int, AppWidgetProviderInfo) -> Unit)? = null

    /** Shared widget flow: pick provider → bind (permission prompt if needed) → configure → onBound. */
    override fun reconfigureWidget(widgetId: Int): Boolean {
        val info = widgetManager.getAppWidgetInfo(widgetId) ?: return false
        if (info.configure == null || info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE == 0) return false
        return try { widgetHost.startAppWidgetConfigureActivityForResult(this, widgetId, 0, REQ_RECONFIG, null); true } catch (e: Exception) { false }
    }

    override fun pickWidget(onBound: (Int, AppWidgetProviderInfo) -> Unit) {
        widgetCallback = onBound
        if (widgetManager.getInstalledProvidersForProfile(Process.myUserHandle()).isEmpty()) { toast("No widgets installed"); return }
        WidgetPicker(this) { info ->
            val id = widgetHost.allocateAppWidgetId()
            if (widgetManager.bindAppWidgetIdIfAllowed(id, info.provider)) {
                configureOrAdd(id, info)
            } else {
                pendingWidgetId = id
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider),
                    REQ_BIND,
                )
            }
        }.show()
    }

    override fun widgetName(info: AppWidgetProviderInfo): String {
        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(info.provider.packageName, 0)).toString()
        } catch (e: Exception) {
            info.provider.packageName
        }
        val label = info.loadLabel(packageManager)
        return if (label.isNullOrBlank() || label == appName) appName else "$appName — $label"
    }

    private fun configureOrAdd(id: Int, info: AppWidgetProviderInfo?) {
        if (info == null) { widgetHost.deleteAppWidgetId(id); return }
        val optional = info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure != null && !optional) {
            pendingWidgetId = id
            try {
                widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null)
            } catch (e: Exception) {
                commitWidget(id)
            }
        } else {
            commitWidget(id)
        }
    }

    private fun commitWidget(id: Int) {
        val cb = widgetCallback
        widgetCallback = null
        val info = widgetManager.getAppWidgetInfo(id)
        if (cb != null && info != null) cb(id, info) else widgetHost.deleteAppWidgetId(id)
    }

    /** Minimal widgets are full width; the user picks a height. Widgets that can't grow/shrink vertically say so. */
    private fun resizeWidgetMenu() {
        val ids = prefs.widgets
        if (ids.isEmpty()) { toast("No widgets on home"); return }
        fun pick(id: Int) {
            val info = widgetManager.getAppWidgetInfo(id) ?: return
            if (info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL == 0) { toast("This widget has a fixed size"); return }
            // Only heights the widget supports (Android gives its min / max resize height).
            val density = resources.displayMetrics.density
            val minDp = (if (info.minResizeHeight > 0) info.minResizeHeight else info.minHeight) / density
            val maxDp = if (info.maxResizeHeight > 0) info.maxResizeHeight / density else Float.MAX_VALUE
            val sizes = listOf("Small" to 110, "Medium" to 180, "Large" to 280, "Extra large" to 400)
                .filter { (_, h) -> h >= minDp * 0.9f && h <= maxDp * 1.1f }
            if (sizes.isEmpty()) { toast("This widget has a fixed size"); return }
            menu(widgetName(info), (sizes.map { it.first } + "Default").toTypedArray()) { w ->
                val m = prefs.widgetSizes.toMutableMap()
                if (w < sizes.size) m[id] = sizes[w].second.toString() else m.remove(id)
                prefs.widgetSizes = m
                renderWidgets()
            }
        }
        if (ids.size == 1) pick(ids[0])
        else pickFrom("Resize widget", ids.map { id -> widgetManager.getAppWidgetInfo(id)?.let { widgetName(it) } ?: "Unknown widget" }.toTypedArray()) { pick(ids[it]) }
    }

    private fun removeWidgetMenu() {
        val ids = prefs.widgets
        if (ids.isEmpty()) { toast("No widgets on home"); return }
        val names = ids.map { id -> widgetManager.getAppWidgetInfo(id)?.let { widgetName(it) } ?: "Unknown widget" }
        pickFrom("Remove widget", names.toTypedArray()) { which ->
            widgetHost.deleteAppWidgetId(ids[which])
            prefs.widgets = ids - ids[which]
            prefs.widgetSizes = prefs.widgetSizes - ids[which]
            renderWidgets()
            if (prefs.widgets.isEmpty()) widgetHost.stopListening()
        }
    }

    private fun renderWidgets() {
        widgetBox.removeAllViews()
        val valid = prefs.widgets.filter { widgetManager.getAppWidgetInfo(it) != null }
        if (valid.size != prefs.widgets.size) {
            prefs.widgetSizes = prefs.widgetSizes - (prefs.widgets - valid.toSet()).toSet() // no leftover sizes
            prefs.widgets = valid
        }
        val density = resources.displayMetrics.density
        val widthDp = resources.displayMetrics.widthPixels / density - 56f
        // Any number of widgets: they stack, and when the stack is taller than ~half the screen it scrolls in place.
        val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var total = 0
        for (id in valid) {
            val info = widgetManager.getAppWidgetInfo(id) ?: continue
            val chosen = prefs.widgetSizes[id]?.toIntOrNull()
            val heightPx = if (chosen != null) dp(chosen.toFloat()).toInt() else max(info.minHeight, dp(64f).toInt())
            val view = widgetHost.createView(applicationContext, id, info)
            view.updateAppWidgetSize(Bundle(), listOf(SizeF(widthDp, heightPx / density)))
            stack.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx).apply { topMargin = dp(12f).toInt() })
            total += heightPx + dp(12f).toInt()
        }
        // Scroll only when several widgets don't fit; one widget is never clipped inside a scroller.
        val tallest = (0 until stack.childCount).maxOfOrNull { stack.getChildAt(it).layoutParams.height + dp(12f).toInt() } ?: 0
        val cap = maxOf((resources.displayMetrics.heightPixels * 0.45f).toInt(), tallest)
        if (total <= cap) {
            while (stack.childCount > 0) { val v = stack.getChildAt(0); stack.removeViewAt(0); widgetBox.addView(v) }
        } else {
            widgetBox.addView(android.widget.ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(16f).toInt())
                addView(stack)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cap))
        }
        widgetBox.visibility = if (valid.isEmpty()) View.GONE else View.VISIBLE
        fitHome()
        if (clockMoving) home.post { applyClockOffset() } // edit mode skips the automatic re-placement
    }

    // ---------- backup ----------

    private fun exportSettings() {
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "aumvex-backup.json"),
            REQ_EXPORT,
        )
    }

    private fun importSettings() {
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
            REQ_IMPORT,
        )
    }

    @Deprecated("Framework Activity result API; fine for a launcher with no AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val ok = resultCode == RESULT_OK
        when (requestCode) {
            // Declined, or Android stopped showing the prompt after repeated "No": open the system screen only when asked from Settings.
            REQ_HOME_ROLE -> if (!ok && !isDefaultHome() && settingsOpen) safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
            REQ_BIND -> {
                val id = pendingWidgetId
                if (ok) configureOrAdd(id, widgetManager.getAppWidgetInfo(id)) else widgetHost.deleteAppWidgetId(id)
            }
            REQ_CONFIG -> {
                val id = pendingWidgetId
                if (ok) commitWidget(id) else widgetHost.deleteAppWidgetId(id)
            }
            REQ_EXPORT -> if (ok) data?.data?.let { uri ->
                try {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(prefs.export().toByteArray()) }
                    toast("Settings backed up")
                } catch (e: Exception) {
                    toast("Backup failed")
                }
            }
            REQ_WALLPAPER -> if (ok) data?.data?.let { applyPickedWallpaper(it) }
            REQ_IMPORT -> if (ok) data?.data?.let { uri ->
                try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readNBytes(MAX_BACKUP_BYTES + 1) } ?: ByteArray(0)
                    if (bytes.size > MAX_BACKUP_BYTES) { toast("That file is too large to be a backup"); return }
                    val text = bytes.decodeToString()
                    // Remember this phone's iOS widget IDs: still-valid ones survive the restore, the rest are freed.
                    restoreOldIosWidgets = com.prakhar.calmlauncher.ios.IosLayout.fromJson(prefs.iosLayout)?.widgetIds().orEmpty()
                    prefs.import(text)
                    afterRestore()
                    toast("Settings restored")
                } catch (e: Exception) {
                    toast("That file isn't an AumVex backup")
                }
            }
        }
    }

    /** Re-apply everything a restore can change, and drop features whose permission isn't granted here. */
    private fun afterRestore() {
        if (prefs.contactsInSearch && !hasContacts()) prefs.contactsInSearch = false
        // iOS layout: widget IDs are device-specific and apps may differ on this phone.
        val ios = com.prakhar.calmlauncher.ios.IosLayout.fromJson(prefs.iosLayout)
        val old = restoreOldIosWidgets
        restoreOldIosWidgets = emptyList()
        val alive = old.mapNotNull { id -> widgetManager.getAppWidgetInfo(id)?.provider?.flattenToShortString()?.let { id to it } }.toMap()
        if (ios != null) {
            val kept = ios.withWidgetsMatching(alive)
            val lost = ios.pages.flatMap { it.items }.filterIsInstance<com.prakhar.calmlauncher.ios.WidgetItem>()
                .filter { it.widgetId !in kept.widgetIds() }
                .filterNot { it.provider.startsWith("aum:") } // AumVerse's own widgets were removed; nothing to re-add
                .map { it.provider.substringBefore('/').substringAfterLast('.') }.distinct()
            prefs.iosLayout = kept.pruned(repo.load().map { it.key }.toSet()).toJson()
            if (lost.isNotEmpty()) toast("Re-add widgets: ${lost.joinToString()}")
        }
        // Free this phone's old iOS widget IDs that the restored layout no longer uses.
        val stillUsed = com.prakhar.calmlauncher.ios.IosLayout.fromJson(prefs.iosLayout)?.widgetIds().orEmpty().toSet()
        for (id in old) if (id !in stillUsed) widgetHost.deleteAppWidgetId(id)
        prefs.widgetStyles = prefs.widgetStyles - old.filter { it !in stillUsed }.toSet()
        setDots(prefs.notificationDots) // sync the dots service before any reload
        if (prefs.uiStyle != ui.id || !isMinimal) { recreate(); return } // restored style / iOS layout
        applyStyle()
        refresh()
        updateInfo()
    }

    // ---------- contacts permission ----------

    private fun hasContacts() = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun setContacts(on: Boolean) {
        if (!on) { prefs.contactsInSearch = false; return }
        if (hasContacts()) prefs.contactsInSearch = true
        else requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CONTACTS) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            prefs.contactsInSearch = granted
            if (!granted) toast("Contacts in search stays off")
        }
    }

    // ---------- menus ----------

    override fun appMenu(app: AppEntry) {
        val favs = prefs.favourites
        val isFav = app.key in favs
        val isHidden = app.key in prefs.hidden
        val isMindful = app.key in prefs.mindful
        val items = arrayOf(
            when { !isMinimal -> "Add to Home Screen"; isFav -> "Remove from home"; else -> "Add to home" },
            if (isHidden) "Unhide" else "Hide from app list",
            if (isMindful) "Turn off pause before opening" else "Pause before opening",
            "App info",
            "Uninstall",
        )
        menu(app.label, items) { which ->
            when (which) {
                0 -> if (!isMinimal) { if (!ui.addToHome(app)) toast("Already on Home Screen") }
                     else if (isFav) setFavourites(favs - app.key)
                     else if (favs.size >= MAX_FAVOURITES) toast("Home holds $MAX_FAVOURITES apps. Remove one first.")
                     else setFavourites(favs + app.key)
                1 -> { prefs.hidden = if (isHidden) prefs.hidden - app.key else prefs.hidden + app.key; refresh() }
                2 -> prefs.mindful = if (isMindful) prefs.mindful - app.key else prefs.mindful + app.key
                3 -> appInfo(app)
                4 -> uninstall(app)
            }
        }
    }

    private fun favouriteMenu(app: AppEntry, index: Int, count: Int) {
        val isMindful = app.key in prefs.mindful
        val items = arrayOf(
            "Move up", "Move down", "Remove from home",
            if (isMindful) "Turn off pause before opening" else "Pause before opening",
            "App info",
            "Uninstall",
        )
        menu(app.label, items) { which ->
            val favs = prefs.favourites.filter { byKey(it) != null }.toMutableList()
            when (which) {
                0 -> if (index > 0) { favs.add(index - 1, favs.removeAt(index)); setFavourites(favs) }
                1 -> if (index < count - 1) { favs.add(index + 1, favs.removeAt(index)); setFavourites(favs) }
                2 -> setFavourites(favs - app.key)
                3 -> prefs.mindful = if (isMindful) prefs.mindful - app.key else prefs.mindful + app.key
                4 -> appInfo(app)
                5 -> uninstall(app)
            }
        }
    }


    // ---------- movable clock (Minimal) ----------

    private val clockGroup get() = listOf(clockBox, accent, date, info, infoChips)
    private var clockMoveBar: View? = null
    private var moveOnBar = false
    private val clockMoving get() = clockMoveBar != null
    private var moveDownX = 0f
    private var moveDownY = 0f
    private var moveStartX = 0f
    private var moveStartY = 0f

    /** Visible width of a view (TextViews may be match_parent but only their icon + text show). */
    private fun contentWidth(v: View): Int = when {
        v.visibility != View.VISIBLE -> 0
        v === clockBox -> (0 until (v as ViewGroup).childCount).maxOfOrNull { contentWidth(v.getChildAt(it)) } ?: 0
        v is TextView && v.layout != null ->
            ((0 until v.layout.lineCount).maxOfOrNull { v.layout.getLineWidth(it) } ?: 0f).toInt() + v.totalPaddingLeft + v.totalPaddingRight
        else -> v.width
    }

    /** Home apps block: widgets (if any) + favourites, moved together. */
    private val favGroup get() = listOfNotNull(widgetBox.takeIf { it.childCount > 0 && it.visibility == View.VISIBLE }, favBox)

    private fun clockBlockHeight() =
        (clockGroup.filter { it.visibility == View.VISIBLE }.maxOfOrNull { it.bottom } ?: clockBox.bottom) - clockBox.top

    private fun favLayoutTop() = favGroup.first().top

    private fun innerWidth() = home.width - home.paddingLeft - home.paddingRight

    /** The apps keep clear of the A–Z letters on the right when that bar is on. */
    private fun favInnerWidth() = innerWidth() - if (prefs.homeAlphaBar) dp(30f).toInt() else 0

    private fun setClockAt(x: Int, top: Int) {
        val ty = (top - clockBox.top).toFloat()
        clockGroup.forEach { it.translationX = x.toFloat(); it.translationY = ty }
    }

    private fun setFavAt(x: Int, top: Int) {
        val ty = (top - favLayoutTop()).toFloat()
        // Widgets are full width: they move up/down with the apps but never sideways (that pushed them off-screen).
        favGroup.forEach { it.translationX = if (it === favBox) x.toFloat() else 0f; it.translationY = ty }
    }

    /** Put the clock and apps at their saved spots (absolute, so nothing drifts when the layout changes). */
    private fun applyClockOffset() {
        if (!isMinimal || home.width == 0) return
        val d = resources.displayMetrics.density
        val (ct, ft) = HomePlacement.solve(
            top = home.paddingTop, bottom = home.height - home.paddingBottom,
            clockLayoutTop = clockBox.top, clockH = clockBlockHeight(),
            favLayoutTop = favLayoutTop(), favH = favBox.bottom - favLayoutTop(),
            gap = dp(12f).toInt(),
            clockPref = when {
                prefs.clockTop == CLOCK_TOP_LAYOUT -> -1 // kept from before 1.2.2: wherever the layout puts it
                prefs.clockTop < 0 -> home.paddingTop + dp(CLOCK_DEFAULT_TOP_DP).toInt() // default: near the top
                else -> (prefs.clockTop * d).toInt()
            },
            favPref = if (prefs.favTop < 0) -1 else (prefs.favTop * d).toInt(),
        )
        val clockW = clockGroup.maxOf { contentWidth(it) }
        val favW = favBox.let { b -> (0 until b.childCount).maxOfOrNull { contentWidth(b.getChildAt(it)) } ?: 0 }
        setClockAt(HomePlacement.clampX((prefs.clockDx * d).toInt(), innerWidth(), clockW), ct)
        setFavAt(HomePlacement.clampX((prefs.favX * d).toInt(), favInnerWidth(), favW), ft)
        editOutline?.invalidate()
    }

    /**
     * Home edit mode (long-press empty space or the clock): drag the clock to move it; a bar offers
     * Wallpaper, Widgets, Settings, Reset (clock position) and Done. Nothing else reacts to touches meanwhile.
     */
    private fun startClockMove() {
        if (clockMoving) return
        // The long-press that opened edit mode is still in progress: its lift must not count as a drag
        // (it used to replay the previous drag's start point and snap the clock/apps back).
        dragTarget = 0
        emptyTap = false
        closeLetterPanel()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(14f).toInt(); setPadding(p, p, p, p)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(26f); setColor(Color.rgb(28, 28, 36)) }
            elevation = dp(8f)
            isClickable = true
        }
        fun action(label: String, icon: Int, onClick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            val pv = dp(10f).toInt(); setPadding(0, pv, 0, pv)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(16f); setColor(Color.argb(26, 255, 255, 255)) }
            addView(android.widget.ImageView(this@MainActivity).apply {
                setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.text))
            }, LinearLayout.LayoutParams(dp(22f).toInt(), dp(22f).toInt()))
            addView(TextView(this@MainActivity).apply {
                text = label; setTextColor(getColor(R.color.text)); textSize = 12f; setPadding(0, dp(5f).toInt(), 0, 0)
                gravity = android.view.Gravity.CENTER
            }, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener { onClick() }
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            action("Wallpaper", R.drawable.ic_wallpaper) {
                menu("Wallpaper", arrayOf("Choose from photos", "Wallpaper & style")) { if (it == 0) pickWallpaperPhoto() else openSystemWallpaperPicker() }
            },
            action("Widgets", R.drawable.ic_widgets) {
                menu("Widgets", arrayOf("Add widget", "Resize widget", "Remove widget")) {
                    when (it) { 0 -> addWidget(); 1 -> resizeWidgetMenu(); else -> removeWidgetMenu() }
                }
            },
            action("Settings", R.drawable.ic_settings) { endClockMove(); openSettings() },
        ).forEachIndexed { i, v ->
            actions.addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(8f).toInt() })
        }
        bar.addView(actions, LinearLayout.LayoutParams(-1, -2))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(6f).toInt(), dp(12f).toInt(), 0, 0)
        }
        row.addView(TextView(this).apply { text = "Drag the clock or your apps"; setTextColor(getColor(R.color.card_sub)); textSize = 13f },
            LinearLayout.LayoutParams(0, -2, 1f))
        fun btn(t: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
            text = t; textSize = 14f; setTextColor(if (primary) Color.BLACK else getColor(R.color.text))
            val ph = dp(16f).toInt(); val pv = dp(8f).toInt(); setPadding(ph, pv, ph, pv)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(18f); setColor(if (primary) getColor(R.color.accent) else Color.argb(40, 255, 255, 255))
            }
            setOnClickListener { onClick() }
        }
        row.addView(btn("Reset", false) {
            prefs.clockDx = 0; prefs.clockTop = -1; prefs.favX = 0; prefs.favTop = -1; applyClockOffset()
        },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8f).toInt() })
        row.addView(btn("Done", true) { endClockMove() })
        bar.addView(row, LinearLayout.LayoutParams(-1, -2))
        (root as FrameLayout).addView(bar, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM).apply {
            val m = dp(16f).toInt(); leftMargin = m; rightMargin = m; bottomMargin = dp(24f).toInt()
        })
        clockMoveBar = bar
        btnLeft.visibility = View.GONE; btnRight.visibility = View.GONE
        homeAlpha.visibility = View.GONE
        // Outlines show what can be moved; the wallpaper dims further so they stand out.
        val outline = EditOutline()
        (root as FrameLayout).addView(outline, (root as FrameLayout).indexOfChild(bar), FrameLayout.LayoutParams(-1, -1))
        val hit = (2 * dp(26f)).toInt()
        (root as FrameLayout).addView(outline.badgeButton, (root as FrameLayout).indexOfChild(bar), FrameLayout.LayoutParams(hit, hit))
        editOutline = outline
        applyRootCover()
        home.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
    }

    private fun endClockMove() {
        val bar = clockMoveBar ?: return
        dragTarget = 0
        clockMoveBar = null
        (root as FrameLayout).removeView(bar)
        editOutline?.let { (root as FrameLayout).removeView(it); (root as FrameLayout).removeView(it.badgeButton) }
        editOutline = null
        applyRootCover()
        applyCornerButtons(); applyHomeAlpha()
        home.post { applyClockOffset() } // anything that changed size during editing lands in the right place
    }

    private var editOutline: EditOutline? = null
    /** Touch went down on the clock's edit badge in edit mode. */
    private var onEditBadge = false

    /** Edit mode: a dashed rounded outline around the clock block and the home-apps block (follows drags). */
    private inner class EditOutline : View(this@MainActivity) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(1.5f)
            color = Color.argb(200, 255, 255, 255)
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(8f), dp(6f)), 0f)
        }
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(28, 255, 255, 255) }
        private val rect = android.graphics.RectF()
        private val badgeFill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = getColor(R.color.accent) }
        private val pencil = getDrawable(R.drawable.ic_edit)!!.mutate().apply { setTint(Color.rgb(28, 28, 36)) }
        /** The clock's edit badge, in screen coordinates (empty until drawn). */
        val badge = android.graphics.RectF()
        private val me = IntArray(2)
        private val loc = IntArray(2)
        /** TalkBack can't see a drawn badge: this invisible button sits on it and does the same. */
        val badgeButton = View(this@MainActivity).apply {
            contentDescription = "Change clock style"
            isClickable = true; isFocusable = true
            setOnClickListener { endClockMove(); clockStyleSheet() }
        }

        init { isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(canvas: android.graphics.Canvas) {
            getLocationOnScreen(me)
            val pad = dp(10f); val r = dp(18f)
            fun outline(views: List<View>, widthOf: (View) -> Int): android.graphics.RectF? {
                var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var rr = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
                views.filter { it.visibility == View.VISIBLE && it.height > 0 }.forEach { v ->
                    v.getLocationOnScreen(loc)
                    val x = (loc[0] - me[0]).toFloat(); val y = (loc[1] - me[1]).toFloat()
                    l = minOf(l, x); t = minOf(t, y); rr = maxOf(rr, x + widthOf(v)); b = maxOf(b, y + v.height)
                }
                if (l > rr || t > b) return null
                rect.set(l - pad, t - pad, rr + pad, b + pad)
                canvas.drawRoundRect(rect, r, r, fill)
                canvas.drawRoundRect(rect, r, r, paint)
                return rect
            }
            // Clock: a gold pencil badge on the outline's top-right corner opens the clock's style + colour.
            val clockRect = outline(clockGroup) { if (it === clockBox) contentWidth(it) else contentWidth(it).takeIf { w -> w > 0 } ?: it.width }
            if (clockRect != null) {
                val br = dp(17f); val cx = minOf(clockRect.right, width - br - dp(4f)); val cy = clockRect.top
                canvas.drawCircle(cx, cy, br, badgeFill)
                val ir = dp(10f).toInt()
                pencil.setBounds((cx - ir).toInt(), (cy - ir).toInt(), (cx + ir).toInt(), (cy + ir).toInt()); pencil.draw(canvas)
                val hit = dp(26f) // generous touch target around the badge
                badge.set(cx - hit + me[0], cy - hit + me[1], cx + hit + me[0], cy + hit + me[1])
                badgeButton.translationX = left + cx - hit; badgeButton.translationY = top + cy - hit
                badgeButton.visibility = View.VISIBLE
            } else { badge.setEmpty(); badgeButton.visibility = View.GONE }
            outline(favGroup) { v -> if (v === favBox) (0 until favBox.childCount).maxOfOrNull { contentWidth(favBox.getChildAt(it)) } ?: 0 else v.width }
        }
    }

    /** 0 = nothing, 1 = clock block, 2 = home apps block. */
    private var dragTarget = 0
    /** A touch that went down on empty space in edit mode: lifting it without moving leaves edit mode. */
    private var emptyTap = false

    private fun hitBlock(views: List<View>, ev: MotionEvent, widthOf: (View) -> Int): Boolean {
        val slop = dp(16f).toInt()
        return views.any { v ->
            if (v.visibility != View.VISIBLE) return@any false
            val loc = IntArray(2); v.getLocationOnScreen(loc) // includes translation
            ev.rawX >= loc[0] - slop && ev.rawX <= loc[0] + widthOf(v) + slop && ev.rawY >= loc[1] - slop && ev.rawY <= loc[1] + v.height + slop
        }
    }

    private fun handleClockDrag(ev: MotionEvent) {
        val d = resources.displayMetrics.density
        val gap = dp(12f).toInt()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onEditBadge = editOutline?.badge?.contains(ev.rawX, ev.rawY) == true
                if (onEditBadge) { dragTarget = 0; emptyTap = false; return }
                dragTarget = when {
                    hitBlock(clockGroup, ev) { if (it === clockBox) contentWidth(it) else it.width } -> 1
                    hitBlock(favGroup, ev) { v -> if (v === favBox) (0 until favBox.childCount).maxOfOrNull { contentWidth(favBox.getChildAt(it)) } ?: 0 else v.width } -> 2
                    else -> 0
                }
                moveDownX = ev.rawX; moveDownY = ev.rawY
                emptyTap = dragTarget == 0
                if (dragTarget == 1) { moveStartX = clockBox.translationX; moveStartY = clockBox.top + clockBox.translationY }
                if (dragTarget == 2) { moveStartX = favBox.translationX; moveStartY = favLayoutTop() + favBox.translationY }
            }
            MotionEvent.ACTION_CANCEL -> { emptyTap = false; onEditBadge = false }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (onEditBadge) {
                    if (ev.actionMasked == MotionEvent.ACTION_UP) {
                        onEditBadge = false
                        if (editOutline?.badge?.contains(ev.rawX, ev.rawY) == true) { endClockMove(); clockStyleSheet() }
                    }
                    return
                }
                if (dragTarget == 0) {
                    val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
                    if (abs(ev.rawX - moveDownX) > slop || abs(ev.rawY - moveDownY) > slop) emptyTap = false
                    if (ev.actionMasked == MotionEvent.ACTION_UP && emptyTap) { emptyTap = false; endClockMove() } // tap outside = Done
                    return
                }
                val clockTopNow = (clockBox.top + clockBox.translationY).toInt()
                val favTopNow = (favLayoutTop() + favBox.translationY).toInt()
                val x = (moveStartX + ev.rawX - moveDownX).toInt()
                val y = (moveStartY + ev.rawY - moveDownY).toInt()
                if (dragTarget == 1) {
                    // The clock stops at the top of home and just above the apps.
                    val top = y.coerceIn(home.paddingTop, maxOf(home.paddingTop, favTopNow - gap - clockBlockHeight()))
                    val cx = HomePlacement.clampX(x, innerWidth(), clockGroup.maxOf { contentWidth(it) })
                    setClockAt(cx, top); editOutline?.invalidate()
                    if (ev.actionMasked == MotionEvent.ACTION_UP) { prefs.clockDx = Math.round(cx / d); prefs.clockTop = Math.round(top / d) }
                } else {
                    // The apps stop just under the clock and at the bottom of home.
                    val favH = favBox.bottom - favLayoutTop()
                    val maxTop = home.height - home.paddingBottom - favH
                    val minTop = clockTopNow + clockBlockHeight() + gap
                    val top = if (minTop <= maxTop) y.coerceIn(minTop, maxTop) else maxTop
                    val favW = (0 until favBox.childCount).maxOfOrNull { contentWidth(favBox.getChildAt(it)) } ?: 0
                    val fx = HomePlacement.clampX(x, favInnerWidth(), favW)
                    setFavAt(fx, top); editOutline?.invalidate()
                    if (ev.actionMasked == MotionEvent.ACTION_UP) { prefs.favX = Math.round(fx / d); prefs.favTop = Math.round(top / d) }
                }
            }
        }
    }

    // ---------- home A–Z bar (Niagara-style) ----------

    private fun letterOf(label: String): String {
        val c = label.firstOrNull()?.uppercaseChar() ?: '#'
        return if (c.isLetter()) c.toString() else "#"
    }

    /** Shown only in Minimal, when enabled, and while the app list is closed. */
    /**
     * App list has two modes: browsing (floating search button, no bar — the list gets the full height) and
     * searching (bar in the header + keyboard). They never show together.
     */
    private fun setSearchBar(show: Boolean) {
        if (show) {
            search.visibility = View.VISIBLE
            showSearchFab(false)
        } else {
            // Park focus on the container: clearFocus() would hand it to the list, which then jumps to the end.
            drawer.requestFocus()
            search.visibility = View.GONE
            showSearchFab(true)
        }
    }

    /** Floating button tapped (or list opened with auto-keyboard): bar appears, keyboard opens, button goes. */
    private fun startSearch() {
        setSearchBar(true)
        search.requestFocus()
        // The keyboard takes a moment to come up; don't treat "not up yet" as "closed" meanwhile.
        imeOpeningUntil = android.os.SystemClock.uptimeMillis() + 800
        window.insetsController?.show(WindowInsets.Type.ime())
        search.postDelayed({
            if (drawerOpen && window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) != true) onKeyboardChanged(false)
        }, 850)
    }

    private var imeOpeningUntil = 0L

    /** Keyboard closed with nothing typed → back to browsing; with a query, keep the bar so results stay. */
    private fun onKeyboardChanged(imeVisible: Boolean) {
        if (imeVisible) { imeOpeningUntil = 0L; if (search.visibility != View.VISIBLE) setSearchBar(true) else showSearchFab(false); return }
        if (android.os.SystemClock.uptimeMillis() < imeOpeningUntil) return
        if (search.text.isNullOrEmpty()) setSearchBar(false) else showSearchFab(false)
    }

    /** Fade the floating search button in/out. */
    private fun showSearchFab(show: Boolean) {
        if (!Motion.on) { searchFab.animate().cancel(); searchFab.alpha = 1f; searchFab.scaleX = 1f; searchFab.scaleY = 1f; searchFab.visibility = if (show) View.VISIBLE else View.GONE; return }
        val target = if (show) 1f else 0f
        if (show && searchFab.visibility != View.VISIBLE) {
            searchFab.alpha = 0f; searchFab.scaleX = 0.8f; searchFab.scaleY = 0.8f; searchFab.visibility = View.VISIBLE
        }
        if (!show && searchFab.visibility != View.VISIBLE) return
        searchFab.animate().cancel()
        searchFab.animate().alpha(target).scaleX(if (show) 1f else 0.8f).scaleY(if (show) 1f else 0.8f).setDuration(if (show) 180 else 120)
            .withEndAction { if (!show) searchFab.visibility = View.GONE }.start()
    }

    private fun recentApps(): List<AppEntry> {
        if (!prefs.showRecents) return emptyList()
        val keys = Recents.visible(prefs.recentApps, apps.map { it.key }.toSet(), prefs.hidden, RECENT_SHOWN)
        return keys.mapNotNull { byKey(it) }
    }

    /** Empty space above the first row: big while browsing (reachability), small for search results. */
    private fun applyListTopSpace() {
        // A Recent strip fills the top itself, so no extra space then; otherwise start low for thumb reach.
        val browsing = search.text.isNullOrEmpty()
        val top = if (browsing && recentApps().isEmpty()) (list.height * 0.34f).toInt() else dp(8f).toInt()
        if (list.paddingTop != top) list.setPadding(list.paddingLeft, top, list.paddingRight, list.paddingBottom)
    }

    /** Light blur of the wallpaper behind Minimal home (none on black, or when the phone can't blur). */
    private fun applyMinimalBlur() {
        if (!blurSupported()) return
        val on = isMinimal && prefs.minimalWallpaper && !drawerOpen
        window.setBackgroundBlurRadius(if (on) dp(prefs.minimalWallpaperBlur.toFloat()).toInt() else 0)
    }

    private fun blurSupported() = getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled

    private fun applyHomeAlpha() {
        val hidden = prefs.hidden
        homeAlpha.letters = apps.filter { it.key !in hidden }.map { letterOf(it.label) }.distinct()
        homeAlpha.visibility = if (isMinimal && prefs.homeAlphaBar && !drawerOpen && !clockMoving) View.VISIBLE else View.GONE
        // Keep Android's edge-back gesture from stealing drags on the bar (system caps this at 200dp).
        homeAlpha.post {
            // Protect the letters (centre of the compact column) from the edge-back swipe; Android caps this at 200dp.
            val strip = dp(40f).toInt()
            val h = homeAlpha.height
            val mid = ((homeAlpha.indexTop + h) / 2f).toInt()
            val half = dp(100f).toInt()
            homeAlpha.systemGestureExclusionRects = listOf(android.graphics.Rect(homeAlpha.width - strip, (mid - half).coerceAtLeast(0), homeAlpha.width, (mid + half).coerceAtMost(h)))
        }
    }

    /** Panel of one letter's apps next to the finger; stays after release until an app is tapped or it's dismissed. */
    private fun homeAlphaIndexTopOnScreen(): Float {
        val loc = IntArray(2); homeAlpha.getLocationOnScreen(loc)
        return loc[1] + homeAlpha.indexTop
    }

    /** Letter being browsed from the home A–Z bar (opened in the app list on release). */
    private var letterPanelLetter: String? = null

    /**
     * Niagara-style: while dragging the home A–Z bar, home fades out and that letter's apps appear in the
     * app-list style (letter header + icon/name rows) a third of the way down. Releasing opens the app list there.
     */
    private fun showLetterPanel(letter: String) {
        val hidden = prefs.hidden
        val list = apps.filter { it.key !in hidden && letterOf(it.label) == letter }
        if (list.isEmpty()) return
        letterPanelLetter = letter
        val rootFl = root as FrameLayout
        val scrim = (letterPanel as? FrameLayout) ?: FrameLayout(this).apply {
            isClickable = true
            letterCover = when {
                !prefs.minimalWallpaper -> Color.BLACK
                homeOnLight() -> Color.argb(205, 0, 0, 0)
                else -> Color.argb(110, 0, 0, 0)
            }
            setOnClickListener { closeLetterPanel() }
            rootFl.addView(this, rootFl.indexOfChild(homeAlpha), FrameLayout.LayoutParams(-1, -1)) // under the bar, so dragging continues
            letterPanel = this
            applyRootCover()
            homeAlpha.setOnLight(false) // the browse layer is dark
            // Home steps aside while browsing by letter.
            listOf<View>(home, btnLeft, btnRight).forEach { v -> v.animate().cancel(); v.animate().alpha(0f).setDuration(140).start() }
        }
        scrim.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sp = LIST_SIZES[prefs.textSize.coerceIn(LIST_SIZES.indices)]
        col.addView(TextView(this).apply {
            text = letter; setTextColor(getColor(R.color.accent)); textSize = 15f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(0, 0, 0, dp(8f).toInt())
        })
        val cols = prefs.drawerGrid
        if (cols > 0) {
            // Same look as the app list's grid: icon tiles with a short name underneath.
            list.take(cols * 3).chunked(cols).forEach { rowApps ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6f).toInt(), 0, dp(6f).toInt()) }
                for (i in 0 until cols) {
                    val app = rowApps.getOrNull(i)
                    r.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
                        if (app != null) {
                            addView(android.widget.ImageView(this@MainActivity).apply {
                                setImageDrawable(if (prefs.iconMode == 1) icons.get(app) else icons.getOriginal(app))
                            }, LinearLayout.LayoutParams(dp(52f).toInt(), dp(52f).toInt()))
                            addView(TextView(this@MainActivity).apply {
                                text = app.label; setTextColor(getColor(R.color.text)); textSize = 12f; typeface = family()
                                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = android.view.Gravity.CENTER
                                setPadding(0, dp(6f).toInt(), 0, 0)
                            }, LinearLayout.LayoutParams(-1, -2))
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                col.addView(r, LinearLayout.LayoutParams(-1, -2))
            }
        } else list.take(9).forEach { app ->
            col.addView(TextView(this).apply {
                text = app.label
                setTextColor(getColor(R.color.text)); textSize = sp; typeface = family(); isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(11f).toInt(), 0, dp(11f).toInt())
                setIcon(this, app, sp)
            })
        }
        val shown = if (cols > 0) cols * 3 else 9
        if (list.size > shown) col.addView(TextView(this).apply {
            text = "+${list.size - shown} more"; setTextColor(getColor(R.color.muted)); textSize = 13f
            setPadding(0, dp(6f).toInt(), 0, 0)
        })
        // Same spot the app list puts a section: a third of the way down (clamped so it never runs off screen).
        val w = (rootFl.width - dp(if (cols > 0) 100f else 130f)).toInt().coerceAtLeast(dp(160f).toInt())
        col.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val avail = rootFl.height - rootFl.paddingTop - rootFl.paddingBottom
        val top = (avail * 0.34f).toInt().coerceAtMost((avail - col.measuredHeight - dp(24f).toInt()).coerceAtLeast(dp(24f).toInt()))
        scrim.addView(col, FrameLayout.LayoutParams(w, -2).apply { leftMargin = dp(28f).toInt(); topMargin = top })
    }

    private fun closeLetterPanel() {
        val p = letterPanel ?: return
        letterPanel = null
        letterPanelLetter = null
        (root as FrameLayout).removeView(p)
        applyRootCover()
        homeAlpha.setOnLight(homeOnLight())
        listOf<View>(home, btnLeft, btnRight).forEach { v -> v.animate().cancel(); v.alpha = 1f }
    }

    /** Finger lifted from the home A–Z bar: continue in the full app list at that letter. */
    private fun openListAtLetter(letter: String) {
        closeLetterPanel()
        openDrawer(searchMode = false)
        list.post {
            val idx = alphabet.letters.indexOf(letter)
            if (idx >= 0) list.setSelection(adapter.getPositionForSection(idx))
        }
    }

    private fun openFocus() = safeStart(Intent(this, FocusActivity::class.java))

    // ---------- settings screen ----------

    private var settingsScreen: SettingsScreen? = null
    private val settingsOpen get() = settingsScreen != null

    override fun openSettings() {
        if (settingsScreen != null) { settingsScreen?.refresh(); return }
        closeDrawer()
        val screen = SettingsScreen(this, { ui.id }, { switchStyle(it) }, { settingsRows() }, { closeSettings() })
        (root as FrameLayout).addView(screen.root, FrameLayout.LayoutParams(-1, -1))
        settingsScreen = screen
        applyRootCover()
    }

    override fun closeSettings() {
        val s = settingsScreen ?: return
        settingsScreen = null
        (root as FrameLayout).removeView(s.root)
        applyRootCover()
    }

    private fun refreshSettings() = settingsScreen?.refresh()

    /** Pick from a list, then refresh the settings page so the new value shows. */
    private fun choose(title: String, items: Array<String>, onPick: (Int) -> Unit) = pickFrom(title, items) { onPick(it); refreshSettings() }

    /**
     * Main settings page: a short list of categories. Minimal provides "Home screen" and "Gestures & buttons";
     * another UI's flat rows are wrapped into its own "Home screen" page.
     */
    private fun settingsRows(): List<SettingRow> {
        val uiRows = ui.settingsRows()
        val uiPages = if (uiRows.any { it is SettingRow.Page }) uiRows.filterIsInstance<SettingRow.Page>()
        else listOf(SettingRow.Page("Home screen", "Icons, dock, App Library, wallpaper", R.drawable.ic_widgets) { ui.settingsRows() })
        val general = generalSettingsPages()
        // Order: Home screen, Wallpaper, App list, (UI extras e.g. Gestures), Focus mode, Privacy, Backup & about.
        return listOf(uiPages.first()) + general.take(2) + uiPages.drop(1) + general.drop(2)
    }

    private fun iconSizeRow() = SettingRow.Slider("App icon size", 70, 160, prefs.iconSize, "%") { prefs.iconSize = it; applyStyle() }

    /** Settings that only make sense in the Minimal UI. */
    private fun minimalSettingsRows(): List<SettingRow> = listOf(
        SettingRow.Page("Home screen", "Clock, home apps, widgets", R.drawable.ic_widgets) {
            listOf(
                SettingRow.Section("Clock"),
                SettingRow.Nav("Clock style", CLOCK_STYLES[prefs.clockStyle.coerceIn(CLOCK_STYLES.indices)]) { closeSettings(); clockStyleSheet() },
                SettingRow.Nav("Clock colour", ClockTheme.NAMES[prefs.clockColor.coerceIn(ClockTheme.NAMES.indices)]) { closeSettings(); clockStyleSheet() },
                SettingRow.Toggle("Battery on home", "Battery % under the clock", prefs.showBattery) { prefs.showBattery = it; updateInfo() },
                SettingRow.Toggle("Screen time on home", "Today's total screen time", prefs.showScreenTime) { if (it != prefs.showScreenTime) toggleScreenTime() },
                SettingRow.Nav("Weather city", prefs.weatherCity ?: "Not set") { askCity() },
                SettingRow.Section("Home apps"),
                SettingRow.Nav("Size & spacing", "Adjust with a live preview on home") { closeSettings(); homeAppsDialog() },
                iconSizeRow(),
                SettingRow.Nav("App icons", ICON_MODES[prefs.iconMode.coerceIn(ICON_MODES.indices)]) { choose("App icons", ICON_MODES) { prefs.iconMode = it; applyStyle() } },
                SettingRow.Nav("Font", FONT_NAMES[prefs.font.coerceIn(FONT_NAMES.indices)]) { choose("Font", FONT_NAMES) { prefs.font = it; applyStyle() } },
                SettingRow.Toggle("A–Z bar on home", "Drag a letter on the right edge to see its apps", prefs.homeAlphaBar) { prefs.homeAlphaBar = it; applyHomeAlpha() },
                SettingRow.Section("Layout"),
                SettingRow.Nav("Edit home", "Move the clock and your apps · or long-press home") { closeSettings(); startClockMove() },
                SettingRow.Section("Widgets"),
                SettingRow.Action("Add widget") { addWidget() },
                SettingRow.Action("Resize widget") { resizeWidgetMenu() },
                SettingRow.Action("Remove widget") { removeWidgetMenu() },
            )
        },
        SettingRow.Page("Gestures & buttons", "Bottom buttons, swipe left/right", R.drawable.ic_action_center) {
            listOf(
                SettingRow.Section("Bottom buttons"),
                SettingRow.Nav("Bottom-left button", cornerLabel(leftAction())) { pickCorner(left = true) },
                SettingRow.Nav("Bottom-right button", cornerLabel(rightAction())) { pickCorner(left = false) },
                SettingRow.Section("Swipes"),
                SettingRow.Nav("Swipe up opens", if (prefs.homeSwipeUp == 1) "Search" else "App list") {
                    choose("Swipe up opens", arrayOf("App list", "Search")) { prefs.homeSwipeUp = it }
                },
                SettingRow.Nav("Swipe left opens", swipeLabel(prefs.swipeLeft, left = true)) { pickSwipe(left = true) },
                SettingRow.Nav("Swipe right opens", swipeLabel(prefs.swipeRight, left = false)) { pickSwipe(left = false) },
            )
        },
    )

    /** Settings pages that apply whichever UI is active. */
    private fun generalSettingsPages(): List<SettingRow.Page> = listOf(
        SettingRow.Page("Wallpaper", "Photos, wallpaper picker, dimming", R.drawable.ic_wallpaper) {
            (if (isMinimal) listOf<SettingRow>(
                SettingRow.Section("Background"),
                SettingRow.Toggle("Show wallpaper", "Off = pure black (saves the most battery on OLED)", prefs.minimalWallpaper) {
                    prefs.minimalWallpaper = it; applyWallpaperFor(ui); refreshSettings()
                },
            ) + (if (prefs.minimalWallpaper) listOf<SettingRow>(
                SettingRow.Slider("Wallpaper dimming", 0, 90, prefs.minimalWallpaperDim, "%") { prefs.minimalWallpaperDim = it; applyWallpaperFor(ui) },
            ) + (if (blurSupported()) listOf<SettingRow>(
                SettingRow.Slider("Wallpaper blur", 0, 40, prefs.minimalWallpaperBlur) { prefs.minimalWallpaperBlur = it; applyMinimalBlur() },
            ) else emptyList()) else emptyList()) else emptyList()) + listOf(
                SettingRow.Section("Change wallpaper"),
                SettingRow.Nav("Choose from photos", "Any picture from your gallery") { pickWallpaperPhoto() },
                SettingRow.Nav("Wallpaper & style", "Your phone's wallpaper picker, incl. live wallpapers") { openSystemWallpaperPicker() },
            )
        },
        SettingRow.Page("App list", "Layout, icons, recents, search", R.drawable.ic_search) {
            listOf(
                SettingRow.Section("Layout"),
                SettingRow.Nav("Layout", when (prefs.drawerGrid) { 0 -> "List"; else -> "Grid · ${prefs.drawerGrid} columns" }) {
                    choose("App list layout", arrayOf("List (icon + name)", "Grid · 4 columns", "Grid · 5 columns")) {
                        prefs.drawerGrid = when (it) { 1 -> 4; 2 -> 5; else -> 0 }
                        applyListLayout()
                    }
                },
                SettingRow.Nav("Text size", SIZE_NAMES[prefs.textSize.coerceIn(SIZE_NAMES.indices)]) { choose("App list text size", SIZE_NAMES) { prefs.textSize = it; applyStyle() } },
                iconSizeRow(),
                SettingRow.Toggle("Recent apps", "Your last opened apps at the top of the list", prefs.showRecents) { prefs.showRecents = it; adapter.reload() },
                SettingRow.Section("Search"),
                SettingRow.Toggle("Contacts in search", "Find people while searching apps", prefs.contactsInSearch) { setContacts(it) },
                SettingRow.Toggle("Open keyboard with app list", null, prefs.autoKeyboard) { prefs.autoKeyboard = it },
            )
        },
        SettingRow.Page("Focus mode", "Clock, calendar, timer, music", R.drawable.ic_focus) {
            listOf(
                SettingRow.Section("Focus mode"),
                SettingRow.Action("Open Focus mode") { closeSettings(); openFocus() },
                SettingRow.Toggle("Keep screen on always", if (prefs.focusAlwaysOn) "Stays on until you tap Exit" else "Stays on only while charging", prefs.focusAlwaysOn) { prefs.focusAlwaysOn = it },
                SettingRow.Toggle("Strict lock", "Also blocks Recents (Android app pinning; it asks to confirm each time)", prefs.focusStrictLock) { prefs.focusStrictLock = it },
            )
        },
        SettingRow.Page("Privacy", "Hidden apps, dots, grayscale, lock", R.drawable.ic_lock) {
            listOf(
                SettingRow.Section("Your data"),
                SettingRow.Nav("What AumVex uses", "No ads, no tracking, no accounts") { privacySheet() },
                SettingRow.Section("Privacy & focus"),
                // No count shown: nothing on screen should hint that apps are hidden.
                SettingRow.Nav("Hidden apps", "Locked with your PIN") { HiddenLock.unlock(this, prefs) { hiddenAppsSheet() } },
                SettingRow.Nav("Hidden apps PIN", if (prefs.hiddenPin == null) "Not set" else "Change (needs your screen lock)") {
                    HiddenLock.changePin(this, prefs) { refreshSettings() }
                },
                SettingRow.Toggle("Notification dots", "Show a dot on apps with notifications", prefs.notificationDots) { setDots(it) },
                SettingRow.Toggle("Grayscale", "Make the whole screen black & white", isGrayscale()) { if (it != isGrayscale()) toggleGrayscale() },
                SettingRow.Nav("Double-tap to lock", if (LockService.isEnabled) "On" else "Needs setup") { lockSetup() },
            )
        },
        SettingRow.Page("System", "Animations, backup, default home app", R.drawable.ic_settings) {
            listOf(
                SettingRow.Section("Performance"),
                SettingRow.Toggle("Animations", if (prefs.animations) "Smooth transitions and gestures" else "Off: instant changes, saves battery", prefs.animations) {
                    prefs.animations = it; Motion.userEnabled = it; refreshSettings()
                },
                SettingRow.Section("Backup"),
                SettingRow.Action("Back up settings") { exportSettings() },
                SettingRow.Action("Restore settings") { importSettings() },
                SettingRow.Section("System"),
                SettingRow.Nav("Default home app", if (isDefaultHome()) "AumVex is your home app" else "Not set · tap to make AumVex your home app") {
                    if (isDefaultHome()) safeStart(Intent(Settings.ACTION_HOME_SETTINGS)) else requestDefaultHome()
                },
                SettingRow.Action("Show the quick tour") { closeSettings(); showTour() },
                SettingRow.Nav("About", "AumVex ${try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "" }}") {},
            )
        },
    )

    /** Before sending someone to a system permission screen: say plainly what it's for and that it stays on the phone. */
    private fun explainAccess(title: String, message: String, onAllow: () -> Unit, onDecline: () -> Unit) {
        AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Open settings") { _, _ -> onAllow() }
            .setNegativeButton("Not now") { _, _ -> onDecline() }
            .setOnCancelListener { onDecline() }
            .show()
    }

    /** Settings → Privacy → What AumVex uses: every permission, why, and what (if anything) goes online. */
    private fun privacySheet() {
        val text = """
            AumVex has no ads, no analytics, no accounts and no trackers. It doesn't collect or sell anything about you.

            Stays on your phone
            • Your apps list, layout, folders and settings
            • Contacts, only if you turn on "Contacts in search"
            • Usage access, only for "Screen time on home"
            • Notification access, only for notification dots (app names, never the content)
            • Hidden apps and their PIN (stored as a salted hash, never in backups)

            Goes online, only if you set a weather city
            • The city you type (and its coordinates) is sent to Open-Meteo to get the weather. No account, no ID.

            Backups are files you save yourself. Nothing is backed up to the cloud or copied to a new phone automatically.
        """.trimIndent()
        AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("What AumVex uses")
            .setMessage(text)
            .setPositiveButton("OK", null)
            .show()
    }

    /** Old entry point name kept for the many callers (long-press home/clock, search row). */
    private fun settingsMenu() = openSettings()

    /** Swap the home UI in place (instant, no restart). HOME component and window type never change. */
    private fun switchStyle(id: String) {
        if (id == ui.id) return
        val next: HomeUi = if (id == "ios") IosUiFactory.create(this) else minimalUi
        if (resumed) ui.onPause()
        ui.onStop()
        ui.detach()
        prefs.uiStyle = next.id
        ui = next
        applyWallpaperFor(next)
        next.attach(uiContainer)
        next.onStart()
        if (resumed) next.onResume()
    }

    /** The window always shows the wallpaper; Minimal covers it with pure black (OLED: black pixels are off). */
    private fun applyWallpaperFor(next: HomeUi) {
        applyRootCover(next.id); applyClockColor()
        if (next.id == "minimal") applyMinimalBlur()
        if (next.id == "minimal" && ::favBox.isInitialized) { renderFavourites(); restyleInfo() } // names + chips follow the wallpaper
    }

    // ---------- clock colour ----------

    /** Last known wallpaper colour (refreshed when the wallpaper changes). */
    private var wallRgb: Int? = null
    private var wallRgbLoaded = false

    private fun wallpaperRgb(): Int? {
        if (!wallRgbLoaded) {
            wallRgb = try {
                android.app.WallpaperManager.getInstance(this).getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
            } catch (e: Exception) { null }
            wallRgbLoaded = true
        }
        return wallRgb
    }

    /** Minimal home shows a wallpaper that is still light after dimming → dark text needed. */
    private fun homeOnLight(): Boolean =
        isMinimal && prefs.minimalWallpaper && ClockTheme.darkTextFor(wallpaperRgb(), prefs.minimalWallpaperDim)

    /**
     * One surface colour for small things on home (info chips, bottom buttons), adapted to what's behind:
     * faint light on pure black, translucent dark on a wallpaper, near-solid dark on a light wallpaper.
     */
    private fun homeSurface(): Int = when {
        homeOnLight() -> Color.argb(205, 18, 18, 22)
        prefs.minimalWallpaper -> Color.argb(120, 0, 0, 0)
        else -> Color.argb(30, 255, 255, 255)
    }

    /** Bottom buttons use the shared surface; "on" (torch, DND) keeps its light fill. */
    private fun styleCornerButtons() {
        val surface = homeSurface()
        val pressed = over(Color.argb(40, 255, 255, 255), surface)
        fun oval(c: Int) = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c) }
        for (b in listOf(btnLeft, btnRight)) {
            b.background = android.graphics.drawable.StateListDrawable().apply {
                // "On": near-white on dark backgrounds; gold on a light wallpaper, where white would vanish.
                addState(intArrayOf(android.R.attr.state_activated), oval(if (homeOnLight()) getColor(R.color.accent) else Color.parseColor("#F2F2F5")))
                addState(intArrayOf(android.R.attr.state_pressed), oval(pressed))
                addState(intArrayOf(), oval(surface))
            }
        }
    }

    /** Home app names etc.: always the readable contrast colour for the wallpaper (the clock may use a chosen colour). */
    private fun homeText(): Int = if (homeOnLight()) ClockTheme.AUTO_DARK else getColor(R.color.text)

    /** The colour the clock should use: the chosen one, or Auto = readable on the (dimmed) wallpaper. */
    private fun clockPrimary(): Int {
        val i = prefs.clockColor.coerceIn(ClockTheme.NAMES.indices)
        if (i != 0) return ClockTheme.COLORS[i]
        return if (homeOnLight()) ClockTheme.AUTO_DARK else ClockTheme.AUTO_LIGHT
    }

    /** Recolour the clock styles that draw straight on the wallpaper (tile/card styles keep their own look). */
    private fun applyClockColor() {
        val p = clockPrimary()
        val sec = ClockTheme.secondary(p)
        clockHour.setTextColor(p); clockClassic.setTextColor(p)
        clockMin.setTextColor(sec)
        minimalHour.setTextColor((p and 0xFFFFFF) or (0x48 shl 24)) // the big "ghost" hour behind the minutes
        minimalMin.setTextColor(p)
        circleTime.setTextColor(p); circleDate.setTextColor(sec); circleBattery.setTextColor(sec)
        dotFace.color = p
        lcdFace.color = p
        homeAlpha.setOnLight(homeOnLight())
        styleCornerButtons()
        hint.setTextColor(if (homeOnLight()) ClockTheme.AUTO_DARK else getColor(R.color.muted))
        val onWall = prefs.minimalWallpaper
        date.setTextColor(if (onWall) p else if (prefs.clockColor == 0) getColor(R.color.muted) else sec)
        // A soft shadow behind light text on a wallpaper (dark text on a light wallpaper doesn't need one).
        val light = ClockTheme.luminance(p and 0xFFFFFF) > 0.4f
        val shadow = onWall && light
        listOf<TextView>(date, clockHour, clockMin, clockClassic, minimalMin).forEach {
            if (shadow) it.setShadowLayer(dp(4f), 0f, dp(1f), Color.argb(150, 0, 0, 0)) else it.setShadowLayer(0f, 0f, 0f, 0)
        }
    }

    private val wallpaperColorsListener = android.app.WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and android.app.WallpaperManager.FLAG_SYSTEM != 0) runOnUiThread {
            wallRgbLoaded = false
            applyClockColor(); applyRootCover(); renderFavourites()
            if (isMinimal) restyleInfo() // chips share the bottom buttons' surface colour
        }
    }

    /** Home's own background (behind everything, including the status/nav bar strips). */
    private fun rootBase(uiId: String): Int = when {
        uiId != "minimal" -> Color.TRANSPARENT
        prefs.minimalWallpaper -> Color.argb(prefs.minimalWallpaperDim.coerceIn(0, 95) * 255 / 100, 0, 0, 0)
        else -> Color.BLACK
    }

    /** Colour of whatever full-screen layer is open (app list, settings, letter browse), or null. */
    private var drawerCover = Color.TRANSPARENT
    /** Full-screen layer from the active UI (e.g. iOS search), see [Shell.setCover]. */
    private var uiCover: Int? = null
    private var imeListener: ((Int) -> Unit)? = null

    override fun setCover(color: Int?) { uiCover = color; applyRootCover() }
    override fun setImeListener(listener: ((Int) -> Unit)?) { imeListener = listener }
    override fun hiddenChanged() = refresh()
    private var letterCover = Color.TRANSPARENT

    /**
     * Overlays live inside the system-bar padding, so their own background can't reach the status/nav bar strips.
     * Paint their colour on the root instead (it spans the whole window): no undimmed "safe area" bands.
     */
    private fun applyRootCover(uiId: String = ui.id) {
        val base = rootBase(uiId)
        val cover: Int? = when {
            settingsOpen -> SettingsScreen.BG
            letterPanel != null -> letterCover
            drawerOpen -> drawerCover
            clockMoving && uiId == "minimal" -> EDIT_COVER // edit mode: dim the wallpaper further
            else -> uiCover
        }
        root.setBackgroundColor(if (cover == null) base else over(cover, base))
        // Dark status/nav bar icons on a light home; light icons whenever a dark layer covers it.
        val lightBars = cover == null && uiId == "minimal" && prefs.minimalWallpaper &&
            ClockTheme.darkTextFor(wallpaperRgb(), prefs.minimalWallpaperDim)
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (lightBars) mask else 0, mask)
    }

    /** Alpha-composite [top] over [bottom]. */
    private fun over(top: Int, bottom: Int): Int {
        val at = Color.alpha(top) / 255f; val ab = Color.alpha(bottom) / 255f
        val ao = at + ab * (1 - at)
        if (ao <= 0f) return Color.TRANSPARENT
        fun ch(t: Int, b: Int) = ((t * at + b * ab * (1 - at)) / ao).toInt().coerceIn(0, 255)
        return Color.argb((ao * 255).toInt(), ch(Color.red(top), Color.red(bottom)), ch(Color.green(top), Color.green(bottom)), ch(Color.blue(top), Color.blue(bottom)))
    }

    // ---------- wallpaper ----------

    private var pendingWallpaper: android.net.Uri? = null

    /** Pick any photo (no storage permission needed: the Photo Picker grants just this one image). */
    private fun pickWallpaperPhoto() {
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"), // system Photo Picker: photos only, no permission
            REQ_WALLPAPER,
        )
    }

    private fun applyPickedWallpaper(uri: android.net.Uri) {
        pendingWallpaper = uri
        menu("Set wallpaper on", arrayOf("Home screen", "Lock screen", "Home and lock screens")) { which ->
            val target = pendingWallpaper ?: return@menu
            pendingWallpaper = null
            val flags = when (which) {
                0 -> android.app.WallpaperManager.FLAG_SYSTEM
                1 -> android.app.WallpaperManager.FLAG_LOCK
                else -> android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK
            }
            toast("Setting wallpaper…")
            Thread {
                val ok = try {
                    contentResolver.openInputStream(target)?.use {
                        android.app.WallpaperManager.getInstance(this).setStream(it, null, true, flags)
                    } != null
                } catch (e: Exception) {
                    false
                }
                runOnUiThread {
                    toast(if (ok) "Wallpaper set" else "Couldn't use that image")
                    // Plain black Minimal would hide a new home wallpaper: offer to show it.
                    if (ok && isMinimal && which != 1 && !prefs.minimalWallpaper) {
                        prefs.minimalWallpaper = true
                        applyWallpaperFor(ui)
                        toast("Wallpaper set · shown dimmed behind Minimal (change in Settings)")
                    }
                    refreshSettings()
                }
            }.start()
        }
    }

    /** The phone's own picker (Samsung Wallpaper & style, live wallpapers, built-in collections). */
    private fun openSystemWallpaperPicker() =
        safeStart(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Choose wallpaper"))


    /**
     * Two sliders (app size, spacing). Home re-renders live behind a lightly dimmed bottom sheet,
     * so the user sees the result while dragging. Auto-fit still keeps everything on screen.
     */
    /**
     * Clock style picker: a bottom sheet over the real home screen. Swipe (or ‹ ›, or tap a dot) and the
     * actual clock changes live behind it. Done keeps it, Cancel restores the previous style.
     */
    private fun clockStyleSheet() {
        val original = prefs.clockStyle.coerceIn(CLOCK_STYLES.indices)
        var current = original
        val order = PICKER_STYLES
        val pad = dp(20f).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(pad, dp(10f).toInt(), pad, dp(4f).toInt())
        }
        val name = TextView(this).apply {
            setTextColor(getColor(R.color.text)); textSize = 20f; gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        val hint = TextView(this).apply {
            text = "Swipe to try each style"; setTextColor(getColor(R.color.muted)); textSize = 13f; gravity = android.view.Gravity.CENTER
        }
        val dotsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER }
        var shapeRows: List<View> = emptyList()
        /** [i] is a position in [order] (the styles offered), wrapping round. */
        fun show(i: Int) {
            val pos = (i + order.size) % order.size
            current = order[pos]
            prefs.clockStyle = current
            applyStyle(); startClockTick()
            name.text = CLOCK_STYLES[current]
            shapeRows.forEach { it.visibility = if (current in SHAPED_STYLES) View.VISIBLE else View.GONE }
            for (d in 0 until dotsRow.childCount) {
                val dot = dotsRow.getChildAt(d)
                val sel = d == pos
                (dot.layoutParams as LinearLayout.LayoutParams).width = dp(if (sel) 22f else 8f).toInt()
                dot.background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(4f); setColor(if (sel) getColor(R.color.accent) else getColor(R.color.muted))
                }
                dot.requestLayout()
            }
        }
        order.indices.forEach { i ->
            dotsRow.addView(View(this).apply { setOnClickListener { show(i) } },
                LinearLayout.LayoutParams(dp(8f).toInt(), dp(8f).toInt()).apply { leftMargin = dp(4f).toInt(); rightMargin = dp(4f).toInt() })
        }
        fun arrow(t: String, d: Int) = TextView(this).apply {
            text = t; textSize = 30f; setTextColor(getColor(R.color.text)); gravity = android.view.Gravity.CENTER
            setOnClickListener { show(order.indexOf(current) + d) }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        row.addView(arrow("‹", -1), LinearLayout.LayoutParams(dp(56f).toInt(), dp(56f).toInt()))
        row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(arrow("›", 1), LinearLayout.LayoutParams(dp(56f).toInt(), dp(56f).toInt()))
        box.addView(row, LinearLayout.LayoutParams(-1, -2))
        box.addView(hint)
        box.addView(dotsRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16f).toInt(); bottomMargin = dp(6f).toInt() })
        val originalScale = prefs.clockScale
        val sizeLabel = TextView(this).apply {
            setTextColor(getColor(R.color.text)); textSize = 15f
            setPadding(dp(4f).toInt(), dp(14f).toInt(), 0, 0)
        }
        fun sizeText() { sizeLabel.text = "Clock size  ·  ${prefs.clockScale}%" }
        sizeText()
        val sizeBar = android.widget.SeekBar(this).apply {
            max = (CLOCK_SCALE_MAX - CLOCK_SCALE_MIN) / 5
            progress = (prefs.clockScale.coerceIn(CLOCK_SCALE_MIN, CLOCK_SCALE_MAX) - CLOCK_SCALE_MIN) / 5
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar, v: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    prefs.clockScale = CLOCK_SCALE_MIN + v * 5
                    sizeText(); fitHome() // live on home
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar) {}
            })
        }
        box.addView(sizeLabel, LinearLayout.LayoutParams(-1, -2))
        box.addView(sizeBar, LinearLayout.LayoutParams(-1, -2))
        // Colour: Auto (readable on the wallpaper) or a fixed colour; previews live on home.
        val originalColor = prefs.clockColor
        val colorLabel = TextView(this).apply {
            setTextColor(getColor(R.color.text)); textSize = 15f
            setPadding(dp(4f).toInt(), dp(14f).toInt(), 0, dp(8f).toInt())
        }
        val swatches = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        fun renderSwatches() {
            colorLabel.text = "Clock colour  ·  ${ClockTheme.NAMES[prefs.clockColor.coerceIn(ClockTheme.NAMES.indices)]}"
            for (i in 0 until swatches.childCount) {
                val v = swatches.getChildAt(i) as TextView
                val sel = i == prefs.clockColor
                v.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    if (i == 0) setColor(Color.argb(40, 255, 255, 255)) else setColor(ClockTheme.COLORS[i])
                    setStroke(dp(if (sel) 2.5f else 1f).toInt(), if (sel) getColor(R.color.accent) else Color.argb(70, 255, 255, 255))
                }
            }
        }
        ClockTheme.NAMES.indices.forEach { i ->
            swatches.addView(TextView(this).apply {
                text = if (i == 0) "A" else ""; gravity = android.view.Gravity.CENTER; textSize = 13f
                setTextColor(getColor(R.color.text))
                contentDescription = ClockTheme.NAMES[i]
                setOnClickListener { prefs.clockColor = i; applyClockColor(); renderSwatches() }
            }, LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt()).apply { rightMargin = dp(8f).toInt() })
        }
        renderSwatches()
        box.addView(colorLabel, LinearLayout.LayoutParams(-1, -2))
        box.addView(swatches, LinearLayout.LayoutParams(-1, -2))
        // Horizontal swipe anywhere on the sheet.
        val swipe = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null || abs(e2.x - e1.x) < dp(40f) || abs(vx) < abs(vy)) return false
                show(order.indexOf(current) + if (e2.x < e1.x) 1 else -1)
                return true
            }
        })
        box.setOnTouchListener { _, ev -> swipe.onTouchEvent(ev) }
        // Digits: thickness (font weight) and width (stretch); only for styles drawn with digits.
        val originalWeight = prefs.clockWeight
        val originalStretch = prefs.clockStretch
        fun slider(max: Int, value: Int, onChange: (Int) -> Unit) = android.widget.SeekBar(this).apply {
            this.max = max; progress = value
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar, v: Int, fromUser: Boolean) { if (fromUser) onChange(v) }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar) {}
            })
        }
        fun label() = TextView(this).apply { setTextColor(getColor(R.color.text)); textSize = 15f; setPadding(dp(4f).toInt(), dp(14f).toInt(), 0, 0) }
        val weightLabel = label()
        fun weightText() {
            val w = prefs.clockWeight
            weightLabel.text = "Thickness  ·  " + if (w == 0) "Style default" else WEIGHT_NAMES[(w / 100 - 1).coerceIn(WEIGHT_NAMES.indices)]
        }
        weightText()
        // 0 = the style's own weight, then Thin (100) … Black (900).
        val weightBar = slider(9, prefs.clockWeight / 100) { v -> prefs.clockWeight = v * 100; weightText(); applyStyle(); fitHome() }
        val stretchLabel = label()
        fun stretchText() { stretchLabel.text = "Width  ·  ${prefs.clockStretch}%" }
        stretchText()
        val stretchBar = slider((CLOCK_STRETCH_MAX - CLOCK_STRETCH_MIN) / 5, (prefs.clockStretch.coerceIn(CLOCK_STRETCH_MIN, CLOCK_STRETCH_MAX) - CLOCK_STRETCH_MIN) / 5) { v ->
            prefs.clockStretch = CLOCK_STRETCH_MIN + v * 5; stretchText(); applyClockShape(); fitHome()
        }
        shapeRows = listOf(weightLabel, weightBar, stretchLabel, stretchBar)
        val colorIndex = box.indexOfChild(colorLabel)
        shapeRows.forEachIndexed { k, v -> box.addView(v, colorIndex + k, LinearLayout.LayoutParams(-1, -2)) }
        show(order.indexOf(current).coerceAtLeast(0))
        val dialog = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Clock style")
            .setView(box)
            .setPositiveButton("Done") { _, _ ->
                if ((current == STYLE_MODERN || current == STYLE_WEATHER) && prefs.weatherCity == null) askCity()
            }
            .setNegativeButton("Cancel") { _, _ ->
                prefs.clockScale = originalScale; prefs.clockColor = originalColor
                prefs.clockWeight = originalWeight; prefs.clockStretch = originalStretch
                show(order.indexOf(original).coerceAtLeast(0)); applyClockColor(); fitHome()
            }
            .create()
        dialog.window?.apply {
            setGravity(android.view.Gravity.BOTTOM)
            setDimAmount(0.1f) // home stays visible: it IS the preview
        }
        dialog.show()
    }

    private fun homeAppsDialog() {
        val pad = dp(24f).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(8f).toInt(), pad, 0) }
        fun label() = TextView(this).apply { setTextColor(getColor(R.color.text)); textSize = 15f; setPadding(0, dp(14f).toInt(), 0, dp(4f).toInt()) }
        val sizeLabel = label()
        val sizeBar = android.widget.SeekBar(this).apply { max = HOME_SP_MAX - HOME_SP_MIN; progress = prefs.homeAppSp - HOME_SP_MIN }
        val gapLabel = label()
        val gapBar = android.widget.SeekBar(this).apply { max = SPACING.size - 1; progress = prefs.homeSpacing.coerceIn(SPACING.indices) }
        fun refreshLabels() {
            sizeLabel.text = "App size  ·  ${prefs.homeAppSp}"
            gapLabel.text = "Spacing  ·  ${SPACING_NAMES[prefs.homeSpacing.coerceIn(SPACING.indices)]}"
        }
        refreshLabels()
        val listener = object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (bar === sizeBar) prefs.homeAppSp = HOME_SP_MIN + p else prefs.homeSpacing = p
                refreshLabels()
                renderFavourites() // live preview (also re-runs auto-fit)
            }
            override fun onStartTrackingTouch(bar: android.widget.SeekBar) {}
            override fun onStopTrackingTouch(bar: android.widget.SeekBar) {}
        }
        sizeBar.setOnSeekBarChangeListener(listener)
        gapBar.setOnSeekBarChangeListener(listener)
        box.addView(sizeLabel); box.addView(sizeBar); box.addView(gapLabel); box.addView(gapBar)
        val dialog = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Home apps")
            .setView(box)
            .setPositiveButton("Done", null)
            .setNeutralButton("Reset") { _, _ ->
                prefs.homeAppSp = HOME_SP_DEFAULT
                prefs.homeSpacing = SPACING_DEFAULT
                renderFavourites()
            }
            .create()
        dialog.window?.apply {
            setGravity(android.view.Gravity.BOTTOM)
            setDimAmount(0.15f) // keep home visible for the live preview
        }
        dialog.show()
    }

    private fun lockSetup() {
        if (LockService.isEnabled) toast("Double-tap empty space on home to lock")
        else lockScreen() // shows the setup explanation
    }

    private fun toggleScreenTime() {
        val on = !prefs.showScreenTime
        prefs.showScreenTime = on
        if (on && !HomeInfo.hasUsageAccess(this)) {
            explainAccess(
                "Allow usage access?",
                "Screen time on home reads today's app-usage totals from Android. They stay on this phone and are never sent anywhere.",
                onAllow = { safeStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", packageName, null))) },
                onDecline = { prefs.showScreenTime = false; updateInfo(); refreshSettings() },
            )
        }
        updateInfo()
    }

    /** Swipe left/right: the default (Phone / Camera), nothing, or any app. */
    private fun pickSwipe(left: Boolean) {
        val title = if (left) "Swipe left opens" else "Swipe right opens"
        val hidden = prefs.hidden
        val choices = apps.filter { it.key !in hidden }
        val labels = arrayOf(if (left) "Phone (default)" else "Camera (default)", "Nothing") + choices.map { it.label }
        pickFrom(title, labels) { which ->
            val v = when (which) { 0 -> null; 1 -> SWIPE_NONE; else -> choices[which - 2].key }
            if (left) prefs.swipeLeft = v else prefs.swipeRight = v
            refreshSettings()
        }
    }

    /** Full-screen grid to pick the apps on home (offered while home has none). Back / Home close it unsaved. */
    private var favPicker: View? = null

    private fun pickFavourites() {
        closeFavPicker()
        val hidden = prefs.hidden
        val choices = apps.filter { it.key !in hidden }.sortedBy { it.label.lowercase() }
        val page = AppGridPicker.build(
            this, { dp(it).toInt() }, "Apps on home", choices,
            initial = prefs.favourites,
            icon = { icons.getOriginal(it) },
            max = MAX_FAVOURITES,
            onLimit = { toast("Up to $MAX_FAVOURITES apps on home") },
            onCancel = { closeFavPicker() },
        ) { keys -> closeFavPicker(); setFavourites(keys) }
        (root as FrameLayout).addView(page, FrameLayout.LayoutParams(-1, -1))
        favPicker = page
    }

    private fun closeFavPicker(): Boolean {
        val p = favPicker ?: return false
        window.insetsController?.hide(WindowInsets.Type.ime())
        (root as FrameLayout).removeView(p)
        favPicker = null
        return true
    }

    override fun pickApp(title: String, onPick: (String?) -> Unit) {
        val hidden = prefs.hidden
        val choices = apps.filter { it.key !in hidden } // hidden apps are never offered (or shown) outside the PIN
        val labels = arrayOf("Nothing") + choices.map { it.label }
        pickFrom(title, labels) { which -> onPick(if (which == 0) null else choices[which - 1].key) }
    }

    /**
     * Secret 3-second hold on [v]: a normal tap still does its usual job; moving (scrolling) cancels.
     * Fires [onHold] with a small buzz once [HOLD_MS] pass.
     */
    private fun secretHold(v: View, onHold: () -> Unit) {
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var fired = false
        val fire = Runnable { fired = true; v.isPressed = false; v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); onHold() }
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; fired = false; view.isPressed = true; view.postDelayed(fire, HOLD_MS) }
                MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(ev.x - downX) > slop || kotlin.math.abs(ev.y - downY) > slop) { view.removeCallbacks(fire); view.isPressed = false }
                MotionEvent.ACTION_UP -> { view.removeCallbacks(fire); if (view.isPressed && !fired) view.performClick(); view.isPressed = false }
                MotionEvent.ACTION_CANCEL -> { view.removeCallbacks(fire); view.isPressed = false }
            }
            true
        }
    }

    /** Hidden apps (after the PIN): tap opens, long-press offers Unhide / App info. */
    private fun hiddenAppsSheet() {
        val hidden = prefs.hidden
        val list = apps.filter { it.key in hidden }.sortedBy { it.label.lowercase() }
        val dialog = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8f).toInt(), 0, dp(8f).toInt()) }
        column.addView(TextView(this).apply {
            text = "Hidden"; setTextColor(Color.WHITE); textSize = 20f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(dp(20f).toInt(), dp(12f).toInt(), dp(20f).toInt(), dp(8f).toInt())
        })
        if (list.isEmpty()) column.addView(TextView(this).apply {
            text = "No hidden apps.\nLong-press an app to hide it."
            setTextColor(Color.argb(190, 255, 255, 255)); textSize = 15f; gravity = android.view.Gravity.CENTER
            setPadding(dp(20f).toInt(), dp(20f).toInt(), dp(20f).toInt(), dp(24f).toInt())
        })
        list.forEach { a ->
            column.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(20f).toInt(), dp(10f).toInt(), dp(20f).toInt(), dp(10f).toInt())
                val tv = TypedValue(); theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); setBackgroundResource(tv.resourceId)
                addView(android.widget.ImageView(this@MainActivity).apply { setImageDrawable(icons.getOriginal(a)) }, LinearLayout.LayoutParams(dp(40f).toInt(), dp(40f).toInt()))
                addView(TextView(this@MainActivity).apply {
                    text = a.label; setTextColor(Color.WHITE); textSize = 17f; setPadding(dp(16f).toInt(), 0, 0, 0)
                    isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener { dialog.dismiss(); launch(a) }
                setOnLongClickListener {
                    menu(a.label, arrayOf("Unhide", "App info", "Uninstall")) { w ->
                        when (w) {
                            0 -> { prefs.hidden = prefs.hidden - a.key; dialog.dismiss(); refresh(); toast("${a.label} is visible again") }
                            1 -> launcherApps.startAppDetailsActivity(a.component, a.user, null, null)
                            2 -> { dialog.dismiss(); uninstall(a) }
                        }
                    }
                    true
                }
            })
        }
        dialog.setContentView(android.widget.ScrollView(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(24f); setColor(Color.parseColor("#1C1C22")) }
            addView(column)
        })
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dialog.show()
    }

    override fun menu(title: String, items: Array<String>, onPick: (Int) -> Unit): android.app.Dialog =
        ActionSheet.show(this, title, items, onPick = onPick)

    override fun pickFrom(title: String, items: Array<String>, onPick: (Int) -> Unit): android.app.Dialog =
        ActionSheet.show(this, title, items, plain = true, onPick = onPick)

    private fun setFavourites(keys: List<String>) {
        prefs.favourites = keys
        renderFavourites()
    }

    private fun appInfo(app: AppEntry) =
        launcherApps.startAppDetailsActivity(app.component, app.user, null, null)

    override fun uninstall(app: AppEntry) {
        if (!app.isMainUser) { appInfo(app); return }
        safeStart(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.component.packageName, null)))
    }

    // ---------- system ----------

    /** Opens the notification shade. Same hidden-API call Niagara/Olauncher use; needs EXPAND_STATUS_BAR. */
    @SuppressLint("WrongConstant", "PrivateApi")
    override fun expandNotifications() {
        try {
            val service = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(service)
        } catch (t: Throwable) {
            toast("Can't open notifications")
        }
    }

    private fun safeStart(intent: Intent) {
        try { startActivity(intent) } catch (e: Exception) { toast("Not available") }
    }

    override fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    override fun openAppList() = openDrawer()

    override fun openSearch() {
        openDrawer(searchMode = true) // always with the search bar, even when "auto keyboard" is off
        search.requestFocus()
        window.insetsController?.show(WindowInsets.Type.ime())
    }


    /**
     * Minimal = the original home screen. Its views and logic stay in MainActivity (moving ~1,000 lines
     * risked changing behaviour); this adapter exposes it as a HomeUi so the shell can swap it out.
     */
    private inner class MinimalAdapter : HomeUi {
        override val id = "minimal"
        override fun attach(container: FrameLayout) {
            home.visibility = View.VISIBLE
            applyHomeAlpha()
            applyStyle(); renderFavourites(); renderWidgets(); applyCornerButtons(); updateInfo(); updateWeather()
            if (resumed) startClockTick()
            if (prefs.widgets.isNotEmpty()) try { widgetHost.startListening() } catch (e: Exception) {}
        }
        override fun detach() {
            stopClockTick()
            try { cameraManager.unregisterTorchCallback(torchCallback) } catch (e: Exception) {}
            home.visibility = View.GONE
            homeAlpha.visibility = View.GONE
            closeLetterPanel()
            btnLeft.visibility = View.GONE
            btnRight.visibility = View.GONE
        }
        override fun settingsRows(): List<SettingRow> = minimalSettingsRows()
    }

    // ---------- list adapter: A–Z apps, or search results ----------

    private inner class RowAdapter : BaseAdapter(), SectionIndexer {
        private var all: List<AppEntry> = emptyList()
        private var rows: List<Row> = emptyList()
        private var query = ""
        private var sections: Array<String> = emptyArray()
        private var sectionStart: IntArray = IntArray(0)
        var counts: Map<String, Int> = emptyMap()

        fun setApps(a: List<AppEntry>) { all = a; apply() }
        fun filter(q: String) { query = q.trim(); apply() }
        fun first(): Row? = rows.firstOrNull { it !is Row.Header && it !is Row.GridRow && it !is Row.Recent }
        fun reload() = apply()

        private fun apply() {
            val names = ArrayList<String>()
            val starts = ArrayList<Int>()
            rows = if (query.isEmpty()) {
                // A–Z list with a letter heading before each group.
                val out = ArrayList<Row>(all.size + 30)
                recentApps().takeIf { it.isNotEmpty() }?.let { out += Row.Recent(it) }
                all.forEach { app ->
                    val c = app.label.firstOrNull()?.uppercaseChar() ?: '#'
                    val letter = if (c.isLetter()) c.toString() else "#"
                    if (names.lastOrNull() != letter) { names += letter; starts += out.size; out += Row.Header(letter) }
                    out += Row.App(app)
                }
                val cols = prefs.drawerGrid
                if (cols > 0) {
                    // Grid: pack each letter's apps into rows of `cols`; headings stay so the A–Z bar still works.
                    val grid = ArrayList<Row>(out.size / cols + 30)
                    starts.clear()
                    var pending = ArrayList<AppEntry>()
                    fun flush() { if (pending.isNotEmpty()) { grid += Row.GridRow(pending); pending = ArrayList() } }
                    for (r in out) when (r) {
                        is Row.Header -> { flush(); starts += grid.size; grid += r }
                        is Row.App -> { pending += r.app; if (pending.size == cols) flush() }
                        is Row.Recent -> grid += r
                        else -> {}
                    }
                    flush()
                    grid
                } else {
                    out
                }
            } else {
                searchRows(query)
            }
            sections = names.toTypedArray()
            sectionStart = starts.toIntArray()
            notifyDataSetChanged()
            alphabet.letters = names
            alphabet.visibility = if (query.isEmpty()) View.VISIBLE else View.GONE
        }

        /** Calculator first, then apps (best match, then most used), settings, contacts, web search. */
        private fun searchRows(raw: String): List<Row> {
            val q = raw.lowercase()
            val apps = all.mapNotNull { a ->
                val l = a.label.lowercase()
                val tier = when {
                    l.startsWith(q) -> 0
                    l.split(' ', '-', '.').any { it.startsWith(q) } -> 1
                    l.contains(q) || initials(a.label).startsWith(q) -> 2
                    else -> -1
                }
                if (tier < 0) null else Triple(a, tier, counts[a.key] ?: 0)
            }.sortedWith(compareBy<Triple<AppEntry, Int, Int>> { it.second }.thenByDescending { it.third })
            return buildList {
                Calculator.evaluate(raw)?.let { add(Row.Calc(it)) }
                apps.forEach { add(Row.App(it.first)) }
                // After the apps, so "Go" still opens an app; only for clear launcher words.
                val ql = raw.trim().lowercase()
                if (ql.length >= 4 && listOf("launcher", "aumvex", "aumverse").any { it.startsWith(ql) || ql.contains(it) }) add(Row.LauncherSettings)
                addAll(SettingShortcuts.match(this@MainActivity, raw))
                if (prefs.contactsInSearch) addAll(ContactSearch.find(this@MainActivity, raw))
                if (raw.trim().length >= 2) add(Row.SettingsSearch(raw.trim()))
                add(Row.Web(raw))
            }
        }

        private fun initials(label: String) =
            label.split(' ', '-', '.').filter { it.isNotEmpty() }.joinToString("") { it.first().lowercase() }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 4
        override fun getItemViewType(position: Int) = when (rows[position]) {
            is Row.Header -> 1
            is Row.GridRow -> 2
            is Row.Recent -> 3
            else -> 0
        }
        override fun isEnabled(position: Int) = rows[position] !is Row.Header && rows[position] !is Row.Recent
        override fun areAllItemsEnabled() = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row0 = rows[position]
            if (row0 is Row.GridRow) return gridRowView(row0, convertView as? LinearLayout, parent)
            if (row0 is Row.Recent) return recentRowView(row0)
            if (row0 is Row.Header) {
                val h = (convertView as? TextView) ?: TextView(this@MainActivity).apply {
                    setTextColor(getColor(R.color.accent))
                    textSize = 13f
                    letterSpacing = 0.12f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(0, dp(18f).toInt(), 0, dp(4f).toInt())
                }
                h.text = row0.letter
                return h
            }
            val tv = (convertView as? TextView)
                ?: layoutInflater.inflate(R.layout.item_app, parent, false) as TextView
            tv.typeface = family()
            val listSp = LIST_SIZES[prefs.textSize.coerceIn(LIST_SIZES.indices)]
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, listSp)
            setIcon(tv, (rows[position] as? Row.App)?.app, listSp)
            val muted = getColor(R.color.muted)
            when (val row = rows[position]) {
                is Row.App -> { tv.text = row.app.label; tv.setTextColor(getColor(R.color.text)) }
                is Row.Calc -> { tv.text = "= ${row.value}"; tv.setTextColor(getColor(R.color.text)) }
                is Row.Setting -> { tv.text = "Settings › ${row.label}"; tv.setTextColor(muted) }
                is Row.Contact -> { tv.text = "Contact › ${row.name}"; tv.setTextColor(muted) }
                is Row.Web -> { tv.text = "Search web for “${row.query}”"; tv.setTextColor(muted) }
                is Row.SettingsSearch -> { tv.text = "Search in Settings for “${row.query}”"; tv.setTextColor(muted) }
                is Row.LauncherSettings -> { tv.text = "AumVex settings"; tv.setTextColor(getColor(R.color.text)) }
                is Row.Header, is Row.GridRow, is Row.Recent -> {}
            }
            return tv
        }

        /** "Recent" strip: heading + up to 5 recently opened apps (icon above name), filling the list's top space. */
        private fun recentRowView(row: Row.Recent): View {
            val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(6f).toInt()) }
            box.addView(TextView(this@MainActivity).apply {
                text = "RECENT"; setTextColor(getColor(R.color.accent)); textSize = 13f; letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(6f).toInt(), 0, dp(6f).toInt())
            })
            val strip = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until RECENT_SHOWN) {
                val app = row.apps.getOrNull(i)
                val cell = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                    setPadding(dp(2f).toInt(), dp(6f).toInt(), dp(2f).toInt(), dp(6f).toInt())
                    if (app != null) {
                        val tv = TypedValue()
                        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                        setBackgroundResource(tv.resourceId)
                        addView(android.widget.ImageView(this@MainActivity).apply {
                            setImageDrawable(if (prefs.iconMode == 1) icons.get(app) else icons.getOriginal(app))
                        }, LinearLayout.LayoutParams(dp(46f).toInt(), dp(46f).toInt()))
                        addView(TextView(this@MainActivity).apply {
                            text = app.label; setTextColor(getColor(R.color.text)); textSize = 12f; typeface = family()
                            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = android.view.Gravity.CENTER
                            setPadding(0, dp(5f).toInt(), 0, 0)
                        }, LinearLayout.LayoutParams(-1, -2))
                        setOnClickListener { launch(app) }
                        setOnLongClickListener { appMenu(app); true }
                    }
                }
                strip.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            box.addView(strip, LinearLayout.LayoutParams(-1, -2))
            return box
        }

        /** Grid row: equal-width cells (icon above a short label). Cells keep their own tap/long-press. */
        private fun gridRowView(row: Row.GridRow, reuse: LinearLayout?, parent: ViewGroup): View {
            val cols = prefs.drawerGrid.coerceAtLeast(1)
            val box = reuse?.takeIf { it.childCount == cols } ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6f).toInt(), 0, dp(6f).toInt())
                repeat(cols) {
                    val cell = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                        setPadding(dp(2f).toInt(), dp(8f).toInt(), dp(2f).toInt(), dp(8f).toInt())
                        val tv = TypedValue()
                        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                        setBackgroundResource(tv.resourceId)
                        addView(android.widget.ImageView(this@MainActivity), LinearLayout.LayoutParams(dp(52f).toInt(), dp(52f).toInt()))
                        addView(TextView(this@MainActivity).apply {
                            setTextColor(getColor(R.color.text))
                            textSize = 12f
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            gravity = android.view.Gravity.CENTER
                            setPadding(0, dp(6f).toInt(), 0, 0)
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    }
                    addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
            }
            for (i in 0 until cols) {
                val cell = box.getChildAt(i) as LinearLayout
                val app = row.apps.getOrNull(i)
                if (app == null) { cell.visibility = View.INVISIBLE; cell.setOnClickListener(null); cell.setOnLongClickListener(null); continue }
                cell.visibility = View.VISIBLE
                val src = if (prefs.iconMode == 1) icons.get(app) else icons.getOriginal(app)
                (cell.getChildAt(0) as android.widget.ImageView).setImageDrawable(src)
                (cell.getChildAt(1) as TextView).apply { text = app.label; typeface = family() }
                cell.setOnClickListener { launch(app) }
                cell.setOnLongClickListener { appMenu(app); true }
            }
            return box
        }

        override fun getSections(): Array<Any> = arrayOf<Any>(*sections)
        override fun getPositionForSection(section: Int) =
            if (sectionStart.isEmpty()) 0 else sectionStart[section.coerceIn(0, sectionStart.size - 1)]
        override fun getSectionForPosition(position: Int) =
            sectionStart.indexOfLast { it <= position }.coerceAtLeast(0)
    }

    private companion object {
        const val MAX_FAVOURITES = 12
        /** Real backups are a few KB; anything this big isn't one (and could run the launcher out of memory). */
        const val MAX_BACKUP_BYTES = 1024 * 1024
        /** Extra dim over Minimal home while editing the layout. */
        val EDIT_COVER = Color.argb(130, 0, 0, 0)
        /** Clock's default distance below the top of Minimal home (until the user moves it). */
        const val CLOCK_DEFAULT_TOP_DP = 48f
        /** Saved clock top meaning "the layout's own position" (the pre-1.2.2 default, kept for upgrading users). */
        const val CLOCK_TOP_LAYOUT = -2
        /** Stored for a home swipe set to "Nothing" (null means the default action). */
        const val SWIPE_NONE = "none"
        const val RECENT_SHOWN = 5
        const val WIDGET_HOST_ID = 7301
        const val REQ_BIND = 1
        const val REQ_CONFIG = 2
        const val REQ_EXPORT = 3
        const val REQ_HOME_ROLE = 7399
        const val REQ_IMPORT = 4
        const val REQ_CONTACTS = 5
        const val REQ_WALLPAPER = 6
        /** Widget's own settings for an existing widget: nothing to do with the result (the widget updates itself). */
        const val REQ_RECONFIG = 9
        const val DIALOG_THEME = android.R.style.Theme_DeviceDefault_Dialog_Alert
        const val DALTONIZER_ENABLED = "accessibility_display_daltonizer_enabled"
        const val DALTONIZER = "accessibility_display_daltonizer"
        val DOT_COLOR = Color.parseColor("#C9A86A")

        val UI_STYLES = arrayOf("minimal", "ios")
        val UI_STYLE_NAMES = arrayOf("Minimal", "iOS")
        val CLOCK_STYLES = arrayOf(
            "Stacked", "Classic", "Words", "Modern (One UI)", "Flip", "Minimal", "Circle (battery)", "Weather & Clock",
            "Analog + date", "Dot matrix", "Digital LCD",
        )
        const val STYLE_STACKED = 0
        const val STYLE_CLASSIC = 1
        /** Retired "Words" style: its saved index now opens as Stacked (see Prefs.clockStyle). */
        const val STYLE_WORDS = 2
        const val STYLE_MODERN = 3
        const val STYLE_FLIP = 4
        const val STYLE_MINIMAL = 5
        const val STYLE_CIRCLE = 6
        const val STYLE_WEATHER = 7
        const val STYLE_ANALOG = 8
        const val STYLE_DOTS = 9
        const val STYLE_LCD = 10
        /** Styles that redraw on the minute tick (the rest are TextClocks). */
        val TICK_STYLES = setOf(STYLE_ANALOG, STYLE_DOTS, STYLE_LCD)
        /** Styles offered in the clock sheet (Words is no longer offered; its saved index maps to Stacked). */
        val PICKER_STYLES = CLOCK_STYLES.indices.filter { it != STYLE_WORDS }
        /** Styles drawn with digits, so Thickness and Width apply. */
        val SHAPED_STYLES = setOf(STYLE_STACKED, STYLE_CLASSIC, STYLE_MODERN, STYLE_FLIP, STYLE_MINIMAL, STYLE_CIRCLE, STYLE_WEATHER, STYLE_LCD)
        val WEIGHT_NAMES = arrayOf("Thin", "Extra light", "Light", "Regular", "Medium", "Semi-bold", "Bold", "Extra bold", "Black")
        const val CLOCK_STRETCH_MIN = 70
        const val CLOCK_STRETCH_MAX = 150
        const val CLOCK_SCALE_MIN = 60
        const val CLOCK_SCALE_MAX = 140
        const val WEATHER_TTL_MS = 60 * 60 * 1000L
        val FONT_NAMES = arrayOf("Default", "Light", "Condensed", "Serif", "Mono")
        val FONT_FAMILIES = arrayOf("sans-serif", "sans-serif-light", "sans-serif-condensed", "serif", "monospace")
        val SIZE_NAMES = arrayOf("Small", "Medium", "Large", "Extra large")
        val ICON_MODES = arrayOf("Off", "White", "Original (colour)")
        val FAV_SIZES = floatArrayOf(22f, 26f, 30f, 34f)
        /** Home spacing multipliers (index 3 = default). */
        val SPACING = floatArrayOf(0.35f, 0.55f, 0.75f, 1.0f, 1.25f, 1.5f, 1.8f, 2.2f, 2.6f)
        val SPACING_NAMES = arrayOf("Tightest", "Tight", "Compact", "Normal", "Relaxed", "Airy", "Spacious", "Very spacious", "Maximum")
        const val HOME_SP_MIN = 16
        const val HOME_SP_MAX = 40
        const val HOME_SP_DEFAULT = 26
        const val SPACING_DEFAULT = 3
        val LIST_SIZES = floatArrayOf(17f, 20f, 23f, 26f)
    }
}
