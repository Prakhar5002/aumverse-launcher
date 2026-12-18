package com.prakhar.calmlauncher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BackupScrubTest {
    private val h = "com.secret/.Main#0"
    private val hidden = setOf(h)

    @Test
    fun listsAndSetsLoseHiddenApps() {
        assertEquals("a/.A#0\nb/.B#0", BackupScrub.value("a/.A#0\n$h\nb/.B#0", hidden))
        assertEquals(setOf("a/.A#0"), BackupScrub.value(setOf("a/.A#0", h), hidden))
    }

    @Test
    fun singleValuesPointingAtAHiddenAppAreDropped() {
        assertNull(BackupScrub.value(h, hidden))          // swipe target
        assertNull(BackupScrub.value("app:$h", hidden))   // corner button
        assertEquals("focus", BackupScrub.value("focus", hidden))
    }

    @Test
    fun jsonIsCleanedAtAnyDepth() {
        // iOS layout: an app item, a folder holding the app, and the dock
        val layout = JSONObject()
            .put("dock", JSONArray().put(h).put("a/.A#0"))
            .put("pages", JSONArray().put(JSONObject().put("items", JSONArray()
                .put(JSONObject().put("t", "app").put("k", h))
                .put(JSONObject().put("t", "folder").put("ks", JSONArray().put(h).put("b/.B#0"))))))
        val out = BackupScrub.value(layout.toString(), hidden) as String
        assertFalse(h in out)
        val items = JSONObject(out).getJSONArray("pages").getJSONObject(0).getJSONArray("items")
        assertEquals(1, items.length()) // the app item is gone, the folder stays
        assertEquals("b/.B#0", items.getJSONObject(0).getJSONArray("ks").getString(0))
        // {key: folder} maps lose the hidden key
        assertEquals("{\"a/.A#0\":\"Work\"}", BackupScrub.value(JSONObject().put(h, "Social").put("a/.A#0", "Work").toString(), hidden))
    }

    @Test
    fun nothingHiddenMeansNothingChanges() {
        assertEquals("a\nb", BackupScrub.value("a\nb", emptySet()))
        assertEquals(42, BackupScrub.value(42, hidden))
    }
}
