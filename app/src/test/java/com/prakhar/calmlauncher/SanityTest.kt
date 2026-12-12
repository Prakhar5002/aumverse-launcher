package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class SanityTest {
    @Test
    fun sanity() {
        assertEquals("nine\nforty-one", WordClock.format(9, 41, false))
    }
}
