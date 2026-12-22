package com.islamiclauncher.app.alarm_audio

import com.islamiclauncher.app.diagnostics.Diagnostics
import android.app.*
import android.content.*
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import com.islamiclauncher.app.IslamicActivity
import com.islamiclauncher.app.R
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.prayer_engine.*
import com.islamiclauncher.app.widgets.PrayerWidgets
import org.json.JSONObject
import java.time.*
import java.time.temporal.ChronoField

data class Event(val id: String, val action: String, val label: String, val prayer: Prayer? = null)

internal object PrayerRules {
    fun voluntaryFast(month: Int, day: Int) = month in 1..12 && day in 1..30 &&
        month != 9 && !(month == 10 && day == 1) && !(month == 12 && day in 10..13)

    fun pending(time: Long, now: Long, planned: Long, delivered: Long): Boolean =
        time > now || (time == planned && time != delivered && now - time <= 10 * 60000L)

    fun afterPrayer(iqamah: Int, delay: Int) =
        (iqamah.coerceIn(0, 180) + delay.coerceIn(1, 120)) * 60L
}

object PrayerAlarms {
    const val ACTION_EVENT = "com.islamiclauncher.app.PRAYER_EVENT"
    private const val STATUS_ID = 1800
    private const val LOCKER_ID = 1802
    const val RING_ID = 1801

    fun intent(context: Context, event: Event): Intent = Intent(context, EventReceiver::class.java)
        .setAction(ACTION_EVENT).setData(Uri.Builder().scheme("islamiclauncher").authority("alarm").appendPath(event.id).build())
        .putExtra("action", event.action).putExtra("label", event.label).putExtra("prayer", event.prayer?.name)
    fun event(intent: Intent) = Event(intent.data?.lastPathSegment.orEmpty(), intent.getStringExtra("action").orEmpty(),
        intent.getStringExtra("label").orEmpty(), Prayer.entries.firstOrNull { it.name == intent.getStringExtra("prayer") })

    private fun pending(context: Context, event: Event, flags: Int, at: Long = 0): PendingIntent? =
        PendingIntent.getBroadcast(context, 0, intent(context, event).putExtra("scheduledAt", at), flags or PendingIntent.FLAG_IMMUTABLE)

