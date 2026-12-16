package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class HomePlacementTest {
    // Home content area 100..1900, clock block 300 tall, apps block 600 tall, gap 40.
    private fun solve(clockPref: Int, favPref: Int, clockLayout: Int = 500, favLayout: Int = 900) =
        HomePlacement.solve(top = 100, bottom = 1900, clockLayoutTop = clockLayout, clockH = 300,
            favLayoutTop = favLayout, favH = 600, gap = 40, clockPref = clockPref, favPref = favPref)

    @Test
    fun defaultsKeepTheLayoutPositions() = assertEquals(500 to 900, solve(-1, -1))

    @Test
    fun savedPositionsStayPutWhateverTheLayoutDoes() {
        // Same saved spots, different layout positions (apps added, clock resized…): same result.
        assertEquals(200 to 1200, solve(200, 1200))
        assertEquals(200 to 1200, solve(200, 1200, clockLayout = 650, favLayout = 1100))
    }

    @Test
    fun clockMovedDownPushesAppsDown() = assertEquals(700 to 1040, solve(700, -1))

    @Test
    fun appsCannotOverlapTheClockOrLeaveTheScreen() {
        assertEquals(500 to 840, solve(-1, 300))    // apps dragged up into the clock → stop under it
        assertEquals(500 to 1300, solve(-1, 1800))  // apps dragged off the bottom → stop at the bottom
        assertEquals(100 to 900, solve(0, -1))      // clock above the top → stop at the top
    }

    @Test
    fun clockGivesWayWhenAppsAreAtTheBottomLimit() = assertEquals(960 to 1300, solve(1500, -1))

    @Test
    fun sidewaysStaysInsideTheMargins() {
        assertEquals(120, HomePlacement.clampX(120, innerWidth = 900, contentWidth = 500))
        assertEquals(400, HomePlacement.clampX(999, innerWidth = 900, contentWidth = 500))
        assertEquals(0, HomePlacement.clampX(-5, innerWidth = 900, contentWidth = 500))
        assertEquals(0, HomePlacement.clampX(50, innerWidth = 400, contentWidth = 500)) // wider than space
    }
}
