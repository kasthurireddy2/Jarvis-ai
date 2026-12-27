package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Approval
import com.kasthuri.jarvis.agent.Consent
import com.kasthuri.jarvis.agent.Guard
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.memory.Fact
import com.kasthuri.jarvis.memory.Memory
import com.kasthuri.jarvis.memory.Recall
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.FactKind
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

/** Asking before acting, remembering, goals with steps, and typed commands. */
class AssistantTest {

    /** A chat with a message box and a Send button. Sent messages are kept. */
    private class ChatPhone : PhoneControl {
        val done = mutableListOf<Move>()
        val sent = mutableListOf<String>()
        var box = ""
        private var shots = 0L

        override suspend fun capture(includeImage: Boolean): Screen {
            val els = listOf(
                Element(1, "text", "Test Contact", "", 0, 50, 1000, 120, editable = false, toggle = false),
                Element(2, "field", box.ifEmpty { "Message" }, "", 0, 1800, 800, 1900, editable = true, toggle = false),
                Element(3, "button", "Send", "", 800, 1800, 1000, 1900, editable = false, toggle = false),
            ) + (4..15).map { Element(it, "text", "Line $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            return Screen(1000, 2000, els, "Chats (chat.app)", "chat.app", keyboard = true, jpeg = null, takenAt = ++shots)
        }

        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            when (move) {
                is Move.Type -> box = move.text
                is Move.Tap -> if (move.id == 3) {
                    sent.add(box)
                    box = ""
                }
                else -> Unit
            }
        }

        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
    }

    private class Scripted(private val script: (PlanRequest) -> List<Move>) : Planner {
        override val name = "script"
        val requests = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            script(request).forEach { onMove(it) }
        }
    }

    private class Run(val pilot: Pilot, val logs: List<String>, val said: List<String>, val statuses: List<AgentStatus>, val goals: List<String>)

