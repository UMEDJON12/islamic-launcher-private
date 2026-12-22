package com.islamiclauncher.app.launcher

import com.islamiclauncher.app.core.PocoLayout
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

    fun pin() {
        for (item in items) cell(item)?.let { item.put("row",it.row).put("col",it.col) }
    }
}
