package com.prakhar.calmlauncher.ios

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.OverScroller
import com.prakhar.calmlauncher.AppEntry
import kotlin.math.abs

/**
 * Horizontal pager (framework-only): children are full-size pages laid side by side.
 * Horizontal drags page with snapping; a clear downward swipe calls [onSwipeDownStart] (iOS search), decided in
 * dispatchTouchEvent so it works over scrolling content but never steals a drag that starts on a widget.
 */
class PagerView(context: Context) : ViewGroup(context) {
    var onPageChanged: ((Int) -> Unit)? = null
    /** false = let the page scroll instead (e.g. App Library scrolled down). */
    var canSwipeDown: (() -> Boolean)? = null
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
    private val topExclusion = 48f * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        for (i in 0 until childCount) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        for (i in 0 until childCount) getChildAt(i).layout(i * w, 0, (i + 1) * w, b - t)
        if (changed && scroller.isFinished) scrollTo(page * w, 0)
    }

    fun setPage(i: Int, animate: Boolean = true) {
        val target = i.coerceIn(0, (childCount - 1).coerceAtLeast(0))
        val changed = target != page
        page = target
        val x = target * width
        if (animate && width > 0 && com.prakhar.calmlauncher.Motion.on) {
            scroller.startScroll(scrollX, 0, x - scrollX, 0, 280)
            postInvalidateOnAnimation()
        } else {
            scrollTo(x, 0)
        }
        if (changed) onPageChanged?.invoke(page)
    }

    /** Every horizontal scroll step, including drags and animations (scrollX in px). */
    var onScroll: ((Int) -> Unit)? = null

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScroll?.invoke(l)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            postInvalidateOnAnimation()
        }
    }

    private var dDownX = 0f
    private var dDownY = 0f
    private var swipeDownFired = false
    private var swipeAllowed = true

    /**
     * Swipe down is checked here, before children: a scrolling page (the App Library) would otherwise claim the
     * drag before onInterceptTouchEvent sees it. Only a clear downward swipe; everything else passes through.
     */
    /** Interactive swipe down (iOS): start once it's a clear downward swipe, then follow the finger. */
    var onSwipeDownStart: (() -> Unit)? = null
    /** Distance dragged down (px) since the swipe started. */
    var onSwipeDownDrag: ((Float) -> Unit)? = null
    /** Finger lifted: vertical velocity in px/s (positive = downward). */
    var onSwipeDownEnd: ((Float) -> Unit)? = null
    private var swipeStartY = 0f
    /** Optional swipe-up action (decided at touch-down via [canSwipeUp]); fires once per gesture. */
    var onSwipeUp: (() -> Unit)? = null
    var canSwipeUp: (() -> Boolean)? = null
    private var swipeUpAllowed = false
    /** True when a touch at these screen coordinates starts on a widget: then neither swipe fires (lists can scroll). */
    var isOnWidget: ((Float, Float) -> Boolean)? = null
    private var swipeUpFired = false
    private var swipeTracker: VelocityTracker? = null
    /** Set mid-touch by a child that took the gesture (App Library folder drag): no swipe up/down this touch. */
    var gesturesHeld = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            // Decided at touch-down: if the page was scrolled, this drag scrolls it back instead of opening search.
            MotionEvent.ACTION_DOWN -> {
                val onWidget = isOnWidget?.invoke(ev.rawX, ev.rawY) == true
                gesturesHeld = false
                dDownX = ev.x; dDownY = ev.y; swipeDownFired = false; swipeAllowed = !onWidget && canSwipeDown?.invoke() != false
                swipeUpFired = false; swipeUpAllowed = !onWidget && onSwipeUp != null && canSwipeUp?.invoke() == true
                swipeTracker?.recycle(); swipeTracker = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_MOVE -> if (!swipeDownFired && !swipeUpFired && !paging && !gesturesHeld) {
                val dx = ev.x - dDownX
                val dy = ev.y - dDownY
                if (swipeUpAllowed && -dy > slop * 3 && -dy > abs(dx) * 1.5f) {
                    swipeUpFired = true
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel); cancel.recycle()
                    onSwipeUp?.invoke()
                }
                if (dy > slop * 3 && dy > abs(dx) * 1.5f && dDownY > topExclusion && swipeAllowed) {
                    swipeDownFired = true
                    swipeStartY = ev.y
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel); cancel.recycle()
                    onSwipeDownStart?.invoke()
                }
            }
        }
        swipeTracker?.addMovement(ev)
        if (swipeUpFired) { // rest of the gesture is ours
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) { swipeUpFired = false; swipeTracker?.recycle(); swipeTracker = null }
            return true
        }
        if (swipeDownFired) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> onSwipeDownDrag?.invoke((ev.y - swipeStartY).coerceAtLeast(0f) + slop * 3)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    swipeDownFired = false
                    // The lift position counts too (a fast flick may end with few or no moves after the start).
                    if (ev.actionMasked == MotionEvent.ACTION_UP) onSwipeDownDrag?.invoke((ev.y - swipeStartY).coerceAtLeast(0f) + slop * 3)
                    val t = swipeTracker
                    t?.computeCurrentVelocity(1000)
                    onSwipeDownEnd?.invoke(if (ev.actionMasked == MotionEvent.ACTION_CANCEL) 0f else t?.yVelocity ?: 0f)
                    swipeTracker?.recycle(); swipeTracker = null
                }
            }
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) { swipeTracker?.recycle(); swipeTracker = null }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; startScroll = scrollX; paging = false
                scroller.forceFinished(true)
                tracker?.recycle(); tracker = VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(ev)
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dx) > slop && abs(dx) > abs(dy)) { paging = true; return true }
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                // A swipe that started on empty space never went through onInterceptTouchEvent's MOVE.
                if (!paging && abs(ev.x - downX) > slop && abs(ev.x - downX) > abs(ev.y - downY)) paging = true
                if (paging) {
                    val maxX = (childCount - 1).coerceAtLeast(0) * width
                    scrollTo((startScroll - (ev.x - downX)).toInt().coerceIn(0, maxX), 0)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (paging) {
                    val t = tracker
                    t?.computeCurrentVelocity(1000)
                    val vx = t?.xVelocity ?: 0f
                    val target = when {
                        vx < -minFling -> page + 1
                        vx > minFling -> page - 1
                        else -> Math.round(scrollX.toFloat() / width.coerceAtLeast(1))
                    }
                    setPage(target)
                }
                paging = false
                tracker?.recycle(); tracker = null
            }
        }
        return true
    }
}

