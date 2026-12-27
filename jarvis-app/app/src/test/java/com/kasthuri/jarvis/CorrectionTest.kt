package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.Afterthought
import com.kasthuri.jarvis.agent.EarlyGate
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.Words
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.PlannerException
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.stt.SentenceDesk
import com.kasthuri.jarvis.stt.core.GeminiEar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** With Wake by name on, a correction of the task that has just ended needs no name. Everything else still does. */
class CorrectionTest {
    private val hi = "WhatsApp లో లతకి మెసేజ్ పంపు హాయ్ అని చెప్పి"

    private class Phone : PhoneControl {
        val done = mutableListOf<Move>()
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..6).map { Element(it, "button", "item $it ${done.size}", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            return Screen(1000, 2000, els, "WhatsApp (com.whatsapp)", "com.whatsapp", keyboard = false, jpeg = null, takenAt = System.nanoTime())
        }
        override suspend fun perform(move: Move, screen: Screen) { done.add(move) }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
    }

    private class Session(scope: CoroutineScope, name: String?, heard: List<GeminiEar.Result>, script: (PlanRequest) -> List<Move>) {
        val phone = Phone()
        val logs = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        val requests = mutableListOf<PlanRequest>()
        var playing = false
        var late = 0L
        /** How many recordings went to Gemini. */
        var sent = 0
        private val left = ArrayDeque(heard)
        private fun now() = System.nanoTime() / 1_000_000 + late
        val pilot = Pilot(
            phone, object : Planner {
                override val name = "brain"
                override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                    requests.add(request)
                    delay(40)
                    script(request).forEach { onMove(it) }
                }
            },
            scope, onStatus = {}, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis", clock = ::now, speak = { spoken.add(it) },
            gate = EarlyGate(false, clock = ::now), agentName = { name }, playing = { playing }, appNames = { listOf("WhatsApp", "YouTube", "Send Anywhere") },
        )
        val desk = SentenceDesk(
            hear = { _, _, _, _ -> sent++; left.removeFirst() },
            background = { work -> scope.launch { delay(60); work() } },
            main = { it() }, clock = ::now, apps = { listOf("YouTube", "WhatsApp") }, muted = { false },
            soundsLikeMe = { _, _ -> false }, ownVoice = { _, _ -> false },
            onWaiting = { id, lines, may -> pilot.onGuess(id, lines, may) }, onUnheard = { pilot.onUnheard(it) },
            onFinal = { text, others, ear -> pilot.onHeard(text, final = true, alsoHeard = others, ear = ear) },
            onNote = { logs.add(it) }, question = { pilot.question }, justMyName = pilot::justMyName,
            heeds = pilot::heeds, unaddressed = pilot::unaddressed, aboutTheTask = pilot::aboutTheTask,
        )

