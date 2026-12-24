package com.tjlauncher.app.core

internal fun numberChoices(range: IntRange, current: Int): List<Int> {
    val increment = when (range) {
        0..600 -> 20
        0..100, 65..150, 60..120 -> 5
        else -> 1
    }
    return ((range step increment).toList() + range.last + current.coerceIn(range)).distinct().sorted()
}
