package com.prakhar.calmlauncher.ios

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IosLayoutTest {
    private fun keys(n: Int, p: String = "app") = (0 until n).map { "$p$it" }

    @Test
    fun seedFillsPagesInReadingOrder() {
        val favs = listOf("f0", "f1", "f2")
        val l = IosLayout.seed(4, 6, dock = listOf("d0", "d1"), favourites = favs, others = keys(50))
        assertEquals(3, l.pages.size) // 53 apps / 24 per page
        val first = l.pages[0].items
        assertEquals(24, first.size)
        assertEquals(AppItem("f0", 0, 0), first[0])
        assertEquals(AppItem("f2", 2, 0), first[2])
        assertEquals(AppItem("app0", 3, 0), first[3])
        assertEquals(AppItem("app1", 0, 1), first[4])
        assertEquals(listOf("d0", "d1"), l.dock)
        assertEquals(5, l.pages[2].items.size)
    }

    @Test
    fun seedSkipsDockAndDuplicateKeys() {
        val l = IosLayout.seed(4, 6, dock = listOf("a"), favourites = listOf("a", "b"), others = listOf("b", "c"))
        assertEquals(listOf("b", "c"), l.pages[0].items.map { (it as AppItem).key })
    }

    @Test
    fun jsonRoundTrip() {
        var l = IosLayout.seed(4, 6, listOf("d"), listOf("a", "b", "c"), keys(5))
        l = l.makeFolder(Pos(0, 1, 0), Pos(0, 0, 0), "Social")
        l = l.withWidget(1, 42, "com.x/.W", 2, 2)!!
        val back = IosLayout.fromJson(l.toJson())
        assertEquals(l, back)
        assertNull(IosLayout.fromJson("garbage"))
        assertNull(IosLayout.fromJson(null))
    }

    @Test
    fun uninstallDissolvesFolderAndCollapsesPage() {
        var l = IosLayout(4, 6, listOf(Page(listOf(AppItem("x", 0, 0))), Page(listOf(FolderItem("f1", "F", listOf("a", "b"), 0, 0)))), emptyList())
        l = l.withoutApp("b")
        assertEquals(listOf(AppItem("a", 0, 0)), l.pages[1].items)
        l = l.withoutApp("a")
        assertEquals(1, l.pages.size) // empty page collapsed
        l = l.withoutApp("x")
        assertEquals(1, l.pages.size) // last page kept, empty
        assertTrue(l.pages[0].items.isEmpty())
    }

    @Test
    fun uninstallRemovesFromDock() {
        val l = IosLayout.seed(4, 6, listOf("d0", "d1"), emptyList(), listOf("a")).withoutApp("d0")
        assertEquals(listOf("d1"), l.dock)
    }

    @Test
    fun newAppGoesToLastPageFirstFreeCell() {
        var l = IosLayout.seed(4, 6, emptyList(), emptyList(), keys(5))
        l = l.withNewApp("new")
        assertEquals(AppItem("new", 1, 1), l.pages[0].items.last())
        assertEquals(l, l.withNewApp("new")) // already present: unchanged
        var full = IosLayout.seed(4, 6, emptyList(), emptyList(), keys(24))
        full = full.withNewApp("n2")
        assertEquals(2, full.pages.size)
        assertEquals(AppItem("n2", 0, 0), full.pages[1].items.single())
    }

    @Test
    fun moveSwapsAndDockLimit() {
        var l = IosLayout.seed(4, 6, listOf("d0", "d1", "d2", "d3", "d4"), emptyList(), keys(3))
        l = l.move(Pos(0, 0, 0), Pos(0, 2, 0)) // app0 onto app2: swap
        assertEquals("app2", (l.itemAt(0, 0, 0) as AppItem).key)
        assertEquals("app0", (l.itemAt(0, 2, 0) as AppItem).key)
        l = l.move(Pos(0, 1, 0), Pos(0, 3, 3)) // to empty cell
        assertEquals("app1", (l.itemAt(0, 3, 3) as AppItem).key)
        assertNull(l.itemAt(0, 1, 0))
        val full = l.move(Pos(0, 0, 0), Pos(Pos.DOCK, 5, 0)) // dock already holds 5 (the max)
        assertEquals(l, full)
        val toNewPage = l.move(Pos(0, 0, 0), Pos(1, 0, 0))
        assertEquals(2, toNewPage.pages.size)
    }

    @Test
    fun moveBetweenDockAndPage() {
        var l = IosLayout.seed(4, 6, listOf("d0"), emptyList(), listOf("a"))
        l = l.move(Pos(0, 0, 0), Pos(Pos.DOCK, 1, 0))
        assertEquals(listOf("d0", "a"), l.dock)
        l = l.move(Pos(Pos.DOCK, 0, 0), Pos(0, 0, 0))
        assertEquals(listOf("a"), l.dock)
        assertEquals("d0", (l.itemAt(0, 0, 0) as AppItem).key)
    }

    @Test
    fun makeFolderAppendAndRename() {
        var l = IosLayout.seed(4, 6, emptyList(), emptyList(), keys(4))
        l = l.makeFolder(Pos(0, 1, 0), Pos(0, 0, 0), "Work")
        val f = l.itemAt(0, 0, 0) as FolderItem
        assertEquals(listOf("app0", "app1"), f.keys)
        assertNull(l.itemAt(0, 1, 0))
        l = l.makeFolder(Pos(0, 2, 0), Pos(0, 0, 0), "ignored")
        assertEquals(listOf("app0", "app1", "app2"), (l.itemAt(0, 0, 0) as FolderItem).keys)
        l = l.renameFolder(f.id, "Office")
        assertEquals("Office", (l.itemAt(0, 0, 0) as FolderItem).name)
        l = l.removeFromFolder(f.id, "app1", Pos(0, 3, 3))
        assertEquals("app1", (l.itemAt(0, 3, 3) as AppItem).key)
        l = l.removeFromFolder(f.id, "app2", Pos(0, 2, 3))
        assertEquals(AppItem("app0", 0, 0), l.itemAt(0, 0, 0)) // dissolved
    }

    @Test
    fun widgetNeedsFreeSpan() {
        val full = IosLayout.seed(4, 6, emptyList(), emptyList(), keys(24))
        assertNull(full.withWidget(0, 1, "p", 4, 4))
        val l = IosLayout.seed(4, 6, emptyList(), emptyList(), keys(4)).withWidget(0, 7, "p", 4, 2)
        assertNotNull(l)
        val w = l!!.pages[0].items.filterIsInstance<WidgetItem>().single()
        assertEquals(WidgetItem(7, "p", 0, 1, 4, 2), w)
        assertTrue(l.withoutWidget(7).pages[0].items.none { it is WidgetItem })
    }

    @Test
    fun removedFromHomeKeepsNothingElse() {
        var l = IosLayout.seed(4, 6, listOf("d"), emptyList(), listOf("a", "b"))
        l = l.removedFromHome("a")
        assertEquals(setOf("d", "b"), l.allAppKeys())
    }

    @Test
    fun prunedDropsUnknownKeys() {
        val l = IosLayout.seed(4, 6, listOf("d", "gone"), emptyList(), listOf("a", "x"))
        val p = l.pruned(setOf("d", "a"))
        assertEquals(setOf("d", "a"), p.allAppKeys())
    }

    @Test
    fun reflowFourToFiveColumns() {
        val l = IosLayout.seed(4, 6, emptyList(), emptyList(), keys(30))
        val r = l.reflowed(5, 6)
        assertEquals(5, r.cols)
        assertEquals(1, r.pages.size)
        assertEquals(keys(30), r.pages[0].items.map { (it as AppItem).key })
        assertEquals(AppItem("app5", 0, 1), r.pages[0].items[5])
    }

    @Test
    fun adaptKeepsArrangementWhenOnlyRowsChange() {
        // gap at (1,0): must survive a row-count change (icon size / labels toggled)
        val l = IosLayout(4, 6, listOf(Page(listOf(AppItem("a", 0, 0), AppItem("b", 2, 0)))), emptyList())
        assertEquals(l, l.adaptedTo(4, 5))
        assertEquals(5, l.adaptedTo(5, 6).cols) // column change still reflows
    }

    @Test
    fun widgetsKeptOnlyIfAliveWithSameProvider() {
        val l = IosLayout(4, 6, listOf(Page(listOf(WidgetItem(1, "p/A", 0, 0, 2, 2), WidgetItem(2, "p/B", 2, 0, 2, 2)))), emptyList())
        val kept = l.withWidgetsMatching(mapOf(1 to "p/A", 2 to "p/OTHER"))
        assertEquals(listOf(1), kept.widgetIds())
    }

    @Test
    fun fromJsonClampsBadGrid() {
        val l = IosLayout.fromJson("""{"cols":0,"rows":0,"dock":[],"pages":[{"items":[]}]}""")!!
        assertEquals(4, l.cols)
        assertEquals(4, l.rows)
    }

    @Test
    fun fromJsonSkipsMalformedItem() {
        val json = """{"cols":4,"rows":6,"dock":["d"],"pages":[{"items":[
            {"t":"app","k":"a","x":0,"y":0},
            {"t":"app","k":"b"},
            {"t":"folder","id":"f1","n":"F","x":1,"y":0}]}]}"""
        val l = IosLayout.fromJson(json)!!
        assertEquals(listOf(AppItem("a", 0, 0)), l.pages[0].items)
        assertEquals(listOf("d"), l.dock)
    }

    @Test
    fun addedAppTakesFirstFreeSpotFromPageOne() {
        val l = IosLayout(4, 6, listOf(Page(listOf(AppItem("a", 0, 0))), Page(listOf(AppItem("b", 0, 0)))), emptyList())
        val (out, page) = l.withAppInFirstFreeSpot("new")
        assertEquals(0, page)
        assertEquals(AppItem("new", 1, 0), out.itemAt(0, 1, 0))
        assertEquals(l to -1, l.withAppInFirstFreeSpot("a")) // already on home
    }

    // ---- widget resize ----

    private fun widgetAt(l: IosLayout, id: Int) = l.pages.flatMapIndexed { pi, p -> p.items.filterIsInstance<WidgetItem>().filter { it.widgetId == id }.map { pi to it } }.single()

    @Test fun resizeGrowsInPlaceWhenThereIsRoom() {
        val l = IosLayout.seed(4, 6, emptyList(), emptyList(), keys(0)).withWidget(0, 9, "p", 2, 2)!!
        val r = l.withWidgetResized(9, 4, 4)!!
        val (page, w) = widgetAt(r, 9)
        assertEquals(0, page); assertEquals(4, w.w); assertEquals(4, w.h); assertEquals(0, w.x); assertEquals(0, w.y)
    }

    @Test fun resizeMovesWithinPageWhenItsSpotIsTaken() {
        // widget at (0,0) 2x2, apps fill the rest of rows 0-1 → growing to 4x2 must move it lower
        val items = listOf(WidgetItem(9, "p", 0, 0, 2, 2), AppItem("a#0", 2, 0), AppItem("b#0", 3, 0), AppItem("c#0", 2, 1), AppItem("d#0", 3, 1))
        val l = IosLayout(4, 6, listOf(Page(items)), emptyList())
        val r = l.withWidgetResized(9, 4, 2)!!
        val (page, w) = widgetAt(r, 9)
        assertEquals(0, page); assertEquals(4, w.w); assertEquals(2, w.h); assertEquals(0, w.x); assertEquals(2, w.y)
        assertEquals(5, r.pages[0].items.size) // apps untouched
    }

    @Test fun resizeMovesToNewPageWhenFull() {
        val apps = (0 until 22).map { i -> AppItem("k$i#0", (i + 2) % 4, (i + 2) / 4) } // everything but (0,0),(1,0)
        val l = IosLayout(4, 6, listOf(Page(apps + WidgetItem(9, "p", 0, 0, 2, 1))), emptyList())
        val r = l.withWidgetResized(9, 4, 4)!!
        val (page, w) = widgetAt(r, 9)
        assertEquals(1, page); assertEquals(4, w.w); assertEquals(4, w.h)
    }

    @Test fun resizeUnknownWidgetIsNull() = assertNull(IosLayout.seed(4, 6, emptyList(), emptyList(), keys(2)).withWidgetResized(5, 2, 2))

    @Test fun resizeShrinksInPlace() {
        val l = IosLayout(4, 6, listOf(Page(listOf(WidgetItem(9, "p", 0, 2, 4, 4)))), emptyList())
        val (page, w) = widgetAt(l.withWidgetResized(9, 2, 2)!!, 9)
        assertEquals(0, page); assertEquals(0, w.x); assertEquals(2, w.y); assertEquals(2, w.w); assertEquals(2, w.h)
    }

    @Test fun resizeMovesToAnExistingLaterPageWithRoom() {
        val full = (0 until 22).map { i -> AppItem("k$i#0", (i + 2) % 4, (i + 2) / 4) }
        val l = IosLayout(4, 6, listOf(Page(full + WidgetItem(9, "p", 0, 0, 2, 1)), Page(listOf(AppItem("z#0", 0, 0)))), emptyList())
        val r = l.withWidgetResized(9, 4, 2)!!
        val (page, w) = widgetAt(r, 9)
        assertEquals(1, page); assertEquals(2, r.pages.size) // used page 2, no new page
        assertEquals(0, w.x); assertEquals(1, w.y)
    }

    @Test fun resizeTallerThanPageIsCappedToPageHeight() {
        val l = IosLayout(4, 6, listOf(Page(listOf(WidgetItem(9, "p", 0, 0, 2, 2)))), emptyList())
        val (_, w) = widgetAt(l.withWidgetResized(9, 4, 99)!!, 9)
        assertEquals(6, w.h); assertEquals(0, w.y)
    }
}
