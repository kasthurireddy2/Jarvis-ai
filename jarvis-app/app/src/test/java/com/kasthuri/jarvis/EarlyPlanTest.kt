package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.EarlyGate
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.SameWords
import com.kasthuri.jarvis.agent.SecondEar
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Listening and thinking at the same time. The sentences are those of the session of Dec 24,
 * 16:48:16 to 16:48:49 (with a made-up channel name), played through the real code from the speech
 * models' two guesses to the phone, with Gemini and the brain answering after a set time.
 */
class EarlyPlanTest {

    private val openEn = "A Youtube Open, Ziva."
    private val openTe = "యూట్యూబ్ ఓపెన్ చేయవా"
    private val findEn = "Ah, vennela channel itco."
    private val findTe = "వెన్నెల ఛానల్ ఎతుకో"

    /** What Gemini answers for one sentence, and after how long. */
    private class Answer(val result: GeminiEar.Result, val ms: Long)

    private fun said(words: String, sameAs: Int = 0, ms: Long = 200, forMe: Boolean = true) =
        Answer(GeminiEar.Result.Heard(words, forMe, ms, sameAs), ms)

    private fun failed(kind: GeminiEar.Trouble, ms: Long = 200) = Answer(GeminiEar.Result.Failed("test", kind), ms)

