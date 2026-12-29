package com.muslimtj.app.updates

import android.os.Bundle
import com.muslimtj.app.core.BaseActivity
import com.muslimtj.app.core.tr

/** Updates settings section matching SmartVoice TJ (AppUpdates.configure), without any notifications. */
class UpdatesActivity : BaseActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        render()
    }

    private fun render() {
        val body = screen(tr("App updates", "Обновления приложения", "Навсозии барнома")) { finish() }

        body.toggle(
            tr("Automatically check for updates", "Автоматически проверять обновления", "Санҷиши худкори навсозиҳо"),
            UpdateManager.autoCheck(this),
        ) { enabled ->
            UpdateManager.setAutoCheck(this, enabled)
        }
        body.note(
            tr(
                "When opening the app and once a minute while ${UpdateManager.APP_NAME} is open. An already found version is shown immediately.",
                "При входе и раз в минуту, пока ${UpdateManager.APP_NAME} открыт. Уже найденная новая версия показывается сразу.",
                "Ҳангоми кушодани барнома ва ҳар дақиқа, то вақте ки ${UpdateManager.APP_NAME} кушода аст. Версияи аллакай ёфтшуда фавран нишон дода мешавад.",
            )
        )

        body.button(tr("Check for updates", "Проверить обновления", "Санҷиши навсозиҳо")) {
            UpdateManager.check(this, true)
        }
        body.note(
            tr(
                "Find out whether a new version of ${UpdateManager.APP_NAME} has been published",
                "Узнать, опубликована ли новая версия ${UpdateManager.APP_NAME}",
                "Фаҳмед, ки оё версияи нави ${UpdateManager.APP_NAME} нашр шудааст",
            )
        )

        body.button(tr("Install downloaded update", "Установить скачанное обновление", "Насби навсозии зеркашишуда")) {
            UpdateManager.installSaved(this)
        }
        body.note(
            tr(
                "Retry installing the verified APK from ${PublicUpdateFiles.FOLDER}",
                "Повторить установку проверенного APK из ${PublicUpdateFiles.FOLDER}",
                "Такрори насби APK-и санҷидашуда аз ${PublicUpdateFiles.FOLDER}",
            )
        )

        body.button(tr("Open updates folder", "Открыть папку обновлений", "Кушодани ҷузвдони навсозиҳо")) {
            PublicUpdateFiles.openFolder(this)
        }
        body.note(
            tr(
                "${PublicUpdateFiles.FOLDER}. APKs remain after installation; you can delete them manually.",
                "${PublicUpdateFiles.FOLDER}. APK остаются после установки; их можно удалить самостоятельно.",
                "${PublicUpdateFiles.FOLDER}. Пас аз насб APK мемонанд; онҳоро дастӣ ҳазф кардан мумкин аст.",
            )
        )

        val current = UpdateManager.installedVersionName(this).ifBlank {
            tr("unknown", "не определена", "номаълум")
        }
        body.heading(tr("Installed version: $current", "Установленная версия: $current", "Версияи насбшуда: $current"))
        body.note(
            tr(
                "Updates are downloaded only with your consent",
                "Обновления скачиваются только с вашего согласия",
                "Навсозиҳо танҳо бо розигии шумо зеркашӣ мешаванд",
            )
        )
    }
}
