package com.tjlauncher.app.launcher

import org.junit.Assert.*
import org.junit.Test

class UninstallChecksTest {
    // A value object stands in for Android's UserHandle on the local JVM.
    private data class Profile(val id: Int)
    private val work = "com.example" to Profile(10)
    private val personal = "com.example" to Profile(0)
    private val checked = mutableListOf<Pair<String, Profile>>()
    private val confirmed = mutableListOf<Pair<String, Profile>>()
    private var removed = false
    private val queue = mutableMapOf<Runnable, Long>()
    private val checks = UninstallChecks<Profile>(
        schedule = { task, delay -> queue[task] = delay },
        cancel = { queue.remove(it) },
        missing = { name, user -> checked.add(name to user); removed },
        confirmed = { confirmed.add(it) }
    )

    private fun advance(expectedDelay: Long) {
        val task = queue.keys.single()
        assertEquals(expectedDelay, queue.remove(task)!!)
        task.run()
    }

    @Test fun slowWorkUninstallAlwaysChecksTheOriginalProfile() {
        checks.begin(work)
        checks.onResume()
        checks.onPackageRemoved(personal)
        checks.onPackageRemoved("another" to work.second)
        advance(400)
        checks.onResume()
        removed = true
        advance(800)
        assertEquals(listOf(work, work, work), checked)
        assertEquals(listOf(work), confirmed)
        assertTrue(queue.isEmpty())
    }

    @Test fun matchingRemovalAndDestructionCancelPendingChecks() {
        checks.begin(work)
        checks.onResume()
        checks.onPackageRemoved("com.example" to Profile(10))
        assertTrue(queue.isEmpty())
        checks.begin(personal)
        checks.onResume()
        checks.clear()
        assertTrue(queue.isEmpty())
        checks.onResume()
        assertEquals(listOf(work, personal), checked)
    }

    @Test fun cancelledUninstallStopsAfterTwoRetries() {
        checks.begin(personal)
        checks.onResume()
        advance(400)
        advance(800)
        checks.onResume()
        assertEquals(3, checked.size)
        assertTrue(confirmed.isEmpty())
        assertTrue(queue.isEmpty())
    }
}
