package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout
import org.json.JSONObject

/** Freeze the implicit positions too before moving a tile. This keeps its old gap open. */
internal class CellMap(val items: List<JSONObject>, requestedRows: Int, val columns: Int) {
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

    fun pin() {
        for (item in items) cell(item)?.let { item.put("row",it.row).put("col",it.col) }
    }
}

internal fun defaultAfterDeletion(old: Int, removed: Int, remaining: Int) =
    (if (old > removed) old - 1 else old).coerceIn(0, remaining - 1)
