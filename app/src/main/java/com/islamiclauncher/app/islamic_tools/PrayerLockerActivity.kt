package com.islamiclauncher.app.islamic_tools

import android.app.KeyguardManager
import android.content.Intent
import android.os.*
import android.view.WindowManager
import android.widget.LinearLayout
import com.islamiclauncher.app.IslamicActivity
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.hijriMonth
import com.islamiclauncher.app.prayer_engine.PrayerEngine
import java.time.*
import java.time.temporal.ChronoField

class PrayerLockerActivity : BaseActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var body: LinearLayout
    private lateinit var textStatus: android.widget.TextView
    private val tick = object : Runnable {
        override fun run() {
            textStatus.text = lockerSummary(this@PrayerLockerActivity)
            handler.postDelayed(this, 30000)
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!Store.bool("showLocker") && !intent.getBooleanExtra("preview",false)) {
            finish()
            return
        }
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        body = screen(tr("Prayers on the lock screen", "Намазы на экране блокировки", "Намозҳо дар экрани қулф"),
            MosqueThemes.drawable(this,"locker",palette.background)) { finish() }
        textStatus = body.note(lockerSummary(this))
        body.button(tr("Open Islamic Center", "Открыть Исламский центр", "Кушодани Маркази исломӣ")) {
            val keyguard = getSystemService(KeyguardManager::class.java)
            if (keyguard.isKeyguardLocked) keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = openCenter()
            }) else openCenter()
        }
        body.button(tr("Close", "Закрыть", "Пӯшидан")) { finish() }
    }
    private fun openCenter() {
        startActivity(Intent(this, IslamicActivity::class.java))
        finish()
    }
    override fun onStart() { super.onStart(); if (::textStatus.isInitialized) handler.post(tick) }
    override fun onStop() { handler.removeCallbacks(tick); super.onStop() }

    companion object {
        fun lockerSummary(context: android.content.Context): String {
            val place = Store.place() ?: return context.tr("Select a city in the Islamic Center",
                "Выберите город в Исламском центре", "Дар Маркази исломӣ шаҳрро интихоб кунед")
            val now = Instant.now()
            val localDate = now.atZone(place.zone).toLocalDate()
            val options = Store.options()
            val recent = (-1L..0L).flatMap { shift -> PrayerEngine.schedule(localDate.plusDays(shift),place,options).times.entries }
                .filter { PrayerEngine.obligatory(it.key) && !it.value.toInstant().isAfter(now) }.maxByOrNull { it.value.toInstant() }
            val next = PrayerEngine.next(place,options,now)
            val date = runCatching { PrayerEngine.hijri(localDate,options.hijriOffset) }.getOrNull()
            return listOfNotNull(
                recent?.let { context.tr("Current", "Текущий", "Ҷорӣ") + " · " + context.prayerName(it.key) + " " + context.time(it.value) },
                next?.let { context.tr("Next", "Следующий", "Навбатӣ") + " · " + context.prayerName(it.first) + " " + context.time(it.second) +
                    " · " + context.duration(Duration.between(now,it.second.toInstant()).seconds) },
                date?.let { "${it.get(ChronoField.DAY_OF_MONTH)} ${context.hijriMonth(it.get(ChronoField.MONTH_OF_YEAR))} ${it.get(ChronoField.YEAR)}" }
            ).joinToString("\n")
        }
    }
}
