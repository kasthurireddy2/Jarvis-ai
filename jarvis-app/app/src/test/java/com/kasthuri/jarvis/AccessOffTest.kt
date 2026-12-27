package com.kasthuri.jarvis

import android.app.ApplicationExitInfo
import com.kasthuri.jarvis.service.KeepOn
import com.kasthuri.jarvis.service.OffReason
import com.kasthuri.jarvis.service.OffReason.SelfOff
import com.kasthuri.jarvis.service.OffReason.SelfOffWhy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessOffTest {
    private val on = 1_000L

    private fun exit(at: Long, reason: Int) = OffReason.Exit(at, reason, null)

    @Test fun nothingToExplainBeforeFirstSetup() {
        assertNull(OffReason.explain(0L, null, 0L, emptyList()))
    }

    @Test fun paymentAppSwitchOffNamesTheApp() {
        val r = OffReason.explain(on, SelfOff(on + 5, SelfOffWhy.PAYMENT_APP, "WhatsApp"), 0L, emptyList())!!
        assertTrue(r.text.contains("WhatsApp opened"))
        assertTrue(r.text.contains("payments or money"))
        assertFalse(r.phoneClosedIt)
    }

    @Test fun unknownPaymentAppStillReadsWell() {
        val r = OffReason.explain(on, SelfOff(on + 5, SelfOffWhy.PAYMENT_APP, ""), 0L, emptyList())!!
        assertTrue(r.text.contains("A payment app opened. A payment app handles"))
    }

    @Test fun excludedAppSaysTheUserChoseIt() {
        val r = OffReason.explain(on, SelfOff(on + 5, SelfOffWhy.EXCLUDED_APP, "My Bank"), 0L, emptyList())!!
        assertTrue(r.text.contains("You chose My Bank in Excluded apps"))
    }

    @Test fun selfOffWinsOverTheUnbindItCauses() {
        val r = OffReason.explain(on, SelfOff(on + 5, SelfOffWhy.PAYMENT_APP, "PhonePe"), on + 6, emptyList())!!
        assertTrue(r.kind.startsWith("payment app opened"))
    }

    @Test fun anOldSelfOffDoesNotExplainANewSwitchOff() {
        val r = OffReason.explain(on, SelfOff(on - 5, SelfOffWhy.PAYMENT_APP, "PhonePe"), 0L,
            listOf(exit(on + 10, ApplicationExitInfo.REASON_USER_REQUESTED)))!!
        assertEquals("force stopped", r.kind)
    }

    @Test fun forceStopPointsToThePhoneSteps() {
        val r = OffReason.explain(on, null, 0L, listOf(exit(on + 10, ApplicationExitInfo.REASON_USER_REQUESTED)))!!
        assertTrue(r.phoneClosedIt)
        assertTrue(r.text.contains("fully closed Jarvis"))
    }

    @Test fun newestExitAfterTheSwitchWentOnIsUsed() {
        val r = OffReason.explain(on, null, 0L, listOf(
            exit(on - 100, ApplicationExitInfo.REASON_CRASH),
            exit(on + 10, ApplicationExitInfo.REASON_LOW_MEMORY),
            exit(on + 20, ApplicationExitInfo.REASON_OTHER),
        ))!!
        assertTrue(r.phoneClosedIt)
        assertTrue(r.kind.contains("closed by the phone"))
    }

    @Test fun crashAsksForTheReport() {
        val r = OffReason.explain(on, null, 0L, listOf(exit(on + 10, ApplicationExitInfo.REASON_CRASH)))!!
        assertFalse(r.phoneClosedIt)
        assertTrue(r.text.contains("report"))
    }

    @Test fun switchedOffInSettingsWhileRunning() {
        val r = OffReason.explain(on, null, on + 10, listOf(exit(on - 1, ApplicationExitInfo.REASON_USER_REQUESTED)))!!
        assertEquals("switched off in settings", r.kind)
    }

    @Test fun noRecordSaysJarvisDidNotDoIt() {
        val r = OffReason.explain(on, null, 0L, emptyList())!!
        assertTrue(r.text.contains("didn't turn it off itself"))
    }

    @Test fun phoneMakersGetTheirOwnSteps() {
        assertEquals(KeepOn.Family.VIVO, KeepOn.family("vivo"))
        assertEquals(KeepOn.Family.VIVO, KeepOn.family("iQOO"))
        assertEquals(KeepOn.Family.XIAOMI, KeepOn.family("Xiaomi"))
        assertEquals(KeepOn.Family.XIAOMI, KeepOn.family("POCO"))
        assertEquals(KeepOn.Family.OPPO, KeepOn.family("OnePlus"))
        assertEquals(KeepOn.Family.OPPO, KeepOn.family("realme"))
        assertEquals(KeepOn.Family.SAMSUNG, KeepOn.family("samsung"))
        assertEquals(KeepOn.Family.OTHER, KeepOn.family("Google"))
        listOf("vivo", "Xiaomi", "OPPO", "samsung", "Google").forEach { maker ->
            val steps = KeepOn.steps(maker)
            assertTrue(steps.size >= 3)
            assertTrue(steps.last().contains("Force stop"))
        }
        assertTrue(KeepOn.steps("vivo").any { it.contains("lock") })
        assertTrue(KeepOn.steps("vivo", batteryDone = false).first().contains("battery"))
        assertFalse(KeepOn.steps("vivo", batteryDone = true).any { it.contains("(battery)") })
        assertEquals("On your vivo phone", KeepOn.phoneHeading("vivo"))
        assertEquals("On your phone", KeepOn.phoneHeading("Google"))
        assertTrue(KeepOn.steps("Xiaomi").any { it.contains("Autostart") })
    }

    @Test fun reportHasTheFactsAndNothingElse() {
        val now = 10_000_000L
        val report = KeepOn.report(
            appVersion = "1.0.67", maker = "vivo", model = "V2250", android = "15", sdk = 35,
            batteryUnrestricted = false, switchOn = false, lastOff = "force stopped",
            exits = listOf(OffReason.Exit(now - 3 * 60_000L, ApplicationExitInfo.REASON_USER_REQUESTED, "remove task")),
            now = now,
        )
        assertEquals(
            """
            Jarvis 1.0.67
            Phone: vivo V2250, Android 15 (API 35)
            Accessibility switch: off
            Battery: optimized
            Last switch-off: force stopped
            Exit 3 min ago: force stopped (remove task)
            """.trimIndent(),
            report,
        )
    }
}
