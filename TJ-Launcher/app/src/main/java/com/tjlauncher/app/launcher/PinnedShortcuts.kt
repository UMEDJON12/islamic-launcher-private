package com.tjlauncher.app.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.content.pm.ShortcutInfo
import android.os.Build
import android.os.UserManager
import android.util.AtomicFile
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import com.tjlauncher.app.core.PocoLayout
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.core.isDockItem
import com.tjlauncher.app.core.jsonArray
import com.tjlauncher.app.core.objects
import com.tjlauncher.app.core.tr
import com.tjlauncher.app.diagnostics.Diagnostics
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.ceil

internal fun hasShortcutMetadata(key: String): Boolean =
    key.startsWith("import:") || key.startsWith("web:") || key.startsWith("pin:") || key.startsWith("legacy:")

internal data class PinShortcutKey(val userSerial: Long, val packageName: String, val shortcutId: String)

internal fun formatPinKey(userSerial: Long, packageName: String, shortcutId: String): String =
    "pin:$userSerial:$packageName:$shortcutId"

internal fun parsePinKey(key: String): PinShortcutKey? {
    if (!key.startsWith("pin:")) return null
    val rest = key.removePrefix("pin:")
    val first = rest.indexOf(':')
    if (first <= 0) return null
    val serial = rest.substring(0, first).toLongOrNull()?.takeIf { it >= 0 } ?: return null
    val afterSerial = rest.substring(first + 1)
    val second = afterSerial.indexOf(':')
    if (second <= 0) return null
    val pkg = afterSerial.substring(0, second)
    val id = afterSerial.substring(second + 1)
    if (pkg.isBlank() || id.isBlank()) return null
    return PinShortcutKey(serial, pkg, id)
}

internal fun shortcutKindForKey(key: String, dock: Boolean): String = when {
    dock -> "dock"
    key.startsWith("web:") -> "web_shortcut"
    key.startsWith("pin:") -> "pin_shortcut"
    key.startsWith("legacy:") -> "legacy_shortcut"
    key.startsWith("action:") -> "action"
    else -> "app"
}

internal data class HomeSlot(val page: Int, val cell: PocoLayout.Cell, val pages: Int)

internal fun findFreeHomeArea(
    rows: List<JSONObject>, currentPage: Int, pages: Int, homeRows: Int, homeColumns: Int,
    width: Int = 1, height: Int = 1, maxPages: Int = 20
): HomeSlot? {
    val safePages = pages.coerceIn(1, maxPages)
    val rowsLimit = homeRows.coerceIn(1, 20)
    val colsLimit = homeColumns.coerceIn(1, 20)
    val w = width.coerceIn(1, colsLimit)
    val h = height.coerceIn(1, rowsLimit)
    val start = currentPage.coerceIn(0, safePages - 1)
    val order = listOf(start) + ((start + 1) until safePages) + (0 until start)
    for (page in order) {
        val onPage = rows.filter { !isDockItem(it) && it.optInt("page") == page }
        val cell = CellMap(onPage, rowsLimit, colsLimit).findSpace(w, h, rowsLimit)
        if (cell != null) return HomeSlot(page, cell, safePages)
    }
    if (safePages < maxPages && w <= colsLimit && h <= rowsLimit) {
        return HomeSlot(safePages, PocoLayout.Cell(0, 0, w, h), safePages + 1)
    }
    return null
}

private fun folderContainsMember(item: JSONObject, key: String): Boolean {
    val members = item.optJSONArray("members") ?: return false
    return (0 until members.length()).any { members.optString(it) == key }
}

internal fun hasPinShortcut(rows: List<JSONObject>, tabs: List<JSONObject>, key: String): Boolean =
    rows.any { it.optString("key") == key || folderContainsMember(it, key) } ||
        tabs.any { folderContainsMember(it, key) }

internal fun collectPinShortcutKeys(rows: List<JSONObject>, tabs: List<JSONObject>): Set<PinShortcutKey> = buildSet {
    fun addKey(key: String) {
        parsePinKey(key)?.let(::add)
    }
    rows.forEach { item ->
        addKey(item.optString("key"))
        item.optJSONArray("members")?.let { members ->
            for (i in 0 until members.length()) addKey(members.optString(i))
        }
    }
    tabs.forEach { tab ->
        tab.optJSONArray("members")?.let { members ->
            for (i in 0 until members.length()) addKey(members.optString(i))
        }
    }
}

