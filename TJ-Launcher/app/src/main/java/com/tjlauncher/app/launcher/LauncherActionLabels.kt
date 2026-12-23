package com.tjlauncher.app.launcher

import android.content.Context
import com.tjlauncher.app.core.tr

internal fun Context.actionLabels() = linkedMapOf(
    "lock" to tr("Lock screen", "Заблокировать экран", "Қулфи экран"),
    "notifications" to tr("Notifications", "Шторка уведомлений", "Пардачаи огоҳиҳо"),
    "search" to tr("App search", "Поиск приложений", "Ҷустуҷӯи барномаҳо"),
    "screenSearch" to ScreenSearch.label(this),
    "settings" to tr("Launcher settings", "Настройки лаунчера", "Танзимоти лаунчер"),
)
