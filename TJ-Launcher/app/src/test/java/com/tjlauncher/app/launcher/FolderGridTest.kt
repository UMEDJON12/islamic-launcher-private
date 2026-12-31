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

    @Test fun panelLeavesRoomForTheEdgeZoneAboveNavigation() {
        val grid = FolderGrid(32, 360, 100)
        assertEquals(456, grid.panelHeight(800, 56, 72))
        assertEquals(416, grid.panelHeight(560, 56, 72))
        assertEquals(156, FolderGrid(2, 360, 100).panelHeight(800, 56, 72))
        for (available in listOf(320, 360, 480, 560, 800)) {
            val height = grid.panelHeight(available, 56, 72)
            assertTrue((available - height) / 2 >= 60)
            assertTrue(height > 56)
        }
    }

    @Test fun panelNeverExceedsAShortAvailableWindow() {
        val grid = FolderGrid(2, 360, 100)
        assertEquals(48, grid.panelHeight(48, 56, 72))
        assertEquals(0, grid.panelHeight(0, 56, 72))
    }

    @Test fun visibleRowsAdvanceEvenWhenTheSlotDoesNotChange() {
        val grid = FolderGrid(32, 360, 100)
        val before = grid.visibleMembers(0, 400)
        val after = grid.visibleMembers(1, 400)
        assertEquals(grid.slot(180, 360), grid.slot(180, 361))
        assertFalse(15 in before)
        assertTrue(15 in after)
    }

    @Test fun bothEdgesReachEveryRowWithPartialViewportsAndPartialLastRows() {
        for (count in listOf(25, 26, 27, 30, 31, 32, 91)) {
            val grid = FolderGrid(count, 360, 103)
            val viewport = 351
            val maxOffset = grid.height - viewport
            var offset = 0
            for (direction in listOf(1, -1)) {
                val y = if (direction > 0) viewport - 25 else 25
                val x = if (direction > 0) 300 else 50
                val visited = mutableSetOf<Int>()
                repeat(maxOffset / 13 + 2) {
                    val step = grid.scrollDirection(y, viewport, offset, 60)
                    assertTrue(step == direction || step == 0)
                    offset = (offset + 13 * step).coerceIn(0, maxOffset)
                    val slot = grid.slot(x, y + offset)
                    visited.add(slot / 3)
                    val visible = grid.visibleMembers(offset, viewport)
                    for (member in 0 until count) {
                        val top = grid.top(grid.position(member, slot))
                        if (top < offset + viewport && top + grid.rowHeight > offset) assertTrue(member in visible)
                    }
                }
                assertEquals(if (direction > 0) count else 0, grid.slot(x, offset + y))
                assertEquals(0, grid.scrollDirection(y, viewport, offset, 60))
                assertTrue(visited.size >= count / 3 - 2)
            }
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
