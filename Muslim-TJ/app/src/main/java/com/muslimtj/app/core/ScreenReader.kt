package com.muslimtj.app.core

import android.content.Context
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager

internal fun Context.hasScreenReader(): Boolean {
    val manager = getSystemService(AccessibilityManager::class.java) ?: return false
    if (manager.isTouchExplorationEnabled) return true
    return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
        val servicePackage = info.resolveInfo?.serviceInfo?.packageName.orEmpty()
        servicePackage != packageName && (info.feedbackType and AccessibilityServiceInfo.FEEDBACK_SPOKEN != 0 ||
            listOf("talkman", "talkback", "jieshuo", "csr").any { servicePackage.contains(it, true) })
    }
}
