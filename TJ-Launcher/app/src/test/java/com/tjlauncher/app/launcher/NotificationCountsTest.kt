package com.tjlauncher.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCountsTest {
    @Test fun onlyAutoCancelPreviewsWithAKeyCanBeDismissedAfterSending() {
        val preview = NotificationPreview("Chat", null, "key-1", autoCancel = true)
        assertEquals("key-1", preview.dismissKey)
        assertNull(preview.copy(autoCancel = false).dismissKey)
        assertNull(preview.copy(sbnKey = "").dismissKey)
        assertNull(preview.copy(sbnKey = " ").dismissKey)
    }

    @Test fun identicalTextWithANewNotificationKeyRefreshesTheBadge() {
        val preview = NotificationPreview("Chat", null, "key-1", autoCancel = true)
        fun badge(item: NotificationPreview) = Badge(mapOf(BadgeKind.MESSAGE to 1), listOf(item))
        assertNotEquals(badge(preview), badge(preview.copy(sbnKey = "key-2")))
        assertNotEquals(badge(preview), badge(preview.copy(autoCancel = false)))
    }

    @Test fun messagingStyleUsesTheLargerCount() {
        assertEquals(8 to "messages", notificationTotal(8, 1, 0, false))
        assertEquals(15 to "number", notificationTotal(8, 15, 0, false))
    }

    @Test fun inboxAndSummaryHonorTheExplicitNumber() {
        assertEquals(5 to "lines", notificationTotal(0, 0, 5, false))
        assertEquals(4 to "number", notificationTotal(15, 4, 2, true))
        assertEquals(2 to "lines", notificationTotal(15, 0, 2, true))
        assertEquals(1 to "single", notificationTotal(0, 0, 0, true))
    }

    @Test fun russianTeensUseThePluralGenitive() {
        assertEquals(listOf(0, 1, 1, 2, 2, 2, 2, 2, 0, 1),
            listOf(1, 2, 4, 5, 11, 12, 14, 20, 21, 22).map(::russianPlural))
    }

    private fun badgeEligible(
        ongoing: Boolean = false,
        foregroundService: Boolean = false,
        noClear: Boolean = false,
        category: String? = null,
        hasMediaSession: Boolean = false,
        hasProgress: Boolean = false,
        badgeIconNone: Boolean = false,
        hasVisibleContent: Boolean = true,
        canShowBadge: Boolean? = true,
        importance: Int? = 3,
        suspended: Boolean = false
    ) = isBadgeNotificationEligible(
        ongoing = ongoing,
        foregroundService = foregroundService,
        noClear = noClear,
        category = category,
        hasMediaSession = hasMediaSession,
        hasProgress = hasProgress,
        badgeIconNone = badgeIconNone,
        hasVisibleContent = hasVisibleContent,
        canShowBadge = canShowBadge,
        importance = importance,
        suspended = suspended
    )

    @Test fun regularVisibleNotificationWithBadgeAllowedIsEligible() {
        assertTrue(badgeEligible(canShowBadge = true, importance = 3))
        assertTrue(badgeEligible(canShowBadge = true, importance = 2))
    }

    @Test fun notificationWithBadgeDisabledOrLowImportanceIsExcluded() {
        assertFalse(badgeEligible(canShowBadge = false, importance = 3))
        assertFalse(badgeEligible(importance = 0))
        assertFalse(badgeEligible(importance = 1))
    }

    @Test fun persistentHiddenSuspendedOrSystemNotificationsAreExcluded() {
        assertFalse(badgeEligible(ongoing = true))
        assertFalse(badgeEligible(foregroundService = true))
        assertFalse(badgeEligible(noClear = true))
        assertFalse(badgeEligible(badgeIconNone = true))
        assertFalse(badgeEligible(suspended = true))
        assertFalse(badgeEligible(hasMediaSession = true))
        assertFalse(badgeEligible(hasProgress = true))
        assertFalse(badgeEligible(category = "service"))
        assertFalse(badgeEligible(category = "sys"))
        assertFalse(badgeEligible(category = "transport"))
        assertFalse(badgeEligible(category = "progress"))
    }

    @Test fun emptyHiddenNotificationIsExcluded() {
        assertFalse(badgeEligible(hasVisibleContent = false))
    }

    @Test fun visibleNotificationWithoutRankingRemainsEligible() {
        assertTrue(badgeEligible(canShowBadge = null, importance = null, hasVisibleContent = true))
    }
}
