package com.prakhar.calmlauncher.ios

import org.json.JSONArray
import org.json.JSONObject

/*
 * Pure model of the iOS home screen: pages of grid items + a dock. Immutable; every edit returns a new
 * layout. No Android UI here, so it's unit-tested on the JVM. Hidden apps are NOT a model concern
 * (they're filtered when drawing), so unhiding puts an app back exactly where it was.
 */

data class Cell(val x: Int, val y: Int)

sealed class Item {
    abstract val x: Int
    abstract val y: Int
    abstract val w: Int
    abstract val h: Int
    fun covers(cx: Int, cy: Int) = cx in x until x + w && cy in y until y + h
    fun at(nx: Int, ny: Int): Item = when (this) {
        is AppItem -> copy(x = nx, y = ny)
        is FolderItem -> copy(x = nx, y = ny)
        is WidgetItem -> copy(x = nx, y = ny)
    }
}

data class AppItem(val key: String, override val x: Int, override val y: Int) : Item() {
    override val w get() = 1
    override val h get() = 1
}

data class FolderItem(
    val id: String,
    val name: String,
    val keys: List<String>,
    override val x: Int,
    override val y: Int,
) : Item() {
    override val w get() = 1
    override val h get() = 1
}

data class WidgetItem(
    val widgetId: Int,
    val provider: String,
    override val x: Int,
    override val y: Int,
    override val w: Int,
    override val h: Int,
) : Item()

data class Page(val items: List<Item>)

/** A place on the home screen. page == DOCK means the dock, with x = dock index. */
data class Pos(val page: Int, val x: Int, val y: Int) {
    companion object { const val DOCK = -1 }
}

data class IosLayout(val cols: Int, val rows: Int, val pages: List<Page>, val dock: List<String>) {

    // ---------- queries ----------

    fun itemAt(page: Int, x: Int, y: Int): Item? = pages.getOrNull(page)?.items?.firstOrNull { it.covers(x, y) }

    fun allAppKeys(): Set<String> {
        val out = LinkedHashSet<String>(dock)
        for (p in pages) for (i in p.items) when (i) {
            is AppItem -> out += i.key
            is FolderItem -> out += i.keys
            is WidgetItem -> {}
        }
        return out
    }

    /** First top-left cell (reading order) where a w×h block fits on [page]; null if none. */
    fun firstFree(page: Int, w: Int = 1, h: Int = 1): Cell? {
        val items = pages.getOrNull(page)?.items ?: emptyList()
        return freeIn(items, w, h)
    }

    private fun freeIn(items: List<Item>, w: Int, h: Int, ignore: Item? = null): Cell? {
        for (y in 0..rows - h) for (x in 0..cols - w) {
            if (fits(items, x, y, w, h, ignore)) return Cell(x, y)
        }
        return null
    }

    private fun fits(items: List<Item>, x: Int, y: Int, w: Int, h: Int, ignore: Item? = null): Boolean {
        if (x < 0 || y < 0 || x + w > cols || y + h > rows) return false
        return items.none { it !== ignore && overlaps(it, x, y, w, h) }
    }

    private fun overlaps(i: Item, x: Int, y: Int, w: Int, h: Int) =
        i.x < x + w && x < i.x + i.w && i.y < y + h && y < i.y + i.h

    // ---------- edits ----------

    private fun withPage(index: Int, items: List<Item>): IosLayout {
        val ps = pages.toMutableList()
        while (ps.size <= index) ps += Page(emptyList())
        ps[index] = Page(items)
        return copy(pages = ps)
    }

    /** Drop pages with nothing on them, but always keep at least one page. */
    private fun collapsed(): IosLayout {
        val kept = pages.filter { it.items.isNotEmpty() }
        return copy(pages = kept.ifEmpty { listOf(Page(emptyList())) })
    }

    fun withNewApp(key: String): IosLayout {
        if (key in allAppKeys()) return this
        val last = (pages.size - 1).coerceAtLeast(0)
        val cell = firstFree(last)
        return if (cell != null) withPage(last, (pages.getOrNull(last)?.items ?: emptyList()) + AppItem(key, cell.x, cell.y))
        else withPage(pages.size, listOf(AppItem(key, 0, 0)))
    }

    /** Place an app in the first free cell scanning from page 1 (new page if all full). Returns (layout, pageIndex); -1 = already on home. */
    fun withAppInFirstFreeSpot(key: String): Pair<IosLayout, Int> {
        if (key in allAppKeys()) return this to -1
        for (pi in pages.indices) {
            val cell = firstFree(pi) ?: continue
            return withPage(pi, pages[pi].items + AppItem(key, cell.x, cell.y)) to pi
        }
        return withPage(pages.size, listOf(AppItem(key, 0, 0))) to pages.size
    }

