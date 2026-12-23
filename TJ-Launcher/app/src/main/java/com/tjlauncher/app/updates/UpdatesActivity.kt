package com.tjlauncher.app.updates

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import com.tjlauncher.app.core.BaseActivity
import com.tjlauncher.app.core.tr

/** In-app updates: check, download, verify and install without leaving the app. */
class UpdatesActivity : BaseActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        render()
        if (UpdateManager.phase == UpdateManager.Phase.IDLE && UpdateManager.available == null && !UpdateManager.upToDate) UpdateManager.check(this)
    }

    override fun onResume() {
        super.onResume()
        UpdateManager.listener = { if (!isFinishing) render() }
        render()
    }

    override fun onPause() {
        if (UpdateManager.listener != null) UpdateManager.listener = null
        super.onPause()
    }

    private fun render() {
        val body = screen(tr("App updates", "Обновления приложения", "Навсозии барнома")) { finish() }
        val spec = UpdateManager.available
        body.note(tr("Installed version", "Установленная версия", "Версияи насбшуда") +
            ": ${UpdateManager.installedName(this)} (${UpdateManager.installedCode(this)})")
        UpdateManager.error?.let { body.note(tr("Error", "Ошибка", "Хато") + ": $it") }
        when (UpdateManager.phase) {
            UpdateManager.Phase.CHECKING -> body.note(tr("Checking for a new version…", "Проверяем наличие новой версии…", "Версияи навро месанҷем…"))
            UpdateManager.Phase.DOWNLOADING -> {
                val total = spec?.size ?: 1L
                val percent = (UpdateManager.received * 100 / total).toInt().coerceIn(0, 100)
                body.note(tr("Downloading", "Скачивание", "Зеркашӣ") + " ${spec?.name.orEmpty()}: $percent% (" +
                    Formatter.formatShortFileSize(this, UpdateManager.received) + " / " + Formatter.formatShortFileSize(this, total) + ")")
                body.addView(android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100; progress = percent
                    contentDescription = "$percent%"
                })
                body.button(tr("Cancel download", "Отменить скачивание", "Бекор кардани зеркашӣ")) { UpdateManager.cancel() }
            }
            UpdateManager.Phase.INSTALLING -> body.note(tr("Installing… confirm in the system dialog if it appears.", "Установка… подтвердите в системном окне, если оно появится.", "Насб… дар равзанаи низом тасдиқ кунед."))
            else -> {
                if (spec == null) {
                    if (UpdateManager.upToDate) body.note(tr("You have the latest version.", "У вас последняя версия.", "Шумо версияи охиринро доред."))
                    body.button(tr("Check for updates", "Проверить обновления", "Санҷиши навсозиҳо")) { UpdateManager.check(this) }
                } else {
                    body.heading(tr("New version", "Новая версия", "Версияи нав") + " ${spec.name}")
                    body.note(tr("Size", "Размер", "Андоза") + ": " + Formatter.formatShortFileSize(this, spec.size))
                    if (spec.notes.isNotBlank()) {
                        body.heading(tr("What's new", "Что нового", "Чӣ нав шуд"))
                        body.note(spec.notes)
                    }
                    if (UpdateManager.phase == UpdateManager.Phase.READY) {
                        body.button(tr("Install update", "Установить обновление", "Насби навсозӣ")) {
                            if (UpdateManager.canInstall(this)) UpdateManager.install(this)
                            else {
                                feedback(tr("Allow installing from this app, then return and tap Install.", "Разрешите установку из этого приложения, затем вернитесь и нажмите «Установить».", "Насбро аз ин барнома иҷозат диҳед, баргашта «Насб»-ро зер кунед."))
                                openSystem(UpdateManager.permissionIntent(this))
                            }
                        }
                    } else {
                        body.button(tr("Download and install", "Скачать и установить", "Зеркашӣ ва насб")) { UpdateManager.download(this) }
                    }
                }
            }
        }
        body.toggle(tr("Notify about new versions", "Уведомлять о новых версиях", "Огоҳӣ дар бораи версияҳои нав"), UpdateManager.autoCheck(this)) { on ->
            UpdateManager.setAutoCheck(this, on)
            if (on && Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 740)
        }
        body.note(tr("Updates are downloaded only from the official public repository of this app and verified by checksum and signature before installation.",
            "Обновления скачиваются только из официального публичного репозитория приложения и проверяются по контрольной сумме и подписи перед установкой.",
            "Навсозиҳо танҳо аз анбори расмии оммавии барнома зеркашӣ ва пеш аз насб бо суммаи назоратӣ ва имзо санҷида мешаванд."))
    }
}
