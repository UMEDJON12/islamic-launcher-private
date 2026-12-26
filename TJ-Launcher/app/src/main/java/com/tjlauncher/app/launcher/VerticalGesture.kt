package com.tjlauncher.app.launcher

internal fun verticalGestureKey(up: Boolean, touchExploration: Boolean, pointers: Int): String {
    // During touch exploration Android can relay a two-finger swipe as one pointer.
    val fingers = if (touchExploration) 2 else pointers.coerceIn(1, 2)
    return (if (up) "up" else "down") + fingers
}

internal fun verticalGestureAction(
    key: String, assigned: String, fromBottom: Boolean, scrollable: Boolean = false
): String {
    val up = key.startsWith("up")
    if (up && assigned.isNotBlank() && assigned != "drawer") return assigned
    if (scrollable) return ""
    return if (up && fromBottom) "drawer" else assigned
}
