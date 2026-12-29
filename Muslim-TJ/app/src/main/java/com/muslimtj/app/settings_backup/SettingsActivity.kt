package com.muslimtj.app.settings_backup

import android.Manifest
import android.app.*
import android.app.role.RoleManager
import android.content.*
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.widget.*
import com.muslimtj.app.*
import com.muslimtj.app.alarm_audio.*
import com.muslimtj.app.core.*
import com.muslimtj.app.islamic_tools.PanelData
import com.muslimtj.app.diagnostics.Diagnostics
import com.muslimtj.app.prayer_engine.*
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
        if (page in listOf("permissions", "locations")) render()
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
            "diagnostics" -> tr("Diagnostics", "Диагностика", "Ташхис")
            "prayer" -> tr("Prayer settings", "Настройки намазов", "Танзимоти намозҳо")
            "locations" -> tr("Locations", "Местоположения", "Маконҳо")
            "alarm" -> tr("Azan and alarms", "Азан и будильники", "Азон ва зангҳо")
            "quiet" -> tr("Automatic silence", "Авто-тишина", "Хомӯшии худкор")
            "reminders" -> tr("Reminders", "Напоминания", "Ёдраскуниҳо")
            "permissions" -> tr("Android permissions", "Разрешения Android", "Иҷозатҳои Android")
            "centerAppearance" -> tr("Islamic Center and lock screen", "Исламский центр и экран блокировки", "Маркази исломӣ ва экрани қулф")
            "backup" -> tr("Backup and reset", "Резервная копия и сброс", "Нусхаи эҳтиётӣ ва барқарорӣ")
            else -> tr("Settings", "Настройки", "Танзимот")
        }
        val body = screen(title) { onBackPressed() }
        if (chosenPrayer != null) {
            prayerDetails(body, chosenPrayer)
            return
        }
        when (page) {
            "diagnostics" -> diagnostics(body)
            "prayer" -> prayer(body)
            "locations" -> locations(body)
            "alarm" -> alarm(body)
            "quiet" -> quiet(body)
            "reminders" -> reminders(body)
            "permissions" -> permissions(body)
            "centerAppearance" -> centerAppearance(body)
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
        val islam = section(getString(R.string.center), R.drawable.ui_mosque)
        islam.item("prayer", R.drawable.ui_calendar, tr("Prayer settings", "Настройки намазов", "Танзимоти намозҳо"))
        islam.item("locations", R.drawable.ui_compass, tr("Locations", "Местоположения", "Маконҳо"))
        islam.item("alarm", R.drawable.ui_clock, tr("Azan and alarms", "Азан и будильники", "Азон ва зангҳо"))
        islam.item("quiet", R.drawable.ui_moon, tr("Automatic silence", "Авто-тишина", "Хомӯшии худкор"))
        islam.item("reminders", R.drawable.ui_bell, tr("Reminders", "Напоминания", "Ёдраскуниҳо"))
        islam.item("centerAppearance", R.drawable.ui_mosque, tr("Mosque themes and lock screen", "Темы мечетей и экран блокировки", "Мавзуъҳои масҷид ва экрани қулф"))

        val system = section(tr("System", "Система", "Система"), R.drawable.ui_settings)
        system.iconRow(R.drawable.ui_next, tr("App updates", "Обновления приложения", "Навсозии барнома")) {
            startActivity(Intent(this@SettingsActivity, com.muslimtj.app.updates.UpdatesActivity::class.java))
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
            queueRefresh()
            recreate()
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

    private fun diagnostics(body: LinearLayout) = with(body) {
        val enabled = tr("Enable diagnostics","Включить диагностику","Фаъол кардани ташхис")
        toggle(enabled, Store.bool("diagnosticsEnabled")) { save("diagnosticsEnabled", it); Diagnostics.configure() }
        note(tr("Record alarms, widgets and errors.", "Записывать события будильников, виджетов и ошибки.", "Сабти рӯйдодҳои зангҳо, виҷетҳо ва хатогиҳо."))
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
            if (crash != null) shareFile("MuslimTJ-last-crash.txt", "text/plain", "shared_diagnostics") { crash.inputStream() }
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
        val file = File.createTempFile("muslim-report-", ".txt", cacheDir)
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

    private fun centerAppearance(body: LinearLayout) = with(body) {
        button(tr("Calendar events in the center", "События календаря в центре", "Рӯйдодҳои тақвим дар марказ")) {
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
        toggle(tr("Weather in the center", "Погода в центре", "Ҳаво дар марказ"), Store.bool("panelWeather")) { enabled ->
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
        setting(tr("Clock", "Часы", "Соат"), "panelClock")
        setting(tr("Gregorian date", "Григорианская дата", "Санаи милодӣ"), "panelDate", true)
        setting(tr("Hijri date", "Дата Хиджры", "Санаи ҳиҷрӣ"), "panelHijri", true)
        setting(tr("Iqamah countdown", "Отсчёт до икамата", "Ҳисоб то иқомат"), "panelPrayer", true)
        heading(getString(R.string.center))
        val themes = com.muslimtj.app.islamic_tools.MosqueThemes.choices(this@SettingsActivity)
        for (prefix in listOf("center","locker")) {
            if (prefix == "locker") {
                heading(tr("Lock screen", "Экран блокировки", "Экрани қулф"))
                setting(tr("Show prayers on the lock screen", "Показывать намазы на экране блокировки", "Намоиши намозҳо дар экрани қулф"),
                    "showLocker", false, true)
                button(tr("Preview lock screen", "Предпросмотр экрана блокировки", "Пешнамоиши экрани қулф")) {
                    startActivity(Intent(this@SettingsActivity,com.muslimtj.app.islamic_tools.PrayerLockerActivity::class.java)
                        .putExtra("preview",true))
                }
            }
            setting(tr("Show background", "Показывать фон", "Намоиши замина"), "${prefix}Backdrop", true)
            choice(tr("Background theme", "Тема фона", "Мавзӯи замина"), "${prefix}Theme", themes, "courtyard")
            button(tr("Choose gallery photo", "Выбрать фото из галереи", "Интихоби акс аз нигористон")) {
                startPicker(if (prefix == "center") 81 else 82, "image/*")
            }
        }

        choice(tr("Theme", "Тема", "Мавзуъ"), "theme", listOf("system" to tr("System default", "Как в системе", "Мисли система"),
            "light" to tr("Light", "Светлая", "Равшан"), "dark" to tr("Dark", "Тёмная", "Тира")), "system") { recreate() }
        setting(tr("Accent from wallpaper", "Акцент из обоев", "Ранги асосӣ аз замина"), "wallpaperColor")
        color(tr("Accent color", "Цвет акцента", "Ранги асосӣ"), "accent", "")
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
        setting(tr("Full-screen display during Azan", "Полноэкранный экран во время азана", "Экрани пурра ҳангоми азон"), "fullScreen", true)
        note(tr(
            "When turned off, only a notification appears in the notification shade during Azan (no full-screen window). You can also set this separately for each prayer.",
            "Если выключено, во время азана приходит только уведомление в панели уведомлений (без полноэкранного окна). Режим также можно задать отдельно для каждого намаза.",
            "Агар хомӯш бошад, ҳангоми азон танҳо огоҳӣ дар панели огоҳиҳо мебарояд (бе экрани пурра). Ин ҳолатро барои ҳар як намоз алоҳида низ интихоб кардан мумкин аст."
        ))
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
        choice(tr("Screen during Azan", "Экран во время азана", "Экран ҳангоми азон"), "fullScreenMode_$prayer", listOf(
            "" to tr("Same as general setting", "Как в общих настройках", "Мисли танзимоти умумӣ"),
            "on" to tr("Open full screen", "Открывать полный экран", "Кушодани экрани пурра"),
            "off" to tr("Notification only", "Только уведомление", "Танҳо огоҳӣ")
        ), "")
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
        button(tr("Location permissions", "Разрешения геолокации", "Иҷозатҳои макон")) { route("locations") }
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
        Unit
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
                profileTask({
                    Store.validate(profile)
                    checkpoint()
                    Store.restore(profile)
                    afterReplacement(false)
                }) { recreate() }
        }
    }

    private fun afterReplacement(reset: Boolean) {
        Silence.reconcile(this, true)
        PrayerAlarms.cancelSnoozes(this)
        if (reset) {
            recovery.delete()
        }
        LocationRefresh.configure(this)
        PrayerAlarms.refresh(applicationContext)
        if (Build.VERSION.SDK_INT >= 33) {
            val tag = Store.text("language").takeIf { it in listOf("ru", "tg", "en") }.orEmpty()
            getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        }
    }

    private fun backup(body: LinearLayout) = with(body) {
        note(tr("JSON up to 16 MiB. Select external photos and audio again after transfer.", "JSON до 16 МБ. После переноса заново выберите внешние фото и аудио.", "JSON то 16 МБ. Пас аз интиқол аксҳо ва садоҳои беруниро дубора интихоб кунед."))
        if (recovery.isFile) button(tr("Undo last import", "Вернуть профиль до импорта", "Барқарории профили пеш аз воридот")) {
            profileTask({ JSONObject(recovery.readText()) }, ::restoreProfile)
        }
        button(tr("Export profile", "Экспортировать профиль", "Содир кардани профил")) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "Muslim-TJ-profile.json"), 70)
        }
        button(tr("Import profile", "Импортировать профиль", "Ворид кардани профил")) { startPicker(71, "application/json") }
        button(tr("Reset all settings", "Сбросить все настройки", "Барқарории ҳамаи танзимот")) {
            confirm {
                    profileTask({
                        Store.reset()
                        afterReplacement(true)
                    }) { recreate() }
            }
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
                        restoreProfile(profile)
                    }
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
