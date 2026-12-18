package com.prakhar.calmlauncher

import android.app.Activity
import android.app.Dialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs

/**
 * How the launcher frames one widget (One UI "Widget settings"): an optional background with opacity and colour,
 * and a corner shape. The widget's own content is drawn by its app; this only sits behind it and clips its corners.
 */
data class WidgetStyle(val background: Boolean = true, val opacity: Int = 100, val colour: Int = ORIGINAL, val shape: Int = 2) {

    fun encode() = "${if (background) 1 else 0}|$opacity|$colour|$shape"

    /** Corner radius in px for a widget of the given size. The last shape is fully round (a pill). */
    fun radiusPx(density: Float, w: Int, h: Int): Float =
        if (shape >= SHAPES_DP.size) minOf(w, h) / 2f else SHAPES_DP[shape.coerceIn(0, SHAPES_DP.size - 1)] * density

    /**
     * Corner radii in px: top-left, top-right, bottom-right, bottom-left. Shapes 0–4 round all corners alike;
     * 5–8 are One UI's "leaf" shapes (some corners much rounder than the others).
     */
    fun cornerRadii(density: Float, w: Int, h: Int): FloatArray {
        if (shape < LEAF_START) return FloatArray(4) { radiusPx(density, w, h) }
        // Measured from One UI's widget shapes (its card in the preview): big corners ≈ 16% of the short side, small ≈ 6%.
        val big = minOf(w, h) * LEAF_BIG
        val small = minOf(w, h) * LEAF_SMALL
        val pattern = LEAVES[(shape - LEAF_START).coerceIn(0, LEAVES.size - 1)]
        return FloatArray(4) { if (pattern[it]) big else small }
    }

