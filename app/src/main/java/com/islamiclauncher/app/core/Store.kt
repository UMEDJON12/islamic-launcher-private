package com.islamiclauncher.app.core

import android.content.Context
import android.content.res.Configuration
import android.content.SharedPreferences
import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.*
import com.islamiclauncher.app.prayer_engine.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

@Entity(tableName = "sections")
data class Section(@PrimaryKey val name: String, val json: String)

@Dao
interface Sections {
    @Query("SELECT * FROM sections WHERE name = :name") fun read(name: String): Section?
    @Query("SELECT * FROM sections") fun all(): List<Section>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun write(row: Section)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun writeAll(rows: List<Section>)
    @Query("DELETE FROM sections") fun clear()
}

@androidx.room.Database(entities = [Section::class], version = 1, exportSchema = true)
abstract class Database : RoomDatabase() { abstract fun sections(): Sections }

object Store {
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var database: Database
    lateinit var runtime: SharedPreferences
        private set
    private val key = stringPreferencesKey("settings")
    @Volatile private var cached = JSONObject()

    // In-memory consumers always read the initial values after process start.
    @Volatile var settingsRevision = 0L
        private set
    private val homeWrites = java.util.concurrent.atomic.AtomicLong()
    val homeRevision get() = homeWrites.get()

    fun initialize(app: Context) {
        database = Room.databaseBuilder(app, Database::class.java, "launcher.db").build()
        runtime = app.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        dataStore = PreferenceDataStoreFactory.create { app.preferencesDataStoreFile("launcher") }
        cached = runCatching { JSONObject(runBlocking(Dispatchers.IO) { dataStore.data.first()[key] ?: "{}" }) }
            .getOrDefault(JSONObject())
    }

    fun settings() = JSONObject(cached.toString())
    fun bool(name: String, fallback: Boolean = false) = cached.optBoolean(name, fallback)
    fun int(name: String, fallback: Int) = cached.optInt(name, fallback)
    fun text(name: String, fallback: String = "") = cached.optString(name, fallback)

    @Synchronized fun change(vararg updates: Pair<String, Any?>) {
        val settings = settings()
        updates.forEach { (name, value) -> if (value == null) settings.remove(name) else settings.put(name, value) }
        save(settings)
    }

    private fun save(settings: JSONObject) {
        val data = settings.toString()
        runBlocking(Dispatchers.IO) { dataStore.edit { it[key] = data } }
        cached = JSONObject(data)
        settingsRevision++
    }

    private val profiles = setOf("home", "tabs", "locations", "reminders", "widgets", "layoutProfiles")
    private val layoutKeys = setOf(
        "pages","defaultPage","homeColumns","homeRows","margin","homeLocked","keepPage","rotate","wallpaper","wallpaperScroll","wallpaperShade",
        "darkBars","immersion","effect","animation","pageSpeed","launchAnimation","fullWidgets","clockScale","readerPlacement","doubleTapEmptyLock","folderTitles","folderCorner",
        "homeSearch","screenSearchBar","islamicPage","panel","panelPrayer","panelDate","panelHijri","panelClock","panelWeather","panelCalendar","panelAction",
        "widgetActionsButton","widgetResizeMode","dockColumns","dock","dockLabels","dockRows","dockPages","dockHeight","dockCorner","dockOpacity","dockColor","dockShadow","dockIndicator","dockSearch","dockDrawer",
        "drawerColumns","drawerOpacity","drawerColor","drawerRemember","drawerClose","hideTabbed","frequent","frequentDivider","searchHidden","hideIconPacks",
        "drawerBlur","drawerLegacyBackdrop","drawerOverscroll","autoAddApps","iconSize","labelSize","labelLines","labelColor","labelShadow",
        "iconBack","iconShape","iconPack","styleLegacyIcons","dynamicIcons","badges","badgeNumber","badgeColor","badgePosition","badgeLeft","badgeSize"
    )
    fun array(section: String) = runBlocking(Dispatchers.IO) {
        JSONArray(database.sections().read(section)?.json ?: "[]")
    }

    fun write(section: String, content: JSONArray) = runBlocking(Dispatchers.IO) {
        database.sections().write(Section(section, content.toString()))
        if (section == "home") homeWrites.incrementAndGet()
        Unit
    }

