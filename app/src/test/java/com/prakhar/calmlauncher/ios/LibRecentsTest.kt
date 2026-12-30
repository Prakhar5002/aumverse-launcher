package com.prakhar.calmlauncher.ios

import org.junit.Assert.assertEquals
import org.junit.Test

class LibRecentsTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day
    private val old = 10 * day

    @Test fun newInstallsComeFirstNewestFirst() {
        val installed = mapOf("mail" to old, "game" to now - 2 * day, "bank" to now - day)
        assertEquals(listOf("bank", "game", "mail"), LibRecents.keys(installed, recent = listOf("mail"), counts = emptyMap(), now = now))
    }

    @Test fun anInstallOlderThanAWeekIsNoLongerNew() {
        val installed = mapOf("game" to now - 8 * day, "mail" to old)
        assertEquals(listOf("mail"), LibRecents.keys(installed, recent = listOf("mail"), counts = emptyMap(), now = now))
    }

    @Test fun latestOpensThenMostUsed() {
        val installed = listOf("a", "b", "c", "d", "e", "f", "top").associateWith { old }
        val recent = listOf("a", "b", "c", "d", "e", "f")
        val counts = mapOf("top" to 50, "f" to 3)
        assertEquals(listOf("a", "b", "c", "d", "top", "f", "e"), LibRecents.keys(installed, recent, counts, now))
    }

    @Test fun uninstalledOrHiddenAppsNeverShow() {
        // Hidden and uninstalled apps are left out of installedAt by the caller.
        assertEquals(listOf("mail"), LibRecents.keys(mapOf("mail" to old), listOf("gone", "mail"), mapOf("gone" to 9), now))
    }

    @Test fun neverMoreThanTheLimitAndNoRepeats() {
        val installed = (1..30).associate { "app$it" to now - it }
        val got = LibRecents.keys(installed, recent = listOf("app1", "app2"), counts = mapOf("app1" to 5), now = now)
        assertEquals(LibRecents.LIMIT, got.size)
        assertEquals(got.distinct(), got)
    }
}
