package com.tjlauncher.app.launcher

import android.app.PendingIntent
import android.content.Context
import com.tjlauncher.app.core.tr

internal enum class BadgeKind { MISSED_CALL, MESSAGE, GENERAL }

internal data class NotificationPreview(
    val text: String,
    val contentIntent: PendingIntent?,
    val sbnKey: String,
    val autoCancel: Boolean
) {
    val dismissKey: String? get() = sbnKey.takeIf { autoCancel && it.isNotBlank() }
}

internal data class Badge(val counts: Map<BadgeKind, Int>, val messages: List<NotificationPreview>) {
    val count: Int get() = counts.values.fold(0L) { sum, next -> sum + next }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val kind: BadgeKind get() = counts.keys.minByOrNull(BadgeKind::ordinal) ?: BadgeKind.GENERAL
}

internal fun notificationTotal(messages: Int, number: Int, lines: Int, summary: Boolean): Pair<Int, String> = when {
    !summary && messages > 0 -> maxOf(messages, number) to if (number > messages) "number" else "messages"
    number > 0 -> number to "number"
    lines > 0 -> lines to "lines"
    else -> 1 to "single"
}

private val NON_BADGE_CATEGORIES = setOf("transport", "progress", "service", "sys")

internal fun isBadgeNotificationEligible(
    ongoing: Boolean,
    foregroundService: Boolean,
    noClear: Boolean,
    category: String?,
    hasMediaSession: Boolean,
    hasProgress: Boolean,
    badgeIconNone: Boolean,
    hasVisibleContent: Boolean,
    canShowBadge: Boolean?,
    importance: Int?,
    suspended: Boolean
): Boolean {
    if (ongoing || foregroundService || noClear) return false
    if (category in NON_BADGE_CATEGORIES) return false
    if (hasMediaSession || hasProgress || badgeIconNone || !hasVisibleContent) return false
    if (canShowBadge == false) return false
    if (importance != null && importance <= 1) return false
    if (suspended) return false
    return true
}

internal fun russianPlural(value: Int): Int = when {
    value % 100 in 11..14 -> 2
    value % 10 == 1 -> 0
    value % 10 in 2..4 -> 1
    else -> 2
}

internal fun Context.badgeSpeech(kind: BadgeKind, count: Int): String {
    val form = russianPlural(count)
    return when (kind) {
        BadgeKind.MISSED_CALL -> tr(
            if (count == 1) "$count missed call" else "$count missed calls",
            "$count ${listOf("пропущенный звонок","пропущенных звонка","пропущенных звонков")[form]}",
            "$count занги беҷавоб")
        BadgeKind.MESSAGE -> tr(
            if (count == 1) "$count unread message" else "$count unread messages",
            "$count ${listOf("непрочитанное сообщение","непрочитанных сообщения","непрочитанных сообщений")[form]}",
            "$count паёми нохонда")
        BadgeKind.GENERAL -> tr(
            if (count == 1) "$count notification" else "$count notifications",
            "$count ${listOf("уведомление","уведомления","уведомлений")[form]}",
            "$count огоҳӣ")
    }
}