    fun writeSections(vararg sections: Pair<String, JSONArray>) = runBlocking(Dispatchers.IO) {
        database.sections().writeAll(sections.map { (name, entries) -> Section(name, entries.toString()) })
        if (sections.any { it.first == "home" }) homeWrites.incrementAndGet()
        Unit
    }

    fun backup(): JSONObject = runBlocking(Dispatchers.IO) {
        val sections = JSONObject()
        database.sections().all().filter { it.name in profiles }.forEach { sections.put(it.name, JSONArray(it.json)) }
        val widgets = sections.optJSONArray("widgets")?.objects().orEmpty().associateBy { it.optInt("widgetId", -1) }
        sections.optJSONArray("home")?.objects().orEmpty().filter { it.optString("kind") == "widget" }.forEach { item ->
            widgets[item.optInt("widgetId", -1)]?.let { config ->
                item.put("widgetAppearance", JSONObject(config.toString()).apply { remove("widgetId") })
            }
        }
        sections.optJSONArray("layoutProfiles")?.objects()?.forEach { profile ->
            profile.optJSONObject("data")?.optJSONArray("home")?.objects()?.forEach { it.remove("widgetId") }
        }
        JSONObject().put("version", 1).put("settings", settings()).put("sections", sections)
    }

    @Synchronized fun restore(data: JSONObject) {
        require(data.getInt("version") == 1)
        val config = data.getJSONObject("settings")
        val sections = data.getJSONObject("sections")
        val rows = profiles.filter { it != "layoutProfiles" || sections.has(it) }.map { name ->
            val array = if (sections.has(name)) sections.getJSONArray(name) else JSONArray()
            require(array.length() <= 8192)
            require((0 until array.length()).all { array.optJSONObject(it) != null })
            if (name == "locations") array.objects().forEach(::decodePlace)
            if (name == "home") array.objects().forEach {
                require(it.optString("id").isNotBlank() && it.optString("kind") in listOf("app", "dock", "folder", "widget", "action", "web_shortcut"))
                if (it.optString("kind") == "widget") {
                    if (!it.has("width")) it.put("width", 2)
                    if (!it.has("height")) it.put("height", 2)
                }
            }
            if (name == "home" || name == "widgets") {
                array.objects().forEach { obj ->
                    obj.remove("widgetId")
                }
            }
            Section(name, if (name == "widgets") "[]" else array.toString())
        }
        val original = settings()
        save(config)
        try {
            runBlocking(Dispatchers.IO) { database.sections().writeAll(rows) }
            homeWrites.incrementAndGet()
        } catch (failure: Exception) {
            save(original)
            throw failure
        }
    }

    @Synchronized internal fun importPoco(layout: PocoLayout.Import) {
        val previous = settings()
        val updated = JSONObject(previous.toString())
        layout.settings.forEach { (name, value) -> updated.put(name, value) }
        save(updated)
        try {
            writeSections("home" to layout.home, "widgets" to JSONArray())
        } catch (failure: Exception) {
            save(previous)
            throw failure
        }
    }

    fun layoutSnapshot(): JSONObject {
        val backup = backup()
        val options = JSONObject()
        val settings = backup.getJSONObject("settings")
        settings.keys().asSequence().filter { it in layoutKeys }.forEach { options.put(it,settings.get(it)) }
        return JSONObject().put("settings",options)
            .put("home",backup.getJSONObject("sections").optJSONArray("home") ?: JSONArray())
            .put("tabs",backup.getJSONObject("sections").optJSONArray("tabs") ?: JSONArray())
    }

    @Synchronized fun applyLayout(profile: JSONObject) {
        val configuration = profile.getJSONObject("settings")
        val home = profile.getJSONArray("home")
        val tabs = profile.getJSONArray("tabs")
        require(home.length() <= 8192 && tabs.length() <= 8192)
        require(home.objects().size == home.length() && tabs.objects().size == tabs.length())
        require(home.objects().all { it.optString("id").isNotEmpty() && it.optString("kind") in listOf("app","dock","folder","widget","action","web_shortcut") })
        val original = settings()
        val updated = JSONObject(original.toString())
        layoutKeys.forEach { key -> if (configuration.has(key)) updated.put(key,configuration.get(key)) else updated.remove(key) }
        save(updated)
        try {
            writeSections("home" to home, "tabs" to tabs)
        } catch (failure: Exception) {
            save(original)
            throw failure
        }
    }

