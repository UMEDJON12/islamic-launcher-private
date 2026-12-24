package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout.Cell
import com.tjlauncher.app.core.numberChoices
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LauncherInteractionTest {
    @Test fun eitherEdgeCanReverseAfterReachingTheLimit() {
        var page = 0
        fun move(x: Int) {
            page += dragPageStep(x, 360, 60, page, 4)
        }
        for (expected in listOf(1, 2, 3, 3)) {
            move(300)
            assertEquals(expected, page)
        }
        for (expected in listOf(2, 1, 0, 0)) {
            move(60)
            assertEquals(expected, page)
        }
        move(350)
        move(299)
        move(61)
        assertEquals(1, page)
        assertEquals(0, dragPageStep(355, 360, 60, 0, 1))
    }

    @Test fun chooseFirstMiddleOrEndWithoutDuplicates() {
        val target = FolderMember("folder", false)
        val old = listOf("a", "b", "c", "d")
        val drop = FolderDrop(target, "Test", old, "x", false)
        assertEquals(listOf("x", "a", "b", "c", "d"), drop.insert(0))
        assertEquals(listOf("a", "b", "x", "c", "d"), drop.insert(2))
        assertEquals(old + "x", drop.insert(4))
        assertNull(drop.insert(5))
        assertNull(FolderDrop(target, "Test", old, "a", false).insert(2))
        assertEquals(listOf("x"), FolderDrop(target, "Test", emptyList(), "x", false).insert(0))
    }

    @Test fun movingInTheSameFolderUsesFinalPositions() {
        for (drawer in listOf(true, false)) {
            val target = FolderMember("folder", drawer)
            val old = listOf("a", "b", "c", "d")
            val drop = FolderDrop(target, "Test", old, "b", true)
            assertEquals(old, drop.insert(drop.current))
            assertEquals(listOf("a", "c", "d"), drop.remaining)
            assertEquals(listOf("b", "a", "c", "d"), drop.insert(0))
            assertEquals(listOf("a", "c", "b", "d"), drop.insert(2))
            assertEquals(listOf("a", "c", "d", "b"), drop.insert(3))
            assertEquals(listOf("a"), FolderDrop(target, "Test", listOf("a"), "a", true).insert(0))
        }
    }

    @Test fun clockUsesTheWidestGapIncludingTheBottomRow() {
        val first = JSONObject().put("id", "first").put("kind", "widget")
            .put("row", 0).put("col", 0).put("width", 4).put("height", 1)
        val app = JSONObject().put("id", "app").put("row", 1).put("col", 1)
        val grid = CellMap(listOf(first, app), 3, 4)
        assertEquals(listOf(Cell(1, 2, 2, 1), Cell(2, 0, 4, 1)), grid.clockSlots("new"))
        assertEquals(Cell(0, 0, 4, 1), grid.clockSlots("first").first())
    }

    @Test fun numberListsIncludeAllSmallValuesAndNonstandardCurrentValues() {
        for (range in listOf(1..2, 1..5, 2..7, 2..10, 8..22, 10..22, 0..32, 0..36, 24..68))
            assertEquals(range.toList(), numberChoices(range, range.first))
        for ((range, current) in listOf((0..100) to 92, (60..120) to 74, (65..150) to 111, (0..600) to 183)) {
            val values = numberChoices(range, current)
            assertEquals(range.first, values.first())
            assertEquals(range.last, values.last())
            assertEquals(1, values.count { it == current })
            assertEquals(values, values.distinct().sorted())
            assertEquals((range step if (range.last == 600) 20 else 5).toList(), values - current)
        }
    }
}
