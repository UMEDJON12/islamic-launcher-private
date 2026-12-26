package com.tjlauncher.app.launcher

/** The package alone cannot identify an install shared by personal and work profiles. */
internal class UninstallChecks<U>(
    private val schedule: (Runnable, Long) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val missing: (String, U) -> Boolean,
    private val confirmed: (Pair<String, U>) -> Unit
) {
    private var pendingUninstall: Pair<String, U>? = null
    private var attempt = 0
    private val retry = Runnable { checkUninstall() }

    fun begin(target: Pair<String, U>) {
        clear()
        pendingUninstall = target
    }

    fun onPackageRemoved(target: Pair<String, U>) {
        if (target == pendingUninstall) clear()
    }

    fun clear() {
        cancel(retry)
        pendingUninstall = null
        attempt = 0
    }

    fun onResume() {
        if (attempt == 0) checkUninstall()
    }

    private fun checkUninstall() {
        val target = pendingUninstall ?: return
        if (missing(target.first, target.second)) {
            clear()
            confirmed(target)
            return
        }
        // Relative delays give checks at 0, 400 and 1200 ms after returning home.
        when (attempt++) {
            0 -> schedule(retry, 400L)
            1 -> schedule(retry, 800L)
            else -> clear()
        }
    }
}
