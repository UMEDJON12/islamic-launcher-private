package com.muslimtj.app.updates

import android.content.Context
import com.muslimtj.app.core.language
import com.muslimtj.app.core.tr
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Byte-based download status matching SmartVoice TJ updater formatting. */
object UpdateProgress {
    fun number(locale: Locale, value: Long): String =
        NumberFormat.getIntegerInstance(locale).format(value)

    fun fileSize(locale: Locale, bytes: Long, lang: String = locale.language): String =
        fileSize(locale, bytes.toDouble(), lang)

    fun fileSize(locale: Locale, bytes: Double, lang: String = locale.language): String {
        val safe = max(0.0, bytes)
        return when {
            safe < 1024.0 -> {
                val unit = when (lang) { "ru" -> " байт"; "tg" -> " байт"; else -> " B" }
                number(locale, safe.roundToLong()) + unit
            }
            safe < 1_048_576.0 -> {
                val pattern = when (lang) { "ru" -> "%.1f КБ"; "tg" -> "%.1f КБ"; else -> "%.1f KB" }
                String.format(locale, pattern, safe / 1024.0)
            }
            safe < 1_073_741_824.0 -> {
                val pattern = when (lang) { "ru" -> "%.1f МБ"; "tg" -> "%.1f МБ"; else -> "%.1f MB" }
                String.format(locale, pattern, safe / 1_048_576.0)
            }
            else -> {
                val pattern = when (lang) { "ru" -> "%.1f ГБ"; "tg" -> "%.1f ГБ"; else -> "%.1f GB" }
                String.format(locale, pattern, safe / 1_073_741_824.0)
            }
        }
    }

    fun fileSize(context: Context, bytes: Long): String {
        val locale = context.language()
        return fileSize(locale, bytes, locale.language)
    }

    fun describe(context: Context, received: Long, total: Long, elapsedMs: Long, transferred: Long): String {
        val locale = context.language()
        val lang = locale.language
        return describeInternal(locale, lang, received, total, elapsedMs, transferred)
    }

    internal fun describeInternal(
        locale: Locale,
        lang: String,
        receivedRaw: Long,
        total: Long,
        elapsedMs: Long,
        transferred: Long,
    ): String {
        var received = max(0L, receivedRaw)
        if (total <= 0L) return fileSize(locale, received, lang)
        received = min(received, total)
        val remaining = total - received
        val wholePercent = if (remaining == 0L) 100 else min(99, (100.0 * received / total).toInt())
        val percent = NumberFormat.getPercentInstance(locale).format(wholePercent / 100.0)
        val mainFmt = when (lang) {
            "ru" -> "Скачано %1\$s из %2\$s — %3\$s\nОсталось %4\$s"
            "tg" -> "Зеркашӣ шуд %1\$s аз %2\$s — %3\$s\nБоқӣ монд %4\$s"
            else -> "Downloaded %1\$s of %2\$s — %3\$s\nRemaining %4\$s"
        }
        val description = String.format(
            locale,
            mainFmt,
            fileSize(locale, received, lang),
            fileSize(locale, total, lang),
            percent,
            fileSize(locale, remaining, lang),
        )
        if (transferred <= 0L || elapsedMs < 1500L || remaining == 0L) return description
        val speed = transferred * 1000.0 / elapsedMs
        val seconds = ceil(remaining / speed).toLong().coerceAtLeast(1L)
        val minutes = 1L + (seconds - 1L) / 60L
        val duration = if (seconds < 60L) {
            val unit = when (lang) { "ru" -> " с"; "tg" -> " с"; else -> " s" }
            number(locale, seconds) + unit
        } else {
            val unit = when (lang) { "ru" -> " мин"; "tg" -> " дақ"; else -> " min" }
            number(locale, minutes) + unit
        }
        val speedFmt = when (lang) {
            "ru" -> "Скорость %1\$s. Примерно %2\$s"
            "tg" -> "Суръат %1\$s. Тахминан %2\$s"
            else -> "Speed %1\$s. About %2\$s"
        }
        val perSec = when (lang) { "ru" -> "%s/с"; "tg" -> "%s/с"; else -> "%s/s" }
        return description + "\n" + String.format(
            locale,
            speedFmt,
            String.format(locale, perSec, fileSize(locale, speed, lang)),
            duration,
        )
    }

    fun filename(version: String, code: Long): String {
        val safe = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "Muslim-TJ-$safe-$code.apk"
    }

    fun percent(received: Long, total: Long): Int {
        if (total <= 0L) return 0
        val clamped = received.coerceIn(0L, total)
        return if (clamped == total) 100 else min(99, (clamped * 100L / total).toInt())
    }
}
