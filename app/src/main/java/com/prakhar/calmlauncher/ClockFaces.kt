package com.prakhar.calmlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import java.util.Calendar

/** Width the parent offers, or Int.MAX_VALUE when it doesn't limit us. */
private fun avail(spec: Int) = if (View.MeasureSpec.getMode(spec) == View.MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else View.MeasureSpec.getSize(spec)

/** Pure helpers for the drawn clock styles (Analog + date, Dot matrix, Digital LCD). */
object ClockMath {
    /** Hour and minute hand angles in degrees, clockwise from 12. */
    fun handAngles(hour24: Int, minute: Int): Pair<Float, Float> =
        ((hour24 % 12) * 30f + minute * 0.5f) to (minute * 6f)

    fun text(hour24: Int, minute: Int, is24: Boolean): String {
        val h = if (is24) hour24 else (hour24 % 12).let { if (it == 0) 12 else it }
        return String.format(java.util.Locale.US, "%02d:%02d", h, minute)
    }

    /** 5×7 dot font; each row's low 5 bits are columns, left = bit 4. */
    val DOT_FONT: Map<Char, IntArray> = mapOf(
        '0' to intArrayOf(0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110),
        '1' to intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110),
        '2' to intArrayOf(0b01110, 0b10001, 0b00001, 0b00010, 0b00100, 0b01000, 0b11111),
        '3' to intArrayOf(0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110),
        '4' to intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010),
        '5' to intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110),
        '6' to intArrayOf(0b00110, 0b01000, 0b10000, 0b11110, 0b10001, 0b10001, 0b01110),
        '7' to intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000),
        '8' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110),
        '9' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100),
        ':' to intArrayOf(0b00000, 0b00100, 0b00100, 0b00000, 0b00100, 0b00100, 0b00000),
    )
}

private fun now() = Calendar.getInstance()
private fun is24(c: Context) = android.text.format.DateFormat.is24HourFormat(c)

/**
 * Analog face + day/date tile (the Phi Clock look): a dark square with an analog clock,
 * then a column with the weekday on grey and the date on white. Redrawn once a minute.
 */
class AnalogDateView(context: Context) : View(context) {
    var scale = 1f
        set(v) { field = v; requestLayout(); invalidate() }
    var face: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Never wider than the screen allows (big clock size + narrow phone).
        val h = minOf(124 * d * scale, avail(widthMeasureSpec) / 1.62f).toInt()
        setMeasuredDimension((h * 1.62f).toInt(), h)
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val rad = h * 0.14f
        val sq = h // analog square
        val c0 = now()
        // left: analog square
        p.style = Paint.Style.FILL; p.color = Color.rgb(28, 28, 32)
        r.set(0f, 0f, sq + rad, h); c.drawRoundRect(r, rad, rad, p)
        val cx = sq / 2f; val cy = h / 2f; val R = sq * 0.38f
        p.color = Color.argb(150, 255, 255, 255)
        for (i in 0 until 60) {
            val a = Math.toRadians(i * 6.0)
            val long = i % 5 == 0
            p.strokeWidth = if (long) d * 1.6f * scale else d * 0.8f * scale
            p.style = Paint.Style.STROKE
            val r1 = R * (if (long) 0.84f else 0.9f)
            c.drawLine(cx + (r1 * Math.sin(a)).toFloat(), cy - (r1 * Math.cos(a)).toFloat(),
                cx + (R * Math.sin(a)).toFloat(), cy - (R * Math.cos(a)).toFloat(), p)
        }
        val (ha, ma) = ClockMath.handAngles(c0.get(Calendar.HOUR_OF_DAY), c0.get(Calendar.MINUTE))
        p.color = Color.WHITE; p.strokeCap = Paint.Cap.ROUND
        fun hand(deg: Float, len: Float, w: Float) {
            val a = Math.toRadians(deg.toDouble())
            p.strokeWidth = w
            c.drawLine(cx, cy, cx + (len * Math.sin(a)).toFloat(), cy - (len * Math.cos(a)).toFloat(), p)
        }
        hand(ha, R * 0.5f, d * 3f * scale)
        hand(ma, R * 0.78f, d * 2f * scale)
        p.style = Paint.Style.FILL; c.drawCircle(cx, cy, d * 3f * scale, p)
        // right: weekday (grey) over date (white)
        val x0 = sq; val w = width - sq
        p.color = Color.rgb(132, 132, 140)
        r.set(x0, 0f, x0 + w, h / 2f); c.drawRoundRect(r, rad, rad, p); c.drawRect(x0, rad, x0 + rad, h / 2f, p)
        c.drawRect(x0, 0f, x0 + rad, rad, p)
        p.color = Color.rgb(242, 242, 245)
        r.set(x0, h / 2f, x0 + w, h); c.drawRoundRect(r, rad, rad, p); c.drawRect(x0, h / 2f, x0 + rad, h - rad, p)
        c.drawRect(x0, h / 2f, x0 + w, h / 2f + rad, p); c.drawRect(x0, h - rad, x0 + rad, h, p)
        p.typeface = face; p.textAlign = Paint.Align.CENTER
        p.textSize = h * 0.2f; p.color = Color.WHITE
        val day = android.text.format.DateFormat.format("EEE", c0).toString().uppercase()
        c.drawText(day, x0 + w / 2f, h * 0.25f - (p.descent() + p.ascent()) / 2, p)
        p.textSize = h * 0.24f; p.color = Color.rgb(90, 90, 100)
        c.drawText(c0.get(Calendar.DAY_OF_MONTH).toString(), x0 + w / 2f, h * 0.75f - (p.descent() + p.ascent()) / 2, p)
    }
}

