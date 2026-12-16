package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockMathTest {
    @Test
    fun handAngles() {
        assertEquals(0f to 0f, ClockMath.handAngles(0, 0))       // midnight: both up
        assertEquals(90f to 0f, ClockMath.handAngles(3, 0))      // 3:00
        assertEquals(105f to 180f, ClockMath.handAngles(3, 30))  // hour hand halfway to 4
        assertEquals(15f to 180f, ClockMath.handAngles(12, 30))  // 12h wraps
        assertEquals(165f to 180f, ClockMath.handAngles(17, 30)) // 24h input
    }

    @Test
    fun dotFontCoversClockCharsWithFiveBySevenGlyphs() {
        for (ch in "0123456789:") {
            val g = ClockMath.DOT_FONT[ch]
            assertTrue("missing $ch", g != null)
            assertEquals(7, g!!.size)
            assertTrue(g.all { it in 0..0b11111 })
        }
        assertTrue(ClockMath.DOT_FONT.getValue('8').all { it != 0 }) // 8 lights every row
    }

    @Test
    fun clockText() {
        assertEquals("09:05", ClockMath.text(9, 5, true))
        assertEquals("21:05", ClockMath.text(21, 5, true))
        assertEquals("09:05", ClockMath.text(21, 5, false))
        assertEquals("12:00", ClockMath.text(0, 0, false))
        assertEquals("12:30", ClockMath.text(12, 30, false))
    }
}
