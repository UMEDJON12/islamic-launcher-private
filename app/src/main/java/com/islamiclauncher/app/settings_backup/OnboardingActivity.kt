package com.islamiclauncher.app.settings_backup

import android.Manifest
import android.app.LocaleManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import com.islamiclauncher.app.alarm_audio.PrayerAlarms
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.prayer_engine.Method
import org.json.JSONObject
import java.util.UUID

class OnboardingActivity : BaseActivity() {
    private var step = 0
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        showing.set(true)
        step = state?.getInt("step",0) ?: 0
        render()
    }
    override fun onResume() { super.onResume(); if (step in 3..4) render() }
    override fun onSaveInstanceState(state: Bundle) { state.putInt("step",step); super.onSaveInstanceState(state) }

    private fun render() {
        val title = tr("Setup wizard", "Мастер настройки", "Роҳнамои танзим")
        val names = listOf(tr("Language","Язык","Забон"), tr("City","Город","Шаҳр"),
            tr("Calculation method","Метод расчёта","Равиши ҳисоб"), tr("Prayer permissions","Разрешения для азанов","Иҷозатҳои азон"), tr("Default launcher","Лаунчер по умолчанию","Лаунчери пешфарз"))
        val body = screen(title) { if (step == 0) finishSetup() else { step--; render() } }
        body.heading(tr("Step ${step+1} of 5 · ${names[step]}","Шаг ${step+1} из 5 · ${names[step]}","Қадами ${step+1} аз 5 · ${names[step]}"))
        when(step) {
            0 -> listOf("" to tr("System","Системный","Системавӣ"),"ru" to "Русский","tg" to "Тоҷикӣ","en" to "English").forEach { (tag,label) ->
                body.button(label) {
                    step = 1
                    Store.change("language" to tag)
                    if (Build.VERSION.SDK_INT >= 33) {
                        val locales = getSystemService(LocaleManager::class.java)
                        val requested = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
                        if (locales.applicationLocales != requested) locales.applicationLocales = requested else render()
                    } else recreate()
                }.apply { isSelected = Store.text("language") == tag }
            }
            1 -> {
                Store.place()?.let { body.note(it.label) }
                body.button(tr("Search the offline atlas","Найти город офлайн","Ҷустуҷӯи офлайнии шаҳр")) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(this,CityPickerActivity::class.java),101)
                }
                body.button(tr("Country → City","Страна → Город","Кишвар → Шаҳр")) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(this,CityPickerActivity::class.java).putExtra("browse",true),101)
                }
                body.button(tr("GPS and coordinates","GPS и ручные координаты","GPS ва координатҳои дастӣ")) {
                    startActivity(Intent(this,SettingsActivity::class.java).putExtra("page","locations"))
                }
            }
            2 -> {
                val current = Store.options().method
                body.button(methodName(current)) {
                    choose(names[step],Method.entries.map { methodName(it) },current.ordinal) { index ->
                        Store.change("method" to Method.entries[index].name)
                        render()
                    }
                }
            }
            3 -> {
                val notifications = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
                val exact = PrayerAlarms.isExact(this)
                body.note(tr("Exact alarms let azan and prayer reminders run at the scheduled time.",
                    "Разрешение на точные будильники нужно для азана и напоминаний по расписанию.",
                    "Иҷозати зангҳои дақиқ барои азон ва ёдраскунии сари вақт лозим аст."))
                body.button(tr("Notifications","Уведомления","Огоҳиҳо") + status(notifications)) {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),102)
                    else openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
                }
                body.button(tr("Exact alarms","Точные будильники","Зангҳои дақиқ") + status(exact)) {
                    if (Build.VERSION.SDK_INT >= 31) openSystem(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))
                }
                body.button(tr("More permission settings","Другие разрешения","Иҷозатҳои дигар")) {
                    startActivity(Intent(this,SettingsActivity::class.java).putExtra("page","permissions"))
                }
            }
            4 -> body.button(tr("Set as default launcher","Установить лаунчером по умолчанию","Лаунчери пешфарз кардан")) {
                requestHomeRole()
            }
        }
        if (step in 1..3) body.button(tr("Continue","Продолжить","Идома")) { step++; render() }
        if (step == 4) body.button(tr("Finish","Готово","Анҷом")) { finishSetup() }
        body.button(tr("Skip setup","Пропустить","Гузаштан")) { finishSetup() }
    }
    private fun status(value: Boolean) = if (value) tr(" · allowed"," · разрешено"," · иҷозат дода шуд")
        else tr(" · unavailable"," · требуется разрешение"," · иҷозат лозим")
    private fun finishSetup() {
        Store.change("onboarded" to true)
        val app = applicationContext
        Thread { PrayerAlarms.refresh(app) }.start()
        finish()
    }
    @Deprecated("Framework result API")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request,result,data)
        if (finishHomeRoleRequest(request, result)) return
        if (request != 101 || result != RESULT_OK) return
        val place = Store.decodePlace(JSONObject(data?.getStringExtra("place") ?: return))
        val id = UUID.randomUUID().toString()
        val record = Store.encodePlace(place).put("id",id)
        Store.write("locations",(Store.array("locations").objects()+record).jsonArray())
        Store.change("place" to Store.encodePlace(place),"placeId" to id,"locationAuto" to false)
        step = 2
        render()
    }

    @Deprecated("Framework result API")
    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, result: IntArray) {
        super.onRequestPermissionsResult(request,permissions,result)
        if (request == 102) render()
    }
    @Suppress("DEPRECATION")
    override fun onBackPressed() { if (step == 0) finishSetup() else { step--; render() } }

    override fun onDestroy() {
        if (!isChangingConfigurations) showing.set(false)
        super.onDestroy()
    }

    companion object {
        private val showing = java.util.concurrent.atomic.AtomicBoolean(false)

        fun begin(context: Context) {
            if (Store.bool("onboarded") || Store.place() != null || !showing.compareAndSet(false,true)) return
            try {
                context.startActivity(Intent(context,OnboardingActivity::class.java))
            } catch (failure: RuntimeException) {
                showing.set(false)
                throw failure
            }
        }
    }
}
