package com.islamiclauncher.app.launcher

import com.islamiclauncher.app.core.PocoLayout

internal class HomeGridGeometry(
    width: Int,
    availableHeight: Int,
    private val columns: Int,
    private val rows: Int,
    minimumRowHeight: Int,
    private val horizontalGap: Int,
    private val verticalGap: Int
) {
    private val width = width.coerceAtLeast(0)
    val height = maxOf(availableHeight, minimumRowHeight * rows)

    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    // Invert the same integer divisions used by bounds, including odd screen widths.
    fun cellAt(x: Int, y: Int): PocoLayout.Cell? {
        if (x !in 0 until width || y !in 0 until height) return null
        return PocoLayout.Cell(((y + 1) * rows - 1) / height, ((x + 1) * columns - 1) / width)
    }

    fun bounds(cell: PocoLayout.Cell): Bounds {
        val left = width * cell.col / columns
        val right = width * (cell.col + cell.width) / columns
        val top = height * cell.row / rows
        val bottom = height * (cell.row + cell.height) / rows
        val x = horizontalGap.coerceAtMost((right - left) / 2)
        val y = verticalGap.coerceAtMost((bottom - top) / 2)
        return Bounds(left + x, top + y, right - x, bottom - y)
    }
}
