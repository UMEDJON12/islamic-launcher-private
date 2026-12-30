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
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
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
import com.tjlauncher.app.launcher.ReaderFocus
import com.tjlauncher.app.launcher.ShortcutIcons
import com.tjlauncher.app.launcher.dockFits
import com.tjlauncher.app.launcher.hasScreenReader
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
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("page")) {
            page = intent.getStringExtra("page").orEmpty()
            history.clear()
            render()
        }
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

    private val readerFocus = ReaderFocus()
    private val scrollPositions = mutableMapOf<String, Int>()
    private val selectedRows = mutableMapOf<String, String>()
    private var renderedPage: String? = null
    private var settingsScroll: ScrollView? = null

    private fun render() {
        clearGestureRows()
        renderedPage?.let { old ->
            settingsScroll?.let { scrollPositions[old] = it.scrollY }
            lastSettingTitle?.let { selectedRows[old] = it }
        }
        lastSettingTitle = null
        renderedPage = page
        readerFocus.cancel()
        val editor = MenuKind.entries.firstOrNull { it.preference == page }
        val title = editor?.let(::editorTitle) ?: when (page) {
            "menus" -> menusTitle()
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
        if (editor != null) editMenu(body, editor) else when (page) {
            "menus" -> MenuKind.entries.forEach { kind ->
                body.settingRow(editorTitle(kind), explanation(kind.preference)) { route(kind.preference) }
            }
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
        val scroll = body.parent as ScrollView
        settingsScroll = scroll
        val offset = scrollPositions[page] ?: 0
        if (offset > 0) scroll.post { scroll.scrollTo(0, offset) }
        if (hasScreenReader()) {
            readerFocus.observe(body)
            selectedRows[page]?.let { label ->
                readerFocus.afterLayout(body) { body.findViewWithTag<android.view.View>(label) }
            }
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
            val key = when (page) { "dock" -> "dockSection"; "theme" -> "appearance"; else -> page }
            settingRow(label, explanation(key), icon = icon) { route(page) }
        }
        val launcher = section(tr("Launcher", "Лаунчер", "Лаунчер"), R.drawable.ui_home)
        launcher.item("home", R.drawable.ui_home, tr("Home screen", "Рабочий стол", "Мизи корӣ"))
        launcher.item("dock", R.drawable.ui_up, tr("Dock", "Док-бар", "Лавҳаи поён"))
        launcher.item("drawer", R.drawable.ui_alphabet, tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо"))
        launcher.item("theme", R.drawable.ui_moon, tr("Theme, icons and text", "Тема, значки и текст", "Мавзуъ, нишонаҳо ва матн"))
        launcher.item("menus", R.drawable.ui_settings, menusTitle())
        launcher.item("gestures", R.drawable.ui_settings, tr("Gestures and app lock", "Жесты и блокировка приложений", "Имову ишора ва қулфи барномаҳо"))
        launcher.item("screenSearch", R.drawable.ui_screen_search, ScreenSearch.label(this@SettingsActivity))

        val system = section(tr("System", "Система", "Система"), R.drawable.ui_settings)
        system.item("accessibility", R.drawable.ui_book, tr("Accessibility", "Доступность", "Дастрасӣ"))
        system.settingRow(tr("App updates", "Обновления приложения", "Навсозии барнома"), explanation("updates"), icon = R.drawable.ui_next) {
            startActivity(Intent(this@SettingsActivity, com.tjlauncher.app.updates.UpdatesActivity::class.java))
        }
        system.item("diagnostics", R.drawable.ui_settings, tr("Diagnostics", "Диагностика", "Ташхис"))
        system.settingRow(tr("Choose the default launcher", "Выбрать лаунчер по умолчанию",
            "Интихоби лаунчери пешфарз"), explanation("defaultHome"), icon = R.drawable.ui_home) { requestHomeRole() }
        system.item("permissions", R.drawable.ui_settings, tr("Android permissions", "Разрешения Android", "Иҷозатҳои Android"))
        system.item("backup", R.drawable.ui_book, tr("Backup and reset", "Резервная копия и сброс", "Нусхаи эҳтиётӣ ва барқарорӣ"))
        system.settingRow(tr("Run setup wizard", "Мастер настройки", "Роҳнамои танзим"), explanation("wizard"), icon = R.drawable.ui_next) {
            startActivity(Intent(this@SettingsActivity, OnboardingActivity::class.java))
        }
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
        if (Build.VERSION.SDK_INT >= 33) settingRow(tr("Add tile", "Добавить плитку", "Илова кардани сафҳа"),
            tr("Pin screen search to Android Quick Settings.", "Закрепите поиск по экрану в шторке Android.", "Ҷустуҷӯи экранро дар танзимоти зуди Android ҷойгир кунед.")) {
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
            toggle(label, Store.bool(key), explanation(key)) { value ->
                save(key, value)
                LauncherAccessibility.connected?.updateSearchMethods()
                if (value && LauncherAccessibility.connected == null) openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        serviceOption(tr("Accessibility navigation button", "Кнопка спецвозможностей", "Тугмаи имкониятҳои махсус"), "screenSearchAccessButton")
        serviceOption(tr("Hold the bottom screen edge", "Удержание у нижнего края", "Нигоҳ доштан дар канори поён"), "screenSearchHold")
        settingRow(tr("Accessibility shortcut settings", "Настроить ярлык спецвозможностей", "Танзими миёнабури дастрасӣ"),
            tr("Choose an available shortcut in Android settings.", "Выберите доступный ярлык в настройках Android.", "Дар танзимоти Android миёнабури дастрасро интихоб кунед.")) {
            openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        setting(tr("Button in the launcher search bar", "Кнопка в строке поиска", "Тугма дар ҷустуҷӯи лаунчер"), "screenSearchBar")
        settingRow(tr("Test search launch", "Проверить запуск поиска", "Санҷиши оғоз"),
            tr("Open search now to check how it works on this phone.", "Запустите поиск и проверьте, как он работает на этом телефоне.", "Ҷустуҷӯро оғоз карда, корашро дар ин телефон санҷед."), icon = R.drawable.ui_screen_search) {
            ScreenSearch.launch(this@SettingsActivity)
        }
        settingRow(tr("Default digital assistant", "Помощник по умолчанию", "Ёвари пешфарз"),
            tr("Choose which assistant handles search requests.", "Выберите помощника, который будет выполнять поиск.", "Ёвареро интихоб кунед, ки ҷустуҷӯро иҷро кунад.")) {
            if (!runCatching { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }.isSuccess)
                openSystem(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }

    private fun LinearLayout.setting(title: String, key: String, initial: Boolean = false) {
        toggle(title, Store.bool(key, initial), explanation(key)) { save(key, it) }
    }

    private fun LinearLayout.scale(title: String, key: String, initial: Int, range: IntRange) {
        val value = Store.int(key, initial).coerceIn(range)
        val disableable = initial == -1 && range.first == -1
        val off = tr("Off", "Выключено", "Хомӯш")
        val shown = if (disableable && value == -1) off else value.toString()
        fun set(newValue: Int) {
            if (key in setOf("dockPages", "dockRows", "dockColumns", "homeColumns")) {
                fun valueOf(name: String, default: Int) = if (name == key) newValue else Store.int(name, default)
                val nextRows = valueOf("dockRows", 1).coerceIn(1, 3)
                val nextHomeCols = valueOf("homeColumns", 4).coerceIn(2, 7)
                val nextCols = if (key == "dockColumns") newValue.coerceIn(2, 7)
                    else Store.int("dockColumns", nextHomeCols).coerceIn(2, 7)
                val nextPages = valueOf("dockPages", 1).coerceIn(1, 5)
                if (!dockFits(Store.array("home").objects(), nextPages, nextRows, nextCols)) {
                    feedback(tr("Move or resize items on the affected dock pages first",
                        "Сначала перенесите или уменьшите лишние элементы со страниц док-бара",
                        "Аввал миёнабурҳо ва виҷетҳои зиёдатиро аз лавҳа кӯчонед ё хурд кунед"))
                    return
                }
            }
            save(key, newValue)
            render()
        }
        settingRow(title, explanation(key), shown) {
            if (disableable) choose(title, listOf(off, tr("Set minutes", "Задать минуты", "Танзими дақиқаҳо")), if (value == -1) 0 else 1) {
                if (it == 0) set(-1) else number(title, value.coerceAtLeast(0), 0..range.last, ::set)
            } else number(title, value, range, ::set)
        }
    }

    private fun LinearLayout.choice(title: String, key: String, choices: List<Pair<String, String>>, initial: String,
                                    changed: (String) -> Unit = {}) {
        val current = Store.text(key, initial)
        settingRow(title, explanation(key), choices.firstOrNull { it.first == current }?.second ?: choices.first().second) {
            choose(title, choices.map { it.second }, choices.indexOfFirst { it.first == current }) {
                val value = choices[it].first
                save(key, value)
                changed(value)
                if (!isFinishing) render()
            }
        }
    }

    private fun swatch(hex: String) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(dp(20), dp(20))
        setStroke(dp(1), Color.GRAY)
        setColor(runCatching { Color.parseColor(hex) }.getOrDefault(Color.TRANSPARENT))
    }

    private fun LinearLayout.color(title: String, key: String, initial: String) {
        val current = namedColor(Store.text(key, initial))
        fun label(color: NamedColor) = tr(color.en, color.ru, color.tg)
        settingRow(title, explanation(key), label(current)) {
            val custom = tr("Custom color (HEX)…", "Свой цвет (HEX)…", "Ранги дигар (HEX)…")
            val labels = colorPalette.map(::label) + custom
            val selected = colorPalette.indexOf(current).let { if (it < 0) labels.lastIndex else it }
            val adapter = object : ArrayAdapter<String>(this@SettingsActivity,
                android.R.layout.simple_list_item_single_choice, labels) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val row = super.getView(position, convertView, parent) as CheckedTextView
                    val hex = colorPalette.getOrNull(position)?.hex?.ifEmpty { initial }
                        ?: current.hex.takeIf { selected == position }
                    row.setCompoundDrawablesRelativeWithIntrinsicBounds(hex?.let(::swatch), null, null, null)
                    row.compoundDrawablePadding = dp(12)
                    row.setSingleLine(false)
                    row.minHeight = dp(52)
                    row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    if (position == labels.lastIndex && selected == position) row.text = label(current) + " — " + custom
                    return row
                }
            }
            val dialog = AlertDialog.Builder(this@SettingsActivity).setTitle(title)
                .setSingleChoiceItems(adapter, selected) { dialog, index ->
                    dialog.dismiss()
                    if (index < colorPalette.size) {
                        save(key, colorPalette[index].hex.ifEmpty { initial })
                        render()
                    } else {
                        val field = input(title, current.hex)
                        edit(title, listOf(field)) {
                            val value = field.text.toString().trim()
                            if (!Regex("#[0-9A-Fa-f]{6}").matches(value)) {
                                field.error = "#RRGGBB"
                                false
                            } else {
                                save(key, value)
                                render()
                                true
                            }
                        }
                    }
                }.setNegativeButton(android.R.string.cancel, null).show()
            dialog.window?.let { applyNavigationAppearance(it) }
        }
        val line = getChildAt(childCount - 1) as LinearLayout
        line.addView(View(this@SettingsActivity).apply {
            background = swatch(current.hex)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) })
    }

    private fun accessibility(body: LinearLayout) = with(body) {
        setting(tr("Announce app drawer and home screen pages", "Озвучивать меню приложений и страницы главного экрана",
            "Эълони менюи барномаҳо ва саҳифаҳои экрани асосӣ"), "announceNavigation", true)
        setting(tr("Announce empty cells", "Озвучивать пустые ячейки",
            "Хондани хонаҳои холӣ"), "announceEmptyCells", false)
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
        settingRow(tr("Notification access", "Доступ к уведомлениям", "Дастрасӣ ба огоҳиҳо"),
            tr("Check permission and service status for app badges.", "Проверьте разрешение и состояние службы для счётчиков на значках.",
                "Иҷозат ва ҳолати хидмати ҳисобкунакҳои нишонаҳоро санҷед."), "$access, $state") {
            openSystem(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun diagnostics(body: LinearLayout) = with(body) {
        val enabled = tr("Enable diagnostics","Включить диагностику","Фаъол кардани ташхис")
        toggle(enabled, Store.bool("diagnosticsEnabled"),
            tr("Record launcher events and errors.", "Записывать события лаунчера и ошибки.", "Сабти рӯйдодҳо ва хатогиҳои лаунчер.")) { save("diagnosticsEnabled", it); Diagnostics.configure() }
        toggle(tr("Record detailed data","Записывать подробные данные","Сабти маълумоти муфассал"), Store.bool("diagnosticsDetailed"),
            tr("Details may include app names and notification text.", "В журнале могут быть названия приложений и текст уведомлений.", "Сабт метавонад номи барномаҳо ва матни огоҳиҳоро дошта бошад.")) {
            save("diagnosticsDetailed", it)
            Diagnostics.configure()
        }
        settingRow(tr("Mark a problem or delay","Отметить проблему или задержку","Қайд кардани мушкил ё таъхир"),
            tr("Adds a timestamp to help locate this event in the log.", "Ставит отметку времени, чтобы найти событие в журнале.", "Барои ёфтани рӯйдод дар сабт вақтро қайд мекунад.")) {
            if (Store.bool("diagnosticsEnabled")) {
                Diagnostics.mark()
                feedback(tr("Marker recorded","Отметка сохранена","Нишона сабт шуд"))
            } else feedback(tr("Turn on diagnostics first", "Сначала включите диагностику", "Аввал ташхисро фаъол кунед"))
        }
        settingRow(tr("Save log to Downloads","Сохранить журнал в Загрузки","Захира кардани сабт дар Боргириҳо"),
            tr("Saves a text file that you can review on the phone.", "Сохраняет текстовый файл для просмотра на телефоне.", "Барои дидан дар телефон файли матниро сабт мекунад.")) {
            exportDownload(Diagnostics.filename(), "text/plain", ::diagnosticsInput)
        }
        settingRow(tr("Share log","Поделиться журналом","Мубодилаи сабт"),
            tr("Choose where to send the diagnostic report.", "Выберите, куда отправить отчёт диагностики.", "Ҷойи ирсоли ҳисоботи ташхисро интихоб кунед.")) {
            shareFile(Diagnostics.filename(), "text/plain", "shared_diagnostics", ::diagnosticsInput)
        }
        settingRow(tr("Share last crash","Поделиться последним сбоем","Мубодилаи суқути охирин"),
            tr("Opens the share menu for the most recent crash report.", "Откроет меню отправки последнего отчёта об ошибке.", "Менюи ирсоли ҳисоботи хатои охиринро мекушояд.")) {
            val crash = Diagnostics.lastCrash()
            if (crash != null) shareFile("TJLauncher-last-crash.txt", "text/plain", "shared_diagnostics") { crash.inputStream() }
            else feedback(tr("No saved crash","Сохранённых отчётов о сбоях нет","Ҳисоботи суқут ёфт нашуд"))
        }
        settingRow(tr("Clear log","Очистить журнал","Тоза кардани сабт"),
            tr("Permanently deletes diagnostic files after confirmation.", "После подтверждения навсегда удалит файлы диагностики.", "Пас аз тасдиқ файлҳои ташхисро пурра ҳазф мекунад.")) {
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
        setting(tr("Fill empty cells", "Заполнять пустые ячейки", "Пур кардани хонаҳои холӣ"),
            "fillEmptyCells", true)
        setting(tr("Automatically remove empty pages", "Автоматически удалять пустые страницы",
            "Нест кардани саҳифаҳои холӣ ба таври худкор"), "removeEmptyPages", true)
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
        toggle(tr("Show dock", "Показывать док-бар", "Намоиши лавҳаи поён"), Store.bool("dock", true), explanation("dock")) { enabled ->
            save("dock", enabled)
            if (!enabled && Store.array("home").objects().any { it.optString("kind") == "widget" && isDockItem(it) }) {
                feedback(tr("Dock widgets are saved and will return when the dock is enabled",
                    "Виджеты в док-баре сохранены и вернутся после его включения",
                    "Виҷетҳои лавҳа захира шуданд ва пас аз фаъол кардани он бармегарданд"))
            }
        }
        setting(tr("Show labels in dock", "Показывать подписи в док-баре", "Намоиши номҳо дар лавҳаи поён"), "dockLabels", false)
        scale(tr("Rows", "Строки", "Сатрҳо"), "dockRows", 1, 1..3)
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
        setting(tr("Close after launching an app", "Закрывать меню после запуска приложения", "Пӯшидани рӯйхат пас аз оғоз"), "drawerClose", false)
        setting(tr("Hide tabbed apps from All apps", "Скрывать приложения вкладок из «Все приложения»",
            "Барномаҳои варақаҳоро аз «Ҳамаи барномаҳо» пинҳон кунед"), "hideTabbed")
        setting(tr("Frequently used apps", "Часто используемые приложения", "Барномаҳои серистифода"), "frequent")
        setting(tr("Frequently used apps divider", "Разделитель часто используемых", "Ҷудокунандаи барномаҳои серистифода"), "frequentDivider", true)
        setting(tr("Hide hidden apps from search", "Исключать скрытые из поиска", "Пинҳон кардани барномаҳои пинҳонӣ дар ҷустуҷӯ"), "searchHidden", true)
        settingRow(tr("Show hidden apps", "Показать скрытые приложения", "Намоиши барномаҳои пинҳон"),
            tr("Choose an app to return to the list.", "Выберите приложение, которое нужно вернуть в меню.", "Барномаеро интихоб кунед, ки ба рӯйхат баргардад.")) {
            val keys = Store.settings().keys().asSequence().filter { it.startsWith("hide_") && Store.bool(it) }.toList()
            if (keys.isEmpty()) message(tr("No hidden apps", "Нет скрытых приложений", "Барномаи пинҳонӣ нест"))
            else choose(tr("Choose an app to unhide", "Выберите приложение, которое нужно показать", "Барои намоиш барномаро интихоб кунед"),
                keys.map { it.substringAfter(':').substringBefore('/') }) {
                save(keys[it], null); render()
            }
        }
        toggle(tr("Notification badges", "Индикаторы уведомлений", "Нишонаҳои огоҳӣ"), Store.bool("badges"), explanation("badges")) { enabled ->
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
        settingRow(tr("Grant notification access", "Разрешить доступ к уведомлениям", "Иҷозати дастрасӣ ба огоҳиҳо"),
            tr("Open Android settings to let the launcher count notifications.", "Откройте настройки Android и разрешите лаунчеру считать уведомления.", "Дар танзимоти Android ба лаунчер барои ҳисоб кардани огоҳиҳо иҷозат диҳед.")) {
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
        settingRow(tr("Import a TTF font", "Импортировать шрифт TTF", "Ворид кардани ҳуруфи TTF"),
            tr("Choose a font file on your phone for icon labels.", "Выберите файл шрифта на телефоне для подписей значков.", "Аз телефон барои номи нишонаҳо файли ҳуруфро интихоб кунед.")) {
            startPicker(72, "application/octet-stream", arrayOf("font/ttf", "application/x-font-ttf", "application/octet-stream"))
        }
        setting(tr("Use imported font", "Использовать импортированный шрифт", "Истифодаи ҳуруфи воридшуда"), "customFont")
        val styles = listOf(tr("Normal", "Обычное", "Одӣ"), tr("Bold", "Жирное", "Ғафс"),
            tr("Italic", "Курсив", "Моил"), tr("Bold italic", "Жирный курсив", "Ғафси моил"))
        settingRow(tr("Font style", "Начертание шрифта", "Услуби ҳуруф"), explanation("fontStyle"), styles[Store.int("fontStyle", 0).coerceIn(0, 3)]) {
            choose(tr("Font style", "Начертание шрифта", "Услуби ҳуруф"), styles, Store.int("fontStyle", 0)) {
                save("fontStyle", it); render()
            }
        }
        settingRow(tr("Clear icon cache", "Очистить кэш значков", "Тоза кардани ҳофизаи нишонаҳо"),
            tr("Reloads app icons without changing your layout.", "Заново загрузит значки, сохранив разметку рабочего стола.", "Нишонаҳоро бо нигоҳ доштани тарҳи мизи корӣ аз нав бор мекунад.")) {
            Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).apply()
        }
    }

    private val appWorker = Executors.newSingleThreadExecutor()
    private var loadingApps = false
    private var gestureApps: List<GestureAction>? = null
    private val appNames = mutableMapOf<String, String>()
    private val pendingLabels = mutableMapOf<String, MutableList<() -> Unit>>()
    private var waitingDialog: AlertDialog? = null
    private var whenReady: ((List<GestureAction>) -> Unit)? = null

    private fun clearGestureRows() {
        pendingLabels.clear()
        whenReady = null
        waitingDialog?.dismiss()
        waitingDialog = null
    }

    override fun onDestroy() {
        clearGestureRows()
        appWorker.shutdownNow()
        gestureApps = null
        appNames.clear()
        readerFocus.cancel()
        super.onDestroy()
    }

    private fun loadGestureApps() {
        if (loadingApps || gestureApps != null) return
        loadingApps = true
        val assigned = pendingLabels.keys.toSet()
        val locale = resources.configuration.locales[0]
        appWorker.execute {
            val apps = runCatching {
                applicationContext.installedActions(assigned, locale) { id, name ->
                    handler.post {
                        if (!isDestroyed && !isFinishing) {
                            appNames[id] = name
                            pendingLabels.remove(id)?.forEach { it() }
                        }
                    }
                }
            }.onFailure { Diagnostics.failure("Gesture apps", it) }.getOrDefault(emptyList())
            handler.post {
                if (isDestroyed || isFinishing) return@post
                loadingApps = false
                gestureApps = apps
                appNames.putAll(apps)
                pendingLabels.values.flatten().forEach { it() }
                pendingLabels.clear()
                val show = whenReady
                whenReady = null
                if (waitingDialog?.isShowing == true) {
                    waitingDialog?.dismiss()
                    show?.invoke(apps)
                }
                waitingDialog = null
            }
        }
    }

    private fun withGestureApps(show: (List<GestureAction>) -> Unit) {
        fun display(apps: List<GestureAction>) {
            if (apps.isEmpty()) feedback(tr("No apps available", "Нет доступных приложений", "Барномаи дастрас нест"))
            else show(apps)
        }
        gestureApps?.let { display(it); return }
        whenReady = ::display
        waitingDialog = AlertDialog.Builder(this)
            .setMessage(tr("Loading apps…", "Загрузка приложений…", "Боркунии барномаҳо…"))
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { if (waitingDialog === it) { waitingDialog = null; whenReady = null } }
            .show()
    }

    private fun LinearLayout.gestureChoice(title: String, key: String, actions: List<GestureAction>, reader: Boolean) {
        val preference = "gesture_$key"
        var current = Store.text(preference, if (key == "up1" || key == "up2") "drawer" else "")
        val openApp = tr("Open app…", "Открыть приложение…", "Кушодани барнома…")
        val suffix = if (reader && key in setOf("up1", "down1", "double"))
            tr(" (without screen reader)", " (без скринридера)", " (бе экранхон)") else ""
        fun menu() = GestureMenu(actions, openApp, current, appNames[current])
        lateinit var update: (String) -> Unit
        fun select(id: String) {
            if (current != id) {
                save(preference, id)
                current = id
                update(menu().value + suffix)
            }
            if (reader) readerFocus.afterLayout(this) { findViewWithTag<View>(title) }
        }
        update = settingRow(title, explanation(preference), menu().value + suffix) {
            val choices = menu()
            choose(title, choices.options, choices.selected) { index ->
                val action = choices.actionAt(index)
                if (action != null) select(action)
                else withGestureApps { apps ->
                    val picker = GestureAppPicker(apps, current)
                    choose(openApp, picker.options, picker.selected) { select(picker.actionAt(it)) }
                }
            }
        }
        if (current.startsWith("app:") && current !in appNames && gestureApps == null) {
            val assigned = current
            pendingLabels.getOrPut(assigned) { mutableListOf() }.add {
                if (current == assigned) update(menu().value + suffix)
            }
        }
    }

    private fun menusTitle() = tr("Context menus", "Контекстные меню", "Менюҳои матнӣ")

    private fun editorTitle(kind: MenuKind) = when (kind) {
        MenuKind.HOME -> tr("Home screen app menu", "Меню приложения на рабочем столе", "Менюи барнома дар мизи корӣ")
        MenuKind.DRAWER -> tr("App menu in the app drawer", "Меню приложения в меню приложений", "Менюи барнома дар рӯйхати барномаҳо")
        MenuKind.FOLDER -> tr("Folder menu", "Меню папки", "Менюи ҷузвдон")
    }

    private fun editMenu(body: LinearLayout, kind: MenuKind) = with(body) {
        val order = kind.read()
        val up = tr("Move up", "Поднять выше", "Болотар бурдан")
        val down = tr("Move down", "Опустить ниже", "Поёнтар бурдан")
        addView(text(explanation("menuEdit"), 15f))
        order.keys.forEachIndexed { index, key ->
            val name = menuLabel(key) + if (key in readerActions)
                tr(" (screen reader)", " (скринридер)", " (экранхон)") else ""
            fun position(n: Int) = tr("“$name”, position $n", "«$name» — позиция $n", "«$name» — ҷойи $n")
            fun move(delta: Int) {
                val changed = kind.read().move(key, delta)
                if (index + delta !in order.keys.indices) return
                save(kind.preference, changed.encode())
                lastSettingTitle = key
                render()
                settingsScroll?.post {
                    val target = settingsScroll?.findViewWithTag<android.view.View>(key)
                    target?.requestRectangleOnScreen(android.graphics.Rect(0, 0, target.width, target.height), true)
                    feedback(position(index + delta + 1))
                }
            }
            val line = row().apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            val toggle = Switch(this@SettingsActivity).apply {
                tag = key
                text = name
                contentDescription = position(index + 1)
                isChecked = key !in order.hidden
                setTextColor(palette.title)
                switchPadding = dp(8)
                minimumHeight = dp(60)
                setOnClickListener {
                    val next = kind.read().visible(key, isChecked)
                    if (next == null) {
                        isChecked = true
                        feedback(tr("Keep at least one item visible", "Оставьте хотя бы один пункт включённым",
                            "Камаш як бандро фаъол гузоред"))
                    } else save(kind.preference, next.encode())
                }
            }
            line.addView(toggle, LinearLayout.LayoutParams(0, -2, 1f))
            val moves = mutableListOf<Pair<String, () -> Unit>>()
            for ((delta, label) in listOf(-1 to up, 1 to down)) {
                val allowed = index + delta in order.keys.indices
                if (allowed) moves += label to { move(delta) }
                val arrow = if (delta < 0) "↑" else "↓"
                line.addView(compactButton(arrow) { move(delta) }.apply {
                    contentDescription = "$label, $name"
                    isEnabled = allowed
                    alpha = if (allowed) 1f else .35f
                    setPadding(0, 0, 0, 0)
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
            customActions(toggle, moves)
            addView(line)
        }
        settingRow(tr("Reset to defaults", "Сбросить по умолчанию", "Барқарор кардани пешфарз"),
            explanation("menuReset")) {
            save(kind.preference, null)
            render()
            feedback(tr("Menu reset", "Меню сброшено", "Меню барқарор шуд"))
        }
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
            "home" to tr("Home on the home screen", "Кнопка «Домой» на рабочем столе", "Тугмаи хона дар мизи корӣ"),
            "assist" to tr("Long press Home anywhere (assistant)", "Долгое нажатие «Домой» везде (помощник)",
                "Нигоҳ доштани «Хона» дар ҳама ҷо (ёвар)"),
            "back" to tr("Back on the home screen", "Кнопка «Назад» на рабочем столе", "Тугмаи «Бозгашт» дар мизи корӣ"))
        val actions = listOf("" to tr("No action", "Без действия", "Бе амал"),
            "drawer" to tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо"),
            "search" to tr("Search", "Поиск", "Ҷустуҷӯ"),
            "notifications" to tr("Notifications", "Шторка уведомлений", "Пардачаи огоҳиҳо"),
            "quick" to tr("Quick settings", "Быстрые настройки", "Танзимоти зуд"),
            "lock" to tr("Lock screen", "Заблокировать экран", "Қулфи экран"),
            "screenSearch" to ScreenSearch.label(this@SettingsActivity))
        val reader = hasScreenReader()
        input.forEach { (key, label) -> gestureChoice(label, key, actions, reader) }
        loadGestureApps()
        settingRow(tr("Choose the default digital assistant", "Выбрать цифровой помощник по умолчанию",
            "Интихоби ёвари рақамии пешфарз"), explanation("defaultAssist")) {
            openSystem(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        }
        val options = listOf(0, 1, 3, 5, 10, 30)
        val title = tr("Lock again after, minutes", "Повторная блокировка приложения, мин", "Қулфи дубора, дақиқа")
        lateinit var updateTimeout: (String) -> Unit
        updateTimeout = settingRow(title, explanation("lockTimeout"), Store.int("lockTimeout", 0).toString()) {
            choose(title, options.map(Int::toString), options.indexOf(Store.int("lockTimeout", 0))) {
                val timeout = options[it]
                authorize { save("lockTimeout", timeout); updateTimeout(timeout.toString()) }
            }
        }
        settingRow(tr("Protected apps", "Заблокированные приложения", "Барномаҳои қулфшуда"), explanation("protectedApps")) {
            withGestureApps { installed ->
                val keys = installed.map { "lock_" + it.first.removePrefix("app:") }
                val checked = BooleanArray(keys.size) { Store.bool(keys[it]) }
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(tr("Protected apps", "Заблокированные приложения", "Барномаҳои қулфшуда"))
                    .setMultiChoiceItems(installed.map { it.second }.toTypedArray(), checked) { _, index, enabled -> checked[index] = enabled }
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ -> authorize(true) { Store.change(*keys.mapIndexed { i, key -> key to checked[i] }.toTypedArray()) } }
                    .show()
            }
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
        settingRow(tr("Accessibility shortcuts", "Служба специальных возможностей", "Хидмати дастрасӣ"),
            tr("Open Android settings to enable TJ Launcher for system gestures.", "Включите службу TJ Launcher в Android для выполнения системных действий.", "Барои амалҳои система хидмати TJ Launcher-ро дар Android фаъол кунед.")) {
            openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val admin = ComponentName(this@SettingsActivity, LockAdmin::class.java)
        settingRow(tr("Device admin for screen lock", "Администратор для блокировки экрана", "Мудири дастгоҳ барои қулфи экран"),
            tr("Allows the launcher to lock the phone with a gesture.", "Позволяет лаунчеру блокировать телефон жестом.",
                "Ба лаунчер иҷозат медиҳад, ки телефонро бо ишора қулф кунад."), status(getSystemService(DevicePolicyManager::class.java).isAdminActive(admin))) {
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
        body.settingRow(tr("Save current layout as a new profile","Сохранить текущую разметку как новый профиль","Сабти тарҳи ҷорӣ ҳамчун профили нав"),
            tr("Give this layout a name so you can return to it later.", "Дайте разметке имя, чтобы потом к ней вернуться.", "Ба тарҳ ном диҳед, то баъд ба он баргардед.")) {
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
            body.settingRow(label, tr("Apply, update, rename or delete this layout.",
                "Примените, обновите, переименуйте или удалите эту разметку.",
                "Ин тарҳро татбиқ, навсозӣ, номгузорӣ ё ҳазф кунед."), selected = current == id) {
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
            }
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
            ShortcutIcons.clearAll(applicationContext)
        }
        Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).remove("activeLayoutProfile").apply()
        if (Build.VERSION.SDK_INT >= 33) {
            val tag = Store.text("language").takeIf { it in listOf("ru", "tg", "en") }.orEmpty()
            getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
    }

    private fun backup(body: LinearLayout) = with(body) {
        settingRow(tr("Named layout profiles","Именованные профили разметки","Профилҳои номдори тарҳ"),
            tr("Save several layouts on this phone and switch between them.", "Храните на телефоне несколько разметок и переключайтесь между ними.", "Дар телефон чанд тарҳро нигоҳ доред ва байни онҳо гузаред.")) { route("layoutProfiles") }
        note(tr("JSON up to 16 MiB. Transfer custom icons and fonts separately, and reconnect widgets and pinned shortcuts.", "JSON до 16 МБ. Перенесите свои значки и шрифт отдельно, а виджеты и закреплённые ярлыки подключите заново.", "JSON то 16 МБ. Нишонаҳо ва ҳуруфро алоҳида гузаронед, виҷетҳо ва миёнабурҳои собитшударо дубора илова кунед."))
        if (recovery.isFile) settingRow(tr("Undo last import", "Вернуть профиль до импорта", "Барқарории профили пеш аз воридот"),
            tr("Restores the copy saved before the last import.", "Восстанавливает копию, сохранённую перед последним импортом.", "Нусхаи пеш аз воридоти охиринро барқарор мекунад.")) {
            profileTask({ JSONObject(recovery.readText()) }, ::restoreProfile)
        }
        settingRow(tr("Export profile", "Экспортировать профиль", "Содир кардани профил"),
            tr("Save settings and layout to a JSON file.", "Сохраните настройки и разметку в файл JSON.", "Танзимот ва тарҳро дар файли JSON сабт кунед.")) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "TJ-Launcher-profile.json"), 70)
        }
        settingRow(tr("Import profile", "Импортировать профиль", "Ворид кардани профил"),
            tr("Choose a JSON file to replace the current profile.", "Выберите файл JSON для замены текущего профиля.", "Барои иваз кардани профили ҷорӣ файли JSON интихоб кунед.")) { startPicker(71, "application/json") }
        settingRow(tr("Reset home layout", "Сбросить рабочий стол", "Барқарории тарҳи мизи корӣ"),
            tr("Clears pages, shortcuts, folders and widgets. Your apps stay installed.", "Удалит страницы, ярлыки, папки и виджеты. Приложения останутся на телефоне.", "Саҳифаҳо, миёнабурҳо, ҷузвдонҳо ва виҷетҳоро пок мекунад. Барномаҳо дар телефон мемонанд.")) {
            confirm {
                runCatching { android.appwidget.AppWidgetHost(this@SettingsActivity, 174).deleteHost() }
                ShortcutIcons.clearAll(applicationContext)
                Store.write("home", JSONArray())
                Store.change("pages" to 1, "defaultPage" to 0)
                render()
            }
        }
        settingRow(tr("Reset custom icons and labels", "Сбросить пользовательские значки и подписи", "Барқарории нишонаҳо ва номҳо"),
            tr("Restores original app names and icons.", "Возвращает исходные названия и значки приложений.", "Ном ва нишонаҳои аслии барномаҳоро бармегардонад.")) {
            confirm {
                val updates = Store.settings().keys().asSequence().filter { it.startsWith("icon_") || it.startsWith("label_") }.map { it to null }.toList()
                Store.change(*updates.toTypedArray(), "iconPack" to null)
                Store.runtime.edit().putLong("iconRevision", SystemClock.elapsedRealtime()).apply()
                render()
            }
        }
        settingRow(tr("Reset font", "Сбросить шрифт", "Барқарории ҳуруф"),
            tr("Removes the imported font and restores the default style.", "Удалит импортированный шрифт и вернёт обычное начертание.", "Ҳуруфи воридшударо ҳазф карда, услуби одиро бармегардонад.")) {
            confirm { File(filesDir, "launcher.ttf").delete(); Store.change("customFont" to null, "fontStyle" to null); render() }
        }
        settingRow(tr("Reset all settings", "Сбросить все настройки", "Барқарории ҳамаи танзимот"),
            tr("Clears your settings and layout after confirmation.", "После подтверждения удалит ваши настройки и разметку.", "Пас аз тасдиқ танзимот ва тарҳи шуморо ҳазф мекунад.")) {
            confirm {
                authorize {
                    profileTask({
                        Store.reset()
                        afterReplacement(true)
                    }) { recreate() }
                }
            }
        }
        settingRow(tr("Restart launcher", "Перезапустить лаунчер", "Оғози дубораи лаунчер"),
            tr("Reopens the home screen with the current settings.", "Откроет рабочий стол заново с текущими настройками.", "Мизи кориро бо танзимоти ҷорӣ аз нав мекушояд.")) {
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
