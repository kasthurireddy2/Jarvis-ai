package com.kasthuri.jarvis.ui

import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Whether TalkBack (or another screen reader that explores the screen by touch) is on, and the
 * few things Jarvis does only for it. While it is off, none of this sends or changes anything,
 * so Jarvis looks, sounds and runs exactly as before.
 */
class ScreenReader(context: Context, private val onChange: (Boolean) -> Unit) {
    private val am = context.getSystemService(AccessibilityManager::class.java)
    private val pkg = context.packageName
    private val listener = AccessibilityManager.TouchExplorationStateChangeListener { onChange(it) }

    val on: Boolean get() = am?.isTouchExplorationEnabled == true

    init {
        am?.addTouchExplorationStateChangeListener(listener)
    }

    /** Has TalkBack read [text] out now. */
    fun announce(text: String) {
        val manager = am ?: return
        if (!on || text.isBlank() || !manager.isEnabled) return
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT).apply {
            packageName = pkg
            className = ScreenReader::class.java.name
            this.text.add(text)
        }
        runCatching { manager.sendAccessibilityEvent(event) }
    }

    fun release() {
        am?.removeTouchExplorationStateChangeListener(listener)
    }

    companion object {
        /**
         * TalkBack calls this a button and says "double-tap to activate". It only describes the
         * view to screen readers: nothing on screen or in how a tap works changes.
         */
        fun button(view: View) {
            view.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Button::class.java.name
                }
            }
        }

        /** A picture that only decorates: TalkBack skips it. */
        fun skip(view: View) {
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }
}
