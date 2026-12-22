package com.islamiclauncher.app.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PocoLayoutTest {
    private fun fixture() = JSONObject(
        javaClass.getResourceAsStream("/poco-layout-redacted.json")!!.bufferedReader().use { it.readText() }
    )

    @Test fun importsPocoPagesHolesDockWidgetsAndEveryWebShortcut() {
        val data = fixture()
        val dockLabel = data.getJSONArray("dock").getJSONObject(0).getString("label")
        val result = PocoLayout.convert(data, listOf(PocoLayout.App("0:example.dialer/.Main", dockLabel, "example.dialer")))
        verify(data, result)
        assertFalse(result.partial)
        assertEquals("0:example.dialer/.Main", result.home.objects().first { it.optString("kind") == "dock" }.getString("appKey"))
    }

    @Test fun importsLocalSnapshotWhenSupplied() {
        val path = System.getenv("POCO_LAYOUT_TEST_SNAPSHOT") ?: return
        val data = JSONObject(File(path).readText())
        verify(data, PocoLayout.convert(data, emptyList()))
    }

    private fun verify(source: JSONObject, result: PocoLayout.Import) {
        assertEquals(4, result.settings["pages"])
        assertEquals(9, result.settings["homeRows"])
        assertEquals(5, result.settings["homeColumns"])
        val home = result.home.objects()
        val dock = home.filter { it.optString("kind") == "dock" }
        assertEquals(5, dock.size)
        assertEquals(source.getJSONArray("dock").objects().map { it.getString("label") }, dock.map { it.getString("title") })
        assertEquals(4, home.count { it.optString("kind") == "folder" })

        val pages = source.getJSONArray("pages").objects()
        pages.forEach { page ->
            val expected = page.getJSONArray("items").objects()
            val items = home.filter { it.optString("kind") != "dock" && it.getInt("page") == page.getInt("number") - 1 }
            assertEquals(expected.size, items.size)
            val cells = PocoLayout.positions(items, 9, 5)
            assertEquals(items.size, cells.size)
            expected.zip(items).forEachIndexed { index, (item, imported) ->
                val width = if (item.optString("type") == "widget") item.optInt("column_span", item.optInt("estimated_column_span", 1)) else 1
                val height = if (item.optString("type") == "widget") item.optInt("row_span", item.optInt("estimated_row_span", 1)) else 1
                assertEquals(PocoLayout.Cell(item.getInt("row") - 1, item.getInt("column") - 1, width, height), cells[index])
                when (item.optString("type")) {
                    "web_shortcut" -> assertWeb(item, imported)
                    "folder" -> {
                        assertEquals(item.getString("label"), imported.getString("name"))
                        val members = imported.getJSONArray("members")
                        val fromPoco = item.getJSONArray("items").objects()
                        assertEquals(fromPoco.size, members.length())
                        fromPoco.forEachIndexed { slot, member ->
                            val target = imported.getJSONObject("memberTargets").getJSONObject(members.getString(slot))
                            assertEquals(member.getString("label"), target.getString("title"))
                            if (member.optString("type") == "web_shortcut") assertWeb(member, target)
                        }
                    }
                }
            }
            if (page.getInt("number") == 3) {
                val occupied = cells.values.flatMap { it.indices(5) }.toSet()
                assertFalse(occupied.contains(12))
                assertTrue(occupied.contains(13))
            }
        }
    }

    private fun assertWeb(source: JSONObject, target: JSONObject) {
        assertEquals("web_shortcut", target.getString("kind"))
        assertEquals(source.getString("label"), target.getString("title"))
        assertEquals(if (source.isNull("url")) "" else source.getString("url"), target.getString("url"))
        assertEquals(source.getJSONObject("browser").getString("package"), target.getString("browserPackage"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOverlappingPositions() {
        val data = fixture()
        val items = data.getJSONArray("pages").getJSONObject(0).getJSONArray("items")
        items.getJSONObject(1).put("row", 1)
        PocoLayout.convert(data, emptyList())
    }

    @Test fun reservesExplicitCellsBeforePlacingLegacyItems() {
        val legacy = JSONObject().put("kind", "app")
        val explicit = JSONObject().put("kind", "app").put("row", 0).put("col", 0)
        val positions = PocoLayout.positions(listOf(legacy, explicit), 9, 5)
        assertEquals(PocoLayout.Cell(0, 1), positions[0])
        assertEquals(PocoLayout.Cell(0, 0), positions[1])
    }

    @Test fun acceptsOnlyHttpAndHttpsLinks() {
        assertNotNull(PocoLayout.webUrl("https://example.com/path?q=one%20two"))
        assertNotNull(PocoLayout.webUrl("http://example.com/"))
        assertNull(PocoLayout.webUrl("intent://example.com"))
        assertNull(PocoLayout.webUrl("https://user:password@example.com/path"))
    }
}
