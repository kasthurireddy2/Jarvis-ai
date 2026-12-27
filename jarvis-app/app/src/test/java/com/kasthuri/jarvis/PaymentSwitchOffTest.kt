package com.kasthuri.jarvis

import android.app.ApplicationExitInfo
import com.kasthuri.jarvis.phone.PaymentPolicy
import com.kasthuri.jarvis.service.CrashGuard
import com.kasthuri.jarvis.service.KeepOn
import com.kasthuri.jarvis.service.OffReason
import com.kasthuri.jarvis.service.OffReason.Exit
import com.kasthuri.jarvis.service.OffReason.SelfOff
import com.kasthuri.jarvis.service.OffReason.SelfOffWhy
import com.kasthuri.jarvis.service.PaymentWatch
import com.kasthuri.jarvis.stt.ModelUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Jarvis's switch goes off for payment apps even when one is slow to answer, and after an error. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PaymentSwitchOffTest {
    private val names = mapOf("example.pay" to "Example Pay", "com.whatsapp" to "WhatsApp", "example.notes" to "Notes")
    private val policy = PaymentPolicy(setOf("example.pay", "com.whatsapp"), names = names)

    @Test fun aWindowTitledLikeAPaymentAppIsOne() {
        assertEquals("example.pay", policy.titled("Example Pay"))
        assertEquals("example.pay", policy.titled(" example pay "))
    }

    @Test fun otherTitlesAreNot() {
        for (title in listOf(null, "", "Notes", "How to use Example Pay", "Example", "WhatsApp")) assertNull(title, policy.titled(title))
        assertEquals("example.notes", PaymentPolicy(emptySet(), setOf("example.notes"), names).titled("Notes"))
        assertEquals("example.notes", PaymentPolicy(emptySet(), names = names).with("example.notes").titled("Notes"))
    }

    /** A payment app that is still starting answers late. Its title gives it away at once. */
    @Test fun theTitleIsReadWithoutWaitingForTheApp() {
        val answer = CountDownLatch(1)
        val found = LinkedBlockingQueue<String>()
        val slow = PaymentWatch.Window("Example Pay") { answer.await(); "example.pay" }
        val watch = PaymentWatch({ listOf(slow) }, { answer.await(); "example.pay" }, { policy }, found::add)
        assertEquals("example.pay", watch.named())
        watch.look()
        assertEquals("example.pay", found.poll(5, TimeUnit.SECONDS))
        answer.countDown()
        watch.stop()
    }

    @Test fun anAppWithoutATitleIsAskedWithoutHoldingUpTheCaller() {
        val answer = CountDownLatch(1)
        val found = LinkedBlockingQueue<String>()
        val window = PaymentWatch.Window(null) { answer.await(); "example.pay" }
        val watch = PaymentWatch({ listOf(window) }, { null }, { policy }, found::add)
        repeat(50) { watch.look() }
        assertTrue(found.isEmpty())
        answer.countDown()
        assertEquals("example.pay", found.poll(5, TimeUnit.SECONDS))
        watch.stop()
    }

    @Test fun otherAppsAreLeftAlone() {
        val found = LinkedBlockingQueue<String>()
        val clear = CountDownLatch(1)
        val windows = listOf(PaymentWatch.Window("WhatsApp") { "com.whatsapp" }, PaymentWatch.Window("Notes") { "example.notes" })
        val watch = PaymentWatch({ windows }, { "com.whatsapp" }, { policy }, found::add)
        watch.look { clear.countDown() }
        assertTrue(clear.await(5, TimeUnit.SECONDS))
        assertTrue(found.isEmpty())
        watch.stop()
    }

    private val on = 1_000_000L
    private fun broke(vararg exits: Exit, selfOff: Long = 0L, now: Long = on + 5_000) = OffReason.brokeJustNow(on, selfOff, now, exits.toList())

    @Test fun backAfterAnError() {
        assertTrue(broke(Exit(on + 3_000, ApplicationExitInfo.REASON_CRASH_NATIVE, null)))
        assertTrue(broke(Exit(on + 3_000, ApplicationExitInfo.REASON_ANR, null)))
        assertTrue(broke(Exit(on + 3_000, ApplicationExitInfo.REASON_SIGNALED, null, status = 11)))
    }

    @Test fun backAfterAnythingElseStaysOn() {
        assertFalse(broke())
        // The phone needed the memory, or updated Jarvis.
        assertFalse(broke(Exit(on + 3_000, ApplicationExitInfo.REASON_SIGNALED, null, status = 9)))
        assertFalse(broke(Exit(on + 3_000, ApplicationExitInfo.REASON_LOW_MEMORY, null)))
        assertFalse(broke(Exit(on + 3_000, ApplicationExitInfo.REASON_PACKAGE_UPDATED, null)))
        // An error from before the switch was last turned on, or long ago.
        assertFalse(broke(Exit(on - 1, ApplicationExitInfo.REASON_CRASH_NATIVE, null)))
        assertFalse(broke(Exit(on + 3_000, ApplicationExitInfo.REASON_CRASH_NATIVE, null), now = on + 600_000))
        // Jarvis already turned it off for this error, and the user turned it on again.
        assertFalse(broke(Exit(on + 3_001, ApplicationExitInfo.REASON_CRASH, null), selfOff = on + 3_000))
    }

    @Test fun anErrorIsExplained() {
        val r = OffReason.explain(on, SelfOff(on + 5, SelfOffWhy.ERROR, ""), 0L, emptyList())!!
        assertTrue(r.text.contains("Jarvis had an error"))
        assertTrue(r.todo.any { it.contains("Copy report") })
    }

    @Test fun theReportSaysWhenNothingRunsBehindTheSwitch() {
        fun line(running: Boolean) = KeepOn.report("1", "vivo", "V1", "16", 36, true, true, null, emptyList(), 0L, running = running).lines()[2]
        assertEquals("Accessibility switch: on", line(true))
        assertEquals("Accessibility switch: on, but Jarvis isn't running behind it", line(false))
    }

    @Test fun aCrashStillReachesAndroid() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        val seen = LinkedBlockingQueue<Throwable>()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e -> seen.add(e) }
            CrashGuard.install()
            CrashGuard.install()
            thread { error("made up") }.join()
            assertEquals("made up", seen.poll(5, TimeUnit.SECONDS)?.message)
            assertTrue(seen.isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test fun aModelIsNeverClosedWhileItWorks() {
        val use = ModelUse()
        val working = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val done = AtomicBoolean(false)
        val sentence = thread { use.using { working.countDown(); finish.await(); done.set(true) } }
        working.await()
        val closedAfterWork = LinkedBlockingQueue<Boolean>()
        val closing = thread { use.alone { closedAfterWork.add(done.get()) } }
        assertNull(closedAfterWork.poll(200, TimeUnit.MILLISECONDS))
        finish.countDown()
        assertEquals(true, closedAfterWork.poll(5, TimeUnit.SECONDS))
        sentence.join()
        closing.join()
    }

    @Test fun modelsStayOpenForANewerSession() {
        val use = ModelUse()
        use.hold()
        use.hold()
        assertFalse(use.letGo())
        assertTrue(use.letGo())
    }
}
