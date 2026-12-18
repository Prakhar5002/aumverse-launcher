package com.prakhar.calmlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.OverScroller
import kotlin.math.abs

/**
 * Vertical pager for Focus mode's right half: full-size pages stacked top to bottom.
 * A clear vertical drag pages (with snapping); taps and horizontal drags (seek bars) reach the page.
 */
class VerticalPager(context: Context) : ViewGroup(context) {
    var onPageChanged: ((Int) -> Unit)? = null
    /** Endless: past the last page comes the first again (and the reverse). */
    var loop = false
    /** Called when the user starts dragging between pages (e.g. to show page dots). */
    var onScrollActivity: (() -> Unit)? = null
    /** Real page to land on once an animation through a wrapped (virtual) position ends. */
    private var pendingWrap: Int? = null
    var page = 0
        private set

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 4
    private val scroller = OverScroller(context)
    private var downX = 0f
    private var downY = 0f
    private var startScroll = 0
    private var paging = false
    private var tracker: VelocityTracker? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        for (i in 0 until childCount) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val h = b - t
        for (i in 0 until childCount) getChildAt(i).layout(0, i * h, r - l, (i + 1) * h)
        if (scroller.isFinished) scrollTo(0, page.coerceIn(0, (childCount - 1).coerceAtLeast(0)) * h)
    }

    fun setPage(i: Int, animate: Boolean = true) {
        val target = i.coerceIn(0, (childCount - 1).coerceAtLeast(0))
        val changed = target != page
        page = target
        val y = target * height
        if (animate && height > 0 && Motion.on) {
            scroller.startScroll(0, scrollY, 0, y - scrollY, 300)
            postInvalidateOnAnimation()
        } else {
            scrollTo(0, y)
        }
        if (changed) onPageChanged?.invoke(page)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(0, scroller.currY)
            applyWrap()
            postInvalidateOnAnimation()
        } else if (pendingWrap != null) finishWrap()
    }

    /** A tap during a snap animation stops it halfway: finish the snap to the current page. */
    private fun settleIfStuck() {
        if (scroller.isFinished && pendingWrap == null && height > 0 && scrollY != page * height) setPage(page)
    }

    /** While looping past an end, show the page from the other end right next to it. */
    private fun applyWrap() {
        val n = childCount
        if (!loop || n < 2 || height == 0) return
        val maxY = (n - 1) * height
        getChildAt(0).translationY = if (scrollY > maxY) (n * height).toFloat() else 0f
        getChildAt(n - 1).translationY = if (scrollY < 0) (-n * height).toFloat() else 0f
    }

    /** Animation through the wrap finished: jump to the real page (looks identical) and reset. */
    private fun finishWrap() {
        val real = pendingWrap ?: return
        pendingWrap = null
        for (i in 0 until childCount) getChildAt(i).translationY = 0f
        val changed = real != page
        page = real
        scrollTo(0, real * height)
        if (changed) onPageChanged?.invoke(page)
    }

    /** Settle on [t]; with [loop], -1 and childCount are virtual pages that wrap around. */
    private fun snapTo(t: Int) {
        val n = childCount
        if (loop && n >= 2 && (t < 0 || t >= n)) {
            pendingWrap = ((t % n) + n) % n
            if (Motion.on && height > 0) {
                scroller.startScroll(0, scrollY, 0, t * height - scrollY, 300)
                postInvalidateOnAnimation()
            } else finishWrap()
            return
        }
        setPage(t)
        // A slow drag that settles back on the same page still needs to snap.
        if (scroller.isFinished && scrollY != page * height) setPage(page)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (pendingWrap != null) { scroller.forceFinished(true); finishWrap() }
                downX = ev.x; downY = ev.y; startScroll = scrollY; paging = false
                scroller.forceFinished(true)
                tracker?.recycle(); tracker = VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(ev)
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dy) > slop * 2 && abs(dy) > abs(dx) * 1.3f) { paging = true; onScrollActivity?.invoke(); return true }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> settleIfStuck() // a tap went to a child
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                if (!paging && abs(ev.y - downY) > slop && abs(ev.y - downY) > abs(ev.x - downX)) paging = true
                if (paging) {
                    val maxY = (childCount - 1).coerceAtLeast(0) * height
                    val range = if (loop && childCount >= 2) -height..(childCount * height) else 0..maxY
                    scrollTo(0, (startScroll - (ev.y - downY)).toInt().coerceIn(range))
                    applyWrap()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!paging) settleIfStuck()
                if (paging) {
                    tracker?.computeCurrentVelocity(1000)
                    val vy = tracker?.yVelocity ?: 0f
                    snapTo(
                        when {
                            vy < -minFling -> page + 1
                            vy > minFling -> page - 1
                            else -> Math.floorDiv(scrollY + height / 2, height.coerceAtLeast(1))
                        },
                    )
                }
                paging = false
                tracker?.recycle(); tracker = null
            }
        }
        return true
    }
}

