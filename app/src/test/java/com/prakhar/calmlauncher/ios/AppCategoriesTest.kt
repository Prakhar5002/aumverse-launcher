package com.prakhar.calmlauncher.ios

import android.content.pm.ApplicationInfo.CATEGORY_AUDIO
import android.content.pm.ApplicationInfo.CATEGORY_GAME
import android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY
import android.content.pm.ApplicationInfo.CATEGORY_SOCIAL
import android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED
import android.content.pm.ApplicationInfo.CATEGORY_VIDEO
import org.junit.Assert.assertEquals
import org.junit.Test

class AppCategoriesTest {
    private fun app(key: String, cat: Int, work: Boolean = false) =
        LibApp(key, key.replaceFirstChar { it.uppercase() }, cat, work)

    @Test
    fun groupsInFixedOrder() {
        val g = AppCategories.group(
            listOf(app("zoom", CATEGORY_PRODUCTIVITY), app("insta", CATEGORY_SOCIAL), app("spotify", CATEGORY_AUDIO),
                app("chess", CATEGORY_GAME), app("misc", CATEGORY_UNDEFINED), app("yt", CATEGORY_VIDEO)),
        )
        assertEquals(listOf("Social", "Entertainment", "Productivity", "Games", "Other"), g.map { it.title })
        assertEquals(listOf("spotify", "yt"), g[1].keys) // alphabetical by label
    }

    @Test
    fun appInTwoCustomFoldersStaysInTheFirstOnly() {
        val apps = listOf(app("zoom", CATEGORY_PRODUCTIVITY), app("insta", CATEGORY_SOCIAL))
        val g = AppCategories.group(apps, custom = listOf(LibGroup("A", listOf("zoom")), LibGroup("B", listOf("zoom", "insta"))))
        assertEquals(listOf("zoom"), g[0].keys)
        assertEquals(listOf("insta"), g[1].keys)
    }

    @Test
    fun workAppsOnlyInWork() {
        val g = AppCategories.group(listOf(app("slack", CATEGORY_PRODUCTIVITY, work = true)))
        assertEquals(listOf("Work"), g.map { it.title })
    }

    @Test
    fun emptyGroupsOmitted() {
        assertEquals(emptyList<LibGroup>(), AppCategories.group(emptyList()))
    }

    @Test
    fun customFoldersComeFirstAndLeaveAutoGroups() {
        val apps = listOf(app("insta", CATEGORY_SOCIAL), app("zoom", CATEGORY_PRODUCTIVITY), app("misc", CATEGORY_UNDEFINED))
        val g = AppCategories.group(apps, custom = listOf(LibGroup("Daily", listOf("zoom", "gone"))))
        assertEquals(listOf("Daily", "Social", "Other"), g.map { it.title })
        assertEquals(listOf("zoom"), g[0].keys) // uninstalled "gone" dropped, zoom no longer in Productivity
    }

    @Test
    fun emptyCustomFolderStillShown() {
        val g = AppCategories.group(emptyList(), custom = listOf(LibGroup("New", emptyList())))
        assertEquals(listOf("New"), g.map { it.title })
    }

    @Test
    fun movedAppGoesToChosenBuiltInGroup() {
        val apps = listOf(app("insta", CATEGORY_SOCIAL), app("zoom", CATEGORY_PRODUCTIVITY))
        val g = AppCategories.group(apps, moved = mapOf("insta" to "News", "zoom" to "Nope"))
        assertEquals(listOf("Productivity", "News"), g.map { it.title }) // empty News appears; bad title ignored
        assertEquals(listOf("insta"), g[1].keys)
    }

    @Test
    fun customFolderBeatsMove() {
        val g = AppCategories.group(listOf(app("zoom", CATEGORY_PRODUCTIVITY)),
            custom = listOf(LibGroup("Daily", listOf("zoom"))), moved = mapOf("zoom" to "Games"))
        assertEquals(listOf("Daily"), g.map { it.title })
    }

    @Test
    fun unfiledAppsAppearExactlyOnce() {
        val apps = listOf(
            app("insta", CATEGORY_SOCIAL), app("zoom", CATEGORY_PRODUCTIVITY), app("misc", CATEGORY_UNDEFINED),
            app("odd", 9999), app("slack", CATEGORY_PRODUCTIVITY, work = true), app("fresh", CATEGORY_GAME),
            app("chess", CATEGORY_GAME), app("yt", CATEGORY_VIDEO),
        )
        val g = AppCategories.group(apps, custom = listOf(LibGroup("Daily", listOf("chess"))),
            moved = mapOf("yt" to "Work", "slack" to "Other"))
        val shown = g.flatMap { it.keys }
        assertEquals(apps.map { it.key }.sorted(), shown.sorted())
    }

    @Test
    fun savedOrderComesFirstThenTheRestInDefaultOrder() {
        val g = listOf("Mine", "Social", "Games", "Other").map { LibGroup(it, emptyList()) }
        assertEquals(listOf("Other", "Social", "Mine", "Games"),
            AppCategories.ordered(g, listOf("Other", "Gone", "Social")).map { it.title })
    }

