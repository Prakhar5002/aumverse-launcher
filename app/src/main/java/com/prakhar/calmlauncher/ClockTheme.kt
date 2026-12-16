package com.prakhar.calmlauncher

/** Clock colour choices for Minimal home, and the "Auto" rule that keeps the time readable on any wallpaper. */
object ClockTheme {
    /** 0 = Auto (from the wallpaper); the rest are fixed colours (ARGB). */
    val NAMES = listOf("Auto", "White", "Black", "Gold", "Cream", "Mint", "Sky", "Rose")
    val COLORS = intArrayOf(
        0, 0xFFF2F2F5.toInt(), 0xFF111114.toInt(), 0xFFC9A86A.toInt(),
        0xFFF3E9D2.toInt(), 0xFF9FE3C4.toInt(), 0xFF9CCBFF.toInt(), 0xFFF4A7B9.toInt(),
    )
    const val AUTO_LIGHT = 0xFFF2F2F5.toInt()
    const val AUTO_DARK = 0xFF141418.toInt()

    /** Relative luminance (0..1) of an RGB colour, sRGB-weighted. */
    fun luminance(rgb: Int): Float {
        fun ch(shift: Int): Float {
            val c = ((rgb shr shift) and 0xFF) / 255f
            return if (c <= 0.03928f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        }
        return 0.2126f * ch(16) + 0.7152f * ch(8) + 0.0722f * ch(0)
    }

    /** Dark text only if the wallpaper is still light after the home dimming (null = unknown → light text). */
    fun darkTextFor(wallpaperRgb: Int?, dimPercent: Int): Boolean {
        if (wallpaperRgb == null) return false
        val effective = luminance(wallpaperRgb) * (1f - dimPercent.coerceIn(0, 100) / 100f)
        return effective > 0.45f
    }

    /** Secondary parts (minutes, date) use the same colour, partly transparent. */
    fun secondary(primary: Int): Int = (primary and 0xFFFFFF) or (150 shl 24)
}
