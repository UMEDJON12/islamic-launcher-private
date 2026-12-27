package com.tjlauncher.app.launcher

import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.pm.LauncherApps
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.tjlauncher.app.R
import com.tjlauncher.app.core.BaseActivity
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.core.isDockItem
import com.tjlauncher.app.core.jsonArray
import com.tjlauncher.app.core.objects
import com.tjlauncher.app.core.tr
import com.tjlauncher.app.diagnostics.Diagnostics
import org.json.JSONObject
import java.util.UUID

class PinItemActivity : BaseActivity() {
    private var dialog: AlertDialog? = null
    private var handled = false

    override val darkThemeRes: Int get() = R.style.DarkPinDialogTheme

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val appsApi = getSystemService(LauncherApps::class.java)
        val request = runCatching { appsApi.getPinItemRequest(intent) }.getOrNull()
        if (request == null || !request.isValid) {
            finish()
            return
        }
        if (Store.bool("homeLocked") || Store.runtime.getBoolean("temporaryLock", false)) {
            announceExternalShortcut(
                this,
                tr("Home screen layout is locked", "Разметка рабочего стола заблокирована", "Тарҳи мизи корӣ қулф аст")
            )
            finish()
            return
        }
        when (request.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT -> showShortcutDialog(appsApi, request)
            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> showWidgetDialog(request)
            else -> finish()
        }
    }

    override fun onDestroy() {
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }

    private fun buildPreviewContent(icon: Drawable?, primary: String, secondary: String?): LinearLayout =
        row().apply {
            setPadding(dp(22), dp(14), dp(22), dp(8))
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@PinItemActivity).apply {
                setImageDrawable(icon ?: getDrawable(R.drawable.ic_launcher))
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(14) })
            addView(column().apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                addView(text(primary, 18f).apply {
                    setTextColor(palette.title)
                    setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                    setPadding(0, 0, 0, if (secondary.isNullOrBlank()) 0 else dp(2))
                })
                if (!secondary.isNullOrBlank()) {
                    addView(text(secondary, 14f).apply {
                        setTextColor(palette.secondary)
                        setPadding(0, 0, 0, 0)
                    })
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }

    private fun showShortcutDialog(appsApi: LauncherApps, request: LauncherApps.PinItemRequest) {
        val info = request.shortcutInfo ?: run { finish(); return }
        val pkg = info.`package`
        val label = info.shortLabel?.toString()?.trim().takeUnless { it.isNullOrBlank() }
            ?: info.longLabel?.toString()?.trim().takeUnless { it.isNullOrBlank() }
            ?: pkg
        val appLabel = runCatching {
            val appInfo = appsApi.getApplicationInfo(pkg, 0, info.userHandle)
            packageManager.getApplicationLabel(appInfo).toString()
        }.getOrNull()?.takeIf { it.isNotBlank() && !it.equals(label, ignoreCase = true) }
        val icon = runCatching {
            appsApi.getShortcutIconDrawable(info, resources.displayMetrics.densityDpi)
        }.getOrNull() ?: runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()

        val title = tr("Add to home screen", "Добавить на рабочий стол", "Илова ба мизи корӣ")
        val content = buildPreviewContent(icon, label, appLabel)
        val built = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(tr("Cancel", "Отмена", "Бекор кардан")) { _, _ -> finish() }
            .setPositiveButton(title) { _, _ -> acceptShortcut(request, info, label, icon) }
            .setOnCancelListener { finish() }
            .create()
        built.setOnDismissListener { if (!isFinishing) finish() }
        dialog = built
        built.show()
        built.window?.let { applyNavigationAppearance(it) }
    }

    private fun acceptShortcut(
        request: LauncherApps.PinItemRequest,
        info: android.content.pm.ShortcutInfo,
        label: String,
        icon: Drawable?
    ) {
        if (handled || !request.isValid) {
            finish()
            return
        }
        handled = true
        val users = getSystemService(UserManager::class.java)
        val serial = users.getSerialNumberForUser(info.userHandle)
        val pkg = info.`package`
        val key = formatPinKey(serial, pkg, info.id)
        val iconFile = icon?.let {
            ShortcutIcons.saveDrawable(applicationContext, key, it, dp(64).coerceIn(64, 192))
        }.orEmpty()
        val rows = Store.array("home").objects().toMutableList()
        val tabs = Store.array("tabs").objects().toMutableList()
        val existing = hasPinShortcut(rows, tabs, key)
        if (existing) {
            val accepted = runCatching { request.accept() }.onFailure { Diagnostics.failure("PinShortcut", it) }
                .getOrDefault(false)
            if (accepted) {
                updateExistingPinShortcut(rows, tabs, key, label, iconFile)
                Store.writeSections("home" to rows.jsonArray(), "tabs" to tabs.jsonArray())
                announceExternalShortcut(this, shortcutAddedMessage(this, label))
            }
            finish()
            return
        }
        val pages = Store.int("pages", 1).coerceIn(1, 20)
        val currentPage = Store.runtime.getInt("page", Store.int("defaultPage", 0)).coerceIn(0, pages - 1)
        val homeRows = Store.int("homeRows", 5).coerceIn(2, 10)
        val homeCols = Store.int("homeColumns", 4).coerceIn(2, 7)
        val slot = findFreeHomeArea(rows, currentPage, pages, homeRows, homeCols, 1, 1)
        if (slot == null) {
            if (iconFile.isNotEmpty()) ShortcutIcons.deleteFile(applicationContext, iconFile)
            announceExternalShortcut(
                this,
                tr("No free space on the home screen", "На рабочем столе нет свободного места", "Дар мизи корӣ ҷойи холӣ нест")
            )
            finish()
            return
        }
        val accepted = runCatching { request.accept() }.onFailure { Diagnostics.failure("PinShortcut", it) }
            .getOrDefault(false)
        if (!accepted) {
            if (iconFile.isNotEmpty()) ShortcutIcons.deleteFile(applicationContext, iconFile)
            finish()
            return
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
        announceExternalShortcut(this, shortcutAddedMessage(this, label))
        finish()
    }

    private fun showWidgetDialog(request: LauncherApps.PinItemRequest) {
        val info = request.getAppWidgetProviderInfo(this) ?: run { finish(); return }
        val pkg = info.provider.packageName
        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        val widgetLabel = runCatching { info.loadLabel(packageManager) }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: appLabel
        val icon = runCatching { info.loadPreviewImage(this, resources.displayMetrics.densityDpi) }.getOrNull()
            ?: runCatching { info.loadIcon(this, resources.displayMetrics.densityDpi) }.getOrNull()
            ?: runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
        val homeRows = Store.int("homeRows", 5).coerceIn(2, 10)
        val homeCols = Store.int("homeColumns", 4).coerceIn(2, 7)
        val targetW = if (Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0
        val targetH = if (Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0
        val (w, h) = computeWidgetSpan(
            info.minWidth, info.minHeight, targetW, targetH,
            resources.displayMetrics.density, homeCols, minOf(5, homeRows)
        )
        val secondary = if (appLabel.equals(widgetLabel, ignoreCase = true)) "$w × $h" else "$appLabel · $w × $h"
        val title = tr("Add widget", "Добавить виджет", "Иловаи виҷет")
        val content = buildPreviewContent(icon, widgetLabel, secondary)
        val built = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(tr("Cancel", "Отмена", "Бекор кардан")) { _, _ -> finish() }
            .setPositiveButton(tr("Add", "Добавить", "Илова")) { _, _ -> acceptWidget(request, info, widgetLabel, w, h) }
            .setOnCancelListener { finish() }
            .create()
        built.setOnDismissListener { if (!isFinishing) finish() }
        dialog = built
        built.show()
        built.window?.let { applyNavigationAppearance(it) }
    }

    private fun acceptWidget(
        request: LauncherApps.PinItemRequest,
        info: android.appwidget.AppWidgetProviderInfo,
        label: String,
        width: Int,
        height: Int
    ) {
        if (handled || !request.isValid) {
            finish()
            return
        }
        handled = true
        val rows = Store.array("home").objects().toMutableList()
        val pages = Store.int("pages", 1).coerceIn(1, 20)
        val currentPage = Store.runtime.getInt("page", Store.int("defaultPage", 0)).coerceIn(0, pages - 1)
        val homeRows = Store.int("homeRows", 5).coerceIn(2, 10)
        val homeCols = Store.int("homeColumns", 4).coerceIn(2, 7)
        val slot = findFreeHomeArea(rows, currentPage, pages, homeRows, homeCols, width, height)
        if (slot == null) {
            announceExternalShortcut(
                this,
                tr("No free space on the home screen", "На рабочем столе нет свободного места", "Дар мизи корӣ ҷойи холӣ нест")
            )
            finish()
            return
        }
        // Do not call startListening()/stopListening() here so HomeActivity keeps listening.
        val host = AppWidgetHost(applicationContext, 174)
        val widgetId = runCatching { host.allocateAppWidgetId() }
            .onFailure { Diagnostics.failure("PinWidget", it) }
            .getOrDefault(AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            announceExternalShortcut(
                this,
                tr("Could not add widget", "Не удалось добавить виджет", "Илова кардани виҷет муяссар нашуд")
            )
            finish()
            return
        }
        val extras = Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId) }
        val accepted = runCatching { request.accept(extras) }.onFailure { Diagnostics.failure("PinWidget", it) }
            .getOrDefault(false)
        if (!accepted) {
            runCatching { host.deleteAppWidgetId(widgetId) }
            finish()
            return
        }
        if (slot.page < pages) {
            CellMap(rows.filter { !isDockItem(it) && it.optInt("page") == slot.page }, homeRows, homeCols).pin()
        }
        val users = getSystemService(UserManager::class.java)
        val item = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("kind", "widget")
            .put("page", slot.page)
            .put("row", slot.cell.row)
            .put("col", slot.cell.col)
            .put("width", width)
            .put("height", height)
            .put("widgetId", widgetId)
            .put("label", label)
            .put("provider", info.provider.flattenToString())
            .put("widgetProfile", users.getSerialNumberForUser(info.profile))
        val defaultPage = Store.int("defaultPage", 0).coerceIn(0, slot.pages - 1)
        Store.writeLayout((rows + item).jsonArray(), null, slot.pages, defaultPage)
        Diagnostics.event("PinWidget", "Added ${width}x${height} page=${slot.page}", info.provider.flattenToString())
        announceExternalShortcut(this, widgetAddedMessage(this, label))
        finish()
    }
}
