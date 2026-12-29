package com.tjlauncher.app.launcher

import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import kotlin.math.max

/** The header key is also the primary sort key, so each letter occupies exactly one range. */
internal class DrawerAlphabet(private val locale: Locale) {
    private val collator = Collator.getInstance(locale)
    private val tajik = "АБВГҒДЕЁЖЗИӢЙКҚЛМНОПРСТУӮФХҲЧҶШЪЭЮЯ"
    private val russian = "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ"
    private val order = when (locale.language) {
        "tg" -> tajik
        "ru" -> russian
        else -> "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    }

    fun normalize(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
    fun section(label: String): String {
        val text = normalize(label)
        if (text.isEmpty()) return "#"
        val first = text.codePointAt(0)
        if (!Character.isLetter(first)) return "#"
        var end = Character.charCount(first)
        while (end < text.length) {
            val next = text.codePointAt(end)
            when (Character.getType(next)) {
                Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
                Character.ENCLOSING_MARK.toInt() -> end += Character.charCount(next)
                else -> break
            }
        }
        return text.substring(0, end).uppercase(locale)
    }

    private fun index(key: String) = when (key) {
        "#" -> -1
        else -> order.indexOf(key).takeIf { it >= 0 } ?: order.length
    }

    fun <T> sorted(rows: List<T>, label: (T) -> String): List<T> {
        val bySection = rows.groupBy { section(label(it)) }
        return bySection.keys.sortedWith(compareBy<String> { index(it) }
            .thenComparator { a,b -> collator.compare(a,b) }.thenBy { it })
            .flatMap { bySection.getValue(it).sortedWith { a,b -> collator.compare(label(a),label(b)) } }
    }

    fun <T> search(rows: List<T>, term: String, label: (T) -> String): List<T> {
        val query = normalize(term).lowercase(locale)
        if (query.isEmpty()) return rows
        val matches = List(3) { ArrayList<T>() }
        for (row in rows) {
            val name = normalize(label(row)).lowercase(locale)
            var pos = name.indexOf(query)
            if (pos < 0) continue
            while (pos > 0 && Character.isLetterOrDigit(name.codePointBefore(pos))) {
                pos = name.indexOf(query, pos + 1)
            }
            val rank = when {
                name == query -> 0
                pos >= 0 -> 1
                else -> 2
            }
            matches[rank].add(row)
        }
        return matches.flatten()
    }
}

internal fun previewSide(count: Int, size: Int) = if (count > 4 && size >= 48) 3 else 2

internal fun priorityIcons(page: List<String>, dock: List<String>, previews: List<String>,
                           adjacent: List<String>): List<String> =
    linkedSetOf<String>().apply {
        addAll(page)
        addAll(dock)
        addAll(previews)
        addAll(adjacent)
        remove("")
    }.toList()

internal data class IconFit(val scale: Float, val centerX: Float, val centerY: Float)

// Ignore the almost transparent fringe. Limit zoom on small glyphs and preserve aspect ratio.
internal fun opticalFit(alpha: IntArray, side: Int): IconFit? {
    var left = side
    var right = -1
    var top = side
    var bottom = -1
    for (i in alpha.indices) {
        if ((alpha[i] ushr 24) < 32) continue
        val x = i % side
        val y = i / side
        left = minOf(left, x)
        right = maxOf(right, x)
        top = minOf(top, y)
        bottom = maxOf(bottom, y)
    }
    if (right < left) return null
    val extent = max(right - left + 1, bottom - top + 1)
    return IconFit((side * .94f / extent).coerceIn(.94f, 1.35f),
        (left + right + 1) * .5f, (top + bottom + 1) * .5f)
}

internal val structuralSettings = setOf(
    "pages","homeColumns","homeRows","margin","homeLocked","doubleTapEmptyLock","announceEmptyCells","effect",
    "wallpaper","wallpaperShade","homeSearch","screenSearchBar","clockScale","widgetActionsButton",
    "fullWidgets","iconSize","dynamicIcons"
)

internal fun dragPageStep(x: Int, width: Int, edge: Int, page: Int, count: Int): Int = when {
    x <= edge && page > 0 -> -1
    x >= width - edge && page + 1 < count -> 1
    else -> 0
}

internal fun canExtendDrag(count: Int, temporary: Boolean, external: Boolean,
                           lastIds: Set<String>, moving: Set<String>): Boolean =
    count < 20 && !temporary && (external || lastIds.any { it !in moving })

internal fun dockEdgeStep(x: Int, width: Int, edge: Int, count: Int): Int = when {
    count <= 1 || x !in 0 until width -> 0
    x <= edge -> -1
    x >= width - edge -> 1
    else -> 0
}

internal fun committedPageCount(stored: Int, occupied: Boolean) =
    if (occupied && stored < 20) stored + 1 else stored
