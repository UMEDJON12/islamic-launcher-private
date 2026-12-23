package com.muslimtj.app

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.*
import android.os.*
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.muslimtj.app.alarm_audio.PrayerAlarms
import com.muslimtj.app.core.*
import com.muslimtj.app.islamic_tools.LunarEngine
import com.muslimtj.app.islamic_tools.MoonDisk
import com.muslimtj.app.islamic_tools.MosqueThemes
import com.muslimtj.app.prayer_engine.*
import com.muslimtj.app.settings_backup.SettingsActivity
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoField
import kotlin.math.*

class IslamicActivity : BaseActivity(), SensorEventListener {
    private var section = ""
    private var scheduleTab = 0
    private var moonDay = 0L
    private var calendarMonth = 0L
    private var dhikrGroup = -1
    private var countdown: TextView? = null
    private var heroPrayer: TextView? = null
    private var heroDetails: TextView? = null
    private var heroCard: LinearLayout? = null
    private var heroDay: LocalDate? = null
    private val todayRows = mutableMapOf<Prayer, Triple<LinearLayout, TextView, ZonedDateTime>>()
    private var compassStatus: TextView? = null
    private var compass: CompassFace? = null
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var sensors: SensorManager
    private var gravity: FloatArray? = null
    private var magnetic: FloatArray? = null
    private var heading: Double? = null
    private var compassGood = false
    private var vector = false
    private val rotationMatrix = FloatArray(9)
    private val displayMatrix = FloatArray(9)
    private val angles = FloatArray(3)
    private var tone: android.media.ToneGenerator? = null
    private val moonTexture by lazy { assets.open("moon_texture.jpg").use { android.graphics.BitmapFactory.decodeStream(it) } }
    private var dhikrPrayer = Prayer.DHUHR
    private var displayedDhikrDate: LocalDate? = null
    private var aligned = false
    private var bearing = 0.0
    private var declination = 0.0
    private var finishedFrame = 0L
    private var lastPlace: Place? = null
    private var lastSettings = ""

