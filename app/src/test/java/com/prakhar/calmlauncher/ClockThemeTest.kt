package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockThemeTest {
    @Test
    fun luminanceOfPlainColours() {
        assertEquals(1f, ClockTheme.luminance(0xFFFFFF), 0.01f)
        assertEquals(0f, ClockTheme.luminance(0x000000), 0.01f)
        assertTrue(ClockTheme.luminance(0xF5E6C8) > 0.75f) // cream wallpaper is light
    }

    @Test
    fun autoPicksDarkTextOnlyWhenTheDimmedWallpaperIsStillLight() {
        assertTrue(ClockTheme.darkTextFor(0xF5F5F5, dimPercent = 0))   // white wallpaper, no dim → dark text
        assertFalse(ClockTheme.darkTextFor(0xF5F5F5, dimPercent = 60)) // dimmed to grey-dark → white text
        assertFalse(ClockTheme.darkTextFor(0x202020, dimPercent = 0))  // dark wallpaper → white text
        assertFalse(ClockTheme.darkTextFor(null, dimPercent = 0))      // unknown/pure black → white text
    }

    @Test
    fun secondaryIsATranslucentVersionOfPrimary() {
        val s = ClockTheme.secondary(0xFF112233.toInt())
        assertEquals(0x112233, s and 0xFFFFFF)
        assertTrue((s ushr 24) in 100..200)
    }
}
