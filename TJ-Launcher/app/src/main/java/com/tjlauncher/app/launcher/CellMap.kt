package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout
import org.json.JSONObject

/** Snapshot of one page, including implicit positions and every cell covered by widgets. */
internal class CellMap(val items: List<JSONObject>, private val requestedRows: Int, val columns: Int) {
    val rows: Int
    private val cells: Map<String, PocoLayout.Cell>
    private val occupied = mutableMapOf<Int,JSONObject>()

    init {
        var size = requestedRows
        var layout = PocoLayout.positions(items, size, columns)
        // Keep all items reachable after reducing the grid, including large widgets.
        while (layout.size < items.size && size < requestedRows + items.size * 5) {
            size += 1
            layout = PocoLayout.positions(items, size, columns)
        }
        rows = size
        cells = layout.entries.associate { (index, cell) ->
            val item = items[index]
            cell.indices(columns).forEach { occupied[it] = item }
            item.optString("id") to cell
        }
    }

    fun at(cell: PocoLayout.Cell) = occupied[cell.row * columns + cell.col]
    fun cell(item: JSONObject) = cells[item.optString("id")]

    /** Move one visible slot in reading order, keeping implicit neighbours in place. */
    fun shift(item: JSONObject, direction: Int): PocoLayout.Cell? {
        require(direction == -1 || direction == 1)
        val from = cell(item) ?: return null
        val moving = at(from) ?: return null
        if (moving.optString("kind") == "widget") return null
        // Only the scrollable home grid displays overflow rows after a resize.
        val visibleRows = if (moving.optString("kind") == "dock") requestedRows else rows
        var index = from.row * columns + from.col + direction
        while (index in 0 until visibleRows * columns) {
            val to = PocoLayout.Cell(index / columns, index % columns)
            val target = at(to)
            if (target?.optString("kind") != "widget") {
                pin()
                target?.put("row", from.row)?.put("col", from.col)
                moving.put("row", to.row).put("col", to.col)
                return to
            }
            index += direction
        }
        return null
    }

    fun vacancy(): PocoLayout.Cell? {
        val index = (0 until rows * columns).firstOrNull { it !in occupied } ?: return null
        return PocoLayout.Cell(index / columns,index % columns)
    }

    // Prefer the widest free span on each row, including the bottom row.
    fun clockSlots(id: String): List<PocoLayout.Cell> = (0 until rows).mapNotNull { row ->
        (0 until columns).map { col ->
            val width = (col until columns).takeWhile { c ->
                at(PocoLayout.Cell(row, c))?.optString("id")?.let { it == id } ?: true
            }.size
            PocoLayout.Cell(row, col, width, 1)
        }.maxByOrNull { it.width }?.takeIf { it.width > 0 }
    }

    fun fitsResize(item: JSONObject, width: Int, height: Int): Boolean {
        val old = cell(item) ?: return false
        val next = old.copy(width = width, height = height)
        return next.fits(rows, columns) && next.indices(columns).all { index ->
            occupied[index]?.optString("id")?.let { it == item.optString("id") } ?: true
        }
    }

    /** Read from the snapshot even as we update the stored coordinates. */
    fun compact(start: Int = 0) {
        pin()
        var destination = start
        for (index in start until rows * columns) {
            val item = occupied[index] ?: continue
            if (item.optString("kind") == "widget") continue
            while (occupied[destination]?.optString("kind") == "widget") destination++
            item.put("row", destination / columns).put("col", destination % columns)
            destination++
        }
    }

    /** A pre-existing gap ends the chain. Multiple removals in one chain leave
     * multiple destinations, in visual order, even across widget spans. */
    fun fillChains(vacated: Set<Int>) {
        val gaps = ArrayDeque<Int>()
        for (index in 0 until rows * columns) {
            val item = occupied[index]
            if (item == null) {
                if (index in vacated) gaps.addLast(index) else gaps.clear()
            } else if (item.optString("kind") != "widget" && gaps.isNotEmpty()) {
                val destination = gaps.removeFirst()
                item.put("row", destination / columns).put("col", destination % columns)
                gaps.addLast(index)
            }
        }
    }

    fun pin() {
        for (item in items) cell(item)?.let { item.put("row",it.row).put("col",it.col) }
    }
}

/** Called only for incremental edits, never for profile restores or page renumbering. */
internal fun fillVacatedCells(
    before: List<JSONObject>, after: List<JSONObject>, rows: Int, columns: Int, enabled: Boolean
) {
    val current = after.filter { it.optString("kind") != "dock" }.associateBy { it.optString("id") }
    val removed = before.filter { item ->
        item.optString("kind") != "widget" && item.optString("kind") != "dock" &&
            current[item.optString("id")]?.optInt("page") != item.optInt("page")
    }
    for ((page, departed) in removed.groupBy { it.optInt("page") }) {
        val old = CellMap(before.filter { it.optInt("page") == page && it.optString("kind") != "dock" }, rows, columns)
        val remaining = current.values.filter { it.optInt("page") == page }
        // Freeze implicit positions before resolving the shorter list, even when filling is off.
        for (item in remaining) old.cell(item)?.let { item.put("row", it.row).put("col", it.col) }
        if (!enabled) continue
        val grid = CellMap(remaining, old.rows, columns)
        // A swap or a new folder may have taken the departed icon's place.
        val vacated = departed.mapNotNull(old::cell).filter { grid.at(it) == null }
            .mapTo(mutableSetOf()) { it.row * columns + it.col }
        if (vacated.isNotEmpty()) grid.fillChains(vacated)
    }
}

internal fun defaultAfterDeletion(old: Int, removed: Int, remaining: Int) =
    (if (old > removed) old - 1 else old).coerceIn(0, remaining - 1)

internal data class PageChange(val count: Int, val default: Int, val current: Int, val deleted: List<Int>) {
    fun index(old: Int) = (old - deleted.count { it < old }).coerceIn(0, count - 1)
}

/** Only pages that lost their last desktop item in this edit are candidates.
 * Built-in clocks are widget rows. Dock page numbers are independent. */
internal fun removeEmptyPages(
    before: List<JSONObject>, after: List<JSONObject>, count: Int, default: Int, current: Int,
    enabled: Boolean
): PageChange {
    fun occupied(items: List<JSONObject>) = items.asSequence().filter { it.optString("kind") != "dock" }
        .map { it.optInt("page") }.toSet()
    val deleted = if (!enabled) emptyList() else (occupied(before) - occupied(after))
        .filter { it in 0 until count }.sortedDescending().take(count - 1)
    var remaining = count
    var home = default
    var visible = current
    for (removed in deleted) {
        remaining--
        home = defaultAfterDeletion(home, removed, remaining)
        visible = defaultAfterDeletion(visible, removed, remaining)
    }
    val change = PageChange(remaining, home, visible, deleted)
    if (deleted.isNotEmpty()) after.filter { it.optString("kind") != "dock" }.forEach {
        it.put("page", change.index(it.optInt("page")))
    }
    return change
}
