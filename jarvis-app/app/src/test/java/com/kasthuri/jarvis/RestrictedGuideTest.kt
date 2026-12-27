package com.kasthuri.jarvis

import android.app.Activity
import android.app.Dialog
import android.content.ComponentName
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.kasthuri.jarvis.service.AccessRecord
import com.kasthuri.jarvis.service.JarvisService
import com.kasthuri.jarvis.ui.Kit
import com.kasthuri.jarvis.ui.RestrictedGuide
import com.kasthuri.jarvis.ui.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The steps can be read at any time, and close by themselves only when the switch has just gone on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestrictedGuideTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private var closed = 0

    private fun switch(on: Boolean) = Settings.Secure.putString(
        activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        if (on) ComponentName(activity, JarvisService::class.java).flattenToString() else "",
    )

    private fun open(): Dialog {
        RestrictedGuide.show(activity) { closed++ }
        return ShadowDialog.getLatestDialog()
    }

    private fun Dialog.comeBack() {
        window!!.decorView.dispatchWindowFocusChanged(false)
        window!!.decorView.dispatchWindowFocusChanged(true)
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun all(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    private fun Dialog.button(words: String) = all(window!!.decorView).filterIsInstance<TextView>().first { it.text.toString() == words }

    @Test fun opensAndStaysOpenWhileTheSwitchIsOn() {
        switch(true)
        val dialog = open()
        assertTrue(dialog.isShowing)
        dialog.comeBack()
        assertTrue(dialog.isShowing)
        assertEquals(0, closed)
        dialog.button("Close").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
        assertEquals(1, closed)
    }

    @Test fun closesWhenTheSwitchHasJustGoneOn() {
        switch(false)
        val dialog = open()
        dialog.comeBack()
        assertTrue(dialog.isShowing)
        switch(true)
        // Android crashes the app if the window goes while it's being told that it has the focus.
        dialog.window!!.decorView.dispatchWindowFocusChanged(false)
        dialog.window!!.decorView.dispatchWindowFocusChanged(true)
        assertTrue(dialog.isShowing)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
        assertEquals(1, closed)
    }

    @Test fun switchedOffAndOnAgainWhileTheStepsAreOpen() {
        switch(true)
        val dialog = open()
        switch(false)
        dialog.comeBack()
        assertTrue(dialog.isShowing)
        switch(true)
        dialog.comeBack()
        assertFalse(dialog.isShowing)
    }

    @Test fun aVisitWhileTheSwitchIsOnIsNoTry() {
        switch(true)
        val dialog = open()
        dialog.button("Open Accessibility").performClick()
        dialog.button("Open App info").performClick()
        assertEquals(0L, AccessRecord.restricted(activity).triedAt)
        assertEquals(0L, AccessRecord.restricted(activity).infoAt)
        switch(false)
        dialog.button("Open Accessibility").performClick()
        assertTrue(AccessRecord.restricted(activity).triedAt > 0L)
    }

    /** With nothing left to do, the row carries no ring that says setup is unfinished, and claims nothing. */
    @Test fun theRowSaysTheSameWithAndWithoutTheRing() {
        val kit = Kit(activity)
        fun words(toDo: Boolean) = all(SettingsPage.restrictedRow(kit, toDo) {}).filterIsInstance<TextView>().map { it.text.toString() }
        assertEquals(words(true), words(false))
        val (toDo, plain) = listOf(true, false).map { SettingsPage.restrictedRow(kit, it) {} as ViewGroup }
        assertEquals(toDo.childCount - 1, plain.childCount)
    }
}