    @Test
    fun reorderSwapsTheTwoFoldersAndKeepsUnshownOnes() {
        val shown = listOf("Mine", "Social", "Games", "Other")
        val saved = AppCategories.reorder(shown, from = 3, to = 0, saved = listOf("Old"))
        assertEquals(listOf("Other", "Social", "Games", "Mine", "Old"), saved.take(5))
        assertEquals(saved.distinct(), saved)
        assert(AppCategories.builtIn.all { it in saved }) // empty built-ins keep a place for later
        assertEquals(listOf("Games", "Social", "Mine", "Other"), AppCategories.reorder(shown, 0, 2, emptyList()).take(4))
    }

    @Test
    fun swappedExchangesTwoItemsOnly() {
        val l = listOf("a", "b", "c", "d")
        assertEquals(listOf("a", "d", "c", "b"), AppCategories.swapped(l, 1, 3))
        assertEquals(listOf("a", "d", "c", "b"), AppCategories.swapped(l, 3, 1))
        assertEquals(l, AppCategories.swapped(l, 2, 2))
        assertEquals(l, AppCategories.swapped(l, 0, 9)) // out of range: unchanged
    }

    @Test
    fun appsInsideAFolderFollowTheDraggedOrderThenAToZ() {
        val g = listOf(LibGroup("Other", listOf("a", "b", "c", "d")), LibGroup("Social", listOf("x", "y")))
        val out = AppCategories.arranged(g, mapOf("Other" to listOf("c", "gone", "a")))
        assertEquals(listOf("c", "a", "b", "d"), out[0].keys) // new or unsaved apps follow; uninstalled ones ignored
        assertEquals(listOf("x", "y"), out[1].keys)
    }

    @Test
    fun appsCanBeInNoFolder() {
        val apps = listOf(app("insta", CATEGORY_SOCIAL), app("zoom", CATEGORY_PRODUCTIVITY), app("chess", CATEGORY_GAME))
        val g = AppCategories.group(apps, moved = mapOf("zoom" to AppCategories.NO_FOLDER), deleted = setOf("Games"))
        assertEquals(listOf("Social"), g.map { it.title }) // zoom taken out, Games deleted
        val shown = g.flatMap { it.keys }
        assertEquals(shown.distinct(), shown) // never twice
    }

    @Test
    fun movingIntoAFolderBringsAnUnfiledAppBack() {
        val g = AppCategories.group(listOf(app("zoom", CATEGORY_PRODUCTIVITY)), custom = listOf(LibGroup("Daily", listOf("zoom"))),
            moved = mapOf("zoom" to AppCategories.NO_FOLDER))
        assertEquals(listOf("zoom"), g.single().keys)
    }

    @Test
    fun customFolderNamedLikeABuiltInIsRenamedOnce() {
        val saved = listOf(LibGroup("work", listOf("a")), LibGroup("Daily", listOf("b")), LibGroup("Daily", listOf("c")), LibGroup("Work 2", emptyList()))
        val fixed = AppCategories.uniqueTitles(saved, AppCategories.builtIn)
        assertEquals(listOf("work 2", "Daily", "Daily 2", "Work 2 2"), fixed.map { it.title })
        assertEquals(listOf("a"), fixed[0].keys) // apps stay with their folder
        assertEquals(fixed, AppCategories.uniqueTitles(fixed, AppCategories.builtIn)) // stable: nothing to fix the next time
    }

    @Test
    fun hiddenBuiltInIsFoundByItsNameSoItCanComeBack() {
        val shownAs = { t: String -> t }
        // Entertainment isn't on screen (no such apps, or deleted): typing its name brings it back.
        assertEquals("Entertainment", AppCategories.hiddenBuiltIn("entertainment ", listOf("Social", "Games"), shownAs))
        assertEquals("Work", AppCategories.hiddenBuiltIn("WORK", emptyList(), shownAs))
        // On screen already: that's a real clash, not a hidden folder.
        assertEquals(null, AppCategories.hiddenBuiltIn("Entertainment", listOf("Entertainment"), shownAs))
        // Not a built-in name at all.
        assertEquals(null, AppCategories.hiddenBuiltIn("Movies", emptyList(), shownAs))
    }

    @Test
    fun renamedHiddenBuiltInIsFoundByEitherName() {
        val shownAs = { t: String -> if (t == "Entertainment") "Fun" else t }
        assertEquals("Entertainment", AppCategories.hiddenBuiltIn("fun", emptyList(), shownAs))
        assertEquals("Entertainment", AppCategories.hiddenBuiltIn("Entertainment", emptyList(), shownAs))
    }

    @Test
    fun folderTurnedIntoBuiltInKeepsItsPlace() {
        // Dragged before: the built-in takes the folder's slot and isn't listed twice.
        assertEquals(listOf("Shop", "Entertainment", "Social"),
            AppCategories.renamedInOrder(listOf("Shop", "Fun2", "Social", "Entertainment"), emptyList(), "Fun2", "Entertainment"))
        // Never dragged: today's on-screen order is kept, with the folder's slot renamed.
        assertEquals(listOf("Shop", "Entertainment", "Social"),
            AppCategories.renamedInOrder(emptyList(), listOf("Shop", "Fun2", "Social"), "Fun2", "Entertainment"))
    }
}