/** Vertical page dots (StandBy-style): current page is a brighter, larger dot. */
class PageDots(context: Context) : View(context) {
    var count = 0
        set(v) { field = v; requestLayout(); invalidate() }
    var current = 0
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((12 * d).toInt(), (count * 14 * d).toInt().coerceAtLeast(1))
    }

    override fun onDraw(c: Canvas) {
        for (i in 0 until count) {
            p.color = if (i == current) Color.WHITE else Color.argb(90, 255, 255, 255)
            c.drawCircle(width / 2f, (i * 14 + 7) * d, (if (i == current) 3.6f else 2.8f) * d, p)
        }
    }
}

/** "MM:SS" drawn as seven-segment digits (digital-clock look for the Pomodoro timer). */
class SevenSegmentView(context: Context) : View(context) {
    var text = "25:00"
        set(v) { if (v != field) { field = v; invalidate() } }
    var color = Color.WHITE
    /** Segment thickness and digit width multipliers (1 = the classic look). */
    var thickness = 1f
        set(v) { field = v; invalidate() }
    var widthScale = 1f
        set(v) { field = v; requestLayout(); invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    // Segments a..g as bits for 0-9.
    private val digits = intArrayOf(0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * 0.3f / widthScale).toInt()) // wider digits, same height
    }

    override fun onDraw(c: Canvas) {
        p.color = color
        val h = height.toFloat()
        val dw = h * 0.52f * widthScale // digit width
        val t = h * 0.085f * thickness  // segment thickness
        val gap = h * 0.16f * widthScale // between digits
        val colonW = h * 0.22f * widthScale
        val total = 4 * dw + 3 * gap + colonW
        var x = (width - total) / 2f
        for (ch in text) {
            if (ch == ':') {
                val cx = x + colonW / 2f - gap / 2f
                c.drawCircle(cx, h * 0.32f, t * 0.62f, p)
                c.drawCircle(cx, h * 0.68f, t * 0.62f, p)
                x += colonW
                continue
            }
            val bits = digits.getOrElse(ch - '0') { 0 }
            drawDigit(c, bits, x, dw, h, t)
            x += dw + gap
        }
    }

    private fun drawDigit(c: Canvas, bits: Int, x: Float, w: Float, h: Float, t: Float) {
        val mid = h / 2f
        val rad = t / 2f
        fun seg(on: Boolean, l: Float, tp: Float, rt: Float, bt: Float) {
            if (!on) return
            r.set(l, tp, rt, bt); c.drawRoundRect(r, rad, rad, p)
        }
        val inset = t * 0.6f
        seg(bits and 0x01 != 0, x + inset, 0f, x + w - inset, t)                     // a top
        seg(bits and 0x02 != 0, x + w - t, inset, x + w, mid - inset / 2)             // b top-right
        seg(bits and 0x04 != 0, x + w - t, mid + inset / 2, x + w, h - inset)         // c bottom-right
        seg(bits and 0x08 != 0, x + inset, h - t, x + w - inset, h)                   // d bottom
        seg(bits and 0x10 != 0, x, mid + inset / 2, x + t, h - inset)                 // e bottom-left
        seg(bits and 0x20 != 0, x, inset, x + t, mid - inset / 2)                     // f top-left
        seg(bits and 0x40 != 0, x + inset, mid - t / 2, x + w - inset, mid + t / 2)   // g middle
    }
}

