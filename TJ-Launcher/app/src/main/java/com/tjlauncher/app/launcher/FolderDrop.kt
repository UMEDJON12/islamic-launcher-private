package com.tjlauncher.app.launcher

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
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

/** An in-window list keeps Android's drag localState in the window that received STARTED. */
internal class FolderDropPanel(
    private val activity: BaseActivity,
    private val host: FrameLayout,
    val drop: FolderDrop,
    private val label: (Int) -> String,
    private val speak: (String) -> Unit
) {
    private val panel = activity.column()
    private val list = ListView(activity)
    private val origin = IntArray(2)
    private val rowHeight = activity.dp(60)
    private var index = -1
    private var x = 0
    private var y = 0
    private var scrolling = 0
    private val scroll = object : Runnable {
        override fun run() {
            if (panel.parent == null || scrolling == 0 || !list.canScrollList(scrolling)) {
                scrolling = 0
                return
            }
            list.scrollListBy(scrolling * activity.dp(10))
            select()
            list.postDelayed(this, 60L)
        }
    }

    fun show(screenX: Int, screenY: Int) = with(activity) {
        x = screenX
        y = screenY
        host.getLocationOnScreen(origin)
        val count = drop.remaining.size + 1
        val margin = dp(12)
        val innerWidth = host.width - host.paddingLeft - host.paddingRight
        val innerHeight = host.height - host.paddingTop - host.paddingBottom
        val width = minOf(dp(440), innerWidth - 2 * margin).coerceAtLeast(1)
        val header = dp(48)
        val height = minOf(header + rowHeight * minOf(count, 8), innerHeight - 2 * margin).coerceAtLeast(1)
        val left = (x - origin[0] - host.paddingLeft - width / 2).coerceIn(margin, maxOf(margin, innerWidth - width - margin))
        val top = (y - origin[1] - host.paddingTop - (height + header) / 2).coerceIn(margin, maxOf(margin, innerHeight - height - margin))
        panel.background = card()
        panel.elevation = dp(12).toFloat()
        panel.clipToOutline = true
        panel.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        panel.addView(text(drop.title, 18f, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, header))
        list.divider = null
        list.adapter = object : ArrayAdapter<Int>(activity, 0, (0 until count).toList()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView as? TextView ?: activity.text("", 15f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), 0, dp(12), 0)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = android.widget.AbsListView.LayoutParams(-1, rowHeight)
                    setTextColor(palette.title)
                }
                row.text = label(position)
                highlight(row, position == index)
                return row
            }
        }
        panel.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        host.addView(panel, FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = left
            topMargin = top
        })
        if (drop.current >= 0) list.setSelectionFromTop(drop.current, y - origin[1] - host.paddingTop - top - header - rowHeight / 2)
        panel.post {
            if (panel.parent != null) {
                val title = drop.title
                select(announce = false)
                speak(tr("Opened folder “$title”", "Открыта папка «$title»", "Ҷузвдони «$title» кушода шуд") +
                    if (index >= 0) ". " + label(index) else "")
            }
        }
        Unit
    }

    private fun highlight(view: View, active: Boolean) {
        view.setBackgroundColor(if (active) (activity.palette.accent and 0xffffff) or 0x36000000 else 0)
    }

    private fun select(announce: Boolean = true) {
        if (list.childCount == 0 || list.height == 0) return
        list.getLocationOnScreen(origin)
        val localY = (y - origin[1]).coerceIn(0, list.height - 1)
        val next = list.pointToPosition(list.width / 2, localY)
        if (next < 0 || next == index) return
        index = next
        for (i in 0 until list.childCount) highlight(list.getChildAt(i), list.firstVisiblePosition + i == next)
        if (announce) speak(label(next))
    }

    fun move(screenX: Int, screenY: Int): Boolean {
        x = screenX
        y = screenY
        if (!panel.isLaidOut) return true
        panel.getLocationOnScreen(origin)
        if (x - origin[0] !in 0 until panel.width || y - origin[1] !in 0 until panel.height) return false
        select()
        list.getLocationOnScreen(origin)
        val localY = y - origin[1]
        val edge = minOf(activity.dp(36), list.height / 3)
        val direction = when {
            localY < edge -> -1
            localY >= list.height - edge -> 1
            else -> 0
        }
        if (direction != scrolling) {
            list.removeCallbacks(scroll)
            scrolling = direction
            if (direction != 0) list.postDelayed(scroll, 240)
        }
        return true
    }

    fun position() = index.takeIf { it >= 0 } ?: drop.current.takeIf { it >= 0 } ?: drop.remaining.size

    fun close() {
        list.removeCallbacks(scroll)
        host.removeView(panel)
    }
}