internal fun findUnpinnedShortcutKeys(
    beforeHome: List<JSONObject>, beforeTabs: List<JSONObject>,
    afterHome: List<JSONObject>, afterTabs: List<JSONObject>
): Set<PinShortcutKey> = collectPinShortcutKeys(beforeHome, beforeTabs) - collectPinShortcutKeys(afterHome, afterTabs)

internal fun updateExistingPinShortcut(
    rows: List<JSONObject>, tabs: List<JSONObject>, key: String, label: String, iconFile: String
): Boolean {
    var updated = false
    fun applyMeta(obj: JSONObject) {
        if (label.isNotBlank()) obj.put("label", label)
        if (iconFile.isNotBlank()) obj.put("iconFile", iconFile)
        updated = true
    }
    rows.forEach { item ->
        if (item.optString("key") == key) applyMeta(item)
        item.optJSONObject("memberTargets")?.optJSONObject(key)?.let(::applyMeta)
    }
    tabs.forEach { tab ->
        tab.optJSONObject("memberTargets")?.optJSONObject(key)?.let(::applyMeta)
    }
    return updated
}

internal enum class PinPlacement { ADDED, UPDATED, NO_SPACE, REJECTED }

internal fun shortcutDisplayLabel(info: ShortcutInfo): String =
    info.shortLabel?.toString()?.trim().takeUnless { it.isNullOrBlank() }
        ?: info.longLabel?.toString()?.trim().takeUnless { it.isNullOrBlank() }
        ?: info.`package`

/**
 * Stores a pinned shortcut on the home screen. [accept] pins the shortcut with the
 * platform and runs only after a free cell has been found.
 */
internal fun placePinnedShortcut(
    context: Context, info: ShortcutInfo, label: String, icon: Drawable?, iconSize: Int, accept: () -> Boolean
): PinPlacement {
    val app = context.applicationContext
    val serial = app.getSystemService(UserManager::class.java).getSerialNumberForUser(info.userHandle)
    val pkg = info.`package`
    val key = formatPinKey(serial, pkg, info.id)
    val iconFile = icon?.let { ShortcutIcons.saveDrawable(app, key, it, iconSize) }.orEmpty()
    val rows = Store.array("home").objects().toMutableList()
    val tabs = Store.array("tabs").objects().toMutableList()
    if (hasPinShortcut(rows, tabs, key)) {
        if (!accept()) return PinPlacement.REJECTED
        updateExistingPinShortcut(rows, tabs, key, label, iconFile)
        Store.writeSections("home" to rows.jsonArray(), "tabs" to tabs.jsonArray())
        return PinPlacement.UPDATED
    }
    val pages = Store.int("pages", 1).coerceIn(1, 20)
    val currentPage = Store.runtime.getInt("page", Store.int("defaultPage", 0)).coerceIn(0, pages - 1)
    val homeRows = Store.int("homeRows", 5).coerceIn(2, 10)
    val homeCols = Store.int("homeColumns", 4).coerceIn(2, 7)
    val slot = findFreeHomeArea(rows, currentPage, pages, homeRows, homeCols, 1, 1)
    if (slot == null) {
        if (iconFile.isNotEmpty()) ShortcutIcons.deleteFile(app, iconFile)
        return PinPlacement.NO_SPACE
    }
    if (!accept()) {
        if (iconFile.isNotEmpty()) ShortcutIcons.deleteFile(app, iconFile)
        return PinPlacement.REJECTED
    }
    if (slot.page < pages) {
        CellMap(rows.filter { !isDockItem(it) && it.optInt("page") == slot.page }, homeRows, homeCols).pin()
    }
    val item = JSONObject()
        .put("id", UUID.randomUUID().toString())
        .put("kind", "pin_shortcut")
        .put("key", key)
        .put("page", slot.page)
        .put("row", slot.cell.row)
        .put("col", slot.cell.col)
        .put("label", label)
        .put("packageName", pkg)
        .put("shortcutId", info.id)
        .put("userSerial", serial)
        .put("iconFile", iconFile)
    val defaultPage = Store.int("defaultPage", 0).coerceIn(0, slot.pages - 1)
    Store.writeLayout((rows + item).jsonArray(), null, slot.pages, defaultPage)
    Diagnostics.event("PinShortcut", "Added page=${slot.page} r=${slot.cell.row} c=${slot.cell.col}", pkg)
    return PinPlacement.ADDED
}

