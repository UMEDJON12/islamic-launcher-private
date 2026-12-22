package com.islamiclauncher.app.settings_backup

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.prayer_engine.Place
import java.io.File
import java.text.Collator
import java.text.Normalizer
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.Executors

private data class Territory(val code: String, val name: String, val original: String)
private data class CityChoice(val name: String, val detail: String, val place: Place)

private object CityAtlas {
    @Volatile private var open: SQLiteDatabase? = null
    @Synchronized fun database(context: Context): SQLiteDatabase {
        open?.let { return it }
        val folder = context.noBackupFilesDir
        @Suppress("DEPRECATION")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        val file = File(folder, "cities-v2-$version.db")
        if (!file.exists()) {
            val partial = File(context.noBackupFilesDir, "cities-v2.partial")
            context.assets.open("cities-v2.db").use { input -> partial.outputStream().use(input::copyTo) }
            check(partial.renameTo(file))
            folder.listFiles()?.filter { it != file && it.name.startsWith("cities-v2") && it.extension == "db" }
                ?.forEach { it.delete() }
        }
        return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).also { open = it }
    }

    fun territories(context: Context): List<Territory> {
        val locale = context.language()
        val collator = Collator.getInstance(locale)
        return database(context).rawQuery("SELECT code,en,ru,tg FROM country", null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val code = cursor.getString(0)
                    val en = cursor.getString(1)
                    val alias = when (locale.language) {
                        "ru" -> cursor.getString(2)
                        "tg" -> cursor.getString(3)
                        else -> ""
                    }
                    val localized = Locale("", code).getDisplayCountry(locale).takeUnless { it.equals(code, true) }
                    add(Territory(code, alias.ifBlank { localized ?: en }, en))
                }
            }.sortedWith { x, y -> collator.compare(x.name, y.name) }
        }
    }

    fun search(context: Context, country: String?, query: String, offset: Int): List<CityChoice> {
        val locale = context.language()
        val term = cityTerm(query)
        val filter = country?.let { "country = ? AND " }.orEmpty()
        val args = listOfNotNull(country) + listOf(if (term.isEmpty()) "%" else "%${term.replace("!", "!!").replace("%", "!%").replace("_", "!_")}%",
            if (term.isEmpty()) "%" else "${term.replace("!", "!!").replace("%", "!%").replace("_", "!_")}%", offset.toString())
        val sql = """SELECT country,en,ru,tg,region,lat,lon,zone,fallback FROM city
            WHERE ${filter}search LIKE ? ESCAPE '!'
            ORDER BY CASE WHEN sorted LIKE ? ESCAPE '!' THEN 0 ELSE 1 END,sorted,id LIMIT 120 OFFSET ?"""
        return database(context).rawQuery(sql, args.toTypedArray()).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val original = cursor.getString(1)
                    val name = when(locale.language) { "ru" -> cursor.getString(2); "tg" -> cursor.getString(3); else -> original }.ifBlank { original }
                    val zone = runCatching { ZoneId.of(cursor.getString(7)) }.getOrElse { ZoneId.of(cursor.getString(8)) }
                    val region = cursor.getString(4)
                    val countryCode = cursor.getString(0)
                    val area = Locale("", countryCode).getDisplayCountry(locale).takeUnless { it.equals(countryCode, true) }.orEmpty()
                    add(CityChoice(name, listOf(region, area).filter(String::isNotBlank).joinToString(" · "),
                        Place(name, cursor.getDouble(5), cursor.getDouble(6), zone)))
                }
            }
        }
    }

    private fun cityTerm(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "").trim()
}

