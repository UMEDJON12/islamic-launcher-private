package com.islamiclauncher.app.widgets

import com.islamiclauncher.app.diagnostics.Diagnostics
import android.appwidget.*
import android.content.*
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.islamiclauncher.app.R
import com.islamiclauncher.app.alarm_audio.PrayerAlarms
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.hijriMonth
import com.islamiclauncher.app.prayer_engine.PrayerEngine
import org.json.JSONObject
import java.time.*
import java.time.temporal.ChronoField

enum class WidgetKind(val layout: Int) {
    NEXT(R.layout.widget_next), COMPACT(R.layout.widget_compact), STRIP(R.layout.widget_strip),
    DETAIL(R.layout.widget_detail), CLOCK(R.layout.widget_clock)
}

abstract class WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { PrayerWidgets.update(context, it) }
    }
    override fun onDeleted(context: Context, ids: IntArray) {
        val removed = ids.toSet()
        Store.write("widgets", Store.array("widgets").objects().filterNot { it.optInt("widgetId") in removed }.jsonArray())
    }
}
class NextWidget : WidgetProvider()
class CompactWidget : WidgetProvider()
class StripWidget : WidgetProvider()
class DetailWidget : WidgetProvider()
class ClockWidget : WidgetProvider()

object PrayerWidgets {
    val providers = listOf(NextWidget::class.java, CompactWidget::class.java, StripWidget::class.java,
        DetailWidget::class.java, ClockWidget::class.java)

    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        providers.forEach { kind -> manager.getAppWidgetIds(ComponentName(context, kind)).forEach { update(context, it) } }
    }

    fun kind(context: Context, id: Int): WidgetKind? {
        val name = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.className ?: return null
        return WidgetKind.entries.getOrNull(providers.indexOfFirst { it.name == name })
    }

    fun update(context: Context, id: Int) {
        Diagnostics.event("PrayerWidgets", "Update home screen widget", "id=$id")
        val kind = kind(context, id) ?: return
        val config = Store.array("widgets").objects().firstOrNull { it.optInt("widgetId") == id } ?: JSONObject()
        val views = RemoteViews(context.packageName, kind.layout)
        fun color(key: String, fallback: String) =
            runCatching { Color.parseColor(config.optString(key, fallback)) }.getOrElse { Color.parseColor(fallback) }
        val bg = color("background", "#123B2C")
        val alpha = config.optInt("opacity", 95).coerceIn(5, 100) * 255 / 100
        val fg = color("text", "#F7FFF9")
        val width = if (kind == WidgetKind.NEXT) 72 else if (kind == WidgetKind.COMPACT) 130 else 250
        val height = if (kind == WidgetKind.STRIP) 50 else if (kind == WidgetKind.NEXT) 72 else 128
        val image = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = (bg and 0xffffff) or (alpha shl 24) }
        Canvas(image).drawRoundRect(0f,0f,width.toFloat(),height.toFloat(),14f,14f,ink)
        views.setImageViewBitmap(R.id.widget_bg,image)
        listOf(R.id.widget_main, R.id.widget_clock, R.id.widget_hijri, R.id.widget_timer).forEach { views.setTextColor(it, fg) }
        val table = kind in setOf(WidgetKind.STRIP,WidgetKind.DETAIL)
        val showClock = config.optBoolean("clock", kind == WidgetKind.CLOCK)
        val showHijri = config.optBoolean("hijri", table)
        views.setViewVisibility(R.id.widget_clock, if (showClock) View.VISIBLE else View.GONE)
        val place = Store.place()
        val now = Instant.now()
        views.setViewVisibility(R.id.widget_hijri, if (showHijri && place != null) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_timer, View.GONE)
        if (table) views.setViewVisibility(R.id.widget_table, if (place != null) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_main, if (table && place != null) View.GONE else View.VISIBLE)
        val target = PrayerAlarms.showCenter(context)
        views.setOnClickPendingIntent(R.id.widget_root, target)
        if (place == null) {
            views.setTextViewText(R.id.widget_main, context.tr("Select a location", "Выберите местоположение", "Маконро интихоб кунед"))
        } else {
            val options = Store.options()
            val date = now.atZone(place.zone).toLocalDate()
            val next = PrayerEngine.next(place,options,now)
            val today = PrayerEngine.schedule(date,place,options).times.filterKeys(PrayerEngine::obligatory)
            val current = (-1L..0L).flatMap { shift -> PrayerEngine.schedule(date.plusDays(shift),place,options).times.entries }
                .filter { PrayerEngine.obligatory(it.key) && !it.value.toInstant().isAfter(now) }
                .maxByOrNull { it.value.toInstant() }?.key
            val accent = if (Color.luminance(bg) < .35) 0xffa4f5ca.toInt() else 0xff075b3c.toInt()
            val muted = if (Color.luminance(bg) < .35) 0xffcfded7.toInt() else 0xff364c41.toInt()
            val cells = listOf(R.id.widget_cell_0,R.id.widget_cell_1,R.id.widget_cell_2,R.id.widget_cell_3,R.id.widget_cell_4)
            val longer = SpannableStringBuilder()
            today.entries.forEachIndexed { index, (prayer, at) ->
                val isNext = prayer == next?.first
                val isCurrent = prayer == current
                val cue = when {
                    isNext -> context.tr("next","следующий","навбатӣ")
                    isCurrent -> context.tr("current","текущий","ҷорӣ")
                    else -> null
                }
                val time = context.time(if (isNext) next.second else at)
                val name = context.prayerName(prayer)
                val label = if (table) "$name\n$time" else "$name · $time"
                val selected = if (isNext) accent else if (isCurrent) muted else fg
                val text = SpannableString(label).apply {
                    if (cue != null) {
                        setSpan(StyleSpan(Typeface.BOLD),0,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(ForegroundColorSpan(selected),0,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                if (table) {
                    val cell = cells[index]
                    views.setTextViewText(cell,text)
                    views.setTextColor(cell,selected)
                    views.setContentDescription(cell, listOfNotNull(name,time,cue).joinToString(", "))
                    views.setOnClickPendingIntent(cell,target)
                } else if (kind == WidgetKind.COMPACT) {
                    if (longer.isNotEmpty()) longer.append('\n')
                    longer.append(text)
                }
            }
            if (kind == WidgetKind.COMPACT) views.setTextViewText(R.id.widget_main,longer)
            else if (!table && next != null) {
                val label = "${context.prayerName(next.first)}\n${context.time(next.second)}"
                views.setTextColor(R.id.widget_main,accent)
                views.setTextViewText(R.id.widget_main,label)
                views.setContentDescription(R.id.widget_main, context.tr("Next prayer","Следующий намаз","Намози навбатӣ") + " · " + label.replace('\n',' '))
            }
            if (showHijri) {
                val hijri = runCatching { PrayerEngine.hijri(date,options.hijriOffset) }.getOrNull()
                val formatted = hijri?.let { "${it.get(ChronoField.DAY_OF_MONTH)} ${context.hijriMonth(it.get(ChronoField.MONTH_OF_YEAR))} ${it.get(ChronoField.YEAR)}" }
                views.setTextViewText(R.id.widget_hijri,formatted.orEmpty())
            }
            if (next != null && (table || kind == WidgetKind.CLOCK)) {
                val remaining = Duration.between(now,next.second.toInstant()).toMillis()
                views.setViewVisibility(R.id.widget_timer,View.VISIBLE)
                views.setChronometer(R.id.widget_timer,SystemClock.elapsedRealtime()+remaining,null,true)
                views.setChronometerCountDown(R.id.widget_timer,true)
            }
        }
        AppWidgetManager.getInstance(context).updateAppWidget(id, views)
    }
}

class WidgetSettingsActivity : BaseActivity() {
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setResult(RESULT_CANCELED)
        id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val kind = PrayerWidgets.kind(this, id)
        if (kind == null) { finish(); return }
        val config = Store.array("widgets").objects().firstOrNull { it.optInt("widgetId") == id } ?: JSONObject()
        val body = screen(tr("Widget appearance", "Оформление виджета", "Ороиши виҷет")) { finish() }
        val background = input(tr("Background color, #RRGGBB", "Цвет фона, #RRGGBB", "Ранги замина, #RRGGBB"), config.optString("background", "#123B2C"))
        val text = input(tr("Text color, #RRGGBB", "Цвет текста, #RRGGBB", "Ранги матн, #RRGGBB"), config.optString("text", "#F7FFF9"))
        val opacity = input(tr("Opacity, 5–100%", "Непрозрачность, 5–100%", "Ношаффофӣ, 5–100%"), config.optInt("opacity", 95).toString(), android.text.InputType.TYPE_CLASS_NUMBER)
        listOf(background, text, opacity).forEach { body.addView(it) }
        val clock = body.toggle(tr("Show clock", "Показывать часы", "Намоиши соат"), config.optBoolean("clock", kind == WidgetKind.CLOCK)) {}
        val hijri = body.toggle(tr("Show Hijri date", "Показывать дату Хиджры", "Намоиши санаи ҳиҷрӣ"), config.optBoolean("hijri", kind in setOf(WidgetKind.STRIP,WidgetKind.DETAIL))) {}
        body.button(tr("Save widget", "Сохранить виджет", "Сабти виҷет")) {
            val rgb = Regex("#[0-9a-fA-F]{6}")
            val a = opacity.text.toString().toIntOrNull()
            if (!rgb.matches(background.text)) background.error = "#RRGGBB"
            else if (!rgb.matches(text.text)) text.error = "#RRGGBB"
            else if (a == null || a !in 5..100) opacity.error = "5–100"
            else {
                val row = JSONObject().put("widgetId", id).put("background", background.text.toString())
                    .put("text", text.text.toString()).put("opacity", a).put("clock", clock.isChecked).put("hijri", hijri.isChecked)
                val previous = Store.array("widgets").objects().filterNot { it.optInt("widgetId") == id }
                Store.write("widgets", (previous + row).jsonArray())
                PrayerWidgets.update(this, id)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                finish()
            }
        }
    }
}
