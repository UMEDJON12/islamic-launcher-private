package com.tjlauncher.app

import com.tjlauncher.app.core.Store
import com.tjlauncher.app.launcher.FolderMember
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class TransferTest {
    private fun folder() = JSONObject("""{"id":"f","kind":"folder","page":0,
        "members":["import:1","web:2","action:qibla","islamic"],
        "memberTargets":{"import:1":{"appPackage":"com.whatsapp"},"web:2":{"url":"https://example.org"},"islamic":{}}}""")

    @Test fun legacyProfileKeepsNestedLayoutsAndTargets() {
        val settings = JSONObject("""{"place":{},"method":"CUSTOM","panel":true,"gesture_up1":"dhikr",
            "gesture_home":"drawer","badgeNumber":true,"label_web:2":"Site","drawerSearchTop":true}""")
        val home = JSONArray().put(folder())
            .put(JSONObject("""{"kind":"dock","page":0,"id":"d","key":"import:3","appPackage":"org.telegram.messenger"}"""))
            .put(JSONObject("""{"kind":"action","id":"a","key":"action:dhikr","page":0}"""))
        val layout = JSONObject().put("settings", settings).put("home", home).put("tabs", JSONArray())
        val sections = JSONObject().put("locations", JSONArray()).put("reminders", JSONArray()).put("widgets", JSONArray())
            .put("home", home).put("tabs", JSONArray()).put("layoutProfiles", JSONArray().put(JSONObject().put("id","p").put("data",layout)))
        val result = Store.launcherProfile(JSONObject().put("version",2).put("settings",settings).put("sections",sections))
        val clean = result.getJSONObject("sections")
        assertEquals(3, clean.length())
        assertEquals(4, result.getJSONObject("settings").length())
        for (rows in listOf(clean, clean.getJSONArray("layoutProfiles").getJSONObject(0).getJSONObject("data"))) {
            val items = rows.getJSONArray("home")
            assertEquals(2, items.length())
            assertEquals("import:3", items.getJSONObject(1).getString("key"))
            val folder = items.getJSONObject(0)
            assertEquals(2, folder.getJSONArray("members").length())
            val targets = folder.getJSONObject("memberTargets")
            assertEquals(2, targets.length())
            assertEquals("https://example.org", targets.getJSONObject("web:2").getString("url"))
            assertEquals("com.whatsapp", targets.getJSONObject("import:1").getString("appPackage"))
        }
    }

    @Test fun removingLastMemberDeletesOnlyTheSourceFolder() {
        val member = FolderMember("f", false)
        val original = folder()
        val rows = mutableListOf(JSONObject(original.toString()), JSONObject().put("id","other"))
        assertFalse(member.detach(rows, "missing"))
        assertTrue(member.detach(rows, "import:1"))
        assertFalse(rows.first().getJSONObject("memberTargets").has("import:1"))
        assertEquals(4, original.getJSONArray("members").length())
        for (key in listOf("islamic","action:qibla","web:2")) assertTrue(member.detach(rows,key))
        assertEquals("other", rows.single().getString("id"))
    }
}
