package com.islamiclauncher.app.launcher

import com.islamiclauncher.app.core.PocoLayout.Cell
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URL

class HomePlacementTest {
    @Test fun coordinatesMatchOddPixelBoundariesAndBottomRow() {
        val g = HomeGridGeometry(1003,1700,7,10,192,4,4)
        for (r in 0..9) for (c in 0..6) {
            val cell = Cell(r,c)
            val b = g.bounds(cell)
            assertEquals(cell,g.cellAt(b.left-4,b.top-4))
            assertEquals(cell,g.cellAt(b.right+3,b.bottom+3))
            assertTrue(b.bottom - b.top >= 184)
        }
        assertNull(g.cellAt(1003,0))
        assertNull(g.cellAt(-1,0))
        assertNull(g.cellAt(0,g.height))
    }

    private fun item(id: String, kind: String = "app") = JSONObject().put("id",id).put("kind",kind)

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