    /** Remove an app everywhere (uninstall). Folders with one app left dissolve; empty pages collapse. */
    fun withoutApp(key: String): IosLayout = removedFromHome(key)

    /** Remove an app from the home screen (it stays installed and lives in the App Library). */
    fun removedFromHome(key: String): IosLayout {
        val newPages = pages.map { page ->
            Page(page.items.mapNotNull { i ->
                when (i) {
                    is AppItem -> if (i.key == key) null else i
                    is FolderItem -> dissolveIfSmall(i.copy(keys = i.keys - key))
                    is WidgetItem -> i
                }
            })
        }
        return copy(pages = newPages, dock = dock - key).collapsed()
    }

    private fun dissolveIfSmall(f: FolderItem): Item? = when (f.keys.size) {
        0 -> null
        1 -> AppItem(f.keys[0], f.x, f.y)
        else -> f
    }

    fun move(from: Pos, to: Pos): IosLayout {
        if (from == to) return this
        // dock → dock: reorder
        if (from.page == Pos.DOCK && to.page == Pos.DOCK) {
            val key = dock.getOrNull(from.x) ?: return this
            val d = dock.toMutableList().apply { removeAt(from.x) }
            d.add(to.x.coerceIn(0, d.size), key)
            return copy(dock = d)
        }
        // dock → page
        if (from.page == Pos.DOCK) {
            val key = dock.getOrNull(from.x) ?: return this
            val target = itemAt(to.page, to.x, to.y)
            val items = pages.getOrNull(to.page)?.items ?: emptyList()
            return when {
                target == null && fits(items, to.x, to.y, 1, 1) ->
                    copy(dock = dock - key).withPage(to.page, items + AppItem(key, to.x, to.y))
                target is AppItem -> {
                    val d = dock.toMutableList().apply { this[from.x] = target.key }
                    copy(dock = d).withPage(to.page, items - target + AppItem(key, target.x, target.y))
                }
                else -> this
            }
        }
        val source = itemAt(from.page, from.x, from.y) ?: return this
        // page → dock (apps only)
        if (to.page == Pos.DOCK) {
            if (source !is AppItem || dock.size >= DOCK_MAX) return this
            val d = dock.toMutableList().apply { add(to.x.coerceIn(0, size), source.key) }
            return withPage(from.page, pages[from.page].items - source).copy(dock = d).collapsed()
        }
        // page → page
        if (to.page !in 0..pages.size) return this
        val fromItems = pages[from.page].items - source
        if (to.page == from.page) {
            val target = fromItems.firstOrNull { it.covers(to.x, to.y) }
            return when {
                target == null && fits(fromItems, to.x, to.y, source.w, source.h) ->
                    withPage(from.page, fromItems + source.at(to.x, to.y))
                target != null && target.w == 1 && target.h == 1 && source.w == 1 && source.h == 1 ->
                    withPage(from.page, fromItems - target + source.at(target.x, target.y) + target.at(source.x, source.y))
                else -> this
            }
        }
        val toItems = pages.getOrNull(to.page)?.items ?: emptyList()
        val target = toItems.firstOrNull { it.covers(to.x, to.y) }
        val moved = when {
            target == null && fits(toItems, to.x, to.y, source.w, source.h) ->
                withPage(from.page, fromItems).withPage(to.page, toItems + source.at(to.x, to.y))
            target != null && target.w == 1 && target.h == 1 && source.w == 1 && source.h == 1 ->
                withPage(from.page, fromItems + target.at(source.x, source.y))
                    .withPage(to.page, toItems - target + source.at(target.x, target.y))
            else -> return this
        }
        return moved.collapsed()
    }

    /** Drop [dragged] (an app on a page or in the dock) on [target]: app → new folder; folder → append. */
    fun makeFolder(dragged: Pos, target: Pos, name: String): IosLayout {
        val draggedKey: String
        val base: IosLayout
        if (dragged.page == Pos.DOCK) {
            draggedKey = dock.getOrNull(dragged.x) ?: return this
            base = copy(dock = dock - draggedKey)
        } else {
            val src = itemAt(dragged.page, dragged.x, dragged.y) as? AppItem ?: return this
            draggedKey = src.key
            base = withPage(dragged.page, pages[dragged.page].items - src)
        }
        val t = base.itemAt(target.page, target.x, target.y) ?: return this
        val items = base.pages[target.page].items
        val replaced = when (t) {
            is AppItem -> FolderItem(base.nextFolderId(), name, listOf(t.key, draggedKey), t.x, t.y)
            is FolderItem -> t.copy(keys = t.keys + draggedKey)
            is WidgetItem -> return this
        }
        return base.withPage(target.page, items - t + replaced).collapsed()
    }