    @Synchronized fun reset() {
        runBlocking(Dispatchers.IO) { database.sections().clear() }
        homeWrites.incrementAndGet()
        save(JSONObject())
    }

    fun place(): Place? {
        val config = cached
        return config.optJSONObject("place")?.let { runCatching { decodePlace(it) }.getOrNull() }
    }

    fun encodePlace(place: Place): JSONObject = JSONObject()
        .put("label", place.label).put("lat", place.latitude).put("lon", place.longitude).put("zone", place.zone.id)
    fun decodePlace(data: JSONObject) = Place(data.getString("label"), data.getDouble("lat"),
        data.getDouble("lon"), ZoneId.of(data.getString("zone")))

    fun options() = Options(
        method = readEnum(text("method"), Method.KARACHI),
        hanafi = bool("hanafi", true),
        latitudeRule = readEnum(text("highLatitude"), LatitudeRule.ANGLE),
        daylight = readEnum(text("daylight"), Daylight.AUTO),
        ramadanExtra = bool("ramadanExtra", true),
        fajrAngle = (cached.optDouble("fajrAngle", 18.0).takeIf { it.isFinite() } ?: 18.0).coerceIn(1.0, 30.0),
        ishaAngle = (cached.optDouble("ishaAngle", 17.0).takeIf { it.isFinite() } ?: 17.0).coerceIn(1.0, 30.0),
        offsets = Prayer.entries.associateWith { int("offset_$it", 0).coerceIn(-180, 180) },
        hijriOffset = int("hijriOffset", 0).coerceIn(-2, 2),
        friday = runCatching { LocalTime.parse(text("friday")) }.getOrNull(),
        dhuhr = if (bool("fixedDhuhr")) runCatching { LocalTime.parse(text("dhuhrTime", "12:30")) }.getOrNull() else null
    )

    inline fun <reified E : Enum<E>> readEnum(value: String, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == value } ?: fallback
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun Iterable<JSONObject>.jsonArray() = JSONArray(toList())
fun Context.language(): Locale {
    val configured = if (Build.VERSION.SDK_INT >= 33) getSystemService(LocaleManager::class.java).applicationLocales
        .takeUnless { it.isEmpty }?.get(0)?.language.orEmpty() else Store.text("language")
    if (configured in listOf("ru", "tg", "en")) return Locale.forLanguageTag(configured)
    val system = android.content.res.Resources.getSystem().configuration.locales[0].language
    return Locale.forLanguageTag(if (system in listOf("en", "ru", "tg")) system else "en")
}

fun Context.localized(): Context = createConfigurationContext(Configuration(resources.configuration).apply {
    setLocales(LocaleList(language()))
})

fun Context.tr(en: String, ru: String, tg: String): String = when (language().language) {
    "ru" -> ru
    "tg" -> tg
    else -> en
}

fun Context.prayerName(prayer: Prayer): String = when (prayer) {
    Prayer.FAJR -> tr("Fajr", "Фаджр", "Бомдод")
    Prayer.SUNRISE -> tr("Sunrise", "Восход", "Тулӯи офтоб")
    Prayer.DUHA -> tr("Duha", "Духа", "Зуҳо")
    Prayer.DHUHR -> tr("Dhuhr", "Зухр", "Пешин")
    Prayer.ASR -> tr("Asr", "Аср", "Аср")
    Prayer.MAGHRIB -> tr("Maghrib", "Магриб", "Шом")
    Prayer.ISHA -> tr("Isha", "Иша", "Хуфтан")
    Prayer.MIDNIGHT -> tr("Midnight", "Полночь", "Нисфи шаб")
    Prayer.QIYAM -> tr("Qiyam", "Киям", "Қиём")
}

fun Context.time(value: java.time.ZonedDateTime): String =
    java.time.format.DateTimeFormatter.ofPattern(if (Store.bool("twelveHour")) "h:mm a" else "HH:mm", language()).format(value)

fun Context.duration(seconds: Long): String {
    val minutes = (seconds.coerceAtLeast(0) + 59) / 60
    val remainder = minutes % 60
    return if (minutes < 60) tr("$minutes min", "$minutes мин", "$minutes дақ")
    else tr("${minutes / 60} h $remainder min", "${minutes / 60} ч $remainder мин", "${minutes / 60} с $remainder дақ")
}
