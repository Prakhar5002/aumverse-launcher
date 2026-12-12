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
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SectionIndexer
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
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
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var repo: AppRepo
    private lateinit var launcherApps: LauncherApps
    private lateinit var widgetManager: AppWidgetManager
    private lateinit var widgetHost: AppWidgetHost
    private lateinit var icons: IconCache

    private lateinit var home: View
    private lateinit var drawer: View
    private lateinit var clockBox: View
    private lateinit var clockHour: TextClock
    private lateinit var clockMin: TextClock
    private lateinit var clockClassic: TextClock
    private lateinit var clockWords: TextView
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
    private lateinit var alphabet: AlphabetBar
    private lateinit var gestures: GestureDetector

    private val adapter = RowAdapter()
    private val main = Handler(Looper.getMainLooper())
    private var apps: List<AppEntry> = emptyList()
    private var appsDirty = true
    private var resumed = false
    private var drawerOpen = false
    private var touchOnWidget = false
    private var pendingWidgetId = -1
    private var infoSeq = 0
    /**
     * A launcher must never let Back leave home: the system would push this task to the background and
     * show whatever home task is behind it (e.g. One UI Home). Back only closes the app list; on home it does nothing.
     */
    private val backCallback = OnBackInvokedCallback { if (drawerOpen) closeDrawer() }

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
        repo = AppRepo(this)
        launcherApps = getSystemService(LauncherApps::class.java)
        widgetManager = AppWidgetManager.getInstance(this)
        widgetHost = AppWidgetHost(applicationContext, WIDGET_HOST_ID)
        icons = IconCache(this, getColor(R.color.text))

        val root = findViewById<View>(R.id.root)
        home = findViewById(R.id.home)
        drawer = findViewById(R.id.drawer)
        clockBox = findViewById(R.id.clockBox)
        clockHour = findViewById(R.id.clockHour)
        clockMin = findViewById(R.id.clockMin)
        clockClassic = findViewById(R.id.clockClassic)
        clockWords = findViewById(R.id.clockWords)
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
        alphabet.onPick = { i ->
            window.insetsController?.hide(WindowInsets.Type.ime()) // more room while browsing by letter
            list.setSelection(adapter.getPositionForSection(i))
        }

        // Edge-to-edge (enforced on Android 15): pad for status bar, nav bar and keyboard.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        }

        clockBox.setOnClickListener { safeStart(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        clockBox.setOnLongClickListener { settingsMenu(); true } // settings even when home has no empty space
        date.setOnClickListener {
            safeStart(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))
        }
        home.setOnLongClickListener { settingsMenu(); true }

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
            override fun afterTextChanged(s: Editable?) = adapter.filter(s?.toString().orEmpty())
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
                if (dy < 0) openDrawer() else expandNotifications()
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
        if (prefs.widgets.isNotEmpty()) widgetHost.startListening() // widgets update only while visible
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (appsDirty) refresh() else renderFavourites()
        updateInfo()
        updateWeather()
        startWordClock()
        applyCornerButtons()
        NotificationDots.onChange = { renderFavourites() }
    }

    override fun onPause() {
        resumed = false
        stopWordClock()
        try { cameraManager.unregisterTorchCallback(torchCallback) } catch (e: Exception) {}
        NotificationDots.onChange = null
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        try { widgetHost.stopListening() } catch (e: Exception) {}
        closeDrawer() // come back to a clean home screen
    }

    @Deprecated("Legacy back path; kept so Back can never finish the launcher on any device")
    @Suppress("DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() {
        if (drawerOpen) closeDrawer() // never call super: that would finish/move the home task
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        closeDrawer() // Home pressed while the list is open
    }

    override fun onDestroy() {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
        launcherApps.unregisterCallback(packageCallback)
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
        val hidden = prefs.hidden
        adapter.setApps(apps.filter { it.key !in hidden })
        renderFavourites()
    }

    private fun byKey(key: String?) = if (key == null) null else apps.firstOrNull { it.key == key }

    // ---------- look ----------

    private fun family() = Typeface.create(FONT_FAMILIES[prefs.font.coerceIn(FONT_FAMILIES.indices)], Typeface.NORMAL)

    private fun applyStyle() {
        val f = prefs.font
        val clockFace = if (f <= 1) Typeface.create("sans-serif-thin", Typeface.NORMAL) else family()
        clockHour.typeface = clockFace
        clockMin.typeface = clockFace
        clockClassic.typeface = clockFace
        clockWords.typeface = if (f <= 1) Typeface.create("sans-serif-light", Typeface.NORMAL) else family()
        val style = prefs.clockStyle
        fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        show(clockHour, style == STYLE_STACKED)
        show(clockMin, style == STYLE_STACKED)
        show(clockClassic, style == STYLE_CLASSIC)
        show(clockWords, style == STYLE_WORDS)
        show(card, style == STYLE_MODERN || style == STYLE_WEATHER)
        show(flipBox, style == STYLE_FLIP)
        show(minimalBox, style == STYLE_MINIMAL)
        show(circleBox, style == STYLE_CIRCLE)
        // Card and circle styles carry their own date; the others use the accent line + date row below.
        val ownDate = style == STYLE_MODERN || style == STYLE_WEATHER || style == STYLE_CIRCLE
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
        updateWordClock()
        updateWeather()
        updateInfo()
        date.typeface = family()
        info.typeface = family()
        hint.typeface = family()
        search.typeface = family()
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, LIST_SIZES[prefs.textSize.coerceIn(LIST_SIZES.indices)])
        adapter.notifyDataSetChanged()
        renderFavourites()
    }

    private fun renderFavourites() {
        favBox.removeAllViews()
        // Home holds at most MAX_FAVOURITES; older saves with more are trimmed once (first ones kept).
        if (prefs.favourites.size > MAX_FAVOURITES) prefs.favourites = prefs.favourites.take(MAX_FAVOURITES)
        val favs = prefs.favourites.mapNotNull { byKey(it) }
        val dots = if (prefs.notificationDots) NotificationDots.packages else emptySet()
        val size = prefs.homeAppSp.toFloat()
        val tf = family()
        favs.forEachIndexed { index, app ->
            val tv = TextView(this).apply {
                text = if (app.component.packageName in dots) withDot(app.label) else app.label
                typeface = tf
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                setTextColor(getColor(R.color.text))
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
        clockHour.setTextSize(TypedValue.COMPLEX_UNIT_SP, f.clockSp)
        clockMin.setTextSize(TypedValue.COMPLEX_UNIT_SP, f.clockSp)
        (clockMin.layoutParams as LinearLayout.LayoutParams).topMargin = -dp(18f * f.clockSp / 112f).toInt()
        clockClassic.setTextSize(TypedValue.COMPLEX_UNIT_SP, f.clockSp * 0.75f)
        clockWords.setTextSize(TypedValue.COMPLEX_UNIT_SP, f.clockSp * 0.46f)
        // New styles scale with the same factor.
        val k = f.clockSp / 112f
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
        val favSp = prefs.homeAppSp * f.favScale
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
        val scale = if (mode == 2) 1.3f else 1.05f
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

    private fun showInfo(parts: List<String>) {
        info.text = parts.joinToString("  ·  ")
        info.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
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
        SEARCH("search", "AumVerse search (apps, contacts, web)", R.drawable.ic_search),
        CAMERA("camera", "Camera", R.drawable.ic_camera),
        LOCK("lock", "Lock screen", R.drawable.ic_lock),
        ASSISTANT("assistant", "Google Assistant / Gemini", R.drawable.ic_mic),
        APP("app", "An app…", 0);

        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
    }

    private fun leftAction() = prefs.cornerLeft ?: CornerAction.PHONE.id
    private fun rightAction() = prefs.cornerRight ?: CornerAction.QUICK.id

    private fun applyCornerButtons() {
        val left = leftAction()
        val right = rightAction()
        setupCorner(btnLeft, left)
        setupCorner(btnRight, right)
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
    }

    private fun setupCorner(btn: android.widget.ImageButton, id: String) {
        val action = if (id.startsWith("app:")) CornerAction.APP else CornerAction.of(id) ?: CornerAction.NONE
        btn.visibility = if (action == CornerAction.NONE || drawerOpen) View.GONE else View.VISIBLE
        btn.setPadding(dp(15f).toInt(), dp(15f).toInt(), dp(15f).toInt(), dp(15f).toInt())
        if (action == CornerAction.APP) {
            val app = byKey(id.removePrefix("app:"))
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
            CornerAction.SEARCH -> { openDrawer(); search.requestFocus(); window.insetsController?.show(WindowInsets.Type.ime()) }
            CornerAction.CAMERA -> safeStart(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            CornerAction.LOCK -> lockScreen()
            CornerAction.ASSISTANT -> safeStart(Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            else -> {}
        }
    }

    private fun pickCorner(left: Boolean) {
        val all = CornerAction.entries
        val current = if (left) leftAction() else rightAction()
        val labels = all.map { a ->
            val on = if (a == CornerAction.APP) current.startsWith("app:") else a.id == current
            (if (on) "✓  " else "     ") + a.label
        }.toTypedArray()
        menu(if (left) "Bottom-left button" else "Bottom-right button", labels) { which ->
            val a = all[which]
            if (a == CornerAction.APP) {
                pickApp("Button opens") { key ->
                    val v = if (key == null) CornerAction.NONE.id else "app:$key"
                    if (left) prefs.cornerLeft = v else prefs.cornerRight = v
                    applyCornerButtons()
                }
            } else {
                if (left) prefs.cornerLeft = a.id else prefs.cornerRight = a.id
                applyCornerButtons()
                if (a == CornerAction.DND && !dndAccess()) askDndAccess()
                if (a == CornerAction.LOCK && !LockService.isEnabled) lockScreen()
            }
        }
    }

    private fun cornerLabel(id: String): String =
        if (id.startsWith("app:")) byKey(id.removePrefix("app:"))?.label ?: "App" else CornerAction.of(id)?.label?.substringBefore(" (") ?: "None"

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
        toast("Allow Do Not Disturb access for AumVerse Launcher")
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

    // --- Finder: Samsung's on-device search; falls back to AumVerse search elsewhere ---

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

    private fun pickClockStyle(style: Int) {
        prefs.clockStyle = style
        applyStyle()
        startWordClock()
        if ((style == STYLE_MODERN || style == STYLE_WEATHER) && prefs.weatherCity == null) askCity()
    }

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

    /** Minute tick only while home is visible and the Words style is on; the other styles use TextClock. */
    private var tickRegistered = false
    private val tickReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) = updateWordClock()
    }

    private fun startWordClock() {
        if (prefs.clockStyle != 2 || !resumed || tickRegistered) { if (prefs.clockStyle != 2) stopWordClock(); return }
        registerReceiver(tickReceiver, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        tickRegistered = true
        updateWordClock()
    }

    private fun stopWordClock() {
        if (!tickRegistered) return
        unregisterReceiver(tickReceiver)
        tickRegistered = false
    }

    private fun updateWordClock() {
        if (prefs.clockStyle != 2) return
        val now = java.util.Calendar.getInstance()
        clockWords.text = WordClock.format(
            now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE),
            android.text.format.DateFormat.is24HourFormat(this),
        )
    }

    private val defaultSelector by lazy { list.selector }

    /** Grid rows mustn't get the whole-row press highlight; cells show their own ripple. */
    private fun applyListLayout() {
        list.selector = if (prefs.drawerGrid > 0) android.graphics.drawable.ColorDrawable(Color.TRANSPARENT) else defaultSelector
        adapter.reload()
    }

    // ---------- drawer ----------

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        adapter.counts = prefs.allCounts()
        search.setText("")
        list.setSelection(0)
        drawer.visibility = View.VISIBLE
        home.visibility = View.INVISIBLE
        btnLeft.visibility = View.GONE
        btnRight.visibility = View.GONE
        if (prefs.autoKeyboard) {
            search.requestFocus()
            window.insetsController?.show(WindowInsets.Type.ime())
        }
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        window.insetsController?.hide(WindowInsets.Type.ime())
        search.clearFocus()
        search.setText("")
        drawer.visibility = View.GONE
        home.visibility = View.VISIBLE
        applyCornerButtons()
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
                // Settings search can't receive the text, so copy it for a quick paste.
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("search", row.query))
                try { startActivity(SettingShortcuts.settingsSearchIntent()) } catch (e: Exception) { safeStart(Intent(Settings.ACTION_SETTINGS)) }
                toast("Paste “${row.query}” in Settings search")
            }
            is Row.Header, is Row.GridRow -> {} // headings aren't tappable; grid cells handle their own taps
        }
    }

    private fun launch(app: AppEntry) {
        if (app.key in prefs.mindful) mindfulLaunch(app) else start(app)
    }

    private fun start(app: AppEntry) {
        window.insetsController?.hide(WindowInsets.Type.ime())
        try {
            launcherApps.startMainActivity(app.component, app.user, null, null)
            prefs.bump(app.key)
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

    private fun swipeApp(key: String?, side: String) {
        val app = byKey(key)
        if (app == null) toast("Long-press home → Swipe $side to pick an app") else launch(app)
    }

    private fun webSearch(q: String) {
        try {
            startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q))
        } catch (e: Exception) {
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
        }
    }

    // ---------- double-tap to lock ----------

    private fun lockScreen() {
        if (LockService.lock()) return
        AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Double-tap to lock")
            .setMessage(
                "Android only lets launchers turn the screen off through an accessibility service.\n\n" +
                    "Turn on \"AumVerse Launcher: double-tap to lock\" in Accessibility → Installed apps. It only locks the " +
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
            toast("Allow notification access for AumVerse Launcher")
            try {
                startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, dotsComponent.flattenToString()),
                )
            } catch (e: Exception) {
                safeStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
        renderFavourites()
    }

    // ---------- widgets ----------

    private fun addWidget() {
        if (prefs.widgets.size >= MAX_WIDGETS) { toast("Up to $MAX_WIDGETS widgets. Remove one first."); return }
        val providers = widgetManager.getInstalledProvidersForProfile(Process.myUserHandle())
            .map { it to widgetName(it) }
            .sortedBy { it.second.lowercase() }
        if (providers.isEmpty()) { toast("No widgets installed"); return }
        menu("Add widget", providers.map { it.second }.toTypedArray()) { which ->
            val info = providers[which].first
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
        }
    }

    private fun widgetName(info: AppWidgetProviderInfo): String {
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
        prefs.widgets = prefs.widgets + id
        widgetHost.startListening()
        renderWidgets()
    }

    private fun removeWidgetMenu() {
        val ids = prefs.widgets
        if (ids.isEmpty()) { toast("No widgets on home"); return }
        val names = ids.map { id -> widgetManager.getAppWidgetInfo(id)?.let { widgetName(it) } ?: "Unknown widget" }
        menu("Remove widget", names.toTypedArray()) { which ->
            widgetHost.deleteAppWidgetId(ids[which])
            prefs.widgets = ids - ids[which]
            renderWidgets()
            if (prefs.widgets.isEmpty()) widgetHost.stopListening()
        }
    }

    private fun renderWidgets() {
        widgetBox.removeAllViews()
        val valid = prefs.widgets.filter { widgetManager.getAppWidgetInfo(it) != null }
        if (valid.size != prefs.widgets.size) prefs.widgets = valid
        val density = resources.displayMetrics.density
        val widthDp = resources.displayMetrics.widthPixels / density - 56f
        for (id in valid) {
            val info = widgetManager.getAppWidgetInfo(id) ?: continue
            val heightPx = max(info.minHeight, dp(64f).toInt())
            val view = widgetHost.createView(applicationContext, id, info)
            view.updateAppWidgetSize(Bundle(), listOf(SizeF(widthDp, heightPx / density)))
            widgetBox.addView(
                view,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx).apply { topMargin = dp(12f).toInt() },
            )
        }
        widgetBox.visibility = if (valid.isEmpty()) View.GONE else View.VISIBLE
        fitHome()
    }

    // ---------- backup ----------

    private fun exportSettings() {
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "aumverse-launcher-backup.json"),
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
            REQ_IMPORT -> if (ok) data?.data?.let { uri ->
                try {
                    val text = contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }.orEmpty()
                    prefs.import(text)
                    afterRestore()
                    toast("Settings restored")
                } catch (e: Exception) {
                    toast("That file isn't an AumVerse Launcher backup")
                }
            }
        }
    }

    /** Re-apply everything a restore can change, and drop features whose permission isn't granted here. */
    private fun afterRestore() {
        if (prefs.contactsInSearch && !hasContacts()) prefs.contactsInSearch = false
        setDots(prefs.notificationDots)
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

    private fun appMenu(app: AppEntry) {
        val favs = prefs.favourites
        val isFav = app.key in favs
        val isHidden = app.key in prefs.hidden
        val isMindful = app.key in prefs.mindful
        val items = arrayOf(
            if (isFav) "Remove from home" else "Add to home",
            if (isHidden) "Unhide" else "Hide from app list",
            if (isMindful) "Turn off pause before opening" else "Pause before opening",
            "App info",
            "Uninstall",
        )
        menu(app.label, items) { which ->
            when (which) {
                0 -> if (isFav) setFavourites(favs - app.key)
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
        )
        menu(app.label, items) { which ->
            val favs = prefs.favourites.filter { byKey(it) != null }.toMutableList()
            when (which) {
                0 -> if (index > 0) { favs.add(index - 1, favs.removeAt(index)); setFavourites(favs) }
                1 -> if (index < count - 1) { favs.add(index + 1, favs.removeAt(index)); setFavourites(favs) }
                2 -> setFavourites(favs - app.key)
                3 -> prefs.mindful = if (isMindful) prefs.mindful - app.key else prefs.mindful + app.key
                4 -> appInfo(app)
            }
        }
    }

    private fun onOff(b: Boolean) = if (b) "ON" else "OFF"

    private fun settingsMenu() {
        val opts = listOf<Pair<String, () -> Unit>>(
            "Grayscale: ${onOff(isGrayscale())}" to { toggleGrayscale() },
            "Swipe left opens: ${byKey(prefs.swipeLeft)?.label ?: "nothing"}" to {
                pickApp("Swipe left opens") { prefs.swipeLeft = it }
            },
            "Swipe right opens: ${byKey(prefs.swipeRight)?.label ?: "nothing"}" to {
                pickApp("Swipe right opens") { prefs.swipeRight = it }
            },
            "Double-tap to lock: ${if (LockService.isEnabled) "ON" else "set up"}" to { lockSetup() },
            "Clock style: ${CLOCK_STYLES[prefs.clockStyle.coerceIn(CLOCK_STYLES.indices)]}" to {
                menu("Clock style", CLOCK_STYLES) { pickClockStyle(it) }
            },
            "Weather city: ${prefs.weatherCity ?: "not set"}" to { askCity() },
            "App icons: ${ICON_MODES[prefs.iconMode.coerceIn(ICON_MODES.indices)]}" to {
                menu("App icons", ICON_MODES) { prefs.iconMode = it; applyStyle() }
            },
            "Font: ${FONT_NAMES[prefs.font.coerceIn(FONT_NAMES.indices)]}" to {
                menu("Font", FONT_NAMES) { prefs.font = it; applyStyle() }
            },
            "Home apps: size & spacing" to { homeAppsDialog() },
            "Bottom-left button: ${cornerLabel(leftAction())}" to { pickCorner(left = true) },
            "Bottom-right button: ${cornerLabel(rightAction())}" to { pickCorner(left = false) },
            "App list layout: ${when (prefs.drawerGrid) { 0 -> "List"; else -> "Grid (${prefs.drawerGrid} columns)" }}" to {
                menu("App list layout", arrayOf("List (icon + name)", "Grid · 4 columns", "Grid · 5 columns")) {
                    prefs.drawerGrid = when (it) { 1 -> 4; 2 -> 5; else -> 0 }
                    applyListLayout()
                }
            },
            "App list text size: ${SIZE_NAMES[prefs.textSize.coerceIn(SIZE_NAMES.indices)]}" to {
                menu("App list text size", SIZE_NAMES) { prefs.textSize = it; applyStyle() }
            },
            "Battery on home: ${onOff(prefs.showBattery)}" to { prefs.showBattery = !prefs.showBattery; updateInfo() },
            "Screen time on home: ${onOff(prefs.showScreenTime)}" to { toggleScreenTime() },
            "Notification dots: ${onOff(prefs.notificationDots)}" to { setDots(!prefs.notificationDots) },
            "Contacts in search: ${onOff(prefs.contactsInSearch)}" to { setContacts(!prefs.contactsInSearch) },
            "Open keyboard with app list: ${onOff(prefs.autoKeyboard)}" to { prefs.autoKeyboard = !prefs.autoKeyboard },
            "Add widget" to { addWidget() },
            "Remove widget" to { removeWidgetMenu() },
            "Hidden apps" to { hiddenAppsMenu() },
            "Back up settings" to { exportSettings() },
            "Restore settings" to { importSettings() },
            "Change default home app" to { safeStart(Intent(Settings.ACTION_HOME_SETTINGS)) },
        )
        menu("AumVerse Launcher", opts.map { it.first }.toTypedArray()) { opts[it].second() }
    }

    /**
     * Two sliders (app size, spacing). Home re-renders live behind a lightly dimmed bottom sheet,
     * so the user sees the result while dragging. Auto-fit still keeps everything on screen.
     */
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
            toast("Allow usage access for AumVerse Launcher")
            safeStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        updateInfo()
    }

    private fun pickApp(title: String, onPick: (String?) -> Unit) {
        val choices = apps
        val labels = arrayOf("Nothing") + choices.map { it.label }
        menu(title, labels) { which -> onPick(if (which == 0) null else choices[which - 1].key) }
    }

    private fun hiddenAppsMenu() {
        val hidden = apps.filter { it.key in prefs.hidden }
        if (hidden.isEmpty()) { toast("No hidden apps"); return }
        menu("Tap to unhide", hidden.map { it.label }.toTypedArray()) { which ->
            prefs.hidden = prefs.hidden - hidden[which].key
            refresh()
        }
    }

    private fun menu(title: String, items: Array<String>, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle(title)
            .setItems(items) { _, which -> onPick(which) }
            .show()
    }

    private fun setFavourites(keys: List<String>) {
        prefs.favourites = keys
        renderFavourites()
    }

    private fun appInfo(app: AppEntry) =
        launcherApps.startAppDetailsActivity(app.component, app.user, null, null)

    private fun uninstall(app: AppEntry) {
        if (!app.isMainUser) { appInfo(app); return }
        safeStart(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.component.packageName, null)))
    }

    // ---------- system ----------

    /** Opens the notification shade. Same hidden-API call Niagara/Olauncher use; needs EXPAND_STATUS_BAR. */
    @SuppressLint("WrongConstant", "PrivateApi")
    private fun expandNotifications() {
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

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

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
        fun first(): Row? = rows.firstOrNull { it !is Row.Header && it !is Row.GridRow }
        fun reload() = apply()

        private fun apply() {
            val names = ArrayList<String>()
            val starts = ArrayList<Int>()
            rows = if (query.isEmpty()) {
                // A–Z list with a letter heading before each group.
                val out = ArrayList<Row>(all.size + 30)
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
        override fun getViewTypeCount() = 3
        override fun getItemViewType(position: Int) = when (rows[position]) {
            is Row.Header -> 1
            is Row.GridRow -> 2
            else -> 0
        }
        override fun isEnabled(position: Int) = rows[position] !is Row.Header
        override fun areAllItemsEnabled() = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row0 = rows[position]
            if (row0 is Row.GridRow) return gridRowView(row0, convertView as? LinearLayout, parent)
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
                is Row.Header, is Row.GridRow -> {}
            }
            return tv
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
        const val MAX_WIDGETS = 3
        const val WIDGET_HOST_ID = 7301
        const val REQ_BIND = 1
        const val REQ_CONFIG = 2
        const val REQ_EXPORT = 3
        const val REQ_IMPORT = 4
        const val REQ_CONTACTS = 5
        const val DIALOG_THEME = android.R.style.Theme_DeviceDefault_Dialog_Alert
        const val DALTONIZER_ENABLED = "accessibility_display_daltonizer_enabled"
        const val DALTONIZER = "accessibility_display_daltonizer"
        val DOT_COLOR = Color.parseColor("#C9A86A")

        val CLOCK_STYLES = arrayOf(
            "Stacked", "Classic", "Words", "Modern (One UI)", "Flip", "Minimal", "Circle (battery)", "Weather & Clock",
        )
        const val STYLE_STACKED = 0
        const val STYLE_CLASSIC = 1
        const val STYLE_WORDS = 2
        const val STYLE_MODERN = 3
        const val STYLE_FLIP = 4
        const val STYLE_MINIMAL = 5
        const val STYLE_CIRCLE = 6
        const val STYLE_WEATHER = 7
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
