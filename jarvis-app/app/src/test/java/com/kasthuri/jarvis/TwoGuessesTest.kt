package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.SpeechLanguage
import com.kasthuri.jarvis.model.BackedUpPlanner
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.MoveCodec
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.PlannerException
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.stt.SpeechModels
import com.kasthuri.jarvis.stt.core.GeminiEar
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Both speech models' guesses reach Gemini and the brain as equals, and each language gets a listener that knows it. */
class TwoGuessesTest {

    private val english = "A Youtube Open, Ziva."
    private val telugu = "యూట్యూబ్ ఓపెన్ చేయవా"
    private val screen = Screen(1000, 2000, emptyList(), "Home", "home", keyboard = false, jpeg = null, takenAt = 1L)

    @Test fun geminiGetsBothGuessesAsEquals() {
        val both = GeminiEar.prompt(listOf(english, telugu), listOf("YouTube"), englishOnly = false)
        assertTrue(both.contains("Guess 1: \"$english\"") && both.contains("Guess 2: \"$telugu\""))
        assertTrue(both.contains("neither is more likely") && both.contains("Trust what you hear"))
        val one = GeminiEar.prompt(listOf("open settings"), emptyList(), englishOnly = true)
        assertTrue(one.contains("A weak on-device recognizer guessed: \"open settings\""))
        assertFalse(one.contains("Guess 1"))
    }

    @Test fun geminiSaysWhichGuessHasTheSameWords() {
        fun answer(json: String) = GeminiEar.parse(
            """{"candidates":[{"content":{"parts":[{"text":${org.json.JSONObject.quote(json)}}]}}]}""", 5,
        ) as GeminiEar.Result.Heard
        val heard = answer("""{"said":"YouTube open cheyava","same_as":2,"for_me":true}""")
        assertEquals(2, heard.sameAs)
        assertTrue(heard.forMe)
        assertEquals("an answer without it counts as none", 0, answer("""{"said":"x","for_me":true}""").sameAs)
    }

    @Test fun theBrainSeesBothGuessesOnlyWhenNeitherIsKnownToBeRight() {
        val two = Brief.user(PlanRequest("", false, emptyList(), screen, guesses = listOf(english, telugu)))
        assertTrue(two.contains("GOAL, HEARD TWO WAYS:\n1. $english\n2. $telugu (in Latin letters: "))
        assertTrue(two.contains("Neither is more likely"))
        val added = Brief.user(PlanRequest("play a song", false, emptyList(), screen, guesses = listOf(english, telugu)))
        assertTrue(added.contains("GOAL SO FAR:\nplay a song\nLATEST (corrects anything above), HEARD TWO WAYS:"))
        val normal = Brief.user(PlanRequest("open YouTube\nand play music", false, emptyList(), screen))
        assertFalse(normal.contains("TWO WAYS"))
        assertTrue(normal.contains("GOAL:\nopen YouTube\nand play music\nLATEST (corrects anything above): and play music"))
        assertEquals(Move.HeardAs(2), MoveCodec.decode("""{"do":"heard","guess":2}"""))
        assertNull(MoveCodec.decode("""{"do":"heard"}"""))
    }

    private class Counting(override val name: String, private val fail: String? = null) : Planner {
        var asked = 0
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            asked++
            fail?.let { throw PlannerException(it) }
            onMove(Move.Finish(name))
        }
    }

    /** An early plan never uses the backup (it may be the paid one) and never announces a switch. */
    @Test fun anEarlyPlanAsksTheMainModelOnly() = runBlocking {
        val main = Counting("main", "main: the free Google AI Studio limit is used up for now")
        val backup = Counting("backup")
        var switched = 0
        val planner = BackedUpPlanner(main, backup, onSwitch = { switched++ })
        val request = PlanRequest("x", false, emptyList(), screen)
        try {
            planner.draft(request) {}
            fail("should have failed")
        } catch (_: PlannerException) {
        }
        assertEquals(0, backup.asked)
        assertEquals(0, switched)
        // The real step still gets its backup, and is told once, as before.
        planner.plan(request) {}
        assertEquals(1, backup.asked)
        assertEquals(1, switched)
    }

    /** The on-device models know English and Telugu. Hindi, Tamil and Kannada were being heard by the English model. */
    @Test fun otherLanguagesStayWithThePhonesRecognizer() {
        for (other in listOf("hi-IN", "ta-IN", "kn-IN")) {
            assertNull(other, SpeechLanguage.forModels(other, "en"))
            assertTrue("$other needs no download", SpeechModels.wanted(other).isEmpty())
        }
        for (same in listOf("auto", "te-IN", "en-IN", "en-US")) assertEquals(same, SpeechLanguage.forModels(same, "hi"))
        assertEquals("the phone's own language, English", "en-IN", SpeechLanguage.forModels("", "en"))
        assertEquals("te-IN", SpeechLanguage.forModels("", "te"))
        assertNull("the phone's own language, Hindi", SpeechLanguage.forModels("", "hi"))
        assertEquals(2, SpeechModels.wanted("auto").size)
        assertEquals(1, SpeechModels.wanted("en-IN").size)
    }
}