    fun isExact(context: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun schedule(context: Context, event: Event, instant: Instant, wake: Boolean = false) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pending = pending(context, event, PendingIntent.FLAG_UPDATE_CURRENT, instant.toEpochMilli()) ?: return
        val at = instant.toEpochMilli()
        Diagnostics.event("PrayerAlarms", "Schedule action=${event.action} prayer=${event.prayer}", "${event.id} at $instant")
        try {
            if (isExact(context)) {
                if (event.action == "ring" && (wake || event.id.removePrefix("snooze_").startsWith("wake"))) {
                    alarm.setAlarmClock(AlarmManager.AlarmClockInfo(at, showCenter(context)), pending)
                } else {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                }
                return
            }
        } catch (failure: SecurityException) {
            Diagnostics.failure("PrayerAlarms", failure)
        }
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    private fun enabled(id: String): Boolean = Store.place() != null && when {
        id.startsWith("wake") -> Store.int(id, -1) >= 0
        id.startsWith("azan_") -> Store.text(id, "none") !in setOf("none", "quiet")
        else -> false
    }

    @Synchronized fun snooze(context: Context, event: Event) {
        val original = event.id.removePrefix("snooze_")
        if (!enabled(original)) return
        val id = "snooze_$original"
        val time = Instant.now().plusSeconds(Store.int("snooze", 5).coerceIn(1, 30) * 60L)
        Store.runtime.edit().putLong("defer_$id", time.toEpochMilli()).apply()
        schedule(context, event.copy(id = id, action = "ring"), time)
    }

    @Synchronized fun cancelSnoozes(context: Context, all: Boolean = true) {
        Store.runtime.all.keys.filter { it.startsWith("defer_snooze_") }.forEach { key ->
            val id = key.removePrefix("defer_")
            if (all || !enabled(id.removePrefix("snooze_"))) {
                Store.runtime.edit().remove(key).apply()
                cancel(context, id)
            }
        }
    }

    private fun cancel(context: Context, id: String) {
        pending(context, Event(id, "", ""), PendingIntent.FLAG_NO_CREATE)?.let {
            context.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
    }

    @Synchronized fun claim(event: Event, at: Long): Boolean {
        val runtime = Store.runtime
        if (event.id.startsWith("snooze_")) {
            if (!enabled(event.id.removePrefix("snooze_")) || runtime.getLong("defer_${event.id}", -1) != at) return false
            runtime.edit().remove("defer_${event.id}").apply()
        } else if (at > 0 && event.action !in listOf("restore", "stop", "later")) {
            if (runtime.getLong("plan_${event.id}", -1) != at || runtime.getLong("sent_${event.id}", -1) == at) return false
            runtime.edit().putLong("sent_${event.id}", at).apply()
        }
        return true
    }

    @Synchronized fun refresh(context: Context) {
        val now = Instant.now()
        val activeEvents = linkedMapOf<String, Pair<Event, Instant>>()
        fun add(event: Event, time: Instant) {
            val keep = PrayerRules.pending(time.toEpochMilli(), now.toEpochMilli(),
                Store.runtime.getLong("plan_${event.id}", -1), Store.runtime.getLong("sent_${event.id}", -1))
            if (keep && (activeEvents[event.id]?.second?.isAfter(time) != false))
                activeEvents[event.id] = event to time
        }

        cancelSnoozes(context, false)
        val place = Store.place()
        if (place != null) {
            val options = Store.options()
            val date = now.atZone(place.zone).toLocalDate()
            val reminders = Store.array("reminders").objects()
            for (dayOffset in -1L..8) {
                val day = date.plusDays(dayOffset)
                val times = PrayerEngine.schedule(day, place, options).times
                val hijri = runCatching { PrayerEngine.hijri(day, options.hijriOffset) }.getOrNull()
                val hijriMonth = hijri?.get(ChronoField.MONTH_OF_YEAR) ?: 0
                val hijriDay = hijri?.get(ChronoField.DAY_OF_MONTH) ?: 0
                for ((prayer, dateTime) in times) {
                    val time = dateTime.toInstant()
                    val name = context.prayerName(prayer)
                    val key = prayer.name
                    if (PrayerEngine.obligatory(prayer)) {
                        if (Store.bool("locationAuto") && Store.text("locRefresh") == "before" && LocationRefresh.hasBackground(context))
                            add(Event("location_$key", "location", name, prayer), time.minusSeconds(15 * 60L))
                        val choice = Store.text("azan_$key", "none")
                        if (choice != "none") add(Event("azan_$key", if (choice == "quiet") "notice" else "ring", name, prayer), time)
                        else add(Event("status_$key", "status", name, prayer), time)
                        val before = Store.int("before_$key", 0).coerceIn(0, 180)
                        val after = Store.int("after_$key", 0).coerceIn(0, 180)
                        if (Store.bool("dhikrAfter") && Store.bool("dhikrAfter_$key", true)) {
                            val label = context.tr("Dhikr after", "Зикры после", "Зикрҳо пас аз")
                            add(Event("dhikrAfter_$key", "notice", "$label · $name", prayer),
                                time.plusSeconds(PrayerRules.afterPrayer(after, Store.int("dhikrDelay", 10))))
                        }
                        if (before > 0) add(Event("before_$key", "notice", context.tr("Upcoming: $name", "Скоро: $name", "Ба наздикӣ: $name"), prayer),
                            time.minusSeconds(before * 60L))
                        if (after > 0) add(Event("after_$key", "notice", context.tr("Iqamah · $name", "Икамат · $name", "Иқомат · $name"), prayer),
                            time.plusSeconds(after * 60L))
                        fun quiet(slot: String, anchor: Instant) {
                            val minutes = Store.int("quietLength_$slot", 0).coerceIn(0, 240)
                            if (minutes == 0) return
                            val starts = anchor.plusSeconds(Store.int("quietOffset_$slot", 0).coerceIn(-180, 180) * 60L)
                            add(Event("quiet_$slot", "quiet", name, prayer), starts)
                        }
                        quiet(key, time)
                        if (prayer == Prayer.DHUHR && day.dayOfWeek == DayOfWeek.FRIDAY) quiet("FRIDAY", time)
                        if (prayer == Prayer.ISHA && hijriMonth == 9) quiet("TARAWIH", time)
                    }
                }

                fun relative(key: String, label: String, prayer: Prayer, mode: String) {
                    val offset = Store.int(key, -1)
                    if (offset < 0) return
                    val at = times.getValue(prayer).toInstant().minusSeconds(offset.coerceAtMost(240) * 60L)
                    add(Event(key, mode, label, prayer), at)
                }
                (1..5).forEach { relative("wake$it", "${context.prayerName(Prayer.FAJR)} · $it", Prayer.FAJR, "ring") }
                relative("wakeSuhoor", context.tr("Suhoor", "Сухур", "Саҳарӣ"), Prayer.FAJR, "ring")
                relative("wakeQiyam", context.prayerName(Prayer.QIYAM), Prayer.QIYAM, "ring")
                relative("sunriseAlert", context.prayerName(Prayer.SUNRISE), Prayer.SUNRISE, "notice")

                for (reminder in reminders) {
                    val mask = reminder.optInt("days", 127)
                    if (mask and (1 shl (day.dayOfWeek.value - 1)) == 0) continue
                    val prayer = Store.readEnum(reminder.optString("prayer"), Prayer.FAJR)
                    val offset = reminder.optInt("offset").coerceIn(-240, 240)
                    add(Event("user_${reminder.optString("id")}", "notice", reminder.optString("title"), prayer),
                        times.getValue(prayer).toInstant().plusSeconds(offset * 60L))
                }

                fun observe(key: String, occurs: Boolean, title: String, anchor: Prayer = Prayer.FAJR) {
                    if (!occurs || !Store.bool(key)) return
                    if (key.startsWith("fast") && !PrayerRules.voluntaryFast(hijriMonth, hijriDay)) return
                    val offset = if (key.startsWith("dhikr")) 0L else -30L
                    add(Event(key, "notice", title, anchor), times.getValue(anchor).toInstant().plusSeconds(offset * 60))
                }
                observe("fastWhite", hijriDay in 13..15, context.tr("White days fast", "Пост белых дней", "Рӯзаи рӯзҳои сафед"))
                observe("fastMonThu", day.dayOfWeek in setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY),
                    context.tr("Monday or Thursday fast", "Пост понедельника или четверга", "Рӯзаи душанбе ё панҷшанбе"))
                observe("fastArafa", hijriMonth == 12 && hijriDay == 9, context.tr("Day of Arafah", "День Арафа", "Рӯзи Арафа"))
                observe("fastAshura", hijriMonth == 1 && hijriDay == 10, context.tr("Ashura", "Ашура", "Ошӯро"))
                observe("fastShawwal", hijriMonth == 10 && hijriDay in 2..7, context.tr("Six days of Shawwal", "Шесть дней Шавваля", "Шаш рӯзи Шаввол"))
                observe("fastDhulHijjah", hijriMonth == 12 && hijriDay in 1..9,
                    context.tr("First nine days of Dhul Hijjah", "Первые девять дней Зуль-хиджа", "Нӯҳ рӯзи аввали Зулҳиҷҷа"))
                observe("kahf", day.dayOfWeek == DayOfWeek.FRIDAY, context.tr("Read Surah Al-Kahf", "Чтение суры Аль-Кахф", "Хондани сураи Каҳф"), Prayer.DHUHR)
                observe("dhikrMorning", true, context.tr("Morning dhikr", "Утренние зикры", "Зикрҳои саҳар"), Prayer.FAJR)
                observe("dhikrEvening", true, context.tr("Evening dhikr", "Вечерние зикры", "Зикрҳои шом"), Prayer.MAGHRIB)
                observe("dhikrBed", true, context.tr("Dhikr before sleep", "Зикры перед сном", "Зикрҳо пеш аз хоб"), Prayer.ISHA)
            }
        }
        // One full azan takes precedence over coincident wake signals for the same prayer.
        val wakeTargets = mutableSetOf<String>()
        activeEvents.values.filter { it.first.id.startsWith("wake") }
            .groupBy { it.first.prayer to it.second }.forEach { (slot, alarms) ->
                val azan = activeEvents["azan_${slot.first}"]?.takeIf { (event, time) ->
                    time == slot.second && Store.text(event.id) in listOf("azan", "takbir", "custom", "signal") &&
                        Store.text("mainSound_${slot.first}") != "silence"
                }
                val target = (azan ?: alarms.first()).first.id
                wakeTargets.add(target)
                alarms.filter { it.first.id != target }.forEach { activeEvents.remove(it.first.id) }
            }
        val previous = Store.runtime.getStringSet("scheduled", emptySet()).orEmpty()
        val plans = Store.runtime.edit().putStringSet("scheduled", activeEvents.keys.toSet())
        (previous - activeEvents.keys).forEach { key ->
            cancel(context, key)
            plans.remove("plan_$key").remove("sent_$key")
        }
        activeEvents.forEach { (key, pair) -> plans.putLong("plan_$key", pair.second.toEpochMilli()) }
        plans.apply()
        activeEvents.values.forEach { (event, time) -> schedule(context, event, time, event.id in wakeTargets) }
        Diagnostics.event("PrayerAlarms", "Refreshed alarms=${activeEvents.size} exact=${isExact(context)}")
        updateStatus(context)
        updateLocker(context)
        PrayerWidgets.updateAll(context)
    }

    fun queueSilenceEnd(context: Context, timeMillis: Long) =
        schedule(context, Event("restore", "restore", ""), Instant.ofEpochMilli(timeMillis))

    fun showCenter(context: Context, section: String = "prayers"): PendingIntent =
        PendingIntent.getActivity(context, section.hashCode(),
            Intent(context, IslamicActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("section", section), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun channel(context: Context, id: String, title: String, priority: Int, sound: Uri? = null): String {
        val channel = NotificationChannel(id, title, priority).apply {
            setSound(sound, if (sound == null) null else android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build())
            enableVibration(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return id
    }

    fun notifyEvent(context: Context, event: Event, detail: String? = null) {
        val selected = PrayerSounds.eventSound(event)
        val sound = selected?.takeUnless { it == "silence" }?.let { key ->
            PrayerSounds.builtIn[key]?.let { PrayerSounds.uri(context, it) }
                ?: key.takeIf { it.startsWith("content://") }?.let(Uri::parse)
        }
        val reminderLabel = context.tr("Prayer reminders", "Напоминания о намазах", "Ёдраси намозҳо")
        val id = if (sound == null) channel(context,"reminders",reminderLabel,NotificationManager.IMPORTANCE_DEFAULT)
        else runCatching {
            val name = selected?.let { PrayerSounds.name(context,it) }.orEmpty()
            channel(context,"prayer-sound-${PrayerSounds.channelKey(sound.toString())}",
                if (name.isBlank()) reminderLabel else "$reminderLabel · $name", NotificationManager.IMPORTANCE_DEFAULT, sound)
        }.getOrElse { channel(context,"reminders",reminderLabel,NotificationManager.IMPORTANCE_DEFAULT) }
        val notification = Notification.Builder(context, id).setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(event.label).setContentText(detail ?: context.localized().getString(R.string.center))
            .setContentIntent(showCenter(context)).setAutoCancel(true).apply {
                val timeout = Store.int("notificationLife", 0).coerceIn(0, 120)
                if (timeout > 0) setTimeoutAfter(timeout * 60000L)
            }.build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(event.id.hashCode(), notification) }
    }

    private fun updateLocker(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!Store.bool("showLocker")) { manager.cancel(LOCKER_ID); return }
        val label = context.tr("Prayers on the lock screen", "Намазы на экране блокировки", "Намозҳо дар экрани қулф")
        val info = com.islamiclauncher.app.islamic_tools.PrayerLockerActivity.lockerSummary(context)
        val open = PendingIntent.getActivity(context, LOCKER_ID,
            Intent(context,com.islamiclauncher.app.islamic_tools.PrayerLockerActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val channel = channel(context,"lock-brief",label,NotificationManager.IMPORTANCE_LOW)
        val notice = Notification.Builder(context,channel).setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(label).setContentText(info.lineSequence().firstOrNull().orEmpty())
            .setVisibility(Notification.VISIBILITY_PUBLIC).setStyle(Notification.BigTextStyle().bigText(info))
            .setOngoing(true).setContentIntent(open).build()
        runCatching { manager.notify(LOCKER_ID,notice) }
    }

    private fun updateStatus(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val place = Store.place()
        if (!Store.bool("status") || place == null) {
            manager.cancel(STATUS_ID)
            return
        }
        val next = PrayerEngine.next(place, Store.options()) ?: return
        val day = PrayerEngine.schedule(LocalDate.now(place.zone), place, Store.options())
        val lines = day.times.filterKeys(PrayerEngine::obligatory).entries.joinToString("  ·  ") {
            "${context.prayerName(it.key)} ${context.time(it.value)}"
        }
        val id = channel(context, "schedule", context.tr("Prayer schedule", "Расписание намазов", "Ҷадвали намозҳо"), NotificationManager.IMPORTANCE_LOW)
        val notification = Notification.Builder(context, id).setSmallIcon(R.drawable.ic_notice)
            .setContentTitle("${context.prayerName(next.first)} · ${context.time(next.second)}")
            .setContentText(place.label).setStyle(Notification.BigTextStyle().bigText(lines))
            .setShowWhen(true).setWhen(next.second.toInstant().toEpochMilli()).setUsesChronometer(true)
            .setChronometerCountDown(true).setOngoing(true).setContentIntent(showCenter(context)).build()
        runCatching { manager.notify(STATUS_ID, notification) }
    }
}

class EventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PrayerAlarms.ACTION_EVENT) return
        val event = PrayerAlarms.event(intent)
        if (!PrayerAlarms.claim(event, intent.getLongExtra("scheduledAt", 0))) return
        when (event.action) {
            "ring" -> {
                val call = Intent(context, AzanService::class.java).putExtras(intent).setData(intent.data)
                try { context.startForegroundService(call) }
                catch (_: IllegalStateException) { PrayerAlarms.notifyEvent(context, event) }
                catch (_: SecurityException) { PrayerAlarms.notifyEvent(context, event) }
            }
            "notice" -> PrayerAlarms.notifyEvent(context, event)
            "quiet" -> Silence.start(context, event)
            "restore" -> Silence.reconcile(context)
            "location" -> LocationRefresh.before(context)
            "stop" -> AzanService.stop(intent.getStringExtra("originalId"))
            "later" -> {
                val id = intent.getStringExtra("originalId") ?: return
                if (id != AzanService.activeId) return
                PrayerAlarms.snooze(context, event.copy(id = id))
                AzanService.stop(id)
            }
        }
        if (event.action in listOf("ring", "notice", "quiet", "status", "location")) {
            val pending = goAsync()
            Thread {
                try { PrayerAlarms.refresh(context) } finally { pending.finish() }
            }.start()
        }
    }
}

class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in systemEvents) return
        val pending = goAsync()
        Thread {
            try {
                Silence.reconcile(context)
                if (intent.action == Intent.ACTION_TIMEZONE_CHANGED && Store.bool("locationAuto")) {
                    Store.place()?.let { old ->
                        val zone = ZoneId.systemDefault()
                        val id = Store.text("placeId")
                        val updated = Store.encodePlace(old.copy(zone = zone))
                        Store.write("locations", Store.array("locations").objects().map {
                            if (it.optString("id") == id) it.put("zone", zone.id) else it
                        }.jsonArray())
                        Store.change("place" to updated)
                    }
                }
                LocationRefresh.configure(context)
                PrayerAlarms.refresh(context)
            } finally { pending.finish() }
        }.start()
    }

    companion object {
        private val systemEvents = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
    }
}

