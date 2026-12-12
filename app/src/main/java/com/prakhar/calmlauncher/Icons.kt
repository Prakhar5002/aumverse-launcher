package com.prakhar.calmlauncher

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

/**
 * Single-colour (white) app icons, Android "themed icon" style.
 *  1. The app's monochrome layer (Android 13+ themed icon), tinted.
 *  2. Otherwise a white silhouette of the adaptive icon's foreground (the logo shape).
 *  3. Otherwise (legacy/opaque icons) the first letter in a thin circle.
 * Each icon is rendered once into a small bitmap and cached; the cache is cleared only on package changes.
 */
class IconCache(private val context: Context, private val color: Int) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val cache = HashMap<String, Drawable>()

    private val original = HashMap<String, Drawable>()

    fun get(app: AppEntry): Drawable = cache.getOrPut(app.key) { render(app) }

    /** The app's real, full-colour icon, rendered once into a small bitmap. */
    fun getOriginal(app: AppEntry): Drawable = original.getOrPut(app.key) {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val icon = try {
            launcherApps.resolveActivity(Intent().setComponent(app.component), app.user)?.getIcon(0)
        } catch (e: Exception) {
            null
        }
        if (icon != null) {
            icon.setBounds(0, 0, SIZE, SIZE)
            icon.draw(Canvas(bmp))
        } else {
            drawLetter(Canvas(bmp), app.label)
        }
        BitmapDrawable(context.resources, bmp)
    }

    fun clear() { cache.clear(); original.clear() }

    private fun render(app: AppEntry): Drawable {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val icon = try {
            launcherApps.resolveActivity(Intent().setComponent(app.component), app.user)?.getIcon(0)
        } catch (e: Exception) {
            null
        }
        val adaptive = icon as? AdaptiveIconDrawable
        // Try the themed (monochrome) layer, then the logo silhouette; keep the first that looks like a glyph.
        val layers = listOfNotNull(adaptive?.monochrome, adaptive?.foreground)
        var drawn = false
        for (layer in layers) {
            bmp.eraseColor(Color.TRANSPARENT)
            drawLayer(canvas, layer)
            crisp(bmp) // drop soft shadows / glows so they don't show as grey boxes
            val c = coverage(bmp)
            if (c in MIN_COVER..MAX_COVER) { drawn = true; break }
        }
        if (!drawn) bmp.eraseColor(Color.TRANSPARENT)
        if (!drawn) drawLetter(canvas, app.label)
        return BitmapDrawable(context.resources, bmp)
    }

    /** Adaptive layers are 108dp with a 72dp visible area: draw at 1.5x so the visible part fills the bitmap. */
    private fun drawLayer(canvas: Canvas, layer: Drawable) {
        val d = layer.mutate()
        d.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        val pad = SIZE / 4
        d.setBounds(-pad, -pad, SIZE + pad, SIZE + pad)
        d.draw(canvas)
    }

    /** Alpha threshold: faint pixels (shadows, glows) go transparent, the rest fully opaque in our colour. */
    private fun crisp(bmp: Bitmap) {
        val px = IntArray(SIZE * SIZE)
        bmp.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
        for (i in px.indices) px[i] = if (Color.alpha(px[i]) >= 140) color else Color.TRANSPARENT
        bmp.setPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
    }

    /** Share of opaque pixels. Too little = an empty/partial glyph; too much = a background blob, not a logo. */
    private fun coverage(bmp: Bitmap): Float {
        val px = IntArray(SIZE * SIZE)
        bmp.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
        var n = 0
        for (p in px) if (Color.alpha(p) > 0) n++
        return n.toFloat() / px.size
    }

    private fun drawLetter(canvas: Canvas, label: String) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = SIZE * 0.045f
            this.color = this@IconCache.color
        }
        val c = SIZE / 2f
        canvas.drawCircle(c, c, c - stroke.strokeWidth, stroke)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@IconCache.color
            textSize = SIZE * 0.46f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val letter = label.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•"
        canvas.drawText(letter, c, c - (text.descent() + text.ascent()) / 2, text)
    }

    private companion object {
        const val SIZE = 96 // px; scaled down when drawn, so it stays sharp at list and home sizes
        const val MIN_COVER = 0.04f
        const val MAX_COVER = 0.42f
    }
}
