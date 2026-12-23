package com.tjlauncher.app.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVisitTest {
    private val visit = UpdateVisit()

    @Test fun eachForegroundVisitChecksWithoutADailyDelay() {
        assertFalse(visit.firstCheck(true))
        visit.start()
        assertTrue(visit.firstCheck(true))
        assertFalse(visit.firstCheck(true))
        visit.stop(false)
        assertFalse(visit.canOffer(4))
        visit.start()
        assertTrue(visit.firstCheck(true))
        assertEquals(60_000L, UpdateVisit.FOREGROUND_INTERVAL)
    }

    @Test fun cancelSuppressesOnlyThisVersionUntilTheNextVisit() {
        visit.start()
        visit.dismiss(4)
        assertFalse(visit.canOffer(4))
        assertTrue(visit.canOffer(5))
        visit.stop(false)
        visit.start()
        assertTrue(visit.canOffer(4))
    }

    @Test fun settingsNavigationAndRotationDoNotReopenDismissedOffer() {
        visit.start()
        assertTrue(visit.firstCheck(true))
        visit.dismiss(4)
        visit.start()
        visit.stop(false)
        assertFalse(visit.firstCheck(true))
        assertFalse(visit.canOffer(4))
        visit.stop(true)
        visit.start()
        assertFalse(visit.firstCheck(true))
        assertFalse(visit.canOffer(4))
    }

    @Test fun disabledAutoChecksDoNotConsumeTheFirstCheck() {
        visit.start()
        assertFalse(visit.firstCheck(false))
        assertTrue(visit.firstCheck(true))
    }

    @Test fun ignoreExpiredMissingOrFutureCacheEntries() {
        val now = 100_000_000L
        assertTrue(UpdateVisit.fresh(now, now))
        assertTrue(UpdateVisit.fresh(now, now - 86_400_000))
        assertFalse(UpdateVisit.fresh(now, now - 86_400_001))
        assertFalse(UpdateVisit.fresh(now, now + 1))
        assertFalse(UpdateVisit.fresh(now, 0))
    }
}
