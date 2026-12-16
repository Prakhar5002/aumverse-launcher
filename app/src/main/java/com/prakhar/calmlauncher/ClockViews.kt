package com.prakhar.calmlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View

/** Circle style: a thin ring filled to the battery level. Redrawn only when the level changes. */
class RingView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var progress = 0f
        set(v) { if (field != v) { field = v; invalidate() } }

    private val stroke get() = width * 0.035f
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.parseColor("#1E1E26") }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val box = RectF()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val a = context.getColor(R.color.ring_a)
        val b = context.getColor(R.color.ring_b)
        arc.shader = SweepGradient(w / 2f, h / 2f, intArrayOf(a, b, a), floatArrayOf(0f, 0.5f, 1f)).apply {
            setLocalMatrix(Matrix().apply { setRotate(-90f, w / 2f, h / 2f) })
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = stroke
        track.strokeWidth = s
        arc.strokeWidth = s
        box.set(s, s, width - s, height - s)
        canvas.drawArc(box, 0f, 360f, false, track)
        if (progress > 0f) canvas.drawArc(box, -90f, 360f * progress.coerceIn(0f, 1f), false, arc)
    }
}

/** Line-art weather icons drawn in code (no image assets, no emoji colours). */
class WeatherIconView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    enum class Kind { NONE, SUN, MOON, PARTLY, CLOUD, FOG, RAIN, SNOW, STORM }

    var kind = Kind.NONE
        set(v) { if (field != v) { field = v; invalidate() } }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val sunColor = Color.parseColor("#F5C04A")
    private val white = Color.parseColor("#F2F2F5")

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        p.strokeWidth = w * 0.06f
        when (kind) {
            Kind.NONE -> {}
            Kind.SUN -> sun(c, w * 0.5f, w * 0.5f, w * 0.2f)
            Kind.MOON -> moon(c, w)
            Kind.PARTLY -> { sun(c, w * 0.62f, w * 0.36f, w * 0.15f); cloud(c, w, w * 0.08f) }
            Kind.CLOUD -> cloud(c, w, 0f)
            Kind.FOG -> { cloud(c, w, -w * 0.08f); lines(c, w, w * 0.82f) }
            Kind.RAIN -> { cloud(c, w, -w * 0.1f); drops(c, w) }
            Kind.SNOW -> { cloud(c, w, -w * 0.1f); flakes(c, w) }
            Kind.STORM -> { cloud(c, w, -w * 0.1f); bolt(c, w) }
        }
    }

    private fun sun(c: Canvas, cx: Float, cy: Float, r: Float) {
        p.color = sunColor
        p.style = Paint.Style.FILL
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val x1 = cx + Math.cos(a).toFloat() * r * 1.45f
            val y1 = cy + Math.sin(a).toFloat() * r * 1.45f
            val x2 = cx + Math.cos(a).toFloat() * r * 1.85f
            val y2 = cy + Math.sin(a).toFloat() * r * 1.85f
            c.drawLine(x1, y1, x2, y2, p)
        }
    }

    private fun moon(c: Canvas, w: Float) {
        p.style = Paint.Style.FILL
        p.color = white
        c.drawCircle(w * 0.5f, w * 0.5f, w * 0.3f, p)
        p.color = Color.BLACK
        c.drawCircle(w * 0.62f, w * 0.4f, w * 0.26f, p)
    }

    private fun cloud(c: Canvas, w: Float, dy: Float) {
        p.style = Paint.Style.FILL
        p.color = white
        val base = w * 0.68f + dy
        c.drawCircle(w * 0.36f, base - w * 0.08f, w * 0.15f, p)
        c.drawCircle(w * 0.56f, base - w * 0.16f, w * 0.2f, p)
        c.drawRoundRect(w * 0.18f, base - w * 0.1f, w * 0.84f, base + w * 0.08f, w * 0.09f, w * 0.09f, p)
    }

    private fun lines(c: Canvas, w: Float, y: Float) {
        p.style = Paint.Style.STROKE
        p.color = white
        c.drawLine(w * 0.2f, y, w * 0.8f, y, p)
    }

    private fun drops(c: Canvas, w: Float) {
        p.style = Paint.Style.STROKE
        p.color = Color.parseColor("#8FB8FF")
        for (x in floatArrayOf(0.34f, 0.5f, 0.66f)) c.drawLine(w * x, w * 0.74f, w * (x - 0.05f), w * 0.9f, p)
    }

    private fun flakes(c: Canvas, w: Float) {
        p.style = Paint.Style.FILL
        p.color = white
        for (x in floatArrayOf(0.34f, 0.5f, 0.66f)) c.drawCircle(w * x, w * 0.84f, w * 0.04f, p)
    }

    private fun bolt(c: Canvas, w: Float) {
        p.style = Paint.Style.FILL
        p.color = sunColor
        val path = Path().apply {
            moveTo(w * 0.54f, w * 0.68f); lineTo(w * 0.4f, w * 0.86f); lineTo(w * 0.5f, w * 0.86f)
            lineTo(w * 0.44f, w * 0.99f); lineTo(w * 0.62f, w * 0.78f); lineTo(w * 0.52f, w * 0.78f); close()
        }
        c.drawPath(path, p)
    }
}

