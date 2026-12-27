package com.kasthuri.jarvis

import com.kasthuri.jarvis.phone.SplitState
import com.kasthuri.jarvis.phone.Win
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitStateTest {
    private fun app(pkg: String, top: Int, bottom: Int, left: Int = 0, right: Int = 1080) = Win(Win.Kind.APP, pkg, left, top, right, bottom)

    @Test fun twoAppsStackedAreASplit() {
        val windows = listOf(app("calc", 1200, 2400), app("youtube", 0, 1180), Win(Win.Kind.OTHER, "", 0, 0, 1080, 80))
        assertTrue(SplitState.isSplit(windows, 1080, 2400))
        assertEquals(listOf("youtube", "calc"), SplitState.panes(windows, 1080, 2400).map { it.pkg })
    }

    @Test fun oneFullScreenAppIsNot() {
        assertFalse(SplitState.isSplit(listOf(app("youtube", 0, 2400)), 1080, 2400))
    }

    @Test fun floatingVideoOrSameAppDialogIsNot() {
        val pip = listOf(app("maps", 0, 2400), app("youtube", 1700, 2000, 500, 1000))
        assertFalse(SplitState.isSplit(pip, 1080, 2400))
        val dialog = listOf(app("youtube", 0, 1200), app("youtube", 1200, 2400))
        assertFalse(SplitState.isSplit(dialog, 1080, 2400))
    }

    @Test fun dividerWithOneAppPaneStillCounts() {
        val windows = listOf(app("youtube", 0, 1180), app("launcher", 0, 2400), Win(Win.Kind.DIVIDER, "", 0, 1180, 1080, 1220))
        assertEquals(listOf("youtube"), SplitState.panes(windows, 1080, 2400).map { it.pkg })
        assertTrue(SplitState.isSplit(windows, 1080, 2400))
        assertTrue(SplitState.shows(windows, "launcher"))
    }
}