    private fun nextFolderId(): String {
        val max = pages.flatMap { it.items }.filterIsInstance<FolderItem>()
            .mapNotNull { it.id.removePrefix("f").toIntOrNull() }.maxOrNull() ?: 0
        return "f${max + 1}"
    }

    private fun findFolder(id: String): Pair<Int, FolderItem>? {
        pages.forEachIndexed { pi, p -> p.items.filterIsInstance<FolderItem>().firstOrNull { it.id == id }?.let { return pi to it } }
        return null
    }

    fun renameFolder(folderId: String, name: String): IosLayout {
        val (pi, f) = findFolder(folderId) ?: return this
        return withPage(pi, pages[pi].items - f + f.copy(name = name.ifBlank { f.name }))
    }

    /** Take [key] out of a folder and put it at [to] (or the first free cell on that page / a new page). */
    fun removeFromFolder(folderId: String, key: String, to: Pos): IosLayout {
        val (pi, f) = findFolder(folderId) ?: return this
        if (key !in f.keys) return this
        val shrunk = dissolveIfSmall(f.copy(keys = f.keys - key))
        var l = withPage(pi, pages[pi].items - f + listOfNotNull(shrunk))
        val targetPage = to.page.coerceIn(0, l.pages.size)
        val items = l.pages.getOrNull(targetPage)?.items ?: emptyList()
        val cell = if (l.fits(items, to.x, to.y, 1, 1)) Cell(to.x, to.y) else l.freeIn(items, 1, 1)
        l = if (cell != null) l.withPage(targetPage, items + AppItem(key, cell.x, cell.y))
        else l.withPage(l.pages.size, listOf(AppItem(key, 0, 0)))
        return l
    }

    fun withWidget(page: Int, widgetId: Int, provider: String, w: Int, h: Int): IosLayout? {
        val ww = w.coerceIn(1, cols)
        val hh = h.coerceIn(1, rows)
        val cell = firstFree(page, ww, hh) ?: return null
        return withPage(page, (pages.getOrNull(page)?.items ?: emptyList()) + WidgetItem(widgetId, provider, cell.x, cell.y, ww, hh))
    }

    /**
     * Resize a widget to [w]×[h] cells: stays where it is if it fits there, else moves to a free spot on the
     * same page, else to the next page with room (a new page if none). Null if the widget isn't in the layout.
     */
    fun withWidgetResized(widgetId: Int, w: Int, h: Int): IosLayout? {
        val pi = pages.indexOfFirst { p -> p.items.any { it is WidgetItem && it.widgetId == widgetId } }
        if (pi < 0) return null
        val old = pages[pi].items.first { it is WidgetItem && it.widgetId == widgetId } as WidgetItem
        val ww = w.coerceIn(1, cols)
        val hh = h.coerceIn(1, rows)
        val items = pages[pi].items
        val x = old.x.coerceAtMost(cols - ww)
        val y = old.y.coerceAtMost(rows - hh)
        val cell = if (fits(items, x, y, ww, hh, ignore = old)) Cell(x, y) else freeIn(items, ww, hh, ignore = old)
        if (cell != null) return withPage(pi, items.map { if (it === old) old.copy(x = cell.x, y = cell.y, w = ww, h = hh) else it })
        // No room on its page: move it to the next page that has room.
        var l = withPage(pi, items.filterNot { it === old })
        for (p in (pi + 1) until l.pages.size) {
            val c = l.firstFree(p, ww, hh) ?: continue
            return l.withPage(p, l.pages[p].items + old.copy(x = c.x, y = c.y, w = ww, h = hh)).collapsed()
        }
        l = l.withPage(l.pages.size, listOf(old.copy(x = 0, y = 0, w = ww, h = hh)))
        return l.collapsed()
    }

    fun withoutWidget(widgetId: Int): IosLayout =
        copy(pages = pages.map { p -> Page(p.items.filterNot { it is WidgetItem && it.widgetId == widgetId }) }).collapsed()


    fun widgetIds(): List<Int> = pages.flatMap { it.items }.filterIsInstance<WidgetItem>().map { it.widgetId }

    /** Drop app keys that don't exist on this phone (uninstalled, or a backup from another device). */
    fun pruned(existing: Set<String>): IosLayout {
        var l = this
        for (k in allAppKeys()) if (k !in existing) l = l.withoutApp(k)
        return l
    }

    /**
     * Fit to the current screen. Only a column change re-packs; a row-count change (icon size, labels,
     * another phone's screen) keeps the user's arrangement exactly — cells just get taller/shorter.
     */
    fun adaptedTo(newCols: Int, newRows: Int): IosLayout = if (newCols == cols) this else reflowed(newCols, newRows)

