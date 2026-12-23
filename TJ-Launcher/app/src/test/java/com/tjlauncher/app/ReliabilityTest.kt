package com.tjlauncher.app

import com.tjlauncher.app.core.*
import com.tjlauncher.app.launcher.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class ReliabilityTest {
    @Test fun preserveDefaultWhenDeletingEarlierPage() {
        assertEquals(2, defaultAfterDeletion(3,0,3))
        assertEquals(2, defaultAfterDeletion(3,3,3))
        assertEquals(0, defaultAfterDeletion(0,1,1))
    }

    @Test fun widgetCannotDisplaceNeighbors() {
        val widget = JSONObject().put("id","w").put("kind","widget").put("width",1).put("height",1)
        val app = JSONObject().put("id","a").put("kind","app")
        val grid = CellMap(listOf(widget, app), 2, 2)
        assertFalse(grid.fitsResize(widget, 2, 1))
        assertFalse(grid.fitsResize(widget, 1, 3))
        assertTrue(grid.fitsResize(widget, 1, 2))
    }

    @Test fun largeProfileRoundTripPreservesUnicode() {
        val text = "а".repeat(199999) + "🌙" + "б".repeat(300000)
        val parts = splitSection(Section("layoutProfiles", text))
        assertTrue(parts.all { it.json.length <= 200000 })
        assertEquals(text, joinSections(parts.reversed()).getValue("layoutProfiles"))
    }

    @Test fun rejectPartialOrMalformedBackup() {
        val sections = JSONObject()
        val profile = JSONObject().put("version",2).put("settings",JSONObject()).put("sections",sections)
        assertTrue(runCatching { Store.validate(profile) }.isFailure)
        listOf("home","tabs","layoutProfiles").forEach { sections.put(it,JSONArray()) }
        Store.validate(profile)
        sections.getJSONArray("home").put(JSONObject().put("kind","app"))
        assertTrue(runCatching { Store.validate(profile) }.isFailure)
    }
}