        fun say(english: String, telugu: String = "", whole: Boolean = true) =
            desk.sentence(FloatArray(16_000), english.ifBlank { telugu }, telugu, english, telugu, whole = whole)
        fun logged(part: String) = logs.any { part in it }
        suspend fun until(test: () -> Boolean) { repeat(400) { if (!test()) delay(5) } }
        /** What was asked of the brain since the first task ended. */
        fun since() = requests.filter { it.afterthought }
    }

    private fun heard(said: String, forMe: Boolean = true) = GeminiEar.Result.Heard(said, forMe, 60)

    /** A session whose task [first] has just ended; [then] is the brain's answer to what comes after it. */
    private fun after(
        vararg heard: GeminiEar.Result, first: String = hi, name: String? = "Bob",
        then: (PlanRequest) -> List<Move> = { if (it.afterthought) listOf(Move.Tap(2)) else listOf(Move.Finish("done")) },
        body: suspend Session.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        var over = false
        val s = Session(scope, name, heard.toList()) { if (over) then(it) else listOf(Move.Tap(1), Move.Finish("done")) }
        try {
            s.pilot.onTyped(first)
            s.until { s.logged("Done") }
            assertTrue(s.logs.toString(), s.logged("Done"))
            delay(30)
            over = true
            s.phone.done.clear()
            s.body()
        } finally {
            s.pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun theLogsCorrectionIsTakenWithoutTheName() = after(heard("ఇలాగా అది ఇంగ్లీష్ లో పంపు")) {
        say("You like adding this to a bamboo?", "ఇలాగా అది ఇంగ్ెస్ట్ లో పంపు")
        until { phone.done.isNotEmpty() }
        assertEquals(logs.toString(), listOf<Move>(Move.Tap(2)), phone.done)
        assertTrue(since().first().goal.contains(hi))
        assertTrue(Brief.extras(since().first()).any { it.startsWith("AFTERTHOUGHT") })
    }

    @Test fun ordinaryTalkRightAfterATaskStaysOnThePhone() = after {
        for ((en, te) in listOf(
            "so what are we having for dinner tonight" to "", "" to "చేసుకోవచ్చు మనం", "" to "రేపు ఎక్కడికి వెళ్దాం మనం",
            "follow me on WhatsApp for more videos" to "", "with that you have to do it for them" to "",
        )) say(en, te)
        delay(200)
        assertEquals(0, sent)
        assertTrue(since().isEmpty() && phone.done.isEmpty())
    }

    @Test fun aReelOnThePhoneIsNeverACorrection() = after {
        playing = true
        say("", "ఆ మెసేజ్ పంపు")
        playing = false
        // Nor a piece of talk that goes on without a stop.
        say("", "ఆ మెసేజ్ పంపు", whole = false)
        delay(150)
        assertEquals(0, sent)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun talkThatSharesAWordMustAlsoBeMeantForIt() = after(heard("he will message పంపు tomorrow", forMe = false), heard("మనం రేపు వెళ్దాం"), GeminiEar.Result.Failed("no answer", GeminiEar.Trouble.SLOW)) {
        repeat(3) {
            say("", "వాడు రేపు మెసేజ్ పంపుతాడు")
            // While that is being checked, no other talk slips in.
            say("we can do that later", "")
            delay(150)
        }
        assertEquals(3, sent)
        assertTrue(logs.toString(), since().isEmpty() && phone.done.isEmpty())
    }

    @Test fun whatTheBrainCantTieToTheTaskChangesNothing() {
        val nothing = listOf<(PlanRequest) -> List<Move>>(
            { listOf(Move.Finish("")) }, { listOf(Move.Reply("What should I send?")) }, { throw PlannerException("no internet") },
        )
        for (then in nothing) after(heard("మెసేజ్ పంపు అన్నాడు"), then = then) {
            val before = spoken.size
            say("", "మెసేజ్ పంపు అన్నాడు")
            until { logged("Ignored: ") }
            // Until the brain has settled it, other talk still needs the name.
            assertFalse(pilot.heeds(listOf("we can do that later")))
            delay(100)
            assertTrue(logs.toString(), phone.done.isEmpty() && spoken.size == before)
        }
    }

    @Test fun talkIsNotHeededWhileACorrectionIsUnsure() = after(heard("మెసేజ్ పంపు అన్నాడు")) {
        say("", "మెసేజ్ పంపు అన్నాడు")
        until { requests.any { it.afterthought } }
        assertFalse(pilot.heeds(listOf("we can do that later")))
        assertTrue(pilot.heeds(listOf("stop")))
    }

    @Test fun aLittleLaterItNeedsTheNameAgain() = after {
        late = Pilot.AFTERTHOUGHT_MS + 1_000
        say("", "అది ఇంగ్లీష్ లో పంపు")
        delay(150)
        assertEquals(0, sent)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun talkThatWasIgnoredDoesNotKeepTheWindowOpen() = after(heard("మెసేజ్ పంపు అన్నాడు"), then = { listOf(Move.Finish("")) }) {
        late = Pilot.AFTERTHOUGHT_MS - 2_000
        say("", "మెసేజ్ పంపు అన్నాడు")
        until { logged("Ignored: ") }
        delay(50)
        late += 3_000
        say("", "అది ఇంగ్లీష్ లో పంపు")
        delay(100)
        assertEquals(1, sent)
    }

    @Test fun withoutANameNothingChanges() = after(heard("అది ఇంగ్లీష్ లో పంపు"), name = null) {
        assertFalse(pilot.aboutTheTask(listOf("అది ఇంగ్లీష్ లో పంపు"), true))
        say("", "అది ఇంగ్లీష్ లో పంపు")
        until { requests.size > 1 }
        assertTrue(since().isEmpty())
    }

    // ---- the words alone ----

    @Test fun correctionsShareAWordWithTheirTask() {
        for ((task, said) in listOf(
            "send hi to Latha on WhatsApp" to "send it in English", "send hi to Latha on WhatsApp" to "no send it to Asha",
            "send hi to Latha on WhatsApp" to "not Latha, Asha", hi to "ఇంగ్లీష్ లో పంపించు", hi to "మెసేజ్ మళ్ళీ పంపు",
            "find coffee shops near me" to "coffee shops in Guntur", "search for biryani on Swiggy" to "I meant mutton biryani",
            "play Telugu songs on YouTube" to "play old songs", "set an alarm for six" to "make the alarm seven",
        )) assertTrue("$task / $said", Afterthought.about(task, listOf(said), listOf("WhatsApp", "YouTube", "Swiggy")))
    }

    @Test fun fewLinesOfTalkShareAWordWithATask() {
        val tasks = listOf(
            "send hi to Latha on WhatsApp", hi, "find coffee shops near me", "search for biryani on Swiggy", "play Telugu songs on YouTube",
            "set an alarm for six", "tell Asha that I will be late today", "open YouTube", "యూట్యూబ్ లో పాత పాటలు పెట్టు", "take me to the railway station",
        )
        val talk = javaClass.getResource("/talk/lines.txt")!!.readText().lines().filter { it.isNotBlank() }
        var hits = 0
        for (task in tasks) for (line in talk) if (Words.of(line).size <= Pilot.AFTERTHOUGHT_WORDS && Afterthought.about(task, listOf(line), listOf("WhatsApp", "YouTube", "Swiggy"))) {
            hits++
            println("SHARES $task / $line")
        }
        println("SHARES total $hits of ${tasks.size * talk.size}")
        assertTrue("$hits", hits <= tasks.size * talk.size / 50)
    }
}