/** Simple media/timer control glyphs, drawn so they look the same on every phone (no emoji fonts). */
class GlyphView(context: Context, kind: Kind) : View(context) {
    enum class Kind { PLAY, PAUSE, PREV, NEXT, RESET }

    var kind: Kind = kind
        set(v) { if (v != field) { field = v; invalidate() } }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = android.graphics.Path()
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) * 0.36f // glyph box
        val cx = width / 2f
        val cy = height / 2f
        path.reset()
        p.style = Paint.Style.FILL
        when (kind) {
            Kind.PLAY -> {
                path.moveTo(cx - s * 0.38f, cy - s * 0.5f); path.lineTo(cx + s * 0.5f, cy); path.lineTo(cx - s * 0.38f, cy + s * 0.5f); path.close()
                c.drawPath(path, p)
            }
            Kind.PAUSE -> {
                val bw = s * 0.28f; val rad = bw * 0.3f
                r.set(cx - s * 0.38f, cy - s * 0.5f, cx - s * 0.38f + bw, cy + s * 0.5f); c.drawRoundRect(r, rad, rad, p)
                r.set(cx + s * 0.38f - bw, cy - s * 0.5f, cx + s * 0.38f, cy + s * 0.5f); c.drawRoundRect(r, rad, rad, p)
            }
            Kind.PREV, Kind.NEXT -> {
                val dir = if (kind == Kind.NEXT) 1f else -1f
                path.moveTo(cx - dir * s * 0.42f, cy - s * 0.45f); path.lineTo(cx + dir * s * 0.3f, cy); path.lineTo(cx - dir * s * 0.42f, cy + s * 0.45f); path.close()
                c.drawPath(path, p)
                val bx = cx + dir * s * 0.38f
                r.set(bx - s * 0.07f, cy - s * 0.45f, bx + s * 0.07f, cy + s * 0.45f); c.drawRoundRect(r, s * 0.05f, s * 0.05f, p)
            }
            Kind.RESET -> {
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.13f
                val rad = s * 0.42f
                r.set(cx - rad, cy - rad, cx + rad, cy + rad)
                c.drawArc(r, -60f, 300f, false, p)
                // arrow head at the arc's start (top-right)
                val a = Math.toRadians(-60.0)
                val ax = cx + rad * Math.cos(a).toFloat(); val ay = cy + rad * Math.sin(a).toFloat()
                p.style = Paint.Style.FILL
                path.moveTo(ax + s * 0.2f, ay - s * 0.05f); path.lineTo(ax - s * 0.12f, ay - s * 0.2f); path.lineTo(ax - s * 0.02f, ay + s * 0.17f); path.close()
                c.drawPath(path, p)
            }
        }
    }
}

