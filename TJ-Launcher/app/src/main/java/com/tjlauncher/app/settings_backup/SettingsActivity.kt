package com.tjlauncher.app.settings_backup

import android.Manifest
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager
import android.app.*
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.widget.*
import com.tjlauncher.app.*
import com.tjlauncher.app.core.*
import com.tjlauncher.app.launcher.LockAdmin
import com.tjlauncher.app.launcher.LauncherNotifications
import com.tjlauncher.app.diagnostics.Diagnostics
import com.tjlauncher.app.launcher.LauncherAccessibility
import com.tjlauncher.app.launcher.ScreenSearch
import com.tjlauncher.app.launcher.ScreenSearchTile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.*
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class SettingsActivity : BaseActivity() {
    private var page = ""
    private val history = ArrayList<String>()
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = state?.getString("page") ?: intent.getStringExtra("page").orEmpty()
        history.addAll(state?.getStringArrayList("history").orEmpty())
        render()
    }
    override fun onSaveInstanceState(state: Bundle) {
        state.putString("page", page)
        state.putStringArrayList("history", history)
        super.onSaveInstanceState(state)
    }
    override fun onResume() {
        super.onResume()
        LauncherNotifications.reconnectIfNeeded(this)
        if (page in listOf("permissions", "drawer", "accessibility")) render()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (history.isEmpty()) finish()
        else { page = history.removeAt(history.lastIndex); render() }
    }

    private fun route(value: String) {
        if (page == value) return
        history.add(page)
        page = value
        render()
    }
    private fun save(key: String, value: Any?) {
        Store.change(key to value)
    }

    private fun render() {
        val title = when (page) {
            "home" -> tr("Home screen", "Рабочий стол", "Мизи корӣ")
            "dock" -> tr("Dock", "Док-бар", "Лавҳаи поён")
            "drawer" -> tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо")
            "theme" -> tr("Appearance", "Оформление", "Намуди зоҳирӣ")
            "screenSearch" -> ScreenSearch.label(this)
            "diagnostics" -> tr("Diagnostics", "Диагностика", "Ташхис")
            "accessibility" -> tr("Accessibility", "Доступность", "Дастрасӣ")
            "gestures" -> tr("Gestures and app lock", "Жесты и блокировка приложений", "Имову ишора ва қулфи барномаҳо")
            "permissions" -> tr("Android permissions", "Разрешения Android", "Иҷозатҳои Android")
            "layoutProfiles" -> tr("Layout profiles","Профили разметки","Профилҳои тарҳ")
            "backup" -> tr("Backup and reset", "Резервная копия и сброс", "Нусхаи эҳтиётӣ ва барқарорӣ")
            else -> tr("Launcher settings", "Настройки лаунчера", "Танзимоти лаунчер")
        }
        val body = screen(title) { onBackPressed() }
        when (page) {
            "home" -> home(body)
            "dock" -> dock(body)
            "drawer" -> drawer(body)
            "theme" -> appearance(body)
            "gestures" -> gestures(body)
            "diagnostics" -> diagnostics(body)
            "accessibility" -> accessibility(body)
            "screenSearch" -> screenSearch(body)
            "permissions" -> permissions(body)
            "layoutProfiles" -> layoutProfiles(body)
            "backup" -> backup(body)
            else -> main(body)
        }
    }

    private fun main(body: LinearLayout) = with(body) {
        fun section(label: String, icon: Int): LinearLayout {
            addView(text(label, 19f, true).apply {
                val mark = getDrawable(icon)?.mutate()
                mark?.setTint(palette.accent)
                setCompoundDrawablesRelativeWithIntrinsicBounds(mark, null, null, null)
                compoundDrawablePadding = dp(8)
            })
            val group = column().apply {
                background = card()
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            addView(group, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            return group
        }
        fun LinearLayout.item(page: String, icon: Int, label: String) {
            iconRow(icon, label) { route(page) }.background = ripple()
        }
        val launcher = section(tr("Launcher", "Лаунчер", "Лаунчер"), R.drawable.ui_home)
        launcher.iconRow(R.drawable.ui_home, tr("Choose the default launcher", "Выбрать лаунчер по умолчанию",
            "Интихоби лаунчери пешфарз")) { requestHomeRole() }.background = ripple()
        launcher.item("home", R.drawable.ui_home, tr("Home screen", "Рабочий стол", "Мизи корӣ"))
        launcher.item("dock", R.drawable.ui_up, tr("Dock", "Док-бар", "Лавҳаи поён"))
        launcher.item("drawer", R.drawable.ui_alphabet, tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо"))
        launcher.item("theme", R.drawable.ui_moon, tr("Theme, icons and text", "Тема, значки и текст", "Мавзуъ, нишонаҳо ва матн"))
        launcher.item("gestures", R.drawable.ui_settings, tr("Gestures and app lock", "Жесты и блокировка приложений", "Имову ишора ва қулфи барномаҳо"))
        launcher.item("screenSearch", R.drawable.ui_screen_search, ScreenSearch.label(this@SettingsActivity))

        val system = section(tr("System", "Система", "Система"), R.drawable.ui_settings)
        system.item("accessibility", R.drawable.ui_book, tr("Accessibility", "Доступность", "Дастрасӣ"))
        system.iconRow(R.drawable.ui_next, tr("App updates", "Обновления приложения", "Навсозии барнома")) {
            startActivity(Intent(this@SettingsActivity, com.tjlauncher.app.updates.UpdatesActivity::class.java))
        }.background = ripple()
        system.item("diagnostics", R.drawable.ui_settings, tr("Diagnostics", "Диагностика", "Ташхис"))
        system.item("permissions", R.drawable.ui_settings, tr("Android permissions", "Разрешения Android", "Иҷозатҳои Android"))
        system.item("backup", R.drawable.ui_book, tr("Backup and reset", "Резервная копия и сброс", "Нусхаи эҳтиётӣ ва барқарорӣ"))
        system.iconRow(R.drawable.ui_next, tr("Run setup wizard", "Мастер настройки", "Роҳнамои танзим")) {
            startActivity(Intent(this@SettingsActivity, OnboardingActivity::class.java))
        }.background = ripple()
        val langs = listOf("" to tr("System", "Системный", "Забони система"), "ru" to "Русский", "tg" to "Тоҷикӣ", "en" to "English")
        system.choice(tr("Language", "Язык", "Забон"), "language", langs, "") { value ->
            if (Build.VERSION.SDK_INT >= 33) getSystemService(LocaleManager::class.java).applicationLocales =
                if (value.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(value)
            recreate()
        }
    }

    private fun screenSearch(body: LinearLayout) = with(body) {
        note(tr("Triggers Circle to Search on supported devices with Google set as the default assistant (falls back to Google Assistant otherwise). Disable battery restrictions for the Google app for faster response.",
            "Запускает системное «Обвести и найти» на поддерживаемых устройствах, если Google выбран помощником по умолчанию (иначе открывает Google-помощника). Для быстрого отклика отключите ограничения батареи для приложения Google.",
            "Дар дастгоҳҳои дастгиришаванда «Давр кашида ҷустуҷӯ кардан»-ро мекушояд, агар Google ёвари пешфарз бошад (дар акси ҳол ёвари Google кушода мешавад). Барои кори зуд маҳдудияти батареяи Google-ро хомӯш кунед."))
        setting(tr("Quick Settings tile", "Плитка быстрых настроек", "Сафҳаи танзимоти зуд"), "screenSearchTile", true)
        if (Build.VERSION.SDK_INT >= 33) button(tr("Add tile", "Добавить плитку", "Илова кардани сафҳа")) {
            getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                ComponentName(this@SettingsActivity, ScreenSearchTile::class.java), ScreenSearch.label(this@SettingsActivity),
                android.graphics.drawable.Icon.createWithResource(this@SettingsActivity, R.drawable.ui_screen_search),
                mainExecutor) { result ->
                if (result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED &&
                    result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED &&
                    result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                    message(tr("Open Quick Settings editing to add the tile.",
                        "Добавьте плитку через редактирование быстрых настроек.",
                        "Сафҳаро аз таҳрири танзимоти зуд илова кунед."))
                }
            }
        }
        fun serviceOption(label: String, key: String) {
            toggle(label, Store.bool(key)) { value ->
                save(key, value)
                LauncherAccessibility.connected?.updateSearchMethods()
                if (value && LauncherAccessibility.connected == null) openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        serviceOption(tr("Accessibility navigation button", "Кнопка спецвозможностей", "Тугмаи имкониятҳои махсус"), "screenSearchAccessButton")
        serviceOption(tr("Hold the bottom screen edge", "Удержание у нижнего края", "Нигоҳ доштан дар канори поён"), "screenSearchHold")
        button(tr("Accessibility shortcut settings", "Настроить ярлык спецвозможностей", "Танзими миёнабури дастрасӣ")) {
            openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        setting(tr("Button in the launcher search bar", "Кнопка в строке поиска", "Тугма дар ҷустуҷӯи лаунчер"), "screenSearchBar")
        iconRow(R.drawable.ui_screen_search, tr("Test search launch", "Проверить запуск поиска", "Санҷиши оғоз")) {
            ScreenSearch.launch(this@SettingsActivity)
        }
        button(tr("Default digital assistant", "Помощник по умолчанию", "Ёвари пешфарз")) {
            if (!runCatching { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }.isSuccess)
                openSystem(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }

    private fun LinearLayout.setting(title: String, key: String, initial: Boolean = false) {
        toggle(title, Store.bool(key, initial)) { save(key, it) }
    }

    private fun LinearLayout.scale(title: String, key: String, initial: Int, range: IntRange) {
        val value = Store.int(key, initial).coerceIn(range)
        val disableable = initial == -1 && range.first == -1
        val off = tr("Off", "Выключено", "Хомӯш")
        val shown = if (disableable && value == -1) off else value.toString()
        fun set(newValue: Int) {
            if (key in setOf("dockPages", "dockRows", "dockColumns", "homeColumns")) {
                fun valueOf(name: String, default: Int) = if (name == key) newValue else Store.int(name, default)
                val capacity = valueOf("dockRows", 1) * valueOf("dockColumns", valueOf("homeColumns", 4))
                val pages = valueOf("dockPages", 1)
                val occupied = Store.array("home").objects().filter { it.optString("kind") == "dock" }
                    .groupingBy { it.optInt("page") }.eachCount()
                if (occupied.any { (page, count) -> page >= pages || count > capacity }) {
                    feedback(tr("Move shortcuts out of the affected dock pages first",
                        "Сначала перенесите лишние ярлыки со страниц док-бара", "Аввал миёнабурҳои зиёдатиро аз лавҳа кӯчонед"))
                    return
                }
            }
            save(key, newValue)
            render()
        }
        button("$title · $shown") {
            if (disableable) choose(title, listOf(off, tr("Set minutes", "Задать минуты", "Танзими дақиқаҳо")), if (value == -1) 0 else 1) {
                if (it == 0) set(-1) else number(title, value.coerceAtLeast(0), 0..range.last, ::set)
            } else number(title, value, range, ::set)
        }
    }

    private fun LinearLayout.choice(title: String, key: String, choices: List<Pair<String, String>>, initial: String,
                                    changed: (String) -> Unit = {}) {
        val current = Store.text(key, initial)
        button("$title · ${choices.firstOrNull { it.first == current }?.second ?: choices.first().second}") {
            choose(title, choices.map { it.second }, choices.indexOfFirst { it.first == current }) {
                val value = choices[it].first
                save(key, value)
                changed(value)
                if (!isFinishing) render()
            }
        }
    }

    private fun LinearLayout.color(title: String, key: String, initial: String) {
        button("$title · ${Store.text(key, initial).ifBlank { tr("Default", "По умолчанию", "Пешфарз") }}") {
            val field = input(title, Store.text(key, initial))
            edit(title, listOf(field)) {
                val value = field.text.toString().trim()
                if (value.isNotEmpty() && !Regex("#[0-9A-Fa-f]{6}").matches(value)) {
                    field.error = "#RRGGBB"
                    false
                } else {
                    save(key, value)
                    render()
                    true
                }
            }
        }
    }

    private fun accessibility(body: LinearLayout) = with(body) {
        setting(tr("Announce app drawer and home screen pages", "Озвучивать меню приложений и страницы главного экрана",
            "Эълони менюи барномаҳо ва саҳифаҳои экрани асосӣ"), "announceNavigation", true)
        notificationAccess(this)
    }

    private fun askNotificationAccess() {
        AlertDialog.Builder(this).setTitle(tr("Notification access", "Доступ к уведомлениям", "Дастрасӣ ба огоҳиҳо"))
            .setMessage(tr("Allow notification access in Android settings to show icon badges.",
                "Разрешите доступ к уведомлениям в настройках Android, чтобы видеть индикаторы.",
                "Барои нишон додани нишонаҳо дастрасӣ ба огоҳиҳоро дар танзимоти Android иҷозат диҳед."))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> openSystem(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }.show()
    }

    private fun notificationAccess(body: LinearLayout) = with(body) {
        val access = if (LauncherNotifications.allowed(this@SettingsActivity))
            tr("granted","разрешён","иҷозат дода шуд") else tr("denied","не разрешён","иҷозат дода нашуд")
        val state = if (LauncherNotifications.connected)
            tr("service connected","служба подключена","хидмат пайваст аст") else tr("service disconnected","служба не подключена","хидмат пайваст нест")
        button(tr("Notification access", "Доступ к уведомлениям", "Дастрасӣ ба огоҳиҳо") + " · $access · $state") {
            openSystem(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun diagnostics(body: LinearLayout) = with(body) {
        val enabled = tr("Enable diagnostics","Включить диагностику","Фаъол кардани ташхис")
        toggle(enabled, Store.bool("diagnosticsEnabled")) { save("diagnosticsEnabled", it); Diagnostics.configure() }
        note(tr("Record launcher events and errors.", "Записывать события лаунчера и ошибки.", "Сабти рӯйдодҳо ва хатогиҳои лаунчер."))
        toggle(tr("Record detailed data","Записывать подробные данные","Сабти маълумоти муфассал"), Store.bool("diagnosticsDetailed")) {
            save("diagnosticsDetailed", it)
            Diagnostics.configure()
        }
        note(tr("Details may include app names and notification text.", "В журнале могут быть названия приложений и текст уведомлений.", "Сабт метавонад номи барномаҳо ва матни огоҳиҳоро дошта бошад."))
        button(tr("Mark a problem or delay","Отметить проблему или задержку","Қайд кардани мушкил ё таъхир")) {
            if (Store.bool("diagnosticsEnabled")) {
                Diagnostics.mark()
                feedback(tr("Marker recorded","Отметка сохранена","Нишона сабт шуд"))
            } else feedback(tr("Turn on diagnostics first", "Сначала включите диагностику", "Аввал ташхисро фаъол кунед"))
        }
        button(tr("Save log to Downloads","Сохранить журнал в Загрузки","Захира кардани сабт дар Боргириҳо")) {
            exportDownload(Diagnostics.filename(), "text/plain", ::diagnosticsInput)
        }
        button(tr("Share log","Поделиться журналом","Мубодилаи сабт")) {
            shareFile(Diagnostics.filename(), "text/plain", "shared_diagnostics", ::diagnosticsInput)
        }
        button(tr("Share last crash","Поделиться последним сбоем","Мубодилаи суқути охирин")) {
            val crash = Diagnostics.lastCrash()
            if (crash != null) shareFile("TJLauncher-last-crash.txt", "text/plain", "shared_diagnostics") { crash.inputStream() }
            else feedback(tr("No saved crash","Сохранённых отчётов о сбоях нет","Ҳисоботи суқут ёфт нашуд"))
        }
        button(tr("Clear log","Очистить журнал","Тоза кардани сабт")) {
            AlertDialog.Builder(this@SettingsActivity).setMessage(tr("Permanently erase all diagnostic files?",
                "Удалить все файлы диагностики без возможности восстановления?",
                "Ҳамаи файлҳои ташхисро бебозгашт тоза мекунед?"))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok) { _, _ -> Diagnostics.clear {
                    if (!isDestroyed) feedback(tr("Log cleared","Журнал очищен","Сабт тоза шуд"))
                } }.show()
        }
    }

    private fun diagnosticsInput(): java.io.InputStream {
        val file = File.createTempFile("launcher-report-", ".txt", cacheDir)
        try {
            Diagnostics.export(file)
            return object : java.io.FilterInputStream(file.inputStream()) {
                override fun close() { try { super.close() } finally { file.delete() } }
            }
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
    }

    private fun home(body: LinearLayout) = with(body) {
        setting(tr("Show actions button below widgets", "Показывать кнопку действий под виджетом", "Намоиши тугмаи амалҳо зери виҷет"),
            "widgetActionsButton")
        choice(tr("Widget resizing", "Изменение размера виджетов", "Тағйири андозаи виҷетҳо"), "widgetResizeMode",
            listOf("auto" to tr("Automatic", "Авто", "Худкор"),
                "frame" to tr("Drag handles", "Вручную рамкой", "Бо кашидани чорчӯба"),
                "dialog" to tr("Size dialog", "Через диалог", "Бо равзана")), "auto")
        scale(tr("Home columns", "Столбцы рабочего стола", "Сутунҳои мизи корӣ"), "homeColumns", 4, 2..7)
        scale(tr("Home rows", "Строки рабочего стола", "Сатрҳои мизи корӣ"), "homeRows", 5, 2..10)
        scale(tr("Horizontal margin", "Горизонтальные отступы", "Фосилаи уфуқӣ"), "margin", 12, 0..32)
        scale(tr("Clock size, %", "Размер часов, %", "Андозаи соат, %"), "clockScale", 100, 65..150)
        choice(tr("Screen reader placement", "Размещение со скринридером", "Ҷойгиркунӣ бо экранхон"), "readerPlacement", listOf(
            "drag" to tr("Drag with spoken feedback", "Перетаскивание с озвучиванием", "Кашидан бо овоздиҳӣ"),
            "focus" to tr("Choose a cell by focus", "Выбор ячейки по фокусу", "Интихоби хона бо фокус")), "drag")
        setting(tr("Turn off the screen by double-tapping empty space",
            "Выключать экран двойным нажатием по пустому месту",
            "Бо ду бор ламс кардани ҷойи холӣ экранро хомӯш кардан"), "doubleTapEmptyLock", false)
        setting(tr("Lock layout", "Заблокировать разметку", "Қулфи тарҳ"), "homeLocked")
        setting(tr("Add newly installed apps to home", "Добавлять значки новых приложений на рабочий стол",
            "Иловаи барномаҳои нав ба мизи корӣ"), "autoAddApps")
        setting(tr("Retain the current page", "Сохранять текущую страницу", "Нигоҳ доштани саҳифаи ҷорӣ"), "keepPage")
        setting(tr("Allow rotation", "Разрешить поворот", "Иҷозати гардиш"), "rotate")
        setting(tr("Show wallpaper", "Показывать обои", "Намоиши замина"), "wallpaper", true)
        setting(tr("Scroll wallpaper with pages", "Прокручивать обои вместе со страницами", "Ҳаракати замина бо саҳифаҳо"), "wallpaperScroll")
        setting(tr("Shade wallpaper edges", "Затемнять обои сверху и снизу", "Тира кардани боло ва поёни замина"), "wallpaperShade")
        setting(tr("Dark system bar icons", "Тёмные значки системных панелей", "Нишонаҳои тираи лавҳаҳои система"), "darkBars", !dark)
        choice(tr("Immersive mode", "Режим погружения", "Ҳолати пурра"), "immersion", listOf(
            "" to tr("Off", "Выключен", "Хомӯш"), "status" to tr("Hide status bar", "Скрыть строку состояния", "Пинҳон кардани сатри ҳолат"),
            "navigation" to tr("Hide navigation bar", "Скрыть панель навигации", "Пинҳон кардани лавҳаи паймоиш"),
            "both" to tr("Hide both bars", "Скрыть обе панели", "Пинҳон кардани ҳар ду лавҳа")), "")
        choice(tr("Page transition", "Эффект перехода", "Гузариши саҳифа"), "effect", listOf(
            "none" to tr("None", "Нет", "Ҳеҷ"), "fade" to tr("Fade", "Затухание", "Пажмурдан"),
            "slide" to tr("Slide", "Сдвиг", "Лағжиш"), "scale" to tr("Scale","Масштаб","Миқёс")), "slide")
        choice(tr("Transition speed","Скорость перелистывания","Суръати гузариши саҳифа"),"pageSpeed",listOf(
            "slow" to tr("Slow","Медленная","Оҳиста"),"normal" to tr("Normal","Обычная","Одӣ"),
            "fast" to tr("Fast","Быстрая","Тез"),"custom" to tr("Custom duration","Своя длительность","Давомнокии фармоишӣ")),"custom")
        scale(tr("Page animation duration, ms", "Длительность анимации страниц, мс", "Давомнокии аниматсияи саҳифа, мс"), "animation", 180, 0..600)
        setting(tr("Animate app launches", "Анимация запуска приложений", "Аниматсияи оғози барномаҳо"), "launchAnimation")
        setting(tr("Full-width widget content", "Виджеты без внутренних отступов", "Виҷет бе фосилаҳои дохилӣ"), "fullWidgets")
        setting(tr("Show folder names", "Показывать названия папок", "Намоиши номи ҷузвдонҳо"), "folderTitles", true)
        scale(tr("Folder corner radius", "Скругление папок", "Гирдии ҷузвдонҳо"), "folderCorner", 36, 0..36)
        setting(tr("Search on home screen", "Поиск на рабочем столе", "Ҷустуҷӯ дар мизи корӣ"), "homeSearch")
    }

    private fun dock(body: LinearLayout) = with(body) {
        setting(tr("Show dock", "Показывать док-бар", "Намоиши лавҳаи поён"), "dock", true)
        setting(tr("Show labels in dock", "Показывать подписи в док-баре", "Намоиши номҳо дар лавҳаи поён"), "dockLabels", false)
        scale(tr("Rows", "Строки", "Сатрҳо"), "dockRows", 1, 1..2)
        scale(tr("Pages", "Страницы", "Саҳифаҳо"), "dockPages", 1, 1..5)
        scale(tr("Row height", "Высота строки", "Баландии сатр"), "dockHeight", 74, 60..120)
        scale(tr("Corner radius", "Скругление", "Гирдии кунҷ"), "dockCorner", 14, 0..32)
        scale(tr("Dock columns", "Столбцы док-бара", "Сутунҳои лавҳа"), "dockColumns", Store.int("homeColumns", 4), 2..7)
        scale(tr("Opacity, %", "Непрозрачность, %", "Ношаффофӣ, %"), "dockOpacity", if (Store.text("dockColor").isBlank()) 0 else 92, 0..100)
        color(tr("Dock color", "Цвет док-бара", "Ранги лавҳа"), "dockColor", "")
        setting(tr("Draw shadow", "Показывать тень", "Намоиши соя"), "dockShadow", true)
        setting(tr("Page indicator", "Индикатор страниц", "Нишони саҳифаҳо"), "dockIndicator", true)
        setting(tr("Dock search", "Поиск в док-баре", "Ҷустуҷӯ дар лавҳа"), "dockSearch")
        setting(tr("App drawer button in dock","Кнопка меню приложений в док-баре","Тугмаи рӯйхати барномаҳо дар лавҳа"),"dockDrawer")
    }

    private fun drawer(body: LinearLayout) = with(body) {
        scale(tr("Columns", "Столбцы", "Сутунҳо"), "drawerColumns", 4, 2..7)
        setting(tr("Search bar at the top", "Строка поиска сверху", "Ҷустуҷӯ дар боло"), "drawerSearchTop")
        scale(tr("Opacity, %", "Непрозрачность, %", "Ношаффофӣ, %"), "drawerOpacity", 100, 0..100)
        color(tr("Drawer color", "Цвет меню", "Ранги рӯйхат"), "drawerColor", "")
        if (Build.VERSION.SDK_INT >= 31) setting(tr("Blur behind the drawer", "Размытие за меню", "Хирагӣ паси рӯйхат"), "drawerBlur")
        else choice(tr("Drawer backdrop","Фон за меню приложений","Заминаи паси рӯйхати барномаҳо"),"drawerLegacyBackdrop",listOf(
            "none" to tr("None","Без эффекта","Бе таъсир"), "dim" to tr("Dim","Затемнить","Тира"),
            "blur" to tr("Soft blur","Мягкое размытие","Хирагии нарм")),"dim")
        choice(tr("Overscroll effect","Эффект края списка","Таъсири канори рӯйхат"),"drawerOverscroll",listOf(
            "system" to tr("System (stretch or glow)","Системный (отскок или свечение)","Системавӣ (кашиш ё дурахш)"),
            "glow" to tr("Accent edge","Акцент края","Ранги канор"),"off" to tr("Off","Выключен","Хомӯш")),"system")
        setting(tr("Hide icon pack applications","Скрывать приложения пакетов значков","Пинҳон кардани бастаҳои нишонаҳо"),"hideIconPacks")
        setting(tr("Remember scroll position", "Запоминать позицию прокрутки", "Нигоҳ доштани мавқеи ҳаракат"), "drawerRemember", true)
        setting(tr("Close after launching an app", "Закрывать меню после запуска приложения", "Пӯшидани рӯйхат пас аз оғоз"), "drawerClose", true)
        setting(tr("Hide tabbed apps from All apps", "Скрывать приложения вкладок из «Все приложения»",
            "Барномаҳои варақаҳоро аз «Ҳамаи барномаҳо» пинҳон кунед"), "hideTabbed")
        setting(tr("Frequently used apps", "Часто используемые приложения", "Барномаҳои серистифода"), "frequent")
        setting(tr("Frequently used apps divider", "Разделитель часто используемых", "Ҷудокунандаи барномаҳои серистифода"), "frequentDivider", true)
        setting(tr("Hide hidden apps from search", "Исключать скрытые из поиска", "Пинҳон кардани барномаҳои пинҳонӣ дар ҷустуҷӯ"), "searchHidden", true)
        button(tr("Show hidden apps", "Показать скрытые приложения", "Намоиши барномаҳои пинҳон")) {
            val keys = Store.settings().keys().asSequence().filter { it.startsWith("hide_") && Store.bool(it) }.toList()
            if (keys.isEmpty()) message(tr("No hidden apps", "Нет скрытых приложений", "Барномаи пинҳонӣ нест"))
            else choose(tr("Choose an app to unhide", "Выберите приложение, которое нужно показать", "Барои намоиш барномаро интихоб кунед"),
                keys.map { it.substringAfter(':').substringBefore('/') }) {
                save(keys[it], null); render()
            }
        }
        toggle(tr("Notification badges", "Индикаторы уведомлений", "Нишонаҳои огоҳӣ"), Store.bool("badges")) { enabled ->
            save("badges", enabled)
            if (enabled && !LauncherNotifications.allowed(this@SettingsActivity)) askNotificationAccess()
        }
        notificationAccess(this)

        setting(tr("Badge counts", "Числовые счётчики", "Ҳисобкунаки ададӣ"), "badgeNumber")
        choice(tr("Notification badge corner","Угол индикатора уведомлений","Кунҷи нишонаи огоҳӣ"),"badgePosition",listOf(
            "topLeft" to tr("Top left","Верхний левый","Боло аз чап"),"topRight" to tr("Top right","Верхний правый","Боло аз рост"),
            "bottomLeft" to tr("Bottom left","Нижний левый","Поён аз чап"),"bottomRight" to tr("Bottom right","Нижний правый","Поён аз рост")
        ),if (Store.bool("badgeLeft")) "topLeft" else "topRight")
        scale(tr("Badge size", "Размер индикатора", "Андозаи нишона"), "badgeSize", 13, 8..22)
        color(tr("Badge color", "Цвет индикатора", "Ранги нишона"), "badgeColor", "#A42635")
        button(tr("Grant notification access", "Разрешить доступ к уведомлениям", "Иҷозати дастрасӣ ба огоҳиҳо")) {
            openSystem(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun appearance(body: LinearLayout) = with(body) {
        choice(tr("Theme", "Тема", "Мавзуъ"), "theme", listOf("system" to tr("System default", "Как в системе", "Мисли система"),
            "light" to tr("Light", "Светлая", "Равшан"), "dark" to tr("Dark", "Тёмная", "Тира")), "system") { recreate() }
        setting(tr("Accent from wallpaper", "Акцент из обоев", "Ранги асосӣ аз замина"), "wallpaperColor")
        color(tr("Accent color", "Цвет акцента", "Ранги асосӣ"), "accent", "")
        scale(tr("Icon size", "Размер значков", "Андозаи нишонаҳо"), "iconSize", 54, 24..68)
        scale(tr("Label size", "Размер подписей", "Андозаи номҳо"), "labelSize", 13, 10..22)
        scale(tr("Label lines", "Строки подписей", "Сатрҳои ном"), "labelLines", 1, 1..2)
        color(tr("Label color", "Цвет подписей", "Ранги номҳо"), "labelColor", "")
        setting(tr("Label shadow", "Тень подписей", "Сояи номҳо"), "labelShadow", true)
        color(tr("Icon background", "Фон значков", "Заминаи нишонаҳо"), "iconBack", "#E2F2E8")
        setting(tr("Shape and tint legacy icons","Оформлять неадаптивные значки","Ороиши нишонаҳои ғайримутобиқ"),"styleLegacyIcons",true)
        setting(tr("Live clock and calendar icons","Динамические значки часов и календаря","Нишонаҳои зиндаи соат ва тақвим"),"dynamicIcons",false)
        choice(tr("Icon shape", "Форма значка", "Шакли нишона"), "iconShape", listOf(
            "default" to tr("Default", "Стандартная", "Пешфарз"), "circle" to tr("Circle", "Круг", "Доира"),
             "square" to tr("Square", "Квадрат", "Мураббаъ"), "rounded" to tr("Rounded square", "Скруглённый квадрат", "Мураббаъи гирд"),
            "smooth" to tr("Soft corners", "Плавные углы", "Кунҷҳои ҳамвор"),
            "drop" to tr("Drop", "Капля", "Қатра")), "default")
        val packs = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME").flatMap { action ->
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(Intent(action), 0).map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
        }.distinctBy { it.first }
        choice(tr("Icon pack", "Пакет значков", "Бастаи нишонаҳо"), "iconPack",
            listOf("" to tr("System icons", "Системные значки", "Нишонаҳои система")) + packs, "") {
            Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).apply()
        }
        button(tr("Import a TTF font", "Импортировать шрифт TTF", "Ворид кардани ҳуруфи TTF")) {
            startPicker(72, "application/octet-stream", arrayOf("font/ttf", "application/x-font-ttf", "application/octet-stream"))
        }
        setting(tr("Use imported font", "Использовать импортированный шрифт", "Истифодаи ҳуруфи воридшуда"), "customFont")
        val styles = listOf(tr("Normal", "Обычное", "Одӣ"), tr("Bold", "Жирное", "Ғафс"),
            tr("Italic", "Курсив", "Моил"), tr("Bold italic", "Жирный курсив", "Ғафси моил"))
        button(tr("Font style", "Начертание шрифта", "Услуби ҳуруф") + " · " + styles[Store.int("fontStyle", 0).coerceIn(0, 3)]) {
            choose(tr("Font style", "Начертание шрифта", "Услуби ҳуруф"), styles, Store.int("fontStyle", 0)) {
                save("fontStyle", it); render()
            }
        }
        button(tr("Clear icon cache", "Очистить кэш значков", "Тоза кардани ҳофизаи нишонаҳо")) {
            Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).apply()
        }
    }

    private fun installedActions(): List<Pair<String,String>> {
        val users = getSystemService(UserManager::class.java)
        val api = getSystemService(android.content.pm.LauncherApps::class.java)
        return users.userProfiles.flatMap { user -> runCatching { api.getActivityList(null, user) }.getOrDefault(emptyList()) }
            .filter { it.applicationInfo.packageName != packageName }
            .map { "app:${users.getSerialNumberForUser(it.user)}:${it.componentName.flattenToShortString()}" to it.label.toString() }
            .sortedBy { it.second }
    }

    private fun gestures(body: LinearLayout) = with(body) {
        setting(tr("Gesture vibration", "Вибрация жестов", "Ларзиши имову ишора"), "gestureVibration")
        val input = linkedMapOf(
            "up1" to tr("Swipe up", "Свайп вверх", "Лағжиш ба боло"),
            "down1" to tr("Swipe down", "Свайп вниз", "Лағжиш ба поён"),
            "up2" to tr("Swipe up with two fingers", "Свайп вверх двумя пальцами", "Лағжиш бо ду ангушт ба боло"),
            "down2" to tr("Swipe down with two fingers", "Свайп вниз двумя пальцами", "Лағжиш бо ду ангушт ба поён"),
            "tap2" to tr("Two-finger tap", "Нажатие двумя пальцами", "Ламс бо ду ангушт"),
            "double" to tr("Double tap", "Двойное нажатие", "Ду бор ламс"),
            "home" to tr("Home on the home screen", "Кнопка «Домой» на рабочем столе", "Тугмаи хона дар мизи корӣ"))
        val actions = listOf("" to tr("No action", "Без действия", "Бе амал"),
            "drawer" to tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо"),
            "search" to tr("Search", "Поиск", "Ҷустуҷӯ"),
            "notifications" to tr("Notifications", "Шторка уведомлений", "Пардачаи огоҳиҳо"),
            "quick" to tr("Quick settings", "Быстрые настройки", "Танзимоти зуд"),
            "lock" to tr("Lock screen", "Заблокировать экран", "Қулфи экран"),
            "screenSearch" to ScreenSearch.label(this@SettingsActivity))
        val apps = installedActions()
        input.forEach { (key, label) -> choice(label, "gesture_$key", actions + apps, if (key in listOf("up1", "up2")) "drawer" else "") }
        val options = listOf(0, 1, 3, 5, 10, 30)
        val title = tr("Lock again after, minutes", "Повторная блокировка приложения, мин", "Қулфи дубора, дақиқа")
        button("$title · ${Store.int("lockTimeout", 0)}") {
            choose(title, options.map(Int::toString), options.indexOf(Store.int("lockTimeout", 0))) {
                val timeout = options[it]
                authorize { save("lockTimeout", timeout); render() }
            }
        }
        button(tr("Protected apps", "Заблокированные приложения", "Барномаҳои қулфшуда")) {
            val installed = installedActions().distinctBy { it.first }
            val keys = installed.map { "lock_" + it.first.removePrefix("app:") }
            val checked = BooleanArray(keys.size) { Store.bool(keys[it]) }
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle(tr("Protected apps", "Заблокированные приложения", "Барномаҳои қулфшуда"))
                .setMultiChoiceItems(installed.map { it.second }.toTypedArray(), checked) { _, index, enabled -> checked[index] = enabled }
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ -> authorize(true) { Store.change(*keys.mapIndexed { i, key -> key to checked[i] }.toTypedArray()) } }
                .show()
        }
        note(tr("App lock applies to launches from this launcher.", "Блокировка действует при запуске из этого лаунчера.",
            "Қулфи барнома ҳангоми оғоз аз ҳамин лаунчер амал мекунад."))
    }

    private fun importPoco(snapshot: JSONObject) {
        val launcher = getSystemService(android.content.pm.LauncherApps::class.java)
        val users = getSystemService(UserManager::class.java)
        val apps = users.userProfiles.sortedBy { it != android.os.Process.myUserHandle() }.flatMap { user ->
            runCatching { launcher.getActivityList(null, user) }.getOrDefault(emptyList()).map {
                val key = "${users.getSerialNumberForUser(user)}:${it.componentName.flattenToShortString()}"
                PocoLayout.App(key, it.label.toString(), it.componentName.packageName)
            }
        }
        val layout = PocoLayout.convert(snapshot, apps)
        val prompt = if (layout.partial) tr(
            "This snapshot is incomplete. Replace the current home screen and dock anyway?",
            "Снимок неполный. Заменить текущий рабочий стол и док?",
            "Нусха нопурра аст. Мизи корӣ ва лавҳаро иваз мекунед?"
        ) else tr(
            "Replace the current home screen and dock with the Poco layout?",
            "Заменить текущий рабочий стол и док раскладкой Poco?",
            "Мизи корӣ ва лавҳаро бо тарҳи Poco иваз мекунед?"
        )
        AlertDialog.Builder(this).setMessage(prompt)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                profileTask({
                    checkpoint()
                    Store.importPoco(layout)
                    runCatching { android.appwidget.AppWidgetHost(this, 174).deleteHost() }
                }) {
                    message(tr("Poco layout imported", "Раскладка Poco импортирована", "Тарҳи Poco ворид шуд"))
                    render()
                }
            }.show()
    }

    private fun permissions(body: LinearLayout) = with(body) {
        notificationAccess(this)
        fun status(condition: Boolean) = if (condition) tr("allowed", "разрешено", "иҷозат дода шуд")
        else tr("not allowed", "не разрешено", "иҷозат дода нашуд")
        button(tr("Accessibility shortcuts", "Служба специальных возможностей", "Хидмати дастрасӣ")) {
            openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val admin = ComponentName(this@SettingsActivity, LockAdmin::class.java)
        button(tr("Device admin for screen lock", "Администратор для блокировки экрана", "Мудири дастгоҳ барои қулфи экран") +
            " · " + status(getSystemService(DevicePolicyManager::class.java).isAdminActive(admin))) {
            openSystem(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, tr("Optional screen-lock gesture", "Для жеста блокировки экрана", "Барои имои қулфи экран")))
        }
        Unit
    }

    private fun layoutProfiles(body: LinearLayout) {
        val records = Store.array("layoutProfiles").objects()
        val current = Store.runtime.getString("activeLayoutProfile","")
        val nameLabel = tr("Profile name","Название профиля","Номи профил")
        fun saveRecords(rows: List<JSONObject>) {
            Store.write("layoutProfiles",rows.jsonArray())
            render()
        }
        body.button(tr("Save current layout as a new profile","Сохранить текущую разметку как новый профиль","Сабти тарҳи ҷорӣ ҳамчун профили нав")) {
            val field = input(nameLabel)
            edit(nameLabel,listOf(field)) {
                val label = field.text.toString().trim().take(90)
                if (label.isBlank() || records.any { it.optString("name").equals(label,true) }) {
                    field.error = tr("Enter a unique name","Введите уникальное название","Номи нодир ворид кунед")
                    false
                } else {
                    val id = UUID.randomUUID().toString()
                    val record = JSONObject().put("id",id).put("name",label).put("data",Store.layoutSnapshot())
                    Store.runtime.edit().putString("activeLayoutProfile",id).apply()
                    saveRecords(records+record)
                    true
                }
            }
        }
        records.forEach { profile ->
            val id = profile.optString("id")
            val label = profile.optString("name")
            body.button(label) {
                val actions = listOf(
                    tr("Apply layout","Применить разметку","Татбиқи тарҳ"),
                    tr("Save current layout into this profile","Сохранить текущую разметку в этот профиль","Сабти тарҳи ҷорӣ ба ин профил"),
                    tr("Rename","Переименовать","Ивази ном"),tr("Delete","Удалить","Ҳазф"))
                choose(label,actions) { index ->
                    when(index) {
                        0 -> confirm {
                            runCatching {
                                Store.applyLayout(profile.getJSONObject("data"))
                                Store.runtime.edit().putString("activeLayoutProfile",id).apply()
                                render()
                            }.onFailure { badFile() }
                        }
                        1 -> confirm { profile.put("data",Store.layoutSnapshot()); saveRecords(records) }
                        2 -> {
                            val field = input(nameLabel,label)
                            edit(nameLabel,listOf(field)) {
                                val name = field.text.toString().trim().take(90)
                                if (name.isBlank() || records.any { it !== profile && it.optString("name").equals(name,true) }) {
                                    field.error = tr("Enter a unique name","Введите уникальное название","Номи нодир ворид кунед")
                                    false
                                } else { profile.put("name",name); saveRecords(records); true }
                            }
                        }
                        else -> confirm {
                            if (current == id) Store.runtime.edit().remove("activeLayoutProfile").apply()
                            saveRecords(records.filter { it.optString("id") != id })
                        }
                    }
                }
            }.apply { isSelected = current == id }
        }
    }

    private fun authorize(always: Boolean = false, action: () -> Unit) {
        if (!always && Store.settings().keys().asSequence().none { it.startsWith("lock_") && Store.bool(it) }) {
            action()
            return
        }
        val unavailable = tr("Set an Android screen lock first", "Сначала установите блокировку экрана Android", "Аввал қулфи экрани Android-ро танзим кунед")
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            feedback(unavailable)
            return
        }
        val allowed = (if (Build.VERSION.SDK_INT >= 30) BiometricManager.Authenticators.BIOMETRIC_STRONG
            else BiometricManager.Authenticators.BIOMETRIC_WEAK) or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val prompt = BiometricPrompt(this, java.util.concurrent.Executor { handler.post(it) },
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!isFinishing && !isDestroyed) action()
                }
            })
        runCatching {
            prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
                .setTitle(tr("Confirm changes", "Подтвердите изменения", "Тағйиротро тасдиқ кунед"))
                .setAllowedAuthenticators(allowed).build())
        }.onFailure { feedback(unavailable) }
    }

    private val recovery get() = File(noBackupFilesDir, "before-import.json")
    private fun profileBytes(): ByteArray {
        val data = Store.backup()
        Store.validate(data)
        return data.toString().toByteArray().also { require(it.size <= PROFILE_LIMIT) }
    }

    private fun checkpoint() {
        val temp = File(noBackupFilesDir, "before-import.tmp")
        try {
            temp.writeBytes(profileBytes())
            check(temp.renameTo(recovery))
        } finally { temp.delete() }
    }

    private fun <T> profileTask(work: () -> T, done: (T) -> Unit) {
        scheduler.execute {
            val result = runCatching(work)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) result.onSuccess { value ->
                    runCatching { done(value) }.onFailure { badFile() }
                }.onFailure { badFile() }
            }
        }
    }

    private fun restoreProfile(profile: JSONObject) {
        confirm {
            authorize {
                profileTask({
                    Store.launcherProfile(profile)
                    checkpoint()
                    Store.restore(profile)
                    afterReplacement(false)
                }) { recreate() }
            }
        }
    }

    private fun afterReplacement(reset: Boolean) {
        runCatching { android.appwidget.AppWidgetHost(this, 174).deleteHost() }
        if (reset) {
            recovery.delete()
            File(filesDir, "launcher.ttf").delete()
        }
        Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).remove("activeLayoutProfile").apply()
        if (Build.VERSION.SDK_INT >= 33) {
            val tag = Store.text("language").takeIf { it in listOf("ru", "tg", "en") }.orEmpty()
            getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
    }

    private fun backup(body: LinearLayout) = with(body) {
        button(tr("Named layout profiles","Именованные профили разметки","Профилҳои номдори тарҳ")) { route("layoutProfiles") }
        note(tr("JSON up to 16 MiB. Transfer custom icons and fonts separately and reconnect widgets.", "JSON до 16 МБ. Перенесите свои значки и шрифт отдельно и подключите виджеты заново.", "JSON то 16 МБ. Нишонаҳо ва ҳуруфро алоҳида гузаронед ва виҷетҳоро дубора пайваст кунед."))
        if (recovery.isFile) button(tr("Undo last import", "Вернуть профиль до импорта", "Барқарории профили пеш аз воридот")) {
            profileTask({ JSONObject(recovery.readText()) }, ::restoreProfile)
        }
        button(tr("Export profile", "Экспортировать профиль", "Содир кардани профил")) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "TJ-Launcher-profile.json"), 70)
        }
        button(tr("Import profile", "Импортировать профиль", "Ворид кардани профил")) { startPicker(71, "application/json") }
        button(tr("Reset home layout", "Сбросить рабочий стол", "Барқарории тарҳи мизи корӣ")) {
            confirm {
                runCatching { android.appwidget.AppWidgetHost(this@SettingsActivity, 174).deleteHost() }
                Store.write("home", JSONArray())
                Store.change("pages" to 1, "defaultPage" to 0)
                render()
            }
        }
        button(tr("Reset custom icons and labels", "Сбросить пользовательские значки и подписи", "Барқарории нишонаҳо ва номҳо")) {
            confirm {
                val updates = Store.settings().keys().asSequence().filter { it.startsWith("icon_") || it.startsWith("label_") }.map { it to null }.toList()
                Store.change(*updates.toTypedArray(), "iconPack" to null)
                Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).apply()
                render()
            }
        }
        button(tr("Reset font", "Сбросить шрифт", "Барқарории ҳуруф")) {
            confirm { File(filesDir, "launcher.ttf").delete(); Store.change("customFont" to null, "fontStyle" to null); render() }
        }
        button(tr("Reset all settings", "Сбросить все настройки", "Барқарории ҳамаи танзимот")) {
            confirm {
                authorize {
                    profileTask({
                        Store.reset()
                        afterReplacement(true)
                    }) { recreate() }
                }
            }
        }
        button(tr("Restart launcher", "Перезапустить лаунчер", "Оғози дубораи лаунчер")) {
            startActivity(Intent(this@SettingsActivity, com.tjlauncher.app.launcher.HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Unit
    }

    private fun confirm(action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(tr("Apply this change?", "Применить это изменение?", "Тағйиротро татбиқ мекунед?"))
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ -> action() }.show()
    }

    @Suppress("DEPRECATION")
    private fun startPicker(code: Int, type: String, mime: Array<String>? = null, multiple: Boolean = false) {
        val chooser = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (mime == null) type else "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        if (mime != null) chooser.putExtra(Intent.EXTRA_MIME_TYPES, mime)
        runCatching { startActivityForResult(chooser, code) }.onFailure {
            message(tr("File picker unavailable", "Выбор файлов недоступен", "Интихоби файл дастнорас аст"))
        }
    }

    @Deprecated("Framework result callback")
    override fun onActivityResult(requestCode: Int, result: Int, data: Intent?) {
        super.onActivityResult(requestCode, result, data)
        if (finishHomeRoleRequest(requestCode, result)) return
        if (result != RESULT_OK || data == null) return
        try {
            when (requestCode) {
                70 -> {
                    val uri = data.data ?: return
                    profileTask({
                        val bytes = profileBytes()
                        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    }) { message(tr("Profile exported", "Профиль экспортирован", "Профил содир шуд")) }
                }
                71 -> {
                    val uri = data.data ?: return
                    profileTask({
                        checkNotNull(contentResolver.openInputStream(uri)).use {
                            JSONObject(limited(it, PROFILE_LIMIT).toString(Charsets.UTF_8))
                        }
                    }) { profile ->
                        if (PocoLayout.identifies(profile)) importPoco(profile) else restoreProfile(profile)
                    }
                }
                72 -> {
                    val input = data.data?.let { contentResolver.openInputStream(it) } ?: error("input")
                    val temporary = File(filesDir, "font-import.ttf")
                    try {
                        temporary.writeBytes(input.use { limited(it, 16 * 1024 * 1024) })
                        Typeface.createFromFile(temporary)
                        check(temporary.renameTo(File(filesDir, "launcher.ttf")))
                        save("customFont", true)
                        render()
                    } finally { temporary.delete() }
                }
            }
        } catch (_: Exception) { badFile() }
    }

    private fun limited(input: java.io.InputStream, max: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            require(output.size() + read <= max)
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun badFile() = message(tr("Could not open this file. Check the format and access.",
        "Не удалось открыть файл. Проверьте формат и доступ.", "Файл кушода нашуд. Шакл ва иҷозатро санҷед."))

    companion object {
        private const val PROFILE_LIMIT = 16 * 1024 * 1024
        private val scheduler = Executors.newSingleThreadExecutor()
    }
}