/** Child layout params for IosGridView: cell position and span. */
class GridLp(val cx: Int, val cy: Int, val cw: Int = 1, val ch: Int = 1) : ViewGroup.LayoutParams(0, 0)

/** One home page: places children on a cols × rows grid using their GridLp. */
class IosGridView(context: Context, var cols: Int, var rows: Int) : ViewGroup(context) {
    val cellH get() = height / rows.coerceAtLeast(1)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val cw = w / cols.coerceAtLeast(1)
        val ch = h / rows.coerceAtLeast(1)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val lp = c.layoutParams as? GridLp ?: continue
            c.measure(MeasureSpec.makeMeasureSpec(cw * lp.cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch * lp.ch, MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (r - l) / cols.coerceAtLeast(1)
        val ch = (b - t) / rows.coerceAtLeast(1)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val lp = c.layoutParams as? GridLp ?: continue
            c.layout(lp.cx * cw, lp.cy * ch, (lp.cx + lp.cw) * cw, (lp.cy + lp.ch) * ch)
        }
    }
}

/**
 * iOS-style rounded-square app icons ("squircle"-ish, 22.5% corner radius).
 * Adaptive icons are drawn full-bleed from their layers; legacy icons sit on a white tile.
 * Rendered once per app and cached; cleared when apps change.
 */
class IosIcons(private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val cache = HashMap<String, Bitmap>()

    private val folders = HashMap<String, Bitmap>()

    fun clear() { cache.clear(); folders.clear() }

    /** Drop only these apps' icons (installed/updated/removed); everything else stays cached. */
    fun evict(keys: Collection<String>) {
        if (keys.isEmpty()) return
        keys.forEach { cache.remove(it) }
        folders.clear()
    }

    fun bitmap(app: AppEntry): Bitmap = cache.getOrPut(app.key) { render(app) }

    fun drawable(app: AppEntry): Drawable = BitmapDrawable(context.resources, bitmap(app))

    private fun render(app: AppEntry): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), RADIUS, RADIUS, Path.Direction.CW) }
        c.clipPath(clip)
        val icon = try {
            launcherApps.resolveActivity(Intent().setComponent(app.component), app.user)?.getIcon(0)
        } catch (e: Exception) {
            null
        }
        if (icon is AdaptiveIconDrawable) {
            val pad = SIZE / 4 // layers are 108dp with a 72dp visible area
            icon.background?.apply { setBounds(-pad, -pad, SIZE + pad, SIZE + pad); draw(c) }
            icon.foreground?.apply { setBounds(-pad, -pad, SIZE + pad, SIZE + pad); draw(c) }
        } else {
            c.drawColor(Color.WHITE)
            icon?.apply { val m = SIZE / 10; setBounds(m, m, SIZE - m, SIZE - m); draw(c) }
        }
        return bmp
    }

    /** Folder tile: translucent rounded square with up to 9 mini icons (cached per app list). */
    fun folder(apps: List<AppEntry>): Bitmap = folders.getOrPut(apps.joinToString("|") { it.key }) { renderFolder(apps) }

    private fun renderFolder(apps: List<AppEntry>): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255) }
        c.drawRoundRect(RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), RADIUS, RADIUS, bg)
        val pad = SIZE * 0.12f
        val gap = SIZE * 0.05f
        val mini = (SIZE - 2 * pad - 2 * gap) / 3
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        apps.take(9).forEachIndexed { i, a ->
            val x = pad + (i % 3) * (mini + gap)
            val y = pad + (i / 3) * (mini + gap)
            c.drawBitmap(bitmap(a), null, RectF(x, y, x + mini, y + mini), p)
        }
        return bmp
    }

    companion object {
        const val SIZE = 144
        const val RADIUS = SIZE * 0.225f
    }
}

/** Small round badge (red notification dot or grey "–" remove button). */
class BadgeView(context: Context, private val fill: Int, private val minus: Boolean) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val r = width / 2f
        p.color = fill
        p.style = Paint.Style.FILL
        c.drawCircle(r, r, r, p)
        if (minus) {
            p.color = Color.BLACK
            p.strokeWidth = r * 0.28f
            p.strokeCap = Paint.Cap.ROUND
            c.drawLine(r * 0.5f, r, r * 1.5f, r, p)
        }
    }
}
