package com.tjlauncher.app.settings_backup

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class GestureMenuTest {
    private val actions = listOf("" to "None", "drawer" to "Apps", "quick" to "Quick settings")
    private val open = "Open app…"
    private val id = "app:10:bank/.Main"

    @Test fun firstLevelSeparatesNoActionFromOpenApp() {
        val menu = GestureMenu(actions, open, "quick", null)
        assertEquals(2, menu.selected)
        assertEquals("Quick settings", menu.value)
        assertEquals("quick", menu.actionAt(menu.selected))
        assertEquals("", menu.actionAt(0))
        assertEquals(open, menu.options.last())
        assertNull(menu.actionAt(menu.options.lastIndex))
    }

    @Test fun assignedAppIsMarkedEvenWhileLabelIsLoading() {
        val pending = GestureMenu(actions, open, id, null)
        assertEquals(open, pending.value)
        assertEquals(actions.size, pending.selected)
        val menu = GestureMenu(actions, open, id, "Bank")
        assertEquals("Bank", menu.value)
        assertEquals("$open (Bank)", menu.options[menu.selected])
        assertEquals(actions.size + 1, menu.options.size)
        assertNull(menu.actionAt(menu.selected))
    }

    @Test fun secondLevelDeduplicatesAndSelectsByComponentAndProfile() {
        val personal = "app:0:bank/.Main"
        val apps = sortedGestureApps(listOf(id to "Bank (Profile 10)", personal to "Bank",
            id to "Bank (Profile 10)", "app:0:abc/.Main" to "abc"), Locale.ENGLISH)
        val picker = GestureAppPicker(apps, id)
        assertEquals(listOf("abc", "Bank", "Bank (Profile 10)"), picker.options)
        assertEquals(2, picker.selected)
        assertEquals(id, picker.actionAt(picker.selected))
        assertEquals(personal, picker.actionAt(1))
        assertEquals(-1, GestureAppPicker(apps, "quick").selected)
    }
}
