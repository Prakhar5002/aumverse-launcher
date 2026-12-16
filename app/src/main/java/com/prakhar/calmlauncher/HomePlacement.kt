package com.prakhar.calmlauncher

/**
 * Where the clock block and the home-apps block sit on Minimal home. Saved positions are absolute (from the
 * top of home), so they don't drift when the layout changes; -1 = default layout position. The apps never
 * overlap the clock and both stay inside home.
 */
object HomePlacement {
    /** Returns (clockTop, favTop), all values in px. */
    fun solve(
        top: Int, bottom: Int,
        clockLayoutTop: Int, clockH: Int,
        favLayoutTop: Int, favH: Int,
        gap: Int, clockPref: Int, favPref: Int,
    ): Pair<Int, Int> {
        var clockT = if (clockPref >= 0) clockPref else clockLayoutTop
        var favT = if (favPref >= 0) favPref else favLayoutTop
        val favMax = bottom - favH
        val favMin = clockT + clockH + gap
        favT = if (favMin <= favMax) favT.coerceIn(favMin, favMax) else favMax // no room: bottom limit wins
        val clockMax = favT - gap - clockH
        clockT = clockT.coerceIn(top, maxOf(top, clockMax))
        return clockT to favT
    }

    fun clampX(x: Int, innerWidth: Int, contentWidth: Int): Int = x.coerceIn(0, maxOf(0, innerWidth - contentWidth))
}
