package com.tjlauncher.app.settings_backup

import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.os.*
import com.tjlauncher.app.core.*

class OnboardingActivity : BaseActivity() {
    private var step = 0
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        showing.set(true)
        step = state?.getInt("step",0) ?: 0
        render()
    }
    override fun onResume() { super.onResume(); if (step == 1) render() }
    override fun onSaveInstanceState(state: Bundle) { state.putInt("step",step); super.onSaveInstanceState(state) }

    private fun render() {
        val title = tr("Setup wizard", "Мастер настройки", "Роҳнамои танзим")
        val names = listOf(tr("Language","Язык","Забон"), tr("Default launcher","Лаунчер по умолчанию","Лаунчери пешфарз"))
        val body = screen(title) { if (step == 0) finishSetup() else { step--; render() } }
        body.heading(tr("Step ${step+1} of 2 · ${names[step]}","Шаг ${step+1} из 2 · ${names[step]}","Қадами ${step+1} аз 2 · ${names[step]}"))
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
            1 -> body.button(tr("Set as default launcher","Установить лаунчером по умолчанию","Лаунчери пешфарз кардан")) {
                requestHomeRole()
            }
        }
        if (step == 1) body.button(tr("Finish","Готово","Анҷом")) { finishSetup() }
        body.button(tr("Skip setup","Пропустить","Гузаштан")) { finishSetup() }
    }
    private fun finishSetup() {
        Store.change("onboarded" to true)
        finish()
    }
    @Deprecated("Framework result API")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request,result,data)
        if (finishHomeRoleRequest(request, result)) return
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
            if (Store.bool("onboarded") || !showing.compareAndSet(false,true)) return
            try {
                context.startActivity(Intent(context,OnboardingActivity::class.java))
            } catch (failure: RuntimeException) {
                showing.set(false)
                throw failure
            }
        }
    }
}
