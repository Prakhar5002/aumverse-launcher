package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class PrefsTest {
    @Test
    fun styleDefaultsToMinimal() {
        assertEquals("minimal", Prefs.normalizeStyle(null))
        assertEquals("ios", Prefs.normalizeStyle("ios"))
        assertEquals("minimal", Prefs.normalizeStyle("x"))
    }
}
