package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.model.BackedUpPlanner
import com.kasthuri.jarvis.model.Brains
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Provider
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.stt.Repeats
import com.kasthuri.jarvis.stt.core.GeminiEar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** The Combined Test 14 session log, replayed: each test is one thing that went wrong there. */
class Test14ReplayTest {

    private val deepseek = "deepseek-v4.1-flash-1214"
    private val gpt = "gpt-6.1-terra"
    private val lite = "gemini-3.5-flash-lite"

    /** Test 14: saving a Google key made Flash-Lite the main brain. The user's own models think first. */
    @Test fun theUsersOwnModelsThinkFirst() {
        val both = Brains.pick("sk-or-test", "AQ.test", deepseek, gpt, lite)!!
        assertEquals(Brains.Brain(deepseek, Provider.OPENROUTER), both.main)
        assertEquals(Brains.Brain(gpt, Provider.OPENROUTER), both.backup)
        assertFalse("paid models never race", both.race)

        val noBackupSet = Brains.pick("sk-or-test", "AQ.test", deepseek, "", lite)!!
        assertEquals(Brains.Brain(deepseek, Provider.OPENROUTER), noBackupSet.main)
        assertEquals(Brains.Brain(lite, Provider.GEMINI), noBackupSet.backup)

        val googleOnly = Brains.pick("", "AQ.test", deepseek, gpt, lite)!!
        assertEquals(Brains.Brain(lite, Provider.GEMINI), googleOnly.main)
        assertNull(googleOnly.backup)

        val openRouterOnly = Brains.pick("sk-or-test", "", deepseek, gpt, lite)!!
        assertEquals(Brains.Brain(gpt, Provider.OPENROUTER), openRouterOnly.backup)

        assertNull(Brains.pick("", "", deepseek, gpt, lite))
    }

