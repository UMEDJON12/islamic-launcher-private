package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout.Cell
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.core.numberChoices
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DockWidgetsTest {
    private fun dockIcon(id: String, page: Int = 0, row: Int = 0, col: Int = 0) = JSONObject()
        .put("id", id).put("kind", "dock").put("key", "0:com.app/$id")
        .put("page", page).put("row", row).put("col", col)

    private fun dockWidget(id: String, page: Int = 0, row: Int = 0, col: Int = 0, width: Int = 1, height: Int = 1) =
        JSONObject().put("id", id).put("kind", "widget").put("dock", true)
            .put("page", page).put("row", row).put("col", col)
            .put("width", width).put("height", height).put("widgetId", 42)

    @Test fun dockRowsSupportsOneThroughThreeAndChecksCapacityWithWidgets() {
        assertEquals(listOf(1, 2, 3), numberChoices(1..3, 1))
        val items = listOf(
            dockWidget("w1", page = 0, row = 0, col = 0, width = 2, height = 3),
            dockIcon("a", page = 0, row = 0, col = 2),
            dockIcon("b", page = 0, row = 1, col = 2),
            dockIcon("c", page = 0, row = 2, col = 2),
            dockWidget("w2", page = 1, row = 0, col = 0, width = 4, height = 1)
        )
        assertTrue(dockFits(items, dockPages = 2, dockRows = 3, dockColumns = 4))
        assertFalse(dockFits(items, dockPages = 2, dockRows = 2, dockColumns = 4))
        assertFalse(dockFits(items, dockPages = 2, dockRows = 3, dockColumns = 3))
        assertFalse(dockFits(items, dockPages = 1, dockRows = 3, dockColumns = 4))
    }

    @Test fun findFreeDockWidgetSlotClampsSpanAndSearchesNextDockPage() {
        val page0 = listOf(
            dockIcon("i0", page = 0, row = 0, col = 0),
            dockIcon("i1", page = 0, row = 0, col = 1),
            dockWidget("w0", page = 0, row = 1, col = 0, width = 4, height = 2)
        )
        // Only 2x1 at (0,2) is free on page 0; a 4x2 widget clamps to 4x2 and lands on page 1.
        val clampedNext = findFreeDockWidgetSlot(page0, startPage = 0, dockPages = 2, dockRows = 3, dockColumns = 4,
            requestedWidth = 6, requestedHeight = 5)
        assertEquals(DockWidgetSlot(1, Cell(0, 0, 4, 3)), clampedNext)

        val fitsPage0 = findFreeDockWidgetSlot(page0, startPage = 0, dockPages = 2, dockRows = 3, dockColumns = 4,
            requestedWidth = 2, requestedHeight = 1)
        assertEquals(DockWidgetSlot(0, Cell(0, 2, 2, 1)), fitsPage0)

        assertNull(findFreeDockWidgetSlot(page0, startPage = 0, dockPages = 1, dockRows = 3, dockColumns = 4,
            requestedWidth = 3, requestedHeight = 1))
    }

    @Test fun dockWidgetResizeRespectsBoundsAndCanAnchorLeftWhenRightEdgeIsReached() {
        val widget = dockWidget("w", row = 0, col = 3, width = 1, height = 1)
        val icon = dockIcon("a", row = 1, col = 0)
        val grid = CellMap(listOf(widget, icon), requestedRows = 2, columns = 4)
        assertFalse(grid.fitsResize(widget, width = 2, height = 1))
        assertEquals(Cell(0, 2, 2, 1), grid.findResizeCell(widget, width = 2, height = 1))
        assertEquals(Cell(0, 0, 4, 1), grid.findResizeCell(widget, width = 4, height = 1))
        assertNull(grid.findResizeCell(widget, width = 4, height = 2))
        assertNull(grid.findResizeCell(widget, width = 1, height = 3))
    }

    @Test fun removeEmptyPagesAndFillVacatedCellsLeaveDockWidgetsUntouched() {
        val home0 = JSONObject().put("id", "h0").put("kind", "app").put("page", 0).put("row", 0).put("col", 0)
        val home1 = JSONObject().put("id", "h1").put("kind", "app").put("page", 1).put("row", 0).put("col", 0)
        val widget = dockWidget("dw", page = 1, row = 0, col = 0, width = 2, height = 2)
        val before = listOf(home0, home1, widget)
        val after = listOf(JSONObject(home1.toString()), widget)
        fillVacatedCells(before, after, rows = 4, columns = 4, enabled = true)
        val change = removeEmptyPages(before, after, count = 2, default = 1, current = 1, enabled = true)
        assertEquals(listOf(0), change.deleted)
        assertEquals(1, widget.getInt("page"))
        assertTrue(widget.getBoolean("dock"))
        assertEquals(0, after.first().getInt("page"))
    }

    @Test fun groupEditSkipsDockWidgetsWhenPlacingIntoDock() {
        val w = dockWidget("dw", page = 0, row = 0, col = 0, width = 2, height = 2)
        val edit = GroupEdit(listOf(w), emptyList(), rows = 4, columns = 4, dockRows = 3, dockColumns = 4, pages = 1)
        assertNull(edit.apply(listOf(DrawerDrag("a"), DrawerDrag("b")), GroupTarget.Page(0, dock = true)))
        val grid = CellMap(edit.home, requestedRows = 3, columns = 4)
        assertEquals("a", grid.at(Cell(0, 2))?.getString("key"))
        assertEquals("b", grid.at(Cell(0, 3))?.getString("key"))
        assertEquals(Cell(0, 0, 2, 2), grid.cell(w))
    }

    @Test fun storeValidatesDockWidgetOnSecondDockPageAndStripsWidgetIdInProfileBackup() {
        val widget = dockWidget("dw", page = 2, row = 0, col = 0, width = 4, height = 2)
        val backup = JSONObject()
            .put("version", 2)
            .put("settings", JSONObject().put("pages", 1).put("dockPages", 3).put("dockRows", 3).put("dockColumns", 4))
            .put("sections", JSONObject()
                .put("home", JSONArray().put(widget))
                .put("tabs", JSONArray())
                .put("layoutProfiles", JSONArray()))
        Store.validate(backup)
        val cleaned = Store.launcherProfile(backup).getJSONObject("sections").getJSONArray("home").getJSONObject(0)
        assertTrue(cleaned.getBoolean("dock"))
        assertEquals(2, cleaned.getInt("page"))
        assertFalse(cleaned.has("widgetId"))

        val invalid = JSONObject(backup.toString()).apply {
            getJSONObject("settings").put("dockPages", 2)
        }
        assertTrue(runCatching { Store.validate(invalid) }.isFailure)
    }
}
