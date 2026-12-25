package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.MenuKind
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.core.readerActions
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ContextMenusTest {
    @Test fun roundTripAndKeepAllDynamicShortcutsInOrder() {
        val kind = MenuKind.HOME
        val order = kind.decode("unknown,shortcuts,info,-play,info,copyPlay").move("info", -1)
        val data = listOf("play", "copyPlay", "shortcuts:1", "shortcuts:2", "previews", "info")
        assertEquals(listOf("info", "shortcuts:1", "shortcuts:2", "copyPlay", "previews"),
            order.arrange(data) { it.substringBefore(':') })
        assertEquals(order, kind.decode(order.encode()))
        assertTrue("select" in order.keys)
        assertEquals(3, MenuKind.entries.map { it.preference }.distinct().size)
    }

    @Test fun cannotDisableLastRegularActionEvenWithReaderNavigation() {
        MenuKind.entries.forEach { kind ->
            var order = kind.decode("")
            val regular = order.keys - readerActions
            for (key in regular.drop(1)) order = order.visible(key, false)!!
            assertNull(order.visible(regular.first(), false))
            assertEquals(kind.decode(""), kind.decode(kind.defaults.joinToString(",") { "-$it" }))
        }
    }

    @Test fun profileFilterKeepsTheThreeMenusAndAssistant() {
        val data = JSONObject("""{"version":2,"sections":{"home":[],"tabs":[],"layoutProfiles":[]},"settings":{}}""")
        val config = data.getJSONObject("settings").put("gesture_assist", "drawer")
        MenuKind.entries.forEach { config.put(it.preference, it.decode("").encode()) }
        val result = Store.launcherProfile(data).getJSONObject("settings")
        assertEquals("drawer", result.getString("gesture_assist"))
        MenuKind.entries.forEach { assertEquals(config.getString(it.preference), result.getString(it.preference)) }
    }
}
