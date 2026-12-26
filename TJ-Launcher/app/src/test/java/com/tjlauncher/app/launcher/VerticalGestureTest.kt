package com.tjlauncher.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class VerticalGestureTest {
    @Test fun touchExplorationUsesTwoFingerAssignmentEvenForOneRelayedPointer() {
        assertEquals("up2", verticalGestureKey(true, true, 1))
        assertEquals("down2", verticalGestureKey(false, true, 1))
        assertEquals("up1", verticalGestureKey(true, false, 1))
        assertEquals("up2", verticalGestureKey(true, false, 2))
    }

    @Test fun assignedSwipeWinsAtEveryHeight() {
        for (key in listOf("up1", "up2")) {
            for (action in listOf("app:10:com.test/.Main", "quick", "notifications", "search", "lock", "screenSearch", "drawer")) {
                assertEquals(action, verticalGestureAction(key, action, true))
                assertEquals(action, verticalGestureAction(key, action, false))
            }
            assertEquals("drawer", verticalGestureAction(key, "", true))
            assertEquals("", verticalGestureAction(key, "", false))
        }
        assertEquals("", verticalGestureAction("down2", "", true))
        assertEquals("quick", verticalGestureAction("up2", "quick", true, scrollable = true))
        assertEquals("", verticalGestureAction("up1", "drawer", false, scrollable = true))
    }
}
