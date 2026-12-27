package com.kasthuri.jarvis.ui

import android.view.View
import android.view.WindowManager

/**
 * Some apps ignore a touch when another window sits on top of them, even a small banner far away
 * from the touch. While Jarvis's finger touches the screen, its own windows turn see-through and
 * let touches pass, which Android then doesn't count as covering the app. They come back right after.
 */
internal object StepAside {
    fun set(wm: WindowManager, view: View?, away: Boolean) {
        val v = view ?: return
        if (!v.isAttachedToWindow) return
        val p = v.layoutParams as? WindowManager.LayoutParams ?: return
        val untouchable = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (away) {
            if (v.getTag(TAG) != null) return
            v.setTag(TAG, (p.flags and untouchable) != 0)
            p.alpha = 0f
            p.flags = p.flags or untouchable
        } else {
            val wasUntouchable = v.getTag(TAG) as? Boolean ?: return
            v.setTag(TAG, null)
            p.alpha = 1f
            if (!wasUntouchable) p.flags = p.flags and untouchable.inv()
        }
        runCatching { wm.updateViewLayout(v, p) }
    }

    private val TAG = "jarvis.stepAside".hashCode()
}
