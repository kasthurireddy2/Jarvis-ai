package com.kasthuri.jarvis

import android.app.Application
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.service.WakeWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** While Wake by name is off, or Jarvis is turning its access off, nothing of it is left running. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WakeWatchTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val notices = ArrayList<String?>()
    private var turningOff = false

    private fun watch() = WakeWatch(app, { false }, { turningOff }, { notices.add(it) }, { _, _ -> error("woke") }, { _, _ -> error("woke") })
    private fun receivers() = shadowOf(app).registeredReceivers.size

    @Test fun offMeansNothingRuns() {
        val before = receivers()
        val watch = watch()
        watch.sync()
        assertEquals(before, receivers())
        assertTrue(notices.isEmpty())
    }

    @Test fun turningItOffTakesEverythingAway() {
        val before = receivers()
        val settings = AppSettings(app)
        settings.wakeByName = true
        val watch = watch()
        watch.sync()
        assertEquals(before + 1, receivers())
        settings.wakeByName = false
        watch.sync()
        assertEquals(before, receivers())
    }

    @Test fun thePaymentTurnOffEndsItAndItStaysEnded() {
        val before = receivers()
        AppSettings(app).wakeByName = true
        val watch = watch()
        watch.sync()
        turningOff = true
        watch.stop()
        assertEquals(before, receivers())
        watch.sync()
        assertEquals("it never starts again by itself", before, receivers())
    }
}
