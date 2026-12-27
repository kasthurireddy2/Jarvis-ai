package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Echo
import com.kasthuri.jarvis.agent.Pilot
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
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talking over Jarvis, closing apps without a Clear all button, repeats and payments. */
class InterruptTest {

    @Test fun itsOwnVoiceIsIgnoredButTheUserIsHeard() {
        val saying = "Google Pay is asking you to unlock with your PIN. Please enter it yourself."
        assertTrue(Echo.isEcho("Google Pay is asking you to unlock", saying))
        assertTrue(Echo.isEcho("please enter it yourself", saying))
        assertFalse(Echo.isEcho("I have asked you to close everything", saying))
        assertFalse(Echo.isEcho("stop", "Pay 10 rupees in a few seconds."))
    }

    @Test fun nearlyTheSameReplyCountsAsTheSame() {
        assertTrue(
            Echo.sameMessage(
                "Google Pay is open but it's asking to unlock with your PIN. Please unlock it yourself.",
                "Google Pay is asking you to unlock with your PIN. Please enter it yourself.",
            )
        )
        assertFalse(Echo.sameMessage("Opening Maps.", "1 plus 1 equals 2."))
    }

    @Test fun commonAppsAreFoundByTheirOtherNames() {
        val apps = listOf(
            AppMatch.App("GPay", "com.google.android.apps.nbu.paisa.user"),
            AppMatch.App("Play Store", "com.android.vending"),
        )
        assertEquals("GPay", (AppMatch.find("Google pay", apps) as AppMatch.Result.Found).app.label)
        assertEquals("Play Store", (AppMatch.find("Google Play", apps) as AppMatch.Result.Found).app.label)
    }

    private open class FakePhone(var named: Int = 15) : PhoneControl {
        val done = mutableListOf<Move>()
        var cards = 0
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..named).map { Element(it, "button", "Item $it", "", 0, it * 60, 1000, it * 60 + 50, editable = false, toggle = false) }
            return Screen(1000, 2000, els, "App (app)", "app", keyboard = false, jpeg = null, takenAt = System.nanoTime())
        }
        override suspend fun perform(move: Move, screen: Screen) { done.add(move) }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun dismissRecentCards(selfPkg: String, max: Int): Int = cards
    }

    private class Scripted(private val script: (PlanRequest) -> List<Move>) : Planner {
        override val name = "script"
        val requests = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            script(request).forEach { onMove(it) }
        }
    }

    private fun session(phone: PhoneControl, planner: Planner, body: suspend (Pilot, List<String>, List<String>) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val said = mutableListOf<String>()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = {}, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, speak = { said.add(it) },
        )
        try {
            body(pilot, logs, said)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun waitUntil(test: () -> Boolean) {
        repeat(800) {
            if (test()) return
            delay(10)
        }
    }

    @Test fun closeEverythingSwipesCardsWhenThereIsNoButtonAndDidYouIsAnsweredAboutIt() {
        val phone = FakePhone().apply { cards = 4 }
        session(phone, Scripted { listOf(Move.Finish("x")) }) { pilot, logs, said ->
            pilot.onHeard("close everything", final = true)
            // Closing every app can't be undone, so it waits for a yes.
            waitUntil { logs.any { it.startsWith("Asking:") } }
            pilot.onHeard("yes", final = true)
            waitUntil { logs.any { it.startsWith("Done:") } }
            assertTrue(logs.contains("Done: Closed 4 apps"))
            assertEquals("Closed 4 apps.", said.last())
            pilot.onHeard("did you", final = true)
            delay(50)
            assertTrue(logs.contains("Answer: Yes. Closed 4 apps."))
        }
    }

    @Test fun theSameAppIsNotOpenedTwiceInARow() {
        val phone = FakePhone()
        val planner = Scripted { req ->
            if (req.history.isEmpty()) listOf(Move.Launch("Notes")) else listOf(Move.Launch("Notes"), Move.Reply("It's open."), Move.Finish("opened"))
        }
        session(phone, planner) { pilot, logs, _ ->
            pilot.onHeard("please bring up the notes thing for me", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf<Move>(Move.Launch("Notes")), phone.done)
        }
    }

    @Test fun theSameReplyIsSpokenOnce() {
        val phone = FakePhone()
        val planner = Scripted { listOf(Move.Reply("The app is locked. Please unlock it yourself."), Move.Finish("asked")) }
        session(phone, planner) { pilot, logs, said ->
            pilot.onHeard("what is on this screen right now", final = true)
            waitUntil { logs.count { it.startsWith("Done") } == 1 }
            delay(Pilot.AMEND_WINDOW_MS / 10)
            pilot.onHeard("okay try the login then", final = true)
            waitUntil { logs.count { it.startsWith("Done") } == 2 }
            assertEquals(1, said.count { it.startsWith("The app is locked") })
        }
    }

    @Test fun aHiddenScreenIsHandedBackInsteadOfWaitingInCircles() {
        val phone = FakePhone(named = 0)
        val planner = Scripted { listOf(Move.Pause(800)) }
        session(phone, planner) { pilot, logs, said ->
            pilot.onHeard("pay ten rupees to my friend Ravi", final = true)
            waitUntil { logs.any { it.startsWith("Your turn") } }
            assertTrue(logs.any { it.startsWith("Your turn: This screen is hidden from me") })
            assertTrue(said.any { it.startsWith("This screen is hidden from me") })
            assertTrue(phone.done.isEmpty())
        }
    }

    @Test fun waitingRoundsHandBackRatherThanGivingUp() {
        val phone = FakePhone()
        val planner = Scripted { listOf(Move.Pause(800)) }
        session(phone, planner) { pilot, logs, _ ->
            pilot.onHeard("pay ten rupees to my friend Ravi", final = true)
            waitUntil { logs.any { it.startsWith("Your turn") || it.startsWith("Gave up") } }
            assertTrue(logs.any { it.startsWith("Your turn: The screen isn't changing") })
        }
    }
}