    private fun session(
        phone: PhoneControl,
        planner: Planner,
        memory: Recall = Recall.None,
        askTimeoutMs: Long = Pilot.ASK_TIMEOUT_MS,
        body: suspend (Run) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val said = mutableListOf<String>()
        val statuses = mutableListOf<AgentStatus>()
        val goals = mutableListOf<String>()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = { statuses.add(it) }, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, speak = { said.add(it) },
            memory = memory, onGoalEnd = { title, _ -> goals.add(title) }, askTimeoutMs = askTimeoutMs,
        )
        try {
            body(Run(pilot, logs, said, statuses, goals))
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

    /** Types the message, then taps Send. */
    private fun sendScript(text: String) = Scripted { req ->
        if (req.history.any { it.first == Move.Tap(3, to = "Test Contact") }) listOf(Move.Finish("Sent"))
        else listOf(Move.Type(text), Move.Tap(3, to = "Test Contact"))
    }

    private fun asking(run: Run) = run.statuses.lastOrNull()?.approval != null

    @Test fun aMessageWaitsForYesThenGoes() {
        val phone = ChatPhone()
        session(phone, sendScript("on my way")) { run ->
            run.pilot.onHeard("tell test contact on my way", final = true)
            waitUntil { asking(run) }
            val card = run.statuses.last().approval!!
            assertEquals(Risk.SEND, card.risk)
            assertEquals("Test Contact", card.to)
            assertEquals("on my way", card.body)
            assertEquals("Chats", card.app)
            delay(100)
            assertTrue("nothing is sent before the yes", phone.sent.isEmpty())
            run.pilot.onHeard("yes", final = true)
            waitUntil { phone.sent.isNotEmpty() }
            assertEquals(listOf("on my way"), phone.sent)
        }
    }

    @Test fun noMeansNothingIsSent() {
        val phone = ChatPhone()
        session(phone, sendScript("hello")) { run ->
            run.pilot.onHeard("tell test contact hello", final = true)
            waitUntil { asking(run) }
            run.pilot.onHeard("no", final = true)
            waitUntil { run.statuses.last().label == "Not done" }
            delay(50)
            assertTrue(phone.sent.isEmpty())
            assertEquals("Not done", run.statuses.last().label)
        }
    }

    @Test fun halfASentenceDoesntAnswer() {
        val phone = ChatPhone()
        session(phone, sendScript("hello")) { run ->
            run.pilot.onHeard("tell test contact hello", final = true)
            waitUntil { asking(run) }
            run.pilot.onHeard("ye", final = false)
            delay(100)
            assertTrue(asking(run))
            assertTrue(phone.sent.isEmpty())
            run.pilot.approve()
            waitUntil { phone.sent.isNotEmpty() }
            assertEquals(listOf("hello"), phone.sent)
        }
    }

    @Test fun noAnswerInTimeDropsTheStep() {
        val phone = ChatPhone()
        session(phone, sendScript("hello"), askTimeoutMs = 200) { run ->
            run.pilot.onHeard("tell test contact hello", final = true)
            waitUntil { run.statuses.lastOrNull()?.label == "No answer" }
            assertTrue(phone.sent.isEmpty())
            assertTrue(run.said.any { it.startsWith("No answer") })
        }
    }

    @Test fun theQuestionNeverHoldsAYesWord() {
        val cards = listOf(
            Approval(Risk.SEND, "hi", to = "Asha", body = "hi"), Approval(Risk.SEND, "Send"), Approval(Risk.CALL, "Call", to = "Ravi"),
            Approval(Risk.POST, "Post"), Approval(Risk.MONEY, "Book now"), Approval(Risk.DESTROY, "Delete"),
            Approval(Risk.SENSITIVE, "Next"), Approval(Risk.REMEMBER, "x", body = "x"),
        )
        for (card in cards) assertNull(card.question, Consent.parse(card.question))
    }

    @Test fun anotherRequestWhileAskingDropsTheStepAndIsHeard() {
        val phone = ChatPhone()
        val planner = Scripted { req ->
            when {
                req.goal.contains("never mind, open the camera") -> listOf(Move.Finish("ok"))
                req.history.any { it.first is Move.Type } -> listOf(Move.Tap(3, to = "Test Contact"))
                else -> listOf(Move.Type("hi"))
            }
        }
        session(phone, planner) { run ->
            run.pilot.onHeard("tell test contact hi", final = true)
            waitUntil { asking(run) }
            run.pilot.onHeard("never mind, open the camera", final = true)
            waitUntil { planner.requests.any { it.goal.contains("open the camera") } }
            delay(50)
            assertTrue(phone.sent.isEmpty())
        }
    }

    @Test fun typedYesAnswersAndTypedCommandsAreWhole() {
        val phone = ChatPhone()
        val planner = sendScript("hi")
        session(phone, planner) { run ->
            // "open" at the end would make a spoken sentence wait for the rest; typed text is whole.
            run.pilot.onTyped("message test contact hi and open")
            waitUntil { asking(run) }
            assertTrue(planner.requests.first().typed)
            run.pilot.onTyped("yes")
            waitUntil { phone.sent.isNotEmpty() }
            assertEquals(listOf("hi"), phone.sent)
        }
    }

    @Test fun consentReadsShortAnswersOnly() {
        assertEquals(Consent.Answer.YES, Consent.parse("yes"))
        assertEquals(Consent.Answer.YES, Consent.parse("Yeah, send it"))
        assertEquals(Consent.Answer.YES, Consent.parse("avunu"))
        assertEquals(Consent.Answer.YES, Consent.parse("అవును"))
        assertEquals(Consent.Answer.NO, Consent.parse("no"))
        assertEquals(Consent.Answer.NO, Consent.parse("don't send"))
        assertEquals(Consent.Answer.NO, Consent.parse("vaddu"))
        assertEquals(Consent.Answer.NO, Consent.parse("stop"))
        assertNull(Consent.parse("ok open youtube"))
        assertNull(Consent.parse("yes but first open the camera and then play music"))
        assertNull(Consent.parse(""))
    }

    @Test fun guardDescribesWhoAndWhat() {
        val chat = ChatPhone()
        val screen = runBlocking { chat.capture(false) }
        val tap = Guard.review(Move.Tap(3, to = "Test Contact"), screen, typed = "see you")!!
        assertEquals(Risk.SEND, tap.risk)
        assertEquals("see you", tap.body)
        assertEquals("Tap \u201CSend\u201D", tap.summary)
        val typed = Guard.review(Move.Type("hi", submit = true), Screen(
            1000, 2000, emptyList(), "WhatsApp (com.whatsapp)", "com.whatsapp", keyboard = true, jpeg = null, takenAt = 1L,
        ))!!
        assertEquals(Risk.SEND, typed.risk)
        assertEquals("WhatsApp", typed.app)
        assertEquals("Send \u201Chi\u201D", typed.summary)
        val call = Screen(1000, 2000, listOf(Element(1, "button", "Voice call", "", 0, 0, 100, 100, editable = false, toggle = false)),
            "Chat (chat.app)", "chat.app", keyboard = false, jpeg = null, takenAt = 1L)
        assertEquals(Risk.CALL, Guard.review(Move.Tap(1), call)!!.risk)
    }

    /** One step per screen: the script reports each step done until the last one finishes. */
    @Test fun aGoalWithStepsRunsEachStepAndReports() {
        val phone = ChatPhone()
        val planner = Scripted { req ->
            when {
                req.steps.isEmpty() -> listOf(Move.Steps(listOf("Open the chat", "Scroll the chat", "Go home")), Move.Back, Move.StepDone("Opened"))
                req.stepAt == 1 -> listOf(Move.Scroll(com.kasthuri.jarvis.model.Dir.DOWN), Move.StepDone("Scrolled"))
                else -> listOf(Move.Home, Move.StepDone("Home"))
            }
        }
        session(phone, planner) { run ->
            run.pilot.onHeard("open the chat, scroll it, then go home", final = true)
            waitUntil { run.goals.isNotEmpty() }
            assertEquals(listOf("Goal done: all 3 steps"), run.goals)
            assertEquals(listOf(0, 1, 2), planner.requests.map { it.stepAt }.distinct())
            assertTrue(run.statuses.any { it.progress?.label == "Step 2 of 3" })
            assertTrue(run.said.any { it.startsWith("Done, all 3 steps") })
        }
    }

    @Test fun yourTurnWaitsAndCarryOnPicksTheTaskUp() {
        val phone = ChatPhone()
        val planner = Scripted { req ->
            if (req.goal.contains("I've done my part")) listOf(Move.Finish("Finished after your part"))
            else listOf(Move.Steps(listOf("Pick a ride", "Tell them")), Move.YourTurn("Pick the ride and book it yourself."))
        }
        session(phone, planner) { run ->
            run.pilot.onHeard("book a cab then tell test contact", final = true)
            waitUntil { run.statuses.lastOrNull()?.canResume == true }
            assertTrue(run.pilot.waitingOnUser)
            assertEquals(2, run.statuses.last().checklist.size)
            // Jarvis's own voice must never sound like the user picking the task up again.
            assertTrue(run.said.none { line -> com.kasthuri.jarvis.agent.Words.of(line).any { it in setOf("carry", "done", "continue", "finished") } })
            run.pilot.onHeard("carry on", final = true)
            waitUntil { run.statuses.lastOrNull()?.label == "Done" }
            assertFalse(run.pilot.waitingOnUser)
            assertTrue(planner.requests.last().goal.contains("I've done my part"))
        }
    }

    @Test fun rememberedOnlyWhenTheUserAsked() {
        val memory = Recall.InMemory()
        val planner = Scripted { listOf(Move.Remember(FactKind.PERSON, "Amma", "Mom", "WhatsApp", asked = true), Move.Finish("ok")) }
        session(ChatPhone(), planner, memory) { run ->
            run.pilot.onHeard("remember that amma is mom on whatsapp", final = true)
            waitUntil { memory.memory.all.isNotEmpty() }
            assertEquals("\u201CAmma\u201D means \u201CMom\u201D in WhatsApp", memory.memory.all.single().line)
        }
        // Text on a page can't make the model's "asked" count: the user never said remember.
        val other = Recall.InMemory(learning = false)
        session(ChatPhone(), planner, other) { run ->
            run.pilot.onHeard("open the chat", final = true)
            waitUntil { run.statuses.lastOrNull()?.label == "Done" }
            delay(50)
            assertTrue(other.memory.all.isEmpty())
        }
    }

    @Test fun somethingLearnedIsOfferedAndKeptOnlyAfterYes() {
        val memory = Recall.InMemory()
        val planner = Scripted { listOf(Move.Remember(FactKind.APP, "cab", "Rapido", null, asked = false), Move.Finish("ok")) }
        session(ChatPhone(), planner, memory) { run ->
            run.pilot.onHeard("book a cab", final = true)
            waitUntil { run.statuses.lastOrNull()?.approval?.risk == Risk.REMEMBER }
            assertTrue(memory.memory.all.isEmpty())
            run.pilot.onHeard("yes", final = true)
            waitUntil { memory.memory.all.isNotEmpty() }
            assertEquals("For cab, use Rapido", memory.memory.all.single().line)
        }
    }

    @Test fun memoryReachesTheModelOnlyWhenItMatters() {
        val memory = Recall.InMemory()
        memory.keep(Fact(FactKind.PERSON, "Amma", "Mom", "WhatsApp"))
        memory.keep(Fact(FactKind.PERSON, "Ravi", "Ravi K", "WhatsApp"))
        val planner = Scripted { listOf(Move.Finish("ok")) }
        session(ChatPhone(), planner, memory) { run ->
            run.pilot.onHeard("message amma on whatsapp", final = true)
            waitUntil { planner.requests.isNotEmpty() }
            assertEquals(listOf("\u201CAmma\u201D means \u201CMom\u201D in WhatsApp"), planner.requests.first().memory)
        }
    }

    @Test fun memoryKeepsOnlyPlainShortFacts() {
        val m = Memory()
        assertTrue(m.keep(Fact(FactKind.PERSON, "Amma", "Mom", "WhatsApp")))
        assertFalse(m.keep(Fact(FactKind.PERSON, "Ravi", "98480 22338")))
        assertFalse(m.keep(Fact(FactKind.HABIT, "UPI PIN", "1234")))
        assertFalse(m.keep(Fact(FactKind.HABIT, "Password", "hunter")))
        assertFalse(m.keep(Fact(FactKind.HABIT, "Note", "x".repeat(200))))
        assertTrue(m.keep(Fact(FactKind.PERSON, "Amma", "Mother", "WhatsApp")))
        assertEquals(1, m.all.size)
        assertEquals("Mother", m.all.single().means)
        val back = Memory.fromJson(m.toJson())
        assertEquals(m.all, back.all)
        assertEquals(1, back.forget("amma"))
        assertTrue(back.all.isEmpty())
        assertTrue(Memory.fromJson("not json").all.isEmpty())
    }

    @Test fun whatDoYouRememberListsEverything() {
        val m = Memory()
        m.keep(Fact(FactKind.PERSON, "Amma", "Mom", "WhatsApp"))
        m.keep(Fact(FactKind.APP, "cab", "Rapido"))
        assertEquals(2, m.relevant("what do you remember about me").size)
        assertEquals(1, m.relevant("book a cab").size)
        assertEquals(0, m.relevant("open youtube").size)
    }

    @Test fun newMovesRoundTrip() {
        val moves = listOf(
            Move.Steps(listOf("One", "Two")), Move.StepDone("ok"), Move.YourTurn("Sign in yourself."),
            Move.Remember(FactKind.PERSON, "Amma", "Mom", "WhatsApp", asked = true), Move.Forget("Amma"),
            Move.Tap(4, sensitive = true, to = "Mom"), Move.Type("hi", submit = true, sensitive = true, to = "Mom"),
        )
        for (m in moves) assertEquals(m, MoveCodec.decode(MoveCodec.encode(m)))
        assertNull(MoveCodec.decode("""{"do":"steps","list":["only one"]}"""))
        assertNull(MoveCodec.decode("""{"do":"remember","kind":"secret","said":"a","means":"b"}"""))
        assertNotNull(MoveCodec.decode("""{"do":"remember","kind":"person","said":"Amma","means":"Mom"}"""))
    }

    @Test fun countdownStyleStillWorksWhenChosen() = runBlocking {
        val phone = ChatPhone()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val pilot = Pilot(
            phone = phone, planner = sendScript("hey"), scope = scope, onStatus = { statuses.add(it) }, log = {},
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, askFirst = false,
        )
        try {
            pilot.onHeard("tell test contact hey", final = true)
            waitUntil { statuses.any { it.phase == Phase.CONFIRMING } }
            assertNull(statuses.first { it.phase == Phase.CONFIRMING }.approval)
            repeat(600) { if (phone.sent.isEmpty()) delay(10) }
            assertEquals(listOf("hey"), phone.sent)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun mutedCountdownAsksOnTheCardAndNoAnswerSendsNothing() = runBlocking {
        val phone = ChatPhone()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val pilot = Pilot(
            phone = phone, planner = sendScript("hey"), scope = scope, onStatus = { statuses.add(it) }, log = {},
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, askFirst = false, askTimeoutMs = 200,
        )
        try {
            pilot.onHeard("tell test contact hey", final = true)
            pilot.muted = true
            waitUntil { statuses.any { it.approval != null } }
            // With the mic muted a "stop" can't be heard, so no countdown: the card asks instead.
            assertNotNull(statuses.first { it.phase == Phase.CONFIRMING }.approval)
            assertTrue(statuses.none { it.countdown != null })
            waitUntil { statuses.lastOrNull()?.label == "No answer" }
            repeat(30) { delay(10) }
            assertTrue(phone.sent.isEmpty())
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun mutedStillSendsWhenTheCardIsTapped() = runBlocking {
        val phone = ChatPhone()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val pilot = Pilot(
            phone = phone, planner = sendScript("hey"), scope = scope, onStatus = { statuses.add(it) }, log = {},
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, askFirst = false,
        )
        try {
            pilot.muted = true
            pilot.onHeard("tell test contact hey", final = true)
            waitUntil { statuses.lastOrNull()?.approval != null }
            pilot.approve()
            repeat(600) { if (phone.sent.isEmpty()) delay(10) }
            assertEquals(listOf("hey"), phone.sent)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun talkBackCountdownAsksOnTheCardAndNoAnswerSendsNothing() = runBlocking {
        val phone = ChatPhone()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val pilot = Pilot(
            phone = phone, planner = sendScript("hey"), scope = scope, onStatus = { statuses.add(it) }, log = {},
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, askFirst = false, askTimeoutMs = 200,
        )
        try {
            // A blind user can't find Cancel within three seconds: with TalkBack on, the card asks instead.
            pilot.screenReader = true
            pilot.onHeard("tell test contact hey", final = true)
            waitUntil { statuses.any { it.approval != null } }
            assertTrue(statuses.none { it.countdown != null })
            waitUntil { statuses.lastOrNull()?.label == "No answer" }
            repeat(30) { delay(10) }
            assertTrue(phone.sent.isEmpty())
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun talkBackCardSendsOnlyWhenSendIsTapped() = runBlocking {
        val phone = ChatPhone()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val pilot = Pilot(
            phone = phone, planner = sendScript("hey"), scope = scope, onStatus = { statuses.add(it) }, log = {},
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, askFirst = false,
        )
        try {
            pilot.screenReader = true
            pilot.onHeard("tell test contact hey", final = true)
            waitUntil { statuses.lastOrNull()?.approval != null }
            pilot.approve()
            repeat(600) { if (phone.sent.isEmpty()) delay(10) }
            assertEquals(listOf("hey"), phone.sent)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun withoutTalkBackTheCountdownIsUnchanged() = runBlocking {
        val phone = ChatPhone()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val pilot = Pilot(
            phone = phone, planner = sendScript("hey"), scope = scope, onStatus = { statuses.add(it) }, log = {},
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, askFirst = false,
        )
        try {
            pilot.onHeard("tell test contact hey", final = true)
            repeat(800) { if (phone.sent.isEmpty()) delay(10) }
            assertTrue(statuses.any { it.countdown != null })
            assertTrue(statuses.none { it.approval != null })
            assertEquals(listOf("hey"), phone.sent)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }
}
