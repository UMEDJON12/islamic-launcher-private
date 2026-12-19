package com.islamiclauncher.app.core

import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.provider.Settings

internal const val HOME_ROLE_REQUEST = 3200

@Suppress("DEPRECATION")
internal fun BaseActivity.requestHomeRole() {
    val brands = listOf(Build.MANUFACTURER, Build.BRAND)
    val useSettings = brands.any { brand ->
        listOf("xiaomi", "poco", "redmi").any { brand.contains(it, ignoreCase = true) }
    }
    if (!useSettings && Build.VERSION.SDK_INT >= 29) {
        val launched = runCatching {
            val role = getSystemService(RoleManager::class.java)
            if (role != null && role.isRoleAvailable(RoleManager.ROLE_HOME) && !role.isRoleHeld(RoleManager.ROLE_HOME)) {
                startActivityForResult(role.createRequestRoleIntent(RoleManager.ROLE_HOME), HOME_ROLE_REQUEST)
                true
            } else false
        }.getOrDefault(false)
        if (launched) return
    }
    openHomeChoice()
}

internal fun BaseActivity.finishHomeRoleRequest(request: Int, result: Int): Boolean {
    if (request != HOME_ROLE_REQUEST) return false
    val granted = Build.VERSION.SDK_INT >= 29 && runCatching {
        getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_HOME) == true
    }.getOrDefault(false)
    if (result != Activity.RESULT_OK || !granted) openHomeChoice()
    return true
}

private fun BaseActivity.openHomeChoice() {
    val opened = listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).any { action ->
        runCatching { startActivity(Intent(action)) }.isSuccess
    }
    if (!opened) message(tr("Open Default apps in Android settings to choose a home app.",
        "Откройте «Приложения по умолчанию» в настройках Android и выберите рабочий стол.",
        "Дар танзимоти Android «Барномаҳои пешфарз»-ро кушоед ва мизи кориро интихоб кунед."))
}
