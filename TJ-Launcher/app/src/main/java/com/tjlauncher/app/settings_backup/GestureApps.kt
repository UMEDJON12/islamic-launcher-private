package com.tjlauncher.app.settings_backup

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.os.UserManager
import android.os.UserHandle
import java.util.Locale

/** Called only by the settings worker. Read assigned components before enumerating all apps. */
internal fun Context.installedActions(
    assigned: Set<String>,
    locale: Locale,
    resolved: (String, String) -> Unit
): List<GestureAction> {
    val users = getSystemService(UserManager::class.java)
    val api = getSystemService(LauncherApps::class.java)
    val profiles = users.userProfiles.associateBy { users.getSerialNumberForUser(it) }
    val profileLabel = when (locale.language) {
        "ru" -> "Профиль"
        "tg" -> "Профил"
        else -> "Profile"
    }
    fun label(name: String, user: UserHandle, serial: Long) =
        if (user == android.os.Process.myUserHandle()) name else "$name ($profileLabel $serial)"
    assigned.forEach { id ->
        val key = id.removePrefix("app:")
        val serial = key.substringBefore(':').toLongOrNull() ?: return@forEach
        val user = profiles[serial] ?: return@forEach
        val component = ComponentName.unflattenFromString(key.substringAfter(':')) ?: return@forEach
        val name = runCatching {
            api.getActivityList(component.packageName, user).firstOrNull { it.componentName == component }
                ?.label?.toString()
        }.getOrNull()
        if (!name.isNullOrBlank()) resolved(id, label(name, user, serial))
    }

    val apps = profiles.flatMap { (serial, user) ->
        if (Thread.currentThread().isInterrupted) return emptyList()
        runCatching { api.getActivityList(null, user) }.getOrNull().orEmpty().mapNotNull { info ->
            val component = info.componentName
            if (component.packageName == packageName) return@mapNotNull null
            val name = runCatching { info.label.toString() }.getOrNull()
            "app:$serial:${component.flattenToShortString()}" to
                label(name?.takeIf { it.isNotBlank() } ?: component.packageName, user, serial)
        }
    }
    return sortedGestureApps(apps, locale)
}