/** Small status icons for Focus mode's pills (Wi-Fi, mobile data, Bluetooth, headphones, DND, airplane, battery). */
class StatusIconView(context: Context, val kind: Kind, private val level: Int = 100, private val charging: Boolean = false) : View(context) {
    enum class Kind { WIFI, CELL, BLUETOOTH, HEADPHONES, DND, AIRPLANE, BATTERY, TIMER }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = android.graphics.Path()
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        path.reset()
        p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.1f
        when (kind) {
            Kind.WIFI -> {
                p.style = Paint.Style.FILL
                // three arcs as filled wedges + dot
                for ((i, rad) in listOf(0.46f, 0.32f, 0.18f).withIndex()) {
                    p.style = Paint.Style.STROKE
                    r.set(cx - s * rad, cy + s * 0.28f - s * rad, cx + s * rad, cy + s * 0.28f + s * rad)
                    if (i < 3) c.drawArc(r, 225f, 90f, false, p)
                }
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy + s * 0.24f, s * 0.07f, p)
            }
            Kind.CELL -> {
                p.style = Paint.Style.FILL
                val bw = s * 0.13f
                for (i in 0 until 4) {
                    val x = cx - s * 0.32f + i * s * 0.19f
                    val top = cy + s * 0.3f - s * (0.18f + i * 0.14f)
                    r.set(x, top, x + bw, cy + s * 0.3f); c.drawRoundRect(r, bw * 0.3f, bw * 0.3f, p)
                }
            }
            Kind.BLUETOOTH -> {
                val h = s * 0.36f; val w = s * 0.2f
                path.moveTo(cx - w, cy - h * 0.5f); path.lineTo(cx + w, cy + h * 0.5f); path.lineTo(cx, cy + h)
                path.lineTo(cx, cy - h); path.lineTo(cx + w, cy - h * 0.5f); path.lineTo(cx - w, cy + h * 0.5f)
                c.drawPath(path, p)
            }
            Kind.HEADPHONES -> {
                val rad = s * 0.3f
                r.set(cx - rad, cy - rad, cx + rad, cy + rad); c.drawArc(r, 180f, 180f, false, p)
                p.style = Paint.Style.FILL
                r.set(cx - rad - s * 0.06f, cy, cx - rad + s * 0.12f, cy + s * 0.3f); c.drawRoundRect(r, s * 0.05f, s * 0.05f, p)
                r.set(cx + rad - s * 0.12f, cy, cx + rad + s * 0.06f, cy + s * 0.3f); c.drawRoundRect(r, s * 0.05f, s * 0.05f, p)
            }
            Kind.DND -> {
                p.style = Paint.Style.FILL
                // crescent moon: big disc minus offset disc
                path.addCircle(cx, cy, s * 0.32f, android.graphics.Path.Direction.CW)
                val cut = android.graphics.Path().apply { addCircle(cx + s * 0.16f, cy - s * 0.12f, s * 0.27f, android.graphics.Path.Direction.CW) }
                path.op(cut, android.graphics.Path.Op.DIFFERENCE)
                c.drawPath(path, p)
            }
            Kind.AIRPLANE -> {
                p.style = Paint.Style.FILL
                val u = s * 0.4f
                path.moveTo(cx, cy - u); path.lineTo(cx + u * 0.12f, cy - u * 0.2f); path.lineTo(cx + u, cy + u * 0.25f)
                path.lineTo(cx + u * 0.12f, cy + u * 0.05f); path.lineTo(cx + u * 0.12f, cy + u * 0.6f); path.lineTo(cx + u * 0.35f, cy + u * 0.85f)
                path.lineTo(cx - u * 0.35f, cy + u * 0.85f); path.lineTo(cx - u * 0.12f, cy + u * 0.6f); path.lineTo(cx - u * 0.12f, cy + u * 0.05f)
                path.lineTo(cx - u, cy + u * 0.25f); path.lineTo(cx - u * 0.12f, cy - u * 0.2f); path.close()
                c.drawPath(path, p)
            }
            Kind.TIMER -> {
                val rad = s * 0.32f
                c.drawCircle(cx, cy + s * 0.04f, rad, p)
                c.drawLine(cx, cy + s * 0.04f, cx, cy - rad * 0.55f, p)
                c.drawLine(cx, cy + s * 0.04f, cx + rad * 0.45f, cy + s * 0.04f, p)
                c.drawLine(cx - s * 0.1f, cy - rad - s * 0.08f, cx + s * 0.1f, cy - rad - s * 0.08f, p)
            }
            Kind.BATTERY -> {
                p.strokeWidth = s * 0.08f
                val bw = s * 0.36f; val bh = s * 0.6f
                r.set(cx - bw / 2, cy - bh / 2 + s * 0.04f, cx + bw / 2, cy + bh / 2 + s * 0.04f); c.drawRoundRect(r, s * 0.07f, s * 0.07f, p)
                p.style = Paint.Style.FILL
                r.set(cx - s * 0.08f, cy - bh / 2 - s * 0.04f, cx + s * 0.08f, cy - bh / 2 + s * 0.03f); c.drawRect(r, p)
                val inner = (bh - s * 0.16f) * (level.coerceIn(0, 100) / 100f)
                if (charging) p.color = Color.parseColor("#7CE38B")
                r.set(cx - bw / 2 + s * 0.08f, cy + bh / 2 + s * 0.04f - s * 0.08f - inner, cx + bw / 2 - s * 0.08f, cy + bh / 2 + s * 0.04f - s * 0.08f)
                c.drawRoundRect(r, s * 0.03f, s * 0.03f, p)
                p.color = Color.WHITE
            }
        }
    }
}

