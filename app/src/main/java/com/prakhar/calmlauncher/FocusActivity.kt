package com.prakhar.calmlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.widget.ImageView
import android.widget.SeekBar
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import kotlin.random.Random

/**
 * Focus mode (StandBy-style): landscape clock + date/weather line + status pills on the left, a month calendar
 * on the right, over the dimmed/blurred wallpaper. The screen stays on (always, or only while charging);
 * content shifts a few pixels every minute so the OLED doesn't burn in. Nothing runs once it's closed.
 */
class FocusActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var content: LinearLayout
    private lateinit var infoLine: TextView
    private lateinit var pills: LinearLayout
    private lateinit var calendarBox: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private var shownYear = 0
    private var shownMonth = 0 // 1..12
    private var weatherText: String? = null

    private val fg = Color.parseColor("#F2F2F5")
    private val sub = Color.parseColor("#B8B8C2")

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    /** Battery / charging changes: refresh pills, and (in "while charging" mode) keep-on state. */
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { renderPills(); applyKeepOn() }
    }

    /** Burn-in protection: nudge everything a few pixels once a minute. */
    private val shift = object : Runnable {
        override fun run() {
            content.translationX = Random.nextInt(-8, 9) * resources.displayMetrics.density
            content.translationY = Random.nextInt(-6, 7) * resources.displayMetrics.density
            main.postDelayed(this, 60_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingWidgetId = savedInstanceState?.getInt("pending_widget", -1) ?: -1
        prefs = Prefs(this)
        installCrashGuard(prefs)
        // Pure black: no wallpaper or blur (OLED pixels off, and nothing competes with the clock).
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        // Any quick tap shows the ✕ (top-right) for a few seconds; it's the way out of Focus.
        val root = object : FrameLayout(this) {
            private var downX = 0f
            private var downY = 0f
            private var downT = 0L
            override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; downT = ev.eventTime }
                    android.view.MotionEvent.ACTION_UP -> {
                        val slop = dp(12f)
                        if (kotlin.math.abs(ev.x - downX) < slop && kotlin.math.abs(ev.y - downY) < slop && ev.eventTime - downT < 400) showClose()
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply { setBackgroundColor(Color.BLACK) }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = dp(36f).toInt(); setPadding(p, dp(24f).toInt(), p, dp(24f).toInt())
        }
        content.addView(leftSide(), LinearLayout.LayoutParams(0, -1, 1.15f))
        calendarBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        widgetManager = AppWidgetManager.getInstance(this)
        widgetHost = AppWidgetHost(applicationContext, FOCUS_WIDGET_HOST_ID)
        pomodoro = Pomodoro.decode(prefs.focusPomodoro)
        // Alarms don't survive a reboot/force-stop: re-arm a running timer; one that ended long ago just moves on quietly.
        if (pomodoro.running && System.currentTimeMillis() - pomodoro.endAt > 5 * 60_000L) {
            pomodoro = pomodoro.next(); prefs.focusPomodoro = pomodoro.encode()
        }
        PomodoroAlarm.schedule(this, pomodoro)
        val right = FrameLayout(this)
        pager = VerticalPager(this)
        right.addView(pager, FrameLayout.LayoutParams(-1, -1).apply { rightMargin = dp(18f).toInt() })
        dots = PageDots(this)
        right.addView(dots, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        content.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
        pager.onPageChanged = { i -> dots.current = i; prefs.focusPage = i; renderVisiblePage(); flashDots() }
        // Dots only while scrolling the right side, then they fade away.
        dots.alpha = 0f
        pager.onScrollActivity = { flashDots() }
        dots.post { flashDots() } // once on open, so it's clear there are more pages
        buildPages(prefs.focusPage)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        closeBtn = TextView(this).apply {
            text = "✕"; setTextColor(fg); textSize = 18f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(70, 255, 255, 255)) }
            contentDescription = "Exit Focus mode"
            visibility = View.GONE
            setOnClickListener { exitFocus() }
        }
        root.addView(closeBtn, FrameLayout.LayoutParams(dp(44f).toInt(), dp(44f).toInt(), Gravity.TOP or Gravity.END).apply {
            val m = dp(18f).toInt(); topMargin = m; rightMargin = m
        })
        setContentView(root)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, blockBack)
        // Window decor exists only after setContentView: immersive must come after it.
        window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val now = Calendar.getInstance()
        shownYear = now.get(Calendar.YEAR); shownMonth = now.get(Calendar.MONTH) + 1
        renderCalendar()
        renderInfo()
        fetchWeather()
    }

    private lateinit var analog: AnalogFaceView
    private lateinit var leftPager: VerticalPager

    /** Left half: swipe up/down between the digital clock and an analog face (StandBy); Exit in the corner. */
    private fun leftSide(): View {
        leftPager = VerticalPager(this)
        leftPager.addView(digitalPage())
        analog = AnalogFaceView(this)
        leftPager.addView(FrameLayout(this).apply {
            addView(analog, FrameLayout.LayoutParams(-1, -1).apply { val m = dp(8f).toInt(); setMargins(m, m, m, m) })
        })
        leftPager.loop = true // digital ↔ analog, endlessly, no dots
        leftPager.onPageChanged = { i -> prefs.focusClockPage = i; if (i == 1) analog.invalidate() }
        leftPager.post { leftPager.setPage(prefs.focusClockPage.coerceIn(0, 1), animate = false) }
        return leftPager
    }

    private fun digitalPage(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        pills = LinearLayout(this@FocusActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        addView(pills)
        addView(TextClock(this@FocusActivity).apply {
            format12Hour = "hh:mm"; format24Hour = "HH:mm"
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 112f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            letterSpacing = -0.02f
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f).toInt() })
        infoLine = TextView(this@FocusActivity).apply {
            setTextColor(fg); textSize = 17f; gravity = Gravity.CENTER
            setPadding(0, dp(6f).toInt(), 0, 0)
        }
        addView(infoLine)
    }

    // ---------- info line + pills ----------

    private fun renderInfo() {
        val date = android.text.format.DateFormat.format("EEE, d MMM", Calendar.getInstance()).toString()
        infoLine.text = listOfNotNull(date, weatherText).joinToString("  ·  ")
    }

    /** Rounded status pill: an icon, plus text for the battery. */
    private fun pill(icon: StatusIconView, text: String? = null): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val ph = dp(if (text == null) 8f else 10f).toInt(); val pv = dp(6f).toInt(); setPadding(ph, pv, ph, pv)
        background = GradientDrawable().apply { cornerRadius = dp(16f); setColor(Color.argb(45, 255, 255, 255)) }
        addView(icon, LinearLayout.LayoutParams(dp(18f).toInt(), dp(18f).toInt()))
        if (text != null) addView(TextView(this@FocusActivity).apply {
            this.text = text; setTextColor(fg); textSize = 13f; setPadding(dp(4f).toInt(), 0, dp(2f).toInt(), 0)
        })
    }

    /** Only what's actually on/in use: DND, airplane, Wi-Fi or mobile data, Bluetooth, headphones; then battery. */
    private fun renderPills() {
        pills.removeAllViews()
        val kinds = ArrayList<StatusIconView.Kind>()
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) kinds += StatusIconView.Kind.DND
        if (Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1) kinds += StatusIconView.Kind.AIRPLANE
        try {
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true) kinds += StatusIconView.Kind.WIFI
            else if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true) kinds += StatusIconView.Kind.CELL
        } catch (e: Exception) {}
        try {
            if (getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled == true) kinds += StatusIconView.Kind.BLUETOOTH
        } catch (e: Exception) {}
        val audioOut = getSystemService(android.media.AudioManager::class.java).getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
        if (audioOut.any { it.type in HEADPHONE_TYPES }) kinds += StatusIconView.Kind.HEADPHONES
        val m = dp(6f).toInt()
        kinds.forEach { k -> pills.addView(pill(StatusIconView(this, k)), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = m / 2; rightMargin = m / 2 }) }
        val bm = getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        pills.addView(pill(StatusIconView(this, StatusIconView.Kind.BATTERY, pct, bm.isCharging), "$pct%"),
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = m / 2; rightMargin = m / 2 })
    }

    // Live updates for the pills while Focus is on screen (all unregistered in onPause).
    private val netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) { main.post { renderPills() } }
        override fun onLost(n: android.net.Network) { main.post { renderPills() } }
    }
    private val audioCallback = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(d: Array<out android.media.AudioDeviceInfo>?) = renderPills()
        override fun onAudioDevicesRemoved(d: Array<out android.media.AudioDeviceInfo>?) = renderPills()
    }

    // ---------- weather (one request when Focus opens, only if a city is set) ----------

    private fun fetchWeather() {
        val lat = prefs.weatherLat?.toDoubleOrNull() ?: return
        val lon = prefs.weatherLon?.toDoubleOrNull() ?: return
        Thread {
            val text = try {
                val w = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m"))
                    .getJSONObject("current")
                "${Math.round(w.getDouble("temperature_2m"))}°  ·  💧${w.getInt("relative_humidity_2m")}%"
            } catch (e: Exception) {
                null
            }
            main.post { if (!isFinishing) { weatherText = text; renderInfo() } }
        }.start()
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    // ---------- calendar ----------

    private lateinit var closeBtn: View
    private val hideClose = Runnable {
        if (Motion.on) closeBtn.animate().alpha(0f).setDuration(250).withEndAction { closeBtn.visibility = View.GONE }.start()
        else closeBtn.visibility = View.GONE
    }

    /** Show the ✕ for ~3 s (each tap restarts the timer). */
    private fun showClose() {
        main.removeCallbacks(hideClose)
        closeBtn.animate().cancel()
        closeBtn.visibility = View.VISIBLE
        if (Motion.on && closeBtn.alpha < 1f) closeBtn.animate().alpha(1f).setDuration(150).start() else closeBtn.alpha = 1f
        main.postDelayed(hideClose, 3000)
    }

    private val hideDots = Runnable { if (Motion.on) dots.animate().alpha(0f).setDuration(350).start() else dots.alpha = 0f }

    /** Show the right-side page dots now and fade them out ~1.2 s after the last scroll. */
    private fun flashDots() {
        main.removeCallbacks(hideDots)
        dots.animate().cancel()
        if (Motion.on) dots.animate().alpha(1f).setDuration(120).start() else dots.alpha = 1f
        main.postDelayed(hideDots, 1200)
    }

    private fun changeMonth(d: Int) {
        shownMonth += d
        if (shownMonth < 1) { shownMonth = 12; shownYear-- }
        if (shownMonth > 12) { shownMonth = 1; shownYear++ }
        renderCalendar()
    }

    /** StandBy calendar: red month, bold weekday row (Sunday dimmed), big bold days, today in a red circle. */
    private fun renderCalendar() {
        calendarBox.removeAllViews()
        val red = Color.rgb(255, 69, 58)
        val dim = Color.argb(140, 255, 255, 255)
        val bold = Typeface.create("sans-serif-medium", Typeface.BOLD)
        val today = Calendar.getInstance()
        val isThisMonth = today.get(Calendar.YEAR) == shownYear && today.get(Calendar.MONTH) + 1 == shownMonth
        val todayDay = today.get(Calendar.DAY_OF_MONTH)
        val title = Calendar.getInstance().apply { clear(); set(shownYear, shownMonth - 1, 1) }
        val yearSuffix = if (shownYear != today.get(Calendar.YEAR)) " $shownYear" else ""
        calendarBox.addView(TextView(this).apply {
            text = android.text.format.DateFormat.format("MMMM", title).toString().uppercase() + yearSuffix
            setTextColor(red); textSize = 22f; typeface = bold
            setPadding(dp(10f).toInt(), 0, 0, dp(10f).toInt())
            setOnClickListener { val n = Calendar.getInstance(); shownYear = n.get(Calendar.YEAR); shownMonth = n.get(Calendar.MONTH) + 1; renderCalendar() }
        }, LinearLayout.LayoutParams(-1, -2))
        val week = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("S", "M", "T", "W", "T", "F", "S").forEachIndexed { i, d ->
            week.addView(TextView(this).apply {
                text = d; setTextColor(if (i == 0) dim else fg); textSize = 17f; typeface = bold; gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        calendarBox.addView(week, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6f).toInt() })
        val cell = dp(38f).toInt()
        MonthGrid.cells(shownYear, shownMonth).chunked(7).forEach { row ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEachIndexed { i, day ->
                val isToday = isThisMonth && day == todayDay
                val wrap = FrameLayout(this)
                if (day > 0) wrap.addView(TextView(this).apply {
                    text = day.toString()
                    setTextColor(if (isToday) Color.WHITE else if (i == 0) dim else fg)
                    textSize = 19f; typeface = bold; gravity = Gravity.CENTER
                    if (isToday) background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(red) }
                }, FrameLayout.LayoutParams(cell, cell, Gravity.CENTER))
                r.addView(wrap, LinearLayout.LayoutParams(0, cell + dp(4f).toInt(), 1f))
            }
            calendarBox.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        // Swipe left/right on the calendar to change month (no arrows, like StandBy).
        val gd = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null || kotlin.math.abs(vx) < kotlin.math.abs(vy) || kotlin.math.abs(e2.x - e1.x) < dp(40f)) return false
                changeMonth(if (e2.x < e1.x) 1 else -1); return true
            }
        })
        calendarBox.setOnTouchListener { _, ev -> gd.onTouchEvent(ev) }
    }

    // ---------- keep screen on ----------

    private fun applyKeepOn() {
        val charging = getSystemService(BatteryManager::class.java).isCharging
        val on = prefs.focusAlwaysOn || charging
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onResume() {
        super.onResume()
        pinIfWanted()
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        })
        try { getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(netCallback) } catch (e: Exception) {}
        getSystemService(android.media.AudioManager::class.java).registerAudioDeviceCallback(audioCallback, main)
        renderPills()
        renderInfo()
        applyKeepOn()
        main.postDelayed(shift, 60_000)
        connectMedia()
        main.post(tick)
    }

    override fun onStart() {
        super.onStart()
        try { widgetHost.startListening() } catch (e: Exception) {}
    }

    override fun onStop() {
        try { widgetHost.stopListening() } catch (e: Exception) {}
        // Never leave the phone pinned while Focus isn't on screen (only a screen-off keeps the pin).
        if (getSystemService(android.os.PowerManager::class.java).isInteractive) unpin()
        super.onStop()
    }

    override fun onPause() {
        main.removeCallbacks(shift)
        main.removeCallbacks(tick)
        disconnectMedia()
        try { unregisterReceiver(batteryReceiver) } catch (e: Exception) {}
        try { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) } catch (e: Exception) {}
        getSystemService(android.media.AudioManager::class.java).unregisterAudioDeviceCallback(audioCallback)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    // =================== right-side pages ===================

    private lateinit var pager: VerticalPager
    private lateinit var dots: PageDots
    private lateinit var widgetManager: AppWidgetManager
    private lateinit var widgetHost: AppWidgetHost

    private enum class PageKind { CALENDAR, TIMER, MEDIA, WIDGET, ADD }
    private val pageKinds = ArrayList<PageKind>()

    /** Calendar, Pomodoro, Media, one page per widget, then "+ Add widget". */
    private fun buildPages(select: Int) {
        pager.removeAllViews(); pageKinds.clear()
        fun add(kind: PageKind, v: View) { pager.addView(v); pageKinds += kind }
        (calendarBox.parent as? android.view.ViewGroup)?.removeView(calendarBox)
        add(PageKind.CALENDAR, FrameLayout(this).apply { addView(calendarBox, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) })
        add(PageKind.TIMER, pomodoroPage())
        add(PageKind.MEDIA, mediaPage())
        val alive = prefs.focusWidgets.filter { widgetManager.getAppWidgetInfo(it) != null }
        if (alive != prefs.focusWidgets) {
            (prefs.focusWidgets - alive.toSet()).forEach { try { widgetHost.deleteAppWidgetId(it) } catch (e: Exception) {} }
            prefs.focusWidgets = alive
        }
        alive.forEach { id -> widgetPage(id)?.let { add(PageKind.WIDGET, it) } }
        add(PageKind.ADD, addWidgetPage())
        dots.count = pager.childCount
        val p = select.coerceIn(0, pager.childCount - 1)
        dots.current = p
        pager.post { pager.setPage(p, animate = false) }
        renderVisiblePage()
    }

    private val currentKind get() = pageKinds.getOrNull(pager.page)

    private fun renderVisiblePage() {
        when (currentKind) {
            PageKind.TIMER -> renderPomodoro()
            PageKind.MEDIA -> renderMedia()
            else -> {}
        }
    }

    /** One 1-second tick while Focus is on screen: timer countdown (and finish), media progress. */
    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (pomodoro.finished(now)) finishPomodoro()
            if (::leftPager.isInitialized && leftPager.page == 1) analog.invalidate() // second hand
            when (currentKind) {
                PageKind.TIMER -> renderPomodoroTime()
                PageKind.MEDIA -> renderMediaProgress()
                else -> {}
            }
            main.postDelayed(this, 1000)
        }
    }

    private fun circleButton(kind: GlyphView.Kind, sizeDp: Float, alpha: Int, onClick: () -> Unit) = GlyphView(this, kind).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(alpha, 255, 255, 255)) }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp).toInt(), dp(sizeDp).toInt()).apply {
            val m = dp(10f).toInt(); leftMargin = m; rightMargin = m
        }
        setOnClickListener { onClick() }
    }

    // ---------- Pomodoro ----------

    private lateinit var pomodoro: Pomodoro
    private lateinit var pomoTime: SevenSegmentView
    private lateinit var pomoPlay: GlyphView
    private val pomoTabs = ArrayList<TextView>()

    private fun savePomodoro(p: Pomodoro) {
        pomodoro = p; prefs.focusPomodoro = p.encode(); renderPomodoro()
        PomodoroAlarm.schedule(this, p) // alerts even if Focus is closed or the screen is off
    }

    private fun pomodoroPage(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        val tabs = LinearLayout(this@FocusActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            val p = dp(4f).toInt(); setPadding(p, p, p, p)
            background = GradientDrawable().apply { cornerRadius = dp(22f); setColor(Color.argb(40, 255, 255, 255)) }
        }
        pomoTabs.clear()
        Pomodoro.NAMES.forEachIndexed { i, name ->
            val t = TextView(this@FocusActivity).apply {
                text = name; textSize = 14f
                val ph = dp(16f).toInt(); val pv = dp(8f).toInt(); setPadding(ph, pv, ph, pv)
                setOnClickListener { savePomodoro(pomodoro.withMode(i)) }
            }
            pomoTabs += t; tabs.addView(t)
        }
        addView(tabs, LinearLayout.LayoutParams(-2, -2))
        pomoTime = SevenSegmentView(this@FocusActivity).apply { color = fg }
        addView(pomoTime, LinearLayout.LayoutParams(-1, -2).apply {
            val m = dp(36f).toInt(); leftMargin = m; rightMargin = m; topMargin = dp(26f).toInt(); bottomMargin = dp(26f).toInt()
        })
        val row = LinearLayout(this@FocusActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        pomoPlay = circleButton(GlyphView.Kind.PLAY, 64f, 60) {
            val now = System.currentTimeMillis()
            savePomodoro(if (pomodoro.running) pomodoro.pause(now) else pomodoro.start(now))
        }
        row.addView(pomoPlay)
        row.addView(circleButton(GlyphView.Kind.RESET, 48f, 35) { savePomodoro(pomodoro.reset()) })
        addView(row, LinearLayout.LayoutParams(-2, -2))
        renderPomodoro()
    }

    private fun renderPomodoro() {
        if (!::pomoTime.isInitialized) return
        pomoTabs.forEachIndexed { i, t ->
            val sel = i == pomodoro.mode
            t.setTextColor(if (sel) fg else sub)
            t.background = if (sel) GradientDrawable().apply { cornerRadius = dp(18f); setColor(Color.argb(60, 255, 255, 255)) } else null
        }
        pomoPlay.kind = if (pomodoro.running) GlyphView.Kind.PAUSE else GlyphView.Kind.PLAY
        renderPomodoroTime()
    }

    private fun renderPomodoroTime() {
        if (!::pomoTime.isInitialized) return
        val sec = (pomodoro.remaining(System.currentTimeMillis()) + 999) / 1000
        pomoTime.text = String.format(java.util.Locale.US, "%02d:%02d", sec / 60, sec % 60)
    }

    /** Session over: buzz + chime once, then line up the next session (not started). */
    private fun finishPomodoro() {
        // The background alarm may have handled this end already: then just show the new state, no second alert.
        val stored = Pomodoro.decode(prefs.focusPomodoro)
        if (!stored.finished(System.currentTimeMillis())) { pomodoro = stored; renderPomodoro(); return }
        val wasFocus = pomodoro.mode == 0
        savePomodoro(pomodoro.next())
        PomodoroAlarm.alert(this, wasFocus)
        pager.setPage(pageKinds.indexOf(PageKind.TIMER))
    }

    // ---------- Media player (any app with a media session) ----------

    private val listenerComponent get() = ComponentName(this, NotificationDots::class.java)
    private var controller: MediaController? = null
    private lateinit var mediaBox: LinearLayout
    private var mediaArt: ImageView? = null
    private var mediaTitle: TextView? = null
    private var mediaArtist: TextView? = null
    private var mediaSeek: SeekBar? = null
    private var mediaPos: TextView? = null
    private var mediaDur: TextView? = null
    private var mediaPlay: GlyphView? = null
    private var seeking = false

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = renderMedia()
        override fun onPlaybackStateChanged(state: PlaybackState?) = renderMedia()
        override fun onSessionDestroyed() { main.post { connectMedia() } }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> main.post { pickController(list.orEmpty()) } }

    private fun mediaAccess(): Boolean =
        packageManager.getComponentEnabledSetting(listenerComponent) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
            getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listenerComponent)

    private fun connectMedia() {
        if (!mediaAccess()) { pickController(emptyList()); return }
        val msm = getSystemService(MediaSessionManager::class.java)
        try {
            msm.removeOnActiveSessionsChangedListener(sessionsListener)
            msm.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent)
            pickController(msm.getActiveSessions(listenerComponent))
        } catch (e: SecurityException) {
            pickController(emptyList())
        }
    }

    private fun disconnectMedia() {
        try { getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessionsListener) } catch (e: Exception) {}
        controller?.unregisterCallback(controllerCallback)
        controller = null
    }

    /** Prefer whatever is playing; otherwise the most recent session. */
    private fun pickController(list: List<MediaController>) {
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(controllerCallback)
            controller = best
            best?.registerCallback(controllerCallback, main)
        }
        renderMedia()
    }

    private fun mediaPage(): View {
        mediaArt = null; mediaSeek = null; mediaPlay = null // fresh views on every rebuild
        mediaBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        return FrameLayout(this).apply { addView(mediaBox, FrameLayout.LayoutParams(-1, -1)) }
    }

    private fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60) }

    private fun renderMedia() {
        if (!::mediaBox.isInitialized) return
        val c = controller
        val md = c?.metadata // read once: the session can drop it between two reads
        if (c == null || md == null) {
            mediaArt = null; mediaSeek = null
            mediaBox.removeAllViews()
            mediaBox.addView(TextView(this).apply {
                text = "♪"; setTextColor(sub); textSize = 44f; gravity = Gravity.CENTER
            })
            val access = mediaAccess()
            mediaBox.addView(TextView(this).apply {
                text = if (access) "Nothing playing" else "See what's playing here"
                setTextColor(fg); textSize = 18f; gravity = Gravity.CENTER
                setPadding(0, dp(8f).toInt(), 0, dp(4f).toInt())
            })
            mediaBox.addView(TextView(this).apply {
                text = if (access) "Start music or a podcast in any app" else "Needs notification access (the same one notification dots use)"
                setTextColor(sub); textSize = 14f; gravity = Gravity.CENTER
                val p = dp(24f).toInt(); setPadding(p, 0, p, 0)
            })
            if (!access) mediaBox.addView(TextView(this).apply {
                text = "Allow access"; setTextColor(Color.BLACK); textSize = 15f
                val ph = dp(22f).toInt(); val pv = dp(10f).toInt(); setPadding(ph, pv, ph, pv)
                background = GradientDrawable().apply { cornerRadius = dp(22f); setColor(fg) }
                setOnClickListener { askMediaAccess() }
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16f).toInt() })
            return
        }
        if (mediaArt == null) buildPlayerViews()
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (art != null) mediaArt?.setImageBitmap(art)
        else mediaArt?.setImageDrawable(try { packageManager.getApplicationIcon(c.packageName) } catch (e: Exception) { null })
        mediaTitle?.text = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        mediaArtist?.text = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        mediaPlay?.kind = if (playing) GlyphView.Kind.PAUSE else GlyphView.Kind.PLAY
        renderMediaProgress()
    }

    private fun renderMediaProgress() {
        val c = controller ?: return
        val seek = mediaSeek ?: return
        val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val st = c.playbackState
        var pos = st?.position ?: 0L
        if (st?.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        if (dur > 0) pos = pos.coerceIn(0, dur)
        seek.visibility = if (dur > 0) View.VISIBLE else View.INVISIBLE
        if (!seeking && dur > 0) { seek.max = (dur / 1000).toInt(); seek.progress = (pos / 1000).toInt() }
        mediaPos?.text = if (dur > 0) fmt(pos) else ""
        mediaDur?.text = if (dur > 0) fmt(dur) else ""
    }

    private fun buildPlayerViews() {
        mediaBox.removeAllViews()
        mediaArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply { cornerRadius = dp(16f); setColor(Color.argb(40, 255, 255, 255)) }
            setOnClickListener {
                controller?.packageName?.let { pkg -> packageManager.getLaunchIntentForPackage(pkg)?.let { leaveForOtherApp(); startActivity(it) } }
            }
        }
        mediaBox.addView(mediaArt, LinearLayout.LayoutParams(dp(110f).toInt(), dp(110f).toInt()))
        mediaTitle = TextView(this).apply {
            setTextColor(fg); textSize = 19f; gravity = Gravity.CENTER; isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(16f).toInt(), dp(10f).toInt(), dp(16f).toInt(), 0)
        }
        mediaBox.addView(mediaTitle, LinearLayout.LayoutParams(-1, -2))
        mediaArtist = TextView(this).apply {
            setTextColor(sub); textSize = 14f; gravity = Gravity.CENTER; isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(16f).toInt(), dp(2f).toInt(), dp(16f).toInt(), 0)
        }
        mediaBox.addView(mediaArtist, LinearLayout.LayoutParams(-1, -2))
        mediaSeek = SeekBar(this).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(fg)
            thumbTintList = android.content.res.ColorStateList.valueOf(fg)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(90, 255, 255, 255))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) { if (fromUser) mediaPos?.text = fmt(v * 1000L) }
                override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    seeking = false
                    controller?.transportControls?.seekTo((sb?.progress ?: 0) * 1000L)
                }
            })
        }
        mediaBox.addView(mediaSeek, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f).toInt(); leftMargin = dp(12f).toInt(); rightMargin = dp(12f).toInt() })
        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(28f).toInt(), 0, dp(28f).toInt(), 0) }
        mediaPos = TextView(this).apply { setTextColor(sub); textSize = 12f }
        mediaDur = TextView(this).apply { setTextColor(sub); textSize = 12f; gravity = Gravity.END }
        times.addView(mediaPos, LinearLayout.LayoutParams(0, -2, 1f)); times.addView(mediaDur, LinearLayout.LayoutParams(0, -2, 1f))
        mediaBox.addView(times, LinearLayout.LayoutParams(-1, -2))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(circleButton(GlyphView.Kind.PREV, 48f, 0) { controller?.transportControls?.skipToPrevious() })
        mediaPlay = circleButton(GlyphView.Kind.PLAY, 60f, 60) {
            val c = controller ?: return@circleButton
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
        }
        row.addView(mediaPlay)
        row.addView(circleButton(GlyphView.Kind.NEXT, 48f, 0) { controller?.transportControls?.skipToNext() })
        mediaBox.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f).toInt() })
    }

    private fun askMediaAccess() {
        leaveForOtherApp()
        // The listener may be switched off (notification dots disabled); it must be on for Android to list it.
        packageManager.setComponentEnabledSetting(listenerComponent, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        try {
            startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listenerComponent.flattenToString()),
            )
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (e2: Exception) {}
        }
    }

    // ---------- Widgets (Focus mode's own widget host) ----------

    private var pendingWidgetId = -1

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("pending_widget", pendingWidgetId) // a widget mid-setup survives theme/font changes
    }

    private fun widgetPage(id: Int): View? {
        val info = widgetManager.getAppWidgetInfo(id) ?: return null
        val hv = widgetHost.createView(applicationContext, id, info)
        val page = FrameLayout(this).apply { val p = dp(12f).toInt(); setPadding(p, p, p, p) }
        page.addView(hv, FrameLayout.LayoutParams(-1, -1))
        page.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, orr, ob ->
            if (r - l != orr - ol || b - t != ob - ot) {
                val d = resources.displayMetrics.density
                val w = (r - l - v.paddingLeft - v.paddingRight) / d
                val h = (b - t - v.paddingTop - v.paddingBottom) / d
                hv.updateAppWidgetSize(android.os.Bundle(), listOf(android.util.SizeF(w, h)))
            }
        }
        return page
    }

    private fun pillButton(label: String, filled: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 15f; setTextColor(if (filled) Color.BLACK else fg)
        val ph = dp(22f).toInt(); val pv = dp(11f).toInt(); setPadding(ph, pv, ph, pv)
        background = GradientDrawable().apply { cornerRadius = dp(22f); setColor(if (filled) fg else Color.argb(60, 255, 255, 255)) }
        setOnClickListener { onClick() }
    }

    private fun addWidgetPage(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(TextView(this@FocusActivity).apply {
            text = "Widgets"; setTextColor(fg); textSize = 20f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        addView(TextView(this@FocusActivity).apply {
            text = "Add any widget as its own page here"; setTextColor(sub); textSize = 14f; gravity = Gravity.CENTER
            setPadding(0, dp(6f).toInt(), 0, dp(18f).toInt())
        })
        addView(pillButton("+  Add widget", true) { pickFocusWidget() }, LinearLayout.LayoutParams(-2, -2))
        if (prefs.focusWidgets.isNotEmpty()) addView(pillButton("Remove a widget", false) { removeFocusWidget() },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12f).toInt() })
    }

    private fun chooser(title: String, items: List<String>, onPick: (Int) -> Unit) {
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, i -> onPick(i) }
            .show()
    }

    private fun widgetLabel(info: AppWidgetProviderInfo): String {
        val app = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(info.provider.packageName, 0)).toString() } catch (e: Exception) { info.provider.packageName }
        val label = info.loadLabel(packageManager)
        return if (label.isNullOrBlank() || label == app) app else "$app — $label"
    }

    private fun pickFocusWidget() {
        WidgetPicker(this) { info ->
            val id = widgetHost.allocateAppWidgetId()
            if (widgetManager.bindAppWidgetIdIfAllowed(id, info.provider)) {
                configureOrCommit(id)
            } else {
                pendingWidgetId = id
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(
                        Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider),
                        REQ_BIND,
                    )
                } catch (e: Exception) { pendingWidgetId = -1; widgetHost.deleteAppWidgetId(id) }
            }
        }.show()
    }

    private fun configureOrCommit(id: Int) {
        val info = widgetManager.getAppWidgetInfo(id) ?: run { widgetHost.deleteAppWidgetId(id); return }
        val optional = info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure != null && !optional) {
            pendingWidgetId = id
            try { widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null); return } catch (e: Exception) {}
        }
        commitWidget(id)
    }

    private fun commitWidget(id: Int) {
        prefs.focusWidgets = prefs.focusWidgets + id
        // New widget page sits just before "+ Add widget": jump to it.
        buildPages(pageKinds.size - 1)
    }

    private fun removeFocusWidget() {
        val ids = prefs.focusWidgets
        chooser("Remove widget", ids.map { id -> widgetManager.getAppWidgetInfo(id)?.let { widgetLabel(it) } ?: "Widget" }) { which ->
            val id = ids[which]
            widgetHost.deleteAppWidgetId(id)
            prefs.focusWidgets = ids - id
            buildPages(pageKinds.size - 2)
        }
    }

    @Deprecated("framework callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val id = pendingWidgetId
        if (id < 0) return
        pendingWidgetId = -1
        when (requestCode) {
            REQ_BIND -> if (resultCode == RESULT_OK) configureOrCommit(id) else widgetHost.deleteAppWidgetId(id)
            REQ_CONFIG -> if (resultCode == RESULT_OK) commitWidget(id) else widgetHost.deleteAppWidgetId(id)
        }
    }

    // ---------- locking: Back always blocked; Home + Recents via Android app pinning ----------

    private val blockBack = android.window.OnBackInvokedCallback { /* Focus is left only with Exit */ }

    private fun lockTaskActive() =
        getSystemService(android.app.ActivityManager::class.java).lockTaskModeState != android.app.ActivityManager.LOCK_TASK_MODE_NONE

    private fun pinIfWanted() {
        prefs.focusActive = true // Home brings Focus back until Exit (see MainActivity.onResume)
        prefs.focusBoot = bootCount(this) // …but not after a reboot
        if (!prefs.focusStrictLock) return // default: no pinning, so no "App is pinned" popup
        if (!lockTaskActive()) {
            // Android shows its own "Pin app?" confirmation; it can't be skipped by an app.
            try { startLockTask() } catch (e: Exception) {}
        }
    }

    private fun unpin() { if (lockTaskActive()) try { stopLockTask() } catch (e: Exception) {} }

    /** Opening another app/settings from Focus: pinning would block it, so unpin; we re-pin on return. */
    private fun leaveForOtherApp() = unpin()

    private fun exitFocus() { prefs.focusActive = false; unpin(); finish() }

    @Deprecated("pre-API-33 back path")
    override fun onBackPressed() { /* blocked: use Exit */ }

    companion object {
        /** Separate from the home screen's host so neither side ever cleans up the other's widgets. */
        const val FOCUS_WIDGET_HOST_ID = 7302
        private val HEADPHONE_TYPES = setOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        private const val REQ_BIND = 11
        private const val REQ_CONFIG = 12
    }
}

/** Android's boot counter (changes on every reboot); -1 if unavailable. */
fun bootCount(ctx: android.content.Context): Int =
    try { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } catch (e: Exception) { -1 }

private var crashGuardInstalled = false

/** If the app crashes while Focus is on, turn Focus off first, so Home doesn't loop back into a crashing screen. */
private fun installCrashGuard(prefs: Prefs) {
    if (crashGuardInstalled) return
    crashGuardInstalled = true
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { t, e ->
        try { prefs.clearFocusNow() } catch (x: Exception) {}
        previous?.uncaughtException(t, e)
    }
}