    companion object {
        const val DARK = 0
        const val LIGHT = 1
        const val WALLPAPER = 2
        /** Keep the widget's own colours (only opacity applies). */
        const val ORIGINAL = 3
        val COLOUR_NAMES = listOf("Dark", "Light", "From wallpaper", "Original")
        /** Square → slightly rounded → rounded → very rounded; index 4 = fully round. */
        val SHAPES_DP = listOf(4f, 12f, 22f, 34f)
        /** Index 4 = fully round; from 5: leaf shapes (which corners are big: TL, TR, BR, BL). */
        const val LEAF_START = 5
        /** One UI's shapes 2–5 (its shape 1, even rounding, is our "rounded"). TL, TR, BR, BL: true = big corner. */
        val LEAVES = listOf(
            booleanArrayOf(true, false, true, false),  // big top-left + bottom-right
            booleanArrayOf(false, true, false, true),  // big top-right + bottom-left
            booleanArrayOf(false, true, true, true),   // small top-left only
            booleanArrayOf(true, false, true, true),   // small top-right only
        )
        const val LEAF_BIG = 0.16f
        const val LEAF_SMALL = 0.06f
        val SHAPE_COUNT = LEAF_START + LEAVES.size

        fun decode(s: String?): WidgetStyle? {
            val p = s?.split('|') ?: return null
            if (p.size != 4) return null
            return WidgetStyle(
                p[0] == "1",
                p[1].toIntOrNull()?.coerceIn(0, 100) ?: return null,
                p[2].toIntOrNull()?.coerceIn(0, 3) ?: return null,
                p[3].toIntOrNull()?.coerceIn(0, SHAPE_COUNT - 1) ?: return null,
            )
        }

        /**
         * Style the widget inside [box]. Modern widgets (Android 12+) mark their visible card with android:id/background:
         * then the shape clips that card and background/opacity/colour act on the widget's own background — the actual
         * widget, like One UI. Widgets without it fall back to a frame drawn by [box] (hugging the widget, no padding).
         * Safe to call repeatedly; re-applied whenever the widget redraws itself.
         */
        fun apply(box: ViewGroup, style: WidgetStyle, wallpaperColour: Int?) {
            box.setTag(R_TAG_STYLE, style)
            box.setTag(R_TAG_WALL, wallpaperColour)
            if (box.getTag(R_TAG_HOOKED) == null) {
                box.setTag(R_TAG_HOOKED, true)
                // The widget can replace its views on any update: style the new ones too.
                box.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> restyle(v as ViewGroup) }
                hostOf(box)?.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent: View, child: View) { box.post { restyle(box) } }
                    override fun onChildViewRemoved(parent: View, child: View) {}
                })
                // A widget update can re-tint or swap its background without any layout: catch that before drawing.
                val check = android.view.ViewTreeObserver.OnPreDrawListener {
                    val c = box.getTag(R.id.widget_style_card) as? View
                    val st = c?.getTag(R.id.widget_style_original_bg) as? CardState
                    if (c != null && st != null && (c.background !== st.ours || (st.clearedTint && c.backgroundTintList != null))) box.post { restyle(box) }
                    true
                }
                box.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnPreDrawListener(check) }
                    override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnPreDrawListener(check) }
                })
                if (box.isAttachedToWindow) box.viewTreeObserver.addOnPreDrawListener(check)
            }
            restyle(box)
        }

        private val R_TAG_STYLE = R.id.widget_style
        private val R_TAG_WALL = R.id.widget_style_wall
        private val R_TAG_HOOKED = R.id.widget_style_hooked

        private fun hostOf(box: ViewGroup): android.appwidget.AppWidgetHostView? {
            for (i in 0 until box.childCount) (box.getChildAt(i) as? android.appwidget.AppWidgetHostView)?.let { return it }
            return null
        }

        /** What the widget's card looked like before we styled it (its own drawable and tint), plus what we drew. */
        private class CardState(var original: Drawable?, var originalTint: android.content.res.ColorStateList?, var ours: Drawable?) {
            /** We removed the widget's own tint (it would recolour our drawable). */
            var clearedTint = false
        }

        private fun restyle(box: ViewGroup) {
            val style = box.getTag(R_TAG_STYLE) as? WidgetStyle ?: return
            val wall = box.getTag(R_TAG_WALL) as? Int
            val d = box.resources.displayMetrics.density
            val host = hostOf(box)
            // The widget's visible card: the standard marker, else the biggest *visible* background covering most of it.
            val card: View? = host?.let { it.findViewById<View>(android.R.id.background) ?: largestCard(it) }
            // Skip work when nothing changed (layout passes happen often, e.g. a clock widget every minute).
            fun signature() = listOf(style, wall, box.width, box.height, card?.let { System.identityHashCode(it) }, card?.width, card?.height,
                card?.background?.let { System.identityHashCode(it) }, card?.backgroundTintList != null)
            if (box.getTag(R.id.widget_style_sig) == signature()) return
            host?.setPadding(0, 0, 0, 0) // no default inset: the widget fills its space
            val alpha = (style.opacity * 255 / 100).coerceIn(0, 255)
            val tint: Int? = when (style.colour) {
                DARK -> Color.rgb(28, 28, 30)
                LIGHT -> Color.rgb(242, 242, 247)
                WALLPAPER -> wall ?: Color.rgb(28, 28, 30)
                else -> null // ORIGINAL: the widget's own colours
            }
            if (card != null) {
                // The actual widget. Its own background usually has its own rounded corners, so clipping alone
                // can't make corners smaller (or uneven): redraw that background in our shape, in its own colour
                // (or the chosen one). Its original drawable and tint are remembered; if the widget later swaps
                // its background, the new one becomes the original.
                box.background = null; box.clipToOutline = false
                var st = card.getTag(R.id.widget_style_original_bg) as? CardState
                if (st == null || (card.background !== st.ours)) {
                    st = CardState(card.background, card.backgroundTintList, null)
                    card.setTag(R.id.widget_style_original_bg, st)
                } else if (st.clearedTint && card.backgroundTintList != null) {
                    st.originalTint = card.backgroundTintList // the widget re-applied its tint: that's its colour now
                }
                box.setTag(R.id.widget_style_card, card)
                val original = st.original
                // The widget's own colour: its background tint (Material You widgets) or its drawable's fill.
                val baseColour = st.originalTint?.defaultColor ?: original?.let { solidColour(it) }
                // Redraw in our shape when a colour is chosen, or the widget's background is a plain fill (or a ripple
                // over one). Anything richer (outlines, insets, pictures) under "Original" is kept as it is and only clipped.
                val plain = original is GradientDrawable || original is ColorDrawable ||
                    (original is android.graphics.drawable.RippleDrawable && baseColour != null)
                if (baseColour != null && (tint != null || plain) || tint != null) {
                    val c = tint ?: baseColour!!
                    card.backgroundTintList = null; st.clearedTint = true // our drawable already has the right colour
                    val radii = expand(style.cornerRadii(d, card.width, card.height))
                    val fill = GradientDrawable().apply {
                        setColor((c and 0x00FFFFFF) or (((Color.alpha(c) * (if (style.background) alpha else 0)) / 255) shl 24))
                        cornerRadii = radii
                    }
                    // Keep the press feedback if the widget had it.
                    st.ours = if (original is android.graphics.drawable.RippleDrawable) android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(Color.argb(40, 128, 128, 128)), fill,
                        GradientDrawable().apply { setColor(Color.WHITE); cornerRadii = radii },
                    ) else fill
                } else {
                    // Keep the widget's own background (and tint), faded and clipped to the shape.
                    val a = if (style.background) alpha else 0
                    st.ours = (original?.constantState?.newDrawable() ?: original)?.mutate()?.apply { this.alpha = a }
                    if (st.clearedTint) { card.backgroundTintList = st.originalTint; st.clearedTint = false }
                }
                card.background = st.ours
                roundClip(card, style, d)
                if (card !== host) host?.let { it.clipToOutline = false }
            } else {
                // No card found: frame the widget ourselves. "Original" adds no fill of our own.
                box.background = if (style.background && tint != null) GradientDrawable().apply {
                    setColor((tint and 0x00FFFFFF) or (alpha shl 24))
                    cornerRadii = expand(style.cornerRadii(d, box.width, box.height))
                } else null
                roundClip(box, style, d)
            }
            // Record the state we left it in (incl. our own drawable), so the next unchanged layout pass is skipped.
            box.setTag(R.id.widget_style_sig, signature())
        }

        /** The single fill colour of a widget background, if it has one (looks inside ripples, layers and insets). */
        fun solidColour(d: Drawable): Int? = when (d) {
            is GradientDrawable -> d.color?.defaultColor
            is ColorDrawable -> d.color
            is android.graphics.drawable.InsetDrawable -> d.drawable?.let { solidColour(it) }
            is android.graphics.drawable.LayerDrawable -> (0 until d.numberOfLayers).firstNotNullOfOrNull { i ->
                if (d.getId(i) == android.R.id.mask) null else d.getDrawable(i)?.let { solidColour(it) }
            }
            is android.graphics.drawable.StateListDrawable -> d.current?.takeIf { it !== d }?.let { solidColour(it) }
            else -> null
        }

        /** 4 corner radii → the 8 values (x, y per corner) GradientDrawable / Path want. */
        fun expand(r: FloatArray) = floatArrayOf(r[0], r[0], r[1], r[1], r[2], r[2], r[3], r[3])

        /** Outermost descendant with a background that covers ≥ 80% of the widget (e.g. a full-size button card). */
        private fun largestCard(host: ViewGroup): View? {
            val area = host.width.toLong() * host.height
            if (area <= 0) return null
            fun search(v: View): View? {
                val bg = v.background
                // A tap ripple or a transparent fill isn't the card (nothing would visibly change).
                val visible = bg != null && bg.opacity != android.graphics.PixelFormat.TRANSPARENT &&
                    (bg !is android.graphics.drawable.RippleDrawable || solidColour(bg) != null)
                if (v !== host && visible && v.width.toLong() * v.height >= area * 0.8) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) search(v.getChildAt(i))?.let { return it }
                return null
            }
            return search(host)
        }

        private fun roundClip(v: View, style: WidgetStyle, d: Float) {
            v.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, o: Outline) {
                    val r = style.cornerRadii(d, view.width, view.height)
                    if (r.all { it == r[0] }) o.setRoundRect(0, 0, view.width, view.height, r[0])
                    else o.setPath(android.graphics.Path().apply { // uneven corners (leaf shapes)
                        addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), expand(r), android.graphics.Path.Direction.CW)
                    })
                }
            }
            v.clipToOutline = true
            v.invalidateOutline()
        }

        /** The wallpaper's main colour (for "From wallpaper"), darkened a little so white widget text stays readable. */
        fun wallpaperColour(ctx: Context): Int? = try {
            android.app.WallpaperManager.getInstance(ctx).getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()?.let { c ->
                val hsv = FloatArray(3); Color.colorToHSV(c, hsv); hsv[2] = hsv[2].coerceAtMost(0.45f); Color.HSVToColor(hsv)
            }
        } catch (e: Exception) { null }
    }
}

