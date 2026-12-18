package com.prakhar.calmlauncher

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A short first-run tour (three tips for the chosen UI) over the live home: an animated finger shows each
 * gesture, a card explains it. Skip / Back end it at any point.
 */
class TourScreen(
    private val activity: Activity,
    uiId: String,
    private val onDone: () -> Unit,
) {
    private enum class Gesture { UP, DOWN, SIDEWAYS, HOLD }
    private data class Tip(val gesture: Gesture, val title: String, val body: String)

    private val tips = if (uiId == "ios") listOf(
        Tip(Gesture.SIDEWAYS, "Swipe for more", "Left for your widgets (Today View), right for the App Library with every app sorted into folders."),
        Tip(Gesture.DOWN, "Swipe down to search", "Find any app, contact or setting in a moment."),
        Tip(Gesture.HOLD, "Hold empty space to edit", "Rearrange apps and widgets. Settings is in the bar that appears at the bottom."),
    ) else listOf(
        Tip(Gesture.UP, "Swipe up for all your apps", "Search, or slide along the A–Z bar on the right edge."),
        Tip(Gesture.SIDEWAYS, "Swipe left to call, right for the camera", "The corner buttons do the same. Change any of them in Settings."),
        Tip(Gesture.HOLD, "Hold empty space to make it yours", "Move the clock and apps, tap the pencil for clock styles, and find Wallpaper, Widgets and Settings."),
    )

    private val res = activity.resources
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, res.displayMetrics)
    private fun dpi(v: Float) = dp(v).toInt()
    private val gold = activity.getColor(R.color.accent)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var step = 0
    private var finished = false

    private val finger = FingerView(activity)
    private val title = TextView(activity)
    private val body = TextView(activity)
    private val dots = LinearLayout(activity)
    private val next = TextView(activity)
    private val card = LinearLayout(activity)

    val view: View = build()

    private fun build(): View {
        val root = FrameLayout(activity).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            isClickable = true
        }
        root.addView(finger, FrameLayout.LayoutParams(-1, -1))

        card.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(22f), dpi(20f), dpi(22f), dpi(16f))
            background = GradientDrawable().apply { cornerRadius = dp(28f); setColor(Color.rgb(18, 18, 24)) }
            isClickable = true
        }
        dots.orientation = LinearLayout.HORIZONTAL
        tips.indices.forEach { dots.addView(View(activity), LinearLayout.LayoutParams(dpi(6f), dpi(6f)).apply { marginEnd = dpi(6f) }) }
        card.addView(dots)
        title.apply { setTextColor(Color.WHITE); textSize = 20f; typeface = medium }
        card.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(14f) })
        body.apply { setTextColor(Color.argb(170, 255, 255, 255)); textSize = 14f; setLineSpacing(0f, 1.15f) }
        card.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(6f) })

        val buttons = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        buttons.addView(TextView(activity).apply {
            text = "Skip"; setTextColor(Color.argb(160, 255, 255, 255)); textSize = 15f; typeface = medium
            setPadding(dpi(4f), dpi(12f), dpi(16f), dpi(12f))
            setOnClickListener { finish() }
        })
        buttons.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        next.apply {
            setTextColor(Color.rgb(24, 20, 12)); textSize = 15f; typeface = medium; gravity = Gravity.CENTER
            setPadding(dpi(26f), 0, dpi(26f), 0)
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(60, 0, 0, 0)),
                GradientDrawable().apply { cornerRadius = dp(24f); setColor(gold) }, null)
            setOnClickListener { if (step < tips.size - 1) show(step + 1) else finish() }
        }
        buttons.addView(next, LinearLayout.LayoutParams(-2, dpi(46f)))
        card.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(16f) })

        root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            (card.layoutParams as FrameLayout.LayoutParams).setMargins(dpi(12f) + bars.left, 0, dpi(12f) + bars.right, dpi(12f) + bars.bottom)
            card.requestLayout()
            insets
        }
        show(0)
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(250).start()
        card.translationY = dp(60f)
        card.animate().translationY(0f).setDuration(350).setInterpolator(DecelerateInterpolator(2f)).start()
        return root
    }

    private fun show(i: Int) {
        step = i
        val t = tips[i]
        title.text = t.title
        body.text = t.body
        next.text = if (i == tips.size - 1) "Got it" else "Next"
        for (k in 0 until dots.childCount) {
            val on = k == i
            val v = dots.getChildAt(k)
            (v.layoutParams as LinearLayout.LayoutParams).width = dpi(if (on) 18f else 6f)
            v.background = GradientDrawable().apply { cornerRadius = dp(3f); setColor(if (on) gold else Color.argb(70, 255, 255, 255)) }
            v.requestLayout()
        }
        finger.play(t.gesture)
        if (i > 0) {
            title.alpha = 0f; body.alpha = 0f
            title.animate().alpha(1f).setDuration(200).start()
            body.animate().alpha(1f).setDuration(260).start()
        }
    }

    /** Skip, Back, or the last tip's "Got it". */
    fun finish() {
        if (finished) return
        finished = true
        finger.stop()
        view.animate().alpha(0f).setDuration(200).withEndAction { onDone() }.start()
    }

    /** A fingertip that acts out the gesture, on a loop, above the card. */
    private inner class FingerView(context: android.content.Context) : View(context) {
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
        private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
        private var gesture = Gesture.UP
        private var t = 0f
        private var anim: ValueAnimator? = null

        fun play(g: Gesture) {
            gesture = g
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (g == Gesture.SIDEWAYS) 2600 else 1700
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        fun stop() { anim?.cancel() }

        override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = (height - card.height) * 0.48f // centred in the space above the card
            val r = dp(20f)
            val reach = dp(110f)
            fun ease(x: Float) = (1 - (1 - x) * (1 - x))
            fun fingerAt(x: Float, y: Float, alpha: Float, fromX: Float, fromY: Float) {
                trail.strokeWidth = r * 1.3f
                trail.alpha = (alpha * 50).toInt()
                c.drawLine(fromX, fromY, x, y, trail)
                dot.alpha = (alpha * 235).toInt()
                c.drawCircle(x, y, r, dot)
            }
            when (gesture) {
                Gesture.UP, Gesture.DOWN -> {
                    // press (0–.15), slide (.15–.75), lift/fade (.75–1)
                    val dir = if (gesture == Gesture.UP) -1 else 1
                    val p = ((t - 0.15f) / 0.6f).coerceIn(0f, 1f)
                    val startY = cy - dir * reach / 2
                    val y = startY + dir * reach * ease(p)
                    val a = when { t < 0.15f -> t / 0.15f; t > 0.75f -> 1 - (t - 0.75f) / 0.25f; else -> 1f }
                    fingerAt(cx, y, a, cx, startY)
                }
                Gesture.SIDEWAYS -> {
                    // first half: swipe left; second half: swipe right
                    val half = if (t < 0.5f) t * 2 else (t - 0.5f) * 2
                    val dir = if (t < 0.5f) -1 else 1
                    val p = ((half - 0.15f) / 0.6f).coerceIn(0f, 1f)
                    val startX = cx - dir * reach / 2
                    val x = startX + dir * reach * ease(p)
                    val a = when { half < 0.15f -> half / 0.15f; half > 0.75f -> 1 - (half - 0.75f) / 0.25f; else -> 1f }
                    fingerAt(x, cy, a, startX, cy)
                }
                Gesture.HOLD -> {
                    // finger rests; rings ripple out to show "hold"
                    dot.alpha = 235
                    c.drawCircle(cx, cy, r, dot)
                    for (k in 0 until 2) {
                        val q = (t + k * 0.5f) % 1f
                        ring.strokeWidth = dp(2f)
                        ring.alpha = ((1 - q) * 180).toInt()
                        c.drawCircle(cx, cy, r + dp(36f) * q, ring)
                    }
                }
            }
        }
    }
}
