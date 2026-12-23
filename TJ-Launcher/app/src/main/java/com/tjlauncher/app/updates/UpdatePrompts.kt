package com.tjlauncher.app.updates

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.Formatter
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.ScrollView
import android.widget.ProgressBar
import android.widget.TextView
import com.tjlauncher.app.core.BaseActivity
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.core.tr
import com.tjlauncher.app.launcher.HomeActivity
import com.tjlauncher.app.settings_backup.SettingsActivity
import com.tjlauncher.app.updates.UpdateManager.Phase

/** Keep the offer attached to the visible launcher window, never to a background service. */
internal object UpdatePrompts : Application.ActivityLifecycleCallbacks {
    private const val NOTIFICATIONS = 741
    private val main = Handler(Looper.getMainLooper())
    private val visits = UpdateVisit()
    @Volatile private var host: BaseActivity? = null
    private var dialog: AlertDialog? = null
    private var shown: String? = null
    private var progressBar: ProgressBar? = null
    private var status: TextView? = null
    private var requestingNotifications = false
    private var awaitingInstaller: Long? = null
    private var foregroundTransfer = false
    private var cancelling = false
    private val focus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
        if (focused) main.post { refresh() }
    }
    private val poll = object : Runnable {
        override fun run() {
            val activity = host ?: return
            if (!UpdateManager.autoCheck(activity)) return
            UpdateManager.refresh(activity)
            main.postDelayed(this,UpdateVisit.FOREGROUND_INTERVAL)
        }
    }

    fun hasHost() = host != null
    override fun onActivityStarted(activity: Activity) = visits.start()
    override fun onActivityStopped(activity: Activity) = visits.stop(activity.isChangingConfigurations)
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = detach(activity)
    override fun onActivityPaused(activity: Activity) = detach(activity)

    override fun onActivityResumed(activity: Activity) {
        if (activity is UpdatesActivity) {
            UpdateManager.available?.let { visits.dismiss(it.code) }
            foregroundTransfer = false
            return
        }
        if (activity !is BaseActivity || (activity !is HomeActivity && activity !is SettingsActivity)) return
        if (activity is HomeActivity && !Store.bool("onboarded")) return
        host?.let { detach(it) }
        host = activity
        val installing = awaitingInstaller
        awaitingInstaller = null
        if (installing != null && UpdateManager.phase == Phase.READY &&
            UpdateManager.available?.code == installing && UpdateManager.canInstall(activity)) {
            UpdateManager.install(activity)
        }
        val decor = activity.window.decorView
        decor.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        val auto = UpdateManager.autoCheck(activity)
        if (visits.firstCheck(auto)) UpdateManager.refresh(activity)
        if (auto) main.postDelayed(poll,UpdateVisit.FOREGROUND_INTERVAL)
        decor.post { if (host === activity) refresh() }
    }

    private fun detach(activity: Activity) {
        if (host !== activity) return
        main.removeCallbacks(poll)
        val observer = activity.window.decorView.viewTreeObserver
        if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focus)
        host = null
        close()
    }

    private fun close() {
        val previous = dialog
        dialog = null
        shown = null
        status = null
        progressBar = null
        previous?.dismiss()
    }

    private fun show(key: String, window: AlertDialog) {
        shown = key
        dialog = window
        window.setCanceledOnTouchOutside(false)
        window.setOnDismissListener {
            if (dialog === window) {
                close()
                main.post { refresh() }
            }
        }
        window.show()
    }

    fun refresh() {
        val activity = host ?: return
        if (activity.isFinishing || activity.isDestroyed || requestingNotifications) return
        val phase = UpdateManager.phase
        val spec = UpdateManager.available
        val transferring = phase == Phase.DOWNLOADING || phase == Phase.VERIFYING
        val key = when {
            spec == null || UpdateManager.background || cancelling && transferring -> null
            transferring -> "transfer"
            phase == Phase.INSTALLING || phase == Phase.CHECKING -> null
            foregroundTransfer && UpdateManager.error != null -> "error"
            !foregroundTransfer && (!UpdateManager.autoCheck(activity) || !visits.canOffer(spec.code)) -> null
            phase == Phase.READY -> "ready:${spec.code}"
            UpdateManager.currentOffer() != null -> "offer:${spec.code}:${spec.sha256}"
            else -> null
        }
        if (!transferring) cancelling = false
        if (key == shown && dialog?.isShowing == true) {
            if (transferring) progress()
            return
        }
        if (dialog != null) {
            close()
            main.post { refresh() }
            return
        }
        if (key == null || spec == null || !activity.hasWindowFocus()) return
        if (activity is HomeActivity && !activity.canShowUpdate()) return
        if (transferring) {
            foregroundTransfer = true
            showProgress(activity)
            return
        }
        val ready = phase == Phase.READY
        val failed = key == "error"
        val size = Formatter.formatShortFileSize(activity,spec.size)
        val title = when {
            failed -> activity.tr("Download failed","Не удалось скачать обновление","Зеркашии навсозӣ ноком шуд")
            ready -> activity.tr("Ready to install","Готово к установке","Барои насб омода аст")
            else -> activity.tr("Update available","Доступна новая версия","Версияи нав дастрас аст")
        }
        val action = when {
            ready -> activity.tr("Install","Установить","Насб кардан")
            failed -> activity.tr("Retry","Повторить","Такрор кардан")
            else -> activity.tr("Download","Скачать","Зеркашӣ")
        }
        fun dismissOffer() {
            visits.dismiss(spec.code)
            foregroundTransfer = false
        }
        val content = if (failed) activity.tr("Check your connection and try again.",
            "Проверьте подключение и повторите попытку.","Пайвастшавиро санҷед ва бори дигар кӯшиш кунед.")
        else spec.notesFor(activity.resources.configuration.locales[0].language)
        // Keep all three actions readable with large fonts and long translated labels.
        val body = activity.column().apply { setPadding(activity.dp(20),activity.dp(8),activity.dp(20),activity.dp(12)) }
        body.addView(TextView(activity).apply {
            textSize = 16f
            text = "$size\n\n$content"
            setPadding(0,0,0,activity.dp(12))
        })
        val window = AlertDialog.Builder(activity)
            .setTitle("$title · TJ Launcher ${spec.name}")
            .setView(ScrollView(activity).apply { addView(body) })
            .setOnCancelListener { dismissOffer() }
            .create()
        fun button(label: String, onClick: () -> Unit) {
            body.addView(Button(activity).apply {
                isAllCaps = false
                text = label
                minimumHeight = activity.dp(48)
                setOnClickListener {
                    if (dialog !== window) return@setOnClickListener
                    window.dismiss()
                    if (UpdateManager.available?.sha256 != spec.sha256 || UpdateManager.phase != phase) return@setOnClickListener
                    dismissOffer()
                    onClick()
                }
            }, -1, -2)
        }
        button(action) {
            if (!ready) {
                foregroundTransfer = true
                UpdateManager.download(activity)
            } else if (UpdateManager.canInstall(activity)) {
                UpdateManager.install(activity)
            } else {
                awaitingInstaller = spec.code
                activity.feedback(activity.tr("Allow installation and return to TJ Launcher.",
                    "Разрешите установку и вернитесь в TJ Launcher.","Ба насб иҷозат диҳед ва ба TJ Launcher баргардед."))
                if (!activity.openSystem(UpdateManager.permissionIntent(activity))) awaitingInstaller = null
            }
        }
        if (!ready) button(backgroundLabel(activity)) {
            foregroundTransfer = true
            UpdateManager.download(activity)
            background(activity)
        }
        button(activity.tr("Cancel","Отмена","Бекор кардан")) {}
        show(key,window)
    }

    fun backgroundLabel(activity: BaseActivity) = activity.tr(
        "Download in background","Загрузить в фоне","Зеркашӣ дар замина")

    private fun showProgress(activity: BaseActivity) {
        val body = activity.column().apply { setPadding(activity.dp(24),activity.dp(12),activity.dp(24),0) }
        status = TextView(activity).apply { textSize = 16f; body.addView(this) }
        progressBar = ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            body.addView(this)
        }
        fun cancel() {
            if (UpdateManager.phase != Phase.DOWNLOADING) return
            cancelling = true
            foregroundTransfer = false
            UpdateManager.available?.let { visits.dismiss(it.code) }
            UpdateManager.cancel()
        }
        val window = AlertDialog.Builder(activity)
            .setTitle(activity.tr("Downloading TJ Launcher","Загрузка TJ Launcher","Зеркашии TJ Launcher"))
            .setView(body)
            .setNegativeButton(activity.tr("Cancel","Отмена","Бекор кардан")) { _,_ -> cancel() }
            .setNeutralButton(activity.tr("Continue in background","Продолжить загрузку в фоне","Идома дар замина"),null)
            .setOnCancelListener { cancel() }.create()
        show("transfer",window)
        window.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { background(activity) }
        progress()
    }

    fun progress() {
        val activity = host ?: return
        val bar = progressBar ?: return
        val verifying = UpdateManager.phase == Phase.VERIFYING
        bar.isIndeterminate = verifying
        dialog?.setCancelable(!verifying)
        dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.isEnabled = !verifying
        bar.progress = UpdateManager.percent()
        status?.text = if (verifying) activity.tr("Verifying the update…","Проверяем обновление…","Санҷиши навсозӣ…")
        else {
            val received = Formatter.formatShortFileSize(activity,UpdateManager.received)
            val total = Formatter.formatShortFileSize(activity,UpdateManager.available?.size ?: 0L)
            "${bar.progress}% · $received / $total"
        }
    }

    fun background(activity: BaseActivity) {
        if (Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestingNotifications = true
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),NOTIFICATIONS)
            return
        }
        if (UpdateManager.sendToBackground(activity)) {
            foregroundTransfer = false
            UpdateManager.available?.let { visits.dismiss(it.code) }
            close()
            if (activity is UpdatesActivity) activity.finish()
        } else if (UpdateManager.phase == Phase.DOWNLOADING) {
            AlertDialog.Builder(activity)
                .setTitle(activity.tr("Background download unavailable","Фоновая загрузка недоступна","Зеркашӣ дар замина дастнорас аст"))
                .setMessage(activity.tr("Download continues here. Enable notifications for background downloads.",
                    "Загрузка продолжается в приложении. Для фоновой загрузки разрешите уведомления.",
                    "Зеркашӣ дар барнома идома дорад. Барои зеркашӣ дар замина огоҳиҳоро фаъол кунед."))
                .setPositiveButton(activity.tr("Settings","Настройки","Танзимот")) { _,_ ->
                    activity.openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,activity.packageName))
                }.setNegativeButton(android.R.string.cancel,null).show()
        }
    }

    fun permissionResult(activity: BaseActivity, request: Int, granted: Boolean) {
        if (request != NOTIFICATIONS) return
        requestingNotifications = false
        if (granted) background(activity)
        else if (UpdateManager.phase == Phase.DOWNLOADING) activity.message(activity.tr(
            "Download continues here.","Загрузка продолжается в приложении.","Зеркашӣ дар барнома идома дорад."))
        refresh()
    }
}
