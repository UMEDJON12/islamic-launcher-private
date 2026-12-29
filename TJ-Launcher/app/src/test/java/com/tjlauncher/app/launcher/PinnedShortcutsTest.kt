package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.Store
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PinnedShortcutsTest {
    private fun pinItem(
        id: String, serial: Long, pkg: String, shortcutId: String,
        page: Int = 0, row: Int = 0, col: Int = 0, label: String = "Old", iconFile: String = "pin_old.png"
    ) = JSONObject()
        .put("id", id)
        .put("kind", "pin_shortcut")
        .put("key", formatPinKey(serial, pkg, shortcutId))
        .put("page", page).put("row", row).put("col", col)
        .put("label", label).put("packageName", pkg)
        .put("shortcutId", shortcutId).put("userSerial", serial)
        .put("iconFile", iconFile)

    private fun legacyItem(
        id: String, uri: String, page: Int = 0, row: Int = 0, col: Int = 0, iconFile: String = "legacy_1.png"
    ) = JSONObject()
        .put("id", id)
        .put("kind", "legacy_shortcut")
        .put("key", "legacy:$id")
        .put("page", page).put("row", row).put("col", col)
        .put("label", "Call")
        .put("intentUri", uri)
        .put("iconFile", iconFile)

    @Test fun formatAndParsePinKeyHandleColonsAndRejectInvalidValues() {
        val key = formatPinKey(10L, "com.example.app", "doc:123:sheet")
        assertEquals("pin:10:com.example.app:doc:123:sheet", key)
        val parsed = parsePinKey(key)
        assertEquals(PinShortcutKey(10L, "com.example.app", "doc:123:sheet"), parsed)

        assertNull(parsePinKey("pin:-1:com.example.app:id"))
        assertNull(parsePinKey("pin:0:com.example.app:"))
        assertNull(parsePinKey("pin:0::id"))
        assertNull(parsePinKey("pin:abc:com.example.app:id"))
        assertNull(parsePinKey("web:123"))
        assertNull(parsePinKey("legacy:123"))
        assertTrue(hasShortcutMetadata(key))
        assertTrue(hasShortcutMetadata("legacy:abc"))
        assertEquals("pin_shortcut", shortcutKindForKey(key, dock = false))
        assertEquals("legacy_shortcut", shortcutKindForKey("legacy:abc", dock = false))
        assertEquals("dock", shortcutKindForKey(key, dock = true))
    }

    @Test fun deduplicateAndUpdateExistingPinShortcutsOnHomeAndInFolders() {
        val key = formatPinKey(0L, "com.vtb.pay", "qr")
        val home = listOf(pinItem("p1", 0L, "com.vtb.pay", "qr", label = "VTB", iconFile = "pin_a.png"))
        val tabs = listOf(
            JSONObject().put("id", "tab1").put("folder", true).put("members", JSONArray(listOf(key)))
                .put("memberTargets", JSONObject().put(key, JSONObject().put("label", "Folder Old").put("iconFile", "pin_old.png")))
        )
        assertTrue(hasPinShortcut(home, emptyList(), key))
        assertTrue(hasPinShortcut(emptyList(), tabs, key))
        assertFalse(hasPinShortcut(home, tabs, formatPinKey(0L, "com.vtb.pay", "other")))

        assertTrue(updateExistingPinShortcut(home, tabs, key, "VTB Pay", "pin_new.png"))
        assertEquals("VTB Pay", home.single().getString("label"))
        assertEquals("pin_new.png", home.single().getString("iconFile"))
        val meta = tabs.single().getJSONObject("memberTargets").getJSONObject(key)
        assertEquals("VTB Pay", meta.getString("label"))
        assertEquals("pin_new.png", meta.getString("iconFile"))
    }

    @Test fun legacyDuplicateCheckMatchesTopLevelAndFolderTargets() {
        val uri = "intent:#Intent;action=android.intent.action.CALL;data=tel:12345;end"
        val home = listOf(legacyItem("l1", uri))
        assertTrue(hasLegacyDuplicate(home, emptyList(), uri))
        assertFalse(hasLegacyDuplicate(home, emptyList(), "intent:#Intent;action=android.intent.action.DIAL;end"))

        val tabs = listOf(
            JSONObject().put("id", "f1").put("members", JSONArray(listOf("legacy:in-folder")))
                .put("memberTargets", JSONObject().put("legacy:in-folder", JSONObject().put("intentUri", uri)))
        )
        assertTrue(hasLegacyDuplicate(emptyList(), tabs, uri))
        assertFalse(hasLegacyDuplicate(emptyList(), tabs, ""))
    }

    @Test fun findFreeHomeAreaUsesCurrentNextNewPageAndRespectsMaxLimit() {
        val fullPage0 = (0 until 4).map { i ->
            JSONObject().put("id", "a$i").put("kind", "app").put("page", 0).put("row", i / 2).put("col", i % 2)
        }
        val slotNext = findFreeHomeArea(fullPage0, currentPage = 0, pages = 2, homeRows = 2, homeColumns = 2)
        assertEquals(HomeSlot(1, com.tjlauncher.app.core.PocoLayout.Cell(0, 0), 2), slotNext)

        val slotNew = findFreeHomeArea(fullPage0, currentPage = 0, pages = 1, homeRows = 2, homeColumns = 2)
        assertEquals(HomeSlot(1, com.tjlauncher.app.core.PocoLayout.Cell(0, 0), 2), slotNew)

        val allFull = (0 until 20).flatMap { p ->
            (0 until 4).map { i ->
                JSONObject().put("id", "p${p}_$i").put("kind", "app").put("page", p).put("row", i / 2).put("col", i % 2)
            }
        }
        assertNull(findFreeHomeArea(allFull, currentPage = 0, pages = 20, homeRows = 2, homeColumns = 2, maxPages = 20))
    }

    @Test fun findRemovedPinKeysRespectsProfilesQuietModeAndLeavesLegacyUntouched() {
        val installed = formatPinKey(0L, "com.installed", "s1")
        val removed = formatPinKey(0L, "com.removed", "s2")
        val confirmed = formatPinKey(10L, "com.gone.work", "s3")
        val quietWork = formatPinKey(10L, "com.quiet.work", "s4")
        val missingProfile = formatPinKey(99L, "com.unknown", "s5")
        val legacy = "legacy:uuid-1"
        val queried = mutableListOf<Pair<Long, String>>()

        val result = findRemovedPinKeys(
            candidates = listOf(installed, removed, confirmed, quietWork, missingProfile, legacy),
            activeProfiles = setOf(0L, 10L),
            successfulProfiles = setOf(0L),
            quietProfiles = setOf(10L),
            confirmedPackages = setOf(10L to "com.gone.work")
        ) { serial, pkg ->
            queried += serial to pkg
            pkg == "com.removed"
        }

        assertEquals(setOf(removed, confirmed), result)
        assertEquals(listOf(0L to "com.installed", 0L to "com.removed"), queried)
    }

    @Test fun iconFilenamesAreValidatedAndCollectedAcrossHomeTabsAndProfiles() {
        assertEquals("pin_abc123.png", safeIconFilename("pin_abc123.png"))
        assertNull(safeIconFilename("../secret.png"))
        assertNull(safeIconFilename("dir/icon.png"))
        assertNull(safeIconFilename("icon.jpg"))
        assertNull(safeIconFilename(""))

        val home = listOf(pinItem("p1", 0L, "com.a", "1", iconFile = "pin_home.png"))
        val tabs = listOf(
            JSONObject().put("id", "t1").put("memberTargets", JSONObject()
                .put("legacy:1", JSONObject().put("iconFile", "legacy_tab.png"))
                .put("legacy:bad", JSONObject().put("iconFile", "../evil.png")))
        )
        val profiles = listOf(
            JSONObject().put("id", "pr1").put("data", JSONObject()
                .put("home", JSONArray().put(legacyItem("l2", "tel:1", iconFile = "legacy_profile.png")))
                .put("tabs", JSONArray()))
        )
        assertEquals(setOf("pin_home.png", "legacy_tab.png", "legacy_profile.png"),
            collectReferencedIconFiles(home, tabs, profiles))
    }

    @Test fun storeAcceptsPinAndLegacyShortcutsAndFiltersObsoletePackage() {
        val pin = pinItem("p1", 0L, "com.example.sheets", "s1")
        val oldPin = pinItem("p2", 0L, "com.islamiclauncher.app", "old")
        val legacy = legacyItem("l1", "intent:#Intent;action=android.intent.action.DIAL;end")
        val backup = JSONObject()
            .put("version", 2)
            .put("settings", JSONObject().put("pages", 1).put("dockPages", 1))
            .put("sections", JSONObject()
                .put("home", JSONArray().put(pin).put(oldPin).put(legacy))
                .put("tabs", JSONArray())
                .put("layoutProfiles", JSONArray()))
        Store.validate(backup)
        val cleaned = Store.launcherProfile(backup).getJSONObject("sections").getJSONArray("home")
        assertEquals(2, cleaned.length())
        assertEquals("pin_shortcut", cleaned.getJSONObject(0).getString("kind"))
        assertEquals("legacy_shortcut", cleaned.getJSONObject(1).getString("kind"))
    }

    @Test fun findsOnlyPinShortcutsRemovedFromHomeAndFolders() {
        val homeItem = pinItem("p1", 0L, "ru.sberbankmobile", "sber_pay_nfc_payment_shortcut_id")
        val keptInFolder = JSONObject().put("id", "f1").put("kind", "folder")
            .put("members", JSONArray().put(formatPinKey(0L, "com.idamob.tinkoff.android", "contactless_payments_pinned_shortcut")))
        val removedFromTab = JSONObject().put("id", "t1")
            .put("members", JSONArray().put(formatPinKey(0L, "ru.vtb24.mobilebanking.android", "vtbPayShortcutId")))
        val beforeHome = listOf(homeItem, keptInFolder)
        val beforeTabs = listOf(removedFromTab)
        val afterHome = listOf(keptInFolder)
        val afterTabs = emptyList<JSONObject>()

        val removed = findUnpinnedShortcutKeys(beforeHome, beforeTabs, afterHome, afterTabs)
        assertEquals(
            setOf(
                PinShortcutKey(0L, "ru.sberbankmobile", "sber_pay_nfc_payment_shortcut_id"),
                PinShortcutKey(0L, "ru.vtb24.mobilebanking.android", "vtbPayShortcutId")
            ),
            removed
        )
    }
}
