package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.ListenMode
import com.kasthuri.jarvis.agent.ListenMode.Mode
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The recognizer's other guesses reach the model, and the offline recognizer takes over without internet. */
class AlsoHeardTest {

    @Test fun noInternetSwitchesToOfflineOnlyWhenThePhoneHasIt() {
        assertEquals(Mode.OFFLINE, ListenMode.afterError(Mode.ONLINE, 2, offlineAvailable = true))
        assertEquals(Mode.OFFLINE, ListenMode.afterError(Mode.ONLINE, 11, offlineAvailable = true))
        assertNull(ListenMode.afterError(Mode.ONLINE, 2, offlineAvailable = false))
        assertNull(ListenMode.afterError(Mode.ONLINE, 7, offlineAvailable = true))
    }

    @Test fun aMissingLanguagePackGoesBackOnline() {
        assertEquals(Mode.ONLINE, ListenMode.afterError(Mode.OFFLINE, 13, offlineAvailable = true))
        assertTrue(ListenMode.packMissing(12))
        assertFalse(ListenMode.packMissing(2))
        assertNull(ListenMode.afterError(Mode.OFFLINE, 2, offlineAvailable = true))
    }

    @Test fun onlineIsTriedAgainAfterAMinute() {
        assertFalse(ListenMode.retryOnline(Mode.OFFLINE, 1_000, 30_000))
        assertTrue(ListenMode.retryOnline(Mode.OFFLINE, 1_000, 61_000))
        assertFalse(ListenMode.retryOnline(Mode.ONLINE, 1_000, 99_000))
    }

    @Test fun theBriefShowsOtherGuessesOnlyWhenThereAreSome() {
        val screen = Screen(1000, 2000, emptyList(), "", "", keyboard = false, jpeg = null, takenAt = 1L)
        val plain = Brief.user(PlanRequest("scroll update", false, emptyList(), screen))
        assertFalse(plain.contains("ALSO HEARD"))
        val withGuesses = Brief.user(PlanRequest("scroll update", false, emptyList(), screen, alsoHeard = listOf("scroll up", "scroll up date")))
        assertTrue(withGuesses.contains("ALSO HEARD: scroll up | scroll up date"))
    }

    @Test fun otherGuessesReachTheModel() = runBlocking {
        val (phone, requests, logs) = Triple(ListPhone(), mutableListOf<PlanRequest>(), mutableListOf<String>())
        val planner = scripted(requests)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pilot = Pilot(phone, planner, scope, {}, { logs.add(it) }, "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 })
        try {
            pilot.onHeard("scroll update mode", final = true, alsoHeard = listOf("scroll update mode", "scroll up more", "scroll up mode"))
            repeat(300) { if (logs.none { it.startsWith("Done") }) delay(10) }
            assertEquals(1, requests.size)
            assertEquals(listOf("scroll up more", "scroll up mode"), requests[0].alsoHeard)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun theQuickPathStillNeedsNoModel() = runBlocking {
        val (phone, requests, logs) = Triple(ListPhone(), mutableListOf<PlanRequest>(), mutableListOf<String>())
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pilot = Pilot(phone, scripted(requests), scope, {}, { logs.add(it) }, "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 })
        try {
            pilot.onHeard("open YouTube", final = true, alsoHeard = listOf("open you tube", "open YouTube music"))
            repeat(300) { if (phone.done.isEmpty()) delay(10) }
            assertTrue(requests.isEmpty())
            assertEquals(Move.Launch("YouTube"), phone.done.first())
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    private fun scripted(requests: MutableList<PlanRequest>) = object : Planner {
        override val name = "script"
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            onMove(Move.Reply("Scrolling up."))
            onMove(Move.Finish("scrolled"))
        }
    }

    private class ListPhone : PhoneControl {
        val done = mutableListOf<Move>()
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..15).map { Element(it, "text", "Line $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            return Screen(1000, 2000, els, "Notes", "com.example.notes", keyboard = false, jpeg = null, takenAt = System.nanoTime() + done.size)
        }
        override suspend fun perform(move: Move, screen: Screen) { done.add(move) }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun appNames(): List<String> = listOf("YouTube", "Calculator")
    }
}
