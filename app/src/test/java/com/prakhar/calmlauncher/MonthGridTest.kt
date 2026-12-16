package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class MonthGridTest {
    @Test
    fun april2026StartsWednesday() {
        // 1 April 2026 is a Wednesday → 3 blanks before it in a Sunday-first week.
        val cells = MonthGrid.cells(2026, 4)
        assertEquals(listOf(0, 0, 0, 1, 2, 3, 4), cells.take(7))
        assertEquals(30, cells.max())
        assertEquals(0, cells.size % 7)
    }

    @Test
    fun leapFebruary() {
        assertEquals(29, MonthGrid.cells(2028, 2).max())
        assertEquals(28, MonthGrid.cells(2027, 2).max())
    }
}
