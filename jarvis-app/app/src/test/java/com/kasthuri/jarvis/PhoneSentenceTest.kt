package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.speech.PhoneSentence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's own recognizer, from the build 77 phone test (23 December, 21:47): "open Swiggy"
 * came out as "Open what?", because the recognizer ended the sentence without its final words
 * and the words it had shown were dropped. They are now kept.
 */
class PhoneSentenceTest {

    @Test fun noFinalWordsKeepsTheWordsAlreadyShown() {
        val s = PhoneSentence()
        s.partial("open")
        s.partial("open Swiggy")
        assertEquals("open Swiggy", s.finalText(""))
    }

    @Test fun finalWordsCutShortKeepTheWholeSentence() {
        val s = PhoneSentence()
        s.partial("open Swiggy")
        assertEquals("open Swiggy", s.finalText("open"))
    }

    @Test fun theRecognizersOwnFinalWordsWinOtherwise() {
        val s = PhoneSentence()
        s.partial("open swiggy")
        assertEquals("Open Swiggy", s.finalText("Open Swiggy"))
        assertEquals("open Swiggy and search biryani", s.finalText("open Swiggy and search biryani"))
        s.partial("open sweaty")
        assertEquals("open Swiggy", s.finalText("open Swiggy"))
    }

    @Test fun nothingHeardStaysNothing() {
        val s = PhoneSentence()
        assertEquals("", s.finalText(""))
        s.partial("open Swiggy")
        s.clear()
        assertEquals("", s.finalText(""))
    }

    @Test fun aSentenceStoppingOnOpenGetsTimeForTheAppName() {
        val s = PhoneSentence()
        assertEquals(PhoneSentence.UNFINISHED_GAP_MS, s.partial("open"))
        assertEquals(PhoneSentence.UNFINISHED_GAP_MS, s.partial("can you open the"))
        assertEquals(PhoneSentence.GAP_MS, s.partial("open Swiggy"))
    }

    private class Phone : PhoneControl {
        var front = "launcher"
        val done = mutableListOf<Move>()
        private var n = 0L
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..12).map { Element(it, "text", "$front item $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            return Screen(1000, 2000, els, front, front, keyboard = false, jpeg = null, takenAt = ++n)
        }
        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            if (move is Move.Launch) front = move.app.lowercase()
        }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("Swiggy", "in.swiggy.android"), AppMatch.App("Camera", "camera"))
    }

    private class NoAi : Planner {
        override val name = "none"
        val requests = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            onMove(Move.Reply("Open what? Tell me which app or thing you mean."))
            onMove(Move.Finish("asked"))
        }
    }

    /** The whole path: the recognizer shows "open Swiggy", then ends with no final words. Swiggy opens, with no AI. */
    @Test fun openSwiggyReplayOpensSwiggy() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val phone = Phone()
        val planner = NoAi()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = {}, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, speak = {},
        )
        try {
            val s = PhoneSentence()
            for (words in listOf("open", "open Swiggy")) {
                s.partial(words)
                pilot.onHeard(words, final = false)
            }
            pilot.onHeard(s.finalText(""), final = true)
            var waited = 0
            while (waited < 400 && logs.none { it.startsWith("Done") || it.startsWith("Gave up") }) {
                delay(10)
                waited++
            }
            val launched = phone.done.filterIsInstance<Move.Launch>()
            assertEquals(logs.joinToString("\n"), listOf("swiggy"), launched.map { it.app.lowercase() })
            assertTrue("the AI wasn't asked", planner.requests.isEmpty())
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }
}