/**
 * Widget container that notices a long-press on the widget (the widget itself would otherwise swallow it),
 * then takes over the touch so the widget doesn't also see a tap.
 */
class WidgetFrame(
    context: Context,
    /** True in edit mode: touches go to the home screen (exit editing, drag), not to the widget. */
    private val editing: () -> Boolean = { false },
    /** Null when a parent handles the hold itself (e.g. the Today View's drag layer). */
    private val onLongPress: (() -> Unit)?,
) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var fired = false
    private val press = Runnable {
        if (!isAttachedToWindow) return@Runnable
        fired = true
        parent?.requestDisallowInterceptTouchEvent(true) // the page shouldn't slide under the menu
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLongPress?.invoke()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(press); fired = false // removed mid-press (re-render): no menu for a widget that's gone
    }

    // Watch every event of the gesture here (onInterceptTouchEvent stops seeing them once a list scrolls or nothing
    // takes the touch), so a tap, swipe or scroll always cancels the pending long-press.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; fired = false; removeCallbacks(press)
                if (onLongPress != null) postDelayed(press, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop) removeCallbacks(press)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> removeCallbacks(press)
        }
        val handled = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) fired = false
        return handled || (ev.actionMasked == MotionEvent.ACTION_DOWN && !editing()) // keep receiving this gesture
    }

    /** After the long-press fired the rest of the gesture is ours (the widget gets a CANCEL); in edit mode, all of it. */
    override fun onInterceptTouchEvent(ev: MotionEvent) = fired || editing()

    /** In edit mode, let the home screen handle the touch (tap to exit editing, drag). */
    override fun onTouchEvent(ev: MotionEvent) = !editing()
}

