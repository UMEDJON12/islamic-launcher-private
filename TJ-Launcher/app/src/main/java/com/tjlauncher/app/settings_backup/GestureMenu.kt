package com.tjlauncher.app.settings_backup

import java.text.Collator
import java.util.Locale

internal typealias GestureAction = Pair<String, String>

internal class GestureMenu(
    private val actions: List<GestureAction>,
    openApp: String,
    current: String,
    appName: String?
) {
    private val isApp = current.startsWith("app:")
    val selected = if (isApp) actions.size else actions.indexOfFirst { it.first == current }.coerceAtLeast(0)
    val value = if (isApp) appName ?: openApp else actions[selected].second
    val options = actions.map { it.second } + if (isApp && appName != null) "$openApp ($appName)" else openApp

    // The last item opens the app picker. It is never persisted as an action.
    fun actionAt(index: Int): String? = actions.getOrNull(index)?.first
}

internal class GestureAppPicker(private val apps: List<GestureAction>, current: String) {
    val options = apps.map { it.second }
    val selected = apps.indexOfFirst { it.first == current }
    fun actionAt(index: Int) = apps[index].first
}

internal fun sortedGestureApps(apps: List<GestureAction>, locale: Locale): List<GestureAction> {
    val order = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
    return apps.distinctBy { it.first }.sortedWith { a, b -> order.compare(a.second, b.second) }
}
