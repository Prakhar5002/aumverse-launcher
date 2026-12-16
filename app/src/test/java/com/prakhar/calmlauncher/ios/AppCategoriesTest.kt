package com.prakhar.calmlauncher.ios

import android.content.pm.ApplicationInfo.CATEGORY_AUDIO
import android.content.pm.ApplicationInfo.CATEGORY_GAME
import android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY
import android.content.pm.ApplicationInfo.CATEGORY_SOCIAL
import android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED
import android.content.pm.ApplicationInfo.CATEGORY_VIDEO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AppCategoriesTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 100 * day
    private fun app(key: String, cat: Int, ageDays: Int = 365, work: Boolean = false) =
        LibApp(key, key.replaceFirstChar { it.uppercase() }, cat, now - ageDays * day, work)

    @Test
    fun groupsInFixedOrder() {
        val g = AppCategories.group(
            listOf(app("zoom", CATEGORY_PRODUCTIVITY), app("insta", CATEGORY_SOCIAL), app("spotify", CATEGORY_AUDIO),
                app("chess", CATEGORY_GAME), app("misc", CATEGORY_UNDEFINED), app("yt", CATEGORY_VIDEO)), now,
        )
        assertEquals(listOf("Social", "Entertainment", "Productivity", "Games", "Other"), g.map { it.title })
        assertEquals(listOf("spotify", "yt"), g[1].keys) // alphabetical by label
    }

    @Test
    fun recentlyAddedWindowAndCap() {
        val apps = (0 until 10).map { app("new$it", CATEGORY_UNDEFINED, ageDays = it) } + app("old", CATEGORY_UNDEFINED, ageDays = 15)
        val recent = AppCategories.group(apps, now).first()
        assertEquals("Recently Added", recent.title)
        assertEquals(8, recent.keys.size)
        assertEquals("new0", recent.keys.first()) // newest first
        assertFalse("old" in recent.keys)
    }

    @Test
    fun workAppsOnlyInWork() {
        val g = AppCategories.group(listOf(app("slack", CATEGORY_PRODUCTIVITY, work = true)), now)
        assertEquals(listOf("Work"), g.map { it.title })
    }

    @Test
    fun emptyGroupsOmitted() {
        assertEquals(emptyList<LibGroup>(), AppCategories.group(emptyList(), now))
    }

    @Test
    fun customFoldersComeFirstAndLeaveAutoGroups() {
        val apps = listOf(app("insta", CATEGORY_SOCIAL), app("zoom", CATEGORY_PRODUCTIVITY), app("misc", CATEGORY_UNDEFINED))
        val g = AppCategories.group(apps, now, custom = listOf(LibGroup("Daily", listOf("zoom", "gone"))))
        assertEquals(listOf("Daily", "Social", "Other"), g.map { it.title })
        assertEquals(listOf("zoom"), g[0].keys) // uninstalled "gone" dropped, zoom no longer in Productivity
    }

    @Test
    fun emptyCustomFolderStillShown() {
        val g = AppCategories.group(emptyList(), now, custom = listOf(LibGroup("New", emptyList())))
        assertEquals(listOf("New"), g.map { it.title })
    }
}
