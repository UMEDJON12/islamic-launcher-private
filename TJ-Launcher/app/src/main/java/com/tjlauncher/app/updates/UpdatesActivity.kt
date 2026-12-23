package com.tjlauncher.app.updates

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import com.tjlauncher.app.core.BaseActivity
import com.tjlauncher.app.core.tr

/** In-app updates: check, download, verify and install without leaving the app. */
class UpdatesActivity : BaseActivity() {
    private var downloadStatusText: TextView? = null
    private var downloadProgressBar: ProgressBar? = null
    private var lastAnnouncedKey: String? = null
    private var lastAnnouncedQuarter = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        render()
        if (UpdateManager.phase == UpdateManager.Phase.IDLE && UpdateManager.currentOffer() == null) {
            UpdateManager.check(this)
        }
    }

    override fun onResume() {
        super.onResume()
        UpdateManager.listener = { if (!isFinishing && !isDestroyed) render() }
        UpdateManager.progressListener = { if (!isFinishing && !isDestroyed) updateDownloadProgress() }
        render()
    }

    override fun onPause() {
        UpdateManager.listener = null
        UpdateManager.progressListener = null
        super.onPause()
    }

    private fun announceOnce(key: String, text: String) {
        if (lastAnnouncedKey == key || text.isBlank()) return
        lastAnnouncedKey = key
        @Suppress("DEPRECATION")
        window.peekDecorView()?.announceForAccessibility(text)
    }

    private fun downloadText(): String {
        val spec = UpdateManager.available
        val total = spec?.size ?: 1L
        val percent = UpdateManager.percent()
        return tr("Downloading", "Скачивание", "Зеркашӣ") + " ${spec?.name.orEmpty()}: $percent% (" +
            Formatter.formatShortFileSize(this, UpdateManager.received) + " / " +
            Formatter.formatShortFileSize(this, total) + ")"
    }

    private fun updateDownloadProgress() {
        if (UpdateManager.phase != UpdateManager.Phase.DOWNLOADING) return
        val statusView = downloadStatusText ?: return
        val bar = downloadProgressBar ?: return
        val percent = UpdateManager.percent()
        statusView.text = downloadText()
        bar.progress = percent
        bar.contentDescription = "$percent%"
        val quarter = percent / 25
        if (quarter > lastAnnouncedQuarter && quarter in 1..4) {
            lastAnnouncedQuarter = quarter
            val announced = quarter * 25
            announceOnce("dl:$announced", tr("Downloaded $announced%", "Скачано $announced%", "Зеркашӣ шуд $announced%"))
        }
    }

    private fun render() {
        downloadStatusText = null
        downloadProgressBar = null
        val body = screen(tr("App updates", "Обновления приложения", "Навсозии барнома")) { finish() }
        val spec = UpdateManager.available
        val phase = UpdateManager.phase
        val errorText = UpdateManager.error

        body.note(tr("Installed version", "Установленная версия", "Версияи насбшуда") +
            ": ${UpdateManager.installedName(this)} (${UpdateManager.installedCode(this)})")

        if (errorText != null) {
            val message = tr("Error", "Ошибка", "Хато") + ": $errorText"
            body.note(message).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            announceOnce("err:$errorText", message)
        }

        when (phase) {
            UpdateManager.Phase.CHECKING -> {
                val msg = tr("Checking for a new version…", "Проверяем наличие новой версии…", "Версияи навро месанҷем…")
                body.note(msg).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
                announceOnce("phase:checking", msg)
            }
            UpdateManager.Phase.DOWNLOADING -> {
                val startMsg = tr("Download started", "Загрузка началась", "Зеркашӣ оғоз шуд")
                if (lastAnnouncedKey?.startsWith("dl:") != true && lastAnnouncedKey != "phase:downloading") {
                    lastAnnouncedQuarter = 0
                }
                val statusView = body.note(downloadText())
                val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = UpdateManager.percent()
                    contentDescription = "${UpdateManager.percent()}%"
                }
                body.addView(bar)
                downloadStatusText = statusView
                downloadProgressBar = bar
                body.button(UpdatePrompts.backgroundLabel(this)) { UpdatePrompts.background(this) }
                body.button(tr("Cancel download", "Отменить скачивание", "Бекор кардани зеркашӣ")) { UpdateManager.cancel() }
                announceOnce("phase:downloading", startMsg)
            }
            UpdateManager.Phase.VERIFYING -> {
                val msg = tr("Verifying checksum and signature…", "Проверка контрольной суммы и подписи…", "Санҷиши суммаи назоратӣ ва имзо…")
                body.note(msg).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
                body.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = true
                    contentDescription = msg
                })
                announceOnce("phase:verifying", msg)
            }
            UpdateManager.Phase.INSTALLING -> {
                val msg = tr("Installing… confirm in the system dialog if it appears.", "Установка… подтвердите в системном окне, если оно появится.", "Насб… дар равзанаи низом тасдиқ кунед.")
                body.note(msg).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
                announceOnce("phase:installing", msg)
            }
            else -> {
                if (spec == null) {
                    if (UpdateManager.upToDate) {
                        val msg = tr("You have the latest version.", "У вас последняя версия.", "Шумо версияи охиринро доред.")
                        body.note(msg).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
                        if (errorText == null) announceOnce("phase:latest", msg)
                    }
                    body.button(tr("Check for updates", "Проверить обновления", "Санҷиши навсозиҳо")) { UpdateManager.check(this) }
                } else {
                    val foundMsg = tr("New version ${spec.name} is available", "Найдена новая версия ${spec.name}", "Версияи нави ${spec.name} ёфт шуд")
                    body.heading(tr("New version", "Новая версия", "Версияи нав") + " ${spec.name}")
                    body.note(tr("Size", "Размер", "Андоза") + ": " + Formatter.formatShortFileSize(this, spec.size))
                    val notes = spec.notesFor(resources.configuration.locales[0].language)
                    if (notes.isNotBlank()) {
                        body.heading(tr("What's new", "Что нового", "Чӣ нав шуд"))
                        body.note(notes)
                    }
                    if (phase == UpdateManager.Phase.READY) {
                        val readyMsg = tr("Update is ready to install", "Обновление готово к установке", "Навсозӣ барои насб омода аст")
                        body.note(readyMsg).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
                        body.button(tr("Install update", "Установить обновление", "Насби навсозӣ")) {
                            if (UpdateManager.canInstall(this)) UpdateManager.install(this)
                            else {
                                feedback(tr("Allow installing from this app, then return and tap Install.", "Разрешите установку из этого приложения, затем вернитесь и нажмите «Установить».", "Насбро аз ин барнома иҷозат диҳед, баргашта «Насб»-ро зер кунед."))
                                openSystem(UpdateManager.permissionIntent(this))
                            }
                        }
                        if (errorText == null) announceOnce("phase:ready:${spec.code}", readyMsg)
                    } else {
                        body.button(tr("Download", "Скачать", "Зеркашӣ")) { UpdateManager.download(this) }
                        body.button(UpdatePrompts.backgroundLabel(this)) {
                            UpdateManager.download(this)
                            UpdatePrompts.background(this)
                        }
                        if (errorText == null) announceOnce("phase:found:${spec.code}", foundMsg)
                    }
                }
            }
        }

        body.toggle(tr("Check for updates automatically", "Автоматически проверять обновления", "Санҷиши худкори навсозиҳо"), UpdateManager.autoCheck(this)) { on ->
            UpdateManager.setAutoCheck(this, on)
            if (on && Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 740)
        }
        body.note(tr("Check on entry and every minute while the launcher is open. Download starts only when you choose it.",
            "Проверять при входе и раз в минуту, пока лаунчер открыт. Загрузка начинается только по вашему выбору.",
            "Ҳангоми воридшавӣ ва ҳар дақиқа то баста шудани лаунчер санҷида мешавад. Зеркашӣ танҳо бо интихоби шумо оғоз мешавад."))
        body.note(tr("Updates are downloaded only from the official public repository of this app and verified by checksum and signature before installation.",
            "Обновления скачиваются только из официального публичного репозитория приложения и проверяются по контрольной сумме и подписи перед установкой.",
            "Навсозиҳо танҳо аз анбори расмии оммавии барнома зеркашӣ ва пеш аз насб бо суммаи назоратӣ ва имзо санҷида мешаванд."))
    }
}
