package com.tjlauncher.app.launcher

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Per-window cancellation. A later reader move always wins over a pending layout callback. */
internal class ReaderFocus {
    private var epoch = 0L
    fun cancel() { epoch++ }

    fun observe(root: ViewGroup) {
        root.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) cancel()
                return super.onRequestSendAccessibilityEvent(host,child,event)
            }
        }
    }

    fun afterLayout(root: View, resolve: () -> View?) {
        val request = ++epoch
        var attempts = 0
        root.postOnAnimation(object : Runnable {
            override fun run() {
                if (epoch != request || !root.isAttachedToWindow || !root.isShown) return
                val view = if (!root.hasWindowFocus() || root.isLayoutRequested) null else resolve()
                if (epoch != request) return
                if (view == null || !view.isAttachedToWindow || !view.isLaidOut || !view.isShown) {
                    if (++attempts < 45) root.postOnAnimation(this)
                    return
                }
                if (!view.isAccessibilityFocused) {
                    view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,null)
                }
            }
        })
    }
}
