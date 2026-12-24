package com.tjlauncher.app.launcher

import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.tjlauncher.app.core.BaseActivity
import com.tjlauncher.app.core.tr

/** Positions always refer to the list after removing the item being moved. */
internal class FolderDrop(
    val target: FolderMember,
    val title: String,
    val original: List<String>,
    val key: String,
    val reorder: Boolean
) {
    val remaining = if (reorder) original - key else original
    val current = if (reorder) original.indexOf(key) else -1
    fun insert(index: Int): List<String>? {
        if (key.isBlank() || reorder != (key in original) || index !in 0..remaining.size) return null
        return remaining.toMutableList().apply { add(index, key) }
    }

    fun label(activity: BaseActivity, index: Int, name: (String) -> String): String {
        val p = index + 1
        val next = remaining.getOrNull(index)?.let(name)
        return if (next == null) activity.tr("End of folder, position $p", "В конец папки, позиция $p",
            "Ба охири ҷузвдон, ҷойи $p")
        else activity.tr("Position $p, before “$next”", "Позиция $p, перед «$next»", "Ҷойи $p, пеш аз «$next»")
    }
}

/** One extra cell is reserved for the item under the finger, even on a full last row. */
internal class FolderGrid(val last: Int, val width: Int, val rowHeight: Int) {
    val height = (last / 3 + 1) * rowHeight
    val cellWidth = width / 3
    fun left(position: Int) = position % 3 * width / 3
    fun top(position: Int) = position / 3 * rowHeight

    fun slot(x: Int, y: Int): Int {
        val column = ((x.coerceIn(0, width - 1) + 1) * 3 - 1) / width
        return minOf(last, y.coerceIn(0, height - 1) / rowHeight * 3 + column)
    }

    fun position(member: Int, slot: Int) = if (member < slot) member else member + 1

    fun scrollDirection(y: Int, viewport: Int, offset: Int, edgeSize: Int): Int {
        val edge = minOf(edgeSize, viewport / 3)
        return when {
            y < edge && offset > 0 -> -1
            y >= viewport - edge && offset + viewport < height -> 1
            else -> 0
        }
    }
}

