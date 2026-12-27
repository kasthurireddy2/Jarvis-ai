package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.Guard
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.MoveCodec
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talking back, plans, and not going round in circles. */
class TalkTest {

    /** Two screens: a chat list with a search button, and a search screen with a back button. */
    private class TwoScreenPhone : PhoneControl {
        var onSearch = false
        val done = mutableListOf<Move>()
        private var shots = 0L

        override suspend fun capture(includeImage: Boolean): Screen {
            val els = if (onSearch) {
                listOf(
                    Element(1, "button", "Back", "", 0, 0, 100, 100, editable = false, toggle = false),
                    Element(2, "field", "Search name", "", 100, 0, 1000, 100, editable = true, toggle = false),
                ) + (3..14).map { Element(it, "text", "Result $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            } else {
                listOf(Element(1, "button", "Search", "", 900, 0, 1000, 100, editable = false, toggle = false)) +
                    (2..14).map { Element(it, "text", "Chat $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            }
            return Screen(1000, 2000, els, "Chats (chat.app)", "chat.app", keyboard = false, jpeg = null, takenAt = ++shots)
        }

        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            if (move is Move.Tap) onSearch = !onSearch
        }

        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun appNames(): List<String> = listOf("Chess", "Calculator", "Subway Runner")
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
        repeat(400) {
            if (test()) return
            delay(10)
        }
    }

    @Test fun goingRoundInCirclesStopsEarlyAndSaysSo() {
        val phone = TwoScreenPhone()
        val planner = Scripted { req ->
            if (req.screen.elements.first().name == "Search") listOf(Move.Tap(1)) else listOf(Move.Tap(2), Move.Type("Asha"), Move.Tap(1))
        }
        session(phone, planner) { pilot, logs, said ->
            pilot.onHeard("call my friend Asha now", final = true)
            waitUntil { logs.any { it.startsWith("Gave up") } }
            assertTrue(logs.contains("Gave up: I kept coming back to the same screen"))
            assertTrue(planner.requests.size <= 5)
            assertTrue(planner.requests.any { it.beenHere != null })
            assertTrue(Brief.user(planner.requests.first { it.beenHere != null }).contains("BEEN HERE:"))
            assertTrue(said.any { it.startsWith("I couldn't get that done") })
        }
    }

    @Test fun repliesAndPlansAreSpokenAndThePlanIsKept() {
        val phone = TwoScreenPhone()
        val planner = Scripted { req ->
            when {
                req.history.isEmpty() -> listOf(Move.Plan("I'll open the search and look for the name."), Move.Tap(1))
                else -> listOf(Move.Reply("I found the search box."), Move.Finish("found it"))
            }
        }
        session(phone, planner) { pilot, logs, said ->
            pilot.onHeard("find the search box in this app", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals("I'll open the search and look for the name.", planner.requests.last().plan)
            assertEquals(listOf("I'll open the search and look for the name.", "I found the search box."), said)
        }
    }

    @Test fun beQuietStopsTheVoiceAndTalkToMeBringsItBack() {
        val phone = TwoScreenPhone()
        val planner = Scripted { listOf(Move.Reply("It's sunny."), Move.Finish("answered")) }
        session(phone, planner) { pilot, logs, said ->
            pilot.onHeard("be quiet", final = true)
            assertFalse(pilot.talking)
            pilot.onHeard("tell me a fun fact about the sun", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf("Okay, I'll stay quiet."), said)
            pilot.onHeard("talk to me", final = true)
            assertTrue(pilot.talking)
            assertEquals("Okay, I'll talk.", said.last())
        }
    }

    @Test fun questionsAboutTheAppsGetTheWholeAppList() {
        val phone = TwoScreenPhone()
        val planner = Scripted { listOf(Move.Reply("You have Chess and Subway Runner."), Move.Finish("listed")) }
        session(phone, planner) { pilot, logs, _ ->
            pilot.onHeard("which games do I have on this phone", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf("Calculator", "Chess", "Subway Runner"), planner.requests.single().allApps)
            assertTrue(Brief.user(planner.requests.single()).contains("INSTALLED APPS: Calculator, Chess, Subway Runner"))
        }
        val other = Scripted { listOf(Move.Reply("Hello."), Move.Finish("said hello")) }
        session(TwoScreenPhone(), other) { pilot, logs, _ ->
            pilot.onHeard("say hello to me please", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertTrue(other.requests.single().allApps.isEmpty())
        }
    }

    @Test fun earlyStartsNoLongerPressBackOrHome() {
        val phone = TwoScreenPhone()
        val planner = Scripted { req -> if (req.speaking) listOf(Move.Back, Move.Home) else listOf(Move.Finish("ok")) }
        session(phone, planner) { pilot, _, _ ->
            pilot.onHeard("split the screen and search in Google Maps", final = false)
            waitUntil { planner.requests.isNotEmpty() }
            delay(100)
            assertTrue(phone.done.isEmpty())
        }
    }

    @Test fun startingACallGetsTheCountdown() {
        val screen = Screen(
            1000, 2000,
            listOf(Element(1, "button", "Voice call", "", 0, 0, 100, 100, editable = false, toggle = false)),
            "Chat (chat.app)", "chat.app", keyboard = false, jpeg = null, takenAt = 1L,
        )
        assertNotNull(Guard.check(Move.Tap(1), screen))
    }

    @Test fun voiceCommandsAndPlanMoves() {
        assertEquals(QuickCommand.QUIET, QuickCommand.match("stop talking"))
        assertEquals(QuickCommand.QUIET, QuickCommand.match("be quiet please"))
        assertEquals(QuickCommand.TALK, QuickCommand.match("talk to me"))
        assertNull(QuickCommand.match("talk to my friend Asha"))
        val plan = Move.Plan("I'll open the app.")
        assertEquals(plan, MoveCodec.decode(MoveCodec.encode(plan)))
    }
}