class CityPickerActivity : BaseActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var revision = 0
    private var country: Territory? = null
    private var territories = emptyList<Territory>()
    private var showTerritories = false
    private var offset = 0
    private var more = false
    private var loading = false
    private lateinit var query: android.widget.EditText
    private lateinit var footer: Button
    private lateinit var status: TextView
    private lateinit var list: RecyclerView
    private val rows = mutableListOf<Pair<String, () -> Unit>>()
    private val adapter = object : RecyclerView.Adapter<Row>() {
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = Row(Button(parent.context).apply {
            isAllCaps = false
            minHeight = dp(52)
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            layoutParams = RecyclerView.LayoutParams(-1,-2)
        })
        override fun getItemCount() = rows.size
        override fun onBindViewHolder(holder: Row, position: Int) {
            val entry = rows[position]
            holder.button.text = entry.first
            holder.button.setOnClickListener { entry.second() }
        }
    }
    private class Row(val button: Button) : RecyclerView.ViewHolder(button)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = column().apply {
            setBackgroundColor(palette.background)
        }
        val header = column().apply { setPadding(dp(12),dp(8),dp(12),dp(2)) }
        header.heading(tr("Offline atlas", "Офлайн-справочник городов", "Феҳристи офлайнии шаҳрҳо"))
        header.button(tr("Country → City", "Страна → Город", "Кишвар → Шаҳр")) {
            showTerritories = true; country = null; query.setText(""); update()
        }
        header.button(tr("Search every city", "Искать по всем городам", "Ҷустуҷӯ дар ҳама шаҳрҳо")) {
            showTerritories = false; country = null; query.setText(""); update()
        }
        query = input(tr("Search by name", "Поиск по названию", "Ҷустуҷӯ аз рӯи ном")).apply { isSingleLine = true }
        header.addView(query)
        status = header.note("")
        root.addView(header)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@CityPickerActivity)
            adapter = this@CityPickerActivity.adapter
        }
        root.addView(list, LinearLayout.LayoutParams(-1,0,1f))
        footer = root.button(tr("More cities", "Ещё города", "Шаҳрҳои бештар")) { load(true) }
        footer.visibility = android.view.View.GONE
        safeContent(root)
        showTerritories = intent.getBooleanExtra("browse", false)
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = update()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                val manager = view.layoutManager as LinearLayoutManager
                if (dy > 0 && more && manager.findLastVisibleItemPosition() > adapter.itemCount - 15) load(true)
            }
        })
        root.isFocusableInTouchMode = true
        root.requestFocus()
        update()
    }

    private fun update() {
        revision++
        offset = 0
        more = false
        loading = false
        rows.clear()
        adapter.notifyDataSetChanged()
        list.scrollToPosition(0)
        load(false)
    }

    private fun load(append: Boolean) {
        if (loading || (append && !more) || worker.isShutdown) return
        val ticket = revision
        val term = query.text.toString().take(120)
        val territory = country
        val browsing = showTerritories
        val start = offset
        loading = true
        footer.visibility = android.view.View.GONE
        if (!append) status.text = tr("Searching…", "Поиск…", "Ҷустуҷӯ…")
        worker.execute {
            if (ticket != revision) return@execute
            val result = runCatching {
                if (browsing) {
                    if (territories.isEmpty()) territories = CityAtlas.territories(applicationContext)
                    territories.filter { it.name.contains(term,true) || it.original.contains(term,true) || it.code.equals(term,true) }
                        .map { item -> item.name to {
                            country = item; showTerritories = false; query.setText(""); update()
                        } }
                } else CityAtlas.search(applicationContext, territory?.code, term, start).map { city ->
                    listOf(city.name,city.detail,city.place.zone.id).filter(String::isNotBlank).joinToString(" · ") to {
                        setResult(RESULT_OK, Intent().putExtra("place",Store.encodePlace(city.place).toString())); finish()
                    }
                }
            }
            runOnUiThread {
                if (ticket != revision || isDestroyed) return@runOnUiThread
                loading = false
                val found = result.getOrDefault(emptyList())
                rows.addAll(found)
                if (append) adapter.notifyItemRangeInserted(start,found.size) else adapter.notifyDataSetChanged()
                offset = rows.size
                more = !browsing && found.size == 120
                footer.visibility = if (more) android.view.View.VISIBLE else android.view.View.GONE
                status.text = when {
                    result.isFailure -> tr("Offline data could not be opened", "Не удалось открыть офлайн-справочник", "Феҳристи офлайн кушода нашуд")
                    rows.isEmpty() -> tr("No matches", "Ничего не найдено", "Натиҷа ёфт нашуд")
                    territory != null -> territory.name
                    browsing -> tr("Choose a country or territory", "Выберите страну или территорию", "Кишвар ё минтақаро интихоб кунед")
                    else -> tr("Search results", "Результаты поиска", "Натиҷаи ҷустуҷӯ")
                }
            }
        }
    }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
}
