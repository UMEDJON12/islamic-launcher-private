package com.tjlauncher.app.launcher

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.settings_backup.SettingsActivity

/** System actions must run over the current app without bringing Home to the front. */
internal fun Activity.systemGesture(action: String) {
    val service = LauncherAccessibility.connected
    when (action) {
        "screenSearch" -> return ScreenSearch.launch(this)
        "notifications", "quick" -> {
            val global = if (action == "quick") AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                else AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            if (service?.performGlobalAction(global) == true) return
        }
        "lock" -> {
            if (Build.VERSION.SDK_INT >= 28 &&
                service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true) return
            val admin = getSystemService(DevicePolicyManager::class.java)
            if (admin.isAdminActive(ComponentName(this, LockAdmin::class.java))) {
                admin.lockNow()
                return
            }
        }
        else -> return
    }
    startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("page", "permissions"))
}

class AssistActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        try {
            if (intent.action != Intent.ACTION_ASSIST || state != null) return
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            val action = Store.text("gesture_assist")
            when {
                action.isEmpty() -> startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("page", "gestures"))
                action in listOf("drawer", "search") || action.startsWith("app:") ->
                    startActivity(Intent(this, HomeActivity::class.java).setAction(OPEN_ASSIST)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                else -> systemGesture(action)
            }
        } finally {
            finish()
        }
    }

    companion object {
        const val OPEN_ASSIST = "com.tjlauncher.app.OPEN_ASSIST"
    }
}