object Silence {
    private const val PREVIOUS = "ringerPrevious"
    private const val APPLIED = "ringerApplied"
    private const val END = "ringerUntil"
    fun active() = Store.runtime.getLong(END, 0) > System.currentTimeMillis()

    fun mutedByLauncher(audio: AudioManager) = Store.runtime.contains(END) &&
        Store.runtime.getInt(PREVIOUS, -1) == AudioManager.RINGER_MODE_NORMAL &&
        Store.runtime.getInt(APPLIED, -1) == audio.ringerMode

    @Synchronized fun start(context: Context, event: Event) {
        val slot = event.id.removePrefix("quiet_")
        val duration = Store.int("quietLength_$slot", 0).coerceIn(0, 240)
        if (duration == 0) return
        val notification = context.getSystemService(NotificationManager::class.java)
        if (!notification.isNotificationPolicyAccessGranted) {
            PrayerAlarms.notifyEvent(context, event, context.tr("Allow Do Not Disturb access for automatic silence.",
                "Разрешите доступ к режиму «Не беспокоить» для авто-тишины.", "Барои хомӯшии худкор иҷозати «Халал нарасонед»-ро диҳед."))
            return
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val previous = if (audio.ringerMode == Store.runtime.getInt(APPLIED, -1))
            Store.runtime.getInt(PREVIOUS, audio.ringerMode) else audio.ringerMode
        val desired = if (Store.bool("quietVibrate")) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_SILENT
        val end = maxOf(System.currentTimeMillis() + duration * 60000L, Store.runtime.getLong(END, 0))
        try {
            Store.runtime.edit().putInt(PREVIOUS, previous).putInt(APPLIED, desired).putLong(END, end).commit()
            if (Store.bool("quietSwitchSound") && audio.ringerMode != desired) PrayerSounds.playSwitch(context)
            PrayerAlarms.queueSilenceEnd(context, end)
            audio.ringerMode = desired
            log(context.tr("Silence enabled · ${event.label}", "Авто-тишина включена · ${event.label}", "Хомӯшӣ фаъол аст · ${event.label}"))
        } catch (_: SecurityException) {
            reconcile(context, true)
        }
    }

    @Synchronized fun reconcile(context: Context, immediate: Boolean = false) {
        if (!Store.runtime.contains(END)) return
        val ending = Store.runtime.getLong(END, 0)
        if (!immediate && ending > System.currentTimeMillis()) {
            PrayerAlarms.queueSilenceEnd(context, ending)
            return
        }
        val audio = context.getSystemService(AudioManager::class.java)
        try {
            if (audio.ringerMode == Store.runtime.getInt(APPLIED, -1)) {
                val previous = Store.runtime.getInt(PREVIOUS, AudioManager.RINGER_MODE_NORMAL)
                if (Store.bool("quietSwitchSound") && audio.ringerMode != previous) PrayerSounds.playSwitch(context)
                audio.ringerMode = previous
                if (audio.ringerMode != previous) throw SecurityException()
            }
        } catch (_: SecurityException) {
            val attempt = Store.runtime.getInt("restoreAttempts", 0) + 1
            Store.runtime.edit().putLong(END, 0).putInt("restoreAttempts", attempt).apply()
            if (attempt <= 6) PrayerAlarms.queueSilenceEnd(context, System.currentTimeMillis() + attempt * 60000L)
            if (attempt == 1 || immediate) PrayerAlarms.notifyEvent(context, Event("soundWarning","notice",
                context.tr("Restore phone sound manually", "Включите звук телефона вручную", "Садои телефонро дастӣ фаъол кунед")))
            return
        }
        context.getSystemService(NotificationManager::class.java).cancel("soundWarning".hashCode())
        Store.runtime.edit().remove(PREVIOUS).remove(APPLIED).remove(END).remove("restoreAttempts").commit()
        log(context.tr("Silence interval ended", "Период авто-тишины завершён", "Давраи хомӯшӣ анҷом ёфт"))
    }

    private fun log(text: String) {
        val rows = Store.array("silenceLog").objects()
        Store.write("silenceLog", (listOf(JSONObject().put("time", Instant.now().toString()).put("text", text)) + rows)
            .take(200).jsonArray())
    }
}

class PrayerCallScreen : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        if (Build.VERSION.SDK_INT >= 29 && details.callDirection != Call.Details.DIRECTION_INCOMING) return
        val response = CallResponse.Builder()
        if (Build.VERSION.SDK_INT >= 29 && Store.bool("screenCalls") && Silence.active()) response.setSilenceCall(true)
        respondToCall(details, response.build())
    }
}