/** Keep the drag in its original Android window, including drags started in a folder dialog. */
internal class FolderDropPanel(
    private val activity: BaseActivity,
    private val host: FrameLayout,
    val drop: FolderDrop,
    private val rowHeight: Int,
    private val icon: (String) -> View,
    private val label: (Int) -> String,
    private val speak: (String) -> Unit,
    private val leave: () -> Unit
) {
    private val panel = activity.column()
    private val viewport = FrameLayout(activity)
    private val slot = View(activity)
    private val tiles = mutableMapOf<Int, View>()
    private val origin = IntArray(2)
    private lateinit var grid: FolderGrid
    private val header = activity.dp(56)
    private val inset = activity.dp(6)
    private val edge = activity.dp(60)
    private var index = -1
    private var x = 0
    private var y = 0
    private var scrolling = 0
    private var lastFrame = 0L
    private var leaving = false
    private val exit = Runnable { if (leaving && panel.parent != null) leave() }
    private val scroll = object : Runnable {
        override fun run() {
            if (panel.parent == null || scrolling == 0) return
            val now = SystemClock.uptimeMillis()
            val elapsed = if (lastFrame == 0L) 16L else (now - lastFrame).coerceIn(1L, 40L)
            lastFrame = now
            val step = maxOf(1, (activity.dp(340) * elapsed / 1000).toInt())
            val offset = (viewport.scrollY + scrolling * step).coerceIn(0, grid.height - viewport.height)
            viewport.scrollTo(0, offset)
            select()
            if (direction() == scrolling) viewport.postOnAnimation(this) else stopScroll()
        }
    }

    fun show(screenX: Int, screenY: Int) = with(activity) {
        x = screenX
        y = screenY
        host.getLocationOnScreen(origin)
        val innerWidth = host.width - host.paddingLeft - host.paddingRight
        val innerHeight = host.height - host.paddingTop - host.paddingBottom
        // Leave a route back to the desktop at either side even on short screens.
        val width = minOf(dp(440), innerWidth - 2 * dp(44)).coerceAtLeast(3)
        grid = FolderGrid(drop.remaining.size, width, rowHeight)
        val height = minOf(header + minOf(grid.height, rowHeight * 4), innerHeight - dp(24)).coerceAtLeast(header + 1)
        val left = (innerWidth - width) / 2
        val top = (y - origin[1] - host.paddingTop - (height + header) / 2)
            .coerceIn(0, maxOf(0, innerHeight - height))
        panel.background = card(0xf51b1c20.toInt(), 24)
        panel.elevation = dp(12).toFloat()
        panel.clipToOutline = true
        panel.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        panel.addView(text(drop.title, 23f, true).apply {
            setTextColor(Color.WHITE)
            setPadding(dp(18), 0, dp(18), 0)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, header))
        slot.background = card(0x27ffffff, 16).apply {
            setStroke(dp(2), 0xbfffffff.toInt(), dp(6).toFloat(), dp(4).toFloat())
        }
        viewport.addView(slot, FrameLayout.LayoutParams(maxOf(1, grid.cellWidth - 2 * inset), rowHeight - 2 * inset))
        panel.addView(viewport, LinearLayout.LayoutParams(-1, height - header))
        host.addView(panel, FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = left
            topMargin = top
        })
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (index < 0 && viewport.height > 0) {
                viewport.getLocationOnScreen(origin)
                if (drop.current >= 0) {
                    val offset = grid.top(drop.current) + rowHeight / 2 - (y - origin[1])
                    viewport.scrollTo(0, offset.coerceIn(0, maxOf(0, grid.height - viewport.height)))
                }
                select(announce = false)
                val title = drop.title
                speak(tr("Opened folder “$title”", "Открыта папка «$title»", "Ҷузвдони «$title» кушода шуд") +
                    ". " + label(index))
                updateScroll()
            }
        }
    }

    private fun select(announce: Boolean = true) {
        val localY = (y - origin[1]).coerceIn(0, viewport.height - 1)
        val next = grid.slot(x - origin[0], viewport.scrollY + localY)
        if (next == index) return
        index = next
        slot.translationX = (grid.left(index) + inset).toFloat()
        slot.translationY = (grid.top(index) + inset).toFloat()

        // Keep one spare row on either side. Icons moving across the gap keep their views.
        val first = maxOf(0, (viewport.scrollY / rowHeight - 1) * 3 - 1)
        val end = minOf(grid.last, ((viewport.scrollY + viewport.height) / rowHeight + 2) * 3)
        val visible = first until end
        val iterator = tiles.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in visible) {
                viewport.removeView(entry.value)
                iterator.remove()
            }
        }
        for (member in visible) {
            val position = grid.position(member, index)
            val left = grid.left(position).toFloat()
            val top = grid.top(position).toFloat()
            val view = tiles[member]
            if (view == null) {
                val tile = icon(drop.remaining[member])
                tile.translationX = left
                tile.translationY = top
                viewport.addView(tile, FrameLayout.LayoutParams(grid.cellWidth, rowHeight))
                tiles[member] = tile
            } else if (view.translationX != left || view.translationY != top) {
                view.animate().cancel()
                view.animate().translationX(left).translationY(top).setDuration(115L).start()
            }
        }
        if (announce) speak(label(index))
    }

    private fun direction() = grid.scrollDirection(y - origin[1], viewport.height, viewport.scrollY, edge)

    private fun stopScroll() {
        viewport.removeCallbacks(scroll)
        scrolling = 0
        lastFrame = 0L
    }

    private fun updateScroll() {
        val next = direction()
        if (next == scrolling) return
        stopScroll()
        scrolling = next
        if (next != 0) viewport.postDelayed(scroll, 160L)
    }

    fun move(screenX: Int, screenY: Int) {
        x = screenX
        y = screenY
        if (index < 0) return
        viewport.getLocationOnScreen(origin)
        val dx = x - origin[0]
        val dy = y - origin[1]
        val side = activity.dp(32)
        if (dx !in -side..(viewport.width + side) || dy !in (-header - edge)..(viewport.height + edge)) {
            outside()
            return
        }
        if (leaving) {
            panel.removeCallbacks(exit)
            leaving = false
        }
        select()
        updateScroll()
    }

    private fun outside() {
        stopScroll()
        if (!leaving) {
            leaving = true
            panel.postDelayed(exit, 380L)
        }
    }

    fun position(): Int? = when {
        leaving -> null
        index >= 0 -> index
        drop.current >= 0 -> drop.current
        else -> drop.remaining.size
    }

    fun pause() {
        leaving = false
        panel.removeCallbacks(exit)
        stopScroll()
    }

    fun close() {
        pause()
        host.removeView(panel)
    }
}
