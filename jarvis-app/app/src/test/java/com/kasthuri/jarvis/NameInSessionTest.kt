package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentName
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.EarlyGate
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.RecentsScreen
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Dir
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.stt.SentenceDesk
import com.kasthuri.jarvis.stt.core.GeminiEar
import com.kasthuri.jarvis.toy.Mood
import com.kasthuri.jarvis.toy.MoodWatch
import com.kasthuri.jarvis.wake.WakeRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The session of Dec 25, 11:51 to 11:52, on build 97. The user had named the agent, but once a session
 * ran it didn't know the name: it searched YouTube and Messages for it. The same log has "open YouTube"
 * answered with a question, and a Clear all button that wasn't recognised.
 */
class NameInSessionTest {

    private class Phone : PhoneControl {
        val done = mutableListOf<Move>()
        var front = "home"
        var recents: List<String> = emptyList()
        var swiped = 0
        private fun el(i: Int, name: String) =
            Element(i, "button", name, "", 0, i * 100, 1000, i * 100 + 90, editable = false, toggle = false)
        override suspend fun capture(includeImage: Boolean): Screen {
            val names = if (front == "recents") recents else (1..6).map { "$front item $it" }
            return Screen(1000, 2000, names.mapIndexed { i, n -> el(i + 1, n) }, front, front, keyboard = false, jpeg = null, takenAt = System.nanoTime())
        }
        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            if (move is Move.Launch) front = move.app.lowercase()
            if (move is Move.Search) front = move.app.lowercase() + " results"
            if (move == Move.Recents) front = "recents"
            if (move == Move.Home) front = "home"
        }
        override suspend fun dismissRecentCards(selfPkg: String, max: Int): Int = max.also { swiped = it }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() =
            listOf("YouTube", "Messages", "Camera", "Swiggy").map { AppMatch.App(it, it.lowercase()) }
    }

    private class Brain(private val script: (PlanRequest) -> List<Move>) : Planner {
        override val name = "brain"
        val requests = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            delay(20)
            script(request).forEach { onMove(it) }
        }
    }

    private class Session(val phone: Phone, val brain: Brain, scope: CoroutineScope, name: String?, user: String?, heard: List<String?>) {
        val logs = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        /** What the Ultron orb on the screen feels. */
        val moods = mutableListOf<Mood>()
        private val watch = MoodWatch()
        var asked = 0
        private val left = ArrayDeque(heard)
        val pilot = Pilot(
            phone, brain, scope, onStatus = { moods.add(watch.of(it)) }, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis",
            clock = { System.nanoTime() / 1_000_000 }, speak = { spoken.add(it) },
            gate = EarlyGate(false, clock = { System.nanoTime() / 1_000_000 }),
            agentName = { name }, userName = { user },
        )
        val desk = SentenceDesk(
            hear = { _, _, _, _ ->
                asked++
                left.removeFirst()?.let { GeminiEar.Result.Heard(it, true, 60) }
                    ?: GeminiEar.Result.Failed("no answer", GeminiEar.Trouble.SLOW)
            },
            background = { work -> scope.launch { delay(60); work() } },
            main = { it() },
            clock = { System.nanoTime() / 1_000_000 },
            apps = { listOf("YouTube", "Messages") },
            muted = { false },
            soundsLikeMe = { _, _ -> false },
            ownVoice = { _, _ -> false },
            onWaiting = { id, lines, may -> pilot.onGuess(id, lines, may) },
            onUnheard = { pilot.onUnheard(it) },
            onFinal = { text, others, ear -> pilot.onHeard(text, final = true, alsoHeard = others, ear = ear) },
            onNote = { logs.add(it) },
            question = { pilot.question },
            justMyName = pilot::justMyName,
            heeds = pilot::heeds,
            unaddressed = pilot::unaddressed,
        )

        fun say(english: String, telugu: String, sound: Boolean = false) =
            desk.sentence(FloatArray(16_000), english, telugu, english, telugu, named = sound)
        fun logged(part: String) = logs.any { part in it }
    }

    /** [heard]: what Gemini makes of each sentence that reaches it; null when it doesn't answer. */
    private fun session(
        vararg heard: String?, name: String? = "Bob", user: String? = null,
        brain: Brain = Brain { listOf(Move.Reply("ok"), Move.Finish("ok")) }, body: suspend Session.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val s = Session(Phone(), brain, scope, name, user, heard.toList())
        try {
            s.body()
        } finally {
            s.pilot.shutdown()
            scope.cancel()
        }
    }

    /** Up to ten seconds, for a busy machine: the app itself waits about two for the rest of a short sentence. */
    private suspend fun until(test: () -> Boolean) {
        repeat(2000) {
            if (test()) return
            delay(5)
        }
    }

    // ---- 11:51:19, 11:52:17, 11:52:21: the name alone ----

    @Test fun theNameAloneIsAnsweredAtOnceAndNeverSearchedFor() = session {
        say("Bob,", "బాాల్")
        assertEquals("answered in the same moment", listOf("Yes?"), spoken)
        say("Bob,", "బాగ్")
        say("Hey, Bob,", "ఏ బాబ")
        delay(120)
        assertEquals(listOf("Yes?", "Yes?", "Yes?"), spoken)
        assertTrue("no plan, no search", brain.requests.isEmpty() && phone.done.isEmpty())
        assertEquals("Gemini isn't needed for it", 0, asked)
    }

    @Test fun itAnswersWithTheUsersNameAndInTelugu() = session(user = "Asha", name = "Chintu") {
        say("Chintoo.", "చింటూ")
        assertEquals(listOf("Yes, Asha?"), spoken)
        pilot.onHeard("ఏ చింటు", final = true)
        assertEquals("చెప్పండి, Asha", spoken.last())
    }

    @Test fun withoutANameNothingChanges() = session("Bob", name = null) {
        say("Bob,", "బాాల్")
        until { brain.requests.any { it.goal == "Bob" } }
        assertEquals("Bob", brain.requests.last().goal)
        assertNull(brain.requests.first().agentName)
    }

    @Test fun theNameDoesNotDisturbARunningTask() {
        var go = false
        val brain = Brain { req -> if (go) listOf(Move.Finish("done")) else if (req.history.isEmpty()) listOf(Move.Tap(1)) else listOf(Move.Scroll(Dir.DOWN)) }
        session("Bob, find a good biryani place", brain = brain) {
            say("Bob, find a good biryani place", "ఫైండ్ ఏ గుడ్ బిర్యానీ ప్లేస్")
            until { brain.requests.size > 1 }
            val goal = brain.requests.last().goal
            say("Bob,", "బాబ్")
            assertTrue("Yes?" in spoken)
            go = true
            until { logged("Done") }
            assertTrue("the task keeps its goal", brain.requests.last().goal == goal && brain.requests.none { "Bob" in it.goal })
        }
    }

    // ---- the name and a command ----

    @Test fun theNameBeforeACommandIsLeftOut() = session {
        say("Bob, open YouTube.", "బాబ్ ఓపెన్ యూట్యూబ్")
        until { logged("Done") }
        assertEquals(listOf<Move>(Move.Launch("YouTube")), phone.done)
        assertTrue("without the brain, as when said without the name", brain.requests.isEmpty())
        assertEquals("and as quick: Gemini isn't waited for", 0, asked)
    }

    @Test fun theBrainGetsTheRequestWithoutTheNameAndKnowsItsName() {
        val brain = Brain { req -> (if (req.guesses.size > 1) listOf(Move.HeardAs(1)) else emptyList()) + listOf(Move.Reply("It's raining."), Move.Finish("told")) }
        session("Bob, is it raining outside?", brain = brain) {
            say("Bob is it raining outside", "బాబ్ ఇస్ ఇట్ రైనింగ్ ఔట్సైడ్")
            until { logged("Done") }
            assertEquals("planned once, while Gemini listened", 1, brain.requests.size)
            assertEquals("Bob", brain.requests.last().agentName)
            assertEquals(listOf("It's raining."), spoken.filter { it.startsWith("It") })
        }
    }

    @Test fun instantCommandsWorkWithTheName() = session {
        say("Bob, go back", "బాబ్ గో బ్యాక్")
        until { phone.done.isNotEmpty() }
        assertEquals(listOf<Move>(Move.Back), phone.done)
    }

    // ---- the name starts something new, 12:01 and 12:02 ----

    private val busy = Brain { req -> if (req.history.size > 40) listOf(Move.Finish("done")) else listOf(Move.Scroll(Dir.DOWN)) }

    @Test fun withoutItsNameNothingNewStarts() = session {
        say("Open YouTube", "ఓపెన్ యూట్యూబ్")
        say("What time is it?", "వాట్ టైం ఇస్ ఇట్")
        say("go back", "గో బ్యాక్")
        delay(150)
        assertTrue(phone.done.isEmpty() && brain.requests.isEmpty() && spoken.isEmpty())
        assertEquals("it never reaches Gemini", 0, asked)
        assertEquals(logs.toString(), 3, logs.count { "wasn't said" in it })
    }

    @Test fun withTheSettingOffNoNameIsNeeded() = session(name = null) {
        say("Open YouTube", "ఓపెన్ యూట్యూబ్")
        until { phone.done.isNotEmpty() }
        assertEquals(listOf<Move>(Move.Launch("YouTube")), phone.done)
    }

    @Test fun theSentenceAfterItsNameIsForIt() = session {
        say("Bob,", "బాబ్")
        say("open YouTube", "ఓపెన్ యూట్యూబ్")
        until { logged("Done") }
        assertEquals(listOf<Move>(Move.Launch("YouTube")), phone.done)
        say("open Camera", "ఓపెన్ కెమెరా")
        delay(100)
        assertEquals("one sentence, not all that follow", 1, phone.done.size)
    }

    @Test fun aNameWrittenDownWrongIsHeardByItsSound() = session("is it raining outside") {
        say("Pop, is it raining outside", "పాప్ ఇస్ ఇట్ రైనింగ్", sound = true)
        until { brain.requests.isNotEmpty() }
        assertEquals(1, brain.requests.size)
    }

    @Test fun whileATaskRunsNothingNeedsTheName() = session("find a good biryani place", "no, a dosa place", brain = busy) {
        say("Bob find a good biryani place", "బాబ్ ఫైండ్ ఏ గుడ్ బిర్యానీ ప్లేస్", sound = true)
        until { brain.requests.size > 1 }
        say("no, a dosa place", "నో ఏ దోస ప్లేస్")
        until { brain.requests.any { "dosa" in it.goal } }
        assertTrue("a correction reaches the task", brain.requests.last().goal.endsWith("no, a dosa place"))
        say("stop", "స్టాప్")
        until { logged("Stopped") }
        val before = brain.requests.size
        say("open Camera", "ఓపెన్ కెమెరా")
        delay(100)
        assertEquals("once it's over, the name is needed again", before, brain.requests.size)
        assertFalse(Move.Launch("Camera") in phone.done)
    }

    @Test fun aSentenceStillBeingCheckedIsTakenBackWithoutTheName() = session("Bob, message Ravi", brain = busy) {
        say("Bob, message Ravi", "బాబ్ మెసేజ్ రవి")
        say("stop", "స్టాప్")
        delay(150)
        assertTrue(logs.toString(), logged("Dropped"))
        assertTrue(phone.done.isEmpty())
    }

    @Test fun anAnswerToItsQuestionNeedsNoName() {
        val brain = Brain { req ->
            if ("\n" in req.goal) listOf(Move.Reply("Playing it."), Move.Finish("ok")) else listOf(Move.Reply("Which song?"), Move.Finish("asked"))
        }
        session("Bob, play a song", "the one from yesterday", brain = brain) {
            say("Bob, play a song", "బాబ్ ప్లే ఏ సాంగ్")
            until { logged("Done") }
            delay(30)
            say("the one from yesterday", "ద వన్ ఫ్రం యెస్టర్డే")
            until { brain.requests.any { it.goal == "play a song\nthe one from yesterday" } }
            assertEquals("play a song\nthe one from yesterday", brain.requests.last().goal)
        }
    }

    @Test fun aYesNeedsNoNameAndClosingCanBeStopped() = session("Bob, close everything") {
        phone.recents = listOf("Albums", "task_description")
        say("Bob, close everything", "బాబ్ క్లోజ్ ఎవ్రీథింగ్")
        until { pilot.question != null }
        say("yes", "ఎస్")
        until { phone.swiped > 0 }
        assertTrue(phone.swiped > 0)
    }

    @Test fun halfASentenceWithoutTheNameStartsNothing() = session {
        pilot.onHeard("open YouTube and then", final = false)
        delay(100)
        assertTrue(brain.requests.isEmpty() && phone.done.isEmpty())
        assertTrue(pilot.missesName(listOf("open YouTube")))
        assertFalse(pilot.missesName(listOf("నన్ను", "Hey Bob open YouTube")))
    }

    @Test fun whatIsTypedNeverNeedsTheName() = session {
        pilot.onTyped("open YouTube")
        until { phone.done.isNotEmpty() }
        assertEquals(listOf<Move>(Move.Launch("YouTube")), phone.done)
    }

    // ---- a contact or a search with the same name ----

    @Test fun someoneElseWithTheSameNameStaysInTheRequest() {
        val bob = AgentName("Bob")
        for (line in listOf(
            "message Bob", "Message Bob on WhatsApp", "search for Bob", "call Bob", "Search for Bob on YouTube", "open Bob",
            "Send hi to Bob, then open YouTube", "Bob's number", "Bob sent me a photo, open it", "బాబ్‌కి మెసేజ్ పంపు", "Bob కి message పంపు",
            "Is Bob online", "What's your name?", "Your name is Bob.", "",
        )) {
            assertEquals(line, bob.without(line))
            assertFalse(line, bob.alone(line))
        }
    }

    @Test fun theNameAsTheAnswerToAQuestionIsAnAnswer() {
        val brain = Brain { req ->
            if ("\n" in req.goal) listOf(Move.Reply("Messaging Bob."), Move.Finish("ok")) else listOf(Move.Reply("Who should I message?"), Move.Finish("asked"))
        }
        session("Bob, send a message", "Bob", brain = brain) {
            say("Bob, send a message", "సెండ్ ఎ మెసేజ్")
            until { logged("Done") }
            delay(30)
            say("Bob,", "బాబ్")
            until { brain.requests.any { it.goal == "send a message\nBob" } }
            assertEquals("send a message\nBob", brain.requests.last().goal)
        }
    }

    // ---- any name, however it is written down ----

    @Test fun aNameIsKnownByItsSoundInEitherScript() {
        fun both(name: String, vararg heard: String) = heard.forEach { assertTrue("$name as $it", AgentName(name).alone(it)) }
        both("Bob", "Bob", "bob!", "Bob, Bob", "బాబ్", "బాబ", "Hey Bob", "Hello, Bob.", "హలో బాబ్", "Okay Bob please")
        both("Chintu", "Chintu", "Chintoo", "Chin too", "చింటు", "చింటూ", "Hi Chintu")
        both("చింటు", "Chintu", "చింటూ")
        both("Jarvis", "Jarvis", "జార్విస్")
        both("Nova", "Nova", "నోవా")
        both("Little Star", "Little Star", "Littlestar", "hey little star")
        fun not(name: String, vararg heard: String) = heard.forEach { assertFalse("$name as $it", AgentName(name).alone(it)) }
        not("Bob", "Ravi", "Bag", "stop", "yes", "బాగ్", "Go back", "బ్యాక్")
        not("Siri", "sorry", "సారీ", "Sara")
        not("Nova", "Neevu", "నీవు", "Navy")
        not("Home", "home")
    }

    @Test fun theCallIsTakenOffWhereverItStands() {
        val it = AgentName("Chintu")
        assertEquals("open YouTube", it.without("Chintu open YouTube"))
        assertEquals("message Ravi", it.without("Hey Chintu, message Ravi"))
        assertEquals("message Ravi", it.without("Chintoo. message Ravi"))
        assertEquals("యూట్యూబ్ ఓపెన్ చెయ్", it.without("చింటు యూట్యూబ్ ఓపెన్ చెయ్"))
        assertEquals("open YouTube", it.without("open YouTube, Chintu"))
        assertEquals("message Ravi, Chintu", it.without("message Ravi, Chintu"))
    }

    // ---- 11:51:55 and 11:52:06: who it is ----

    @Test fun theBrainIsToldItsName() {
        fun request(name: String?) = PlanRequest(
            goal = "What's your name?", speaking = false, history = emptyList(), agentName = name,
            screen = Screen(1000, 2000, emptyList(), "Home", "home", keyboard = false, jpeg = null, takenAt = 1),
        )
        assertTrue("YOUR NAME is \u201CBob\u201D" in Brief.user(request("Bob")))
        assertFalse("YOUR NAME" in Brief.user(request(null)))
        assertTrue("named the assistant \"Bob\"" in GeminiEar.prompt(listOf("a", "b"), listOf("YouTube"), englishOnly = false, called = "Bob"))
        assertFalse("named the assistant" in GeminiEar.prompt(listOf("a", "b"), listOf("YouTube"), englishOnly = false))
    }

    // ---- 11:51:10: "open YouTube" heard as "Open your turban." ----

    @Test fun theOtherGuessNamesTheApp() {
        val brain = Brain { listOf(Move.Reply("Did you mean open YouTube?"), Move.Finish("Clarified goal")) }
        session(brain = brain, name = null) {
            say("Open your turban.", "ఓపెన్ యూట్యూబ్")
            until { logged("Done") }
            assertEquals(listOf<Move>(Move.Launch("YouTube")), phone.done)
            assertTrue(logs.toString(), brain.requests.isEmpty())
            assertFalse(spoken.any { "Did you mean" in it })
        }
    }

    @Test fun anAppNeitherGuessNamesStillGoesToTheBrain() = session(name = null) {
        say("Open your turban.", "ఓపెన్ యువర్ టర్బన్")
        until { brain.requests.isNotEmpty() }
        assertTrue(phone.done.isEmpty())
        assertTrue("don't ask whether you got it right" in Brief.user(brain.requests.first()))
    }

    // ---- 11:51:32: "Clear all , button" ----

    @Test fun clearAllIsFoundWhenThePhoneSaysItIsAButton() = session("Close everything.", name = null) {
        phone.recents = listOf("Clear all , button", "Albums", "task_description", "Clear all , button")
        say("Lose everything.", "క్లోజ్ ఎవ్రీథింగ్")
        until { pilot.question != null || phone.done.any { it is Move.Tap } }
        pilot.approve()
        until { logged("Done") }
        assertTrue(phone.done.toString(), Move.Tap(1) in phone.done)
        assertEquals("no card is swiped", 0, phone.swiped)
    }

    @Test fun otherButtonsAreNotClearAll() {
        fun screen(vararg names: String) = Screen(
            1000, 2000, names.mapIndexed { i, n -> Element(i + 1, "button", n, "", 0, 0, 10, 10, editable = false, toggle = false) },
            "Recents", "launcher", keyboard = false, jpeg = null, takenAt = 1,
        )
        assertNull(RecentsScreen.clearAll(screen("Clear cache, button", "Button", "Clear all notes")))
        assertEquals(2, RecentsScreen.clearAll(screen("Albums", "Close all, button"))?.id)
    }

    // ---- the Ultron orb ----

    @Test fun thePilotRestsWhenNobodyCalledTheName() = session {
        say("open YouTube", "ఓపెన్ యూట్యూబ్")
        delay(300)
        say("Bob", "బాబ్")
        until { spoken.isNotEmpty() }
        delay(100)
        assertTrue("only its name: $moods", moods.none { it == Mood.WORK || it == Mood.WON || it == Mood.FAILED })
    }

    @Test fun thePilotCheersWhenEverythingIsClosed() = session("Close everything.", name = null) {
        phone.recents = listOf("Clear all , button", "Albums")
        say("Close everything.", "క్లోజ్ ఎవ్రీథింగ్")
        until { pilot.question != null }
        assertEquals(Mood.ASK, moods.last())
        pilot.approve()
        until { Mood.WON in moods }
        assertTrue("$moods", Mood.WORK in moods && moods.indexOf(Mood.WORK) < moods.indexOf(Mood.WON))
    }

    // ---- the log ----

    @Test fun theLogSaysWhyTheNameWasNotListenedFor() {
        val fine = WakeRules(
            on = true, ready = true, micAllowed = true, turningOff = false, inSession = false, screenOn = true,
            locked = false, inCall = false, micTaken = false, beingTaught = false,
        )
        assertTrue(fine.listen)
        assertNull(fine.resting)
        val each = listOf(
            fine.copy(on = false), fine.copy(ready = false), fine.copy(micAllowed = false), fine.copy(turningOff = true), fine.copy(inSession = true),
            fine.copy(screenOn = false), fine.copy(locked = true), fine.copy(inCall = true), fine.copy(micTaken = true), fine.copy(beingTaught = true),
        )
        assertEquals("each reason has its own words", each.size, each.mapNotNull { it.resting }.distinct().size)
        assertTrue(each.none { it.listen })
    }
}
