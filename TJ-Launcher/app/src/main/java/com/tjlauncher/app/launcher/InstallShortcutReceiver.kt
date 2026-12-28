package com.tjlauncher.app.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.core.isDockItem
import com.tjlauncher.app.core.jsonArray
import com.tjlauncher.app.core.objects
import com.tjlauncher.app.core.tr
import com.tjlauncher.app.diagnostics.Diagnostics
import org.json.JSONObject
import java.util.UUID

class InstallShortcutReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_INSTALL_SHORTCUT) return
        installLegacyShortcut(context, intent)
    }

    companion object {
        const val ACTION_INSTALL_SHORTCUT = "com.android.launcher.action.INSTALL_SHORTCUT"
    }
}

private const val MAX_URI_LENGTH = 16_384

/**
 * Places a legacy shortcut described by [Intent.EXTRA_SHORTCUT_INTENT] extras. Used by the
 * INSTALL_SHORTCUT broadcast and by ACTION_CREATE_SHORTCUT results. Returns true when added.
 */
@Suppress("DEPRECATION")
internal fun installLegacyShortcut(context: Context, intent: Intent): Boolean {
    if (Store.bool("homeLocked") || Store.runtime.getBoolean("temporaryLock", false)) {
        announceExternalShortcut(
            context,
            context.tr("Home screen layout is locked", "Разметка рабочего стола заблокирована", "Тарҳи мизи корӣ қулф аст")
        )
        return false
    }
    val shortcutIntent = runCatching {
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT, Intent::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT)
    }.getOrNull() ?: return false
    if (shortcutIntent.action.isNullOrBlank() && shortcutIntent.component == null && shortcutIntent.data == null) return false
    val intentUri = runCatching { shortcutIntent.toUri(Intent.URI_INTENT_SCHEME) }.getOrNull()
        ?.takeIf { it.isNotBlank() && it.length <= MAX_URI_LENGTH } ?: return false
    if (runCatching { Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME) }.isFailure) return false

    val duplicate = runCatching { intent.getBooleanExtra("duplicate", true) }.getOrDefault(true)
    val rows = Store.array("home").objects().toMutableList()
    val tabs = Store.array("tabs").objects()
    if (!duplicate && hasLegacyDuplicate(rows, tabs, intentUri)) {
        Diagnostics.event("LegacyShortcut", "Skipped duplicate")
        return false
    }

    val resolved = runCatching { context.packageManager.resolveActivity(shortcutIntent, 0) }.getOrNull()
    val rawName = runCatching { intent.getStringExtra(Intent.EXTRA_SHORTCUT_NAME) }.getOrNull()?.trim()
    val label = rawName.takeUnless { it.isNullOrBlank() }
        ?: runCatching { resolved?.loadLabel(context.packageManager)?.toString()?.trim() }
            .getOrNull().takeUnless { it.isNullOrBlank() }
        ?: shortcutIntent.component?.shortClassName?.takeIf { it.isNotBlank() }
        ?: shortcutIntent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() }
        ?: context.tr("Shortcut", "Ярлык", "Миёнабур")
    val trimmedLabel = label.take(100)

    val key = "legacy:" + UUID.randomUUID()
    val iconBitmap = runCatching {
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON, Bitmap::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON)
    }.getOrNull()
    val iconFile = when {
        iconBitmap != null -> ShortcutIcons.saveBitmap(context.applicationContext, key, iconBitmap, 192).orEmpty()
        else -> {
            val iconRes = runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE, Intent.ShortcutIconResource::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE)
                }
            }.getOrNull()
            val drawable: Drawable? = iconRes?.let { res ->
                runCatching {
                    val pkgRes = context.packageManager.getResourcesForApplication(res.packageName)
                    val resId = pkgRes.getIdentifier(res.resourceName, null, null)
                    if (resId != 0) pkgRes.getDrawable(resId, null) else null
                }.getOrNull()
            } ?: runCatching { resolved?.loadIcon(context.packageManager) }.getOrNull()
            drawable?.let { ShortcutIcons.saveDrawable(context.applicationContext, key, it, 192) }.orEmpty()
        }
    }

    val pages = Store.int("pages", 1).coerceIn(1, 20)
    val currentPage = Store.runtime.getInt("page", Store.int("defaultPage", 0)).coerceIn(0, pages - 1)
    val homeRows = Store.int("homeRows", 5).coerceIn(2, 10)
    val homeCols = Store.int("homeColumns", 4).coerceIn(2, 7)
    val slot = findFreeHomeArea(rows, currentPage, pages, homeRows, homeCols, 1, 1)
    if (slot == null) {
        if (iconFile.isNotEmpty()) ShortcutIcons.deleteFile(context.applicationContext, iconFile)
        announceExternalShortcut(
            context,
            context.tr("No free space on the home screen", "На рабочем столе нет свободного места", "Дар мизи корӣ ҷойи холӣ нест")
        )
        return false
    }
    if (slot.page < pages) {
        CellMap(rows.filter { !isDockItem(it) && it.optInt("page") == slot.page }, homeRows, homeCols).pin()
    }
    val item = JSONObject()
        .put("id", UUID.randomUUID().toString())
        .put("kind", "legacy_shortcut")
        .put("key", key)
        .put("page", slot.page)
        .put("row", slot.cell.row)
        .put("col", slot.cell.col)
        .put("label", trimmedLabel)
        .put("intentUri", intentUri)
        .put("iconFile", iconFile)
    val defaultPage = Store.int("defaultPage", 0).coerceIn(0, slot.pages - 1)
    Store.writeLayout((rows + item).jsonArray(), null, slot.pages, defaultPage)
    Diagnostics.event("LegacyShortcut", "Added page=${slot.page} r=${slot.cell.row} c=${slot.cell.col}")
    announceExternalShortcut(context, shortcutAddedMessage(context, trimmedLabel))
    return true
}
