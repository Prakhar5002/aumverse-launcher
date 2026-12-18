package com.prakhar.calmlauncher

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Full-screen, iOS-style app picker: Cancel · title + count · Done, a search field, and a 4-column grid of
 * icons. Tapping an app toggles a tick. The caller adds the returned page to its own root and removes it
 * in [onCancel] / [onDone]; [onDone] gets the ticked keys in the order they were ticked.
 */
object AppGridPicker {
    private val BLUE = Color.rgb(10, 132, 255)

    fun build(
        ctx: Context,
        dp: (Float) -> Int,
        title: String,
        apps: List<AppEntry>,
        initial: List<String>,
        icon: (AppEntry) -> Drawable,
        caption: ((AppEntry) -> String)? = null,
        max: Int = Int.MAX_VALUE,
        onLimit: () -> Unit = {},
        onCancel: () -> Unit,
        onDone: (List<String>) -> Unit,
    ): View {
        val picked = LinkedHashSet(initial.filter { k -> apps.any { it.key == k } })

        val count = TextView(ctx).apply { setTextColor(Color.argb(170, 255, 255, 255)); textSize = 13f; gravity = Gravity.CENTER }
        fun updateCount() {
            val limit = if (max == Int.MAX_VALUE) "" else " of $max"
            count.text = if (picked.isEmpty()) "No apps selected" else "${picked.size}$limit selected"
        }
        fun textButton(label: String, bold: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
            text = label; textSize = 17f; setTextColor(BLUE)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), 0, dp(16f), 0)
            setOnClickListener { onClick() }
        }

        val page = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 16, 20))
            isClickable = true // nothing behind it reacts to taps
        }
        // Top bar: Cancel · title + count · Done
        page.addView(FrameLayout(ctx).apply {
            addView(textButton("Cancel", false) { onCancel() }, FrameLayout.LayoutParams(-2, -1, Gravity.START))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(TextView(ctx).apply {
                    text = title; setTextColor(Color.WHITE); textSize = 17f; gravity = Gravity.CENTER
                    typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(dp(180f), -2))
                addView(count, LinearLayout.LayoutParams(-2, -2))
            }, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
            addView(textButton("Done", true) { onDone(picked.toList()) }, FrameLayout.LayoutParams(-2, -1, Gravity.END))
        }, LinearLayout.LayoutParams(-1, dp(56f)))

        val search = EditText(ctx).apply {
            hint = "Search apps"; setHintTextColor(Color.argb(120, 255, 255, 255)); setTextColor(Color.WHITE)
            textSize = 16f; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat(); setColor(Color.argb(40, 255, 255, 255)) }
            setPadding(dp(14f), 0, dp(14f), 0)
        }
        page.addView(search, LinearLayout.LayoutParams(-1, dp(44f)).apply { setMargins(dp(16f), dp(4f), dp(16f), dp(8f)) })

        // Grid: icon with a tick beside its corner when selected, name, and an optional caption.
        val cols = 4
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8f), 0, dp(8f), dp(24f)) }
        // Icons load a few rows per frame (top first), so opening the picker never stalls on phones with many apps.
        val pending = ArrayList<Pair<ImageView, AppEntry>>()
        val cells = apps.associateWith { a ->
            // Just a tick when selected (no circle either way), beside the icon's corner so no icon colour hides it.
            val badge = TextView(ctx).apply {
                gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 18f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setShadowLayer(4f, 0f, 1f, Color.argb(200, 0, 0, 0))
            }
            val iconBox = FrameLayout(ctx).apply {
                addView(ImageView(ctx).also { pending += it to a }, FrameLayout.LayoutParams(dp(56f), dp(56f), Gravity.CENTER))
                addView(badge, FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.TOP or Gravity.END))
            }
            val where = caption?.invoke(a)
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                addView(iconBox, LinearLayout.LayoutParams(dp(90f), dp(64f)))
                addView(TextView(ctx).apply {
                    text = a.label; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
                if (where != null) addView(TextView(ctx).apply {
                    text = where; setTextColor(Color.argb(140, 255, 255, 255)); textSize = 10f; gravity = Gravity.CENTER
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2))
                contentDescription = if (where != null) "${a.label}, $where" else a.label
            }
            fun paint() {
                val on = a.key in picked
                badge.text = if (on) "✓" else ""
                cell.background = GradientDrawable().apply {
                    cornerRadius = dp(16f).toFloat()
                    setColor(if (on) Color.argb(46, 10, 132, 255) else Color.TRANSPARENT)
                }
                cell.stateDescription = if (on) "Selected" else "Not selected"
            }
            paint()
            cell.setOnClickListener {
                when {
                    picked.remove(a.key) -> {}
                    picked.size >= max -> { onLimit(); return@setOnClickListener }
                    else -> picked.add(a.key)
                }
                paint(); updateCount()
            }
            cell
        }
        val empty = TextView(ctx).apply {
            text = "No apps match"; setTextColor(Color.argb(150, 255, 255, 255)); textSize = 15f; gravity = Gravity.CENTER
            setPadding(0, dp(32f), 0, 0)
        }
        // Lay the matching apps out in rows (rebuilt on each search, so the grid has no gaps).
        fun layoutGrid(q: String) {
            list.removeAllViews()
            cells.values.forEach { (it.parent as? ViewGroup)?.removeView(it) }
            val match = apps.filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) }
            if (match.isEmpty()) { list.addView(empty); return }
            match.chunked(cols).forEach { rowApps ->
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                for (i in 0 until cols) {
                    val v = rowApps.getOrNull(i)?.let { cells[it] } ?: View(ctx)
                    row.addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2f), dp(2f), dp(2f), dp(2f)) })
                }
                list.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }
        layoutGrid("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = layoutGrid(s?.toString()?.trim().orEmpty())
        })
        val scroll = ScrollView(ctx).apply { addView(list); isVerticalScrollBarEnabled = false; clipToPadding = false }
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        updateCount()

        var next = 0
        val loader = object : Runnable {
            override fun run() {
                if (!page.isAttachedToWindow) return
                val end = minOf(next + cols * 3, pending.size)
                while (next < end) { val (iv, a) = pending[next++]; iv.setImageDrawable(icon(a)) }
                if (next < pending.size) page.postOnAnimation(this)
            }
        }
        // Keep the last rows above the keyboard while searching.
        page.setOnApplyWindowInsetsListener { _, insets ->
            scroll.setPadding(0, 0, 0, insets.getInsets(android.view.WindowInsets.Type.ime()).bottom)
            insets
        }
        page.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.requestApplyInsets(); v.post(loader) }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        return page
    }
}
