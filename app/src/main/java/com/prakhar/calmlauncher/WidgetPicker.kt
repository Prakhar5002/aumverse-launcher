package com.prakhar.calmlauncher

import android.app.Activity
import android.app.Dialog
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Widget picker in the One UI style: a rounded sheet listing apps that have widgets (icon, name, count),
 * all collapsed. Opening an app shows its widgets one under another — large preview, name, size, description;
 * tapping one picks it. One app open at a time. Floating search (apps + widget names) and back-to-top buttons.
 * Previews load only when their app is opened.
 */
class WidgetPicker(private val activity: Activity, private val onPick: (AppWidgetProviderInfo) -> Unit) {

    private val sheetBg = Color.rgb(35, 35, 38)
    private val openBg = Color.rgb(58, 58, 62)
    private val divider = Color.argb(40, 255, 255, 255)
    private val fg = Color.parseColor("#F2F2F5")
    private val sub = Color.parseColor("#A0A0A8")
    private val main = Handler(Looper.getMainLooper())
    /** Background loading (previews, icons): 2 daemon threads that exit when idle, so nothing lingers if the screen goes away. */
    private val loader = ThreadPoolExecutor(2, 2, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "widget-picker").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true) }
    private val pm = activity.packageManager

    private class Section(
        val label: String, val widgets: List<AppWidgetProviderInfo>, val view: LinearLayout, val body: LinearLayout,
        val header: View, val searchText: List<String>,
    ) {
        var built = false
    }
    private val sections = ArrayList<Section>()
    private var widgetLabels: Map<AppWidgetProviderInfo, String> = emptyMap()
    private fun labelOf(info: AppWidgetProviderInfo) = widgetLabels[info] ?: (info.loadLabel(pm)?.toString().orEmpty())
    private var open: Section? = null
    private lateinit var scroll: ScrollView
    private lateinit var dialog: Dialog

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics)

    fun show() {
        val providers = AppWidgetManager.getInstance(activity).getInstalledProvidersForProfile(Process.myUserHandle())
        if (providers.isEmpty()) { android.widget.Toast.makeText(activity, "No widgets installed", android.widget.Toast.LENGTH_SHORT).show(); return }
        // Labels read once (sorting + search use these; loading them is the slow part).
        val labels = providers.associateWith { it.loadLabel(pm)?.toString().orEmpty() }
        val groups = providers.groupBy { it.provider.packageName }
            .map { (pkg, list) -> Triple(pkg, appLabel(pkg), list.sortedBy { labels[it]!!.lowercase() }) }
            .sortedBy { it.second.lowercase() }
        widgetLabels = labels

        dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar)
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f).toInt(), 0, dp(96f).toInt())
        }
        column.addView(TextView(activity).apply {
            text = "Widgets"; setTextColor(fg); textSize = 26f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(24f).toInt(), dp(14f).toInt(), dp(80f).toInt(), dp(10f).toInt())
        })
        sections.clear()
        groups.forEach { (pkg, label, list) -> column.addView(section(pkg, label, list)) }

        scroll = ScrollView(activity).apply { addView(column) }

        // Search: a field that appears at the top of the sheet when the floating 🔍 is tapped.
        val searchField = EditText(activity).apply {
            hint = "Search widgets"; setTextColor(fg); setHintTextColor(sub); textSize = 16f; isSingleLine = true
            background = GradientDrawable().apply { cornerRadius = dp(24f); setColor(Color.rgb(52, 52, 56)) }
            setPadding(dp(18f).toInt(), dp(12f).toInt(), dp(18f).toInt(), dp(12f).toInt())
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = filter(s?.toString().orEmpty())
            })
        }
        val sheetColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(searchField, LinearLayout.LayoutParams(-1, -2).apply {
                val m = dp(14f).toInt(); setMargins(m, m, dp(80f).toInt(), 0)
            })
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val sheet = FrameLayout(activity).apply {
            background = GradientDrawable().apply { cornerRadius = dp(28f); setColor(sheetBg) }
            clipToOutline = true
            isClickable = true // taps inside don't close the picker
            addView(sheetColumn, FrameLayout.LayoutParams(-1, -1))
            // Floating search (top-right) — shows / hides the search field.
            addView(circleButton(Color.BLACK, "Search widgets") { c, w ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = w * 0.06f; strokeCap = Paint.Cap.ROUND }
                c.drawCircle(w * 0.45f, w * 0.45f, w * 0.17f, p)
                c.drawLine(w * 0.57f, w * 0.57f, w * 0.7f, w * 0.7f, p)
            }.apply {
                setOnClickListener {
                    val showing = searchField.visibility == View.VISIBLE
                    searchField.visibility = if (showing) View.GONE else View.VISIBLE
                    val imm = activity.getSystemService(InputMethodManager::class.java)
                    if (showing) { searchField.setText(""); imm?.hideSoftInputFromWindow(searchField.windowToken, 0) }
                    else { searchField.requestFocus(); imm?.showSoftInput(searchField, 0) }
                }
            }, FrameLayout.LayoutParams(dp(56f).toInt(), dp(56f).toInt(), Gravity.TOP or Gravity.END).apply {
                val m = dp(12f).toInt(); setMargins(m, m, m, m)
            })
            // Back to top (bottom-centre), shown once the list is scrolled down.
            val toTop = circleButton(Color.rgb(70, 70, 74), "Back to top") { c, w ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = w * 0.06f
                    strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                }
                c.drawLine(w * 0.32f, w * 0.36f, w * 0.68f, w * 0.36f, p)
                c.drawLine(w * 0.32f, w * 0.62f, w * 0.5f, w * 0.46f, p)
                c.drawLine(w * 0.5f, w * 0.46f, w * 0.68f, w * 0.62f, p)
            }.apply {
                visibility = View.GONE
                setOnClickListener { scroll.smoothScrollTo(0, 0) }
            }
            addView(toTop, FrameLayout.LayoutParams(dp(48f).toInt(), dp(48f).toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(16f).toInt()
            })
            scroll.setOnScrollChangeListener { _, _, y, _, _ -> toTop.visibility = if (y > dp(400f)) View.VISIBLE else View.GONE }
        }
        val root = FrameLayout(activity).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setOnClickListener { dialog.dismiss() } // tap outside the sheet closes
            addView(sheet, FrameLayout.LayoutParams(-1, -1).apply { val m = dp(10f).toInt(); setMargins(m, m, m, m) })
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                (sheet.layoutParams as FrameLayout.LayoutParams).apply {
                    val m = dp(8f).toInt()
                    topMargin = bars.top + m; bottomMargin = bars.bottom + m; leftMargin = bars.left + m; rightMargin = bars.right + m
                }
                sheet.requestLayout()
                insets
            }
        }
        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            @Suppress("DEPRECATION") statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION") navigationBarColor = Color.TRANSPARENT
        }
        dialog.setOnDismissListener { loader.shutdownNow() }
        dialog.show()
    }

    /** One app: a header row (icon, name, count) and a hidden body with its widgets. */
    private fun section(pkg: String, label: String, list: List<AppWidgetProviderInfo>): View {
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply { cornerRadius = dp(30f); setColor(openBg) }
            setPadding(dp(16f).toInt(), dp(28f).toInt(), dp(16f).toInt(), dp(24f).toInt())
            visibility = View.GONE
        }
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(activity)
        val s = Section(label, list, box, body, header, listOf(label.lowercase()) + list.map { labelOf(it).lowercase() })
        box.addView(header.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24f).toInt(), dp(14f).toInt(), dp(24f).toInt(), dp(14f).toInt())
            val tv = TypedValue(); activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            foreground = activity.getDrawable(tv.resourceId)
            val icon = ImageView(activity)
            addView(icon, LinearLayout.LayoutParams(dp(46f).toInt(), dp(46f).toInt()))
            background(icon) { try { pm.getApplicationIcon(pkg) } catch (e: Exception) { null } }
            stateDescription = "Collapsed"
            addView(TextView(activity).apply {
                text = label; setTextColor(fg); textSize = 18f; setPadding(dp(20f).toInt(), 0, 0, 0)
                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (list.size > 1) addView(TextView(activity).apply { text = list.size.toString(); setTextColor(sub); textSize = 15f })
            setOnClickListener { toggle(s) }
        })
        box.addView(View(activity).apply { setBackgroundColor(divider) },
            LinearLayout.LayoutParams(-1, dp(1f).toInt()).apply { leftMargin = dp(90f).toInt(); rightMargin = dp(24f).toInt() })
        box.addView(body, LinearLayout.LayoutParams(-1, -2).apply { val m = dp(10f).toInt(); setMargins(m, dp(6f).toInt(), m, dp(10f).toInt()) })
        sections += s
        return box
    }

    /** Open [s] (closing the one that was open) and bring it to the top; tapping the open one closes it. */
    private fun toggle(s: Section) {
        if (s.body.visibility == View.VISIBLE) { collapse(s); if (open === s) open = null; return } // open (by tap or search) → close
        sections.forEach { if (it !== s) collapse(it) } // one at a time (search may have opened several)
        expand(s)
        open = s
        scroll.post { scroll.smoothScrollTo(0, s.view.top) }
    }

    private fun expand(s: Section) {
        if (!s.built) {
            s.built = true
            s.widgets.forEachIndexed { i, info ->
                s.body.addView(widgetEntry(info), LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(40f).toInt() })
            }
        }
        s.body.visibility = View.VISIBLE
        s.header.stateDescription = "Expanded"
    }

    private fun collapse(s: Section) {
        s.body.visibility = View.GONE
        s.header.stateDescription = "Collapsed"
    }

    /** Search: show apps whose name or any widget name matches; open those matched by a widget name. */
    private fun filter(q: String) {
        val query = q.trim().lowercase()
        open = null
        var expanded = 0
        sections.forEach { s ->
            if (query.isEmpty()) { s.view.visibility = View.VISIBLE; collapse(s); return@forEach }
            val byApp = s.searchText[0].contains(query)
            val byWidget = s.searchText.drop(1).any { it.contains(query) }
            s.view.visibility = if (byWidget || byApp) View.VISIBLE else View.GONE
            // Open apps matched by a widget name — from 2 letters, at most 3 (building previews isn't free).
            if (byWidget && !byApp && query.length >= 2 && expanded < 3) { expand(s); expanded++ } else collapse(s)
        }
        scroll.scrollTo(0, 0)
    }

    private fun appLabel(pkg: String): String =
        try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }

    /** Size in home-screen cells, e.g. 4 to 2. */
    private fun cells(info: AppWidgetProviderInfo): Pair<Int, Int> {
        val dens = activity.resources.displayMetrics.density
        val w = if (info.targetCellWidth > 0) info.targetCellWidth else ((info.minWidth / dens + 30) / 70).toInt().coerceAtLeast(1)
        val h = if (info.targetCellHeight > 0) info.targetCellHeight else ((info.minHeight / dens + 30) / 70).toInt().coerceAtLeast(1)
        return w to h
    }

    /** One widget: large preview at its real proportions, name, size, description. Tap → pick. */
    private fun widgetEntry(info: AppWidgetProviderInfo): View {
        val (cw, ch) = cells(info)
        // Sized from the sheet as laid out (portrait home or landscape Focus), never taller than ~60% of it.
        val sheetW = (if (scroll.width > 0) scroll.width.toFloat() else activity.resources.displayMetrics.widthPixels.toFloat()) - dp(52f)
        val maxH = minOf(dp(420f), (if (scroll.height > 0) scroll.height else activity.resources.displayMetrics.heightPixels) * 0.6f).toInt()
        var w = (if (cw >= 4) sheetW * 0.9f else if (cw == 3) sheetW * 0.72f else sheetW * 0.5f).toInt().coerceAtMost(dp(560f).toInt())
        var h = (w * ch / cw.toFloat()).toInt().coerceAtLeast(dp(70f).toInt())
        if (h > maxH) { w = (w * maxH / h.toFloat()).toInt(); h = maxH }
        previewMaxH = maxH
        // No frame of our own: just the widget's preview, sized to its real proportions once it loads.
        val previewBox = FrameLayout(activity)
        val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true }
        previewBox.addView(image, FrameLayout.LayoutParams(-1, -1))
        loadPreview(info, image, previewBox, w)
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(previewBox, LinearLayout.LayoutParams(w, h))
            addView(TextView(activity).apply {
                text = labelOf(info); setTextColor(fg); textSize = 15f; gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(18f).toInt(), 0, 0)
            })
            addView(TextView(activity).apply { text = "${cw}×${ch}"; setTextColor(fg); textSize = 13f; gravity = Gravity.CENTER; setPadding(0, dp(8f).toInt(), 0, 0) })
            val desc = try { info.loadDescription(activity)?.toString() } catch (e: Exception) { null }
            if (!desc.isNullOrBlank()) addView(TextView(activity).apply {
                text = desc; setTextColor(sub); textSize = 13f; gravity = Gravity.CENTER
                setPadding(dp(12f).toInt(), dp(4f).toInt(), dp(12f).toInt(), 0)
            })
            val tv = TypedValue(); activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            foreground = activity.getDrawable(tv.resourceId)
            setOnClickListener { dialog.dismiss(); onPick(info) }
        }
    }

    /** A round button drawn in code (no icon assets needed). */
    private fun circleButton(fill: Int, label: String, draw: (Canvas, Float) -> Unit): View = object : View(activity) {
        override fun onDraw(c: Canvas) = draw(c, width.toFloat())
        override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name
    }.apply {
        contentDescription = label
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) }
        elevation = dp(6f)
    }

    /** Preview image (any API) → else live preview layout (Android 12+) → else the app icon. */
    private var previewMaxH = 0

    /** Run [load] in the background, then show its result unless the picker has closed meanwhile. */
    private fun <T> background(view: ImageView, load: () -> T?) {
        if (loader.isShutdown) return
        try {
            loader.execute {
                val r = load()
                main.post { if (dialog.isShowing && r is Drawable) view.setImageDrawable(r) }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {}
    }

    private fun loadPreview(info: AppWidgetProviderInfo, image: ImageView, box: FrameLayout, targetW: Int) {
        val density = activity.resources.displayMetrics.densityDpi
        val maxHCap = previewMaxH.takeIf { it > 0 } ?: dp(420f).toInt()
        if (loader.isShutdown) return
        try { loader.execute {
            val d: Drawable? = try { info.loadPreviewImage(activity, density) } catch (e: Exception) { null }
            main.post {
                if (!dialog.isShowing) return@post // closed meanwhile
                if (d != null) {
                    image.setImageDrawable(d)
                    // Fit the box to the image (same width, its own height), so there are no empty bars around it.
                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                        val maxH = maxHCap
                        var bw = targetW
                        var bh = (targetW * d.intrinsicHeight / d.intrinsicWidth.toFloat()).toInt()
                        if (bh > maxH) { bw = (bw * maxH / bh.toFloat()).toInt(); bh = maxH }
                        box.layoutParams = box.layoutParams.apply { width = bw; height = bh }
                    }
                    return@post
                }
                if (info.previewLayout != 0) {
                    try {
                        val v = android.widget.RemoteViews(info.provider.packageName, info.previewLayout).apply(activity, box)
                        box.removeAllViews(); box.addView(v, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                        return@post
                    } catch (e: Exception) {}
                }
                try {
                    image.setImageDrawable(info.loadIcon(activity, density) ?: pm.getApplicationIcon(info.provider.packageName))
                    image.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    image.layoutParams = FrameLayout.LayoutParams(dp(64f).toInt(), dp(64f).toInt(), Gravity.CENTER)
                } catch (e: Exception) {}
            }
        } } catch (e: java.util.concurrent.RejectedExecutionException) {}
    }
}