    private class Timed(override val name: String, private val waitMs: Long) : Planner {
        var asked = 0
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            asked++
            delay(waitMs)
            onMove(Move.Finish(name))
        }
    }

    private val anyRequest = PlanRequest("x", false, emptyList(), Screen(1000, 2000, emptyList(), "Home", "launcher", false, null, 1L))

    /** Test 14: every slow step was sent to both models, doubling the paid calls. Without racing, only one is asked. */
    @Test fun aSlowPaidStepIsNotSentTwice() = runBlocking {
        val main = Timed(deepseek, 1800)
        val backup = Timed(gpt, 10)
        val moves = mutableListOf<Move>()
        BackedUpPlanner(main, backup, race = false).plan(anyRequest) { moves.add(it) }
        assertEquals(listOf<Move>(Move.Finish(deepseek)), moves)
        assertEquals(0, backup.asked)
    }

    private fun heard(said: String) = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content",
        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", JSONObject().put("said", said).put("for_me", true).toString())))))).toString()

    /**
     * Test 14, 12:03: Gemini heard "open camera" right in 1.27 s, then three slow answers switched it
     * off for two minutes and the on-device model's guesses took over. A slow answer is now one slow
     * answer: the next sentence asks Gemini again. Only a used-up allowance rests it.
     */
    @Test fun aSlowAnswerDoesntSwitchGeminiOff() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(heard("open camera")))
        repeat(3) { server.enqueue(MockResponse().setBody(heard("late")).setHeadersDelay(3, TimeUnit.SECONDS)) }
        server.enqueue(MockResponse().setBody(heard("take a picture")))
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Resource has been exhausted (e.g. check quota)."}}"""))
        server.start()
        try {
            val ear = GeminiEar("AQ.test", url = server.url("/hear").toString(), timeoutMs = 600)
            val audio = FloatArray(8_000)
            assertEquals("open camera", (ear.hear(audio, emptyList(), emptyList(), true) as GeminiEar.Result.Heard).said)
            var networkFails = 0
            repeat(3) {
                val slow = ear.hear(audio, emptyList(), emptyList(), true) as GeminiEar.Result.Failed
                assertEquals(GeminiEar.Trouble.SLOW, slow.kind)
                if (slow.kind == GeminiEar.Trouble.NETWORK) networkFails++
                assertFalse("a slow answer never rests Gemini", GeminiEar.rests(slow.kind, networkFails))
            }
            assertEquals("take a picture", (ear.hear(audio, emptyList(), emptyList(), true) as GeminiEar.Result.Heard).said)
            val limit = ear.hear(audio, emptyList(), emptyList(), true) as GeminiEar.Result.Failed
            assertEquals(GeminiEar.Trouble.QUOTA, limit.kind)
            assertTrue(GeminiEar.rests(limit.kind, 0))
        } finally {
            server.shutdown()
        }
        assertFalse(GeminiEar.rests(GeminiEar.Trouble.NETWORK, 1))
        assertTrue(GeminiEar.rests(GeminiEar.Trouble.NETWORK, GeminiEar.NETWORK_FAILS_TO_REST))
    }

    /** Test 14: the overlay showed "Open camera. Open camera. Open camera." The phrase is kept once. */
    @Test fun aRepeatedPhraseIsShownOnce() {
        assertEquals("Open camera.", Repeats.collapse("Open camera. Open camera. Open camera."))
        assertEquals("open camera", Repeats.collapse("open camera open camera"))
        assertEquals("Search for biryani on Swiggy.", Repeats.collapse("Search for biryani on Swiggy. Search for biryani on Swiggy."))
        assertEquals("take a picture", Repeats.collapse("take a picture take a picture take a picture take a picture"))
        assertEquals("the", Repeats.collapse("the the the the the"))
        // People do say a word twice.
        assertEquals("no no stop", Repeats.collapse("no no stop"))
        assertEquals("very very spicy biryani", Repeats.collapse("very very spicy biryani"))
        assertEquals("open WhatsApp and send hi to mom", Repeats.collapse("open WhatsApp and send hi to mom"))
        assertEquals("", Repeats.collapse("  "))
    }

    /** A camera whose screen looks the same after the shutter. */
    private class Camera : PhoneControl {
        var presses = 0
        private var n = 0L
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = listOf(Element(17, "button", "", "", 420, 1600, 580, 1760, editable = false, toggle = false)) +
                (1..10).map { Element(it, "text", "Mode $it", "", it * 80, 1500, it * 80 + 70, 1550, editable = false, toggle = false) }
            return Screen(1000, 2000, els, "Camera", "camera", keyboard = false, jpeg = null, takenAt = ++n)
        }
        override suspend fun perform(move: Move, screen: Screen) {
            if (screen.targetOf(move)?.id == 17) presses++
        }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("Camera", "camera"))
    }

    /**
     * Test 14, 12:04: the photo was taken, but the camera looked the same afterwards, so Jarvis
     * said "I kept coming back to the same screen". Now it asks the model once whether the task is
     * done, and the model, seeing the shutter press worked, finishes.
     */
    @Test fun aScreenThatLooksTheSameAfterAWorkingStepIsCheckedForDone() = runBlocking {
        val phone = Camera()
        val requests = mutableListOf<PlanRequest>()
        val planner = object : Planner {
            override val name = "script"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                requests.add(request)
                onMove(if (request.doneCheck) Move.Finish("Took the photo") else Move.Tap(17))
            }
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = {}, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, speak = {},
        )
        try {
            pilot.onHeard("press the shutter button", final = true)
            repeat(400) { if (logs.any { it.startsWith("Done") || it.startsWith("Gave up") || it.contains("stopped") }) return@repeat; delay(10) }
            assertTrue(logs.joinToString("\n"), logs.any { it.startsWith("Done") })
            assertEquals("one press for one photo", 1, phone.presses)
            assertTrue(requests.any { it.doneCheck })
            assertTrue(Brief.extras(requests.first { it.doneCheck }).any { it.startsWith("DONE CHECK") })
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }
}