internal fun announcePinPlacement(context: Context, result: PinPlacement, label: String) {
    val message = when (result) {
        PinPlacement.ADDED, PinPlacement.UPDATED -> shortcutAddedMessage(context, label)
        PinPlacement.NO_SPACE -> context.tr(
            "No free space on the home screen", "На рабочем столе нет свободного места", "Дар мизи корӣ ҷойи холӣ нест"
        )
        PinPlacement.REJECTED -> context.tr(
            "Could not add the shortcut", "Не удалось добавить ярлык", "Илова кардани миёнабур муяссар нашуд"
        )
    }
    announceExternalShortcut(context, message)
}

internal fun hasLegacyDuplicate(rows: List<JSONObject>, tabs: List<JSONObject>, intentUri: String): Boolean {
    if (intentUri.isBlank()) return false
    fun matches(obj: JSONObject) =
        obj.optString("key").startsWith("legacy:") && obj.optString("intentUri") == intentUri
    fun matchesMembers(container: JSONObject): Boolean {
        val targets = container.optJSONObject("memberTargets") ?: return false
        return targets.keys().asSequence().any { k ->
            k.startsWith("legacy:") && targets.optJSONObject(k)?.optString("intentUri") == intentUri
        }
    }
    return rows.any { matches(it) || matchesMembers(it) } || tabs.any(::matchesMembers)
}

internal fun findRemovedPinKeys(
    candidates: List<String>, activeProfiles: Set<Long>, successfulProfiles: Set<Long>,
    quietProfiles: Set<Long>, confirmedPackages: Set<Pair<Long, String>>,
    isPackageMissing: (Long, String) -> Boolean
): Set<String> = candidates.distinct().filterTo(hashSetOf()) { key ->
    val pin = parsePinKey(key) ?: return@filterTo false
    if (pin.userSerial !in activeProfiles) return@filterTo false
    if ((pin.userSerial to pin.packageName) in confirmedPackages) return@filterTo true
    if (pin.userSerial !in successfulProfiles || pin.userSerial in quietProfiles) return@filterTo false
    isPackageMissing(pin.userSerial, pin.packageName)
}

private val SAFE_ICON_NAME = Regex("[A-Za-z0-9._-]+\\.png")

internal fun safeIconFilename(name: String): String? =
    name.takeIf { it.isNotBlank() && !it.contains("..") && SAFE_ICON_NAME.matches(it) }

internal fun collectReferencedIconFiles(
    home: List<JSONObject>, tabs: List<JSONObject>, profiles: List<JSONObject> = emptyList()
): Set<String> = buildSet {
    fun scan(list: List<JSONObject>) {
        list.forEach { item ->
            safeIconFilename(item.optString("iconFile"))?.let(::add)
            item.optJSONObject("memberTargets")?.let { targets ->
                targets.keys().forEach { key ->
                    safeIconFilename(targets.optJSONObject(key)?.optString("iconFile").orEmpty())?.let(::add)
                }
            }
        }
    }
    scan(home)
    scan(tabs)
    profiles.forEach { profile ->
        profile.optJSONObject("data")?.let { data ->
            data.optJSONArray("home")?.objects()?.let(::scan)
            data.optJSONArray("tabs")?.objects()?.let(::scan)
        }
    }
}

internal fun computeWidgetSpan(
    minWidth: Int, minHeight: Int, targetCellWidth: Int, targetCellHeight: Int,
    density: Float, maxCols: Int, maxRows: Int
): Pair<Int, Int> {
    val cols = maxCols.coerceAtLeast(1)
    val rows = maxRows.coerceAtLeast(1)
    val safeDensity = if (density > 0f) density else 1f
    val dp54 = (54f * safeDensity + 0.5f).toInt()
    val dp55 = (55f * safeDensity + 0.5f).toInt().coerceAtLeast(1)
    val dp68 = (68f * safeDensity + 0.5f).toInt()
    val dp69 = (69f * safeDensity + 0.5f).toInt().coerceAtLeast(1)
    val width = if (targetCellWidth > 0) targetCellWidth else (minWidth + dp54) / dp55
    val height = if (targetCellHeight > 0) targetCellHeight else (minHeight + dp68) / dp69
    return width.coerceIn(1, cols) to height.coerceIn(1, rows)
}

internal object ShortcutIcons {
    private const val DIR_NAME = "shortcut_icons"

    private fun dir(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    private fun fileNameForKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val prefix = if (key.startsWith("legacy:")) "legacy_" else "pin_"
        val hex = digest.take(16).joinToString("") { "%02x".format(it) }
        return "$prefix$hex.png"
    }

