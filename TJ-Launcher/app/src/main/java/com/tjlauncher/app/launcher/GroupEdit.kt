package com.tjlauncher.app.launcher

import com.tjlauncher.app.core.PocoLayout.Cell
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class DrawerDrag(val key: String, val id: String? = null, val member: FolderMember? = null)

internal sealed interface GroupTarget {
    data object Remove : GroupTarget
    data class Page(val page: Int, val start: Cell = Cell(0, 0), val dock: Boolean = false) : GroupTarget
    data class Folder(val drop: FolderDrop, val position: Int) : GroupTarget
    data class Create(val name: String, val page: Int, val anchor: String? = null) : GroupTarget
}

internal enum class GroupError { CHANGED, DUPLICATE, FULL }

/** Work on private copies. Only a complete edit can be committed to Store. */
internal class GroupEdit(
    before: List<JSONObject>, tabs: List<JSONObject>, private val rows: Int, private val columns: Int,
    private val dockRows: Int, private val dockColumns: Int, private val pages: Int
) {
    val home = before.map { JSONObject(it.toString()) }.toMutableList()
    val groups = tabs.map { JSONObject(it.toString()) }.toMutableList()
    private val targets = mutableMapOf<String, JSONObject>()

    private fun grid(page: Int, dock: Boolean = false) = CellMap(
        home.filter { it.optInt("page") == page && (it.optString("kind") == "dock") == dock },
        if (dock) dockRows else rows, if (dock) dockColumns else columns
    )

    private fun remember(key: String, item: JSONObject) {
        if (key.startsWith("import:") || key.startsWith("web:")) targets[key] = item
    }

    private fun setMembers(folder: JSONObject, keys: List<String>) {
        folder.put("members", JSONArray(keys))
        val metadata = folder.optJSONObject("memberTargets") ?: JSONObject()
        keys.forEach { key -> targets[key]?.let { metadata.put(key, it) } }
        if (metadata.length() > 0) folder.put("memberTargets", metadata)
    }

    fun apply(selected: List<DrawerDrag>, target: GroupTarget): GroupError? {
        if (selected.isEmpty()) return GroupError.CHANGED
        val keys = selected.map { it.key }
        if (target != GroupTarget.Remove && keys.distinct().size != keys.size) return GroupError.DUPLICATE
        val moving = mutableMapOf<String, JSONObject>()
        val byId = home.associateBy { it.optString("id") }
        val pinned = mutableSetOf<Pair<Int, Boolean>>()
        fun pin(item: JSONObject) {
            val page = item.optInt("page")
            val dock = item.optString("kind") == "dock"
            if (pinned.add(page to dock)) grid(page, dock).pin()
        }
        for ((key, id, member) in selected) {
            if (key.isBlank()) return GroupError.CHANGED
            if (id != null) {
                val item = byId[id] ?: return GroupError.CHANGED
                if (item.optString("key") != key || item.optString("kind") in listOf("widget", "folder")) return GroupError.CHANGED
                pin(item)
                if (!home.remove(item)) return GroupError.CHANGED
                moving[key] = item
                remember(key, item)
            } else if (member != null) {
                if (target is GroupTarget.Folder && target.drop.target == member) continue
                val source = if (member.drawer) groups else home
                val folder = source.firstOrNull { it.optString("id") == member.id } ?: return GroupError.CHANGED
                if (!member.drawer) pin(folder)
                folder.optJSONObject("memberTargets")?.optJSONObject(key)?.let { remember(key, it) }
                if (!member.detach(source, key)) return GroupError.CHANGED
            }
        }
        when (target) {
            GroupTarget.Remove -> Unit
            is GroupTarget.Page -> {
                // The page after the last one is provisional until all shortcuts fit.
                if (!target.dock && target.page !in 0..minOf(pages, 19)) return GroupError.CHANGED
                val map = grid(target.page, target.dock)
                if (map.items.any { it.optString("key") in keys }) return GroupError.DUPLICATE
                map.pin()
                val limit = if (target.dock) dockRows else map.rows
                val start = target.start.row * map.columns + target.start.col
                val cells = (start until limit * map.columns).asSequence()
                    .map { Cell(it / map.columns, it % map.columns) }.filter { map.at(it) == null }
                    .take(keys.size).toList()
                if (cells.size != keys.size) return GroupError.FULL
                keys.forEachIndexed { index, key ->
                    val item = moving[key] ?: JSONObject(targets[key]?.toString() ?: "{}")
                        .put("id", UUID.randomUUID().toString()).put("key", key)
                    val kind = when {
                        target.dock -> "dock"
                        key.startsWith("web:") -> "web_shortcut"
                        key.startsWith("action:") -> "action"
                        else -> "app"
                    }
                    home.add(item.put("page", target.page).put("kind", kind)
                        .put("row", cells[index].row).put("col", cells[index].col))
                }
            }
            is GroupTarget.Folder -> {
                val drop = target.drop
                val destination = if (drop.target.drawer) groups else home
                val folder = destination.firstOrNull { it.optString("id") == drop.target.id } ?: return GroupError.CHANGED
                val current = folder.optJSONArray("members") ?: return GroupError.CHANGED
                if ((0 until current.length()).map { current.optString(it) } != drop.original ||
                    drop.keys != keys) return GroupError.CHANGED
                setMembers(folder, drop.insert(target.position) ?: return GroupError.DUPLICATE)
            }
            is GroupTarget.Create -> {
                val contents = keys.toMutableList()
                var page = target.page
                val cell: Cell
                if (target.anchor != null) {
                    val item = byId[target.anchor] ?: return GroupError.CHANGED
                    if (item !in home || item.optInt("page") != page) return GroupError.CHANGED
                    val key = item.optString("key")
                    if (key.isBlank() || item.optString("kind") in listOf("widget", "folder", "dock")) return GroupError.CHANGED
                    if (key in keys) return GroupError.DUPLICATE
                    val map = grid(page)
                    map.pin()
                    cell = map.cell(item) ?: return GroupError.CHANGED
                    remember(key, item)
                    contents.add(0, key)
                    home.remove(item)
                } else {
                    page = (listOf(page) + (0 until pages)).firstOrNull { grid(it).vacancy() != null }
                        ?: return GroupError.FULL
                    val map = grid(page)
                    map.pin()
                    cell = map.vacancy() ?: return GroupError.FULL
                }
                val folder = JSONObject().put("id", UUID.randomUUID().toString()).put("kind", "folder")
                    .put("folder", true).put("name", target.name).put("page", page)
                    .put("row", cell.row).put("col", cell.col)
                setMembers(folder, contents)
                home.add(folder)
            }
        }
        return null
    }
}
