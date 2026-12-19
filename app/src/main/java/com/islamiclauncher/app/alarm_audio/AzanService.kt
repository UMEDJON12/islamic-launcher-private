package com.islamiclauncher.app.alarm_audio

import com.islamiclauncher.app.diagnostics.Diagnostics
import android.app.*
import android.content.*
import android.hardware.*
import android.media.*
import android.net.Uri
import android.os.*
import android.view.WindowManager
import com.islamiclauncher.app.R
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.prayer_engine.Prayer
import org.json.JSONArray

class AzanService : Service(), SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var sensorManager: SensorManager? = null
    private var seenScreenUp = false
    private val maximumRun = Runnable { stopSelf() }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        cancelPlayback()
        val event = PrayerAlarms.event(intent)
        val stop = action("stop", event)
        val later = action("later", event)
        val screen = PendingIntent.getActivity(this, 0, Intent(this, AzanActivity::class.java)
            .setData(intent.data).putExtras(intent).putExtra("originalId", event.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val channel = PrayerAlarms.channel(this, "alarm", tr("Azan and alarms", "Азан и будильники", "Азон ва зангҳо"), NotificationManager.IMPORTANCE_HIGH)
        val preview = intent.getBooleanExtra("preview", false)
        Diagnostics.event("Azan", "Started prayer=${event.prayer} preview=$preview", event.id)
        val fullScreenAllowed = Build.VERSION.SDK_INT < 34 || getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(event.label).setContentText(tr("Prayer alarm", "Оповещение о намазе", "Огоҳии намоз"))
            .setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setContentIntent(screen)
            .addAction(Notification.Action.Builder(null, tr("Stop", "Остановить", "Боздоштан"), stop).build())
            .addAction(Notification.Action.Builder(null, tr("Snooze", "Отложить", "Мавқуф гузоштан"), later).build())
            .apply { if (!preview && fullScreenAllowed && Store.bool("fullScreen", true)) setFullScreenIntent(screen, true) }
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
        if (!preview && !Store.bool("allowSilent") && getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            vibrate(false)
            return START_NOT_STICKY
        }
        val isWake = event.id.removePrefix("snooze_").startsWith("wake")
        val sample = intent.getIntExtra("sample", 0)
        if (preview && sample != 0) {
            if (!media(PrayerSounds.uri(this, sample), .7f) { stopSelf() }) stopSelf()
            return START_NOT_STICKY
        }
        val mode = if (isWake) Store.text("wakeMode", "signal") else Store.text("azan_${event.prayer}", "signal")
        val volume = Store.int(if (isWake) "wakeVolume" else "azanVolume", 7).coerceIn(1, 10) / 10f
        val key = if (isWake) "wakeFiles" else "files_${event.prayer}"
        when (mode) {
            "vibrate" -> vibrate(true)
            "takbir", "azan" -> playAzan(event, mode == "takbir", volume)
            "custom" -> {
                val files = runCatching { JSONArray(Store.text(key, "[]")) }.getOrDefault(JSONArray())
                val index = if (Store.bool("randomAzan") && files.length() > 0) (0 until files.length()).random() else 0
                val uri = files.optString(index)
                if (uri.isEmpty() || !media(Uri.parse(uri), volume) { end(event, true, volume) }) {
                    PrayerAlarms.notifyEvent(this, event, tr("Audio file unavailable. Playing the built-in signal.",
                        "Аудиофайл недоступен. Воспроизводится встроенный сигнал.", "Сабт дастнорас аст. Сигнали дохилӣ садо медиҳад."))
                    signal(event.prayer, volume) { end(event, false, volume) }
                }
            }
            "quiet", "none" -> { PrayerAlarms.notifyEvent(this, event); stopSelf() }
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

    private fun media(uri: Uri, volume: Float, cutoff: Long = 0, finish: () -> Unit): Boolean {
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
            media.setOnCompletionListener { finish() }
            media.setOnErrorListener { _, what, extra ->
                Diagnostics.event("Azan", "Media playback error what=$what extra=$extra")
                vibrate(false)
                true
            }
            media.setOnPreparedListener {
                it.start()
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
        val fallback = if (event.prayer == Prayer.FAJR) "fajr" else "azan"
        val selected = if (takbir) "azan" else Store.text("mainSound_${event.prayer}", fallback)
        val resource = PrayerSounds.builtIn[selected] ?: PrayerSounds.builtIn.getValue(fallback)
        if (!media(PrayerSounds.uri(this, resource), volume, if (takbir) 11_500 else 0) { end(event, !takbir, volume) }) {
            signal(event.prayer, volume) { end(event, false, volume) }
        }
    }

    private fun end(event: Event, azan: Boolean, volume: Float) {
        val playDua = azan && Store.bool("dua") && event.prayer != null
        if (!playDua || !media(Uri.parse("android.resource://$packageName/${R.raw.after_azan}"), volume) { stopSelf() }) {
            stopSelf()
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
        if (seenScreenUp && event.values[2] < -8f) stopSelf()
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
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}

class AzanActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        val event = PrayerAlarms.event(intent)
        val body = screen(event.label.ifBlank { tr("Prayer alarm", "Оповещение о намазе", "Огоҳии намоз") })
        body.button(tr("Stop", "Остановить", "Боздоштан")) {
            stopService(Intent(this, AzanService::class.java))
            finish()
        }
        body.button(tr("Snooze", "Отложить", "Мавқуф гузоштан")) {
            PrayerAlarms.snooze(this, event.copy(id = intent.getStringExtra("originalId") ?: event.id))
            stopService(Intent(this, AzanService::class.java))
            finish()
        }
    }
}
