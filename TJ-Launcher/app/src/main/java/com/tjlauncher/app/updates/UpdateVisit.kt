package com.tjlauncher.app.updates

/** App visits survive internal navigation and activity recreation. All calls are on main. */
internal class UpdateVisit {
    private var started = 0
    private var rotating = false
    private var checked = false
    private var dismissed: Long? = null

    fun start() {
        if (started++ == 0 && !rotating) {
            checked = false
            dismissed = null
        }
        rotating = false
    }

    fun stop(changingConfiguration: Boolean) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) rotating = changingConfiguration
    }

    fun firstCheck(enabled: Boolean): Boolean {
        if (!enabled || started == 0 || checked) return false
        checked = true
        return true
    }

    fun dismiss(code: Long) { dismissed = code }
    fun canOffer(code: Long) = started > 0 && dismissed != code

    companion object {
        const val FOREGROUND_INTERVAL = 60_000L
        fun fresh(now: Long, saved: Long) = saved > 0 && saved <= now && now - saved <= 86_400_000L
    }
}