    /** After a restore: keep only widgets that are still bound on this phone to the same provider. */
    fun withWidgetsMatching(alive: Map<Int, String>): IosLayout = copy(pages = pages.map { p ->
        Page(p.items.filter { it !is WidgetItem || alive[it.widgetId] == it.provider })
    }).collapsed()

    /** Re-pack every item in reading order for a new grid size (e.g. 4 → 5 columns). */
    fun reflowed(newCols: Int, newRows: Int): IosLayout {
        val ordered = pages.flatMapIndexed { pi, p -> p.items.sortedWith(compareBy({ it.y }, { it.x })).map { pi to it } }
        var out = IosLayout(newCols, newRows, listOf(Page(emptyList())), dock)
        var page = 0
        for ((_, item) in ordered) {
            val w = item.w.coerceIn(1, newCols)
            val h = item.h.coerceIn(1, newRows)
            var cell = out.firstFree(page, w, h)
            if (cell == null) { page++; cell = Cell(0, 0) }
            val placed = when (item) {
                is WidgetItem -> item.copy(x = cell.x, y = cell.y, w = w, h = h)
                else -> item.at(cell.x, cell.y)
            }
            out = out.withPage(page, (out.pages.getOrNull(page)?.items ?: emptyList()) + placed)
        }
        return out.collapsed()
    }

    // ---------- JSON ----------

    fun toJson(): String = JSONObject().apply {
        put("v", 1)
        put("cols", cols)
        put("rows", rows)
        put("dock", JSONArray(dock))
        put("pages", JSONArray().apply {
            for (p in pages) put(JSONObject().put("items", JSONArray().apply {
                for (i in p.items) put(when (i) {
                    is AppItem -> JSONObject().put("t", "app").put("k", i.key)
                    is FolderItem -> JSONObject().put("t", "folder").put("id", i.id).put("n", i.name).put("ks", JSONArray(i.keys))
                    is WidgetItem -> JSONObject().put("t", "widget").put("wid", i.widgetId).put("p", i.provider).put("w", i.w).put("h", i.h)
                }.put("x", i.x).put("y", i.y))
            }))
        })
    }.toString()

    companion object {
        const val DOCK_MAX = 5

        /**
         * Tolerant loader: a bad grid size is clamped (never 0 → no divide-by-zero), and a malformed item
         * is skipped on its own instead of throwing away the whole arrangement. Null only if unreadable.
         */
        fun fromJson(json: String?): IosLayout? {
            if (json.isNullOrBlank()) return null
            val o = try { JSONObject(json) } catch (e: Exception) { return null }
            val cols = o.optInt("cols", 4).coerceIn(4, 5)
            val rows = o.optInt("rows", 6).coerceIn(4, 7)
            val dock = o.optJSONArray("dock")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } } }.orEmpty()
            val pagesJ = o.optJSONArray("pages")
            val pages = (0 until (pagesJ?.length() ?: 0)).map { pi ->
                val items = pagesJ!!.optJSONObject(pi)?.optJSONArray("items")
                Page((0 until (items?.length() ?: 0)).mapNotNull { ii ->
                    try {
                        val j = items!!.getJSONObject(ii)
                        val x = j.getInt("x"); val y = j.getInt("y")
                        when (j.optString("t")) {
                            "app" -> AppItem(j.getString("k"), x, y)
                            "folder" -> FolderItem(
                                j.getString("id"), j.getString("n"),
                                j.getJSONArray("ks").let { a -> (0 until a.length()).map { a.getString(it) } }, x, y,
                            )
                            "widget" -> WidgetItem(j.getInt("wid"), j.getString("p"), x, y, j.getInt("w"), j.getInt("h"))
                            else -> null // unknown types (future versions) are skipped
                        }
                    } catch (e: Exception) {
                        null // one malformed item doesn't cost the whole layout
                    }
                })
            }
            return IosLayout(cols, rows, pages.ifEmpty { listOf(Page(emptyList())) }, dock.distinct().take(DOCK_MAX))
        }

        /** First layout: dock as given; then favourites, then everything else, in reading order across pages. */
        fun seed(cols: Int, rows: Int, dock: List<String>, favourites: List<String>, others: List<String>): IosLayout {
            val d = dock.distinct().take(DOCK_MAX)
            val all = (favourites + others).distinct().filter { it !in d }
            val per = cols * rows
            val pages = all.chunked(per).map { chunk ->
                Page(chunk.mapIndexed { i, k -> AppItem(k, i % cols, i / cols) })
            }.ifEmpty { listOf(Page(emptyList())) }
            return IosLayout(cols, rows, pages, d)
        }
    }
}
