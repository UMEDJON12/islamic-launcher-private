package com.tjlauncher.app.launcher

import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RemoteViews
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
    private var pendingWidget: PendingWidget? = null
    private var pendingBind: PendingBind? = null
    private val widgetHost by lazy { AppWidgetHost(applicationContext, 174) }

    override val darkThemeRes: Int get() = R.style.DarkPinDialogTheme

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val restoredWidget = savedInstanceState?.getInt(STATE_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (restoredWidget != AppWidgetManager.INVALID_APPWIDGET_ID) {
            // The widget configuration screen is still open. Wait for its result.
            handled = true
            pendingWidget = PendingWidget(
                restoredWidget,
                savedInstanceState?.getString(STATE_WIDGET_LABEL).orEmpty(),
                savedInstanceState?.getInt(STATE_WIDGET_WIDTH, 1) ?: 1,
                savedInstanceState?.getInt(STATE_WIDGET_HEIGHT, 1) ?: 1
            )
            return
        }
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
        built.setOnDismissListener { if (!isFinishing && pendingWidget == null && pendingBind == null) finish() }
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
        val result = placePinnedShortcut(this, info, label, icon, dp(64).coerceIn(64, 192)) {
            runCatching { request.accept() }.onFailure { Diagnostics.failure("PinShortcut", it) }.getOrDefault(false)
        }
        announcePinPlacement(this, result, label)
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
        val remotePreview = runCatching {
            val extras = request.extras ?: return@runCatching null
            if (Build.VERSION.SDK_INT >= 33) {
                extras.getParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, RemoteViews::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW)
            }
        }.getOrNull()
        val previewView = remotePreview?.let { rv ->
            val container = FrameLayout(this)
            runCatching {
                val applied = rv.apply(this, container)
                container.addView(applied, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                container
            }.getOrNull()
        }
        val content = if (previewView != null) {
            column().apply {
                setPadding(dp(22), dp(14), dp(22), dp(8))
                gravity = Gravity.CENTER_HORIZONTAL
                addView(previewView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                addView(text(widgetLabel, 18f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(palette.title)
                    setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                })
                addView(text(secondary, 14f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(palette.secondary)
                })
            }
        } else {
            buildPreviewContent(icon, widgetLabel, secondary)
        }
        val built = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(tr("Cancel", "Отмена", "Бекор кардан")) { _, _ -> finish() }
            .setPositiveButton(tr("Add", "Добавить", "Илова")) { _, _ -> acceptWidget(request, info, widgetLabel, w, h) }
            .setOnCancelListener { finish() }
            .create()
        built.setOnDismissListener { if (!isFinishing && pendingWidget == null && pendingBind == null) finish() }
        dialog = built
        built.show()
        built.window?.let { applyNavigationAppearance(it) }
    }

    private fun acceptWidget(
        request: LauncherApps.PinItemRequest,
        info: AppWidgetProviderInfo,
        label: String,
        width: Int,
        height: Int
    ) {
        if (handled || !request.isValid) {
            finish()
            return
        }
        handled = true
        val rows = Store.array("home").objects()
        val pages = Store.int("pages", 1).coerceIn(1, 20)
        val currentPage = Store.runtime.getInt("page", Store.int("defaultPage", 0)).coerceIn(0, pages - 1)
        val homeRows = Store.int("homeRows", 5).coerceIn(2, 10)
        val homeCols = Store.int("homeColumns", 4).coerceIn(2, 7)
        if (findFreeHomeArea(rows, currentPage, pages, homeRows, homeCols, width, height) == null) {
            announceNoSpace()
            finish()
            return
        }
        // Do not call startListening()/stopListening() here so HomeActivity keeps listening.
        val widgetId = runCatching { widgetHost.allocateAppWidgetId() }
            .onFailure { Diagnostics.failure("PinWidget", it) }
            .getOrDefault(AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            announceWidgetFailure()
            finish()
            return
        }
        val bound = runCatching {
            AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(widgetId, info.profile, info.provider, null)
        }.getOrDefault(false)
        if (!bound) {
            val bindIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            pendingBind = PendingBind(request, info, widgetId, label, width, height)
            @Suppress("DEPRECATION")
            val started = runCatching { startActivityForResult(bindIntent, REQUEST_BIND) }
                .onFailure { Diagnostics.failure("PinWidget", it) }
                .isSuccess
            if (started) {
                Diagnostics.event("PinWidget", "RequestBind", info.provider.flattenToString())
                return
            }
            pendingBind = null
        }
        finalizeAcceptedWidget(request, info, widgetId, label, width, height)
    }

    private fun finalizeAcceptedWidget(
        request: LauncherApps.PinItemRequest,
        info: AppWidgetProviderInfo,
        widgetId: Int,
        label: String,
        width: Int,
        height: Int
    ) {
        if (!request.isValid) {
            runCatching { widgetHost.deleteAppWidgetId(widgetId) }
            finish()
            return
        }
        val extras = Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId) }
        val accepted = runCatching { request.accept(extras) }.onFailure { Diagnostics.failure("PinWidget", it) }
            .getOrDefault(false)
        if (!accepted) {
            runCatching { widgetHost.deleteAppWidgetId(widgetId) }
            finish()
            return
        }
        if (needsConfiguration(info)) {
            pendingWidget = PendingWidget(widgetId, label, width, height)
            try {
                widgetHost.startAppWidgetConfigureActivityForResult(this, widgetId, 0, REQUEST_CONFIGURE, null)
                Diagnostics.event("PinWidget", "Configure", info.provider.flattenToString())
                return
            } catch (failure: Exception) {
                // Some providers do not export the configuration screen. Place the widget with its defaults.
                Diagnostics.failure("PinWidget", failure)
                pendingWidget = null
            }
        }
        placeWidget(widgetId, label, width, height)
        finish()
    }

    private fun needsConfiguration(info: AppWidgetProviderInfo): Boolean {
        if (info.configure == null) return false
        if (Build.VERSION.SDK_INT >= 28 &&
            (info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0) return false
        return true
    }

    @Deprecated("Framework result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_BIND -> {
                val bind = pendingBind ?: run { finish(); return }
                pendingBind = null
                val widgetId = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, bind.widgetId) ?: bind.widgetId
                if (resultCode == RESULT_OK) {
                    finalizeAcceptedWidget(bind.request, bind.info, widgetId, bind.label, bind.width, bind.height)
                } else {
                    runCatching { widgetHost.deleteAppWidgetId(widgetId) }
                    Diagnostics.event("PinWidget", "Bind cancelled")
                    finish()
                }
            }
            REQUEST_CONFIGURE -> {
                val pending = pendingWidget ?: run { finish(); return }
                pendingWidget = null
                val widgetId = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending.widgetId) ?: pending.widgetId
                if (resultCode == RESULT_OK) {
                    placeWidget(widgetId, pending.label, pending.width, pending.height)
                } else {
                    runCatching { widgetHost.deleteAppWidgetId(widgetId) }
                    Diagnostics.event("PinWidget", "Configuration cancelled")
                }
                finish()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingWidget?.let {
            outState.putInt(STATE_WIDGET_ID, it.widgetId)
            outState.putString(STATE_WIDGET_LABEL, it.label)
            outState.putInt(STATE_WIDGET_WIDTH, it.width)
            outState.putInt(STATE_WIDGET_HEIGHT, it.height)
        }
    }

    private fun placeWidget(widgetId: Int, label: String, width: Int, height: Int) {
        val info = runCatching { AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId) }.getOrNull()
        val rows = Store.array("home").objects()
        val pages = Store.int("pages", 1).coerceIn(1, 20)
        val currentPage = Store.runtime.getInt("page", Store.int("defaultPage", 0)).coerceIn(0, pages - 1)
        val homeRows = Store.int("homeRows", 5).coerceIn(2, 10)
        val homeCols = Store.int("homeColumns", 4).coerceIn(2, 7)
        val slot = if (info == null) null else findFreeHomeArea(rows, currentPage, pages, homeRows, homeCols, width, height)
        if (info == null || slot == null) {
            runCatching { widgetHost.deleteAppWidgetId(widgetId) }
            if (info == null) announceWidgetFailure() else announceNoSpace()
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
    }

    private fun announceNoSpace() = announceExternalShortcut(
        this,
        tr("No free space on the home screen", "На рабочем столе нет свободного места", "Дар мизи корӣ ҷойи холӣ нест")
    )

    private fun announceWidgetFailure() = announceExternalShortcut(
        this,
        tr("Could not add widget", "Не удалось добавить виджет", "Илова кардани виҷет муяссар нашуд")
    )

    private data class PendingWidget(val widgetId: Int, val label: String, val width: Int, val height: Int)
    private data class PendingBind(
        val request: LauncherApps.PinItemRequest,
        val info: AppWidgetProviderInfo,
        val widgetId: Int,
        val label: String,
        val width: Int,
        val height: Int
    )

    private companion object {
        const val REQUEST_CONFIGURE = 41
        const val REQUEST_BIND = 42
        const val STATE_WIDGET_ID = "pendingWidgetId"
        const val STATE_WIDGET_LABEL = "pendingWidgetLabel"
        const val STATE_WIDGET_WIDTH = "pendingWidgetWidth"
        const val STATE_WIDGET_HEIGHT = "pendingWidgetHeight"
    }
}
