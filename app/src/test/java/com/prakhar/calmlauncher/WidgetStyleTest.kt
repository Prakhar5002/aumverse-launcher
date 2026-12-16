package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetStyleTest {
    @Test fun roundTrip() {
        val s = WidgetStyle(background = false, opacity = 35, colour = WidgetStyle.LIGHT, shape = 4)
        assertEquals(s, WidgetStyle.decode(s.encode()))
    }

    @Test fun badStoredValuesAreIgnoredOrClamped() {
        assertNull(WidgetStyle.decode(null))
        assertNull(WidgetStyle.decode("garbage"))
        assertNull(WidgetStyle.decode("1|x|0|2"))
        assertEquals(WidgetStyle(true, 100, WidgetStyle.ORIGINAL, WidgetStyle.SHAPE_COUNT - 1), WidgetStyle.decode("1|250|9|99"))
    }

    @Test fun shapesGetRounderAndTheLastIsAPill() {
        val d = 2f
        val radii = (0 until WidgetStyle.SHAPE_COUNT - 1).map { WidgetStyle(shape = it).radiusPx(d, 400, 200) }
        assertEquals(radii.sorted(), radii)
        assertEquals(100f, WidgetStyle(shape = 4).radiusPx(d, 400, 200)) // half the short side
    }

    @Test fun defaultKeepsTheWidgetAsItIs() {
        val s = WidgetStyle()
        assertEquals(WidgetStyle.ORIGINAL, s.colour); assertEquals(100, s.opacity); assertEquals(true, s.background)
    }

    @Test fun oneUiShapesMatchTheMeasuredPatterns() {
        fun r(i: Int) = WidgetStyle(shape = WidgetStyle.LEAF_START + i).cornerRadii(1f, 200, 200).toList()
        val big = 32f; val small = 12f // 16% and 6% of 200
        assertEquals(listOf(big, small, big, small), r(0)) // TL + BR big
        assertEquals(listOf(small, big, small, big), r(1)) // TR + BL big
        assertEquals(listOf(small, big, big, big), r(2))   // only TL small
        assertEquals(listOf(big, small, big, big), r(3))   // only TR small
    }

    @Test fun evenShapesHaveFourEqualCorners() {
        val r = WidgetStyle(shape = 2).cornerRadii(2f, 400, 200)
        assertEquals(1, r.toSet().size)
    }

    @Test fun allShapesSurviveSaving() = (0 until WidgetStyle.SHAPE_COUNT).forEach {
        assertEquals(it, WidgetStyle.decode(WidgetStyle(shape = it).encode())!!.shape)
    }
}
