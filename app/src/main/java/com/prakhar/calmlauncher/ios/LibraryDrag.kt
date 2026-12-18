package com.prakhar.calmlauncher.ios

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import kotlin.math.hypot

/**
 * App Library page wrapper: hold a folder tile, then drag it onto another tile's place to reorder.
 * The hold itself opens the menu of whatever is under the finger (app or folder); moving on from there closes
 * that menu and drags instead. Tiles and icons must not set their own long-click listeners — use [onHold].
 */
class LibDragLayer(context: Context, private val scroll: ScrollView) : FrameLayout(context) {
    /** Draggable tiles in display order. */
    var tiles: List<View> = emptyList()
    /** A tile was dropped: move it from index [from] to [to]. */
    var onDrop: ((from: Int, to: Int) -> Unit)? = null
    /** The hold fired (drag or menu is coming): the pager must stop treating this touch as a swipe. */
    var onArm: (() -> Unit)? = null

    /**
     * Set when a drag may leave this layer's parent (an open folder panel): once the finger crosses its edge,
     * [onEscape] gets the dragged index and the rest of the drag goes to [onEscapedMove] / [onEscapedDrop]
     * (screen coordinates; dropped = false when the touch was cancelled).
     */
    var onEscape: ((index: Int, rawX: Float, rawY: Float) -> Unit)? = null
    var onEscapedMove: ((rawX: Float, rawY: Float) -> Unit)? = null
    var onEscapedDrop: ((rawX: Float, rawY: Float, dropped: Boolean) -> Unit)? = null
    private var escaped = false

