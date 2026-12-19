package com.islamiclauncher.app.launcher

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.prayer_engine.Place
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

object PanelData {
    fun calendars(context: Context): List<Pair<String, String>> {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val keys = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
        return runCatching {
            context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, keys, null, null, null)?.use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0).toString() to cursor.getString(1).orEmpty()) }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun calendarEvent(context: Context): String? {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        val calendar = Store.text("panelCalendar")
        if (calendar.isBlank()) return null
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this, now)
            ContentUris.appendId(this, now + 7 * 86400000L)
        }.build()
        val columns = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN)
        return runCatching {
            context.contentResolver.query(uri, columns,
                "${CalendarContract.Instances.CALENDAR_ID} = ?", arrayOf(calendar), "${CalendarContract.Instances.BEGIN} ASC")?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val stamp = Instant.ofEpochMilli(cursor.getLong(1)).atZone(ZoneId.systemDefault())
                context.time(stamp) + " · " + cursor.getString(0).orEmpty().take(100)
            }
        }.getOrNull()
    }

    fun temperature(context: Context, place: Place?): String? {
        if (!Store.bool("panelWeather") || place == null) return null
        val location = String.format(Locale.ROOT, "%.2f,%.2f", place.latitude, place.longitude)
        val preferences = Store.runtime
        val now = System.currentTimeMillis()
        val lastAttempt = preferences.getLong("weatherAttempt", 0)
        val sameCity = preferences.getString("weatherLocation", null) == location
        if (!sameCity || lastAttempt > now || now - lastAttempt >= 30 * 60000L) {
            preferences.edit().putLong("weatherAttempt", now).putString("weatherLocation", location).apply {
                if (!sameCity) remove("weatherDegrees").remove("weatherTimestamp")
            }.apply()
            val (lat, lon) = location.split(',')
            val connection = runCatching {
                (URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m").openConnection()
                    as HttpURLConnection)
            }.getOrNull()
            if (connection != null) try {
                connection.connectTimeout = 4500
                connection.readTimeout = 4500
                connection.instanceFollowRedirects = false
                val payload = connection.inputStream.bufferedReader().use { it.readText() }
                val c = JSONObject(payload).getJSONObject("current").getDouble("temperature_2m")
                if (c in -100.0..100.0) preferences.edit().putFloat("weatherDegrees", c.toFloat()).putLong("weatherTimestamp", now).apply()
            } catch (_: Exception) {
                // Keep a recent cached observation during temporary network failures.
            } finally { connection.disconnect() }
        }
        val timestamp = preferences.getLong("weatherTimestamp", 0)
        if (now - timestamp !in 0..4 * 3600000L) return context.tr("Weather unavailable", "Погода недоступна", "Ҳаво дастнорас аст")
        val c = preferences.getFloat("weatherDegrees", 0f)
        val fahrenheit = Store.bool("weatherFahrenheit")
        val value = if (fahrenheit) c * 1.8f + 32 else c
        return "${value.roundToInt()}°${if (fahrenheit) "F" else "C"} · Open-Meteo"
    }

    fun read(context: Context, place: Place?): List<String> = listOfNotNull(calendarEvent(context), temperature(context, place))
}
