package com.tjlauncher.app.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.content.Context
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.diagnostics.Diagnostics
import android.app.admin.DeviceAdminReceiver
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent

class LockAdmin : DeviceAdminReceiver()

internal fun Context.hasScreenReader(): Boolean {
    val manager = getSystemService(AccessibilityManager::class.java) ?: return false
    if (manager.isTouchExplorationEnabled) return true
    return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
        val servicePackage = info.resolveInfo?.serviceInfo?.packageName.orEmpty()
        servicePackage != packageName && (info.feedbackType and AccessibilityServiceInfo.FEEDBACK_SPOKEN != 0 ||
            listOf("talkman", "talkback", "jieshuo", "csr").any { servicePackage.contains(it, true) })
    }
}

class LauncherAccessibility : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var overlay: View? = null
    private val access by lazy { getSystemService(AccessibilityManager::class.java) }
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val exploration = AccessibilityManager.TouchExplorationStateChangeListener { updateOverlay() }
    private val services = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { updateOverlay() }
    }
    private val button = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            if (Store.bool("screenSearchAccessButton")) ScreenSearch.launch(this@LauncherAccessibility)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (connected === this) return
        connected = this
        accessibilityButtonController.registerAccessibilityButtonCallback(button, handler)
        access.addTouchExplorationStateChangeListener(exploration)
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, services)
        updateSearchMethods()
    }

    internal fun updateSearchMethods() {
        serviceInfo?.let { info ->
            info.flags = if (Store.bool("screenSearchAccessButton"))
                info.flags or AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON
            else info.flags and AccessibilityServiceInfo.FLAG_REQUEST_ACCESSIBILITY_BUTTON.inv()
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            serviceInfo = info
        }
        updateOverlay()
    }

    private fun updateOverlay() {
        val allowed = connected === this && Store.bool("screenSearchHold") && !hasScreenReader() &&
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true
        if (!allowed) {
            removeOverlay()
            return
        }
        if (overlay != null) return
        fun pixels(dp: Int) = (dp * resources.displayMetrics.density).toInt()
        val handle = View(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnLongClickListener {
                if (Store.bool("screenSearchHold") && !hasScreenReader()) ScreenSearch.launch(this@LauncherAccessibility)
                true
            }
        }
        val params = WindowManager.LayoutParams(pixels(112), pixels(26),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL }
        if (runCatching { windows.addView(handle, params) }.isSuccess) overlay = handle
    }

    private fun removeOverlay() {
        overlay?.let { runCatching { windows.removeViewImmediate(it) } }
        overlay = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if (Store.bool("screenSearchHold")) updateOverlay() }
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (connected === this) {
            connected = null
            removeOverlay()
            accessibilityButtonController.unregisterAccessibilityButtonCallback(button)
            access.removeTouchExplorationStateChangeListener(exploration)
            contentResolver.unregisterContentObserver(services)
        }
        super.onDestroy()
    }

    companion object { @Volatile var connected: LauncherAccessibility? = null; private set }
}