    private val relativeRows = mutableListOf<(Instant, ZonedDateTime?) -> Unit>()
    private var renderedDay: LocalDate? = null
    private var renderedRevision = -1L
    private val tick = object : Runnable {
        override fun run() {
            val place = Store.place()
            if (renderedRevision != Store.settingsRevision ||
                renderedDay != LocalDate.now(place?.zone ?: ZoneId.systemDefault())) render()
            if (relativeRows.isNotEmpty() && place != null) {
                val now = Instant.now()
                val next = PrayerEngine.next(place, Store.options(), now)?.second
                relativeRows.forEach { it(now, next) }
            }
            val displayed = displayedDhikrDate
            if (section == "dhikr" && displayed != null && displayed != LocalDate.now(Store.place()?.zone ?: ZoneId.systemDefault())) render()
            if (heroCard != null) {
                val date = Store.place()?.let { LocalDate.now(it.zone) }
                if (heroDay != date) render() else updateHero()
            } else countdown?.let { view ->
                val value = nextLabel()
                if (view.text.toString() != value) view.text = value
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        sensors = getSystemService(SensorManager::class.java)
        section = state?.getString("section") ?: intent.getStringExtra("section").orEmpty()
        scheduleTab = state?.getInt("scheduleTab") ?: 0
        calendarMonth = state?.getLong("calendarMonth") ?: 0
        moonDay = state?.getLong("moonDay") ?: 0
        dhikrGroup = state?.getInt("dhikrGroup") ?: -1
        dhikrPrayer = Store.readEnum(state?.getString("dhikrPrayer").orEmpty(), Prayer.DHUHR)
        render()
        if (state == null && section.isEmpty()) com.muslimtj.app.settings_backup.OnboardingActivity.begin(this)
        if (state == null) com.muslimtj.app.updates.UpdateManager.checkQuietly(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        route(intent.getStringExtra("section").orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("section", section)
        outState.putInt("scheduleTab", scheduleTab)
        outState.putLong("calendarMonth", calendarMonth)
        outState.putLong("moonDay", moonDay)
        outState.putInt("dhikrGroup", dhikrGroup)
        outState.putString("dhikrPrayer", dhikrPrayer.name)
        super.onSaveInstanceState(outState)
    }

    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF && Store.bool("showLocker") && hasWindowFocus()) {
                runCatching { startActivity(Intent(this@IslamicActivity, com.muslimtj.app.islamic_tools.PrayerLockerActivity::class.java)) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(screenOff, filter)
    }

    override fun onStop() {
        unregisterReceiver(screenOff)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (Store.place() != lastPlace || Store.settings().toString() != lastSettings) render()
        else if (section == "qibla" && compassStatus != null) watchCompass()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        sensors.unregisterListener(this)
        tone?.release()
        tone = null
        handler.removeCallbacks(tick)
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (section == "dhikr" && dhikrGroup >= 0) { dhikrGroup = -1; render() }
        else if (section.isNotBlank()) route("")
        else super.onBackPressed()
    }

    private fun route(where: String) { section = where; render() }
    private fun settings(page: String) = startActivity(Intent(this, SettingsActivity::class.java).putExtra("page", page))

    private fun render() {
        sensors.unregisterListener(this)
        countdown = null
        heroPrayer = null
        heroDetails = null
        heroCard = null
        heroDay = null
        todayRows.clear()
        displayedDhikrDate = null
        compass = null
        compassStatus = null
        relativeRows.clear()
        renderedRevision = Store.settingsRevision
        lastPlace = Store.place()
        renderedDay = LocalDate.now(lastPlace?.zone ?: ZoneId.systemDefault())
        lastSettings = Store.settings().toString()
        when (section) {
            "prayers" -> prayers()
            "qibla" -> qibla()
            "calendar" -> calendar()
            "moon" -> moon()
            "weather" -> weather()
            "dhikr" -> dhikr()
            "reminders" -> routeReminders()
            else -> main()
        }
    }

    private fun routeReminders() {
        section = ""
        main()
        settings("reminders")
    }

    private fun main() {
        val body = screen(getString(R.string.center), MosqueThemes.drawable(this, "center", palette.background))
        val place = Store.place()
        val hero = column().apply {
            background = ripple(palette.surface, 24)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isFocusable = true
            setOnClickListener { if (place == null) settings("locations") else route("prayers") }
        }
        heroPrayer = text("", 27f, true).also { hero.addView(it) }
        countdown = text("", 30f, true).apply { setTextColor(palette.accent) }.also { hero.addView(it) }
        heroDetails = text("", 14f).also { hero.addView(it) }
        for (index in 0 until hero.childCount) hero.getChildAt(index).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        heroCard = hero
        body.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        if (place != null) {
            val day = LocalDate.now(place.zone)
            heroDay = day
            val options = Store.options()
            val times = PrayerEngine.schedule(day, place, options).times
            val table = column().apply { background = card(radius = 22); setPadding(dp(8), dp(6), dp(8), dp(6)) }
            table.heading(tr("Today’s prayers", "Намазы сегодня", "Намозҳои имрӯз"))
            listOf(Prayer.FAJR, Prayer.SUNRISE, Prayer.DHUHR, Prayer.ASR, Prayer.MAGHRIB, Prayer.ISHA).forEach { prayer ->
                val at = times.getValue(prayer)
                val label = if (prayer == Prayer.DHUHR && day.dayOfWeek == DayOfWeek.FRIDAY && options.friday != null)
                    tr("Jumu’ah", "Джума", "Ҷумъа") else prayerName(prayer)
                val line = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    isFocusable = true
                    minimumHeight = dp(48)
                    setPadding(dp(9), 0, dp(9), 0)
                    if (PrayerEngine.obligatory(prayer)) {
                        setOnClickListener { settings("prayer:${prayer.name}") }
                        customActions(this, listOf(tr("Prayer settings", "Настройки намаза", "Танзимоти намоз") to { settings("prayer:${prayer.name}") }))
                    }
                }
                val name = text(label, 16f).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                val value = text(time(at), 17f, true).apply {
                    gravity = Gravity.END
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                line.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                line.addView(value, LinearLayout.LayoutParams(-2, -2))
                todayRows[prayer] = Triple(line, name, at)
                table.addView(line, LinearLayout.LayoutParams(-1, -2))
            }
            body.addView(table, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(13) })
        }
        updateHero()
        if (Store.bool("panelWeather") || Store.text("panelCalendar").isNotBlank()) {
            val extras = body.note("")
            Thread {
                val lines = com.muslimtj.app.islamic_tools.PanelData.read(applicationContext, place)
                runOnUiThread { if (extras.isAttachedToWindow) extras.text = lines.joinToString("\n") }
            }.start()
        }

        val icons = mapOf("prayers" to R.drawable.ui_clock, "qibla" to R.drawable.ui_compass,
            "calendar" to R.drawable.ui_calendar, "moon" to R.drawable.ui_moon,
            "dhikr" to R.drawable.ui_book, "reminders" to R.drawable.ui_bell, "weather" to R.drawable.ui_moon)
        val tools = centerSections().map { (id, label) ->
            Triple(icons.getValue(id), label, { route(id) })
        } + listOf(
            Triple(R.drawable.ui_settings, tr("Prayer settings", "Настройки намазов", "Танзимоти намозҳо"), { settings("prayer") }),
            Triple(R.drawable.ui_settings, tr("Settings", "Настройки", "Танзимот"), { settings("") })
        )
        tools.chunked(2).forEach { group ->
            val line = row()
            group.forEach { (icon, label, action) ->
                val button = compactButton(label, action = action).apply {
                    val mark = getDrawable(icon)?.mutate()
                    mark?.setTint(palette.accent)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(null, mark, null, null)
                    compoundDrawablePadding = dp(5)
                    setPadding(dp(6), dp(9), dp(6), dp(9))
                    background = ripple(palette.surface, 17)
                }
                line.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            if (group.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            body.addView(line)
        }
    }

    private fun updateHero() {
        val card = heroCard ?: return
        val place = Store.place()
        val now = Instant.now()
        val next = place?.let { PrayerEngine.next(it, Store.options(), now) }
        val title = if (next == null) tr("Choose a location", "Выбрать местоположение", "Интихоби макон")
            else "${prayerName(next.first)} · ${time(next.second)}"
        val timer = next?.let { duration(Duration.between(now, it.second.toInstant()).seconds) }.orEmpty()
        val active = place?.let { PrayerEngine.current(it, Store.options(), now) }
        val city = place?.let {
            val day = now.atZone(it.zone).toLocalDate()
            val hijri = runCatching { PrayerEngine.hijri(day, Store.options().hijriOffset) }.getOrNull()
            val civil = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(language()).format(day)
            val date = hijri?.let { h ->
                "${h.get(ChronoField.DAY_OF_MONTH)} ${hijriMonth(h.get(ChronoField.MONTH_OF_YEAR))} ${h.get(ChronoField.YEAR)}"
            }
            val prior = active?.takeIf { pair -> todayRows[pair.first]?.third != pair.second }
                ?.let { pair -> tr("Current", "Текущий", "Ҷорӣ") + " · " + prayerName(pair.first) + " " + time(pair.second) }
            val iqamah = active?.takeIf { Store.bool("panelPrayer", true) }?.let { (prayer, at) ->
                val delay = Store.int("after_$prayer", 0)
                val start = at.plusMinutes(delay.toLong()).toInstant()
                if (delay > 0 && start > now) tr("Iqamah", "Икамат", "Иқомат") +
                    " · " + duration(Duration.between(now, start).seconds) else null
            }
            val clock = if (Store.bool("panelClock")) time(now.atZone(it.zone)) else null
            val details = listOfNotNull(date.takeIf { Store.bool("panelHijri", true) },
                civil.takeIf { Store.bool("panelDate", true) }, clock, prior, iqamah)
            (listOf(it.label) + details).joinToString(" · ")
        }.orEmpty()
        if (heroPrayer?.text?.toString() != title) heroPrayer?.text = title
        if (countdown?.text?.toString() != timer) countdown?.text = timer
        countdown?.visibility = if (timer.isEmpty()) View.GONE else View.VISIBLE
        if (heroDetails?.text?.toString() != city) heroDetails?.text = city
        heroDetails?.visibility = if (city.isEmpty()) View.GONE else View.VISIBLE
        card.contentDescription = if (next == null) title else tr("Next prayer", "Следующий намаз", "Намози навбатӣ") +
            " · $title · " + tr("$timer left", "осталось $timer", "$timer монд") + " · $city"
        todayRows.forEach { (prayer, row) ->
            val (line, label, at) = row
            val upcoming = next?.second == at
            val current = active?.first == prayer && active.second == at
            val visual = when { upcoming -> "next"; current -> "current"; else -> "" }
            if (line.tag != visual) {
                line.tag = visual
                line.isSelected = upcoming || current
                val fill = if (upcoming || current) (palette.accent and 0x00ffffff) or
                    (if (upcoming) 0x30000000 else 0x19000000) else android.graphics.Color.TRANSPARENT
                line.background = if (line.isClickable) ripple(fill, 13) else card(fill, 13)
                label.setTextColor(if (upcoming || current) palette.accent else palette.title)
                val state = if (upcoming) tr(" · next", " · следующий", " · навбатӣ") else if (current)
                    tr(" · current", " · текущий", " · ҷорӣ") else ""
                line.contentDescription = "${label.text} · ${time(at)}$state"
            }
        }
    }

    private fun nextLabel(): String {
        val place = Store.place() ?: return tr("Prayer times · choose a location", "Расписание намазов · выберите город",
            "Ҷадвали намозҳо · шаҳрро интихоб кунед")
        val now = Instant.now()
        val next = PrayerEngine.next(place, Store.options(), now) ?: return centerSections().getValue("prayers")
        val left = duration(Duration.between(now, next.second.toInstant()).seconds)
        val nextName = prayerName(next.first)
        val nextTime = time(next.second)
        return tr("Next: $nextName at $nextTime · $left left", "Далее: $nextName в $nextTime · осталось $left", "Навбатӣ: $nextName соати $nextTime · $left монд")
    }

    private fun findPlace(body: LinearLayout): Place? {
        val place = Store.place()
        if (place == null) {
            body.note(tr("Select a location to calculate local times and directions.", "Для расчёта времени и направления выберите местоположение.",
                "Барои ҳисоб кардани вақт ва самт маконро интихоб кунед."))
            body.button(tr("Choose location", "Выбрать местоположение", "Интихоби макон")) { settings("locations") }
        }
        return place
    }

    private fun prayers() {
        val body = screen(centerSections().getValue("prayers")) { route("") }
        val place = findPlace(body) ?: return
        val options = Store.options()
        val now = Instant.now()
        val today = now.atZone(place.zone).toLocalDate()
        val tabs = listOf(tr("Today", "Сегодня", "Имрӯз"), tr("Tomorrow", "Завтра", "Фардо"),
            tr("Week", "Неделя", "Ҳафта"), tr("Month", "Месяц", "Моҳ"))
        val monthKinds = listOf(tr("Gregorian month", "Григорианский месяц", "Моҳи милодӣ"),
            tr("Hijri month", "Месяц Хиджры", "Моҳи ҳиҷрӣ"))
        val tabRow = row()
        tabs.forEachIndexed { index, label ->
            val chip = compactButton(label, index == scheduleTab.coerceAtMost(3)) {
                if (index != scheduleTab.coerceAtMost(3)) { scheduleTab = index; render() }
            }
            tabRow.addView(chip, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        body.addView(tabRow)
        body.note(place.label)
        if (scheduleTab >= 3) body.button(monthKinds[scheduleTab - 3]) {
            choose(tabs[3], monthKinds, scheduleTab - 3) { scheduleTab = it + 3; render() }
        }
        if (scheduleTab == 0) countdown = body.note(nextLabel())
        val dates = when (scheduleTab) {
            1 -> listOf(today.plusDays(1))
            2 -> List(7) { today.plusDays(it.toLong()) }
            3 -> today.withDayOfMonth(1).let { first -> List(first.lengthOfMonth()) { first.plusDays(it.toLong()) } }
            4 -> runCatching { PrayerEngine.hijri(today, options.hijriOffset) }.getOrNull()?.let { h ->
                val first = today.minusDays(h.get(ChronoField.DAY_OF_MONTH).toLong() - 1)
                List(h.lengthOfMonth()) { first.plusDays(it.toLong()) }
            } ?: listOf(today)
            else -> listOf(today)
        }
        val displayed = Prayer.entries.filterNot {
            (it == Prayer.DUHA && !Store.bool("showDuha", true)) ||
            (it == Prayer.MIDNIGHT && !Store.bool("showMidnight", true)) ||
            (it == Prayer.QIYAM && !Store.bool("showQiyam", true))
        }
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(language())
        val next = PrayerEngine.next(place, options, now)
        dates.forEach { date ->
            val schedule = PrayerEngine.schedule(date, place, options)
            body.heading(formatter.format(date))
            if (schedule.estimated) body.note(tr("Some times are estimated using a reference latitude.",
                "Некоторые времена рассчитаны по опорной широте.", "Баъзе вақтҳо бо арзи ҷуғрофии намунавӣ ҳисоб шудаанд."))
            displayed.forEach { prayer ->
                val time = schedule.times.getValue(prayer)
                fun rowText(moment: Instant, upcoming: ZonedDateTime?): String {
                    val secs = Duration.between(moment, time.toInstant()).seconds
                    val after = Store.int("after_$prayer", 0)
                    val iqamah = time.plusMinutes(after.toLong())
                    val iqamahLeft = Duration.between(moment, iqamah.toInstant()).seconds
                    val name = if (prayer == Prayer.DHUHR && options.friday != null && date.dayOfWeek == DayOfWeek.FRIDAY)
                        tr("Jumu’ah", "Джума", "Ҷумъа") else prayerName(prayer)
                    val relative = when {
                        scheduleTab != 0 -> ""
                        secs < 0 -> " · " + tr("${duration(-secs)} ago", "прошло ${duration(-secs)}", "${duration(-secs)} пеш")
                        upcoming == time -> " · " + tr("${duration(secs)} left", "осталось ${duration(secs)}", "${duration(secs)} монд")
                        else -> ""
                    }
                    val iqamahLine = if (after > 0) {
                        val remaining = if (scheduleTab == 0 && secs <= 0 && iqamahLeft > 0) " · ${duration(iqamahLeft)}" else ""
                        "\n" + tr("Iqamah", "Икамат", "Иқомат") + " ${time(iqamah)}$remaining"
                    } else ""
                    return "$name  ${time(time)}$relative$iqamahLine"
                }
                val label = rowText(now, next?.second)
                val view = if (PrayerEngine.obligatory(prayer)) body.button(label) { settings("prayer:${prayer.name}") }
                    else body.note(label)
                if (scheduleTab == 0) relativeRows.add { moment, upcoming ->
                    val updated = rowText(moment, upcoming)
                    if (view.text.toString() != updated) view.text = updated
                }
                view.apply {
                    background = card()
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(5)
                }
            }
        }
    }

    private fun qibla() {
        val body = screen(centerSections().getValue("qibla")) { route("") }
        val place = findPlace(body) ?: return
        val (direction, distance) = PrayerEngine.qibla(place)
        bearing = direction
        declination = GeomagneticField(place.latitude.toFloat(), place.longitude.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble()
        val degrees = direction.roundToInt() % 360
        val km = distance.roundToInt()
        body.heading(tr("From ${place.label} · $degrees° true", "От города ${place.label} · $degrees° от истинного севера",
            "Аз ${place.label} · $degrees° аз шимоли ҳақиқӣ"))
        body.note(tr("Distance to Makkah: $km km", "Расстояние до Мекки: $km км", "Масофа то Макка: $km км"))
        if (sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) == null &&
            (sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null || sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) == null)) {
            body.note(tr("This device has no compass sensors. Use the true bearing with a compass or map.",
                "На устройстве нет датчиков компаса. Используйте истинный азимут с картой или компасом.",
                "Дастгоҳ санҷандаи қутбнамо надорад. Азимутро бо харита ё қутбнамо истифода баред."))
            return
        }
        body.note(tr("Hold the phone level. Move it in a figure eight if the reading is unstable.",
            "Держите телефон горизонтально. При нестабильных показаниях опишите телефоном восьмёрку.",
            "Телефонро уфуқӣ нигоҳ доред. Агар самт ноустувор бошад, бо телефон рақами ҳаштро тасвир кунед."))
        compass = CompassFace().also { body.addView(it, LinearLayout.LayoutParams(-1, dp(215))) }
        compassStatus = body.note(tr("Waiting for compass", "Ожидание компаса", "Интизори қутбнамо"))
        body.button(tr("Read direction", "Озвучить направление", "Хондани самт")) {
            compassStatus?.let { it.announceForAccessibility(it.text) }
        }
        body.toggle(tr("Vibrate when aligned", "Вибрация при наведении", "Ларзиш ҳангоми ёфтани самт"),
            Store.bool("qiblaVibrate", true)) { Store.change("qiblaVibrate" to it) }
        body.toggle(tr("Announce when aligned", "Озвучивать наведение", "Эълон кардани ёфтани самт"),
            Store.bool("qiblaVoice", true)) { Store.change("qiblaVoice" to it) }
        body.toggle(tr("Sound when aligned (±3°)", "Звуковой сигнал при наведении (±3°)", "Садо ҳангоми ёфтани самт (±3°)"),
            Store.bool("qiblaSound", true)) { Store.change("qiblaSound" to it) }
        watchCompass()
    }

    private fun watchCompass() {
        sensors.unregisterListener(this)
        magnetic = null
        gravity = null
        heading = null
        compassGood = false
        aligned = false
        vector = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        } ?: false
        if (vector) compassGood = true
        val sampling = if (vector) listOf(Sensor.TYPE_MAGNETIC_FIELD)
            else listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD)
        sampling.forEach { type ->
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_ROTATION_VECTOR || (!vector && sensor?.type == Sensor.TYPE_MAGNETIC_FIELD)) compassGood = accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_LOW
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            Sensor.TYPE_ACCELEROMETER -> gravity = event.values.clone()
            Sensor.TYPE_MAGNETIC_FIELD -> {
                magnetic = event.values.clone()
                if (!vector) compassGood = event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_LOW
            }
        }
        if (vector && event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        if (!vector && !SensorManager.getRotationMatrix(rotationMatrix, null, gravity ?: return, magnetic ?: return)) return
        @Suppress("DEPRECATION")
        val rotation = windowManager.defaultDisplay.rotation
        val axes = when (rotation) {
            android.view.Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            android.view.Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            android.view.Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(rotationMatrix, axes.first, axes.second, displayMatrix)
        val h = Math.toDegrees(SensorManager.getOrientation(displayMatrix, angles)[0].toDouble()) + declination
        val old = heading ?: h
        heading = normalize(old + 0.18 * (normalize(h - old + 180.0) - 180.0))
        val delta = normalize(bearing - heading!! + 180.0) - 180.0
        val field = magnetic?.let { m -> sqrt(m[0]*m[0] + m[1]*m[1] + m[2]*m[2]) }
        val accurate = compassGood && (field == null || field in 22f..70f) && displayMatrix[8] > .63f
        compass?.rotationDegrees = delta.toFloat()
        compass?.invalidate()
        val state = when {
            !accurate -> tr("Interference or tilted phone. Hold flat and calibrate using a figure eight.",
                "Магнитные помехи или наклон. Держите ровно и выполните калибровку восьмёркой.",
                "Халали магнитӣ ё моилӣ. Телефонро уфуқӣ доред ва бо ҳашт танзим кунед.")
            abs(delta) <= 3.0 -> tr("Aligned with the Qibla", "Направление на Киблу найдено", "Самти қибла ёфт шуд")
            delta > 0 -> tr("Turn right ${abs(delta.roundToInt())}°", "Поверните направо на ${abs(delta.roundToInt())}°", "Ба рост ${abs(delta.roundToInt())}° гардед")
            else -> tr("Turn left ${abs(delta.roundToInt())}°", "Поверните налево на ${abs(delta.roundToInt())}°", "Ба чап ${abs(delta.roundToInt())}° гардед")
        }
        if (SystemClock.elapsedRealtime() - finishedFrame > 500) {
            compassStatus?.text = state
            finishedFrame = SystemClock.elapsedRealtime()
        }
        if (accurate && abs(delta) <= 3 && !aligned) {
            aligned = true
            if (Store.bool("qiblaSound", true)) runCatching {
                val cue = tone ?: android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 26).also { tone = it }
                cue.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 130)
            }
            if (Store.bool("qiblaVoice", true)) compassStatus?.announceForAccessibility(state)
            if (Store.bool("qiblaVibrate", true)) {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } else if (!accurate || abs(delta) > 8) aligned = false
    }

    private inner class CompassFace : View(this@IslamicActivity) {
        var rotationDegrees = 0f
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val size = min(cx, cy) * 0.86f
            ink.color = palette.surface
            canvas.drawCircle(cx, cy, size, ink)
            canvas.save()
            canvas.rotate(rotationDegrees, cx, cy)
            ink.color = palette.accent
            val arrow = android.graphics.Path().apply {
                moveTo(cx, cy - size * .75f); lineTo(cx - size * .21f, cy + size * .36f)
                lineTo(cx, cy + size * .11f); lineTo(cx + size * .21f, cy + size * .36f); close()
            }
            canvas.drawPath(arrow, ink)
            canvas.restore()
        }
    }

    private fun calendar() {
        val body = screen(centerSections().getValue("calendar")) { route("") }
        val now = LocalDate.now(Store.place()?.zone ?: ZoneId.systemDefault())
        val correction = Store.options().hijriOffset
        val date = runCatching { PrayerEngine.hijri(now, correction).plus(calendarMonth, java.time.temporal.ChronoUnit.MONTHS) }.getOrNull()
        if (date == null) {
            body.note(tr("Date is outside the available Hijri calendar.", "Дата вне диапазона календаря Хиджры.", "Сана берун аз ҳудуди тақвими ҳиҷрӣ аст."))
            body.button(tr("Today", "Сегодня", "Имрӯз")) { calendarMonth = 0; render() }
            return
        }
        val month = date.get(ChronoField.MONTH_OF_YEAR)
        val year = date.get(ChronoField.YEAR)
        val first = date.with(ChronoField.DAY_OF_MONTH, 1)
        val name = hijriMonth(month)
        val header = row().apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(iconButton(R.drawable.ui_previous, tr("Previous month", "Предыдущий месяц", "Моҳи пеш")) {
            calendarMonth--
            render()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val yearButton = compactButton("$name $year") {
            number(tr("Choose Hijri year", "Выбрать год Хиджры", "Интихоби соли ҳиҷрӣ"), year, 1300..1600) {
                calendarMonth += (it - year) * 12L
                render()
            }
        }.apply {
            contentDescription = tr("$name $year · choose year", "$name $year · выбрать год", "$name $year · интихоби сол")
        }
        header.addView(yearButton, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(iconButton(R.drawable.ui_next, tr("Next month", "Следующий месяц", "Моҳи навбатӣ")) {
            calendarMonth++
            render()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(compactButton(tr("Today", "Сегодня", "Имрӯз")) { calendarMonth = 0; render() },
            LinearLayout.LayoutParams(-2, dp(48)))
        body.addView(header)
        body.toggle(tr("Month number", "Номер месяца", "Рақами моҳ"), Store.bool("hijriNumbers")) {
            Store.change("hijriNumbers" to it); render()
        }
        val start = first.get(ChronoField.DAY_OF_WEEK) - 1
        val dayFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(language())
        val weekday = row()
        DayOfWeek.entries.forEach { day ->
            weekday.addView(text(day.getDisplayName(java.time.format.TextStyle.NARROW, language()), 13f).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(0, dp(43), 1f))
        }
        body.addView(weekday)
        var row: LinearLayout? = null
        for (index in 0 until ((start + date.lengthOfMonth() + 6) / 7) * 7) {
            if (index % 7 == 0) row = row().also { body.addView(it) }
            val n = index - start + 1
            val view = if (n in 1..date.lengthOfMonth()) {
                val day = LocalDate.from(first.with(ChronoField.DAY_OF_MONTH, n.toLong())).minusDays(correction.toLong())
                val event = holiday(month, n)
                text(n.toString(), 15f).apply {
                    gravity = Gravity.CENTER
                    contentDescription = "$n $name $year, ${dayFormat.format(day)}" + if (event != null) ", $event" else ""
                    isSelected = day == now
                    background = card(if (day == now) palette.accent else palette.surface, 9)
                    if (day == now) setTextColor(palette.background)
                    setOnClickListener { message(contentDescription.toString()) }
                }
            } else View(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            row?.addView(view, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) })
        }
        (1..date.lengthOfMonth()).forEach { n -> holiday(month, n)?.let { body.note("$n $name · $it") } }
        body.note(tr("The civil date may differ from local crescent observations.", "Календарная дата может отличаться от местного наблюдения полумесяца.",
            "Санаи тақвим метавонад аз мушоҳидаи маҳаллии ҳилол фарқ кунад."))
    }

    private fun weather() {
        val title = tr("Weather","Погода","Ҳаво")
        val body = screen(title) { route("") }
        val place = findPlace(body) ?: return
        if (!Store.bool("panelWeather")) {
            body.note(tr("Enable the optional weather service in the center settings.","Включите погоду в настройках центра.","Ҳаворо дар танзимоти марказ фаъол кунед."))
            body.button(tr("Center settings","Настройки центра","Танзимоти марказ")) { settings("centerAppearance") }
            return
        }
        body.heading(place.label)
        val value = body.note(tr("Loading…","Загрузка…","Боргирӣ…"))
        Thread {
            val result = com.muslimtj.app.islamic_tools.PanelData.temperature(applicationContext,place)
            runOnUiThread { if (section == "weather" && !isDestroyed) value.text = result.orEmpty() }
        }.start()
    }

    private fun moon() {
        val body = screen(centerSections().getValue("moon")) { route("") }
        val place = findPlace(body) ?: return
        val today = LocalDate.now(place.zone)
        val date = today.plusDays(moonDay)
        val noon = date.atTime(12, 0).atZone(place.zone).toInstant()
        val lunar = LunarEngine.position(noon)
        val daily = LunarEngine.day(date, place)
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(language())
        val phases = listOf(tr("New Moon", "Новолуние", "Моҳи нав"), tr("Waxing crescent", "Растущий серп", "Ҳилоли афзоянда"),
            tr("First quarter", "Первая четверть", "Чоряки аввал"), tr("Waxing gibbous", "Растущая Луна", "Моҳи афзоянда"),
            tr("Full Moon", "Полнолуние", "Моҳи пурра"), tr("Waning gibbous", "Убывающая Луна", "Моҳи камшаванда"),
            tr("Last quarter", "Последняя четверть", "Чоряки охир"), tr("Waning crescent", "Убывающий серп", "Ҳилоли камшаванда"))
        val phaseIndex = (lunar.phase / 45).roundToInt() % 8
        body.heading(formatter.format(date))
        body.addView(MoonDisk(this, moonTexture, lunar.phase), LinearLayout.LayoutParams(-1, dp(244)))
        body.heading(phases[phaseIndex])
        fun decimal(value: Double, digits: Int = 1) = String.format(language(), "%.${digits}f", value)
        fun clock(instant: Instant?) = instant?.let { time(it.atZone(place.zone)) } ?: "—"
        fun dayClock(instant: Instant?) = instant?.atZone(place.zone)?.let { "${it.toLocalDate()} · ${time(it)}" } ?: "—"
        body.note(tr("Illuminated", "Освещённость", "Равшанӣ") + " · " + decimal(lunar.illuminated * 100) + "%")
        body.note(tr("Moon age, days", "Возраст Луны, дней", "Синни Моҳ, рӯз") + " · " + decimal(daily.age))
        body.note(tr("Earth–Moon distance, km", "Расстояние Земля–Луна, км", "Масофаи Замин то Моҳ, км") + " · " + decimal(lunar.distance, 0))
        body.note(tr("Moonrise", "Восход Луны", "Тулӯи Моҳ") + " · " + clock(daily.rise))
        body.note(tr("Moonset", "Заход Луны", "Ғуруби Моҳ") + " · " + clock(daily.set))
        body.note(tr("Next New Moon", "Ближайшее новолуние", "Моҳи нави навбатӣ") + " · " + dayClock(daily.upcomingNew))
        body.note(tr("Next Full Moon", "Ближайшее полнолуние", "Моҳи пурраи навбатӣ") + " · " + dayClock(daily.upcomingFull))
        body.button(tr("Previous day", "Предыдущий день", "Рӯзи пеш")) { moonDay--; render() }
        body.button(tr("Next day", "Следующий день", "Рӯзи навбатӣ")) { moonDay++; render() }
        body.button(tr("Today", "Сегодня", "Имрӯз")) { moonDay = 0L; render() }
        body.heading(tr("Crescent visibility · three evenings", "Видимость Хиляля · три вечера", "Дидани ҳилол · се шом"))
        repeat(3) { offset ->
            val evening = date.plusDays(offset.toLong())
            body.heading(formatter.format(evening))
            val result = LunarEngine.crescent(evening, place)
            if (result == null) body.note(tr("No local sunset to evaluate", "Нет местного заката для расчёта", "Барои ҳисоб ғуруби маҳаллӣ нест"))
            else {
                val zone = when (result.score) {
                    'A' -> tr("Visible to the eye", "Видим невооружённым глазом", "Бо чашми одӣ дида мешавад")
                    'B' -> tr("Optical aid helpful", "Поможет оптика", "Асбоби оптикӣ кумак мекунад")
                    'C' -> tr("Optical aid required", "Нужна оптика", "Асбоби оптикӣ лозим аст")
                    else -> tr("New crescent not expected", "Новый серп не ожидается", "Ҳилоли нав дар назар нест")
                }
                body.note("${result.score} · $zone")
                body.note(tr("Moon altitude at sunset", "Высота Луны на закате", "Баландии Моҳ ҳангоми ғуруб") + " · ${decimal(result.altitude)}°")
                body.note("ARCV ${decimal(result.arc)}° · ARCL ${decimal(result.elongation)}° · DAZ ${decimal(result.azimuthDifference)}° · W ${decimal(result.width, 2)}′")
                body.note(tr("Best observation time", "Лучшее время наблюдения", "Вақти беҳтарини мушоҳида") + " · ${clock(result.best)}")
                body.note(tr("Sunset to moonset", "От заката до захода Луны", "Аз ғуруби офтоб то ғуруби Моҳ") +
                    " · ${clock(result.sunset)} – ${clock(result.moonset)}")
            }
        }
    }

    private fun dhikr() {
        val groups = dhikrGroups()
        val title = if (dhikrGroup in groups.indices) groups[dhikrGroup] else centerSections().getValue("dhikr")
        val body = screen(title) {
            if (dhikrGroup >= 0) { dhikrGroup = -1; render() } else route("")
        }
        if (dhikrGroup !in groups.indices) {
            groups.forEachIndexed { index, name -> body.button(name) { dhikrGroup = index; render() } }
            body.button(tr("Dhikr reminders", "Напоминания о зикрах", "Ёдраси зикрҳо")) { settings("reminders") }
            return
        }
        val rows = assets.open("dhikr.tsv").bufferedReader().useLines { lines ->
            lines.map { it.split('	') }.filter { it.size >= 8 && it[0].toIntOrNull() == dhikrGroup }.toList()
        }
        val today = LocalDate.now(Store.place()?.zone ?: ZoneId.systemDefault())
        displayedDhikrDate = today
        if (dhikrGroup == 2) {
            val prayers = Prayer.entries.filter(PrayerEngine::obligatory)
            val label = tr("After", "После", "Пас аз")
            body.button("$label ${prayerName(dhikrPrayer)}") {
                choose(label, prayers.map(::prayerName), prayers.indexOf(dhikrPrayer)) { dhikrPrayer = prayers[it]; render() }
            }
        }
        migrateDhikr(today)
        rows.forEach { part ->
            val id = part[7]
            val contextual = dhikrPrayer == Prayer.FAJR || dhikrPrayer == Prayer.MAGHRIB
            if ((id == "2-9" && !contextual) || (id == "2-10" && dhikrPrayer != Prayer.FAJR)) return@forEach
            val count = if (id == "2-7" && contextual) 3 else part[1].toInt()
            val prayerKey = if (dhikrGroup == 2) "_${dhikrPrayer.name}" else ""
            val key = "dhikr2_${today}_$id$prayerKey"
            var progress = Store.runtime.getInt(key, 0).coerceIn(0,count)
            val panel = column().apply { background = card(radius = 20); setPadding(dp(10), dp(8), dp(10), dp(8)) }
            panel.addView(text(part[2], 24f).apply {
                textDirection = View.TEXT_DIRECTION_RTL
                textLocale = java.util.Locale.forLanguageTag("ar")
                gravity = Gravity.END
                typeface = Typeface.SERIF
            })
            panel.note(part[3])
            panel.note(tr(part[4], part[5], part[6]))
            part.getOrNull(8)?.takeIf(String::isNotBlank)?.let { panel.note(it) }
            fun label() = tr("Repetitions $progress of $count", "Повторения $progress из $count", "Такрор $progress аз $count")
            lateinit var counter: android.widget.Button
            fun reset() {
                progress = 0
                Store.runtime.edit().remove(key).apply()
                counter.text = label()
                counter.announceForAccessibility(counter.text)
            }
            counter = compactButton(label(), selected = true) {
                progress = (progress + 1).coerceAtMost(count)
                Store.runtime.edit().putInt(key, progress).apply()
                counter.text = label()
                counter.announceForAccessibility(counter.text)
            }
            customActions(counter, listOf(tr("Reset counter", "Сбросить счётчик", "Сифр кардани ҳисобкунак") to ::reset))
            val controls = row()
            controls.addView(counter, LinearLayout.LayoutParams(0, -2, 1f))
            controls.addView(compactButton(tr("Reset", "Сброс", "Сифр"), action = ::reset).apply {
                contentDescription = tr("Reset counter", "Сбросить счётчик", "Сифр кардани ҳисобкунак")
                setPadding(dp(9), 0, dp(9), 0)
            }, LinearLayout.LayoutParams(-2, -2))
            panel.addView(controls)
            body.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun migrateDhikr(date: LocalDate) {
        val runtime = Store.runtime
        val marker = "dhikr2_migrated_$date"
        if (runtime.getBoolean(marker, false)) return
        val cutoff = date.minusDays(30)
        val cleanup = runtime.edit()
        runtime.all.keys.forEach { key ->
            val stamp = Regex("^(?:dhikr2_(?:migrated_)?|count_)([0-9]{4}-[0-9]{2}-[0-9]{2})").find(key)?.groupValues?.get(1)
            if (stamp != null && stamp < cutoff.toString()) cleanup.remove(key)
        }
        cleanup.apply()
        val editor = runtime.edit()
        val groups = listOf(listOf("0-1","0-11","0-14"),listOf("1-1","1-8","1-14"),
            listOf("2-1","2-2","","","","2-6"),listOf("3-4","3-8","3-9","3-10"))
        groups.forEachIndexed { group, ids ->
            ids.forEachIndexed { index, id ->
                val old = "count_${date}_${group}_$index"
                if (id.isNotBlank() && runtime.contains(old)) {
                    val suffix = if (group == 2) "_${dhikrPrayer.name}" else ""
                    editor.putInt("dhikr2_${date}_$id$suffix", runtime.getInt(old,0))
                }
            }
        }
        val combined = (2..4).minOf { runtime.getInt("count_${date}_2_$it",0) }
        if (combined > 0) editor.putInt("dhikr2_${date}_2-5_${dhikrPrayer.name}",combined)
        editor.putBoolean(marker,true).apply()
    }

    private fun dhikrGroups() = listOf(tr("Morning", "Утренние", "Саҳар"),
        tr("Evening", "Вечерние", "Шом"), tr("After prayer", "После намаза", "Пас аз намоз"), tr("Before sleep", "Перед сном", "Пеш аз хоб"))
}

fun android.content.Context.centerSections() = linkedMapOf(
    "prayers" to tr("Prayer schedule", "Расписание намазов", "Ҷадвали намозҳо"),
    "qibla" to tr("Qibla compass", "Компас Киблы", "Қутбнамои қибла"),
    "dhikr" to tr("Dhikr", "Зикры", "Зикрҳо"),
    "calendar" to tr("Hijri calendar", "Календарь Хиджры", "Тақвими ҳиҷрӣ"),
    "moon" to tr("Moon and Hilal", "Луна и Хиляль", "Моҳ ва ҳилол"),
    "weather" to tr("Weather","Погода","Ҳаво"),
    "reminders" to tr("Reminders", "Напоминания", "Ёдраскуниҳо")
)

fun android.content.Context.hijriMonth(month: Int): String = if (Store.bool("hijriNumbers")) "%02d".format(language(), month) else
    tr("Muharram|Safar|Rabi I|Rabi II|Jumada I|Jumada II|Rajab|Sha’ban|Ramadan|Shawwal|Dhul Qa’dah|Dhul Hijjah",
        "Мухаррам|Сафар|Раби аль-авваль|Раби ас-сани|Джумада аль-уля|Джумада ас-сания|Раджаб|Шаабан|Рамадан|Шавваль|Зуль-када|Зуль-хиджа",
        "Муҳаррам|Сафар|Рабиъулаввал|Рабиъуссонӣ|Ҷумодиюлаввал|Ҷумодиуссонӣ|Раҷаб|Шаъбон|Рамазон|Шаввол|Зулқаъда|Зулҳиҷҷа")
        .split('|').getOrElse(month - 1) { month.toString() }

fun android.content.Context.holiday(month: Int, day: Int): String? = when (month * 100 + day) {
    101 -> tr("Hijri New Year", "Начало года Хиджры", "Соли нави ҳиҷрӣ")
    110 -> tr("Ashura", "Ашура", "Ошӯро")
    727 -> tr("Isra and Mi’raj", "Исра и Мирадж", "Исро ва Меъроҷ")
    901 -> tr("Beginning of Ramadan", "Начало Рамадана", "Оғози Рамазон")
    921, 923, 925, 927, 929 -> tr("Odd night of the last ten nights · seek Laylat al-Qadr", "Нечётная ночь последней декады · поиск Лейлат аль-Кадр",
        "Шаби тоқи даҳаи охир · ҷустуҷӯи Шаби қадр")
    1001 -> tr("Eid al-Fitr", "Ид аль-Фитр", "Иди Фитр")
    1209 -> tr("Day of Arafah", "День Арафа", "Рӯзи Арафа")
    1210 -> tr("Eid al-Adha", "Ид аль-Адха", "Иди Қурбон")
    else -> null
}
