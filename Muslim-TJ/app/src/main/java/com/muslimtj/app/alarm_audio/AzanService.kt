package com.muslimtj.app.alarm_audio

import com.muslimtj.app.diagnostics.Diagnostics
import android.app.*
import android.content.*
import android.hardware.*
import android.media.*
import android.net.Uri
import android.os.*
import android.view.WindowManager
import com.muslimtj.app.R
import com.muslimtj.app.core.*
import com.muslimtj.app.prayer_engine.Prayer
import org.json.JSONArray

internal fun shouldShowFullScreen(
    preview: Boolean,
    fullScreenAllowed: Boolean,
    globalEnabled: Boolean,
    prayerOverride: String = ""
): Boolean {
    if (preview || !fullScreenAllowed) return false
    return when (prayerOverride) {
        "on" -> true
        "off" -> false
        else -> globalEnabled
    }
}

class AzanService : Service(), SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var sensorManager: SensorManager? = null
    private var seenScreenUp = false
    private val maximumRun = Runnable { advance() }
    private val queue = mutableListOf<Intent>()
    private var testing = false
    companion object {
        var activeId: String? = null
            private set
        var closeScreen: (() -> Unit)? = null
        private var service: AzanService? = null
        fun stop(id: String?) {
            if (id != null && id == activeId) service?.advance()
        }
    }

    private fun advance() {
        cancelPlayback()
        activeId = null
        closeScreen?.invoke()
        if (queue.isEmpty()) stopSelf() else begin(queue.removeAt(0))
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        val event = PrayerAlarms.event(intent)
        val preview = intent.getBooleanExtra("preview", false)
        if (activeId != null && !testing) {
            if (!preview && event.id != activeId && queue.none { it.data == intent.data }) {
                if (event.id.startsWith("azan_")) queue.add(0, intent) else queue.add(intent)
            }
            return START_NOT_STICKY
        }
        return begin(intent)
    }

    private fun begin(intent: Intent): Int {
        cancelPlayback()
        if (testing) closeScreen?.invoke()
        service = this
        val event = PrayerAlarms.event(intent)
        activeId = event.id
        testing = intent.getBooleanExtra("preview", false)
        val stop = action("stop", event)
        val later = action("later", event)
        val screen = PendingIntent.getActivity(this, 0, Intent(this, AzanActivity::class.java)
            .setData(intent.data).putExtras(intent).putExtra("originalId", event.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val channel = PrayerAlarms.channel(this, "alarm", tr("Azan and alarms", "Азан и будильники", "Азон ва зангҳо"), NotificationManager.IMPORTANCE_HIGH)
        val preview = intent.getBooleanExtra("preview", false)
        Diagnostics.event("Azan", "Started prayer=${event.prayer} preview=$preview", event.id)
        val fullScreenAllowed = Build.VERSION.SDK_INT < 34 || getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        val isWake = event.id.removePrefix("snooze_").startsWith("wake")
        val prayerOverride = if (isWake || event.prayer == null) "" else Store.text("fullScreenMode_${event.prayer}", "")
        val showFullScreen = shouldShowFullScreen(preview, fullScreenAllowed, Store.bool("fullScreen", true), prayerOverride)
        val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(event.label).setContentText(tr("Prayer alarm", "Оповещение о намазе", "Огоҳии намоз"))
            .setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setContentIntent(screen)
            .addAction(Notification.Action.Builder(null, tr("Stop", "Остановить", "Боздоштан"), stop).build())
            .apply { if (!preview) addAction(Notification.Action.Builder(null, tr("Snooze", "Отложить", "Мавқуф гузоштан"), later).build()) }
            .apply { if (showFullScreen) setFullScreenIntent(screen, true) }
            .build()
        startForeground(PrayerAlarms.RING_ID, notification)
        handler.postDelayed(maximumRun, 7 * 60 * 1000L)
        if (Store.bool("flipStop")) {
            seenScreenUp = false
            sensorManager = getSystemService(SensorManager::class.java)
            sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        val sample = intent.getIntExtra("sample", 0)
        if (preview && sample != 0) {
            if (!media(PrayerSounds.uri(this, sample), .7f) { advance() }) advance()
            return START_NOT_STICKY
        }
        val mode = if (isWake) Store.text("wakeMode", "signal") else Store.text("azan_${event.prayer}", "signal")
        val audio = getSystemService(AudioManager::class.java)
        if (preview && mode != "vibrate" && audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0)
            android.widget.Toast.makeText(this, tr("Android alarm volume is zero", "Громкость будильника Android равна нулю",
                "Баландии занги Android сифр аст"), android.widget.Toast.LENGTH_LONG).show()
        if (mode != "vibrate" && !Store.bool("allowSilent") &&
            audio.ringerMode != AudioManager.RINGER_MODE_NORMAL && !Silence.mutedByApp(audio)) {
            if (preview) android.widget.Toast.makeText(this, tr("Silent mode: vibration only",
                "Беззвучный режим. Сработает только вибрация", "Ҳолати хомӯш. Танҳо ларзиш"), android.widget.Toast.LENGTH_LONG).show()
            vibrate(isWake)
            return START_NOT_STICKY
        }
        val volume = Store.int(if (isWake) "wakeVolume" else "azanVolume", 7).coerceIn(1, 10) / 10f
        val key = if (isWake) "wakeFiles" else "files_${event.prayer}"
        when (mode) {
            "vibrate" -> vibrate(true)
            "takbir", "azan" -> playAzan(event, mode == "takbir", volume)
            "custom" -> {
                val files = runCatching { JSONArray(Store.text(key, "[]")) }.getOrDefault(JSONArray())
                val index = if (Store.bool("randomAzan") && files.length() > 0) (0 until files.length()).random() else 0
                val uri = files.optString(index)
                fun fallback() {
                    PrayerAlarms.notifyEvent(this, event, tr("Audio file unavailable. Playing the built-in signal.",
                        "Аудиофайл недоступен. Воспроизводится встроенный сигнал.", "Сабт дастнорас аст. Сигнали дохилӣ садо медиҳад."))
                    signal(event.prayer, volume) { advance() }
                }
                if (uri.isEmpty() || !media(Uri.parse(uri), volume, failure = ::fallback) {
                        end(event, !isWake, volume)
                    }) fallback()
            }
            "quiet", "none" -> { PrayerAlarms.notifyEvent(this, event); advance() }
            else -> signal(event.prayer, volume) { end(event, false, volume) }
        }
        return START_NOT_STICKY
    }

    private fun signal(prayer: Prayer?, volume: Float, finish: () -> Unit) {
        val resource = if (prayer == Prayer.FAJR) R.raw.fajr_notify else R.raw.notification
        if (!media(Uri.parse("android.resource://$packageName/$resource"), volume, finish = finish)) {
            vibrate(false)
        }
    }

    private fun media(uri: Uri, volume: Float, cutoff: Long = 0, failure: () -> Unit = { vibrate(false) }, finish: () -> Unit): Boolean {
        player?.release()
        player = null
        var candidate: MediaPlayer? = null
        return try {
            val media = MediaPlayer()
            candidate = media
            media.setAudioAttributes(attributes())
            media.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            media.setDataSource(applicationContext, uri)
            val fade = Store.bool("fade")
            val initial = if (fade) volume * 0.15f else volume
            media.setVolume(initial, initial)
            media.setOnCompletionListener { if (player === media) finish() }
            media.setOnErrorListener { _, what, extra ->
                Diagnostics.event("Azan", "Media playback error what=$what extra=$extra")
                if (player === media) failure()
                true
            }
            media.setOnPreparedListener {
                if (player !== media) return@setOnPreparedListener
                try { it.start() } catch (_: IllegalStateException) {
                    failure()
                    return@setOnPreparedListener
                }
                if (cutoff > 0) handler.postDelayed({ if (player === media) finish() }, cutoff)
                if (fade) {
                    for (step in 1..12) handler.postDelayed({
                        if (player === media) {
                            val level = volume * (0.15f + 0.85f * step / 12)
                            runCatching { media.setVolume(level, level) }
                        }
                    }, 600L * step)
                }
            }
            player = media
            media.prepareAsync()
            true
        } catch (failure: Exception) {
            Diagnostics.failure("Azan", failure)
            candidate?.release()
            player = null
            false
        }
    }

    private fun attributes() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private fun playAzan(event: Event, takbir: Boolean, volume: Float) {
        val defaultSound = if (event.prayer == Prayer.FAJR) "fajr" else "azan"
        val selected = if (takbir) "azan" else Store.text("mainSound_${event.prayer}", defaultSound)
        val resource = PrayerSounds.builtIn[selected] ?: PrayerSounds.builtIn.getValue(defaultSound)
        fun fallback() = signal(event.prayer, volume) { advance() }
        if (!media(PrayerSounds.uri(this, resource), volume, if (takbir) 11_500 else 0, ::fallback) {
                end(event, !takbir, volume)
            }) fallback()
    }

    private fun end(event: Event, azan: Boolean, volume: Float) {
        val playDua = azan && Store.bool("dua") && event.prayer != null
        if (!playDua || !media(Uri.parse("android.resource://$packageName/${R.raw.after_azan}"), volume, failure = ::advance) { advance() }) {
            advance()
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(repeat: Boolean) {
        vibrator = getSystemService(Vibrator::class.java)
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 450, 300, 550), if (repeat) 0 else -1))
        if (!repeat) handler.postDelayed(maximumRun, 1700)
    }

    fun action(name: String, event: Event): PendingIntent {
        val intent = PrayerAlarms.intent(this, event.copy(id = "${name}_${event.id}", action = name))
            .putExtra("originalId", event.id)
        return PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onSensorChanged(event: SensorEvent) {
        if (event.values[2] > 6f) seenScreenUp = true
        if (seenScreenUp && event.values[2] < -8f) advance()
    }

    private fun cancelPlayback() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        vibrator?.cancel()
        sensorManager?.unregisterListener(this)
    }

    override fun onDestroy() {
        cancelPlayback()
        if (service === this) {
            service = null
            activeId = null
            closeScreen?.invoke()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}

class AzanActivity : BaseActivity() {
    private val close: () -> Unit = { finish() }
    override fun onDestroy() {
        if (AzanService.closeScreen === close) AzanService.closeScreen = null
        super.onDestroy()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        val event = PrayerAlarms.event(intent)
        if (AzanService.activeId != event.id) { finish(); return }
        AzanService.closeScreen?.invoke()
        AzanService.closeScreen = close
        val body = screen(event.label.ifBlank { tr("Prayer alarm", "Оповещение о намазе", "Огоҳии намоз") })
        body.button(tr("Stop", "Остановить", "Боздоштан")) {
            AzanService.stop(event.id)
            finish()
        }
        if (!intent.getBooleanExtra("preview", false)) body.button(tr("Snooze", "Отложить", "Мавқуф гузоштан")) {
            if (event.id != AzanService.activeId) return@button
            PrayerAlarms.snooze(this, event.copy(id = intent.getStringExtra("originalId") ?: event.id))
            AzanService.stop(event.id)
            finish()
        }
    }
}
