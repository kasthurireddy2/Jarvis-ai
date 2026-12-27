package com.kasthuri.jarvis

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
import org.junit.Assert.assertTrue
import org.junit.Test

/** Interruptions, stuck taps, earlier tasks and the quick path, run through the real agent loop. */
class ListenTest {

    /** A screen of numbered buttons. Taps are recorded; when [changes] is false the screen never changes. */
    private class ButtonPhone(private val changes: Boolean = true) : PhoneControl {
        val tapped = mutableListOf<Int>()
        val other = mutableListOf<Move>()
        private var shots = 0L

        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..60).map { i ->
                Element(i, "button", "Button $i", "", 0, i * 30, 1000, i * 30 + 28, editable = false, toggle = false)
            }
            val label = if (changes) "Buttons ${tapped.size + other.size}" else "Buttons"
            val withTitle = els + Element(61, "text", label, "", 0, 0, 1000, 20, editable = false, toggle = false)
            return Screen(1000, 2000, withTitle, "Buttons (buttons)", "buttons", keyboard = false, jpeg = null, takenAt = ++shots)
        }

        override suspend fun perform(move: Move, screen: Screen) {
            if (move is Move.Tap) tapped.add(move.id) else other.add(move)
        }

        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun appNames(): List<String> = listOf("YouTube", "Calculator")
    }

    /** Streams [script]'s moves with [gapMs] between them, like a model that is still writing. */
    private class SlowPlanner(private val gapMs: Long = 0, private val script: (PlanRequest) -> List<Move>) : Planner {
        override val name = "slow"
        val requests = mutableListOf<PlanRequest>()

        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            for (m in script(request)) {
                if (gapMs > 0) delay(gapMs)
                onMove(m)
            }
        }
    }

    private class Clock(var ms: Long = 1_000_000L)

    private fun session(
        phone: PhoneControl,
        planner: Planner,
        clock: Clock? = null,
        body: suspend (Pilot, List<String>) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = {}, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis",
            clock = { clock?.ms ?: (System.nanoTime() / 1_000_000) },
        )
        try {
            body(pilot, logs)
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

    private val fiveTaps = listOf(Move.Tap(1), Move.Tap(2), Move.Tap(3), Move.Tap(4), Move.Tap(5), Move.Finish("tapped"))

    @Test fun aCorrectionStopsTheNextTapsAtOnce() {
        val phone = ButtonPhone()
        val planner = SlowPlanner(gapMs = 80) { req ->
            if (req.goal.lines().size > 1) listOf(Move.Home, Move.Finish("went home")) else fiveTaps
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("tap the first five buttons", final = true)
            waitUntil { phone.tapped.size == 1 }
            pilot.onVoice()
            pilot.onHeard("not those", final = false)
            delay(400)
            assertEquals(listOf(1), phone.tapped)
            pilot.onHeard("not those go home", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf(1), phone.tapped)
            assertEquals(listOf<Move>(Move.Home), phone.other)
            assertTrue(Brief.user(planner.requests.last()).contains("LATEST (corrects anything above): not those go home"))
        }
    }

    @Test fun fillerWhileWorkingDoesntPauseIt() {
        val phone = ButtonPhone()
        val planner = SlowPlanner(gapMs = 80) { fiveTaps }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("tap the first five buttons", final = true)
            waitUntil { phone.tapped.size == 1 }
            pilot.onVoice()
            pilot.onHeard("uh okay", final = false)
            pilot.onHeard("uh okay", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf(1, 2, 3, 4, 5), phone.tapped)
            assertTrue(logs.none { it.contains("paused the work") })
        }
    }

    @Test fun noiseWithNoWordsLetsTheWorkGoOn() {
        val phone = ButtonPhone()
        val planner = SlowPlanner(gapMs = 80) { fiveTaps }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("tap the first five buttons", final = true)
            waitUntil { phone.tapped.size == 1 }
            pilot.onVoice()
            delay(Pilot.VOICE_GRACE_MS + 800)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf(1, 2, 3, 4, 5), phone.tapped)
        }
    }

    @Test fun waitHoldsTheWorkUntilGoOn() {
        val phone = ButtonPhone()
        val planner = SlowPlanner(gapMs = 80) { fiveTaps }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("tap the first five buttons", final = true)
            waitUntil { phone.tapped.size == 2 }
            pilot.onHeard("wait", final = false)
            pilot.onHeard("wait", final = true)
            delay(Pilot.VOICE_GRACE_MS + 500)
            assertEquals(listOf(1, 2), phone.tapped)
            pilot.onHeard("go on", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf(1, 2, 3, 4, 5), phone.tapped)
        }
    }

    @Test fun noStopsTheBatchAndTheNextSentenceFixesTheTask() {
        val phone = ButtonPhone()
        val planner = SlowPlanner(gapMs = 80) { req ->
            if (req.goal.lines().size > 1) listOf(Move.Tap(9), Move.Finish("tapped nine")) else fiveTaps
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("tap the first five buttons", final = true)
            waitUntil { phone.tapped.size == 1 }
            pilot.onHeard("no", final = true)
            delay(300)
            assertEquals(listOf(1), phone.tapped)
            pilot.onHeard("tap button nine instead", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(listOf(1, 9), phone.tapped)
            assertEquals("tap the first five buttons\ntap button nine instead", planner.requests.last().goal)
        }
    }

    @Test fun aTapThatDoesNothingIsNotRepeatedForever() {
        val phone = ButtonPhone(changes = false)
        val planner = SlowPlanner { listOf(Move.Tap(48)) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("tap button forty eight", final = true)
            waitUntil { logs.any { it.startsWith("Gave up") } }
            assertEquals(listOf(48), phone.tapped)
            assertTrue(logs.any { it.startsWith("Refused: tapping \"Button 48\" changed nothing before") })
            assertTrue(planner.requests.last().history.any { it.second.contains(Pilot.NOTHING_CHANGED) })
        }
    }

    @Test fun earlierTasksAreShownToTheModel() {
        val clock = Clock()
        val phone = ButtonPhone()
        val planner = SlowPlanner { req ->
            if (req.goal.startsWith("tap")) listOf(Move.Tap(3), Move.Finish("tapped three"))
            else listOf(Move.Back, Move.Finish("went back"))
        }
        session(phone, planner, clock) { pilot, logs ->
            pilot.onHeard("tap button three", final = true)
            waitUntil { logs.count { it.startsWith("Done") } == 1 }
            clock.ms += 12_000
            pilot.onHeard("undo what you did there", final = true)
            waitUntil { logs.count { it.startsWith("Done") } == 2 }
            val last = planner.requests.last()
            assertEquals("undo what you did there", last.goal)
            assertEquals(1, last.earlier.size)
            assertTrue(last.earlier[0], last.earlier[0].contains("tap button three") && last.earlier[0].contains("Tapped Button 3"))
            clock.ms += Pilot.EARLIER_KEEP_MS + 1
            pilot.onHeard("go back again please", final = true)
            waitUntil { logs.count { it.startsWith("Done") } == 3 }
            assertTrue(planner.requests.last().earlier.isEmpty())
        }
    }

    @Test fun openAndSearchRunWithoutTheModel() {
        val phone = ButtonPhone()
        val planner = SlowPlanner { listOf(Move.Finish("should not be asked")) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("open YouTube and search for cooking videos here", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertTrue(planner.requests.isEmpty())
            assertEquals(listOf<Move>(Move.Search("YouTube", "cooking videos here")), phone.other)
            pilot.onHeard("what did you search for", final = true)
            delay(50)
            assertTrue(logs.contains("Answer: I searched for \u201Ccooking videos here\u201D."))
            assertTrue(planner.requests.isEmpty())
        }
    }

    @Test fun anOpenAndSearchThatStartedEarlyStillTakesTheQuickPath() {
        val phone = ButtonPhone()
        val planner = SlowPlanner { req -> if (req.speaking) listOf(Move.Launch("YouTube")) else listOf(Move.Finish("should not be asked")) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("open YouTube and", final = false)
            waitUntil { phone.other.isNotEmpty() }
            pilot.onHeard("open YouTube and search for cats", final = false)
            pilot.onHeard("open YouTube and search for cats", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(Move.Search("YouTube", "cats"), phone.other.last())
            assertTrue(planner.requests.all { it.speaking })
        }
    }

    @Test fun aQuestionAboutTheWorkMakesNoMoves() {
        val phone = ButtonPhone()
        val planner = SlowPlanner { listOf(Move.Scroll(com.kasthuri.jarvis.model.Dir.DOWN), Move.Reply("I haven't searched yet."), Move.Finish("answered")) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("could you please tell me what exactly did you search for in that app just now", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertTrue(phone.other.isEmpty())
            assertTrue(planner.requests.single().askOnly)
            assertFalse(logs.any { it.startsWith("Plan:") && it.contains("scroll") && !logs.contains("Skipped: a question needs no moves") })
        }
    }

    @Test fun repliesAreCleanedBeforeTheyAreShown() {
        val phone = ButtonPhone()
        val planner = SlowPlanner { listOf(Move.Reply("Done \u2014 it's button 7."), Move.Finish("answered")) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("which button is the seventh one on screen", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertTrue(logs.contains("Answer: It's button 7."))
        }
    }
}
