package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout.Cell
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HomeCompactionTest {
    private fun item(id: String, at: Int, kind: String = "app", page: Int = 0) =
        JSONObject().put("id", id).put("kind", kind).put("page", page)
            .put("row", at / 4).put("col", at % 4)

    private fun copy(items: List<JSONObject>) = items.map { JSONObject(it.toString()) }

    private fun checkPosition(item: JSONObject, expected: Int) {
        assertEquals(expected / 4, item.getInt("row"))
        assertEquals(expected % 4, item.getInt("col"))
    }

    @Test fun removalUsesVisualOrderAndSkipsWidgetsWithoutCrossingOldGaps() {
        val old = listOf(item("web", 15, "web_shortcut"), item("first", 2), item("folder", 10, "folder"),
            item("clock", 4, "widget").put("builtInClock", true).put("width", 4).put("height", 1),
            item("music", 8, "widget").put("width", 2).put("height", 2),
            item("other", 13, page = 1), item("dock", 2, "dock"), item("gone", 3))
        val next = copy(old.dropLast(1))
        fillVacatedCells(old, next, 4, 4, true)
        checkPosition(next[1], 2)
        checkPosition(next[2], 3)
        checkPosition(next[0], 15)
        checkPosition(next[3], 4)
        checkPosition(next[4], 8)
        checkPosition(next[5], 13)
        checkPosition(next[6], 2)
        checkPosition(old[0], 15)
    }

    @Test fun unsetCoordinatesAreFrozenEvenIfFillingIsOff() {
        val old = listOf("gone","second","third").map { JSONObject().put("id",it).put("kind","app") }
        for (enabled in listOf(false, true)) {
            val next = copy(old.drop(1))
            fillVacatedCells(old, next, 4, 4, enabled)
            checkPosition(next[0], if (enabled) 0 else 1)
            checkPosition(next[1], if (enabled) 1 else 2)
        }
    }

    @Test fun pageMoveAndSwapDifferOnlyWhenThereIsAVacancy() {
        val old = listOf(item("from", 5), item("later", 6), item("other", 8, page = 1))
        val moved = copy(old)
        moved[0].put("page", 1)
        fillVacatedCells(old, moved, 4, 4, true)
        checkPosition(moved[1], 5)
        checkPosition(moved[2], 8)

        val swapped = copy(old)
        swapped[0].put("page", 1).put("row", 2).put("col", 0)
        swapped[2].put("page", 0).put("row", 1).put("col", 1)
        fillVacatedCells(old, swapped, 4, 4, true)
        checkPosition(swapped[1], 6)
        checkPosition(swapped[2], 5)
    }

    @Test fun replacingAnIconWithAFolderDoesNotJoinSeparateChains() {
        val old = listOf(item("target", 9), item("gone", 12), item("later", 15, "action"), item("first", 5))
        val next = listOf(item("folder", 9, "folder").put("name", "Apps"), item("later", 15, "action"))
        fillVacatedCells(old, next, 4, 4, true)
        checkPosition(next[0], 9)
        assertEquals("Apps", next[0].getString("name"))
        checkPosition(next[1], 15)
    }

    @Test fun removingLoneFifthRowShortcutKeepsAllFourNinthRowFolders() {
        val folders = (32..35).map { item("folder$it", it, "folder") }
        val old = folders + item("shortcut", 16)
        val next = copy(folders)
        fillVacatedCells(old, next, 9, 4, true)
        next.forEachIndexed { index, folder -> checkPosition(folder, 32 + index) }
    }

    @Test fun denseSecondPageShiftsAcrossRowBoundaryUntilSingleEmptyCell() {
        val old = listOf(2, 3, 4, 5, 6, 8).map { item("icon$it", it, page = 1) }
        val next = copy(old.filterNot { it.getString("id") == "icon3" })
        fillVacatedCells(old, next, 4, 4, true)
        next.zip(listOf(2, 3, 4, 5, 8)).forEach { (icon, at) -> checkPosition(icon, at) }
    }

    @Test fun simultaneousRemovalsFillEachChainIndependentlyInVisualOrder() {
        val old = listOf(0, 1, 2, 3, 4, 5, 7, 8, 9, 10, 14).map { item("i$it", it) }
        val next = copy(old.filterNot { it.getString("id") in setOf("i1", "i2", "i4", "i8") }.reversed())
        fillVacatedCells(old, next, 4, 4, true)
        next.zip(listOf(14, 9, 8, 7, 2, 1, 0)).forEach { (icon, at) -> checkPosition(icon, at) }
    }

    @Test fun explicitCommandStartsAtZeroAndSkipsAllWidgetCells() {
        val widget = item("weather", 1, "widget").put("width", 3).put("height", 2)
        val icons = listOf(item("last", 15), item("folder", 10, "folder"), item("app", 8))
        val grid = CellMap(icons + widget, 4, 4)
        grid.compact()
        checkPosition(icons[2], 0)
        checkPosition(icons[1], 4)
        checkPosition(icons[0], 8)
        assertEquals(Cell(0,1,3,2), CellMap(icons + widget, 4, 4).cell(widget))
    }
}
