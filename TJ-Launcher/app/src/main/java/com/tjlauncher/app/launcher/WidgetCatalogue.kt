package com.tjlauncher.app.launcher

import android.appwidget.AppWidgetProviderInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.UserHandle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tjlauncher.app.core.BaseActivity
import com.tjlauncher.app.core.tr
import java.util.concurrent.ExecutorService

internal class WidgetCatalogue(
    private val activity: BaseActivity,
    private val previews: ExecutorService,
    private val appsApi: LauncherApps,
    private val select: (Item) -> Unit
) : RecyclerView.Adapter<WidgetCatalogue.Holder>() {
    sealed class Item {
        data class Widget(val info: AppWidgetProviderInfo, val size: Pair<Int, Int>) : Item()
        data class ShortcutConfig(val info: LauncherActivityInfo) : Item()
        data class SystemShortcut(val info: ShortcutInfo) : Item()
    }

    data class Entry(
        val item: Item,
        val packageName: String,
        val profile: UserHandle,
        val app: String,
        val label: String,
        val header: Boolean = false
    ) {
        val sortOrder: Int
            get() = when (item) {
                is Item.Widget -> 0
                is Item.ShortcutConfig -> 1
                is Item.SystemShortcut -> 2
            }
    }

    class Holder(val body: LinearLayout) : RecyclerView.ViewHolder(body) {
        var pending: java.util.concurrent.Future<*>? = null
    }

    private val focus = ReaderFocus()
    private val keys = mutableMapOf<Pair<UserHandle, String>, Long>()
    private fun Entry.itemId(): String = when (item) {
        is Item.Widget -> "w:" + item.info.provider.flattenToString()
        is Item.ShortcutConfig -> "c:" + item.info.componentName.flattenToString()
        is Item.SystemShortcut -> "s:" + item.info.`package` + ":" + item.info.id
    }
    private fun Entry.stableKey() = profile to (if (header) "h:$packageName" else itemId())
    init { setHasStableIds(true) }
    override fun getItemId(position: Int) = keys.getOrPut(rows[position].stableKey()) { keys.size.toLong() }

    private var rows = emptyList<Entry>()
    private val images = android.util.LruCache<String, Drawable.ConstantState>(36)

    fun install(body: LinearLayout, all: List<Entry>) = with(activity) {
        val query = input(tr("Search apps, widgets and shortcuts", "Поиск приложений, виджетов и ярлыков",
            "Ҷустуҷӯи барномаҳо, виҷетҳо ва миёнабурҳо")).apply {
            setSingleLine()
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = card()
            setTextColor(palette.title)
            setHintTextColor(palette.secondary)
        }
        body.addView(query)
        val empty = text(tr("No widgets or shortcuts found", "Виджеты и ярлыки не найдены",
            "Виҷет ва миёнабур ёфт нашуд")).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        body.addView(empty)
        val spans = (resources.configuration.screenWidthDp / 165).coerceIn(1, 4)
        val layout = GridLayoutManager(activity, spans).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (rows[position].header) spans else 1
            }
        }
        val list = RecyclerView(activity).apply {
            layoutManager = layout
            adapter = this@WidgetCatalogue
            itemAnimator = null
        }
        body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        focus.observe(body)
        fun filter(term: String) {
            focus.cancel()
            val before = rows
            val selected = (0 until list.childCount).map { list.getChildAt(it) }
                .firstOrNull { it.isAccessibilityFocused || it.hasFocus() }
            val reader = selected?.isAccessibilityFocused == true
            val oldIndex = selected?.let { list.getChildAdapterPosition(it) } ?: -1
            val anchor = before.getOrNull(oldIndex)?.stableKey()
            val next = all.filter { it.app.contains(term, true) || it.label.contains(term, true) }
                .groupBy { it.packageName to it.profile }
                .values.flatMap { group ->
                    listOf(group.first().copy(header = true)) + group
                }
            val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = before.size
                override fun getNewListSize() = next.size
                override fun areItemsTheSame(old: Int, new: Int) = before[old].stableKey() == next[new].stableKey()
                override fun areContentsTheSame(old: Int, new: Int) = before[old] == next[new]
            }, false)
            rows = next
            empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            changes.dispatchUpdatesTo(this@WidgetCatalogue)
            if (anchor == null) {
                if (rows.isNotEmpty()) list.scrollToPosition(0)
                return
            }
            if (rows.isEmpty()) {
                if (reader) focus.afterLayout(body) { query } else query.requestFocus()
                return
            }
            val index = rows.indexOfFirst { it.stableKey() == anchor }.takeIf { it >= 0 }
                ?: oldIndex.coerceIn(0, rows.lastIndex)
            layout.scrollToPositionWithOffset(index, selected?.top ?: 0)
            if (reader) focus.afterLayout(body) {
                if (list.hasPendingAdapterUpdates()) null else list.findViewHolderForAdapterPosition(index)?.itemView
            } else if (!query.hasFocus()) list.post {
                if (rows === next && !query.hasFocus() && !list.hasFocus()) layout.findViewByPosition(index)?.requestFocus()
            }
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter(s.toString().trim())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        filter("")
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(activity.column().apply {
        layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(6, 8, 6, 8) }
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    })

    override fun onViewRecycled(holder: Holder) {
        holder.pending?.cancel(false)
        holder.body.tag = null
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = with(activity) {
        val entry = rows[position]
        val body = holder.body
        holder.pending?.cancel(false)
        body.removeAllViews()
        body.tag = entry
        body.setPadding(dp(8), dp(12), dp(8), dp(8))
        body.gravity = Gravity.CENTER_VERTICAL
        if (Build.VERSION.SDK_INT >= 28) body.isAccessibilityHeading = entry.header
        val preview = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (entry.header) {
            body.orientation = LinearLayout.HORIZONTAL
            body.background = null
            body.setOnClickListener(null)
            body.isClickable = false
            body.contentDescription = entry.app
            body.addView(preview, LinearLayout.LayoutParams(dp(38), dp(38)))
            body.addView(text(entry.app, 19f, true))
        } else {
            val item = entry.item
            val title = if (entry.label.equals(entry.app, true)) entry.app else entry.app + " — " + entry.label
            val subtitle: String
            val spokenSuffix: String
            val previewHeight: Int
            when (item) {
                is Item.Widget -> {
                    val (w, h) = item.size
                    subtitle = "$w × $h"
                    spokenSuffix = tr("$w by $h", "$w на $h", "$w ба $h")
                    previewHeight = dp(112)
                }
                is Item.ShortcutConfig, is Item.SystemShortcut -> {
                    subtitle = tr("Shortcut", "Ярлык", "Миёнабур")
                    spokenSuffix = subtitle
                    previewHeight = dp(56)
                }
            }
            body.contentDescription = "$title — $spokenSuffix"
            body.orientation = LinearLayout.VERTICAL
            body.background = ripple(palette.surface, 20)
            body.setOnClickListener { select(item) }
            body.addView(preview, LinearLayout.LayoutParams(-1, previewHeight))
            body.addView(text(entry.label, 15f).apply { gravity = Gravity.CENTER; setTextColor(palette.title) },
                LinearLayout.LayoutParams(-1, -2))
            body.addView(text(subtitle, 14f).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(5)) },
                LinearLayout.LayoutParams(-1, -2))
        }
        for (index in 0 until body.childCount) body.getChildAt(index).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val cacheKey = entry.profile.toString() + if (entry.header) "h:${entry.packageName}" else entry.itemId()
        val cached = images.get(cacheKey)
        if (cached != null) preview.setImageDrawable(cached.newDrawable(resources))
        else if (!previews.isShutdown) holder.pending = previews.submit {
            val dpi = resources.displayMetrics.densityDpi
            val drawable = if (entry.header) {
                runCatching {
                    appsApi.getApplicationInfo(entry.packageName, 0, entry.profile)
                        ?.let { packageManager.getApplicationIcon(it) }
                }.getOrNull() ?: runCatching { packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
            } else {
                when (val item = entry.item) {
                    is Item.Widget -> runCatching { item.info.loadPreviewImage(activity, dpi) }.getOrNull()
                        ?: runCatching {
                            appsApi.getApplicationInfo(entry.packageName, 0, entry.profile)
                                ?.let { packageManager.getApplicationIcon(it) }
                        }.getOrNull()
                        ?: runCatching { packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
                        ?: runCatching { item.info.loadIcon(activity, 0) }.getOrNull()
                    is Item.ShortcutConfig -> runCatching { item.info.getIcon(dpi) }.getOrNull()
                        ?: runCatching { packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
                    is Item.SystemShortcut -> runCatching { appsApi.getShortcutIconDrawable(item.info, dpi) }.getOrNull()
                        ?: runCatching { packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
                }
            }
            runOnUiThread {
                if (body.tag === entry && !isDestroyed) {
                    drawable?.constantState?.let { images.put(cacheKey, it) }
                    preview.setImageDrawable(drawable)
                }
            }
        }
        Unit
    }
}
