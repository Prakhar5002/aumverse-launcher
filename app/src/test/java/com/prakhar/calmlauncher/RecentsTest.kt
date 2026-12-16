package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentsTest {
    @Test
    fun newestFirstNoDuplicatesCapped() {
        var r = emptyList<String>()
        r = Recents.push(r, "a"); r = Recents.push(r, "b"); r = Recents.push(r, "c")
        assertEquals(listOf("c", "b", "a"), r)
        r = Recents.push(r, "a") // reopening moves it to the front
        assertEquals(listOf("a", "c", "b"), r)
        val many = (1..20).fold(emptyList<String>()) { acc, i -> Recents.push(acc, "k$i") }
        assertEquals(Recents.MAX, many.size)
        assertEquals("k20", many.first())
    }

    @Test
    fun visibleSkipsHiddenAndUninstalled() {
        val r = listOf("x", "gone", "y", "secret", "z")
        assertEquals(listOf("x", "y"), Recents.visible(r, installed = setOf("x", "y", "z", "secret"), hidden = setOf("secret"), limit = 2))
    }
}
