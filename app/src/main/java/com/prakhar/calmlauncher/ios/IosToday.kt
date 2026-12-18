package com.prakhar.calmlauncher.ios

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.BatteryManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.prakhar.calmlauncher.Shell
import com.prakhar.calmlauncher.WidgetFrame
import com.prakhar.calmlauncher.WidgetStyle
import com.prakhar.calmlauncher.WidgetStyleEditor
import java.util.Calendar

/**
 * iOS "Today View": the page left of the first home page, holding only widgets in a vertical scroll.
 * Built-in Date and Battery widgets plus any Android widget (small = half width square, medium = full width,
 * large = full width × 2 rows), sized with the same iOS proportions as the App Library.
 * Items are stored as "date", "battery" or "w:<appWidgetId>" in [com.prakhar.calmlauncher.Prefs.iosTodayItems].
 */
class IosToday(private val ctx: Activity, private val shell: Shell) {

    private val d = ctx.resources.displayMetrics.density
    private fun px(v: Float) = (v * d).toInt()
    private val m = LibraryMetrics.forWidth(ctx.resources.displayMetrics.widthPixels / d)
    private val radius = m.tile * 0.14f
    private val semibold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private var battery: BatteryWidget? = null

    private val column = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(m.side), px(20f), px(m.side), px(40f))
    }
    private val scroll: ScrollView = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        addView(column, ViewGroup.LayoutParams(-1, -2))
    }
    /** Hold a widget for its menu; keep moving to drag it to another widget's place. */
    private val drag = LibDragLayer(ctx, scroll).apply { addView(scroll, FrameLayout.LayoutParams(-1, -1)) }
    val view: View get() = drag
    val scrollY: Int get() = scroll.scrollY
    /** The hold fired: the pager must stop treating this touch as a swipe. */
    var onArm: (() -> Unit)?
        get() = drag.onArm
        set(v) { drag.onArm = v }

    /** Home or Back mid-drag: drop it without saving. */
    fun cancelDrag() = drag.cancel()

    private enum class Size { SMALL, MEDIUM, LARGE }

    private var items: List<String>
        get() = shell.prefs.iosTodayItems.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        set(v) { shell.prefs.iosTodayItems = v.joinToString(",") }

    init { refresh() }

    fun refresh() {
        column.removeAllViews()
        drag.clearHolds()
        battery = null
        // Drop widgets that no longer exist (app uninstalled etc.).
        val mgr = AppWidgetManager.getInstance(ctx)
        val alive = items.filter { !it.startsWith("a:") } // AumVerse widgets were removed: drop any left in saved settings
            .filter { !it.startsWith("w:") || it.removePrefix("w:").toIntOrNull()?.let { id -> mgr.getAppWidgetInfo(id) != null } == true }
        if (alive != items) {
            val dead = (items - alive.toSet()).mapNotNull { it.removePrefix("w:").toIntOrNull() }
            dead.forEach { id -> try { shell.widgetHost.deleteAppWidgetId(id) } catch (e: Exception) {} }
            shell.prefs.widgetSizes = shell.prefs.widgetSizes - dead.toSet()
            shell.prefs.widgetStyles = shell.prefs.widgetStyles - dead.toSet()
            items = alive
        }
        var pendingSmall: View? = null
        fun flushSmall() {
            pendingSmall?.let { addRow(listOf(it)) }
            pendingSmall = null
        }
        val tiles = ArrayList<View>()
        val tileItems = ArrayList<String>()
        for (item in alive) {
            val (v, size) = build(item) ?: continue
            tiles += v; tileItems += item
            drag.onHold(v) { holdMenu(item, v) }
            if (size == Size.SMALL) {
                val first = pendingSmall
                if (first == null) pendingSmall = v else { addRow(listOf(first, v)); pendingSmall = null }
            } else {
                flushSmall()
                addRow(listOf(v), size)
            }
        }
        flushSmall()
        drag.tiles = tiles
        drag.onDrop = { from, to ->
            // The two widgets exchange places; everything else (even saved items that didn't show) stays put.
            items = AppCategories.swapped(alive, alive.indexOf(tileItems[from]), alive.indexOf(tileItems[to]))
            drag.post { refresh() } // rebuild after this touch is done
        }
        // iOS has an "Edit" button at the bottom of the Today View.
        column.addView(TextView(ctx).apply {
            text = "Edit"; setTextColor(Color.WHITE); textSize = 15f; typeface = semibold
            gravity = Gravity.CENTER
            setPadding(px(22f), px(9f), px(22f), px(9f))
            background = glass(px(18f).toFloat())
            setOnClickListener { editMenu() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(8f) })
    }

    fun updateBattery() = battery?.update()

    private fun addRow(views: List<View>, size: Size = Size.SMALL) {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val tile = px(m.tile)
        val full = px(2 * m.tile + m.gap)
        views.forEachIndexed { i, v ->
            val (w, h) = when (size) {
                Size.SMALL -> tile to tile
                Size.MEDIUM -> full to tile
                Size.LARGE -> full to px(2 * m.tile + m.gap)
            }
            row.addView(v, LinearLayout.LayoutParams(w, h).apply { if (i == 1) leftMargin = px(m.gap) })
        }
        column.addView(row, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(m.gap) })
    }

    private fun build(item: String): Pair<View, Size>? = when {
        item == "date" -> dateWidget() to Size.SMALL
        item == "battery" -> BatteryWidget().also { battery = it }.view to Size.SMALL
        item.startsWith("w:") -> item.removePrefix("w:").toIntOrNull()?.let { appWidget(it) }
        else -> null
    }

    // ---------- built-in widgets ----------

    private fun dateWidget(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val p = px(m.tile * 0.1f); setPadding(p, p, p, p)
        background = GradientDrawable().apply { cornerRadius = px(radius).toFloat(); setColor(Color.WHITE) }
        val now = Calendar.getInstance()
        addView(TextView(ctx).apply {
            text = android.text.format.DateFormat.format("EEEE", now).toString().uppercase()
            setTextColor(Color.rgb(255, 59, 48)); textSize = 13f; typeface = semibold
        })
        addView(TextView(ctx).apply {
            text = now.get(Calendar.DAY_OF_MONTH).toString()
            setTextColor(Color.BLACK); textSize = 40f; typeface = regular; includeFontPadding = false
        })
        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        addView(TextView(ctx).apply {
            text = android.text.format.DateFormat.format("MMMM", now).toString()
            setTextColor(Color.rgb(142, 142, 147)); textSize = 15f; typeface = regular
        })
        setOnClickListener {
            try {
                ctx.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { shell.toast("No calendar app") }
        }

    }

    /** iOS battery widget: green ring on glass with a big percentage. */
    private inner class BatteryWidget {
        private val ring = object : View(ctx) {
            var level = 1f
            var charging = false
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
            private val r = RectF()
            override fun onDraw(c: Canvas) {
                val sw = width * 0.11f
                p.strokeWidth = sw
                r.set(sw / 2, sw / 2, width - sw / 2, height - sw / 2)
                p.color = Color.argb(60, 255, 255, 255); c.drawArc(r, 0f, 360f, false, p)
                p.color = if (level <= 0.2f && !charging) Color.rgb(255, 59, 48) else Color.rgb(52, 199, 89)
                c.drawArc(r, -90f, 360f * level.coerceIn(0f, 1f), false, p)
                if (charging) {
                    val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                    val cx = width / 2f; val cy = height / 2f; val s = width * 0.18f
                    val path = android.graphics.Path().apply {
                        moveTo(cx + s * 0.2f, cy - s); lineTo(cx - s * 0.5f, cy + s * 0.1f); lineTo(cx, cy + s * 0.1f)
                        lineTo(cx - s * 0.2f, cy + s); lineTo(cx + s * 0.5f, cy - s * 0.1f); lineTo(cx, cy - s * 0.1f); close()
                    }
                    c.drawPath(path, bp)
                }
            }
        }
        private val pct = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 44f; typeface = light; includeFontPadding = false
        }
        val view: View = FrameLayout(ctx).apply {
            background = glass(px(radius).toFloat())
            val p = px(m.tile * 0.1f); setPadding(p, p, p, p)
            addView(ring, FrameLayout.LayoutParams(px(m.tile * 0.36f), px(m.tile * 0.36f), Gravity.TOP or Gravity.START))
            addView(pct, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))

        }

        init { update() }

        fun update() {
            val bm = ctx.getSystemService(BatteryManager::class.java)
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ring.level = level / 100f
            ring.charging = bm.isCharging
            ring.invalidate()
            pct.text = "$level%"
        }
    }

    // ---------- Android widgets ----------

    private fun sizeOf(info: AppWidgetProviderInfo): Size {
        fun cells(target: Int, minPx: Int) = if (target > 0) target else ((minPx / d + 30) / 70).toInt().coerceAtLeast(1)
        val w = cells(info.targetCellWidth, info.minWidth)
        val h = cells(info.targetCellHeight, info.minHeight)
        return when {
            w <= 2 && h <= 2 -> Size.SMALL
            h <= 2 -> Size.MEDIUM
            else -> Size.LARGE
        }
    }

    private fun appWidget(id: Int): Pair<View, Size>? {
        val info = AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id) ?: return null
        val size = when (shell.prefs.widgetSizes[id]) { "s" -> Size.SMALL; "m" -> Size.MEDIUM; "l" -> Size.LARGE; else -> sizeOf(info) }
        val host = shell.widgetHost.createView(ctx.applicationContext, id, info)
        val box = WidgetFrame(ctx, onLongPress = null) // the drag layer handles the hold (menu or drag)
        box.apply {
            addView(host, FrameLayout.LayoutParams(-1, -1))
            val saved = WidgetStyle.decode(shell.prefs.widgetStyles[id])
            if (saved != null) WidgetStyle.apply(this, saved, WidgetStyle.wallpaperColour(ctx)) // styles the widget itself
            else {
                // Rounded like iOS widgets; the widget draws its own content inside.
                background = GradientDrawable().apply { cornerRadius = px(radius).toFloat(); setColor(Color.argb(40, 255, 255, 255)) }
                clipToOutline = true
            }
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
                if (r - l != or_ - ol || b - t != ob - ot) {
                    host.updateAppWidgetSize(android.os.Bundle(), listOf(android.util.SizeF((r - l) / d, (b - t) / d)))
                }
            }
        }
        return box to size
    }

    // ---------- editing ----------

    private fun label(item: String): String = when {
        item == "date" -> "Date"
        item == "battery" -> "Battery"
        else -> item.removePrefix("w:").toIntOrNull()?.let { AppWidgetManager.getInstance(ctx).getAppWidgetInfo(it) }?.let { shell.widgetName(it) } ?: "Widget"
    }

    private fun editMenu() {
        shell.menu("Today View", arrayOf("Add widget", "Resize a widget", "Remove a widget", "Reset to default")) { which ->
            when (which) {
                0 -> shell.pickWidget { id, _ ->
                    items = items + "w:$id"
                    try { shell.widgetHost.startListening() } catch (e: Exception) {} // so it updates right away
                    refresh()
                }
                1 -> {
                    val list = items.filter { it.startsWith("w:") }
                    if (list.isEmpty()) { shell.toast("Add an Android widget first"); return@menu }
                    shell.pickFrom("Resize widget", list.map { label(it) }.toTypedArray()) { i -> list.getOrNull(i)?.let { resizeItem(it) } }
                }
                2 -> {
                    val list = items
                    if (list.isEmpty()) return@menu
                    shell.pickFrom("Remove widget", list.map { label(it) }.toTypedArray()) { i -> list.getOrNull(i)?.let { removeItem(it) } }
                }
                3 -> {
                    val ids = items.filter { it.startsWith("w:") }.mapNotNull { it.removePrefix("w:").toIntOrNull() }
                    ids.forEach { id -> shell.widgetHost.deleteAppWidgetId(id) }
                    shell.prefs.widgetSizes = shell.prefs.widgetSizes - ids.toSet()
                    shell.prefs.widgetStyles = shell.prefs.widgetStyles - ids.toSet()
                    items = listOf("date", "battery"); refresh()
                }
            }
        }
    }

    /** The hold's menu: an Android widget's own menu, or Remove for the built-in ones. */
    private fun holdMenu(item: String, v: View): android.app.Dialog? {
        val id = item.removePrefix("w:").toIntOrNull()?.takeIf { item.startsWith("w:") } ?: return removeItem(item)
        val info = AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id) ?: return null
        return widgetMenu(id, info, v)
    }

    /** Long-press on a Today widget: its settings, size, or remove. */
    private fun widgetMenu(id: Int, info: AppWidgetProviderInfo, box: View): android.app.Dialog =
        shell.menu(shell.widgetName(info), arrayOf("Widget settings", "Remove widget")) { which ->
            if (which == 1) { removeItem("w:$id"); return@menu }
            val canReconfigure = info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
            WidgetStyleEditor(
                ctx, shell.widgetHost, id, info, box.width.coerceAtLeast(px(80f)), box.height.coerceAtLeast(px(80f)),
                WidgetStyle.decode(shell.prefs.widgetStyles[id]),
                onReconfigure = if (canReconfigure) ({ shell.reconfigureWidget(id) }) else null,
                onSize = { resizeItem("w:$id") },
                onSave = { st -> shell.prefs.widgetStyles = shell.prefs.widgetStyles + (id to st.encode()) },
                onClose = { refresh() },
            ).show()
        }

    private fun resizeItem(item: String) {
        val id = item.removePrefix("w:").toIntOrNull() ?: return
        val info = AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id) ?: return
        // Same rule as Home: a widget that can't be resized keeps its size.
        if (info.resizeMode == AppWidgetProviderInfo.RESIZE_NONE) { shell.toast("This widget has a fixed size"); return }
        shell.menu(label(item), arrayOf("Small", "Medium", "Large", "Automatic")) { w ->
            val m = shell.prefs.widgetSizes.toMutableMap()
            if (w < 3) m[id] = arrayOf("s", "m", "l")[w] else m.remove(id)
            shell.prefs.widgetSizes = m
            refresh()
        }
    }

    private fun removeItem(item: String): android.app.Dialog =
        shell.menu(label(item), arrayOf("Remove widget", "Cancel")) { which ->
            if (which != 0) return@menu
            item.removePrefix("w:").toIntOrNull()?.takeIf { item.startsWith("w:") }?.let { shell.widgetHost.deleteAppWidgetId(it) }
            items = items - item
            item.removePrefix("w:").toIntOrNull()?.let {
                shell.prefs.widgetSizes = shell.prefs.widgetSizes - it
                shell.prefs.widgetStyles = shell.prefs.widgetStyles - it
            }
            refresh()
        }

    private fun glass(r: Float) = LayerDrawable(arrayOf(
        GradientDrawable().apply { cornerRadius = r; setColor(Color.argb(150, 28, 30, 38)); setStroke(px(1f), Color.argb(70, 255, 255, 255)) },
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(45, 255, 255, 255), Color.argb(0, 255, 255, 255))).apply { cornerRadius = r },
    ))
}