class LauncherNotifications : NotificationListenerService() {
    override fun onListenerConnected() {
        listener = this
        Diagnostics.event("Notifications", "listener connected")
        update()
    }
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        Diagnostics.event("Notifications", "posted", detail = sbn?.packageName)
        update()
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        Diagnostics.event("Notifications", "removed", detail = sbn?.packageName)
        update()
    }
    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        update()
    }
    override fun onListenerDisconnected() {
        if (listener !== this) return
        clearListener()
        reconnectIfNeeded(this)
    }
    override fun onDestroy() {
        if (listener === this) clearListener()
        super.onDestroy()
    }
    private fun clearListener() {
        listener = null
        badges = emptyMap()
        Diagnostics.event("Notifications", "listener disconnected")
        onChange?.invoke()
    }

    @Suppress("DEPRECATION")
    private fun eligible(item: StatusBarNotification, rankingMap: RankingMap?, ranking: Ranking = Ranking()): Boolean {
        val n = item.notification
        val extras = n.extras ?: android.os.Bundle.EMPTY
        val hasRanking = rankingMap?.getRanking(item.key, ranking) == true
        val canShowBadge = if (hasRanking) ranking.canShowBadge() else null
        val importance = if (hasRanking) ranking.importance else null
        val suspended = hasRanking && Build.VERSION.SDK_INT >= 28 && ranking.isSuspended
        val hasVisibleContent = !extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() ||
            !extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank() ||
            !extras.getCharSequence(Notification.EXTRA_BIG_TEXT).isNullOrBlank() ||
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.isNotEmpty() == true ||
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.isNotEmpty() == true
        return isBadgeNotificationEligible(
            ongoing = item.isOngoing,
            foregroundService = n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            noClear = n.flags and Notification.FLAG_NO_CLEAR != 0,
            category = n.category,
            hasMediaSession = extras.getParcelable<android.os.Parcelable>(Notification.EXTRA_MEDIA_SESSION) != null,
            hasProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) != 0 ||
                extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE),
            badgeIconNone = n.badgeIconType == Notification.BADGE_ICON_NONE,
            hasVisibleContent = hasVisibleContent,
            canShowBadge = canShowBadge,
            importance = importance,
            suspended = suspended
        )
    }

    @Suppress("DEPRECATION")
    private fun badgeFor(items: List<StatusBarNotification>, dialer: String?): Badge {
        val children = items.filterNot { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
        val candidates = children.ifEmpty { items }
        val counts = mutableMapOf<BadgeKind, Int>()
        val previews = ArrayList<NotificationPreview>()
        for (item in candidates) {
            val n = item.notification
            val extras = n.extras ?: android.os.Bundle.EMPTY
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val preview = listOf(title, text).filter(String::isNotBlank).distinct().joinToString(" · ")
            val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES).orEmpty()
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty()
            val summary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
            val (count, source) = notificationTotal(messages.size, n.number, lines.size, summary)
            val kind = when {
                n.category == "missed_call" || (item.packageName == dialer && n.channelId?.contains("missed", true) == true) -> BadgeKind.MISSED_CALL
                n.category == Notification.CATEGORY_MESSAGE || messages.isNotEmpty() -> BadgeKind.MESSAGE
                else -> BadgeKind.GENERAL
            }
            counts[kind] = ((counts[kind] ?: 0).toLong() + count).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (preview.isNotEmpty() && previews.size < 12) {
                previews.add(NotificationPreview(preview, n.contentIntent, item.key,
                    autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0))
            }
            Diagnostics.event("Notifications", "kind=$kind count=$count source=$source summary=$summary",
                detail = if (Diagnostics.detailed) "${item.packageName}: $preview" else null)
        }
        return Badge(counts, previews)
    }

    private fun update(dismissedKey: String? = null) {
        if (listener !== this) return
        val active = runCatching { activeNotifications.orEmpty().toList() }
            .onFailure { Diagnostics.failure("Notifications", it) }.getOrDefault(emptyList())
        val rankingMap = runCatching { currentRanking }.getOrNull()
        val ranking = Ranking()
        val dialer = runCatching { getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()
        val next = active.filter { item ->
            item.key != dismissedKey && runCatching { eligible(item, rankingMap, ranking) }
                .onFailure { err -> Diagnostics.failure("Notifications", err) }.getOrDefault(false)
        }
            .groupBy { it.packageName to it.user }
            .mapNotNull { (key, items) ->
                runCatching { key to badgeFor(items, dialer) }.onFailure { Diagnostics.failure("Notifications", it) }.getOrNull()
            }.toMap()
        if (badges == next) return
        badges = next
        onChange?.invoke()
    }

    companion object {
        @Volatile internal var badges = emptyMap<Pair<String, android.os.UserHandle>, Badge>()
            private set
        @Volatile private var listener: LauncherNotifications? = null
        val connected: Boolean get() = listener != null
        @Volatile var onChange: (() -> Unit)? = null

        fun dismiss(notificationKey: String) {
            if (notificationKey.isBlank()) return
            val service = listener ?: return
            try {
                service.cancelNotification(notificationKey)
                // Removal is asynchronous. Reconcile with Android again in onNotificationRemoved.
                service.update(dismissedKey = notificationKey)
            } catch (error: Exception) {
                Diagnostics.failure("Notification dismissal", error)
            }
        }

        private val rebind = java.util.concurrent.Executors.newSingleThreadExecutor()
        private val rebindPending = java.util.concurrent.atomic.AtomicBoolean()

        fun reconnectIfNeeded(context: Context) {
            if (connected || !rebindPending.compareAndSet(false, true)) return
            val app = context.applicationContext
            rebind.execute {
                try {
                    if (connected) return@execute
                    if (allowed(app) && !connected) {
                        NotificationListenerService.requestRebind(
                            android.content.ComponentName(app, LauncherNotifications::class.java))
                    }
                } catch (error: Exception) {
                    Diagnostics.failure("Notification rebind", error)
                } finally {
                    rebindPending.set(false)
                }
            }
        }

        fun allowed(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= 27) context.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(android.content.ComponentName(context, LauncherNotifications::class.java))
            else context.packageName in androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}
