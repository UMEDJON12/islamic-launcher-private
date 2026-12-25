package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout.Cell
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URL

class HomePlacementTest {
    @Test fun coordinatesMatchOddPixelBoundariesAndBottomRow() {
        val g = HomeGridGeometry(1003,1700,7,10,4,4)
        for (r in 0..9) for (c in 0..6) {
            val cell = Cell(r,c)
            val b = g.bounds(cell)
            assertEquals(cell,g.cellAt(b.left-4,b.top-4))
            assertEquals(cell,g.cellAt(b.right+3,b.bottom+3))
            assertEquals(162, b.bottom - b.top)
        }
        assertNull(g.cellAt(1003,0))
        assertNull(g.cellAt(-1,0))
        assertNull(g.cellAt(0,g.height))
    }

    private fun item(id: String, kind: String = "app") = JSONObject().put("id",id).put("kind",kind)

    @Test fun seventhDockIconTraversesEveryEmptySlotAndReturns() {
        val items = (0..6).map { item("dock$it", "dock") }
        val icon = item("dock6", "dock") // The menu and saved layout use distinct JSON objects.
        fun grid() = CellMap(items, 2, 6)
        for (col in 1..5) {
            assertEquals(Cell(1, col), grid().shift(icon, 1))
            assertNull(grid().at(Cell(1, col - 1)))
            assertSame(items.last(), grid().at(Cell(1, col)))
        }
        assertNull(grid().shift(icon, 1))
        for (col in 4 downTo 0) assertEquals(Cell(1, col), grid().shift(icon, -1))
        assertEquals(Cell(0, 5), grid().shift(icon, -1))
        assertSame(items[5], grid().at(Cell(1, 0)))
        assertEquals(Cell(1, 0), grid().shift(icon, 1))
        items.forEachIndexed { i, entry -> assertEquals(Cell(i / 6, i % 6), grid().cell(entry)) }
        assertNull(grid().shift(items.first(), -1))
    }

    @Test fun homeShiftSkipsWidgetSpansAndSwapsWithFolderInVisualOrder() {
        val folder = item("folder", "folder").put("row", 2).put("col", 1)
        val widget = item("clock", "widget").put("width", 3).put("height", 2)
            .put("row", 0).put("col", 0)
        val icon = item("icon")
        fun grid() = CellMap(listOf(folder, widget, icon), 3, 4)
        assertNull(grid().shift(icon, -1))
        assertEquals(Cell(1, 3), grid().shift(icon, 1))
        assertNull(grid().at(Cell(0, 3)))
        assertEquals(Cell(0, 3), grid().shift(icon, -1))
        assertEquals(Cell(1, 3), grid().shift(icon, 1))
        assertEquals(Cell(2, 0), grid().shift(icon, 1))
        assertEquals(Cell(2, 1), grid().shift(icon, 1))
        assertSame(folder, grid().at(Cell(2, 0)))
        assertSame(icon, grid().at(Cell(2, 1)))
        assertEquals(Cell(0, 0, 3, 2), grid().cell(widget))
    }

    @Test fun shiftingAnImplicitHomeIconLeavesItsOldCellEmpty() {
        val items = listOf(item("first"), item("second"), item("third"))
        val first = items.first()
        first.put("row", 0).put("col", 1)
        assertEquals(Cell(0, 3), CellMap(items, 2, 4).shift(items.last(), 1))
        val restored = CellMap(items, 2, 4)
        assertNull(restored.at(Cell(0, 2)))
        assertSame(items[1], restored.at(Cell(0, 0)))
        assertSame(first, restored.at(Cell(0, 1)))
    }

    @Test fun movingImplicitItemsKeepsWidgetsFoldersAndGaps() {
        val music = item("music","widget").put("width",3).put("height",2).put("row",1).put("col",0)
        val folder = item("folder","folder").put("row",0).put("col",3)
        val first = item("a")
        val next = item("b")
        val items = listOf(first,music,folder,next)
        val map = CellMap(items,4,4)
        assertSame(music,map.at(Cell(2,2)))
        assertSame(folder,map.at(Cell(0,3)))
        map.pin()
        first.put("row",3).put("col",3)
        val restored = CellMap(items,4,4)
        assertEquals(Cell(0,0),restored.vacancy())
        assertEquals(Cell(0,1),restored.cell(next))
        assertSame(first,restored.at(Cell(3,3)))
        assertEquals(Cell(1,0,3,2),restored.cell(music))
    }

    @Test fun reducedGridRetainsOverflow() {
        val items = (0..6).map { item(it.toString()) }
        val map = CellMap(items,2,2)
        assertEquals(4,map.rows)
        assertSame(items.last(),map.at(Cell(3,0)))
    }

    @Test fun iconCandidatesResolveAndPrioritizeAppleWithoutUnsafeSchemes() {
        val html = """<link href='../icon.png' rel='shortcut icon'><LINK REL="apple-touch-icon" href="/touch.png">
            <link rel="icon" href="file:///no"><link rel="icon" href="javascript:bad">"""
        assertEquals(listOf("https://example.org/touch.png","https://example.org/icon.png",
            "https://example.org/apple-touch-icon.png","https://example.org/favicon.ico"),
            SiteIcons.candidates(URL("https://example.org/path/page"),html))
    }
}
