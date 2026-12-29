package com.tjlauncher.app.core

import android.content.Context
import android.content.res.Configuration
import android.content.SharedPreferences
import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

@Entity(tableName = "sections")
data class Section(@PrimaryKey val name: String, val json: String)

@Dao
interface Sections {
    @Query("SELECT * FROM sections WHERE name = :name") fun read(name: String): Section?
    @Query("SELECT * FROM sections") fun all(): List<Section>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun write(row: Section)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun writeAll(rows: List<Section>)
    @Query("DELETE FROM sections WHERE name GLOB :pattern") fun deleteParts(pattern: String)
}

@androidx.room.Database(entities = [Section::class], version = 1, exportSchema = true)
abstract class Database : RoomDatabase() { abstract fun sections(): Sections }

// Keep individual SQLite rows small even for profiles containing many layouts.
internal fun splitSection(row: Section): List<Section> {
    if (row.json.length <= 200_000) return listOf(row)
    val parts = mutableListOf<Section>()
    var start = 0
    while (start < row.json.length) {
        var end = minOf(row.json.length, start + 200_000)
        if (row.json[end - 1].isHighSurrogate() && end < row.json.length) end--
        parts.add(Section("${row.name}#${parts.size}", row.json.substring(start, end)))
        start = end
    }
    return parts + Section(row.name, "#${parts.size}")
}

internal fun joinSections(rows: List<Section>): Map<String, String> {
    val byName = rows.associate { it.name to it.json }
    return byName.filterKeys { '#' !in it }.mapValues { (name, value) ->
        if (!value.startsWith("#")) value else buildString {
            repeat(value.drop(1).toInt()) { append(byName.getValue("$name#$it")) }
        }
    }
}

internal val HOME_KINDS = setOf(
    "app", "dock", "folder", "widget", "action", "web_shortcut", "pin_shortcut", "legacy_shortcut"
)