/** Battery outline that fills to the level: white normally, green while charging, red at 15% or less. */
class BatteryIconView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private var level = 1f
    private var charging = false
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.parseColor("#9A9AA3") }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val r = RectF()

    fun set(level: Float, charging: Boolean) {
        this.level = level.coerceIn(0f, 1f)
        this.charging = charging
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        val sw = h * 0.12f
        val nub = w * 0.08f
        outline.strokeWidth = sw
        r.set(sw / 2, sw / 2, w - nub - sw / 2, h - sw / 2)
        c.drawRoundRect(r, h * 0.25f, h * 0.25f, outline)
        // terminal nub
        fill.color = outline.color
        c.drawRoundRect(w - nub, h * 0.3f, w, h * 0.7f, nub / 2, nub / 2, fill)
        // level
        fill.color = when {
            charging -> Color.parseColor("#6FD38A")
            level <= 0.15f -> Color.parseColor("#FF6B6B")
            else -> Color.parseColor("#F2F2F5")
        }
        val inset = sw * 1.6f
        val inner = (r.width() - inset * 2) * level
        if (inner > 0f) c.drawRoundRect(r.left + inset, r.top + inset, r.left + inset + inner, r.bottom - inset, h * 0.12f, h * 0.12f, fill)
    }
}

/**
 * Vertical A–Z index for the app list (Niagara-style). The bar itself is a thin strip on the right edge;
 * while the finger is on it, nearby letters bulge out in a wave and a bubble shows the chosen letter.
 * The view is wider than the strip so the wave has room; touches that don't start on the strip pass through.
 * Animation runs only during interaction — nothing is drawn or scheduled when idle.
 */
