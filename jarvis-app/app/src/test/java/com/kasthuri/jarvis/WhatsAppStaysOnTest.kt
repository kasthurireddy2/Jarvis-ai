package com.kasthuri.jarvis

import com.kasthuri.jarvis.phone.PayScreen
import com.kasthuri.jarvis.phone.PaymentPolicy
import com.kasthuri.jarvis.service.ScanStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 74 turned Jarvis off as soon as WhatsApp opened, because on some phones WhatsApp answers
 * UPI payment links. WhatsApp now stays on for chatting and turns Jarvis off on its payment
 * screens only. Payment apps still turn it off the moment they open.
 */
class WhatsAppStaysOnTest {
    private val gpay = "com.google.android.apps.nbu.paisa.user"
    private val whatsapp = "com.whatsapp"

    /** The UPI apps on a phone like the owner's: WhatsApp answers UPI links next to the payment apps. */
    private val phone = PaymentPolicy(setOf(whatsapp, "com.whatsapp.w4b", gpay, "com.phonepe.app", "example.newupi"))

    private fun item(text: String, top: Float = 0.5f, tappable: Boolean = false, editable: Boolean = false) =
        PayScreen.Item(text, top, tappable, editable)

    @Test fun openingWhatsAppKeepsJarvisOn() {
        assertFalse(phone.protects(whatsapp))
        assertFalse(phone.protects("com.whatsapp.w4b"))
        assertTrue(phone.permits(whatsapp, listOf(whatsapp)))
        // The screen WhatsApp opens on, and a chat, aren't payment screens.
        assertNull(PayScreen.byClass("com.whatsapp.HomeActivity"))
        assertNull(PayScreen.byClass("com.whatsapp.Conversation"))
    }

    @Test fun whatsAppPaymentScreensStillTurnItOff() {
        // The UPI PIN pad WhatsApp shows comes from NPCI's shared library.
        assertNotNull(PayScreen.byClass("org.npci.upi.security.pinactivitycomponent.GetCredential"))
        assertNotNull(PayScreen.byClass("com.whatsapp.payments.ui.IndiaUpiSendPaymentActivity"))
        assertNotNull(PayScreen.byClass("com.whatsapp.payments.ui.PaymentsSettingsActivity"))
        val pinPad = listOf(
            item("Enter UPI PIN", top = 0.3f), item("1", tappable = true), item("2", tappable = true),
            item("3", tappable = true), item("Submit", top = 0.9f, tappable = true),
        )
        assertNotNull(PayScreen.byScreen(null, emptyList(), pinPad))
    }

    @Test fun paymentAppsStillTurnItOffWhenTheyOpen() {
        for (pkg in listOf(gpay, "com.phonepe.app", "example.newupi", "net.one97.paytm")) {
            assertTrue(pkg, phone.protects(pkg))
            assertFalse(pkg, phone.permits(pkg, listOf(pkg)))
        }
        // Google Pay turns it off even when the phone's UPI list misses it.
        assertTrue(PaymentPolicy(emptySet()).protects(gpay))
    }

    @Test fun excludingWhatsAppMakesTheWholeAppTurnItOff() {
        val excluded = PaymentPolicy(setOf(whatsapp), extra = setOf(whatsapp))
        assertTrue(excluded.protects(whatsapp))
        assertFalse(excluded.permits("home", listOf("home", whatsapp)))
    }

    @Test fun checkTimesAreSummedForTheLog() {
        val stats = ScanStats()
        assertNull(stats.summary())
        stats.add(10, 200)
        stats.add(30, 600)
        assertEquals(
            "Payment screen checks: 2, average 20 ms, longest 30 ms, up to 600 views (on their own thread)",
            stats.summary(),
        )
        assertNull(stats.summary())
    }
}