internal fun isDockItem(item: JSONObject): Boolean =
    item.optString("kind") == "dock" || item.optBoolean("dock")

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
        // Read the legacy preference once. New snapshots share a transaction with the layout.
        val initial = runBlocking(Dispatchers.IO) { joinSections(database.sections().all()) }
        sections = initial
        cached = runCatching {
            JSONObject(initial[CONFIG] ?: runBlocking(Dispatchers.IO) { dataStore.data.first()[key] ?: "{}" })
        }.getOrElse {
            runtime.edit().putBoolean("storageError", true).apply()
            JSONObject()
        }
    }

    private const val CONFIG = "_settings"
    @Volatile private var sections: Map<String, String> = emptyMap()
    private val disk = java.util.concurrent.Executors.newSingleThreadExecutor()

    // One ordered writer. Never expose live, mutable JSON objects to another thread.
    private fun persist(rows: List<Section>, durable: Boolean = false) {
        val task = Runnable {
            val parts = rows.flatMap(::splitSection)
            database.runInTransaction(Runnable {
                val dao = database.sections()
                rows.forEach { dao.deleteParts("${it.name}#*") }
                dao.writeAll(parts)
            })
        }
        if (durable) disk.submit(task).get()
        else disk.execute {
            try { task.run() } catch (e: Exception) {
                com.tjlauncher.app.diagnostics.Diagnostics.failure("Storage", e)
                runtime.edit().putBoolean("storageError", true).apply()
            }
        }
        sections = sections + rows.associate { it.name to it.json }
        if (rows.any { it.name == "home" }) homeWrites.incrementAndGet()
        rows.firstOrNull { it.name == CONFIG }?.let {
            cached = JSONObject(it.json)
            settingsRevision++
        }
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

    private fun save(settings: JSONObject) = persist(listOf(Section(CONFIG, settings.toString())))

    private val profiles = setOf("home", "tabs", "layoutProfiles")
    private val layoutKeys = MenuKind.entries.map { it.preference }.toSet() + setOf(
        "pages","defaultPage","homeColumns","homeRows","margin","homeLocked","fillEmptyCells","removeEmptyPages","keepPage","rotate","wallpaper","wallpaperScroll","wallpaperShade",
        "darkBars","immersion","effect","animation","pageSpeed","launchAnimation","fullWidgets","clockScale","readerPlacement","doubleTapEmptyLock","announceEmptyCells","folderTitles","folderCorner",
        "homeSearch","screenSearchBar",
        "widgetActionsButton","widgetResizeMode","dockColumns","dock","dockLabels","dockRows","dockPages","dockHeight","dockCorner","dockOpacity","dockColor","dockShadow","dockIndicator","dockSearch","dockDrawer",
        "drawerColumns","drawerOpacity","drawerColor","drawerRemember","drawerClose","hideTabbed","frequent","frequentDivider","searchHidden","hideIconPacks",
        "drawerBlur","drawerLegacyBackdrop","drawerOverscroll","autoAddApps","iconSize","labelSize","labelLines","labelColor","labelShadow",
        "iconBack","iconShape","iconPack","styleLegacyIcons","dynamicIcons","badges","badgeNumber","badgeColor","badgePosition","badgeLeft","badgeSize"
    )
    fun array(section: String) = JSONArray(sections[section] ?: "[]")

    fun write(section: String, content: JSONArray) = writeSections(section to content)

    @Synchronized fun writeSections(vararg sections: Pair<String, JSONArray>) {
        persist(sections.map { (name, entries) -> Section(name, entries.toString()) })
    }

    @Synchronized fun writeLayout(home: JSONArray, tabs: JSONArray?, pages: Int, defaultPage: Int) {
        val rows = mutableListOf(Section("home", home.toString()))
        if (tabs != null) rows.add(Section("tabs", tabs.toString()))
        if (pages != int("pages", 1) || defaultPage != int("defaultPage", 0)) {
            val updated = settings().put("pages", pages).put("defaultPage", defaultPage)
            rows.add(Section(CONFIG, updated.toString()))
        }
        persist(rows)
    }

    fun backup(layoutOnly: Boolean = false): JSONObject {
        val (snapshot, config) = synchronized(this) { sections to cached }
        val sections = JSONObject()
        profiles.filter { !layoutOnly || it != "layoutProfiles" }.forEach {
            sections.put(it, JSONArray(snapshot[it] ?: "[]"))
        }
        sections.optJSONArray("layoutProfiles")?.objects()?.forEach { profile ->
            profile.optJSONObject("data")?.optJSONArray("home")?.objects()?.forEach { it.remove("widgetId") }
        }
        return JSONObject().put("version", 2).put("settings", JSONObject(config.toString())).put("sections", sections)
    }

    fun validate(data: JSONObject) {
        val version = data.getInt("version")
        require(version in 1..2)
        val config = data.getJSONObject("settings")
        val sections = data.getJSONObject("sections")
        require(version == 2 || profiles.any { sections.has(it) })
        profiles.forEach { name ->
            if (version == 1 && !sections.has(name)) return@forEach
            val array = sections.getJSONArray(name)
            require(array.length() <= 8192 && array.objects().size == array.length())
            val ids = hashSetOf<String>()
            array.objects().forEach { row ->
                require(row.optString("id").isNotBlank() && ids.add(row.getString("id")))
                when (name) {
                    "home" -> {
                        val kind = row.getString("kind")
                        require(kind in HOME_KINDS)
                        require(row.getInt("page") in 0 until (if (isDockItem(row)) config.optInt("dockPages", 1) else config.optInt("pages", 1)))
                        if (kind == "folder") row.getJSONArray("members")
                        else if (kind != "widget") require(row.getString("key").isNotBlank())
                    }
                    "tabs" -> row.getJSONArray("members")
                    "layoutProfiles" -> {
                        val layout = row.getJSONObject("data")
                        layout.getJSONObject("settings")
                        layout.getJSONArray("home")
                        layout.getJSONArray("tabs")
                    }
                }
            }
        }
    }

    private val profileKeys = layoutKeys + setOf(
        "language", "onboarded", "theme", "accent", "wallpaperColor", "customFont", "fontStyle",
        "announceNavigation", "drawerSearchTop", "diagnosticsEnabled", "diagnosticsDetailed",
        "lockTimeout", "gestureVibration", "screenSearchAccessButton", "screenSearchHold", "screenSearchTile"
    )

    // Legacy profiles include settings and shortcut targets for a second application.
    internal fun launcherProfile(input: JSONObject): JSONObject {
        val data = JSONObject(input.toString())
        val oldPackage = "com.islamiclauncher.app"
        val actions = setOf("lock", "notifications", "search", "screenSearch", "settings", "drawer", "quick")
        fun obsolete(key: String, target: JSONObject? = null): Boolean {
            if (key == "islamic" || key == "center" || key.equals("Islamic Center", true)) return true
            if (key.startsWith("action:") && key.substringAfter(':') !in actions) return true
            return key.substringAfter(':').startsWith("$oldPackage/") ||
                target?.optString("packageName") == oldPackage ||
                target?.optString("appPackage") == oldPackage ||
                target?.optString("appKey")?.substringAfter(':')?.startsWith("$oldPackage/") == true ||
                target?.optString("provider")?.startsWith("$oldPackage/") == true
        }
        fun clean(settings: JSONObject, content: JSONObject) {
            for (name in settings.keys().asSequence().toList()) {
                val value = settings.optString(name)
                val allowed = when {
                    name.startsWith("gesture_") -> value.isEmpty() || value in actions ||
                        (value.startsWith("app:") && !obsolete(value.removePrefix("app:")))
                    listOf("label_", "icon_", "hide_", "lock_").any(name::startsWith) ->
                        !obsolete(name.substringAfter('_'))
                    else -> name in profileKeys
                }
                if (!allowed) settings.remove(name)
            }
            for (section in listOf("home", "tabs")) {
                val rows = content.optJSONArray(section) ?: continue
                for (i in rows.length() - 1 downTo 0) {
                    val row = rows.getJSONObject(i)
                    if (obsolete(row.optString("key"), row)) {
                        rows.remove(i)
                        continue
                    }
                    row.remove("widgetId")
                    row.remove("widgetAppearance")
                    val members = row.optJSONArray("members") ?: continue
                    val targets = row.optJSONObject("memberTargets")
                    val before = members.length()
                    for (j in before - 1 downTo 0) {
                        val key = members.getString(j)
                        if (obsolete(key, targets?.optJSONObject(key))) members.remove(j)
                    }
                    if (targets != null) targets.keys().asSequence().toList().forEach { key ->
                        if (obsolete(key, targets.optJSONObject(key))) targets.remove(key)
                    }
                    if (before > 0 && members.length() == 0 && row.optString("kind") == "folder") rows.remove(i)
                }
            }
        }
        val sections = data.getJSONObject("sections")
        sections.keys().asSequence().toList().filterNot { it in profiles }.forEach { sections.remove(it) }
        clean(data.getJSONObject("settings"), sections)
        sections.optJSONArray("layoutProfiles")?.objects()?.forEach {
            val layout = it.getJSONObject("data")
            clean(layout.getJSONObject("settings"), layout)
        }
        validate(data)
        return data
    }

    @Synchronized fun restore(input: JSONObject) {
        val data = launcherProfile(input)
        val config = data.getJSONObject("settings")
        val sections = data.getJSONObject("sections")
        // Version 1 omitted never-written sections. Preserve existing data in that case.
        val rows = profiles.filter { sections.has(it) }.map { name ->
            val array = sections.getJSONArray(name)
            require(array.length() <= 8192)
            require((0 until array.length()).all { array.optJSONObject(it) != null })
            if (name == "home") array.objects().forEach {
                require(it.optString("id").isNotBlank() && it.optString("kind") in HOME_KINDS)
                if (it.optString("kind") == "widget") {
                    val fallbackSpan = if (it.optBoolean("dock")) 1 else 2
                    if (!it.has("width")) it.put("width", fallbackSpan)
                    if (!it.has("height")) it.put("height", fallbackSpan)
                }
            }
            Section(name, array.toString())
        }
        persist(rows + Section(CONFIG, config.toString()), durable = true)
    }

    @Synchronized internal fun importPoco(layout: PocoLayout.Import) {
        val updated = settings()
        layout.settings.forEach { (name, value) -> updated.put(name, value) }
        persist(listOf(Section(CONFIG, updated.toString()), Section("home", layout.home.toString())), durable = true)

    }

    fun layoutSnapshot(): JSONObject {
        val backup = backup(layoutOnly = true)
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
        require(home.objects().all { it.optString("id").isNotEmpty() && it.optString("kind") in HOME_KINDS })
        val original = settings()
        val updated = JSONObject(original.toString())
        layoutKeys.forEach { key -> if (configuration.has(key)) updated.put(key,configuration.get(key)) else updated.remove(key) }
        persist(listOf(Section(CONFIG, updated.toString()), Section("home", home.toString()), Section("tabs", tabs.toString())))
    }

    @Synchronized fun reset() {
        persist((sections.keys - CONFIG).map { Section(it, "[]") } + Section(CONFIG, "{}"), durable = true)
        val edit = runtime.edit().remove("temporaryLock").remove("activeLayoutProfile").remove("page")
            .remove("launcherInstalled")
        runtime.all.keys.filter { it.startsWith("uses_") }
            .forEach { edit.remove(it) }
        edit.apply()
    }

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

// BaseActivity already attached a localized context. Avoid a LocaleManager IPC per tile action.
fun Context.tr(en: String, ru: String, tg: String): String = when (
    if (this is BaseActivity) resources.configuration.locales[0].language else language().language
) {
    "ru" -> ru
    "tg" -> tg
    else -> en
}
