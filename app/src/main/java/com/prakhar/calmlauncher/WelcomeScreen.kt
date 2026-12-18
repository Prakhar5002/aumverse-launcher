package com.prakhar.calmlauncher

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * First-run chooser: a card over the live home screen with one big option per UI. Picking one switches the
 * real home behind the card at once (that's the preview); Continue keeps it. Changeable later in Settings.
 */
class WelcomeScreen(
    private val activity: Activity,
    initial: String,
    /** Switch the live home to this UI ("minimal" / "ios"). */
    private val onPick: (String) -> Unit,
    /** The user chose: close the card. */
    private val onDone: () -> Unit,
) {
    /** One UI style. Add a row here (and a drawing in [Preview]) when a new UI ships: the strip scrolls. */
    private data class Option(val id: String, val name: String, val tagline: String)
    private val options = listOf(
        Option("minimal", "Minimal", "Calm, text-first home: open what you need, then put the phone down."),
        Option("ios", "iOS", "Pages, dock, folders, App Library and widgets, like an iPhone."),
    )

    private val res = activity.resources
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, res.displayMetrics)
    private fun dpi(v: Float) = dp(v).toInt()
    private val gold = activity.getColor(R.color.accent)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var current = if (initial == "ios") "ios" else "minimal"
    private val tiles = HashMap<String, View>()
    private val checks = HashMap<String, View>()
    private val continueBtn = TextView(activity)
    private val tagline = TextView(activity)
    private lateinit var sheet: LinearLayout
    private lateinit var peekPill: TextView
    private lateinit var livePill: TextView
    private var collapsed = false

    val view: View = build()

    private fun build(): View {
        val root = FrameLayout(activity).apply {
            isClickable = true // home behind is for looking at, not touching, until the user continues
            setOnClickListener { setCollapsed(!collapsed) } // tap the preview: hide / show the card
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(150, 0, 0, 0)))
        }
        livePill = TextView(activity).apply {
            text = "●  Live preview · tap to see it full screen"
            setTextColor(Color.WHITE); textSize = 12f
            typeface = medium
            setPadding(dpi(14f), dpi(7f), dpi(14f), dpi(7f))
            background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(Color.argb(150, 20, 20, 26)); setStroke(dpi(1f), Color.argb(60, 255, 255, 255)) }
        }
        root.addView(livePill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpi(10f), 0, dpi(16f))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(dp(28f), dp(28f), dp(28f), dp(28f), 0f, 0f, 0f, 0f)
                setColor(Color.rgb(18, 18, 24))
            }
            isClickable = true
        }
        // Handle: tap to tuck the card away
        sheet.addView(View(activity).apply {
            background = GradientDrawable().apply { cornerRadius = dp(3f); setColor(Color.argb(70, 255, 255, 255)) }
        }, LinearLayout.LayoutParams(dpi(36f), dpi(5f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dpi(12f) })
        val side = dpi(20f)
        sheet.addView(TextView(activity).apply {
            text = "WELCOME TO AUMVERSE"; setTextColor(gold); textSize = 11f; letterSpacing = 0.18f; typeface = medium
            setPadding(side, 0, side, 0)
        })
        sheet.addView(TextView(activity).apply {
            text = "Choose your home"; setTextColor(Color.WHITE); textSize = 22f; typeface = medium
            setPadding(side, dpi(2f), side, 0)
        })

        // Style strip: small tiles that scroll sideways (room for more UIs).
        val strip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(side, 0, side, 0) }
        options.forEachIndexed { i, o ->
            strip.addView(tile(o), LinearLayout.LayoutParams(dpi(112f), -2).apply { if (i > 0) marginStart = dpi(10f) })
        }
        sheet.addView(android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false
            addView(strip)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(14f) })

        tagline.apply {
            setTextColor(Color.argb(170, 255, 255, 255)); textSize = 13f; minLines = 2; setLineSpacing(0f, 1.1f)
            setPadding(side, 0, side, 0)
        }
        sheet.addView(tagline, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(12f) })

        continueBtn.apply {
            setTextColor(Color.rgb(24, 20, 12)); textSize = 16f; gravity = Gravity.CENTER; typeface = medium
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(60, 0, 0, 0)),
                GradientDrawable().apply { cornerRadius = dp(26f); setColor(gold) }, null)
            setOnClickListener { finish() }
        }
        sheet.addView(continueBtn, LinearLayout.LayoutParams(-1, dpi(52f)).apply { setMargins(side, dpi(14f), side, 0) })
        sheet.addView(TextView(activity).apply {
            text = "No ads, no tracking: your data stays on your phone.\nYou can switch styles any time in Settings."
            setTextColor(Color.argb(110, 255, 255, 255)); textSize = 11.5f; gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(8f) })
        root.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        // Shown while the card is tucked away: brings it back.
        peekPill = TextView(activity).apply {
            text = "▴  Choose your home"; setTextColor(Color.rgb(24, 20, 12)); textSize = 15f; typeface = medium
            setPadding(dpi(22f), dpi(12f), dpi(22f), dpi(12f))
            background = GradientDrawable().apply { cornerRadius = dp(26f); setColor(gold) }
            elevation = dp(6f)
            visibility = View.GONE
            setOnClickListener { setCollapsed(false) }
        }
        root.addView(peekPill, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            (livePill.layoutParams as FrameLayout.LayoutParams).topMargin = bars.top + dpi(12f)
            (peekPill.layoutParams as FrameLayout.LayoutParams).bottomMargin = bars.bottom + dpi(20f)
            sheet.setPadding(bars.left, dpi(10f), bars.right, dpi(16f) + bars.bottom)
            livePill.requestLayout(); peekPill.requestLayout()
            insets
        }
        select(current, animate = false)

        // Entrance: the card rises, the pill fades in.
        sheet.translationY = dp(360f); sheet.alpha = 0f
        sheet.animate().translationY(0f).alpha(1f).setDuration(480).setStartDelay(150).setInterpolator(DecelerateInterpolator(2.2f)).start()
        livePill.alpha = 0f
        livePill.animate().alpha(1f).setDuration(400).setStartDelay(500).start()
        return root
    }

    private fun tile(o: Option): View {
        val check = ImageView(activity).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.rgb(24, 20, 12))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(gold) }
            val p = dpi(3f); setPadding(p, p, p, p)
        }
        checks[o.id] = check
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpi(8f), dpi(10f), dpi(8f), dpi(10f))
            contentDescription = "${o.name}. ${o.tagline}"
            setOnClickListener { select(o.id, animate = true) }
            addView(FrameLayout(activity).apply {
                addView(Preview(activity, o.id), FrameLayout.LayoutParams(-1, dpi(116f)))
                addView(check, FrameLayout.LayoutParams(dpi(20f), dpi(20f), Gravity.TOP or Gravity.END))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(TextView(activity).apply {
                text = o.name; setTextColor(Color.WHITE); textSize = 14f; typeface = medium; gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(8f) })
        }
        tiles[o.id] = box
        return box
    }

    private fun select(id: String, animate: Boolean) {
        val changed = id != current
        current = id
        options.forEach { o ->
            val on = o.id == id
            tiles[o.id]?.apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(20f)
                    setColor(if (on) Color.argb(36, Color.red(gold), Color.green(gold), Color.blue(gold)) else Color.argb(14, 255, 255, 255))
                    setStroke(dpi(if (on) 2f else 1f), if (on) gold else Color.argb(40, 255, 255, 255))
                }
                isSelected = on
                stateDescription = if (on) "Selected" else "Not selected"
                if (animate && on) {
                    scaleX = 0.94f; scaleY = 0.94f
                    animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator(2f)).start()
                }
            }
            checks[o.id]?.apply {
                if (on && animate) { scaleX = 0f; scaleY = 0f; visibility = View.VISIBLE; animate().scaleX(1f).scaleY(1f).setDuration(220).start() }
                else visibility = if (on) View.VISIBLE else View.INVISIBLE
            }
        }
        val o = options.first { it.id == id }
        tagline.text = o.tagline
        continueBtn.text = "Continue with ${o.name}"
        if (changed) onPick(id)
    }

    /** Tuck the card away to see the whole live home, or bring it back. */
    private fun setCollapsed(c: Boolean) {
        if (c == collapsed) return
        collapsed = c
        if (c) {
            sheet.animate().translationY(sheet.height.toFloat()).setDuration(260).setInterpolator(DecelerateInterpolator()).start()
            livePill.animate().alpha(0f).setDuration(200).start()
            peekPill.alpha = 0f; peekPill.visibility = View.VISIBLE
            peekPill.animate().alpha(1f).setStartDelay(180).setDuration(200).start()
        } else {
            sheet.animate().translationY(0f).setDuration(300).setInterpolator(DecelerateInterpolator(2f)).start()
            livePill.animate().alpha(1f).setDuration(200).start()
            peekPill.animate().alpha(0f).setStartDelay(0).setDuration(150).withEndAction { peekPill.visibility = View.GONE }.start()
        }
    }

    /** Back or Continue: keep the current choice. Back with the card tucked away just brings it back. */
    fun back() { if (collapsed) setCollapsed(false) else finish() }

    fun finish() {
        view.isClickable = false
        view.animate().alpha(0f).setDuration(220).withEndAction { onDone() }.start()
    }

    /** A small drawn phone showing the gist of each UI. */
    private class Preview(context: android.content.Context, private val kind: String) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val accent = context.getColor(R.color.accent)
        private var screen: LinearGradient? = null // made once per size, not on every frame

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            screen = LinearGradient(0f, 0f, 0f, h.toFloat(),
                if (kind == "ios") intArrayOf(Color.rgb(58, 74, 120), Color.rgb(40, 28, 64)) else intArrayOf(Color.rgb(46, 44, 40), Color.rgb(14, 14, 16)),
                null, Shader.TileMode.CLAMP)
        }
        private val tileColors = intArrayOf(
            Color.rgb(255, 94, 87), Color.rgb(255, 189, 46), Color.rgb(52, 199, 89), Color.rgb(10, 132, 255),
            Color.rgb(175, 82, 222), Color.rgb(255, 55, 95), Color.rgb(90, 200, 250), Color.rgb(255, 149, 0),
        )

        override fun onDraw(c: Canvas) {
            // Phone body, centred, with a wallpaper-ish gradient screen.
            val h = height.toFloat()
            val w = h * 0.5f
            val left = (width - w) / 2f
            r.set(left, 0f, left + w, h)
            p.style = Paint.Style.FILL
            p.shader = screen
            c.drawRoundRect(r, 16 * d, 16 * d, p)
            p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = Color.argb(90, 255, 255, 255)
            c.drawRoundRect(r, 16 * d, 16 * d, p)
            p.style = Paint.Style.FILL
            if (kind == "ios") drawIos(c, left, w, h) else drawMinimal(c, left, w, h)
        }

        private fun drawMinimal(c: Canvas, left: Float, w: Float, h: Float) {
            val pad = w * 0.12f
            // Big clock + accent line + date
            p.color = Color.WHITE; p.textSize = w * 0.3f; p.typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
            c.drawText("9:41", left + pad, h * 0.24f, p)
            p.color = accent
            r.set(left + pad, h * 0.29f, left + pad + w * 0.16f, h * 0.29f + 1.5f * d); c.drawRect(r, p)
            p.color = Color.argb(140, 255, 255, 255)
            r.set(left + pad, h * 0.33f, left + pad + w * 0.42f, h * 0.33f + 3 * d); c.drawRoundRect(r, 2 * d, 2 * d, p)
            // A few favourite apps: icon dot + name bar, right-aligned like a Niagara list
            val names = floatArrayOf(0.34f, 0.26f, 0.38f, 0.3f)
            for (i in names.indices) {
                val y = h * (0.56f + i * 0.085f)
                p.color = tileColors[i * 2]
                c.drawCircle(left + w * 0.42f, y, w * 0.035f, p)
                p.color = Color.argb(210, 255, 255, 255)
                r.set(left + w * 0.5f, y - 2.2f * d, left + w * (0.5f + names[i]), y + 2.2f * d); c.drawRoundRect(r, 2 * d, 2 * d, p)
            }
            // Bottom corner buttons
            p.color = Color.argb(60, 255, 255, 255)
            c.drawCircle(left + w * 0.18f, h * 0.92f, w * 0.06f, p)
            c.drawCircle(left + w * 0.82f, h * 0.92f, w * 0.06f, p)
        }

        private fun drawIos(c: Canvas, left: Float, w: Float, h: Float) {
            val cols = 4
            val pad = w * 0.1f
            val gap = w * 0.06f
            val s = (w - 2 * pad - (cols - 1) * gap) / cols
            // A widget on top, then a grid of app tiles
            p.color = Color.argb(70, 255, 255, 255)
            r.set(left + pad, h * 0.08f, left + w - pad, h * 0.08f + s * 1.3f); c.drawRoundRect(r, s * 0.3f, s * 0.3f, p)
            var k = 0
            for (row in 0 until 3) for (col in 0 until cols) {
                val x = left + pad + col * (s + gap)
                val y = h * 0.08f + s * 1.3f + gap * 1.6f + row * (s + gap * 1.4f)
                p.color = tileColors[k++ % tileColors.size]
                r.set(x, y, x + s, y + s); c.drawRoundRect(r, s * 0.26f, s * 0.26f, p)
            }
            // Dock
            p.color = Color.argb(70, 255, 255, 255)
            r.set(left + pad * 0.6f, h * 0.83f, left + w - pad * 0.6f, h * 0.95f); c.drawRoundRect(r, w * 0.08f, w * 0.08f, p)
            for (col in 0 until cols) {
                val x = left + pad + col * (s + gap)
                p.color = tileColors[(col + 3) % tileColors.size]
                r.set(x, h * 0.89f - s / 2, x + s, h * 0.89f + s / 2); c.drawRoundRect(r, s * 0.26f, s * 0.26f, p)
            }
        }
    }
}