class AlphabetBar(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var letters: List<String> = emptyList()
        set(v) { field = v; selected = -1; invalidate() }
    var onPick: ((Int) -> Unit)? = null
    /** Called when the finger lifts off the bar. */
    var onRelease: (() -> Unit)? = null
    /** Draw the big letter bubble next to the wave (off on home, where the app panel shows the letter). */
    var showBubble = true
    /**
     * Compact (app list): letters packed at most [maxStepDp] apart and anchored to the bottom of the view,
     * so the whole index sits within thumb reach. Off (home bar): letters spread over the full height.
     */
    var compact = false
        set(v) { field = v; invalidate() }
    var maxStepDp = 26f
    /** Letter size in compact mode, relative to the base 11sp. */
    var compactScale = 1.3f

    private val dens = context.resources.displayMetrics.density
    private val stripW = 26f * dens            // visible bar width at the right edge
    private val maxShift = 64f * dens          // how far the letter under the finger moves left
    private val spread = 2.6f                  // wave width, in letters
    private val baseSize = 11f * context.resources.displayMetrics.scaledDensity

    private var selected = -1
    private var touchY = 0f
    private var progress = 0f                  // 0 = flat bar, 1 = full wave
    private var animator: android.animation.ValueAnimator? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1C1C24") }
    private val bubbleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dens }
    private var muted = Color.parseColor("#7A7A84")
    private var bright = Color.parseColor("#F2F2F5")

    /** Dark letters for a light wallpaper (home bar), light letters otherwise. */
    fun setOnLight(onLight: Boolean) {
        muted = Color.parseColor(if (onLight) "#55555E" else "#7A7A84")
        bright = Color.parseColor(if (onLight) "#141418" else "#F2F2F5")
        invalidate()
    }
    private val accent = context.getColor(R.color.accent)

    private fun stepY(): Float {
        if (letters.isEmpty()) return 0f
        val even = height.toFloat() / letters.size
        return if (compact) minOf(even, maxStepDp * dens) else even
    }

    /** Top of the letter column in view coordinates (letters occupy [indexTop, height]). */
    val indexTop get() = top0()

    /** Where the first letter's slot starts (bottom-anchored when compact). */
    private fun top0() = if (compact) height - stepY() * letters.size else 0f

    override fun onDraw(c: Canvas) {
        if (letters.isEmpty()) return
        val step = stepY()
        val t0 = top0()
        val cx = width - stripW / 2f
        val p = progress
        letters.forEachIndexed { i, l ->
            val y = t0 + step * i + step / 2
            val d = (y - touchY) / (step * spread)
            val influence = (Math.exp((-d * d).toDouble()).toFloat()) * p
            paint.textSize = baseSize * (if (compact) compactScale else 1f) * (1f + 0.9f * influence)
            paint.color = when {
                i == selected && p > 0f -> accent
                influence > 0.05f -> blend(muted, bright, influence)
                else -> muted
            }
            val x = cx - influence * maxShift
            c.drawText(l, x, y - (paint.descent() + paint.ascent()) / 2, paint)
        }
        // Bubble with the chosen letter, floating left of the wave.
        if (showBubble && selected in letters.indices && p > 0f) {
            val r = 30f * dens
            val bx = cx - maxShift - 30f * dens - r
            val by = touchY.coerceIn(r, height - r)
            val alpha = (255 * p).toInt()
            bubble.alpha = alpha
            bubbleRing.color = accent; bubbleRing.alpha = alpha
            c.drawCircle(bx, by, r * (0.6f + 0.4f * p), bubble)
            c.drawCircle(bx, by, r * (0.6f + 0.4f * p), bubbleRing)
            paint.textSize = 28f * context.resources.displayMetrics.scaledDensity * (0.6f + 0.4f * p)
            paint.color = accent; paint.alpha = alpha
            c.drawText(letters[selected], bx, by - (paint.descent() + paint.ascent()) / 2, paint)
            paint.alpha = 255
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt(),
        )
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        if (!Motion.on) { progress = target; if (target == 0f) selected = -1; invalidate(); return }
        animator = android.animation.ValueAnimator.ofFloat(progress, target).apply {
            duration = if (target > progress) 160 else 260
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { if (target == 0f) { selected = -1; invalidate() } }
            })
            start()
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if (e.x < width - stripW * 1.6f) return false // not on the strip: let the list scroll
                if (e.y < top0() - stepY()) return false       // above the compact index: list area
                parent?.requestDisallowInterceptTouchEvent(true)
                touchY = e.y
                pick(e.y)
                animateTo(1f)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                touchY = e.y
                pick(e.y)
                invalidate()
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { animateTo(0f); onRelease?.invoke() }
        }
        return true
    }

    private fun pick(y: Float) {
        val step = stepY()
        if (step <= 0f) return
        val i = ((y - top0()) / step).toInt().coerceIn(0, letters.size - 1)
        if (i != selected) {
            selected = i
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            onPick?.invoke(i)
        }
    }
}