/**
 * StandBy-style analog clock: 60 ticks (white at the hours), numerals 1–12, white rounded hour/minute hands
 * with a thin neck at the centre, and an orange second hand. Redrawn by the caller once a second.
 */
class AnalogFaceView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val orange = Color.rgb(255, 159, 10)

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f * 0.96f
        // Ticks
        for (i in 0 until 60) {
            val hour = i % 5 == 0
            val a = Math.toRadians(i * 6.0)
            val sin = Math.sin(a).toFloat(); val cos = Math.cos(a).toFloat()
            p.color = if (hour) Color.WHITE else Color.argb(110, 255, 255, 255)
            p.strokeWidth = r * (if (hour) 0.022f else 0.016f)
            val inner = r * (if (hour) 0.9f else 0.92f)
            c.drawLine(cx + inner * sin, cy - inner * cos, cx + r * sin, cy - r * cos, p)
        }
        // Numerals
        text.textSize = r * 0.2f
        for (n in 1..12) {
            val a = Math.toRadians(n * 30.0)
            val rr = r * 0.74f
            val x = cx + rr * Math.sin(a).toFloat()
            val y = cy - rr * Math.cos(a).toFloat() - (text.descent() + text.ascent()) / 2
            c.drawText(n.toString(), x, y, text)
        }
        val now = java.util.Calendar.getInstance()
        val (ha, ma) = ClockMath.handAngles(now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE))
        val sa = now.get(java.util.Calendar.SECOND) * 6f
        fun hand(deg: Float, len: Float, w: Float) {
            val a = Math.toRadians(deg.toDouble())
            val sin = Math.sin(a).toFloat(); val cos = Math.cos(a).toFloat()
            p.color = Color.WHITE
            // thin neck, then the thick rounded blade
            p.strokeWidth = r * 0.02f
            c.drawLine(cx, cy, cx + r * 0.16f * sin, cy - r * 0.16f * cos, p)
            p.strokeWidth = w
            c.drawLine(cx + r * 0.16f * sin, cy - r * 0.16f * cos, cx + len * sin, cy - len * cos, p)
        }
        hand(ha + (now.get(java.util.Calendar.SECOND) / 120f), r * 0.5f, r * 0.055f)
        hand(ma + now.get(java.util.Calendar.SECOND) * 0.1f, r * 0.82f, r * 0.055f)
        // Centre ring + orange second hand
        p.color = Color.WHITE; p.style = Paint.Style.FILL
        c.drawCircle(cx, cy, r * 0.045f, p)
        val a = Math.toRadians(sa.toDouble())
        val sin = Math.sin(a).toFloat(); val cos = Math.cos(a).toFloat()
        p.color = orange; p.strokeWidth = r * 0.012f
        c.drawLine(cx - r * 0.15f * sin, cy + r * 0.15f * cos, cx + r * 0.9f * sin, cy - r * 0.9f * cos, p)
        c.drawCircle(cx, cy, r * 0.025f, p)
        p.color = Color.BLACK
        c.drawCircle(cx, cy, r * 0.011f, p)
    }
}
