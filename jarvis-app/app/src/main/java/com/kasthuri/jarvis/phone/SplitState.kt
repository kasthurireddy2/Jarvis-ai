package com.kasthuri.jarvis.phone

/** One window on screen, copied out of Android's window list so the rules below can be tested. */
data class Win(val kind: Kind, val pkg: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    enum class Kind { APP, DIVIDER, OTHER }

    val area: Long get() = (right - left).toLong().coerceAtLeast(0) * (bottom - top).toLong().coerceAtLeast(0)
}

/**
 * Tells whether the phone is showing two apps side by side. Phone brands differ: some show a
 * divider window, others only two app windows that each fill part of the screen. A small
 * floating video (picture in picture) or a dialog doesn't count.
 */
object SplitState {
    private const val MIN_SHARE = 0.2
    private const val MAX_SHARE = 0.85

    /** The app windows that make up the split, top or left one first; empty when the screen isn't split. */
    fun panes(windows: List<Win>, screenW: Int, screenH: Int): List<Win> {
        val screen = screenW.toLong() * screenH
        if (screen <= 0) return emptyList()
        val apps = windows.filter { it.kind == Win.Kind.APP && it.pkg.isNotEmpty() }
        val parts = apps.filter { it.area >= screen * MIN_SHARE && it.area <= screen * MAX_SHARE }
            .distinctBy { it.pkg }
        val divider = windows.any { it.kind == Win.Kind.DIVIDER }
        return if (parts.size >= 2 || (divider && parts.isNotEmpty())) {
            parts.sortedWith(compareBy({ it.top }, { it.left }))
        } else {
            emptyList()
        }
    }

    fun isSplit(windows: List<Win>, screenW: Int, screenH: Int) = panes(windows, screenW, screenH).isNotEmpty()

    fun shows(windows: List<Win>, pkg: String) = windows.any { it.kind == Win.Kind.APP && it.pkg == pkg }
}
