package com.kasthuri.jarvis

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.kasthuri.jarvis.service.AccessRecord
import com.kasthuri.jarvis.service.OffReason
import com.kasthuri.jarvis.service.JarvisService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** When Jarvis may say that nothing blocks its switch: only after it was off and then turned on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessRecordTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun switch(on: Boolean) = Settings.Secure.putString(
        context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        if (on) ComponentName(context, JarvisService::class.java).flattenToString() else "",
    )

    private fun installed(at: Long) {
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).lastUpdateTime = at
    }

    private fun proven() = AccessRecord.restricted(context).let { it.turnedOnAt > 0 && it.turnedOnAt >= it.installedAt }

    @Test fun turnedOnAfterItWasSeenOff() {
        installed(System.currentTimeMillis())
        switch(false)
        assertEquals(false, AccessRecord.restricted(context).switchOn)
        switch(true)
        AccessRecord.connected(context)
        assertTrue(proven())
    }

    @Test fun anUpdateThatReconnectsASwitchThatStayedOnProvesNothing() {
        switch(false)
        AccessRecord.restricted(context)
        switch(true)
        AccessRecord.connected(context)
        Thread.sleep(5)
        installed(System.currentTimeMillis())
        Thread.sleep(5)
        AccessRecord.connected(context)
        AccessRecord.unbound(context)
        AccessRecord.connected(context)
        assertEquals(false, proven())
        // Then a payment app turns it off, and the user gets it on again.
        AccessRecord.selfOff(context, OffReason.SelfOffWhy.PAYMENT_APP, "PhonePe")
        switch(false)
        assertEquals(false, proven())
        switch(true)
        AccessRecord.connected(context)
        assertTrue(proven())
    }

    @Test fun switchedOffInSettingsAndOnAgain() {
        installed(System.currentTimeMillis())
        switch(false)
        AccessRecord.unbound(context)
        switch(true)
        AccessRecord.connected(context)
        assertTrue(proven())
    }

    @Test fun theReportNamesEveryAppWhoseSwitchIsOn() {
        fun line() = AccessRecord.report(context).lines().first { it.startsWith("Android's list") }
        switch(false)
        assertTrue(line().endsWith(": none"))
        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "example.reader/.Service:example.reader/.Other:example.clicker/example.clicker.Service",
        )
        assertTrue(line().endsWith(": example.reader, example.clicker"))
    }
}
