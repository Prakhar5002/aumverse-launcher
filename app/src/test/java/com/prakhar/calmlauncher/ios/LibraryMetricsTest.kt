package com.prakhar.calmlauncher.ios

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryMetricsTest {
    @Test
    fun matchesIphone17ProAt402() {
        val m = LibraryMetrics.forWidth(402f)
        assertEquals(27f, m.side, 0.6f)
        assertEquals(23f, m.gap, 0.6f)
        assertEquals(162f, m.tile, 0.8f)
        assertEquals(62f, m.icon, 0.6f)
        assertEquals(12f, m.iconGap, 0.6f)
        // Everything adds up to the screen width.
        assertEquals(402f, 2 * m.side + 2 * m.tile + m.gap, 0.5f)
        assertEquals(m.tile, 2 * m.pad + 2 * m.icon + m.iconGap, 0.5f)
    }

    @Test
    fun scalesWithTheScreen() {
        val m = LibraryMetrics.forWidth(411f) // this emulator / S25-class width
        assertEquals(411f, 2 * m.side + 2 * m.tile + m.gap, 0.5f)
        assertEquals(m.tile * 62f / 162f, m.icon, 0.5f)
    }
}
