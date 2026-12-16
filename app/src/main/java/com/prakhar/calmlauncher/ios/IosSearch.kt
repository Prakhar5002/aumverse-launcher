package com.prakhar.calmlauncher.ios

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import com.prakhar.calmlauncher.AlphabetBar
import com.prakhar.calmlauncher.AppEntry
import com.prakhar.calmlauncher.R
import com.prakhar.calmlauncher.Recents
import com.prakhar.calmlauncher.Shell

/**
 * iOS-style search screens.
 *  - [Mode.SPOTLIGHT] (swipe down on home): "Recent Apps" glass card, search capsule at the bottom above the
 *    keyboard (with a mic), results as you type.
 *  - [Mode.LIBRARY] (App Library search): capsule + Cancel on top, every app A–Z with dividers and an index.
 */
class IosSearch(
    private val ctx: Context,
    private val shell: Shell,
    private val icons: IosIcons,
    private val mode: Mode,
    private val onLongApp: (AppEntry) -> Unit,
    private val onClose: () -> Unit,
) {
    enum class Mode { SPOTLIGHT, LIBRARY }

    /** iOS metrics (pt ≈ dp), measured from iOS 26 screenshots. */
    private object M {
        const val LIB_BAR_H = 46f      // App Library search capsule
        const val LIB_BAR_SIDE = 26f
        const val SPOT_BAR_H = 44f     // Spotlight search capsule (bottom)
        const val SPOT_BAR_SIDE = 35f
        const val ROW_H = 71f
        const val ROW_ICON = 48f
        const val ROW_TEXT_X = 89f
        const val ROW_DIVIDER_END = 30f
        val PLACEHOLDER = Color.argb(153, 235, 235, 245) // iOS placeholderText on dark
    }

    private val semibold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)

    private fun dp(v: Float) = shell.dp(v).toInt()

    private val field = EditText(ctx).apply {
        background = null
        setTextColor(Color.WHITE)
        setHintTextColor(M.PLACEHOLDER)
        textSize = if (mode == Mode.LIBRARY) 20f else 17f
        typeface = regular
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        hint = if (mode == Mode.LIBRARY) "App Library" else "Search"
        setPadding(0, 0, 0, 0)
        // Search text: no spell-check underlines or autocorrect (as on iOS).
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // White caret (the theme default is black on some phones, e.g. Samsung).
        textCursorDrawable = GradientDrawable().apply { setColor(Color.WHITE); setSize(dp(2f), dp(22f)) }
    }

    /** Spotlight's scrollable content (results); swipe-up closes only once it can't scroll further. */
    private var spotScroll: ScrollView? = null
    /** Interactive swipe-up close: distance dragged up (px), then release velocity (px/s, negative = up). */
    var onDismissDrag: ((Float) -> Unit)? = null
    var onDismissEnd: ((Float) -> Unit)? = null
    private var tracker: android.view.VelocityTracker? = null

    /** Root: on Spotlight, a clear upward swipe dismisses back to home (like iOS). */
    val view: FrameLayout = object : FrameLayout(ctx) {
        private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var swiping = false
        private var dismissAllowed = true

        private fun upSwipe(ev: android.view.MotionEvent): Boolean {
            val dx = ev.x - downX
            val dy = ev.y - downY
            return dy < -slop * 3 && -dy > kotlin.math.abs(dx) * 1.5f && dismissAllowed
        }

        private var tapX = 0f
        private var tapY = 0f
        private var tapTime = 0L

        /** Is there something tappable (app, result, field, mic…) under this point? */
        private fun overTappable(group: ViewGroup, x: Float, y: Float): Boolean {
            for (i in group.childCount - 1 downTo 0) {
                val c = group.getChildAt(i)
                if (c.visibility != View.VISIBLE) continue
                val cx = x + group.scrollX - c.left - c.translationX
                val cy = y + group.scrollY - c.top - c.translationY
                if (cx < 0 || cy < 0 || cx >= c.width || cy >= c.height) continue
                if (c.isClickable || c.isLongClickable || c is EditText) return true
                if (c is ViewGroup && overTappable(c, cx, cy)) return true
            }
            return false
        }

        /**
         * Spotlight gestures, watched here because the scrolling area claims drags before any parent can intercept:
         *  - a plain tap on nothing tappable closes it;
         *  - a clear upward swipe (once results can't scroll further) slides it away.
         */
        override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
            if (mode != Mode.SPOTLIGHT) return super.dispatchTouchEvent(ev)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    tapX = ev.x; tapY = ev.y; tapTime = ev.eventTime; downX = ev.x; downY = ev.y; swiping = false
                    // Decided at touch-down: if the results can still scroll, this swipe scrolls them instead.
                    dismissAllowed = spotScroll?.canScrollVertically(1) != true
                    tracker?.recycle(); tracker = android.view.VelocityTracker.obtain()
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(ev)
                    if (!swiping && upSwipe(ev)) {
                        swiping = true
                        field.windowInsetsController?.hide(android.view.WindowInsets.Type.ime())
                        // Take the gesture away from the children (scroll, buttons).
                        val cancel = android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancel); cancel.recycle()
                    }
                    if (swiping) { onDismissDrag?.invoke((downY - ev.y).coerceAtLeast(0f)); return true }
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (swiping) {
                        swiping = false
                        onDismissDrag?.invoke((downY - ev.y).coerceAtLeast(0f)) // the lift position counts too
                        tracker?.addMovement(ev); tracker?.computeCurrentVelocity(1000)
                        onDismissEnd?.invoke(tracker?.yVelocity ?: 0f)
                        return true
                    }
                    val still = kotlin.math.abs(ev.x - tapX) < slop && kotlin.math.abs(ev.y - tapY) < slop
                    if (still && ev.eventTime - tapTime < 400 && !overTappable(this, ev.x, ev.y)) {
                        val r = super.dispatchTouchEvent(ev)
                        dismiss()
                        return r
                    }
                }
                android.view.MotionEvent.ACTION_CANCEL -> if (swiping) { swiping = false; onDismissEnd?.invoke(0f); return true }
            }
            return super.dispatchTouchEvent(ev)
        }
    }.apply { isClickable = true }

    /** Slide up + fade, then close (swipe-up on Spotlight). */
    /** Close (tap on empty space, Cancel…): the UI animates it out. */
    fun dismiss() = onClose()

    private var clearBtn: View? = null
    private var noResults: View? = null
    private var noResultsTitle: TextView? = null
    private var micBtn: View? = null

    // Spotlight parts
    private val suggestions = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private lateinit var bottomBar: View

    // Library parts
    private val list = ListView(ctx).apply {
        divider = null
        isVerticalScrollBarEnabled = false
        selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        clipToPadding = false
        setPadding(0, 0, 0, dp(24f))
    }
    private val index = AlphabetBar(ctx, null)
    private var rows: List<AppEntry> = emptyList()
    private val adapter = LibAdapter()

    init {
        if (mode == Mode.SPOTLIGHT) buildSpotlight() else buildLibrary()
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = update(s?.toString().orEmpty())
        })
        field.setOnEditorActionListener { _, _, _ ->
            val q = field.text.toString().trim()
            // Nothing typed: Search does nothing (it used to open the first app alphabetically).
            if (q.isNotEmpty()) matches(q).firstOrNull()?.let { open(it) } ?: webSearch(q)
            true
        }
        update("")
    }

    /** Keyboard height above the navigation bar (px): keeps the Spotlight capsule just above it. */
    /** Space kept free under the Spotlight list: capsule + its margins, plus the keyboard when it's up. */
    private fun listBottom(keyboardPx: Int) = keyboardPx + dp(14f) + dp(M.SPOT_BAR_H) + dp(10f)

    fun setKeyboard(px: Int) {
        spotScroll?.let { sc ->
            val lp = sc.layoutParams as FrameLayout.LayoutParams
            val b = listBottom(px)
            if (lp.bottomMargin != b) { lp.bottomMargin = b; sc.layoutParams = lp }
        }
        if (::bottomBar.isInitialized) (bottomBar.layoutParams as FrameLayout.LayoutParams).bottomMargin = px + dp(14f)
        if (::bottomBar.isInitialized) bottomBar.requestLayout()
        if (mode == Mode.LIBRARY) list.setPadding(0, 0, 0, px + dp(24f))
    }

    fun focus() {
        field.requestFocus()
        view.post { field.windowInsetsController?.show(android.view.WindowInsets.Type.ime()) }
    }

    // ---------- shared ----------

    private fun capsule(withMic: Boolean): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val h = if (mode == Mode.LIBRARY) M.LIB_BAR_H else M.SPOT_BAR_H
        setPadding(dp(16f), 0, dp(12f), 0)
        background = glass(dp(h / 2f).toFloat(), 150)
        addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = android.content.res.ColorStateList.valueOf(if (mode == Mode.LIBRARY) Color.WHITE else M.PLACEHOLDER)
        }, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { rightMargin = dp(10f) })
        addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        // iOS: ⊗ clears while typing; the mic shows when empty.
        addView(TextView(ctx).apply {
            text = "✕"; setTextColor(Color.rgb(40, 40, 46)); textSize = 11f; gravity = Gravity.CENTER
            typeface = semibold
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            visibility = View.GONE
            setOnClickListener { field.setText("") }
            clearBtn = this
        }, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { rightMargin = dp(6f); leftMargin = dp(6f) })
        if (withMic) addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_mic); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
            setOnClickListener { voiceSearch() }
            micBtn = this
        }, LinearLayout.LayoutParams(dp(36f), dp(36f)))
    }

    /** Frosted glass: translucent body, top highlight, thin light rim. */
    private fun glass(radius: Float, alpha: Int) = LayerDrawable(arrayOf(
        GradientDrawable().apply { cornerRadius = radius; setColor(Color.argb(alpha, 28, 30, 38)); setStroke(dp(1f), Color.argb(70, 255, 255, 255)) },
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(45, 255, 255, 255), Color.argb(0, 255, 255, 255))).apply { cornerRadius = radius },
    ))

    private fun matches(q: String): List<AppEntry> {
        val hidden = shell.prefs.hidden
        val all = shell.apps.filter { it.key !in hidden }
        if (q.isEmpty()) return all.sortedBy { it.label.lowercase() }
        val ql = q.lowercase()
        return all.mapNotNull { a ->
            val l = a.label.lowercase()
            val tier = when {
                l.startsWith(ql) -> 0
                l.split(' ', '-', '.').any { it.startsWith(ql) } -> 1
                l.contains(ql) -> 2
                else -> -1
            }
            if (tier < 0) null else a to tier
        }.sortedWith(compareBy<Pair<AppEntry, Int>> { it.second }.thenBy { it.first.label.lowercase() }).map { it.first }
    }

    private fun open(app: AppEntry) { onClose(); shell.launch(app) }

    private fun webSearch(q: String) {
        onClose()
        try {
            shell.activity.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { shell.toast("No app can search the web") }
    }

    private fun voiceSearch() {
        val intents = listOf(
            Intent("android.speech.action.WEB_SEARCH"),
            Intent(Intent.ACTION_VOICE_COMMAND),
        )
        for (i in intents) {
            try { shell.activity.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); onClose(); return } catch (e: Exception) {}
        }
        shell.toast("Voice search isn't available")
    }

    private fun update(q: String) {
        if (mode == Mode.LIBRARY) {
            rows = matches(q.trim())
            adapter.notifyDataSetChanged()
            clearBtn?.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
            // iOS empty state when nothing matches.
            noResults?.let { nr ->
                val none = q.isNotBlank() && rows.isEmpty()
                nr.visibility = if (none) View.VISIBLE else View.GONE
                if (none) noResultsTitle?.text = "No Results for “${q.trim()}”"
            }
            index.visibility = if (q.isBlank()) View.VISIBLE else View.GONE
            index.letters = rows.map { letterOf(it.label) }.distinct()
            // Height = exactly the letters, so the centred column sits mid-screen like iOS.
            (index.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val h = dp(13.5f * index.letters.size.coerceAtLeast(1) + 6f)
                if (lp.height != h) { lp.height = h; index.layoutParams = lp }
            }
            return
        }
        val query = q.trim()
        suggestions.visibility = if (query.isEmpty()) View.VISIBLE else View.GONE
        clearBtn?.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        micBtn?.visibility = if (query.isEmpty()) View.VISIBLE else View.GONE
        results.removeAllViews()
        if (query.isEmpty()) return
        // iOS Spotlight layout: titled sections with a hairline under each title.
        val apps = matches(query).take(8)
        if (apps.isNotEmpty()) {
            section("Apps")
            apps.forEach { results.addView(appRow(it)) }
        }
        section("Suggestions")
        val ql = query.lowercase()
        if (ql.length >= 3 && listOf("launcher", "aumverse", "settings").any { it.startsWith(ql) || ql.startsWith(it) }) {
            results.addView(resultRow(ctx.getDrawable(R.mipmap.ic_launcher), "AumVerse Launcher settings", arrow = false) { onClose(); shell.openSettings() })
        }
        results.addView(resultRow(browserIcon(), query, arrow = true) { webSearch(query) })
        // "Search in Apps": only apps that are installed and can take the query.
        val inApps = searchInApps(query)
        if (inApps.isNotEmpty()) {
            section("Search in Apps")
            inApps.forEach { (icon, label, go) -> results.addView(resultRow(icon, "Search $label", arrow = false) { onClose(); go() }) }
        }
    }

    private fun section(title: String) = sectionInto(results, title)

    /** iOS section title with a hairline under it. */
    private fun sectionInto(container: LinearLayout, title: String, topPad: Float = 18f) {
        container.addView(TextView(ctx).apply {
            text = title; setTextColor(Color.WHITE); textSize = 17f; typeface = semibold
            setShadowLayer(3f, 0f, 1f, Color.argb(70, 0, 0, 0))
            setPadding(0, dp(topPad), 0, dp(10f))
        })
        container.addView(View(ctx).apply { setBackgroundColor(Color.argb(70, 235, 235, 245)) }, LinearLayout.LayoutParams(-1, maxOf(1, dp(0.5f))))
    }

    /** Small-icon result row (iOS Spotlight): 28pt icon, 19pt text, optional ↗ on the right. */
    private fun resultRow(icon: android.graphics.drawable.Drawable?, text: String, arrow: Boolean, onClick: () -> Unit): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12f), 0, dp(12f))
        addView(ImageView(ctx).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { rightMargin = dp(14f) })
        addView(TextView(ctx).apply {
            this.text = text; setTextColor(Color.WHITE); textSize = 19f; typeface = semibold
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            setShadowLayer(3f, 0f, 1f, Color.argb(70, 0, 0, 0))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (arrow) addView(TextView(ctx).apply { this.text = "↗"; setTextColor(M.PLACEHOLDER); textSize = 22f })
        val tv = android.util.TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        foreground = ctx.getDrawable(tv.resourceId)
        setOnClickListener { onClick() }
    }

    private fun iconFor(intent: Intent): Pair<android.graphics.drawable.Drawable, String>? {
        val pm = ctx.packageManager
        val ri = pm.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY) ?: return null
        val ai = ri.activityInfo ?: return null
        if (ai.packageName == "android") return null // a chooser, not a real app
        return ai.applicationInfo.loadIcon(pm) to ai.applicationInfo.loadLabel(pm).toString()
    }

    private fun browserIcon(): android.graphics.drawable.Drawable? =
        iconFor(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com")))?.first
            ?: ctx.getDrawable(R.drawable.ic_search)?.mutate()?.apply { setTint(Color.WHITE) }

    /** (icon, app name, action) for apps that can search this text. */
    private fun searchInApps(q: String): List<Triple<android.graphics.drawable.Drawable, String, () -> Unit>> {
        val enc = android.net.Uri.encode(q)
        val out = ArrayList<Triple<android.graphics.drawable.Drawable, String, () -> Unit>>()
        fun add(intent: Intent, name: String? = null) {
            val (icon, label) = iconFor(intent) ?: return
            out += Triple(icon, name ?: label, { try { shell.activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { shell.toast("Can't open $label") } })
        }
        add(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=$enc")))
        add(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://search?q=$enc")))
        add(Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", q))
        // Settings search opens with the text already in its search box.
        add(com.prakhar.calmlauncher.SettingShortcuts.settingsSearchIntent(q), "Settings")
        return out
    }

    private fun letterOf(label: String): String {
        val c = label.firstOrNull()?.uppercaseChar() ?: '#'
        return if (c.isLetter()) c.toString() else "#"
    }

    /** iOS list row: icon, name, hairline divider starting under the name. */
    private fun appRow(app: AppEntry): View = FrameLayout(ctx).apply {
        // iOS: icon at 26pt from the edge, name at 89pt; the list itself sits 16dp in.
        val iconSize = dp(M.ROW_ICON)
        addView(ImageView(ctx).apply { setImageBitmap(icons.bitmap(app)) },
            FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = dp(10f) })
        val textX = dp(M.ROW_TEXT_X - 16f)
        addView(TextView(ctx).apply {
            text = app.label; setTextColor(Color.WHITE); textSize = 17f; typeface = regular
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            setShadowLayer(3f, 0f, 1f, Color.argb(70, 0, 0, 0))
        }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply { leftMargin = textX; rightMargin = dp(12f) })
        addView(View(ctx).apply { setBackgroundColor(Color.argb(70, 235, 235, 245)) },
            FrameLayout.LayoutParams(-1, maxOf(1, dp(0.5f)), Gravity.BOTTOM).apply { leftMargin = textX })
        layoutParams = ViewGroup.LayoutParams(-1, dp(M.ROW_H))
        val tv = android.util.TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        foreground = ctx.getDrawable(tv.resourceId)
        setOnClickListener { open(app) }
        setOnLongClickListener { onLongApp(app); true }
    }

    // ---------- Spotlight (home) ----------

    private fun buildSpotlight() {
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(18f), dp(16f), dp(16f)) }
        // Recent Apps (instead of Siri Suggestions)
        val keys = Recents.visible(shell.prefs.recentApps, shell.apps.map { it.key }.toSet(), shell.prefs.hidden, 4)
        val recent = keys.mapNotNull { shell.byKey(it) }
        if (recent.isNotEmpty()) {
            suggestions.addView(TextView(ctx).apply {
                text = "Recent Apps"; setTextColor(Color.WHITE); textSize = 20f; typeface = semibold
                setShadowLayer(3f, 0f, 1f, Color.argb(70, 0, 0, 0))
                setPadding(0, 0, 0, dp(12f))
            })
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(4f), dp(16f), dp(4f), dp(14f))
                background = glass(dp(26f).toFloat(), 120)
            }
            for (i in 0 until 4) {
                val app = recent.getOrNull(i)
                card.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    if (app != null) {
                        addView(ImageView(ctx).apply { setImageBitmap(icons.bitmap(app)) }, LinearLayout.LayoutParams(dp(62f), dp(62f)))
                        addView(TextView(ctx).apply {
                            text = app.label; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; typeface = regular
                            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
                            setPadding(0, dp(6f), 0, 0)
                        }, LinearLayout.LayoutParams(-1, -2))
                        setOnClickListener { open(app) }
                        setOnLongClickListener { onLongApp(app); true }
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            suggestions.addView(card, LinearLayout.LayoutParams(-1, -2))
        } else {
            suggestions.addView(TextView(ctx).apply {
                text = "Apps you open will show up here."
                setTextColor(Color.argb(200, 255, 255, 255)); textSize = 15f; gravity = Gravity.CENTER
                setPadding(0, dp(24f), 0, 0)
            })
        }
        // Suggested Apps (user-picked in Settings, up to 10): iOS list style under Recent Apps.
        val hidden = shell.prefs.hidden
        val suggested = shell.prefs.iosSuggested.mapNotNull { shell.byKey(it) }.filter { it.key !in hidden }
        if (suggested.isNotEmpty()) {
            sectionInto(suggestions, "Suggested Apps", topPad = 26f)
            suggested.forEachIndexed { i, app ->
                if (i > 0) suggestions.addView(View(ctx).apply { setBackgroundColor(Color.argb(70, 235, 235, 245)) },
                    LinearLayout.LayoutParams(-1, maxOf(1, dp(0.5f))).apply { leftMargin = dp(42f) })
                suggestions.addView(resultRow(android.graphics.drawable.BitmapDrawable(ctx.resources, icons.bitmap(app)), app.label, arrow = false) { open(app) }
                    .apply { setOnLongClickListener { onLongApp(app); true } })
            }
        }
        top.addView(suggestions)
        top.addView(results)
        // The list ends just above the search capsule (moved up with the keyboard in setKeyboard), with a soft fade.
        val sc = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(28f))
            addView(top)
        }
        spotScroll = sc
        view.addView(sc, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = listBottom(0) })
        bottomBar = capsule(withMic = true)
        view.addView(bottomBar, FrameLayout.LayoutParams(-1, dp(M.SPOT_BAR_H), Gravity.BOTTOM).apply {
            leftMargin = dp(M.SPOT_BAR_SIDE); rightMargin = dp(M.SPOT_BAR_SIDE); bottomMargin = dp(14f)
        })
        // Tap on empty space closes, like iOS (handled in the root's dispatchTouchEvent).
    }

    // ---------- App Library search ----------

    private fun buildLibrary() {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(M.LIB_BAR_SIDE), dp(20f), dp(M.LIB_BAR_SIDE - 8f), dp(18f))
            addView(capsule(withMic = false), LinearLayout.LayoutParams(0, dp(M.LIB_BAR_H), 1f))
            addView(TextView(ctx).apply {
                text = "Cancel"; setTextColor(Color.WHITE); textSize = 17f; typeface = regular
                setPadding(dp(16f), dp(10f), dp(8f), dp(10f))
                setOnClickListener { onClose() }
            })
        }
        col.addView(topRow)
        val body = FrameLayout(ctx)
        list.adapter = adapter
        body.addView(list, FrameLayout.LayoutParams(-1, -1).apply { leftMargin = dp(16f); rightMargin = dp(M.ROW_DIVIDER_END) })
        index.compact = true
        index.maxStepDp = 13.5f
        index.compactScale = 1.1f // ≈12pt letters, like iOS
        index.showBubble = true
        index.onPick = { i ->
            val letter = index.letters.getOrNull(i)
            val pos = rows.indexOfFirst { letterOf(it.label) == letter }
            if (pos >= 0) list.setSelection(pos)
        }
        // iOS: the index is a short column centred vertically on the right.
        body.addView(index, FrameLayout.LayoutParams(dp(200f), dp(13.5f * 28), Gravity.END or Gravity.CENTER_VERTICAL))
        // "No Results" (search icon, title, hint), centred like iOS.
        val nr = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE
            setPadding(dp(32f), 0, dp(32f), dp(80f))
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_search); imageTintList = android.content.res.ColorStateList.valueOf(M.PLACEHOLDER)
            }, LinearLayout.LayoutParams(dp(56f), dp(56f)).apply { bottomMargin = dp(18f) })
            noResultsTitle = TextView(ctx).apply {
                setTextColor(M.PLACEHOLDER); textSize = 20f; typeface = semibold; gravity = Gravity.CENTER
            }
            addView(noResultsTitle)
            addView(TextView(ctx).apply {
                text = "Check the spelling or try a new search."; setTextColor(M.PLACEHOLDER); textSize = 15f
                typeface = regular; gravity = Gravity.CENTER; setPadding(0, dp(6f), 0, 0)
            })
        }
        noResults = nr
        body.addView(nr, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        view.addView(col, FrameLayout.LayoutParams(-1, -1))
    }

    private inner class LibAdapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View = appRow(rows[position])
    }
}
