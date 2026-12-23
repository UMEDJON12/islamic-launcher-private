package com.tjlauncher.app.launcher

import android.appwidget.AppWidgetProviderInfo
import android.graphics.drawable.Drawable
import android.os.Build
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
    private val select: (AppWidgetProviderInfo) -> Unit
) : RecyclerView.Adapter<WidgetCatalogue.Holder>() {
    data class Entry(val info: AppWidgetProviderInfo, val app: String, val label: String,
                     val size: Pair<Int,Int>, val header: Boolean = false)
    class Holder(val body: LinearLayout) : RecyclerView.ViewHolder(body) {
        var pending: java.util.concurrent.Future<*>? = null
    }

    private val focus = ReaderFocus()
    private val keys = mutableMapOf<Pair<android.os.UserHandle,String>,Long>()
    private fun Entry.stableKey() = info.profile to
        if (header) info.provider.packageName else info.provider.flattenToString()
    init { setHasStableIds(true) }
    override fun getItemId(position: Int) = keys.getOrPut(rows[position].stableKey()) { keys.size.toLong() }

    private var rows = emptyList<Entry>()
    private val images = android.util.LruCache<String,Drawable.ConstantState>(24)

    fun install(body: LinearLayout, all: List<Entry>) = with(activity) {
        val query = input(tr("Search apps and widgets","Поиск приложений и виджетов","Ҷустуҷӯи барномаҳо ва виҷетҳо")).apply {
            setSingleLine()
            setPadding(dp(16),dp(6),dp(16),dp(6))
            background = card()
            setTextColor(palette.title)
            setHintTextColor(palette.secondary)
        }
        body.addView(query)
        val empty = text(tr("No widgets found","Виджеты не найдены","Виҷет ёфт нашуд")).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        body.addView(empty)
        val spans = (resources.configuration.screenWidthDp / 165).coerceIn(1,4)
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
        body.addView(list, LinearLayout.LayoutParams(-1,0,1f))
        focus.observe(body)
        fun filter(term: String) {
            focus.cancel()
            val before = rows
            val selected = (0 until list.childCount).map { list.getChildAt(it) }
                .firstOrNull { it.isAccessibilityFocused || it.hasFocus() }
            val reader = selected?.isAccessibilityFocused == true
            val oldIndex = selected?.let { list.getChildAdapterPosition(it) } ?: -1
            val anchor = before.getOrNull(oldIndex)?.stableKey()
            val next = all.filter { it.app.contains(term,true) || it.label.contains(term,true) }
                .groupBy { it.info.provider.packageName to it.info.profile }
                .values.flatMap { listOf(it.first().copy(header = true)) + it }
            val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = before.size
                override fun getNewListSize() = next.size
                override fun areItemsTheSame(old: Int, new: Int) = before[old].stableKey() == next[new].stableKey()
                override fun areContentsTheSame(old: Int, new: Int) = before[old] == next[new]
            },false)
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
                ?: oldIndex.coerceIn(0,rows.lastIndex)
            layout.scrollToPositionWithOffset(index,selected?.top ?: 0)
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
        layoutParams = RecyclerView.LayoutParams(-1,-2).apply { setMargins(6,8,6,8) }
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
        val info = entry.info
        val body = holder.body
        holder.pending?.cancel(false)
        body.removeAllViews()
        body.tag = entry
        body.setPadding(dp(8),dp(12),dp(8),dp(8))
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
            body.addView(preview,LinearLayout.LayoutParams(dp(38),dp(38)))
            body.addView(text(entry.app,19f,true))
        } else {
            val (w,h) = entry.size
            val title = if (entry.label.equals(entry.app,true)) entry.app else entry.app + " — " + entry.label
            body.contentDescription = title + " — " + tr("$w by $h","$w на $h","$w ба $h")
            body.orientation = LinearLayout.VERTICAL
            body.background = ripple(palette.surface,20)
            body.setOnClickListener { select(info) }
            body.addView(preview,LinearLayout.LayoutParams(-1,dp(112)))
            body.addView(text(entry.label,15f).apply { gravity = Gravity.CENTER; setTextColor(palette.title) },
                LinearLayout.LayoutParams(-1,-2))
            body.addView(text("$w × $h",14f).apply { gravity = Gravity.CENTER; setPadding(0,0,0,dp(5)) },
                LinearLayout.LayoutParams(-1,-2))
        }
        for (index in 0 until body.childCount) body.getChildAt(index).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val cacheKey = info.profile.toString() + if (entry.header) info.provider.packageName else info.provider.flattenToString()
        val cached = images.get(cacheKey)
        if (cached != null) preview.setImageDrawable(cached.newDrawable(resources))
        else if (!previews.isShutdown) holder.pending = previews.submit {
            val image = if (entry.header) null else runCatching {
                info.loadPreviewImage(activity,resources.displayMetrics.densityDpi)
            }.getOrNull()
            val drawable = image ?: runCatching { packageManager.getApplicationIcon(info.provider.packageName) }
                .getOrNull() ?: runCatching { info.loadIcon(activity,0) }.getOrNull()
            runOnUiThread {
                if (body.tag === entry && !isDestroyed) {
                    drawable?.constantState?.let { images.put(cacheKey,it) }
                    preview.setImageDrawable(drawable)
                }
            }
        }
        Unit
    }
}
