package com.prakhar.calmlauncher

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * Full-screen settings page (One UI style): UI-style cards on top, then rounded cards of rows grouped by
 * section. Rows are rebuilt from [rows] on every change, keeping the scroll position.
 */
class SettingsScreen(
    private val ctx: Context,
    private val currentStyle: () -> String,
    private val onPickStyle: (String) -> Unit,
    private val rows: () -> List<SettingRow>,
    private val onClose: () -> Unit,
) {
    private val accent = ctx.getColor(R.color.accent)
    private val fg = Color.parseColor("#F2F2F5")
    private val sub = Color.parseColor("#9A9AA3")
    private val cardBg = Color.parseColor("#17171E")
    private val divider = Color.parseColor("#24242E")

    private val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    val root: FrameLayout = FrameLayout(ctx).apply {
        setBackgroundColor(BG)
        isClickable = true // nothing behind gets touches
        scroll.addView(column, ViewGroup.LayoutParams(-1, -2))
        addView(scroll, FrameLayout.LayoutParams(-1, -1))
    }

    /** Open sub-pages, innermost last. Empty = the main page. */
    private val stack = ArrayList<SettingRow.Page>()

    init { refresh() }

    /** Back inside Settings: leave the sub-page; false when already on the main page. */
    fun back(): Boolean {
        if (stack.isEmpty()) return false
        stack.removeAt(stack.size - 1)
        refresh(); scroll.post { scroll.scrollTo(0, 0) }
        return true
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun refresh() {
        val y = scroll.scrollY
        column.removeAllViews()
        val pad = dp(18f)
        column.setPadding(pad, dp(8f), pad, dp(32f))
        val page = stack.lastOrNull()
        column.addView(topBar(page?.title ?: "Settings"))
        if (page == null) column.addView(styleCards())
        var card: LinearLayout? = null
        if (page == null) column.addView(View(ctx), LinearLayout.LayoutParams(-1, dp(18f)))
        for (r in page?.rows?.invoke() ?: rows()) {
            if (r is SettingRow.Section) {
                column.addView(TextView(ctx).apply {
                    this.text = r.title.uppercase()
                    setTextColor(sub); textSize = 12f; letterSpacing = 0.1f
                    setPadding(dp(14f), dp(22f), 0, dp(8f))
                })
                card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply { cornerRadius = dp(22f).toFloat(); setColor(cardBg) }
                }
                column.addView(card, LinearLayout.LayoutParams(-1, -2))
                continue
            }
            // Rows before any section (the main page's categories) get a card of their own.
            val c = card ?: LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply { cornerRadius = dp(22f).toFloat(); setColor(cardBg) }
            }.also { card = it; column.addView(it, LinearLayout.LayoutParams(-1, -2)) }
            if (c.childCount > 0) c.addView(View(ctx).apply { setBackgroundColor(divider) },
                LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(18f); rightMargin = dp(18f) })
            c.addView(rowView(r))
        }
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun topBar(title: String): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8f), 0, dp(12f))
        addView(TextView(ctx).apply {
            this.text = "‹"
            setTextColor(fg); textSize = 34f
            setPadding(dp(6f), 0, dp(14f), dp(4f))
            setOnClickListener { if (!back()) onClose() }
        })
        addView(TextView(ctx).apply {
            this.text = title
            setTextColor(fg); textSize = 30f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        })
    }

    /** Two preview cards to pick the UI style. */
    private fun styleCards(): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("minimal" to "Minimal", "ios" to "iOS").forEachIndexed { i, (id, name) ->
            val selected = currentStyle() == id
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(12f), dp(14f), dp(12f), dp(12f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(22f).toFloat(); setColor(cardBg)
                    setStroke(dp(if (selected) 2f else 1f), if (selected) accent else divider)
                }
                setOnClickListener { if (!selected) { onPickStyle(id); refresh() } }
            }
            card.addView(preview(id), LinearLayout.LayoutParams(dp(92f), dp(120f)))
            card.addView(TextView(ctx).apply {
                this.text = if (selected) "$name  ✓" else name
                setTextColor(if (selected) accent else fg); textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, dp(10f), 0, 0)
            })
            row.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i == 0) rightMargin = dp(6f) else leftMargin = dp(6f) })
        }
        return row
    }

    /** Tiny drawn preview: Minimal = text lines on black; iOS = icon grid + dock on a gradient. */
    private fun preview(id: String): View {
        val box = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                if (id == "minimal") setColor(Color.BLACK)
                else { orientation = GradientDrawable.Orientation.TL_BR; colors = intArrayOf(Color.parseColor("#4A6FD1"), Color.parseColor("#1A1A2E")) }
                setStroke(1, divider)
            }
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10f), dp(12f), dp(10f), dp(10f)) }
        if (id == "minimal") {
            col.addView(View(ctx).apply { setBackgroundColor(fg) }, LinearLayout.LayoutParams(dp(34f), dp(10f)).apply { bottomMargin = dp(12f) })
            repeat(5) { col.addView(View(ctx).apply { setBackgroundColor(Color.parseColor("#8A8A92")) }, LinearLayout.LayoutParams(dp(28f + (it % 3) * 10f), dp(4f)).apply { bottomMargin = dp(7f) }) }
        } else {
            repeat(4) {
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                repeat(4) { r.addView(View(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(3f).toFloat(); setColor(Color.argb(220, 255, 255, 255)) } }, LinearLayout.LayoutParams(dp(13f), dp(13f)).apply { rightMargin = dp(5f) }) }
                col.addView(r, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(5f) })
            }
            col.addView(View(ctx).apply { background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat(); setColor(Color.argb(90, 255, 255, 255)) } }, LinearLayout.LayoutParams(-1, dp(16f)).apply { topMargin = dp(8f) })
        }
        box.addView(col)
        return box
    }

    private fun titleBlock(title: String, subtitle: String?, titleColor: Int = fg) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(ctx).apply { this.text = title; setTextColor(titleColor); textSize = 16f })
        if (!subtitle.isNullOrBlank()) addView(TextView(ctx).apply { this.text = subtitle; setTextColor(sub); textSize = 13f; setPadding(0, dp(2f), 0, 0) })
    }

    private fun baseRow(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(58f)
        setPadding(dp(18f), dp(12f), dp(16f), dp(12f))
        val tv = TypedValue(); ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        setBackgroundResource(tv.resourceId)
    }

    /** Main-page entry: tinted icon, title, one-line summary, chevron. */
    private fun pageRow(p: SettingRow.Page): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor((accent and 0xFFFFFF) or (0x2E shl 24)) }
            addView(android.widget.ImageView(ctx).apply {
                setImageResource(p.icon); imageTintList = ColorStateList.valueOf(accent)
            }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { rightMargin = dp(14f) })
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(ctx).apply { this.text = p.title; setTextColor(fg); textSize = 16f })
            addView(TextView(ctx).apply { this.text = p.subtitle; setTextColor(sub); textSize = 13f; setPadding(0, dp(2f), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(ctx).apply { this.text = "›"; setTextColor(sub); textSize = 22f })
        val tv = TypedValue(); ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        foreground = ctx.getDrawable(tv.resourceId)
        setOnClickListener { stack += p; refresh(); scroll.post { scroll.scrollTo(0, 0) } }
    }

    private fun rowView(r: SettingRow): View = when (r) {
        is SettingRow.Page -> pageRow(r)
        is SettingRow.Section -> View(ctx)
        is SettingRow.Nav -> baseRow().apply {
            addView(titleBlock(r.title, r.value), LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(ctx).apply { this.text = "›"; setTextColor(sub); textSize = 22f })
            setOnClickListener { r.onClick() }
        }
        is SettingRow.Toggle -> baseRow().apply {
            val sw = Switch(ctx).apply {
                isChecked = r.checked
                isClickable = false // the whole row toggles
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.parseColor("#C8C8CE")))
                trackTintList = ColorStateList(states, intArrayOf(accent, Color.parseColor("#3A3A44")))
            }
            addView(titleBlock(r.title, r.subtitle), LinearLayout.LayoutParams(0, -2, 1f))
            addView(sw)
            setOnClickListener { sw.isChecked = !sw.isChecked; r.onChange(sw.isChecked); refresh() }
        }
        is SettingRow.Slider -> LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(16f), dp(8f))
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val value = TextView(ctx).apply { this.text = "${r.value}${r.unit}"; setTextColor(accent); textSize = 15f }
            head.addView(TextView(ctx).apply { this.text = r.title; setTextColor(fg); textSize = 16f }, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(value)
            addView(head)
            addView(SeekBar(ctx).apply {
                max = r.max - r.min
                progress = r.value - r.min
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(Color.WHITE)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { value.text = "${p + r.min}${r.unit}" }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) { r.onChange(s.progress + r.min) }
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f) })
        }
        is SettingRow.Action -> baseRow().apply {
            addView(titleBlock(r.title, null, if (r.destructive) Color.parseColor("#FF6B6B") else accent), LinearLayout.LayoutParams(0, -2, 1f))
            setOnClickListener { r.onClick() }
        }
    }

    companion object {
        /** Page background; the launcher also paints it behind the status/nav bars while Settings is open. */
        val BG = Color.parseColor("#0B0B0F")
    }
}
