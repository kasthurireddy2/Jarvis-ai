package com.kasthuri.jarvis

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

/** Runs the real agent loop against a pretend phone and a scripted model. */
class PilotTest {

    /** A calculator whose display appears above the keys once a key is pressed, so every key gets a new id. */
    private class CalculatorPhone : PhoneControl {
        var display = ""
        val pressed = mutableListOf<String>()
        val other = mutableListOf<Move>()
        private var shots = 0L
        private val keys = listOf("7", "8", "9", "4", "5", "6", "1", "2", "3", "0", "+", "=")

        override suspend fun capture(includeImage: Boolean): Screen {
            val els = mutableListOf<Element>()
            if (display.isNotEmpty()) els.add(Element(1, "text", display, "", 0, 100, 1000, 300, editable = false, toggle = false))
            keys.forEachIndexed { i, k ->
                val left = (i % 3) * 333
                val top = 800 + (i / 3) * 250
                els.add(Element(els.size + 1, "button", k, "", left, top, left + 333, top + 250, editable = false, toggle = false))
            }
            return Screen(1000, 2000, els, "Calculator (calc)", "calc", keyboard = false, jpeg = null, takenAt = ++shots)
        }

        override suspend fun perform(move: Move, screen: Screen) {
            if (move !is Move.Tap) {
                other.add(move)
                return
            }
            val key = screen.element(move.id)?.name ?: error("no element ${move.id}")
            pressed.add(key)
            display = if (key == "=") display.split("+").sumOf { it.toInt() }.toString() else display + key
        }

        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
    }

    /** Answers each round with [script], which sees the request. */
    private class ScriptedPlanner(private val script: (PlanRequest) -> List<Move>) : Planner {
        override val name = "script"
        val requests = mutableListOf<PlanRequest>()

        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            script(request).forEach { onMove(it) }
        }
    }

    private fun idOf(screen: Screen, name: String) = screen.elements.first { it.name == name && it.role == "button" }.id

    private fun session(phone: PhoneControl, planner: Planner, body: suspend (Pilot, List<String>) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = {}, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 },
        )
        try {
            body(pilot, logs)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun waitUntil(test: () -> Boolean) {
        repeat(300) {
            if (test()) return
            delay(10)
        }
    }

    @Test fun aWholeSumRunsInOneBatchAndTheResultIsRead() {
        val phone = CalculatorPhone()
        val planner = ScriptedPlanner { req ->
            val shown = req.screen.elements.firstOrNull { it.role == "text" }?.name
            if (shown == "180") listOf(Move.Reply("120 + 60 is 180"), Move.Finish("Calculated"))
            else "120+60=".map { Move.Tap(idOf(req.screen, it.toString())) }
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("check what is 120 + 60", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf("1", "2", "0", "+", "6", "0", "="), phone.pressed)
            assertEquals(2, planner.requests.size)
            assertTrue(logs.contains("Done: 120 + 60 is 180"))
        }
    }

    @Test fun aCutOffSentenceWaitsForTheRest() {
        val phone = CalculatorPhone()
        val planner = ScriptedPlanner { req ->
            if (req.speaking) listOf(Move.Reply("Which app?"), Move.Finish("asked"))
            else listOf(Move.Launch("YouTube"), Move.Finish("Opened YouTube"))
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("I just wanted to open the", final = true)
            waitUntil { planner.requests.isNotEmpty() }
            delay(50)
            pilot.onHeard("YouTube", final = false)
            pilot.onHeard("YouTube", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf<Move>(Move.Launch("YouTube")), phone.other)
            assertFalse(logs.any { it.startsWith("Answer:") })
            assertEquals("I just wanted to open the YouTube", planner.requests.last().goal)
            assertFalse(planner.requests.last().speaking)
        }
    }

    @Test fun aHeldSentenceGoesAheadAfterSilence() {
        val phone = CalculatorPhone()
        val planner = ScriptedPlanner { req ->
            if (req.speaking) emptyList() else listOf(Move.Reply("Which app should I open?"), Move.Finish("asked"))
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("open the", final = true)
            delay(Pilot.LINGER_MS + 300)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertTrue(logs.contains("Done: Which app should I open?"))
            assertFalse(planner.requests.last().speaking)
        }
    }

    @Test fun statusQuestionsDontGoToTheModel() {
        val phone = CalculatorPhone()
        val planner = ScriptedPlanner { listOf(Move.Launch("Uber")) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("did you book", final = true)
            delay(50)
            assertTrue(planner.requests.isEmpty())
            assertTrue(phone.other.isEmpty())
            assertTrue(logs.contains("Answer: I haven't done anything yet. Tell me what you'd like."))
        }
    }

    @Test fun longPausesFromTheModelAreCut() {
        val phone = CalculatorPhone()
        val planner = ScriptedPlanner { listOf(Move.Pause(5000), Move.Home, Move.Pause(5000), Move.Finish("home")) }
        session(phone, planner) { pilot, logs ->
            val started = System.nanoTime()
            pilot.onHeard("go to the home screen now please and wait", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            val tookMs = (System.nanoTime() - started) / 1_000_000
            assertTrue("took $tookMs ms", tookMs < Pilot.FIRST_PAUSE_MS + Pilot.MAX_PAUSE_MS + 1500)
            assertEquals(listOf<Move>(Move.Home), phone.other)
        }
    }
}