    private class Phone : PhoneControl {
        var front = "home"
        var layout = 0
        val done = mutableListOf<Pair<Move, Long>>()
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..12).map {
                Element(it, "button", "$front $it", "", layout, it * 100, 1000, it * 100 + 90, editable = false, toggle = false)
            }
            return Screen(1000, 2000, els, front, front, keyboard = false, jpeg = null, takenAt = System.nanoTime())
        }
        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move to System.nanoTime() / 1_000_000)
            if (move is Move.Launch) front = move.app.lowercase()
            if (move is Move.Search) front = move.app.lowercase() + " results"
        }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("YouTube", "youtube"), AppMatch.App("Swiggy", "swiggy"), AppMatch.App("Camera", "camera"))
    }

    private class Brain(private val ms: Long = 150, private val script: (PlanRequest) -> List<Move>) : Planner {
        override val name = "brain"
        val requests = mutableListOf<PlanRequest>()
        var drafts = 0
        var draftFails: String? = null
        override suspend fun draft(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            drafts++
            draftFails?.let { throw PlannerException(it) }
            plan(request, onMove)
        }
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            delay(ms)
            script(request).forEach { onMove(it) }
        }
    }

    private inner class Session(
        val phone: Phone, val brain: Brain, scope: CoroutineScope, answers: List<Answer>, gemini: Boolean = true, sharedKey: Boolean = false,
    ) {
        val logs = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        val answeredAt = mutableListOf<Long>()
        val guessesSent = mutableListOf<List<String>>()
        var mine: (String) -> Boolean = { false }
        var muted = false
        private val left = ArrayDeque(answers)
        private val oneAtATime = Mutex()
        val pilot = Pilot(
            phone, brain, scope, onStatus = {}, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis",
            clock = { System.nanoTime() / 1_000_000 }, speak = { spoken.add(it) },
            gate = EarlyGate(sharedKey, clock = { System.nanoTime() / 1_000_000 }),
        )
        private val waits = ArrayDeque<Long>()
        val desk = SentenceDesk(
            hear = if (!gemini) null else { _, guesses, _, _ ->
                guessesSent.add(guesses)
                left.removeFirst().also { waits.addLast(it.ms) }.result
            },
            // Gemini's answer reaches the app only after its time, one sentence at a time.
            background = { work -> scope.launch { oneAtATime.withLock { delay(left.first().ms); work() } } },
            main = { work -> answeredAt.add(System.nanoTime() / 1_000_000); work() },
            clock = { System.nanoTime() / 1_000_000 },
            apps = { listOf("YouTube", "Swiggy", "Camera") },
            muted = { muted },
            soundsLikeMe = { t, _ -> mine(t) },
            ownVoice = { t, _ -> mine(t) },
            onWaiting = { id, lines, may -> pilot.onGuess(id, lines, may) },
            onUnheard = { pilot.onUnheard(it) },
            onFinal = { text, others, ear -> pilot.onHeard(text, final = true, alsoHeard = others, ear = ear) },
            onNote = { logs.add(it) },
        )

        /** One sentence, as both models wrote it; [teluguPicked] is which one the app chose. */
        fun say(english: String, telugu: String, teluguPicked: Boolean = false) = desk.sentence(
            FloatArray(16_000), if (teluguPicked) telugu else english, if (teluguPicked) english else telugu, english, telugu,
        )

        fun logged(part: String) = logs.any { part in it }
        fun moves() = phone.done.map { it.first }
    }

    private fun session(
        brain: Brain, vararg answers: Answer, gemini: Boolean = true, sharedKey: Boolean = false, body: suspend Session.() -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val s = Session(Phone(), brain, scope, answers.toList(), gemini, sharedKey)
        try {
            s.body()
        } finally {
            s.pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun until(test: () -> Boolean) {
        repeat(400) {
            if (test()) return
            delay(5)
        }
    }

    /** The brain goes by [guess] and opens YouTube, then finishes. */
    private fun opener(guess: Int, ms: Long = 150) = Brain(ms) { req ->
        when {
            req.screen.pkg == "youtube" -> listOf(Move.Finish("YouTube is open"))
            req.guesses.size > 1 -> listOf(Move.HeardAs(guess), Move.Launch("YouTube"))
            else -> listOf(Move.Launch("YouTube"))
        }
    }

    // ---- the log of 16:48 ----

    /** 16:48:16: the Telugu guess was right. The plan made on it is used, and nothing happens before Gemini's answer. */
    @Test fun theRightGuessIsPlannedWhileGeminiListens() = session(opener(guess = 2), said("YouTube open cheyava", sameAs = 2, ms = 700)) {
        say(openEn, openTe)
        delay(400)
        assertEquals("both guesses go to the brain as equals", listOf(openEn, openTe), brain.requests.single().guesses)
        assertTrue("nothing happens while Gemini listens", phone.done.isEmpty() && spoken.isEmpty())
        until { logged("Done") }
        assertEquals(listOf<Move>(Move.Launch("YouTube")), moves())
        assertEquals("one early request, and one to finish", 2, brain.requests.size)
        assertTrue(logs.toString(), logged("Early plan used: Gemini heard the same words"))
        assertTrue(phone.done[0].second >= answeredAt[0])
        assertEquals("Gemini gets both guesses too", listOf(openEn, openTe), guessesSent.single())
    }

    /** Before: listening, then thinking. Now the slower of the two. */
    @Test fun thinkingWhileListeningIsFasterThanOneAfterTheOther() {
        fun time(early: Boolean): Long {
            var ms = 0L
            session(opener(guess = 2, ms = 400), said("YouTube open cheyava", sameAs = 2, ms = 500)) {
                if (!early) mine = { it == openEn }
                val started = System.nanoTime() / 1_000_000
                say(openEn, openTe)
                until { phone.done.isNotEmpty() }
                ms = phone.done[0].second - started
            }
            return ms
        }
        val after = time(early = false)
        val together = time(early = true)
        assertTrue("one after the other $after ms, together $together ms", together < after - 200)
    }

    /** 16:48:16 as it went wrong: the brain goes by the nonsense guess. That plan is never carried out. */
    @Test fun aPlanFromTheWrongGuessIsMadeAgain() {
        val brain = Brain { req ->
            when {
                req.screen.pkg == "youtube" -> listOf(Move.Finish("open"))
                req.guesses.size > 1 -> listOf(Move.HeardAs(1), Move.Search("YouTube", "Ziva"))
                else -> listOf(Move.Launch("YouTube"))
            }
        }
        session(brain, said("YouTube open cheyava", sameAs = 2)) {
            say(openEn, openTe)
            until { logged("Done") }
            assertEquals(listOf<Move>(Move.Launch("YouTube")), moves())
            assertTrue(logs.toString(), logged("it went by the other guess"))
            assertEquals("YouTube open cheyava", brain.requests[1].goal)
        }
    }

    /** 16:48:47: both guesses were wrong and Gemini was right. The brain plans again from Gemini's words. */
    @Test fun otherWordsFromGeminiMeanANewPlan() {
        val brain = Brain { req ->
            if (req.guesses.size > 1) listOf(Move.HeardAs(1), Move.Search("YouTube", "recently uploaded")) else listOf(Move.Reply("Playing."), Move.Finish("played"))
        }
        session(brain, said("Recent videos emanna unte play chey")) {
            say("Recently videos have uploaded a play.", "రీసెంట్ వీడియోస్ ఏమైనాయి అప్లై చేయ")
            until { logged("Done") }
            assertTrue(moves().isEmpty())
            assertEquals("Recent videos emanna unte play chey", brain.requests.last().goal)
            assertTrue(logged("Gemini heard other words than the phone"))
        }
    }

    /** 16:48:36: a search. The plan's spelling comes from a guess, so it is used only when Gemini spells it the same. */
    @Test fun wordsToSearchForAreSpelledGeminisWay() {
        val brain = Brain { req ->
            when {
                req.screen.pkg.endsWith("results") -> listOf(Move.Finish("found"))
                req.guesses.size > 1 -> listOf(Move.HeardAs(2), Move.Search("YouTube", "వెన్నెల"))
                else -> listOf(Move.Search("YouTube", "Vennela"))
            }
        }
        session(brain, said("Vennela channel ettuko", sameAs = 2)) {
            say(findEn, findTe)
            until { logged("Done") }
            assertEquals(listOf<Move>(Move.Search("YouTube", "Vennela")), moves())
        }
    }

    // ---- Gemini slow, failed, used up ----

    @Test fun aSlowGeminiHoldsTheMoveButNotThePlan() = session(opener(guess = 2), said("YouTube open cheyava", sameAs = 2, ms = 1200)) {
        say(openEn, openTe)
        delay(700)
        assertTrue(phone.done.isEmpty())
        until { logged("Done") }
        assertEquals(listOf<Move>(Move.Launch("YouTube")), moves())
        assertTrue(phone.done[0].second >= answeredAt[0])
    }

    @Test fun whenGeminiFailsTheEarlyPlanIsReady() {
        for (kind in GeminiEar.Trouble.entries) session(opener(guess = 2), failed(kind)) {
            say(openEn, openTe)
            until { logged("Done") }
            assertEquals("$kind", listOf<Move>(Move.Launch("YouTube")), moves())
            assertTrue("$kind: $logs", logged("Gemini gave no words, so the phone's stand"))
            assertTrue("$kind: $logs", logged("Went by \u201C$openTe\u201D"))
            assertTrue(phone.done[0].second >= answeredAt[0])
        }
    }

    /** Free limit reached: the early plan fails, the sentence still gets its normal plan, and early planning rests for a minute. */
    @Test fun aUsedUpAllowanceGoesBackToOneAfterTheOther() {
        val brain = opener(guess = 2).apply { draftFails = "gemini: the free Google AI Studio limit is used up for now" }
        session(brain, said("YouTube open cheyava", sameAs = 2), said("YouTube open cheyava", sameAs = 2), sharedKey = true) {
            say(openEn, openTe)
            until { logged("Done") }
            assertEquals(listOf<Move>(Move.Launch("YouTube")), moves())
            assertTrue(logs.toString(), logged("listens first and thinks after"))
            delay(50)
            say(openEn, openTe)
            until { logged("Thinking after listening this time") }
            assertEquals("not tried again within the minute", 1, brain.drafts)
        }
    }

    @Test fun withoutAGoogleKeyBothGuessesGoToTheBrainAsEquals() = session(opener(guess = 2), gemini = false) {
        say(openEn, openTe)
        until { logged("Done") }
        assertEquals(listOf(openEn, openTe), brain.requests.first().guesses)
        assertEquals("the guess it went by is the task from then on", openTe, brain.requests[1].goal)
        assertEquals(0, brain.drafts)
    }

    // ---- not meant for it, interruptions, order ----

    @Test fun talkInTheRoomDropsThePlanSilently() = session(opener(guess = 2), said("so I told her", forMe = false)) {
        say("So I told her about it.", "సో ఐ టోల్డ్ హర్")
        until { logged("Ignored: it didn't sound") }
        delay(250)
        assertTrue(phone.done.isEmpty())
        assertTrue(spoken.isEmpty())
        assertFalse(logged("Done"))
    }

    @Test fun stopWhileGeminiListensTakesTheSentenceBack() = session(opener(guess = 2), said("YouTube open cheyava", sameAs = 2, ms = 300)) {
        say(openEn, openTe)
        delay(100)
        say("Stop.", "స్టాప్")
        delay(500)
        assertTrue(logs.toString(), phone.done.isEmpty())
        assertTrue(logged("Stopped") && logged("Dropped"))
    }

    @Test fun theStopButtonTakesItBackToo() = session(opener(guess = 2), said("YouTube open cheyava", sameAs = 2, ms = 300)) {
        say(openEn, openTe)
        delay(100)
        desk.dropWaiting("you pressed Stop")
        pilot.stop()
        delay(500)
        assertTrue(phone.done.isEmpty())
    }

    /** A second sentence while the first is still checked: each is done with its own words, in order. */
    @Test fun aPlanNeverLeaksIntoTheNextSentence() {
        val brain = Brain { req ->
            val latest = (req.goal.lines() + req.guesses).last()
            when {
                req.guesses.size > 1 -> listOf(Move.HeardAs(2), Move.Launch("YouTube"))
                "camera" in latest && req.screen.pkg == "camera" -> listOf(Move.Finish("camera"))
                "camera" in latest -> listOf(Move.Launch("Camera"))
                req.screen.pkg == "youtube" -> listOf(Move.Pause(500), Move.Pause(500), Move.Pause(500))
                else -> listOf(Move.Launch("YouTube"))
            }
        }
        session(brain, said("YouTube open cheyava", sameAs = 2, ms = 300), said("no show me the camera instead", ms = 100)) {
            say(openEn, openTe)
            delay(100)
            say("No show me the camera in stead.", "నో షో మీ ద కెమెరా")
            until { logged("Done") }
            assertEquals(listOf<Move>(Move.Launch("YouTube"), Move.Launch("Camera")), moves())
            assertEquals(1, brain.drafts)
        }
    }

    @Test fun aQuickCommandInBetweenDropsThePlan() = session(opener(guess = 2), said("YouTube open cheyava", sameAs = 2, ms = 300)) {
        say(openEn, openTe)
        delay(50)
        say("Open Camera.", "ఓపెన్ కెమెరా")
        until { logged("something else came first") }
        until { moves().contains(Move.Launch("YouTube")) }
        assertEquals("planned again for the screen that's there now", Move.Launch("Camera"), moves().first())
    }

    /** While a task runs, the next sentence is listened to first, then planned, as before. */
    @Test fun aRunningTaskIsLeftAlone() {
        val brain = Brain { listOf(Move.Pause(500), Move.Pause(500)) }
        session(brain, said("find the settings page", ms = 50), said("play the newest one", ms = 200)) {
            say("Find the settings page.", "ఫైండ్ ద సెట్టింగ్స్")
            until { logged("Heard: find") }
            val before = brain.drafts
            say("Play the newest one.", "ప్లే ద న్యూయెస్ట్")
            assertTrue(logs.toString(), logged("Thinking after listening this time: a task is running"))
            assertEquals(before, brain.drafts)
        }
    }

    @Test fun itsOwnVoiceIsNeverPlannedFor() = session(opener(guess = 2), said("Opening YouTube")) {
        mine = { true }
        say("Opening YouTube.", "ఓపెనింగ్ యూట్యూబ్")
        until { logged("Ignored while speaking") }
        assertEquals(0, brain.drafts)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun mutedWhileGeminiListensDropsIt() = session(opener(guess = 2), said("YouTube open cheyava", sameAs = 2)) {
        say(openEn, openTe)
        muted = true
        pilot.muted = true
        until { logged("Ignored: the mic was muted") }
        delay(250)
        assertTrue(phone.done.isEmpty())
    }

    // ---- the screen the plan was made for ----

    @Test fun anotherScreenMeansANewPlanForTaps() {
        val brain = Brain { req -> if (req.history.isEmpty()) listOf(Move.Tap(3)) else listOf(Move.Finish("ok")) }
        session(brain, said("tap the third thing", ms = 300)) {
            say("Tap the third thing.", "")
            delay(200)
            phone.layout = 40
            until { logged("Done") || logged("Your turn") }
            assertTrue(logs.toString(), logged("the screen changed"))
            assertEquals(1, moves().size)
            assertEquals(2, brain.requests.filter { it.history.isEmpty() }.size)
        }
    }

    @Test fun theSameScreenKeepsATapPlannedEarly() {
        val brain = Brain { req -> if (req.history.isEmpty()) listOf(Move.Tap(3)) else listOf(Move.Finish("ok")) }
        session(brain, said("tap the third thing", ms = 300)) {
            say("Tap the third thing.", "")
            until { moves().isNotEmpty() }
            assertEquals(listOf<Move>(Move.Tap(3)), moves())
            assertEquals("planned once", 1, brain.requests.count { it.history.isEmpty() })
        }
    }

    @Test fun aPaymentAppIsStillNeverOpened() {
        val brain = Brain { listOf(Move.HeardAs(2), Move.Launch("PhonePe")) }
        session(brain, said("PhonePe open cheyava", sameAs = 2)) {
            say("A phone pay open, Ziva.", "ఫోన్ పే ఓపెన్ చేయవా")
            until { logged("Payments are yours") }
            assertTrue(moves().isEmpty())
        }
    }

    // ---- the parts ----

    @Test fun sameWordsIsStrict() {
        assertTrue(SameWords.same("Open Google Pay.", "open googlepay"))
        assertTrue(SameWords.soundsSame("YouTube open cheyava", openTe))
        assertFalse("another name", SameWords.soundsSame("message Ravi", "message Rani"))
        assertFalse("another number", SameWords.soundsSame("alarm at 7", "alarm at 8"))
        assertFalse("a not", SameWords.soundsSame("call him", "don't call him"))
        // The same consonants alone aren't enough: Gemini has to say it's that guess.
        fun ear(sameAs: Int) = SecondEar(1, listOf("message Reva"), answered = true, sameAs = sameAs)
        assertTrue(SameWords.matching("message Ravi", ear(0)).isEmpty())
        assertEquals(setOf(0), SameWords.matching("message Ravi", ear(1)))
        assertTrue("Gemini's word alone isn't enough either", SameWords.matching("message Rani", ear(1)).isEmpty())
    }

    @Test fun theGateClosesOnTroubleOnTheFreeKeyOnly() {
        var now = 0L
        fun heard(ms: Long, slow: Boolean = false, quota: Boolean = false) = SecondEar(1, listOf("a"), answered = !slow && !quota, ms = ms, slow = slow, quotaUsedUp = quota)
        val shared = EarlyGate(sharedKey = true, clock = { now })
        assertNull(shared.closed())
        repeat(EarlyGate.MAX_A_MINUTE) { shared.asked() }
        assertNotNull("near the per-minute limit", shared.closed())
        now += 61_000
        assertNull(shared.closed())
        repeat(3) { shared.heard(heard(1700), together = false) }
        shared.heard(heard(2700), together = true)
        assertNull("one slow answer can be chance", shared.closed())
        assertNotNull(shared.heard(heard(2700), together = true))
        assertNotNull(shared.closed())
        for (bad in listOf(heard(0, slow = true), heard(0, quota = true))) {
            val g = EarlyGate(sharedKey = true, clock = { now })
            assertNotNull(g.heard(bad, together = true))
            assertNotNull(g.closed())
            val paid = EarlyGate(sharedKey = false, clock = { now })
            assertNull(paid.heard(bad, together = true))
            assertNull(paid.closed())
        }
        assertNotNull(EarlyGate(sharedKey = false, never = "costly", clock = { now }).closed())
    }

    @Test fun plansThatNeverFitRest() {
        var now = 0L
        val g = EarlyGate(sharedKey = false, clock = { now })
        repeat(2) { g.thrownAway() }
        g.kept()
        repeat(2) { g.thrownAway() }
        assertNull(g.closed())
        g.thrownAway()
        assertNotNull(g.closed())
        now += EarlyGate.REST_MS + 1
        assertNull(g.closed())
    }
}
