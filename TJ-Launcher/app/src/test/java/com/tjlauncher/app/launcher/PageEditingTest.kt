package com.tjlauncher.app.launcher

import com.tjlauncher.app.settings_backup.namedColor
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PageEditingTest {
    private fun item(id: String, page: Int, kind: String = "app") = JSONObject()
        .put("id", id).put("key", id).put("page", page).put("kind", kind)

    @Test fun deleteOnlyNewlyEmptyPagesAndLeaveDockAlone() {
        val clock = item("clock", 3, "widget").put("builtInClock", true)
        val dock = item("dock", 2, "dock")
        val before = listOf(item("a", 0), item("b", 2, "folder"), item("c", 3), clock, dock)
        val after = listOf(JSONObject(clock.toString()), dock)
        val result = removeEmptyPages(before, after, 4, 3, 2, true)
        assertEquals(listOf(2, 0), result.deleted)
        assertEquals(2, result.count) // Page 1 was manually added and already empty.
        assertEquals(1, result.default)
        assertEquals(1, result.current)
        assertEquals(1, after.first().getInt("page"))
        assertEquals(2, dock.getInt("page"))
    }

    @Test fun keepLastPageAndRespectSwitch() {
        val before = listOf(item("w", 0, "widget"))
        assertEquals(1, removeEmptyPages(before, emptyList(), 1, 0, 0, true).count)
        assertEquals(2, removeEmptyPages(before, emptyList(), 2, 1, 1, false).count)
        assertEquals(0, defaultAfterDeletion(1, 1, 1))
        assertEquals(1, defaultAfterDeletion(2, 0, 2))
    }

    @Test fun groupFitsNewPageAndOldPagesCollapse() {
        val before = listOf(item("a", 0), item("b", 1))
        val edit = GroupEdit(before, emptyList(), 2, 2, 1, 2, 2)
        assertNull(edit.apply(listOf(DrawerDrag("a", "a"), DrawerDrag("b", "b")), GroupTarget.Page(2)))
        val result = removeEmptyPages(before, edit.home, 3, 1, 2, true)
        assertEquals(1, result.count)
        assertEquals(0, result.index(2))
        assertEquals(listOf(0, 0), edit.home.map { it.getInt("page") })
    }

    @Test fun rightEdgeExtendsOnceAndOnlyCommitsOccupiedPage() {
        val ids = setOf("a", "b")
        assertFalse(canExtendDrag(1, false, false, ids, ids))
        assertTrue(canExtendDrag(1, false, false, ids, setOf("a")))
        assertTrue(canExtendDrag(1, false, true, emptySet(), emptySet()))
        assertFalse(canExtendDrag(2, true, true, ids, ids))
        assertFalse(canExtendDrag(20, false, true, ids, ids))
        assertEquals(1, dragPageStep(300, 360, 60, 0, 2))
        assertEquals(0, dragPageStep(299, 360, 60, 0, 2))
        assertEquals(1, committedPageCount(1, false))
        assertEquals(2, committedPageCount(1, true))
        assertEquals(-1, dockEdgeStep(48, 360, 48, 2))
        assertEquals(1, dockEdgeStep(312, 360, 48, 2))
        assertEquals(0, dockEdgeStep(311, 360, 48, 2))
        assertEquals(0, dockEdgeStep(312, 360, 48, 1))
    }

    @Test fun colorsFromOlderProfiles() {
        assertEquals("Бордовый", namedColor("#A42635").ru)
        assertEquals("Light mint", namedColor("#e2f2e8").en)
        assertEquals("По умолчанию", namedColor("").ru)
        assertEquals("Ранги дигар (#123ABC)", namedColor("#123ABC").tg)
    }
}
