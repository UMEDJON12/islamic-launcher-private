package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout.Cell
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GroupEditTest {
    private fun icon(key: String, slot: Int, page: Int = 0) = JSONObject().put("id", key).put("key", key)
        .put("kind", "app").put("page", page).put("row", slot / 4).put("col", slot % 4)
    private fun folder(id: String, keys: List<String>, slot: Int = 0) =
        icon(id, slot).apply { remove("key") }.put("kind", "folder").put("members", JSONArray(keys))
    private fun edit(home: List<JSONObject>, tabs: List<JSONObject> = emptyList()) =
        GroupEdit(home, tabs, 2, 4, 1, 4, 3)
    private val selected = listOf(DrawerDrag("b", "b"), DrawerDrag("a", "a"))

    @Test fun pageSkipsWidgetsAndIconsStartingAtDropAndFillsOnlyTheOldChain() {
        val widget = icon("w", 2, 1).put("kind", "widget").put("width", 2).put("height", 1)
        val before = listOf(icon("a", 0), icon("b", 1), icon("c", 2), icon("d", 4), widget, icon("x", 4, 1))
        val change = edit(before)
        assertNull(change.apply(selected, GroupTarget.Page(1, Cell(0, 1))))
        fillVacatedCells(before, change.home, 2, 4, true)
        val grid = CellMap(change.home.filter { it.getInt("page") == 1 }, 2, 4)
        assertEquals("b", grid.at(Cell(0, 1))?.getString("key"))
        assertEquals("a", grid.at(Cell(1, 1))?.getString("key"))
        assertEquals(0, change.home.first { it.getString("key") == "c" }.getInt("col"))
        assertEquals(1, change.home.first { it.getString("key") == "d" }.getInt("row"))
    }

    @Test fun noPartialWriteOnOverflowOrCollision() {
        val before = listOf(icon("a", 0), icon("b", 1))
        val copy = before.toString()
        assertEquals(GroupError.FULL, edit(before).apply(selected, GroupTarget.Page(1, Cell(1, 3))))
        assertEquals(GroupError.DUPLICATE, edit(before).apply(listOf(DrawerDrag("a")), GroupTarget.Page(0)))
        assertEquals(GroupError.CHANGED, edit(before).apply(selected + DrawerDrag("gone", "gone"), GroupTarget.Remove))
        assertEquals(copy, before.toString())
    }

    @Test fun folderDropInsertsWholeGroupAndPreservesMembers() {
        val f = folder("f", listOf("x", "y"), 2)
        val change = edit(listOf(icon("a", 0), icon("b", 1), f))
        val drop = FolderDrop(FolderMember("f", false), "F", listOf("x", "y"), "a", false, listOf("b", "a"))
        assertNull(change.apply(selected, GroupTarget.Folder(drop, 1)))
        assertEquals("""["x","b","a","y"]""", change.home.single().getJSONArray("members").toString())
        assertEquals("""["x","y"]""", f.getJSONArray("members").toString())
        assertEquals(listOf("x","y","b","a"), drop.insert(2))
    }

    @Test fun sameFolderReorderUsesPositionAfterRemovingEntireSelection() {
        val keys = listOf("a", "x", "b", "y")
        val f = FolderMember("f", false)
        val change = edit(listOf(folder("f", keys)))
        val drop = FolderDrop(f, "Test", keys, "a", true, listOf("b", "a"))
        assertEquals(listOf("x", "y"), drop.remaining)
        assertNull(change.apply(selected.map { DrawerDrag(it.key, member = f) }, GroupTarget.Folder(drop, 2)))
        assertEquals("""["x","y","b","a"]""", change.home.single().getJSONArray("members").toString())
    }

    @Test fun createFolderAtAnotherAppAndKeepImportedTarget() {
        val anchor = icon("web:1", 4).put("kind","web_shortcut").put("url","https://example.org")
        val change = edit(listOf(icon("a", 0), icon("b", 1), anchor))
        assertNull(change.apply(selected, GroupTarget.Create("New", 0, "web:1")))
        val result = change.home.single()
        assertEquals(1, result.getInt("row"))
        assertEquals("""["web:1","b","a"]""", result.getJSONArray("members").toString())
        assertEquals("https://example.org", result.getJSONObject("memberTargets").getJSONObject("web:1").getString("url"))
    }

    @Test fun drawerFolderExtractionRemovesEmptySourceWithNoMetadataLoss() {
        val src = folder("f", listOf("web:1", "y")).put("memberTargets",
            JSONObject("""{"web:1":{"url":"https://example.org"}}"""))
        val change = edit(emptyList(), listOf(src))
        val items = listOf("web:1","y").map { DrawerDrag(it, member = FolderMember("f", true)) }
        assertNull(change.apply(items, GroupTarget.Page(0)))
        assertTrue(change.groups.isEmpty())
        assertEquals("web_shortcut", change.home.first().getString("kind"))
        assertEquals("https://example.org", change.home.first().getString("url"))
        assertEquals(2, src.getJSONArray("members").length())
    }
}
