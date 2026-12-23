package com.tjlauncher.app.launcher

import org.json.JSONObject

/** Folder edits are applied to the same temporary snapshot as the destination. */
internal data class FolderMember(val id: String, val drawer: Boolean) {
    fun detach(rows: MutableList<JSONObject>, key: String): Boolean {
        val folder = rows.firstOrNull { it.optString("id") == id } ?: return false
        val members = folder.optJSONArray("members") ?: return false
        val index = (0 until members.length()).firstOrNull { members.optString(it) == key } ?: return false
        members.remove(index)
        folder.optJSONObject("memberTargets")?.remove(key)
        if (members.length() == 0) rows.remove(folder)
        return true
    }
}