    fun saveBitmap(context: Context, key: String, bitmap: Bitmap, maxSize: Int = 192): String? {
        val name = fileNameForKey(key)
        val scaled = if (maxOf(bitmap.width, bitmap.height) > maxSize && bitmap.width > 0 && bitmap.height > 0) {
            val scale = maxSize.toFloat() / maxOf(bitmap.width, bitmap.height)
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap
        return runCatching {
            val atomic = AtomicFile(File(dir(context), name))
            val out = atomic.startWrite()
            val saved = runCatching { scaled.compress(Bitmap.CompressFormat.PNG, 100, out) }.getOrDefault(false)
            if (saved) {
                atomic.finishWrite(out)
                name
            } else {
                atomic.failWrite(out)
                null
            }
        }.onFailure { Diagnostics.failure("ShortcutIcons", it) }.getOrNull().also {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    fun saveDrawable(context: Context, key: String, drawable: Drawable, size: Int = 192): String? {
        val side = size.coerceIn(48, 256)
        val bitmap = runCatching {
            val target = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            drawable.setBounds(0, 0, side, side)
            drawable.draw(canvas)
            target
        }.onFailure { Diagnostics.failure("ShortcutIcons", it) }.getOrNull() ?: return null
        return try {
            saveBitmap(context, key, bitmap, side)
        } finally {
            bitmap.recycle()
        }
    }

    fun loadBitmap(context: Context, iconFile: String): Bitmap? {
        val safe = safeIconFilename(iconFile) ?: return null
        val file = File(File(context.filesDir, DIR_NAME), safe)
        if (!file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return@runCatching null
            val largest = maxOf(bounds.outWidth, bounds.outHeight)
            val sample = if (largest > 256) ceil(largest / 256.0).toInt().coerceAtLeast(1) else 1
            var pow2 = 1
            while (pow2 * 2 <= sample) pow2 *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = pow2 })
        }.onFailure { Diagnostics.failure("ShortcutIcons", it) }.getOrNull()
    }

    fun deleteFile(context: Context, iconFile: String) {
        val safe = safeIconFilename(iconFile) ?: return
        runCatching { File(File(context.filesDir, DIR_NAME), safe).delete() }
    }

    fun deleteUnused(
        context: Context, candidates: Set<String>, home: List<JSONObject>, tabs: List<JSONObject>
    ) {
        if (candidates.isEmpty()) return
        val referenced = collectReferencedIconFiles(home, tabs, Store.array("layoutProfiles").objects())
        val folder = File(context.filesDir, DIR_NAME)
        for (name in candidates - referenced) {
            val safe = safeIconFilename(name) ?: continue
            runCatching { File(folder, safe).delete() }
        }
    }

    fun clearAll(context: Context) {
        runCatching { File(context.filesDir, DIR_NAME).deleteRecursively() }
    }
}

internal fun legacyCallFallback(intent: Intent): Intent? {
    val data = intent.data ?: return null
    val isTel = data.scheme.equals("tel", ignoreCase = true)
    if (intent.action == Intent.ACTION_CALL || (isTel && intent.action != Intent.ACTION_DIAL)) {
        return Intent(Intent.ACTION_DIAL, data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return null
}

internal fun shortcutAddedMessage(context: Context, label: String): String = context.tr(
    "Shortcut “$label” added to the home screen",
    "Ярлык «$label» добавлен на рабочий стол",
    "Миёнабури «$label» ба мизи корӣ илова шуд"
)

internal fun widgetAddedMessage(context: Context, label: String): String = context.tr(
    "Widget “$label” added to the home screen",
    "Виджет «$label» добавлен на рабочий стол",
    "Виҷети «$label» ба мизи корӣ илова шуд"
)

internal fun announceExternalShortcut(context: Context, message: String) {
    val app = context.applicationContext
    Toast.makeText(app, message, Toast.LENGTH_LONG).show()
    if (HomeActivity.isInForeground()) {
        HomeActivity.notifyExternalLayoutChanged(message)
        return
    }
    HomeActivity.notifyExternalLayoutChanged(null)
    val manager = app.getSystemService(AccessibilityManager::class.java) ?: return
    if (!manager.isEnabled) return
    runCatching {
        @Suppress("DEPRECATION")
        val event = if (Build.VERSION.SDK_INT >= 30) {
            AccessibilityEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT)
        } else {
            AccessibilityEvent.obtain(AccessibilityEvent.TYPE_ANNOUNCEMENT)
        }
        event.packageName = app.packageName
        event.className = app.javaClass.name
        event.text.add(message)
        manager.sendAccessibilityEvent(event)
    }
}