    private val holdActions = LinkedHashMap<View, () -> Dialog?>()
    fun onHold(v: View, action: () -> Dialog?) {
        holdActions[v] = action
        // TalkBack's double-tap-and-hold doesn't go through the touch timer: offer the same menu as its long-click.
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
            }
            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK) { action(); return true }
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }

    /** Forget every hold action (the tiles were rebuilt). */
    fun clearHolds() = holdActions.clear()

    /** Drop whatever is in progress without saving (Home or Back pressed mid-drag). */
    fun cancel() {
        val was = escaped
        reset()
        if (was) onEscapedDrop?.invoke(0f, 0f, false)
    }

    /** A child took the gesture (the list started scrolling, or caught a fling): this touch can't become a hold. */
    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
        if (disallow && !armed) removeCallbacks(arm)
        super.requestDisallowInterceptTouchEvent(disallow)
    }
    private var holdMenu: Dialog? = null

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val edgeStep = (10 * resources.displayMetrics.density).toInt()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var pressed = -1
    private var target = -1
    private var armed = false
    private var dragging = false
    private var ghost: ImageView? = null
    private var grabX = 0f
    private var grabY = 0f
    /** The finger that started the hold; other fingers are ignored. */
    private var activeId = MotionEvent.INVALID_POINTER_ID

    private val arm = Runnable {
        armed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
        onArm?.invoke()
        holdMenu = hold() // the menu shows while the finger is still down
    }

    /** Scrolls while a dragged tile is held near the top or bottom edge. */
    private val edgeScroll = object : Runnable {
        override fun run() {
            if (!dragging || escaped) return
            val step = when {
                lastY < height * 0.12f -> -edgeStep
                lastY > height * 0.88f -> edgeStep
                else -> 0
            }
            if (step != 0) { scroll.scrollBy(0, step); retarget() }
            postOnAnimation(this)
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                activeId = ev.getPointerId(0)
                downX = ev.x; downY = ev.y; lastX = ev.x; lastY = ev.y
                pressed = indexAt(ev.x, ev.y)
                if (pressed >= 0) postDelayed(arm, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (!armed && hypot(ev.x - downX, ev.y - downY) > slop) removeCallbacks(arm)
            MotionEvent.ACTION_UP -> { removeCallbacks(arm); if (armed) { reset(); return true } }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(arm); reset() }
        }
        return armed // once the hold fires, children (icon taps, scrolling) get CANCEL and the touch is ours
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        // The holding finger lifted while another is down: end the drag without dropping (no jump to the other finger).
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_UP && ev.getPointerId(ev.actionIndex) == activeId) {
            val was = escaped; reset(); if (was) onEscapedDrop?.invoke(ev.rawX, ev.rawY, false)
            return true
        }
        val idx = ev.findPointerIndex(activeId)
        if (idx < 0) return true // not the holding finger
        val x = ev.getX(idx); val y = ev.getY(idx)
        val rawX = ev.rawX + (x - ev.x); val rawY = ev.rawY + (y - ev.y) // screen position of that finger
        lastX = x; lastY = y
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (armed) {
                // A little more than a tap's slop, so a steady hold keeps its menu open.
                if (!dragging && hypot(x - downX, y - downY) > slop * 2) { holdMenu?.dismiss(); startDrag() }
                when {
                    !dragging -> {}
                    escaped -> onEscapedMove?.invoke(rawX, rawY)
                    onEscape != null && outsideParent(rawX, rawY) -> {
                        escaped = true
                        ghost?.visibility = View.INVISIBLE
                        tiles.forEach { it.alpha = 1f; it.scaleX = 1f; it.scaleY = 1f }
                        onEscape?.invoke(pressed, rawX, rawY)
                    }
                    else -> { ghost?.x = x - grabX; ghost?.y = y - grabY; retarget() }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (escaped) { reset(); onEscapedDrop?.invoke(rawX, rawY, true) }
                else if (dragging) { val from = pressed; val to = target; reset(); if (to >= 0 && to != from) onDrop?.invoke(from, to) }
                else reset() // a hold without a drag: its menu stays open
            }
            MotionEvent.ACTION_CANCEL -> { val was = escaped; reset(); if (was) onEscapedDrop?.invoke(rawX, rawY, false) }
        }
        return true
    }

    /** Index of the tile at a screen point, or -1 (used by a drag that escaped from an open folder). */
    fun indexAtScreen(rawX: Float, rawY: Float): Int {
        val b = IntArray(2); getLocationOnScreen(b)
        return indexAt(rawX - b[0], rawY - b[1])
    }

    private var lit = -1

    /** Shrink tile [i] a little as the drop target (-1 = none). */
    fun highlight(i: Int) {
        if (i == lit) return
        tiles.getOrNull(lit)?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
        lit = i
        tiles.getOrNull(i)?.animate()?.scaleX(0.9f)?.scaleY(0.9f)?.setDuration(120)?.start()
    }

    private fun outsideParent(rawX: Float, rawY: Float): Boolean {
        val p = parent as? View ?: return false
        val a = IntArray(2); p.getLocationOnScreen(a)
        return rawX < a[0] || rawY < a[1] || rawX > a[0] + p.width || rawY > a[1] + p.height
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    private fun startDrag() {
        val v = tiles.getOrNull(pressed) ?: return
        if (v.width <= 0 || v.height <= 0) return
        // A picture of the tile to drag. Some widgets can't be drawn this way (hardware bitmaps): then no drag.
        val bmp = try {
            Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        } catch (e: RuntimeException) { return }
        dragging = true
        val r = rectOf(v)
        grabX = downX - r.left; grabY = downY - r.top
        ghost = ImageView(context).apply {
            setImageBitmap(bmp)
            x = lastX - grabX; y = lastY - grabY
            alpha = 0.92f
            animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).start()
        }.also { addView(it, LayoutParams(v.width, v.height)) }
        v.alpha = 0.25f
        target = pressed
        postOnAnimation(edgeScroll)
    }

    /** The tile under the finger becomes the drop target (shrunk a little so it reads as "goes here"). */
    private fun retarget() {
        val i = indexAt(lastX, lastY)
        if (i < 0 || i == target) return
        tiles.getOrNull(target)?.takeIf { target != pressed }?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
        target = i
        if (i != pressed) tiles[i].animate().scaleX(0.9f).scaleY(0.9f).setDuration(120).start()
    }

    private fun hold(): Dialog? =
        holdActions.entries
            .filter { (v, _) -> v.isShown && rectOf(v).contains(downX, downY) }
            .minByOrNull { (v, _) -> v.width.toLong() * v.height }
            ?.value?.invoke()

    private fun reset() {
        removeCallbacks(arm)
        removeCallbacks(edgeScroll)
        ghost?.let { removeView(it) }
        ghost = null
        tiles.forEach { it.alpha = 1f; it.scaleX = 1f; it.scaleY = 1f }
        armed = false; dragging = false; escaped = false; pressed = -1; target = -1
        activeId = MotionEvent.INVALID_POINTER_ID
        holdMenu = null
    }

    private fun indexAt(x: Float, y: Float) = tiles.indexOfFirst { it.isShown && rectOf(it).contains(x, y) }

    private fun rectOf(v: View): RectF {
        val a = IntArray(2); val b = IntArray(2)
        v.getLocationOnScreen(a); getLocationOnScreen(b)
        val l = (a[0] - b[0]).toFloat(); val t = (a[1] - b[1]).toFloat()
        return RectF(l, t, l + v.width, t + v.height)
    }
}
