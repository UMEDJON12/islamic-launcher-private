package com.tjlauncher.app.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.core.tr
import com.tjlauncher.app.diagnostics.Diagnostics
import org.lsposed.hiddenapibypass.HiddenApiBypass

internal object ScreenSearch {
    private const val google = "com.google.android.googlequicksearchbox"

    fun label(context: Context) = context.tr("Circle to Search", "Обвести и найти", "Давр кашида ҷустуҷӯ кардан")

    @SuppressLint("PrivateApi")
    private fun triggerCircleToSearch(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val triggered = runCatching {
            val bundle = Bundle().apply {
                putLong("invocation_time_ms", SystemClock.elapsedRealtime())
                putInt("omni.entry_point", 1)
            }
            val iVimsClass = Class.forName("com.android.internal.app.IVoiceInteractionManagerService")
            val vis = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "voiceinteraction") as? IBinder ?: return false
            val vims = Class.forName("com.android.internal.app.IVoiceInteractionManagerService\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, vis) ?: return false
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                HiddenApiBypass.invoke(iVimsClass, vims, "showSessionFromSession", null, bundle, 7, "hyperOS_home")
            } else {
                HiddenApiBypass.invoke(iVimsClass, vims, "showSessionFromSession", null, bundle, 7)
            }
            result as? Boolean == true
        }.onFailure { error ->
            Diagnostics.failure("ScreenSearch", error)
        }.getOrDefault(false)
        if (triggered) {
            Diagnostics.event("ScreenSearch", "Circle to Search session triggered")
            hapticClick(context)
        }
        return triggered
    }

    private fun hapticClick(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        }
    }

    fun launch(context: Context) {
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) {
            notify(context, context.tr("Unlock the device to start search.", "Разблокируйте телефон для поиска.",
                "Барои ҷустуҷӯ қулфи дастгоҳро кушоед."))
            return
        }
        val googleInstalled = runCatching {
            context.packageManager.getApplicationInfo(google, 0).enabled
        }.getOrDefault(false)
        val assist = Intent(Intent.ACTION_ASSIST).addCategory(Intent.CATEGORY_DEFAULT)
        val default = runCatching {
            listOf("assistant", "voice_interaction_service").firstNotNullOfOrNull { setting ->
                Settings.Secure.getString(context.contentResolver, setting)?.let(ComponentName::unflattenFromString)?.packageName
            }
        }.getOrNull() ?: assist.resolveActivity(context.packageManager)?.packageName
        if (!googleInstalled || (default != google && default != context.packageName)) {
            notify(context, if (!googleInstalled) context.tr("The Google app is unavailable on this device.",
                "Приложение Google недоступно на этом устройстве.", "Барномаи Google дар ин дастгоҳ дастрас нест.")
            else context.tr("Select Google as the default digital assistant in Android settings.",
                "Выберите Google помощником по умолчанию в настройках Android.",
                "Дар танзимоти Android Google-ро ҳамчун ёвари пешфарз интихоб кунед."))
            return
        }
        // With TJ Launcher as assistant, only use Google's package-scoped fallback.
        if (default == google && triggerCircleToSearch(context)) return
        try {
            assist.setPackage(google)
            if (context !is Activity) assist.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(assist)
            Diagnostics.event("ScreenSearch", "Fallback Google Assist intent launched")
        } catch (error: Exception) {
            Diagnostics.failure("ScreenSearch", error)
            notify(context, context.tr(
                "Circle to Search is unavailable here. If supported, hold the system Home button or navigation handle.",
                "«Обвести и найти» здесь недоступно. Если функция поддерживается, удерживайте системную кнопку «Домой» или навигационную полоску.",
                "«Давр кашида ҷустуҷӯ кардан» дар ин ҷо дастрас нест. Агар дастгирӣ шавад, тугмаи хона ё лавҳаи паймоишро нигоҳ доред."))
        }
    }

    private fun notify(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}

class ScreenSearchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed) {
                ScreenSearch.launch(this)
                finish()
            }
        }, 240)
    }
}

class ScreenSearchTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            label = ScreenSearch.label(this@ScreenSearchTile)
            state = if (Store.bool("screenSearchTile", true)) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
            updateTile()
        }
    }

    override fun onClick() {
        if (!Store.bool("screenSearchTile", true)) return
        val intent = Intent(this, ScreenSearchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val start = Runnable {
            if (Build.VERSION.SDK_INT >= 34) {
                val pending = PendingIntent.getActivity(this, 141, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                startActivityAndCollapse(pending)
            } else collapseOnOlderAndroid(intent)
        }
        if (isLocked) unlockAndRun(start) else start.run()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun collapseOnOlderAndroid(intent: Intent) {
        if (Build.VERSION.SDK_INT < 34) startActivityAndCollapse(intent)
    }
}
