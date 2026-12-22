package com.islamiclauncher.app.settings_backup

import android.Manifest
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager
import android.app.*
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.widget.*
import com.islamiclauncher.app.*
import com.islamiclauncher.app.alarm_audio.*
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.launcher.LockAdmin
import com.islamiclauncher.app.launcher.PanelData
import com.islamiclauncher.app.launcher.LauncherNotifications
import com.islamiclauncher.app.diagnostics.Diagnostics
import com.islamiclauncher.app.launcher.LauncherAccessibility
import com.islamiclauncher.app.launcher.ScreenSearch
import com.islamiclauncher.app.launcher.ScreenSearchTile
import com.islamiclauncher.app.prayer_engine.*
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
    private var audioKey: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var locationListener: LocationListener? = null
    private var attemptedLocation = false
    private val requiredPrayers = Prayer.entries.filter(PrayerEngine::obligatory)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = state?.getString("page") ?: intent.getStringExtra("page").orEmpty()
        history.addAll(state?.getStringArrayList("history").orEmpty())
        audioKey = state?.getString("audioKey")
        render()
    }
    override fun onSaveInstanceState(state: Bundle) {
        state.putString("page", page)
        state.putStringArrayList("history", history)
        state.putString("audioKey", audioKey)
        super.onSaveInstanceState(state)
    }
    override fun onResume() {
        super.onResume()
        if (page in listOf("permissions", "locations", "drawer", "accessibility")) render()
        LocationRefresh.configure(this)
        queueRefresh()
    }
    override fun onDestroy() {
        cancelLocate()
        super.onDestroy()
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
    private fun queueRefresh() {
        val app = applicationContext
        scheduler.execute { PrayerAlarms.refresh(app) }
    }
    private fun save(key: String, value: Any?, update: Boolean = false) {
        Store.change(key to value)
        if (update) queueRefresh()
    }

    private fun render() {
        val chosenPrayer = page.takeIf { it.startsWith("prayer:") }?.substringAfter(':')
            ?.let { name -> requiredPrayers.firstOrNull { it.name == name } }
        val title = chosenPrayer?.let(::prayerName) ?: when (page) {
            "home" -> tr("Home screen", "Рабочий стол", "Мизи корӣ")
            "dock" -> tr("Dock", "Док-бар", "Лавҳаи поён")
            "drawer" -> tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо")
            "theme" -> tr("Appearance", "Оформление", "Намуди зоҳирӣ")
            "screenSearch" -> ScreenSearch.label(this)
            "diagnostics" -> tr("Diagnostics", "Диагностика", "Ташхис")
            "accessibility" -> tr("Accessibility", "Доступность", "Дастрасӣ")
            "gestures" -> tr("Gestures and app lock", "Жесты и блокировка приложений", "Имову ишора ва қулфи барномаҳо")
            "prayer" -> tr("Prayer settings", "Настройки намазов", "Танзимоти намозҳо")
            "locations" -> tr("Locations", "Местоположения", "Маконҳо")
            "alarm" -> tr("Azan and alarms", "Азан и будильники", "Азон ва зангҳо")
            "quiet" -> tr("Automatic silence", "Авто-тишина", "Хомӯшии худкор")
            "reminders" -> tr("Reminders", "Напоминания", "Ёдраскуниҳо")
            "permissions" -> tr("Android permissions", "Разрешения Android", "Иҷозатҳои Android")
            "centerAppearance" -> tr("Islamic Center and lock screen", "Исламский центр и экран блокировки", "Маркази исломӣ ва экрани қулф")
            "layoutProfiles" -> tr("Layout profiles","Профили разметки","Профилҳои тарҳ")
            "backup" -> tr("Backup and reset", "Резервная копия и сброс", "Нусхаи эҳтиётӣ ва барқарорӣ")
            else -> tr("Launcher settings", "Настройки лаунчера", "Танзимоти лаунчер")
        }
        val body = screen(title) { onBackPressed() }
        if (chosenPrayer != null) {
            prayerDetails(body, chosenPrayer)
            return
        }
        when (page) {
            "home" -> home(body)
            "dock" -> dock(body)
            "drawer" -> drawer(body)
            "theme" -> appearance(body)
            "gestures" -> gestures(body)
            "diagnostics" -> diagnostics(body)
            "accessibility" -> accessibility(body)
            "screenSearch" -> screenSearch(body)
            "prayer" -> prayer(body)
            "locations" -> locations(body)
            "alarm" -> alarm(body)
            "quiet" -> quiet(body)
            "reminders" -> reminders(body)
            "permissions" -> permissions(body)
            "centerAppearance" -> centerAppearance(body)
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

        val islam = section(getString(R.string.center), R.drawable.ui_mosque)
        islam.iconRow(R.drawable.ui_mosque, tr("Open Islamic Center", "Открыть Исламский центр", "Кушодани маркази исломӣ")) {
            startActivity(Intent(this@SettingsActivity, IslamicActivity::class.java))
        }.background = ripple()
        islam.item("prayer", R.drawable.ui_calendar, tr("Prayer settings", "Настройки намазов", "Танзимоти намозҳо"))
        islam.item("locations", R.drawable.ui_compass, tr("Locations", "Местоположения", "Маконҳо"))
        islam.item("alarm", R.drawable.ui_clock, tr("Azan and alarms", "Азан и будильники", "Азон ва зангҳо"))
        islam.item("quiet", R.drawable.ui_moon, tr("Automatic silence", "Авто-тишина", "Хомӯшии худкор"))
        islam.item("reminders", R.drawable.ui_bell, tr("Reminders", "Напоминания", "Ёдраскуниҳо"))
        islam.item("centerAppearance", R.drawable.ui_mosque, tr("Mosque themes and lock screen", "Темы мечетей и экран блокировки", "Мавзуъҳои масҷид ва экрани қулф"))

        val system = section(tr("System", "Система", "Система"), R.drawable.ui_settings)
        system.item("accessibility", R.drawable.ui_book, tr("Accessibility", "Доступность", "Дастрасӣ"))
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
            queueRefresh()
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

    private fun LinearLayout.setting(title: String, key: String, initial: Boolean = false, update: Boolean = false) {
        toggle(title, Store.bool(key, initial)) { save(key, it, update) }
    }

    private fun LinearLayout.scale(title: String, key: String, initial: Int, range: IntRange, update: Boolean = false) {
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
            save(key, newValue, update)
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
        note(tr("Record launcher events, timings, notifications, widgets and alarms. This may slightly increase battery use.",
            "Записывает работу лаунчера, уведомлений, виджетов, азана, замеры времени и ошибки. Расход батареи может немного увеличиться.",
            "Рӯйдодҳои лаунчер, огоҳиҳо, виҷетҳо, азон ва хатоҳо сабт мешаванд. Истифодаи батарея каме зиёд шуда метавонад."))
        toggle(tr("Record detailed data","Записывать подробные данные","Сабти маълумоти муфассал"), Store.bool("diagnosticsDetailed")) {
            save("diagnosticsDetailed", it)
            Diagnostics.configure()
        }
        note(tr("Detailed logs can include app names, notification text and location. Review the log before sharing.",
            "Подробный журнал может содержать названия приложений, тексты уведомлений и местоположение. Просмотрите файл перед отправкой.",
            "Сабти муфассал метавонад номи барномаҳо, матни огоҳиҳо ва маконро дар бар гирад. Пеш аз фиристодан санҷед."))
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
            if (crash != null) shareFile("IslamicLauncher-last-crash.txt", "text/plain", "shared_diagnostics") { crash.inputStream() }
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
        heading(tr("Islamic panel", "Исламская панель", "Лавҳаи исломӣ"))
        setting(tr("Show panel", "Показывать панель", "Намоиши лавҳа"), "panel", true)
        val panelOptions = listOf(
            "prayers" to tr("Prayer schedule","Расписание намазов","Ҷадвали намозҳо"),
            "center" to getString(R.string.center),
            "hijri" to tr("Hijri calendar","Календарь Хиджры","Тақвими ҳиҷрӣ"),
            "calendar" to tr("Device calendar","Календарь Android","Тақвими Android"),
            "weather" to tr("Weather","Погода","Ҳаво")
        ) + installedActions()
        choice(tr("Smart panel tap action","Действие по нажатию на умный виджет","Амали ламс ба лавҳаи зирак"),
            "panelAction",panelOptions,"prayers")
        setting(tr("Prayer and iqamah countdown", "Намаз и отсчёт до икамата", "Намоз ва ҳисоб то иқомат"), "panelPrayer", true)
        setting(tr("Gregorian date", "Григорианская дата", "Санаи милодӣ"), "panelDate", true)
        setting(tr("Hijri date", "Дата Хиджры", "Санаи ҳиҷрӣ"), "panelHijri", true)
        setting(tr("Clock", "Часы", "Соат"), "panelClock")
        button(tr("Calendar events on the panel", "События календаря на панели", "Рӯйдодҳои тақвим дар лавҳа")) {
            if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 77)
            } else {
                val items = listOf("" to tr("Off", "Выключено", "Хомӯш")) + PanelData.calendars(this@SettingsActivity)
                choose(tr("Choose a calendar", "Выбрать календарь", "Интихоби тақвим"), items.map { it.second },
                    items.indexOfFirst { it.first == Store.text("panelCalendar") }) {
                    save("panelCalendar", items[it].first); render()
                }
            }
        }
        toggle(tr("Weather on the panel", "Погода на панели", "Ҳаво дар лавҳа"), Store.bool("panelWeather")) { enabled ->
            if (!enabled) save("panelWeather", false)
            else AlertDialog.Builder(this@SettingsActivity).setMessage(tr(
                "Weather sends rounded city coordinates to Open-Meteo. Enable weather?",
                "Для прогноза округлённые координаты города передаются Open-Meteo. Включить погоду?",
                "Барои ҳаво координатҳои мудавваршудаи шаҳр ба Open-Meteo фиристода мешаванд. Ҳаво фаъол шавад?"))
                .setPositiveButton(android.R.string.ok) { _, _ -> save("panelWeather", true) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> render() }
                .setOnCancelListener { render() }.show()
        }
        setting(tr("Weather in Fahrenheit", "Погода в градусах Фаренгейта", "Ҳаво бо дараҷаи Фаренҳейт"), "weatherFahrenheit")
        setting(tr("Islamic page on the left", "Исламская страница слева", "Саҳифаи исломӣ аз чап"), "islamicPage", true)
    }

    private fun centerAppearance(body: LinearLayout) = with(body) {
        heading(getString(R.string.center))
        val themes = com.islamiclauncher.app.islamic_tools.MosqueThemes.choices(this@SettingsActivity)
        for (prefix in listOf("center","locker")) {
            if (prefix == "locker") {
                heading(tr("Lock screen", "Экран блокировки", "Экрани қулф"))
                setting(tr("Show prayers on the lock screen", "Показывать намазы на экране блокировки", "Намоиши намозҳо дар экрани қулф"),
                    "showLocker", false, true)
                button(tr("Preview lock screen", "Предпросмотр экрана блокировки", "Пешнамоиши экрани қулф")) {
                    startActivity(Intent(this@SettingsActivity,com.islamiclauncher.app.islamic_tools.PrayerLockerActivity::class.java)
                        .putExtra("preview",true))
                }
            }
            setting(tr("Show background", "Показывать фон", "Намоиши замина"), "${prefix}Backdrop", true)
            choice(tr("Background theme", "Тема фона", "Мавзӯи замина"), "${prefix}Theme", themes, "courtyard")
            button(tr("Choose gallery photo", "Выбрать фото из галереи", "Интихоби акс аз нигористон")) {
                startPicker(if (prefix == "center") 81 else 82, "image/*")
            }
        }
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
            "screenSearch" to ScreenSearch.label(this@SettingsActivity)) + centerSections().toList()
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

    private fun prayer(body: LinearLayout) = with(body) {
        button(tr("Location", "Местоположение", "Макон") + " · " +
            (Store.place()?.label ?: tr("Choose", "Выбрать", "Интихоб"))) { route("locations") }
        choice(tr("Calculation method", "Метод расчёта", "Равиши ҳисоб"), "method", Method.entries.map { it.name to this@SettingsActivity.methodName(it) }, Method.KARACHI.name) { queueRefresh() }
        if (Store.options().method == Method.CUSTOM) {
            for ((key, value, label) in listOf(Triple("fajrAngle", Store.options().fajrAngle, prayerName(Prayer.FAJR)),
                Triple("ishaAngle", Store.options().ishaAngle, prayerName(Prayer.ISHA)))) {
                val title = tr("$label angle, degrees", "Угол $label, градусы", "Кунҷи $label, дараҷа")
                button("$title · $value") {
                    val field = input(title, value.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                    edit(title, listOf(field)) {
                        val angle = field.text.toString().replace(',', '.').toDoubleOrNull()
                        if (angle == null || angle !in 1.0..30.0) { field.error = "1–30"; false }
                        else { save(key, angle, true); render(); true }
                    }
                }
            }
        }
        val asr = listOf(tr("Standard (Shafi’i)", "Стандартный (шафиитский)", "Стандартӣ (шофеӣ)"),
            tr("Hanafi", "Ханафитский", "Ҳанафӣ"))
        button("${prayerName(Prayer.ASR)} · ${asr[if (Store.options().hanafi) 1 else 0]}") {
            choose(prayerName(Prayer.ASR), asr, if (Store.options().hanafi) 1 else 0) {
                save("hanafi", it == 1, true); render()
            }
        }
        choice(tr("High latitudes", "Высокие широты", "Арзҳои баланд"), "highLatitude", listOf(
            "ANGLE" to tr("Angle-based", "По углу", "Аз рӯи кунҷ"), "MIDDLE" to tr("Middle of the night", "Середина ночи", "Нисфи шаб"),
            "SEVENTH" to tr("One seventh of the night", "Одна седьмая ночи", "Як ҳафтуми шаб")), "ANGLE") { queueRefresh() }
        choice(tr("Daylight saving", "Летнее время", "Вақти тобистона"), "daylight", listOf(
            "AUTO" to tr("Time zone rules", "По часовому поясу", "Аз рӯи минтақаи вақт"),
            "STANDARD" to tr("Standard time throughout the year", "Стандартное время круглый год", "Вақти стандартӣ тамоми сол"),
            "ADD_HOUR" to tr("Add one hour to local time", "Добавить один час к местному", "Як соат илова ба вақти маҳаллӣ")), "AUTO") { queueRefresh() }
        setting(tr("Isha: add 30 minutes in Ramadan", "Иша: прибавлять 30 минут в Рамадан", "Хуфтан: дар Рамазон 30 дақиқа илова кунед"), "ramadanExtra", true, true)
        setting(tr("12-hour format", "12-часовой формат", "Шакли 12-соата"), "twelveHour", false, true)
        setting(tr("Show Duha", "Показывать Духа", "Намоиши Зуҳо"), "showDuha", true)
        setting(tr("Show midnight", "Показывать полночь", "Намоиши нисфи шаб"), "showMidnight", true)
        setting(tr("Show Qiyam", "Показывать Киям", "Намоиши Қиём"), "showQiyam", true)
        scale(tr("Hijri correction, days", "Поправка Хиджры, дни", "Ислоҳи ҳиҷрӣ, рӯз"), "hijriOffset", 0, -2..2, true)
        setting(tr("Fixed Dhuhr time", "Фиксированное время Зухра", "Вақти муқаррарии Пешин"), "fixedDhuhr", false, true)
        val dhuhr = tr("Dhuhr time (HH:mm)", "Время Зухра (ЧЧ:ММ)", "Вақти Пешин (СС:ДД)")
        val dhuhrValue = Store.text("dhuhrTime", "12:30")
        button("$dhuhr · $dhuhrValue") {
            val field = input(dhuhr, dhuhrValue)
            edit(dhuhr, listOf(field)) {
                val parsed = runCatching { LocalTime.parse(field.text.toString().trim()) }.getOrNull()
                if (parsed == null) { field.error = "HH:mm"; false }
                else { save("dhuhrTime", parsed.toString(), true); render(); true }
            }
        }
        val friday = tr("Jumu’ah time", "Время Джума", "Вақти Ҷумъа")
        val unset = tr("Not set (same as Dhuhr)", "Не задано (как Зухр)", "Танзим нашудааст (ҳамчун пешин)")
        button("$friday · ${Store.text("friday").ifBlank { unset }}") {
            val field = input(friday, Store.text("friday"))
            edit(friday, listOf(field)) {
                val value = field.text.toString().trim()
                val time = runCatching { LocalTime.parse(value) }.getOrNull()
                if (value.isNotEmpty() && time == null) { field.error = "HH:mm"; false }
                else { save("friday", time?.toString(), true); render(); true }
            }
        }
        heading(tr("Minute adjustments", "Поправки в минутах", "Ислоҳҳо бо дақиқа"))
        Prayer.entries.forEach { prayer -> scale(prayerName(prayer), "offset_$prayer", 0, -180..180, true) }
        button(tr("Azan and alarms", "Азан и будильники", "Азон ва зангҳо")) { route("alarm") }
        Unit
    }

    private fun locations(body: LinearLayout) = with(body) {
        val place = Store.place()
        if (place != null) note(tr("Active: ${place.label} · ${place.zone}", "Активно: ${place.label} · ${place.zone}", "Фаъол: ${place.label} · ${place.zone}"))
        button(tr("Find a city offline", "Найти город офлайн", "Ҷустуҷӯи шаҳр бе интернет")) { cityPicker() }
        button(tr("Country → City", "Страна → Город", "Кишвар → Шаҳр")) { cityPicker(true) }
        button(tr("Use current location", "Использовать текущее местоположение", "Истифодаи макони ҷорӣ")) { locate(true) }
        button(tr("Enter coordinates", "Ввести координаты", "Ворид кардани координатҳо")) { editPlace(null) }
        choice(tr("Location refresh", "Автообновление местоположения", "Навсозии худкори макон"), "locRefresh", listOf(
            "" to tr("Manual", "Вручную", "Дастӣ"),
            "before" to tr("Before prayers", "Перед намазами", "Пеш аз намозҳо"),
            "periodic" to tr("Every three hours", "Раз в три часа", "Ҳар се соат"),
            "wifi" to tr("Every three hours on Wi-Fi", "Раз в три часа по Wi-Fi", "Ҳар се соат бо Wi-Fi")), "") {
            if (it.isNotEmpty() && !LocationRefresh.hasBackground(this@SettingsActivity)) requestLocationAccess()
            LocationRefresh.configure(this@SettingsActivity)
            queueRefresh()
        }
        note(tr("GPS uses the phone time zone", "Для GPS используется часовой пояс телефона", "GPS минтақаи вақти телефонро истифода мебарад") + " · " + ZoneId.systemDefault().id)
        if (Settings.Global.getInt(contentResolver, Settings.Global.AUTO_TIME_ZONE, 0) == 0)
            button(tr("Automatic time zone off. Check before travelling.", "Автоопределение часового пояса выключено. При поездках проверьте время.", "Минтақаи вақти худкор хомӯш аст. Ҳангоми сафар вақтро санҷед.")) {
                openSystem(Intent(Settings.ACTION_DATE_SETTINGS))
            }
        if (Store.text("locRefresh") == "before") note(tr("GPS update scheduled 15 minutes before each prayer",
            "Обновление GPS запланировано за 15 минут до каждого намаза", "Навсозии GPS 15 дақиқа пеш аз ҳар намоз ба нақша гирифта шудааст"))
        if (Store.text("locRefresh").isNotEmpty() && !Store.bool("locationAuto"))
            button(tr("Updates paused for manual city. Switch to GPS", "Обновления приостановлены для ручного города. Перейти на GPS", "Навсозии шаҳри дастӣ боздошта шуд. Ба GPS гузаред")) { locate(true) }
        if (Store.text("locRefresh").isNotEmpty() && !LocationRefresh.hasBackground(this@SettingsActivity)) {
            button(tr("Allow automatic location updates", "Разрешить автообновление местоположения", "Иҷозати навсозии худкори макон")) { requestLocationAccess() }
        }
        val saved = Store.array("locations").objects()
        if (saved.isNotEmpty()) heading(tr("Saved locations", "Сохранённые местоположения", "Маконҳои сабтшуда"))
        saved.forEach { item ->
            val row = runCatching { Store.decodePlace(item) }.getOrNull() ?: return@forEach
            button("${row.label} · ${row.zone.id}") {
                choose(row.label, listOf(tr("Use", "Использовать", "Истифода"), tr("Edit", "Редактировать", "Таҳрир"), tr("Delete", "Удалить", "Ҳазф"))) {
                    when (it) {
                        0 -> activate(row, item.optString("id"), false)
                        1 -> editPlace(item)
                        else -> {
                            Store.write("locations", saved.filterNot { old -> old.optString("id") == item.optString("id") }.jsonArray())
                            if (Store.text("placeId") == item.optString("id")) {
                                Store.change("place" to null, "placeId" to null, "locationAuto" to false)
                                queueRefresh()
                            }
                            render()
                        }
                    }
                }
            }
        }
        Unit
    }

    @Suppress("DEPRECATION")
    private fun cityPicker(browse: Boolean = false) = startActivityForResult(
        Intent(this, CityPickerActivity::class.java).putExtra("browse", browse), 78)

    private fun activate(place: Place, id: String?, automatic: Boolean) {
        val previous = Store.array("locations").objects()
        val duplicate = previous.firstOrNull { runCatching { Store.decodePlace(it) == place }.getOrDefault(false) }
        val key = id ?: duplicate?.optString("id") ?: UUID.randomUUID().toString()
        val replacement = Store.encodePlace(place).put("id", key)
        Store.write("locations", (previous.filterNot { it.optString("id") == key } + replacement).jsonArray())
        Store.change("place" to Store.encodePlace(place), "placeId" to key, "locationAuto" to automatic)
        LocationRefresh.configure(this)
        queueRefresh()
        render()
    }

    private fun editPlace(existing: JSONObject?) {
        val previous = existing?.let { runCatching { Store.decodePlace(it) }.getOrNull() }
        val signed = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val name = input(tr("Name", "Название", "Ном"), previous?.label.orEmpty())
        val lat = input(tr("Latitude", "Широта", "Арз"), previous?.latitude?.toString().orEmpty(), signed)
        val lon = input(tr("Longitude", "Долгота", "Тӯл"), previous?.longitude?.toString().orEmpty(), signed)
        val zone = input(tr("Time zone, e.g. Asia/Dushanbe", "Часовой пояс, например Asia/Dushanbe", "Минтақаи вақт, масалан Asia/Dushanbe"),
            previous?.zone?.id ?: ZoneId.systemDefault().id)
        edit(tr("Coordinates and time zone", "Координаты и часовой пояс", "Координатҳо ва минтақаи вақт"), listOf(name, lat, lon, zone)) {
            val a = lat.text.toString().replace(',', '.').toDoubleOrNull()
            val b = lon.text.toString().replace(',', '.').toDoubleOrNull()
            val z = runCatching { ZoneId.of(zone.text.toString().trim()) }.getOrNull()
            val label = name.text.toString().trim().take(100)
            when {
                label.isBlank() -> { name.error = tr("Enter a name", "Введите название", "Номро ворид кунед"); false }
                a == null || a !in -90.0..90.0 -> { lat.error = "−90…90"; false }
                b == null || b !in -180.0..180.0 -> { lon.error = "−180…180"; false }
                z == null -> { zone.error = tr("Unknown time zone", "Неизвестный часовой пояс", "Минтақаи вақт номаълум"); false }
                else -> { activate(Place(label, a, b, z), existing?.optString("id"), false); true }
            }
        }
    }

    private fun requestLocationAccess() {
        if (!LocationRefresh.hasForeground(this)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 75)
        } else if (Build.VERSION.SDK_INT == 29) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 76)
        } else if (Build.VERSION.SDK_INT >= 30) {
            AlertDialog.Builder(this).setMessage(tr("In app permissions, allow location all the time to update prayer times in the background.",
                "Разрешите доступ к местоположению «В любом режиме», чтобы обновлять расписание в фоне.",
                "Барои нав кардани ҷадвал дар замина дастрасии маконро ҳамеша иҷозат диҳед."))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                    openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
                }.show()
        }
    }

    @Suppress("DEPRECATION")
    private fun locate(request: Boolean) {
        if (!LocationRefresh.hasForeground(this)) {
            if (request) {
                attemptedLocation = true
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 75)
            }
            return
        }
        val manager = getSystemService(LocationManager::class.java)
        val providers = manager.getProviders(true).filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
        val last = providers.mapNotNull { try { manager.getLastKnownLocation(it) } catch (_: SecurityException) { null } }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 600000) { useLocation(last); return }
        if (providers.isEmpty()) {
            message(tr("Turn on Android location services.", "Включите геолокацию Android.", "Ҷойгиршавии Android-ро фаъол кунед."))
            return
        }
        cancelLocate()
        val listener = CompatibleLocationListener { fix -> cancelLocate(); useLocation(fix) }
        locationListener = listener
        providers.forEach { source ->
            try { manager.requestSingleUpdate(source, listener, Looper.getMainLooper()) }
            catch (_: SecurityException) { /* Access can be revoked while the screen is open. */ }
        }
        message(tr("Finding location…", "Определяю местоположение…", "Макони ҷорӣ ҷустуҷӯ мешавад…"))
        handler.postDelayed({
            if (locationListener === listener) {
                cancelLocate()
                message(tr("No recent location fix. Choose a city or enter coordinates.",
                    "Не удалось получить текущие координаты. Выберите город или введите их вручную.",
                    "Координатҳо ёфт нашуданд. Шаҳрро интихоб кунед ё координатҳоро ворид кунед."))
            }
        }, 18000)
    }

    private fun cancelLocate() {
        locationListener?.let { getSystemService(LocationManager::class.java).removeUpdates(it) }
        locationListener = null
    }

    private fun useLocation(location: Location) = activate(
        Place(tr("Device location", "Местоположение устройства", "Макони дастгоҳ"), location.latitude, location.longitude, ZoneId.systemDefault()),
        Store.text("placeId").takeIf { it.isNotEmpty() && Store.bool("locationAuto") }, true)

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

    @Deprecated("Framework result callback")
    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, result: IntArray) {
        super.onRequestPermissionsResult(request, permissions, result)
        if (request == 75 && attemptedLocation) {
            attemptedLocation = false
            locate(false)
        }
        LocationRefresh.configure(this)
        queueRefresh()
        render()
    }

    private fun alarm(body: LinearLayout) = with(body) {
        button(tr("Test alarm sound", "Проверить сигнал будильника", "Санҷиши садои занг")) {
            val test = Event("wakeTest", "ring", tr("Test alarm", "Проверка будильника", "Санҷиши занг"), Prayer.FAJR)
            val original = PrayerAlarms.intent(this@SettingsActivity, test)
            val service = Intent(this@SettingsActivity, AzanService::class.java).setData(original.data).putExtras(original).putExtra("preview", true)
            runCatching { startForegroundService(service) }.onFailure {
                message(tr("Could not start the alarm test", "Не удалось проверить сигнал", "Санҷиши занг муяссар нашуд"))
            }
        }
        setting(tr("Persistent prayer notification", "Постоянное уведомление о намазах", "Огоҳии доимии намозҳо"), "status", false, true)
        setting(tr("Full-screen alarm on lock screen", "Полноэкранное оповещение на экране блокировки", "Огоҳии пурра дар экрани қулф"), "fullScreen", true)
        setting(tr("Gradually increase volume", "Плавно увеличивать громкость", "Оҳиста баланд кардани садо"), "fade")
        setting(tr("Play in silent mode", "Воспроизводить в беззвучном режиме", "Садо дар ҳолати хомӯшӣ"), "allowSilent")
        setting(tr("Stop when turned face down", "Остановить переворотом экраном вниз", "Боздоштан бо чаппа кардани телефон"), "flipStop")
        setting(tr("Dua after Azan", "Дуа после азана", "Дуо пас аз азон"), "dua")
        setting(tr("Shuffle selected files", "Случайный файл из списка", "Сабти тасодуфӣ аз рӯйхат"), "randomAzan")
        scale(tr("Azan volume", "Громкость азана", "Баландии азон"), "azanVolume", 7, 1..10)
        scale(tr("Alarm volume", "Громкость будильника", "Баландии занг"), "wakeVolume", 7, 1..10)
        scale(tr("Snooze, minutes", "Отложить, минуты", "Мавқуф гузоштан, дақиқа"), "snooze", 5, 1..30)
        scale(tr("Remove regular notifications after minutes (0 = keep)", "Удалять обычные уведомления через минуты (0 = оставить)",
            "Огоҳиҳои одиро пас аз дақиқаҳо ҳазф кунед (0 = нигоҳ доред)"), "notificationLife", 0, 0..120)
        requiredPrayers.forEach { prayer ->
            button(prayerName(prayer)) { route("prayer:${prayer.name}") }
        }
        button(tr("Listen to built-in sounds", "Прослушать встроенные звуки", "Шунидани садоҳои дохилӣ")) {
            val clips = PrayerSounds.choices(this@SettingsActivity)
            choose(tr("Built-in sounds", "Встроенные звуки", "Садоҳои дохилӣ"), clips.map { it.second }) { previewSound(clips[it].first) }
        }
        val choices = alertModes()
        heading(tr("Wake-up alarms · −1 turns an alarm off", "Будильники · −1 выключает будильник", "Зангҳо · −1 зангро хомӯш мекунад"))
        choice(tr("Alarm sound", "Сигнал будильника", "Садои занг"), "wakeMode", choices.filter { it.first in listOf("signal", "vibrate", "custom") }, "signal")
        audioFiles(this, "wakeFiles")
        for (index in 1..5) scale(tr("Fajr alarm $index · minutes before", "Будильник Фаджр $index · минут до", "Занги бомдод $index · дақиқа пеш"),
            "wake$index", -1, -1..240, true)
        scale(tr("Suhoor · minutes before Fajr", "Сухур · минут до Фаджра", "Саҳарӣ · дақиқа пеш аз бомдод"), "wakeSuhoor", -1, -1..240, true)
        scale(tr("Sunrise · minutes before", "Восход · минут до", "Тулӯи офтоб · дақиқа пеш"), "sunriseAlert", -1, -1..240, true)
        scale(tr("Qiyam · minutes before", "Киям · минут до", "Қиём · дақиқа пеш"), "wakeQiyam", -1, -1..240, true)
        button(tr("Check Android permissions", "Проверить разрешения Android", "Санҷиши иҷозатҳои Android")) { route("permissions") }
        Unit
    }

    private fun alertModes() = listOf(
        "none" to tr("Off", "Выключено", "Хомӯш"), "azan" to tr("Azan", "Азан", "Азон"),
        "takbir" to tr("Takbir", "Такбир", "Такбир"), "signal" to tr("Short signal", "Короткий сигнал", "Сигнали кӯтоҳ"),
        "vibrate" to tr("Vibration", "Вибрация", "Ларзиш"),
        "quiet" to tr("Silent notification", "Тихое уведомление", "Огоҳии бесадо"),
        "custom" to tr("Audio files", "Аудиофайлы", "Сабтҳои овозӣ"))

    private fun prayerDetails(body: LinearLayout, prayer: Prayer) = with(body) {
        choice(tr("Alert mode", "Режим оповещения", "Ҳолати огоҳӣ"), "azan_$prayer", alertModes(), "none") { queueRefresh() }
        soundChoice(this, tr("Azan recording", "Запись азана", "Сабти азон"), "mainSound_$prayer", if (prayer == Prayer.FAJR) "fajr" else "azan", false)
        audioFiles(this, "files_$prayer")
        scale(tr("Prior notification, minutes (0 = off)", "За сколько минут уведомить (0 = выкл.)", "Огоҳӣ чанд дақиқа пеш (0 = хомӯш)"),
            "before_$prayer", 0, 0..180, true)
        soundChoice(this, tr("Sound before azan", "Звук до азана", "Садо пеш аз азон"), "beforeSound_$prayer", "notification")
        scale(tr("Iqamah, minutes after (0 = off)", "Икамат через минуты (0 = выкл.)", "Иқомат пас аз дақиқаҳо (0 = хомӯш)"),
            "after_$prayer", 0, 0..180, true)
        soundChoice(this, tr("Iqamah sound", "Звук икамата", "Садои иқомат"), "iqamaSound_$prayer", "iqama")
        heading(tr("Automatic silence", "Авто-тишина", "Хомӯшии худкор"))
        scale(tr("Start offset, minutes", "Смещение начала, минут", "Фарқи оғоз, дақиқа"), "quietOffset_$prayer", 0, -180..180, true)
        scale(tr("Duration, minutes (0 = off)", "Длительность, минут (0 = выкл.)", "Давомнокӣ, дақиқа (0 = хомӯш)"), "quietLength_$prayer", 0, 0..240, true)
    }

    private fun soundChoice(body: LinearLayout, title: String, key: String, default: String, allowDocument: Boolean = true) {
        val values = PrayerSounds.choices(this)
        val document = tr("Choose MP3, OGG or M4A", "Выбрать MP3, OGG или M4A", "Интихоби MP3, OGG ё M4A")
        val current = Store.text(key, default)
        val label = values.firstOrNull { it.first == current }?.second ?: document
        body.button("$title · $label") {
            choose(title, values.map { it.second } + if (allowDocument) listOf(document) else emptyList(),
                values.indexOfFirst { it.first == current }) { index ->
                if (index == values.size) {
                    audioKey = key
                    startPicker(79, "audio/*")
                } else {
                    save(key, values[index].first, true)
                    render()
                }
            }
        }
    }

    private fun previewSound(key: String) {
        val sample = PrayerSounds.builtIn[key] ?: return
        val original = PrayerAlarms.intent(this, Event("soundPreview", "ring", PrayerSounds.name(this, key)))
        startForegroundService(Intent(this, AzanService::class.java).setData(original.data)
            .putExtras(original).putExtra("preview", true).putExtra("sample", sample))
    }

    private fun audioFiles(body: LinearLayout, key: String) {
        val current = runCatching { JSONArray(Store.text(key, "[]")) }.getOrDefault(JSONArray())
        val count = current.length()
        body.button(tr("Choose audio files ($count)", "Выбрать аудиофайлы ($count)", "Интихоби сабтҳо ($count)")) {
            audioKey = key
            startPicker(73, "audio/*", multiple = true)
        }
        if (count > 0) body.button(tr("Clear audio file selection", "Очистить список аудиофайлов", "Тоза кардани рӯйхати сабтҳо")) {
            save(key, null); render()
        }
    }

    private fun quiet(body: LinearLayout) = with(body) {
        if (!PrayerAlarms.isExact(this@SettingsActivity)) button(tr(
            "Allow exact alarms to avoid delayed sound restoration", "Разрешите точные будильники, иначе звук может вернуться позже", "Барои сари вақт баргаштани садо зангҳои дақиқро иҷозат диҳед")) { route("permissions") }
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.isNotificationPolicyAccessGranted) button(tr("Grant Do Not Disturb access", "Разрешить доступ к «Не беспокоить»",
            "Додани иҷозати «Халал нарасонед»")) { openSystem(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        setting(tr("Sound when switching silence mode", "Звук переключения авто-тишины", "Садои гузариши хомӯшии худкор"), "quietSwitchSound")
        setting(tr("Use vibration instead of silence", "Использовать вибро вместо тишины", "Истифодаи ларзиш ба ҷойи хомӯшӣ"), "quietVibrate")
        toggle(tr("Silence incoming calls during prayers", "Отключать звук входящих во время намаза", "Хомӯш кардани зангҳои даромад дар намоз"),
            Store.bool("screenCalls")) {
            save("screenCalls", it)
            if (it && Build.VERSION.SDK_INT >= 29) {
                val roles = getSystemService(RoleManager::class.java)
                if (roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING))
                    openSystem(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
            }
        }
        val slots = requiredPrayers.map { it.name to prayerName(it) } +
            listOf("FRIDAY" to tr("Jumu’ah", "Джума", "Ҷумъа"), "TARAWIH" to tr("Tarawih", "Таравих", "Таровеҳ"))
        slots.forEach { (key, title) ->
            heading(title)
            scale(tr("Start offset, minutes", "Смещение начала, минут", "Фарқи оғоз, дақиқа"), "quietOffset_$key", 0, -180..180, true)
            scale(tr("Duration, minutes (0 = off)", "Длительность, минут (0 = выкл.)", "Давомнокӣ, дақиқа (0 = хомӯш)"), "quietLength_$key", 0, 0..240, true)
        }
        button(tr("Restore previous sound profile", "Вернуть прежний звуковой профиль", "Барқарории ҳолати садои пеш")) {
            Silence.reconcile(this@SettingsActivity, true)
            render()
        }
        heading(tr("Recent changes", "Последние переключения", "Тағйироти охир"))
        Store.array("silenceLog").objects().take(25).forEach { line ->
            val stamp = runCatching { Instant.parse(line.optString("time")).atZone(ZoneId.systemDefault()) }.getOrNull()
            note("${stamp?.toLocalDate() ?: ""} ${stamp?.let { time(it) }.orEmpty()} · ${line.optString("text")}")
        }
        Unit
    }

    private fun reminders(body: LinearLayout) = with(body) {
        val items = listOf(
            "fastWhite" to tr("Fast on the White Days (13–15)", "Пост в белые дни (13–15)", "Рӯзаи рӯзҳои сафед (13–15)"),
            "fastMonThu" to tr("Fast on Mondays and Thursdays", "Пост в понедельник и четверг", "Рӯзаи душанбе ва панҷшанбе"),
            "fastArafa" to tr("Fast on the Day of Arafah", "Пост в день Арафа", "Рӯзаи рӯзи Арафа"),
            "fastAshura" to tr("Fast on Ashura", "Пост в день Ашура", "Рӯзаи Ошӯро"),
            "fastShawwal" to tr("Six days of Shawwal", "Шесть дней Шавваля", "Шаш рӯзи Шаввол"),
            "fastDhulHijjah" to tr("First nine days of Dhul Hijjah", "Первые девять дней Зуль-хиджа", "Нӯҳ рӯзи аввали Зулҳиҷҷа"),
            "kahf" to tr("Read Al-Kahf on Fridays", "Аль-Кахф по пятницам", "Сураи Каҳф рӯзи ҷумъа"),
            "dhikrMorning" to tr("Morning dhikr", "Утренние зикры", "Зикрҳои саҳар"),
            "dhikrEvening" to tr("Evening dhikr", "Вечерние зикры", "Зикрҳои шом"),
            "dhikrAfter" to tr("Dhikr after prayer", "Зикры после намаза", "Зикрҳо пас аз намоз"),
            "dhikrBed" to tr("Dhikr before sleep", "Зикры перед сном", "Зикрҳо пеш аз хоб"))
        items.forEach { (id, label) -> setting(label, id, false, true) }
        scale(tr("Dhikr delay after iqamah or prayer start (min)", "Зикры через минут после икамата или начала намаза", "Зикрҳо баъди иқомат ё оғози намоз (дақ)"), "dhikrDelay", 10, 1..120, true)
        requiredPrayers.forEach { prayer ->
            setting(tr("Dhikr", "Зикры", "Зикрҳо") + " · " + prayerName(prayer), "dhikrAfter_$prayer", true, true)
        }
        heading(tr("Custom reminders", "Пользовательские напоминания", "Ёдраскуниҳои шахсӣ"))
        button(tr("Add custom reminder", "Добавить своё напоминание", "Иловаи ёдраскунии шахсӣ")) { editReminder(null) }
        val rows = Store.array("reminders").objects()
        rows.forEach { item ->
            val title = item.optString("title")
            button(title + " · " + prayerName(Store.readEnum(item.optString("prayer"), Prayer.FAJR)) + " · ${item.optInt("offset")}") {
                choose(title, listOf(tr("Edit", "Редактировать", "Таҳрир"), tr("Delete", "Удалить", "Ҳазф"))) { option ->
                    if (option == 0) editReminder(item)
                    else {
                        Store.write("reminders", rows.filterNot { it.optString("id") == item.optString("id") }.jsonArray())
                        queueRefresh(); render()
                    }
                }
            }
        }
        Unit
    }

    private fun editReminder(record: JSONObject?) {
        val title = tr("Reminder", "Напоминание", "Ёдраскунӣ")
        val options = Prayer.entries
        choose(tr("Reference prayer", "Намаз для привязки", "Намози асосӣ"), options.map(::prayerName),
            options.indexOfFirst { it.name == record?.optString("prayer") }) { index ->
            val days = DayOfWeek.entries
            val mask = record?.optInt("days", 127) ?: 127
            val checks = days.map { mask and (1 shl (it.value - 1)) != 0 }.toBooleanArray()
            AlertDialog.Builder(this).setTitle(tr("Days of week", "Дни недели", "Рӯзҳои ҳафта"))
                .setMultiChoiceItems(days.map { it.getDisplayName(java.time.format.TextStyle.FULL, language()) }.toTypedArray(), checks) { _, which, checked -> checks[which] = checked }
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    if (!checks.any { it }) {
                        message(tr("Choose at least one day", "Выберите хотя бы один день", "Ақаллан як рӯзро интихоб кунед"))
                    } else {
                        val name = input(tr("Reminder name", "Название напоминания", "Номи ёдраскунӣ"), record?.optString("title").orEmpty())
                        val offset = input(tr("Minutes: negative before, positive after", "Минуты: со знаком минус до, со знаком плюс после",
                            "Дақиқа: манфӣ пеш, мусбат пас"), (record?.optInt("offset") ?: 0).toString(),
                            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED)
                        edit(title, listOf(name, offset)) {
                            val label = name.text.toString().trim().take(120)
                            val delta = offset.text.toString().trim().toIntOrNull()
                            if (label.isBlank()) {
                                name.error = tr("Enter a name", "Введите название", "Номро ворид кунед")
                                false
                            } else if (delta == null || delta !in -240..240) { offset.error = "−240…240"; false }
                            else {
                                val id = record?.optString("id") ?: UUID.randomUUID().toString()
                                val dayMask = checks.indices.sumOf { if (checks[it]) 1 shl it else 0 }
                                val row = JSONObject().put("id", id).put("title", label).put("offset", delta)
                                    .put("prayer", options[index].name).put("days", dayMask)
                                Store.write("reminders", (Store.array("reminders").objects().filterNot { it.optString("id") == id } + row).jsonArray())
                                queueRefresh(); render(); true
                            }
                        }
                    }
                }.show()
        }
    }

    private fun packageUri() = Uri.parse("package:$packageName")

    private fun permissions(body: LinearLayout) = with(body) {
        notificationAccess(this)
        val notify = getSystemService(NotificationManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        fun status(condition: Boolean) = if (condition) tr("allowed", "разрешено", "иҷозат дода шуд")
        else tr("not allowed", "не разрешено", "иҷозат дода нашуд")
        button(tr("Notifications", "Уведомления", "Огоҳиҳо") + " · " + status(notify.areNotificationsEnabled())) {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 74)
            else openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        button(tr("Exact alarms", "Точные будильники", "Зангҳои дақиқ") + " · " + status(PrayerAlarms.isExact(this@SettingsActivity))) {
            if (Build.VERSION.SDK_INT >= 31) openSystem(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri()))
        }
        if (!PrayerAlarms.isExact(this@SettingsActivity)) note(tr("Android can delay scheduled alerts until exact alarms are allowed.",
            "Android может задерживать оповещения, пока точные будильники не разрешены.",
            "То иҷозати зангҳои дақиқ Android метавонад огоҳиҳоро дертар диҳад."))
        if (Build.VERSION.SDK_INT >= 34) button(tr("Full-screen alarms", "Полноэкранные будильники", "Зангҳои пурраэкран") +
            " · " + status(notify.canUseFullScreenIntent())) {
            openSystem(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri()))
        }
        button(tr("Do Not Disturb access", "Доступ к «Не беспокоить»", "Дастрасӣ ба «Халал нарасонед»") +
            " · " + status(notify.isNotificationPolicyAccessGranted)) {
            openSystem(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        button(tr("Unrestricted battery use", "Без ограничений батареи", "Батарея бе маҳдудият") + " · " +
            status(power.isIgnoringBatteryOptimizations(packageName))) {
            openSystem(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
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
                    Store.validate(profile)
                    checkpoint()
                    Store.restore(profile)
                    afterReplacement(false)
                }) { recreate() }
            }
        }
    }

    private fun afterReplacement(reset: Boolean) {
        Silence.reconcile(this, true)
        PrayerAlarms.cancelSnoozes(this)
        runCatching { android.appwidget.AppWidgetHost(this, 174).deleteHost() }
        if (reset) {
            recovery.delete()
            File(filesDir, "launcher.ttf").delete()
        }
        Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).remove("activeLayoutProfile").apply()
        LocationRefresh.configure(this)
        PrayerAlarms.refresh(applicationContext)
        if (Build.VERSION.SDK_INT >= 33) {
            val tag = Store.text("language").takeIf { it in listOf("ru", "tg", "en") }.orEmpty()
            getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
    }

    private fun backup(body: LinearLayout) = with(body) {
        button(tr("Named layout profiles","Именованные профили разметки","Профилҳои номдори тарҳ")) { route("layoutProfiles") }
        note(tr("JSON profile (up to 16 MiB). Transfer photos, custom icons, fonts and audio separately and select them again. Reconnect widgets after importing.",
            "Профиль JSON до 16 МБ. Перенесите фотографии, свои значки, шрифт и аудио отдельно и выберите их заново. После импорта подключите виджеты повторно.",
            "Профили JSON то 16 МБ. Аксҳо, нишонаҳо, ҳуруф ва садоҳоро алоҳида гузаронед ва боз интихоб кунед. Виҷетҳоро дубора пайваст кунед."))
        if (recovery.isFile) button(tr("Undo last import", "Вернуть профиль до импорта", "Барқарории профили пеш аз воридот")) {
            profileTask({ JSONObject(recovery.readText()) }, ::restoreProfile)
        }
        button(tr("Export profile", "Экспортировать профиль", "Содир кардани профил")) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "Islamic-Launcher-profile.json"), 70)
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
            startActivity(Intent(this@SettingsActivity, com.islamiclauncher.app.launcher.HomeActivity::class.java)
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
                78 -> activate(Store.decodePlace(JSONObject(data.getStringExtra("place") ?: return)), null, false)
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
                81, 82 -> {
                    val uri = data.data ?: return
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val prefix = if (requestCode == 81) "center" else "locker"
                    Store.change("${prefix}Photo" to uri.toString(), "${prefix}Theme" to "photo", "${prefix}Backdrop" to true)
                    render()
                }
                79 -> {
                    val key = audioKey ?: return
                    val uri = data.data ?: return
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    save(key, uri.toString(), true)
                    render()
                }
                73 -> {
                    val key = audioKey ?: return
                    val clip = data.clipData
                    val selected = if (clip == null) listOfNotNull(data.data) else (0 until clip.itemCount).map { clip.getItemAt(it).uri }
                    selected.forEach { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    save(key, JSONArray(selected.map { it.toString() }).toString())
                    render()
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
