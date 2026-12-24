package com.tjlauncher.app.launcher

import org.junit.Assert.*
import org.junit.Test

class FolderGridTest {
    @Test fun allThreeColumnsHaveExactlyOneGapIncludingPartialRows() {
        for (count in listOf(0, 1, 2, 3, 8, 27, 31, 32, 90)) {
            val grid = FolderGrid(count, 1001, 113)
            for (slot in 0..count) {
                assertEquals(slot, grid.slot(grid.left(slot), grid.top(slot)))
                val occupied = (0 until count).map { grid.position(it, slot) }
                assertEquals((0..count).filterNot { it == slot }, occupied)
            }
            assertEquals(0, grid.slot(-32, -20))
            assertEquals(count, grid.slot(1040, grid.height + 60))
        }
    }

    @Test fun stationaryFingerScrollsToLastSlotAndBack() {
        val grid = FolderGrid(32, 360, 100)
        val height = 400
        var offset = 0
        assertEquals(0, grid.scrollDirection(339, height, offset, 60))
        assertEquals(1, grid.scrollDirection(340, height, offset, 60))
        repeat(80) { offset += grid.scrollDirection(415, height, offset, 60) * 10 }
        assertEquals(grid.height - height, offset)
        assertEquals(32, grid.slot(300, offset + height - 1))
        assertEquals(0, grid.scrollDirection(60, height, offset, 60))
        repeat(80) { offset += grid.scrollDirection(-10, height, offset, 60) * 10 }
        assertEquals(0, offset)
        assertEquals(0, grid.scrollDirection(10, height, offset, 60))
    }
}