/** "HH:MM" as glowing 5×7 dot-matrix glyphs (the Nothing-phone look). */
class DotMatrixClockView(context: Context) : View(context) {
    var scale = 1f
        set(v) { field = v; requestLayout(); invalidate() }
    var color = Color.WHITE
        set(v) { if (v != field) { field = v; invalidate() } }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private var pitch = 11.5f * d // distance between dot centres, set in onMeasure

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 4 digits × 5 cols + colon 3 cols + 4 gaps of 1 col = 27 columns; 7 rows. Shrinks to fit the width.
        pitch = minOf(11.5f * d * scale, avail(widthMeasureSpec) / 27f)
        setMeasuredDimension((27 * pitch).toInt(), (7 * pitch).toInt())
    }

    override fun onDraw(c: Canvas) {
        val c0 = now()
        val text = ClockMath.text(c0.get(Calendar.HOUR_OF_DAY), c0.get(Calendar.MINUTE), is24(context))
        val rad = pitch * 0.36f
        var col = 0
        for (ch in text) {
            val g = ClockMath.DOT_FONT[ch] ?: continue
            val colsUsed = if (ch == ':') 3 else 5
            val firstBit = if (ch == ':') 3 else 4 // colon glyph lives in the middle 3 columns
            for (row in 0 until 7) for (k in 0 until colsUsed) {
                val on = g[row] shr (firstBit - k) and 1 == 1
                p.color = if (on) color else (color and 0xFFFFFF) or (26 shl 24)
                c.drawCircle((col + k) * pitch + pitch / 2, row * pitch + pitch / 2, rad, p)
            }
            col += colsUsed + 1
        }
    }
}

/** Retro LCD digits: [SevenSegmentView] sized for home, with the time set each minute. */
class LcdClockView(context: Context) : android.widget.FrameLayout(context) {
    var scale = 1f
        set(v) { field = v; requestLayout() }
    private val seg = SevenSegmentView(context)
    var color: Int
        get() = seg.color
        set(v) { seg.color = v; seg.invalidate() }
    /** Digit thickness and width multipliers (see [SevenSegmentView]). */
    var thickness: Float
        get() = seg.thickness
        set(v) { seg.thickness = v }
    var stretch = 1f
        set(v) { field = v; seg.widthScale = v; requestLayout() }
    private val d = resources.displayMetrics.density

    init { addView(seg) }

    fun update() {
        val c0 = now()
        seg.text = ClockMath.text(c0.get(Calendar.HOUR_OF_DAY), c0.get(Calendar.MINUTE), is24(context))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = minOf((270 * d * scale * stretch).toInt(), avail(widthMeasureSpec))
        super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
    }
}
