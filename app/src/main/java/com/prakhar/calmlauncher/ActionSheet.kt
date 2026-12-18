package com.prakhar.calmlauncher

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The launcher's action menu: a rounded bottom sheet with a handle, a title, one row per action and a
 * separate Cancel button. Rows get an icon tile when every action in the menu has a matching icon (so a
 * menu never mixes rows with and without icons); Delete / Remove / Uninstall / Reset rows are red.
 * A trailing "Cancel" item becomes the Cancel button (it still reports its index when tapped).
 */
object ActionSheet {
    private val SURFACE = Color.rgb(28, 28, 36)
    private val TILE = Color.rgb(44, 44, 56)
    private val TEXT = Color.rgb(240, 240, 245)
    private val MUTED = Color.argb(150, 255, 255, 255)
    private val DANGER = Color.rgb(255, 107, 107)

    /** [plain] = a list of names (apps, widgets…): no icons or red rows guessed from the wording. */
    fun show(activity: Activity, title: String, items: Array<String>, plain: Boolean = false, onPick: (Int) -> Unit): Dialog {
        val res = activity.resources
        fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, res.displayMetrics).toInt()

        val cancelIndex = items.indices.lastOrNull()?.takeIf { items[it].equals("Cancel", ignoreCase = true) }
        val actions = items.indices.filter { it != cancelIndex }
        val icons = if (plain) emptyList() else actions.map { iconFor(items[it]) }
        val withIcons = icons.isNotEmpty() && icons.all { it != null }

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        var picked = false
        fun pick(i: Int) {
            if (picked) return
            picked = true
            dialog.dismiss()
            onPick(i)
        }

        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(28f).toFloat(); setColor(SURFACE) }
            setPadding(dp(12f), dp(10f), dp(12f), dp(12f))
            isClickable = true
        }
        // Grab handle + title
        sheet.addView(View(activity).apply {
            background = GradientDrawable().apply { cornerRadius = dp(3f).toFloat(); setColor(Color.argb(70, 255, 255, 255)) }
        }, LinearLayout.LayoutParams(dp(36f), dp(5f)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12f) })
        if (title.isNotBlank()) sheet.addView(TextView(activity).apply {
            text = title; setTextColor(MUTED); textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12f), 0, dp(12f), dp(10f))
        }, LinearLayout.LayoutParams(-1, -2))

        // Actions, in a rounded group (scrolls when long, e.g. app pickers)
        val group = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(20f).toFloat(); setColor(Color.argb(10, 255, 255, 255)) }
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        actions.forEachIndexed { n, i ->
            val raw = items[i]
            val checked = raw.endsWith("✓")
            val label = raw.removeSuffix("✓").trimEnd()
            val danger = !plain && isDanger(label)
            val color = if (danger) DANGER else TEXT
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56f)
                setPadding(dp(12f), dp(8f), dp(16f), dp(8f))
                background = RippleDrawable(ColorStateList.valueOf(Color.argb(40, 255, 255, 255)), null, ColorDrawable(Color.WHITE))
                setOnClickListener { pick(i) }
                contentDescription = label
                if (checked) stateDescription = "Selected" // TalkBack hears the tick too
            }
            if (withIcons) {
                row.addView(FrameLayout(activity).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12f).toFloat()
                        setColor(if (danger) Color.argb(40, 255, 107, 107) else TILE)
                    }
                    addView(ImageView(activity).apply {
                        setImageResource(icons[n]!!)
                        imageTintList = ColorStateList.valueOf(color)
                    }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { marginEnd = dp(14f) })
            } else row.setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            row.addView(TextView(activity).apply {
                text = label; setTextColor(color); textSize = 16f
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (checked) row.addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_check)
                imageTintList = ColorStateList.valueOf(activity.getColor(R.color.accent))
            }, LinearLayout.LayoutParams(dp(20f), dp(20f)))
            if (n > 0) group.addView(View(activity).apply { setBackgroundColor(Color.argb(18, 255, 255, 255)) },
                LinearLayout.LayoutParams(-1, 1).apply { marginStart = if (withIcons) dp(64f) else dp(16f) })
            group.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        val scroll = object : ScrollView(activity) {
            override fun onMeasure(w: Int, h: Int) {
                val max = (res.displayMetrics.heightPixels * 0.6f).toInt()
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
            }
        }.apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(group) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        // Cancel
        sheet.addView(TextView(activity).apply {
            text = items.getOrNull(cancelIndex ?: -1) ?: "Cancel"
            setTextColor(TEXT); textSize = 16f; gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            background = RippleDrawable(ColorStateList.valueOf(Color.argb(40, 255, 255, 255)),
                GradientDrawable().apply { cornerRadius = dp(18f).toFloat(); setColor(TILE) }, null)
            setOnClickListener { if (cancelIndex != null) pick(cancelIndex) else dialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, dp(52f)).apply { topMargin = dp(10f) })

        // Sheet sits above the navigation bar, with side margins.
        val root = FrameLayout(activity).apply {
            setOnClickListener { dialog.dismiss() } // tap outside the sheet
            // Full width on a phone; capped (and centred) in landscape / on tablets.
            val w = if (res.displayMetrics.widthPixels > dp(520f)) dp(480f) else ViewGroup.LayoutParams.MATCH_PARENT
            addView(sheet, FrameLayout.LayoutParams(w, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            setOnApplyWindowInsetsListener { v, insets ->
                val nav = insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
                v.setPadding(dp(10f) + nav.left, 0, dp(10f) + nav.right, dp(10f) + nav.bottom)
                insets
            }
        }
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setGravity(Gravity.BOTTOM)
            setDecorFitsSystemWindows(false)
            setDimAmount(0.45f)
            setWindowAnimations(android.R.style.Animation_InputMethod) // slides up from the bottom
        }
        dialog.show()
        return dialog
    }

    private fun isDanger(label: String): Boolean {
        val l = label.lowercase()
        return listOf("delete", "uninstall", "remove", "reset").any { l.startsWith(it) }
    }

    /** An icon for a menu action from its wording, or null when none fits. */
    fun iconFor(label: String): Int? {
        val l = label.lowercase().removeSuffix("✓").trim()
        return when {
            l.startsWith("delete") || l.startsWith("uninstall") || l.startsWith("remove") -> R.drawable.ic_delete
            l.startsWith("add") || l.startsWith("new folder") -> R.drawable.ic_add
            l.startsWith("resize") -> R.drawable.ic_resize
            l.startsWith("rename") || l.startsWith("edit") -> R.drawable.ic_edit
            l == "app info" -> R.drawable.ic_info
            l.startsWith("unhide") -> R.drawable.ic_eye
            l.startsWith("hide") -> R.drawable.ic_eye_off
            "pause before opening" in l -> R.drawable.ic_hourglass
            l == "move up" -> R.drawable.ic_arrow_up
            l == "move down" -> R.drawable.ic_arrow_down
            "home screen" in l || l.startsWith("home and lock") -> R.drawable.ic_home
            l.startsWith("move") -> R.drawable.ic_folder
            "settings" in l -> R.drawable.ic_settings
            "wallpaper" in l || "photos" in l -> R.drawable.ic_wallpaper
            l == "lock screen" -> R.drawable.ic_lock
            l.startsWith("reset") -> R.drawable.ic_reset
            else -> null
        }
    }
}