/**
 * The "Widget settings" screen: live preview over the wallpaper, widget's own settings (if it has any),
 * background / opacity / colours, shape, size, then Cancel or Save.
 */
class WidgetStyleEditor(
    private val activity: Activity,
    private val host: AppWidgetHost,
    private val widgetId: Int,
    private val info: AppWidgetProviderInfo,
    private val previewW: Int,
    private val previewH: Int,
    initial: WidgetStyle?,
    private val onReconfigure: (() -> Unit)?,
    private val onSize: (() -> Unit)?,
    private val onSave: (WidgetStyle) -> Unit,
    /** Always called when the screen closes (the preview borrowed the widget's live view: the caller re-shows it). */
    private val onClose: () -> Unit = {},
) {
    private var style = initial ?: WidgetStyle()
    private val bg = Color.BLACK
    private val card = Color.rgb(28, 28, 30)
    private val fg = Color.rgb(242, 242, 245)
    private val sub = Color.rgb(150, 150, 158)
    private val accent = Color.rgb(64, 132, 255)
    private val wallColour = WidgetStyle.wallpaperColour(activity)
    private lateinit var previewBox: FrameLayout
    private lateinit var opacityRow: View
    private lateinit var colourValue: TextView
    private val shapeCells = ArrayList<FrameLayout>()

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics)

    fun show() {
        val dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar)
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        column.addView(TextView(activity).apply {
            text = "Widget settings"; setTextColor(fg); textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(24f).toInt(), dp(20f).toInt(), dp(24f).toInt(), dp(16f).toInt())
            setBackgroundColor(bg)
        })

        // Preview: a band where the real wallpaper shows through, with the styled widget in the middle.
        column.addView(FrameLayout(activity).apply {
            previewBox = FrameLayout(activity)
            val hv = host.createView(activity.applicationContext, widgetId, info)
            previewBox.addView(hv, FrameLayout.LayoutParams(-1, -1))
            addView(previewBox, FrameLayout.LayoutParams(previewW, previewH, Gravity.CENTER))
        }, LinearLayout.LayoutParams(-1, (previewH + dp(48f)).toInt().coerceAtLeast(dp(200f).toInt())))

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg)
            setPadding(dp(16f).toInt(), dp(16f).toInt(), dp(16f).toInt(), dp(110f).toInt())
        }
        if (onReconfigure != null) body.addView(group(listOf(navRow("Widget's own settings", "Options from ${appName()}") { onSave(style); dialog.dismiss(); onReconfigure.invoke() })))

        // Background, opacity, colours.
        val toggle = Switch(activity).apply {
            isChecked = style.background
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.WHITE, Color.rgb(200, 200, 205)))
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(accent, Color.rgb(70, 70, 76)))
            setOnCheckedChangeListener { _, on -> style = style.copy(background = on); refresh() }
        }
        val bgRow = row().apply {
            addView(label("Background"), LinearLayout.LayoutParams(0, -2, 1f))
            addView(toggle)
            setOnClickListener { toggle.toggle() }
        }
        opacityRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f).toInt(), dp(14f).toInt(), dp(20f).toInt(), dp(14f).toInt())
            addView(label("Opacity"))
            addView(SeekBar(activity).apply {
                max = 100; progress = style.opacity
                progressTintList = ColorStateList.valueOf(accent); thumbTintList = ColorStateList.valueOf(accent)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { style = style.copy(opacity = p); refresh() } }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f).toInt() })
        }
        colourValue = TextView(activity).apply { setTextColor(accent); textSize = 13f }
        val colourRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f).toInt(), dp(14f).toInt(), dp(20f).toInt(), dp(14f).toInt())
            addView(label("Colours")); addView(colourValue)
            setOnClickListener {
                android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Colours")
                    .setSingleChoiceItems(WidgetStyle.COLOUR_NAMES.toTypedArray(), style.colour) { d, which -> style = style.copy(colour = which); refresh(); d.dismiss() }
                    .show()
            }
        }
        body.addView(group(listOf(bgRow, opacityRow, colourRow)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f).toInt() })

        // Shape.
        body.addView(TextView(activity).apply {
            text = "Shape"; setTextColor(sub); textSize = 13f
            setPadding(dp(8f).toInt(), dp(22f).toInt(), 0, dp(8f).toInt())
        })
        val shapes = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(14f).toInt(), dp(16f).toInt(), dp(14f).toInt(), dp(16f).toInt()) }
        shapeCells.clear()
        for (i in 0 until WidgetStyle.SHAPE_COUNT) {
            val cell = FrameLayout(activity).apply { setOnClickListener { style = style.copy(shape = i); refresh() } }
            shapeCells += cell
            shapes.addView(cell, LinearLayout.LayoutParams(dp(64f).toInt(), dp(64f).toInt()).apply { rightMargin = dp(12f).toInt() })
        }
        body.addView(FrameLayout(activity).apply {
            background = GradientDrawable().apply { cornerRadius = dp(26f); setColor(card) }
            addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(shapes) })
        })

        if (onSize != null) body.addView(group(listOf(navRow("Size", "Small, Medium, Large…") { onSave(style); dialog.dismiss(); onSize.invoke() })),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f).toInt() })

        column.addView(body)
        val root = FrameLayout(activity).apply {
            addView(ScrollView(activity).apply { addView(column) }, FrameLayout.LayoutParams(-1, -1))
            // Floating Cancel | Save.
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { cornerRadius = dp(30f); setColor(Color.rgb(44, 44, 48)) }
                elevation = dp(6f)
                fun button(t: String, onTap: () -> Unit) = TextView(activity).apply {
                    text = t; setTextColor(fg); textSize = 16f; gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(dp(34f).toInt(), dp(16f).toInt(), dp(34f).toInt(), dp(16f).toInt())
                    setOnClickListener { onTap() }
                }
                addView(button("Cancel") { dialog.dismiss() })
                addView(View(activity).apply { setBackgroundColor(Color.argb(60, 255, 255, 255)) }, LinearLayout.LayoutParams(dp(1f).toInt(), dp(22f).toInt()))
                addView(button("Save") { dialog.dismiss(); onSave(style) })
            }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(28f).toInt() })
        }
        // Keep the title below the status bar (the window draws edge to edge).
        root.setOnApplyWindowInsetsListener { v, insets ->
            val top = insets.getInsets(android.view.WindowInsets.Type.statusBars()).top
            column.setPadding(0, top, 0, 0)
            insets
        }
        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // The preview band shows what's behind (wallpaper + home), blurred and dimmed so the widget stands out.
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.45f)
            if (activity.windowManager.isCrossWindowBlurEnabled) {
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes.apply { blurBehindRadius = dp(40f).toInt() }
            }
            @Suppress("DEPRECATION") statusBarColor = bg
            @Suppress("DEPRECATION") navigationBarColor = bg
        }
        current = java.lang.ref.WeakReference(dialog)
        dialog.setOnDismissListener { current = null; onClose() }
        refresh()
        dialog.show()
    }

    private fun refresh() {
        WidgetStyle.apply(previewBox, style, wallColour)
        opacityRow.alpha = if (style.background) 1f else 0.4f
        opacityRow.isEnabled = style.background
        colourValue.text = WidgetStyle.COLOUR_NAMES[style.colour]
        shapeCells.forEachIndexed { i, cell ->
            cell.removeAllViews()
            val sel = i == style.shape
            cell.background = GradientDrawable().apply {
                // Scaled to the 64dp sample (a real widget is ~2.5× bigger), so each shape looks different.
                // Samples are 64dp; scaled so each shape is recognisable at this size.
                cornerRadii = if (i < WidgetStyle.LEAF_START) {
                    val r = if (i >= WidgetStyle.SHAPES_DP.size) dp(32f) else WidgetStyle.SHAPES_DP[i] * dp(1f) * 0.45f
                    WidgetStyle.expand(FloatArray(4) { r })
                } else WidgetStyle.expand(FloatArray(4) { c ->
                    // Same proportions as One UI's sample tiles: big ≈ 20% of the tile, small ≈ 5%.
                    if (WidgetStyle.LEAVES[i - WidgetStyle.LEAF_START][c]) dp(64f) * 0.20f else dp(64f) * 0.05f
                })
                setColor(if (sel) Color.rgb(150, 150, 156) else Color.rgb(84, 84, 90))
            }
            if (sel) cell.addView(TextView(activity).apply { text = "✓"; setTextColor(Color.WHITE); textSize = 22f; gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
        }
    }

    companion object {
        private var current: java.lang.ref.WeakReference<Dialog>? = null
        /** Close an open editor (e.g. on Home), so its preview never keeps the widget's live view. */
        fun dismissOpen() { current?.get()?.takeIf { it.isShowing }?.dismiss(); current = null }
    }

    private fun appName() = try {
        activity.packageManager.getApplicationLabel(activity.packageManager.getApplicationInfo(info.provider.packageName, 0)).toString()
    } catch (e: Exception) { "the app" }

    private fun label(t: String) = TextView(activity).apply { text = t; setTextColor(fg); textSize = 17f }

    private fun row() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20f).toInt(), dp(16f).toInt(), dp(16f).toInt(), dp(16f).toInt())
    }

    private fun navRow(title: String, subtitle: String, onTap: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20f).toInt(), dp(16f).toInt(), dp(20f).toInt(), dp(16f).toInt())
        addView(label(title))
        addView(TextView(activity).apply { text = subtitle; setTextColor(accent); textSize = 13f })
        setOnClickListener { onTap() }
    }

    /** Rounded card holding rows, with thin dividers between them. */
    private fun group(rows: List<View>) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { cornerRadius = dp(26f); setColor(card) }
        rows.forEachIndexed { i, r ->
            if (i > 0) addView(View(activity).apply { setBackgroundColor(Color.argb(30, 255, 255, 255)) },
                LinearLayout.LayoutParams(-1, dp(1f).toInt()).apply { leftMargin = dp(20f).toInt(); rightMargin = dp(20f).toInt() })
            addView(r)
        }
    }
}
