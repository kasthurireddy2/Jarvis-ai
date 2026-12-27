package com.kasthuri.jarvis

import com.kasthuri.jarvis.phone.FinanceApps
import com.kasthuri.jarvis.phone.PayScreen
import com.kasthuri.jarvis.phone.PaymentPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payment screens inside any app, and money apps that don't register for UPI links. */
class PayScreenTest {

    private fun item(text: String, top: Float = 0.5f, tappable: Boolean = false, editable: Boolean = false) =
        PayScreen.Item(text, top, tappable, editable)

    @Test fun npciPinPadInAnyAppIsCaught() {
        assertNotNull(PayScreen.byClass("org.npci.upi.security.pinactivitycomponent.GetCredential"))
        assertNotNull(PayScreen.byClass("com.example.shop.npci.PinActivity"))
    }

    @Test fun paymentScreensByClassAreCaught() {
        assertNotNull(PayScreen.byClass("com.whatsapp.payments.ui.PaymentsSettingsActivity"))
        assertNotNull(PayScreen.byClass("com.whatsapp.payments.ui.IndiaUpiPinPrimerFullSheetActivity"))
        assertNotNull(PayScreen.byClass("in.amazon.mShop.wallet.WalletHomeActivity"))
        assertNotNull(PayScreen.byClass("com.example.app.TransactionPinActivity"))
    }

    @Test fun partsOfScreensAndOrdinaryScreensAreLeftAlone() {
        assertNull(PayScreen.byClass(null))
        assertNull(PayScreen.byClass("com.whatsapp.HomeActivity"))
        assertNull(PayScreen.byClass("com.whatsapp.Conversation"))
        // A payments helper class shown inside WhatsApp's home screen isn't a payment screen.
        assertNull(PayScreen.byClass("com.whatsapp.payments.ui.widget.PaymentsEntryView"))
        assertNull(PayScreen.byClass("android.widget.FrameLayout"))
        assertNull(PayScreen.byClass("androidx.appcompat.app.AlertDialog"))
        assertNull(PayScreen.byClass("com.example.DisplaySettingsActivity"))
    }

    @Test fun whatsAppHomeStaysOn() {
        val home = listOf(
            item("WhatsApp", top = 0.05f), item("Camera", top = 0.05f, tappable = true),
            item("Ask Meta AI or Search", top = 0.1f, editable = true),
            item("Ravi", top = 0.2f, tappable = true), item("Payment received, thanks!", top = 0.23f, tappable = true),
            item("Family", top = 0.3f, tappable = true), item("Send money for the tickets tomorrow", top = 0.33f, tappable = true),
            item("Chats", top = 0.95f, tappable = true), item("Updates", top = 0.95f, tappable = true),
            item("Communities", top = 0.95f, tappable = true), item("Calls", top = 0.95f, tappable = true),
        )
        assertNull(PayScreen.byScreen("WhatsApp", emptyList(), home))
    }

    @Test fun whatsAppChatWithTheRupeeButtonStaysOn() {
        val chat = listOf(
            item("Ravi", top = 0.05f), item("online", top = 0.07f),
            item("Can you send money to my bank account by tonight? I need it for the fees", top = 0.5f),
            item("Message", top = 0.92f, editable = true),
            item("Send payment", top = 0.92f, tappable = true), item("Attach", top = 0.92f, tappable = true),
            item("Camera", top = 0.92f, tappable = true),
        )
        assertNull(PayScreen.byScreen("WhatsApp", emptyList(), chat))
    }

    @Test fun whatsAppPaymentsScreenTurnsItOff() {
        val payments = listOf(
            item("Payments", top = 0.06f), item("Send payment", top = 0.2f, tappable = true),
            item("Scan payment QR code", top = 0.3f, tappable = true), item("Payment methods", top = 0.5f),
        )
        assertNotNull(PayScreen.byScreen("WhatsApp", emptyList(), payments))
        // Also when only the window is called that.
        assertNotNull(PayScreen.byScreen("Payments", emptyList(), listOf(item("Ravi", top = 0.4f, tappable = true))))
    }

