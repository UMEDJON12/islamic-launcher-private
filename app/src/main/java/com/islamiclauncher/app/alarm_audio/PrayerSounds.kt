package com.islamiclauncher.app.alarm_audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import com.islamiclauncher.app.R
import com.islamiclauncher.app.core.Store
import com.islamiclauncher.app.core.tr
import java.security.MessageDigest

object PrayerSounds {
    fun uri(context: Context, resource: Int): Uri = Uri.parse("android.resource://${context.packageName}/$resource")

    val builtIn = linkedMapOf(
        "azan" to R.raw.azan, "fajr" to R.raw.fajr_notify, "dua" to R.raw.after_azan,
        "iqama" to R.raw.iqama, "morning" to R.raw.morning, "evening" to R.raw.evening,
        "notification" to R.raw.notification, "switch" to R.raw.silent_switch, "silence" to R.raw.silent_voice
    )

    fun choices(context: Context) = listOf(
        "azan" to context.tr("Azan", "Азан", "Азон"),
        "fajr" to context.tr("Fajr alert", "Оповещение Фаджра", "Огоҳии Бомдод"),
        "dua" to context.tr("Dua after azan", "Дуа после азана", "Дуо пас аз азон"),
        "iqama" to context.tr("Iqamah", "Икамат", "Иқомат"),
        "morning" to context.tr("Morning dhikr", "Утренние зикры", "Зикрҳои саҳар"),
        "evening" to context.tr("Evening dhikr", "Вечерние зикры", "Зикрҳои шом"),
        "notification" to context.tr("Notification", "Уведомление", "Огоҳӣ"),
        "switch" to context.tr("Silence switch", "Переключение авто-тишины", "Гузариши хомӯшӣ"),
        "silence" to context.tr("Silence", "Без звука", "Бе садо")
    )
    fun name(context: Context, key: String) = choices(context).firstOrNull { it.first == key }?.second ?: ""

    fun eventSound(event: Event): String? = when {
        event.action == "quiet" || event.id.startsWith("azan_") && event.action == "notice" -> null
        event.id.startsWith("before_") -> Store.text("beforeSound_${event.prayer}", "notification")
        event.id.startsWith("after_") -> Store.text("iqamaSound_${event.prayer}", "iqama")
        event.id == "dhikrMorning" -> "morning"
        event.id == "dhikrEvening" -> "evening"
        else -> "notification"
    }

    fun channelKey(sound: String) = MessageDigest.getInstance("SHA-256").digest(sound.toByteArray())
        .take(9).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun playSwitch(context: Context) {
        val app = context.applicationContext
        var player: MediaPlayer? = null
        try {
            player = MediaPlayer.create(app, R.raw.silent_switch,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(), 0) ?: return
            player.setOnCompletionListener { it.release() }
            player.setOnErrorListener { mp, _, _ -> mp.release(); true }
            player.setVolume(.35f, .35f)
            player.start()
        } catch (_: Exception) { player?.release() }
    }
}
