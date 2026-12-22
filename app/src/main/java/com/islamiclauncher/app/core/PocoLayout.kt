package com.islamiclauncher.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

internal object PocoLayout {
    data class App(val key: String, val label: String, val packageName: String)

    data class Cell(val row: Int, val col: Int, val width: Int = 1, val height: Int = 1) {
        fun fits(rows: Int, columns: Int) =
            row >= 0 && col >= 0 && width in 1..columns && height in 1..rows &&
                row <= rows - height && col <= columns - width

        fun indices(columns: Int) = (row until row + height).flatMap { r ->
            (col until col + width).map { c -> r * columns + c }
        }
    }

    data class Import(val settings: Map<String, Any>, val home: JSONArray, val partial: Boolean)

    fun identifies(data: JSONObject) = data.optString("launcher") == "POCO Launcher"

    fun webUrl(value: String): String? {
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        return value.takeIf {
            (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
                !uri.rawAuthority.isNullOrBlank() && uri.rawUserInfo == null
        }
    }

    fun convert(data: JSONObject, apps: List<App>): Import {
        require(identifies(data) && data.getInt("index_base") == 1)
        val grid = data.getJSONObject("grid")
        val rows = grid.getInt("rows")
        val columns = grid.getInt("columns")
        val pages = data.getJSONArray("pages")
        val count = data.getInt("page_count")
        require(rows in 2..10 && columns in 2..7)
        require(count in 1..20 && pages.length() == count)
        var partial = data.optString("status") != "complete"

        fun shortcut(source: JSONObject): JSONObject {
            val title = source.getString("label")
            require(title.isNotBlank())
            val result = JSONObject().put("title", title)
            return when (source.optString("type").takeUnless { source.isNull("type") }.orEmpty()) {
                "web_shortcut" -> {
                    val url = source.optString("url").takeUnless { source.isNull("url") }
                    if (url != null) require(webUrl(url) != null) else partial = true
                    val browser = source.optJSONObject("browser")?.optString("package").orEmpty()
                    require(browser.isEmpty() || browser.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")))
                    result.put("kind", "web_shortcut").put("key", "web:" + UUID.randomUUID())
                        .put("url", url ?: "").put("browserPackage", browser)
                }
                "app", "" -> {
                    val pkg = source.optString("package").takeUnless { source.isNull("package") }.orEmpty()
                    val installed = matchApp(apps, title, pkg)
                    if (source.isNull("type")) partial = true
                    result.put("kind", "app").put("key", "import:" + UUID.randomUUID())
                        .put("appKey", installed?.key.orEmpty()).put("appPackage", pkg.ifEmpty { installed?.packageName.orEmpty() })
                }
                else -> error("Unsupported shortcut")
            }
        }

        val home = JSONArray()
        val seen = mutableSetOf<Int>()
        for (index in 0 until pages.length()) {
            val page = pages.getJSONObject(index)
            val number = page.getInt("number") - 1
            require(number in 0 until count && seen.add(number))
            val items = page.getJSONArray("items")
            val occupied = mutableSetOf<Int>()
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val type = item.optString("type")
                val width = if (type == "widget") item.optInt("column_span", item.optInt("estimated_column_span", 1)) else 1
                val height = if (type == "widget") item.optInt("row_span", item.optInt("estimated_row_span", 1)) else 1
                val cell = Cell(item.getInt("row") - 1, item.getInt("column") - 1, width, height)
                require(cell.fits(rows, columns) && cell.indices(columns).all(occupied::add))
                val result = when (type) {
                    "widget" -> {
                        if (item.isNull("column_span") || item.isNull("row_span")) partial = true
                        JSONObject().put("kind", "widget").put("label", item.getString("label"))
                            .put("width", width).put("height", height)
                    }
                    "folder" -> {
                        val entries = item.getJSONArray("items")
                        require(entries.length() <= 512)
                        val members = JSONArray()
                        val targets = JSONObject()
                        for (j in 0 until entries.length()) {
                            val member = entries.getJSONObject(j)
                            require(member.getInt("order") == j + 1)
                            val target = shortcut(member)
                            val key = target.getString("key")
                            members.put(key)
                            targets.put(key, target)
                        }
                        JSONObject().put("kind", "folder").put("name", item.getString("label"))
                            .put("members", members).put("memberTargets", targets)
                            .put("folderColumns", item.optInt("grid_columns", 3).coerceIn(2, 4))
                    }
                    else -> shortcut(item)
                }
                home.put(result.put("id", UUID.randomUUID().toString()).put("page", number)
                    .put("row", cell.row).put("col", cell.col))
            }
        }
        val dock = data.getJSONArray("dock")
        require(dock.length() in 2..7)
        val dockSlots = (0 until dock.length()).map { dock.getJSONObject(it) }.sortedBy { it.getInt("column") }
        dockSlots.forEachIndexed { col, item ->
            require(item.getInt("row") == 1 && item.getInt("column") == col + 1 && item.optString("type") == "app")
            home.put(shortcut(item).put("kind", "dock").put("id", UUID.randomUUID().toString()).put("page", 0))
        }
        val settings = mapOf(
            "pages" to count, "homeRows" to rows, "homeColumns" to columns,
            "defaultPage" to 0, "keepPage" to false, "dock" to true, "dockRows" to 1,
            "dockColumns" to dock.length(), "dockPages" to 1, "dockSearch" to false,
            "dockDrawer" to false, "panel" to false, "islamicPage" to false,
            "homeSearch" to false, "screenSearchBar" to false, "autoAddApps" to false, "folderTitles" to true
        )
        return Import(settings, home, partial)
    }

    fun matchApp(apps: List<App>, title: String, pkg: String): App? {
        if (pkg.isNotEmpty()) {
            val inPackage = apps.filter { it.packageName == pkg }
            return inPackage.firstOrNull { it.label.equals(title, true) } ?: inPackage.firstOrNull()
        }
        val matching = apps.filter { it.label.equals(title, true) }
        return matching.firstOrNull()?.takeIf { candidate -> matching.all { it.packageName == candidate.packageName } }
    }

    fun positions(items: List<JSONObject>, rows: Int, columns: Int): Map<Int, Cell> {
        val occupied = mutableSetOf<Int>()
        val placed = mutableMapOf<Int, Cell>()
        fun dimensions(i: Int): Cell {
            val item = items[i]
            val widget = item.optString("kind") == "widget"
            val width = if (widget) item.optInt("width", columns).coerceIn(1, columns) else 1
            val height = if (widget) item.optInt("height", 2).coerceIn(1, minOf(5, rows)) else 1
            return Cell(item.optInt("row", -1), item.optInt("col", -1), width, height)
        }
        fun reserve(i: Int, cell: Cell): Boolean {
            if (!cell.fits(rows, columns)) return false
            val indices = cell.indices(columns)
            if (indices.any(occupied::contains)) return false
            occupied.addAll(indices)
            placed[i] = cell
            return true
        }
        items.indices.forEach { i -> reserve(i, dimensions(i)) }
        for (i in items.indices.filterNot(placed::containsKey)) {
            val size = dimensions(i)
            (0 until rows * columns).firstOrNull { index ->
                reserve(i, size.copy(row = index / columns, col = index % columns))
            }
        }
        return placed
    }
}