    @Test fun upiPinIsCaughtAtAnyLength() {
        assertNotNull(PayScreen.byScreen(null, emptyList(), listOf(item("Enter UPI PIN"))))
        assertNotNull(PayScreen.byScreen(null, emptyList(), listOf(item("ENTER 6-DIGIT UPI PIN to pay a shop from your bank account ending 1234"))))
        assertNotNull(PayScreen.byScreen(null, emptyList(), listOf(item("Enter MPIN"))))
        assertNotNull(PayScreen.byScreen(null, emptyList(), listOf(item("యూపీఐ పిన్ నమోదు చేయండి"))))
        assertNotNull(PayScreen.byScreen(null, emptyList(), listOf(item("Write down your secret recovery phrase"))))
    }

    @Test fun amazonHomeWithPayTilesStaysOn() {
        val products = (1..20).map { item("Product $it", top = 0.3f + it * 0.03f, tappable = true) }
        val home = listOf(
            item("Search Amazon.in", top = 0.06f, editable = true), item("Deliver to home", top = 0.12f, tappable = true),
            item("Scan any QR", top = 0.25f, tappable = true), item("Send money", top = 0.25f, tappable = true),
            item("Pay bills", top = 0.25f, tappable = true), item("Recharge", top = 0.25f, tappable = true),
        ) + products
        assertNull(PayScreen.byScreen("Amazon", emptyList(), home))
    }

    @Test fun amazonPayScreenTurnsItOff() {
        assertNotNull(PayScreen.byScreen("Amazon", emptyList(), listOf(item("Amazon Pay", top = 0.07f), item("Offers", top = 0.6f, tappable = true))))
        val wallet = listOf(
            item("Search Amazon.in", top = 0.06f, editable = true),
            item("Amazon Pay balance", top = 0.2f), item("₹0", top = 0.22f),
            item("Add money", top = 0.3f, tappable = true), item("Send money", top = 0.4f, tappable = true),
            item("Scan any QR", top = 0.4f, tappable = true), item("Check balance", top = 0.5f, tappable = true),
            item("Offers", top = 0.6f, tappable = true), item("Rewards", top = 0.6f, tappable = true),
        )
        assertNotNull(PayScreen.byScreen("Amazon", emptyList(), wallet))
    }

    @Test fun cartsAreLeftToTheSessionStop() {
        val cart = listOf(item("Cart", top = 0.06f), item("Proceed to Pay", top = 0.9f, tappable = true),
            item("Checkout", top = 0.9f, tappable = true), item("Place order", top = 0.9f, tappable = true))
        assertNull(PayScreen.byScreen("Swiggy", emptyList(), cart))
        assertNull(PayScreen.byScreen(null, emptyList(), emptyList()))
    }

    @Test fun paneTitlesCount() {
        assertNotNull(PayScreen.byScreen("Amazon", listOf("UPI Lite"), listOf(item("Offers", tappable = true))))
    }

    @Test fun moneyAppNamesAreProtected() {
        listOf("Amazon Pay", "Google Pay", "PayZapp", "HDFC Bank", "Kotak Bank",
            "Trust Wallet", "CoinDCX", "Binance", "Bitcoin Wallet", "BHIM", "Zerodha Kite trading").forEach {
            assertTrue(it, FinanceApps.looksFinancial(it))
        }
    }

    @Test fun ordinaryAppNamesAreNot() {
        listOf("WhatsApp", "Amazon Shopping", "Swiggy", "Display", "Spotify", "Instagram", "YouTube",
            "Settings", "Camera", "Jarvis", null, "").forEach {
            assertFalse(it.toString(), FinanceApps.looksFinancial(it))
        }
    }

    @Test fun knownMoneyAppsAreProtectedEvenWithoutUpi() {
        val policy = PaymentPolicy(emptySet())
        assertTrue(policy.protects("com.binance.dev"))
        assertTrue(policy.protects("com.coinbase.android"))
        assertTrue(policy.protects("com.zerodha.kite3"))
        assertFalse(policy.protects("com.whatsapp"))
    }

    @Test fun learnedAppStaysProtectedWithEverythingElse() {
        val policy = PaymentPolicy(setOf("com.phonepe.app"), setOf("example.bank")).with("example.wallet")
        assertTrue(policy.protects("example.wallet"))
        assertTrue(policy.protects("com.phonepe.app"))
        assertTrue(policy.protects("example.bank"))
        assertTrue(policy.protects("com.google.android.apps.nbu.paisa.user"))
    }
}
