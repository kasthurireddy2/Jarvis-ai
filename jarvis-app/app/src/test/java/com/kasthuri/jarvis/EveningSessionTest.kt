package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Approval
import com.kasthuri.jarvis.agent.Consent
import com.kasthuri.jarvis.agent.EarlyGate
import com.kasthuri.jarvis.agent.EnglishLines
import com.kasthuri.jarvis.agent.Guard
import com.kasthuri.jarvis.agent.Lines
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.agent.SecondEar
import com.kasthuri.jarvis.agent.Telugu
import com.kasthuri.jarvis.agent.TeluguLines
import com.kasthuri.jarvis.agent.Words
import com.kasthuri.jarvis.model.BackedUpPlanner
import com.kasthuri.jarvis.model.BrainSwitch
import com.kasthuri.jarvis.model.Brains
import com.kasthuri.jarvis.model.Dir
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.PlannerException
import com.kasthuri.jarvis.model.Provider
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.model.creditProblem
import com.kasthuri.jarvis.model.freeLimit
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.phone.PhoneException
import com.kasthuri.jarvis.phone.SearchEntry
import com.kasthuri.jarvis.phone.SendButton
import com.kasthuri.jarvis.service.SessionNotice
import com.kasthuri.jarvis.service.StepReader
import com.kasthuri.jarvis.stt.core.GeminiEar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What broke in the session of Dec 24, 21:09 to 21:11: a chat message stopped as a payment, English
 * steps for Telugu commands, a brain without credit asked again on every step, and early planning
 * switched off for good by one short limit. Names and places here are made up.
 */
class EveningSessionTest {
    private val whatsapp = "com.whatsapp"
    private val telegram = "org.telegram.messenger"

    private fun el(id: Int, name: String, ref: String = "", role: String = "button", editable: Boolean = false, top: Int = id * 100, pkg: String = whatsapp) =
        Element(id, role, name, ref, 0, top, 900, top + 90, editable, toggle = false, pkg = pkg)

    private fun screen(vararg els: Element, pkg: String = whatsapp, pkgs: List<String> = listOf(pkg)) =
        Screen(1000, 2400, els.toList(), "App", pkg, keyboard = true, jpeg = null, takenAt = 1L, pkgs = pkgs)

    private fun box(id: Int = 9, name: String = "Message", ref: String = "entry", pkg: String = whatsapp) =
        el(id, name, ref, role = "field", editable = true, pkg = pkg)

    private val hi = Move.Type("hi", submit = true, sensitive = true, to = "Ravi")

    // ---- 1. A chat message goes out, a payment never does ----

    @Test fun aMessageInAWhatsAppChatIsNotAPayment() {
        val chat = screen(el(1, "Ravi", "conversation_contact_name"), el(2, "Payment", "input_attach_payment"), el(3, "Camera", "camera_btn"), box(), el(10, "Voice message", "send"))
        assertFalse(Guard.paymentAction(hi, chat))
        assertFalse("the words of the chat don't matter either", Guard.paymentAction(hi, screen(el(1, "can you send money for the tickets", role = "text"), el(2, "Pay", "pay_btn"), box())))
        assertFalse("a draft in the box is still a chat", Guard.paymentAction(hi, screen(el(2, "Payment"), box(name = "Message: pay the rent"))))
        assertFalse(Guard.paymentAction(hi, screen(el(2, "Payment", pkg = "com.whatsapp.w4b"), box(pkg = "com.whatsapp.w4b"), pkg = "com.whatsapp.w4b")))
        assertNotNull("it still asks first", Guard.check(hi, chat))
    }

    @Test fun thePaymentButtonInAChatStaysForbidden() {
        val chat = screen(el(2, "Payment", "input_attach_payment"), box(), el(10, "Send payment", "send"))
        assertTrue(Guard.paymentAction(Move.Tap(2), chat))
        assertTrue(Guard.paymentAction(Move.TapAt(450, 100), chat))
        assertTrue(Guard.paymentAction(Move.Tap(10), chat))
        assertTrue(Guard.paymentAction(Move.Tap(1), screen(el(1, "Pay"), box())))
    }

    @Test fun whatsAppsPaymentScreensStillStop() {
        val amount = el(1, "0", "send_payment_amount", role = "field", editable = true)
        val note = el(2, "Add a message", "send_payment_note", role = "field", editable = true)
        for (move in listOf(hi, Move.Type("500"), Move.Type("500", submit = true))) {
            assertTrue("amount and note", Guard.paymentAction(move, screen(amount, note, el(3, "Next"))))
            assertTrue("only the note", Guard.paymentAction(move, screen(note, el(3, "Next"), el(4, "Payment"))))
            assertTrue("only the amount", Guard.paymentAction(move, screen(amount, el(3, "Next"))))
            for (page in listOf("Enter UPI PIN", "Pay now", "Select payment method", "Checkout", "యూపీఐ పిన్")) {
                assertTrue(page, Guard.paymentAction(move, screen(el(1, page), box())))
            }
        }
        assertTrue("a box that isn't the chat's", Guard.paymentAction(hi, screen(el(1, "Send money"), box(ref = "search_input", name = "Search"))))
        assertTrue("two boxes", Guard.paymentAction(hi, screen(el(1, "Payment"), box(), box(id = 8))))
        assertTrue("no box at all", Guard.paymentAction(hi, screen(el(1, "Payment"))))
    }

    @Test fun otherAppsKeepTheStrictCheck() {
        assertTrue("a shop with a box named like a chat's", Guard.paymentAction(hi, screen(el(1, "Pay", pkg = "shop"), box(pkg = "shop"), pkg = "shop")))
        assertTrue("another app beside the chat", Guard.paymentAction(hi, screen(el(1, "Pay", pkg = "shop"), box(), pkgs = listOf(whatsapp, "shop"))))
        assertFalse("money talk in another chat app", Guard.paymentAction(hi, screen(el(1, "please pay the milkman", role = "text", pkg = telegram), box(ref = "", pkg = telegram), pkg = telegram)))
        assertTrue("a payment button there", Guard.paymentAction(hi, screen(el(1, "Pay", pkg = telegram), box(ref = "", pkg = telegram), pkg = telegram)))
        assertTrue("a note next to it", Guard.paymentAction(hi, screen(el(1, "please pay", role = "text", pkg = telegram), box(ref = "", name = "Add a message", pkg = telegram), pkg = telegram)))
    }

    @Test fun theChatsOwnSendButtonIsFound() {
        fun view(desc: String, id: String = "", editable: Boolean = false, top: Int = 2000, text: String = "") =
            SearchEntry.View(text, desc, "", id, editable, top, 100, 100)
        val field = view("Message", "com.whatsapp:id/entry", editable = true)
        assertEquals(2, SendButton.beside(0, listOf(field, view("Payment", "com.whatsapp:id/pay"), view("Send", "com.whatsapp:id/send"))))
        assertEquals("by its id when it has no name", 1, SendButton.beside(0, listOf(field, view("", "com.whatsapp:id/send"))))
        assertEquals("in Telugu", 1, SendButton.beside(0, listOf(field, view("పంపు", "x"))))
        assertEquals("never a payment", -1, SendButton.beside(0, listOf(field, view("Send payment", "com.whatsapp:id/send"), view("Send money"), view("Voice message", "com.whatsapp:id/send"))))
        assertEquals("not one elsewhere on screen", -1, SendButton.beside(0, listOf(field, view("Send", top = 300))))
        assertEquals("two of them is unclear", -1, SendButton.beside(0, listOf(field, view("Send"), view("Send"))))
        assertEquals(-1, SendButton.beside(-1, listOf(view("Send"))))
    }

    // ---- 2. Telugu in, Telugu out ----

    private class Phone(private val pages: Map<String, Screen> = emptyMap()) : PhoneControl {
        var front = "home"
        var fail = false
        val done = mutableListOf<Move>()
        private var n = 0L
        override suspend fun capture(includeImage: Boolean): Screen = pages[front] ?: run {
            val els = (1..8).map { Element(it, "button", "$front $it", "", 0, it * 100 + (done.size % 7), 900, it * 100 + 90, editable = false, toggle = false) }
            Screen(1000, 2400, els, front, front, keyboard = false, jpeg = null, takenAt = ++n)
        }
        override suspend fun perform(move: Move, screen: Screen) {
            if (fail) throw PhoneException("The touch was interrupted")
            done.add(move)
            if (move is Move.Launch) front = move.app
            if (move is Move.Search) front = move.app + " results"
        }
        override suspend fun fingerprint() = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("Maps", "Maps"), AppMatch.App("WhatsApp", whatsappPkg), AppMatch.App("Swiggy", "Swiggy"))
        override suspend fun isPaymentApp(name: String) = name == "PhonePe"
        private val whatsappPkg = "com.whatsapp"
    }

    private class Script(vararg rounds: List<Move>) : Planner {
        override val name = "script"
        private val left = ArrayDeque(rounds.toList())
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            (left.removeFirstOrNull() ?: listOf(Move.Finish(""))).forEach { onMove(it) }
        }
    }

    private class Seen(val phone: Phone) {
        val statuses = mutableListOf<AgentStatus>()
        val steps = mutableListOf<Pair<String, String>>()
        val spoken = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val goals = mutableListOf<String>()
        lateinit var pilot: Pilot
        /** Everything the user reads or hears about the task, without what was heard or typed. */
        fun told() = spoken + statuses.filter { it.phase != Phase.LISTENING }.flatMap { listOf(it.label, it.progress?.label.orEmpty()) } +
            steps.map { it.first } + goals
    }

    private fun play(phone: Phone, brain: Planner, teluguVoice: Boolean = true, askTimeoutMs: Long = 5000, askFirst: Boolean = true, body: suspend Seen.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val seen = Seen(phone)
        seen.pilot = Pilot(
            phone, brain, scope, onStatus = { seen.statuses.add(it) }, log = { seen.logs.add(it) }, selfPkg = "com.kasthuri.jarvis",
            onStep = { a, b -> seen.steps.add(a to b) }, clock = { System.nanoTime() / 1_000_000 }, speak = { seen.spoken.add(it) },
            onGoalEnd = { t, l -> seen.goals.add(t); seen.goals.addAll(l) }, askTimeoutMs = askTimeoutMs, askFirst = askFirst,
        )
        seen.pilot.speaksTelugu = teluguVoice
        try {
            seen.body()
        } finally {
            seen.pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun until(what: String, test: () -> Boolean) {
        repeat(600) { if (test()) return; delay(10) }
        throw AssertionError("never happened: $what")
    }

    private suspend fun Seen.idle() = until("the task ends") { !pilot.busy && statuses.isNotEmpty() }

    private val latin = Regex("[A-Za-z]{2,}")
    private val names = setOf("Maps", "WhatsApp", "Swiggy", "Ravi", "petrol", "pump", "hi", "biryani", "PIN", "AI", "home", "PhonePe")

    /** No English left in [text] once app names and typed words are taken out. */
    private fun assertTelugu(text: String) {
        val left = latin.findAll(text).map { it.value }.filter { it !in names }.toList()
        assertTrue("English in “$text”: $left", left.isEmpty())
        assertTrue("no Telugu in “$text”", text.isEmpty() || Telugu.has(text) || text.all { !it.isLetter() })
    }

    private val petrolEn = "Mapslona, the guruga on a petrol bungalow pinch."
    private val petrolTe = "మ్యాప్స్ లో నా దగ్గరగా ఉన్న పెట్రోల్ బంక్ చూపించు"

    @Test fun aTeluguTaskIsToldInTeluguFromTheFirstStepToTheLast() = play(
        Phone(),
        Script(
            listOf(Move.HeardAs(2), Move.Plan("I'll look in Maps."), Move.Launch("Maps")),
            listOf(Move.Search("Maps", "petrol pump")),
            listOf(Move.Tap(3)),
            listOf(Move.Finish("Shown nearby petrol pumps in Maps")),
        ),
    ) {
        pilot.onHeard(petrolTe, final = true, alsoHeard = listOf(petrolEn), ear = SecondEar(1, listOf(petrolEn, petrolTe)))
        until("done") { steps.any { it.first == "పూర్తయింది" } }
        assertEquals(listOf(Move.Launch("Maps"), Move.Search("Maps", "petrol pump"), Move.Tap(3)), phone.done)
        told().forEach(::assertTelugu)
        assertEquals(listOf("Maps తెరుస్తున్నాను.", "Maps లో petrol pump వెతుకుతున్నాను.", "పని పూర్తయింది."), spoken)
        val ended = statuses.last { it.phase == Phase.DONE }
        assertEquals("the English note isn't shown", "home 3 నొక్కాను".replace("home", "Maps results"), ended.detail)
        assertTrue("the log keeps it", logs.any { it == "Done: Shown nearby petrol pumps in Maps" })
        assertTrue(logs.none { Telugu.has(it) && it.startsWith("Done") })
    }

    @Test fun theBrainsTeluguGuessTurnsTheTaskTelugu() = play(Phone(), Script(listOf(Move.HeardAs(2), Move.Launch("Maps"), Move.Finish("")))) {
        // The phone had picked the English model's nonsense, as at 21:11:18.
        pilot.onHeard(petrolEn, final = true, alsoHeard = listOf(petrolTe), ear = SecondEar(1, listOf(petrolEn, petrolTe)))
        until("said") { "పని పూర్తయింది." in spoken }
        spoken.forEach(::assertTelugu)
        assertTrue(statuses.any { it.label == "Maps తెరుస్తున్నాను" })
    }

    @Test fun anEnglishTaskStaysEnglish() = play(
        Phone(), Script(listOf(Move.Launch("Maps")), listOf(Move.Search("Maps", "petrol pump"), Move.Finish("Shown petrol pumps"))),
    ) {
        pilot.onHeard("Show petrol pumps near me in Maps", final = true)
        until("done") { steps.any { it.first == "Done" } }
        assertEquals(listOf("Opening Maps.", "Searching Maps for petrol pump.", "Done."), spoken)
        assertTrue(told().none(Telugu::has))
        assertEquals("Shown petrol pumps", statuses.last { it.phase == Phase.DONE }.detail)
    }

    @Test fun withoutATeluguVoiceEverythingIsEnglish() = play(Phone(), Script(listOf(Move.Launch("Maps"), Move.Finish(""))), teluguVoice = false) {
        pilot.onHeard(petrolTe, final = true)
        until("done") { steps.any { it.first == "Done" } }
        assertTrue(told().none(Telugu::has))
    }

    private val chatPage = Screen(
        1000, 2400,
        listOf(
            Element(1, "text", "Ravi", "", 0, 100, 900, 190, editable = false, toggle = false, pkg = "com.whatsapp"),
            Element(2, "button", "Payment", "", 0, 2000, 100, 2090, editable = false, toggle = false, pkg = "com.whatsapp"),
            Element(3, "field", "Message", "entry", 100, 2000, 800, 2090, editable = true, toggle = false, pkg = "com.whatsapp"),
            Element(4, "button", "Camera", "", 800, 2000, 900, 2090, editable = false, toggle = false, pkg = "com.whatsapp"),
        ),
        "WhatsApp", "com.whatsapp", keyboard = true, jpeg = null, takenAt = 1L,
    )
    private val sayHi = "వాట్సాప్‌లో రవికి హాయ్ మెసేజ్ పంపు"

    @Test fun askingToSendIsInTeluguAndYesSendsIt() = play(
        Phone(mapOf("WhatsApp" to chatPage)), Script(listOf(Move.Launch("WhatsApp")), listOf(hi), listOf(Move.Finish("Sent hi"))),
    ) {
        pilot.onHeard(sayHi, final = true)
        until("asks") { statuses.lastOrNull()?.approval != null }
        val card = statuses.last().approval!!
        listOf(card.title, card.yesLabel, card.lines.noLabel, card.lines.sayYesOrNo(card.yesLabel), card.question).forEach(::assertTelugu)
        assertEquals("Ravi కి “hi” అని పంపాలా, వద్దా?", spoken.last())
        assertTrue("nothing is sent before the yes", phone.done.none { it is Move.Type })
        pilot.onHeard("అవును", final = true)
        until("sent") { hi in phone.done }
        until("done") { "పని పూర్తయింది." in spoken }
        told().forEach(::assertTelugu)
        assertTrue("the log stays English", logs.any { it == "You said yes: Send “hi”" })
    }

    @Test fun noAndSilenceAreTeluguTooAndSendNothing() {
        for (word in listOf("వద్దు", null)) play(
            Phone(mapOf("WhatsApp" to chatPage)), Script(listOf(Move.Launch("WhatsApp")), listOf(hi)), askTimeoutMs = if (word == null) 100 else 5000,
        ) {
            pilot.onHeard(sayHi, final = true)
            until("asks") { statuses.any { it.approval != null } }
            if (word != null) pilot.onHeard(word, final = true)
            idle()
            assertTrue(phone.done.none { it is Move.Type })
            told().forEach(::assertTelugu)
        }
    }

    @Test fun severalStepsAreCountedInTelugu() = play(
        Phone(),
        Script(
            listOf(Move.Steps(listOf("Maps తెరవడం", "Swiggy లో biryani వెతకడం")), Move.Launch("Maps"), Move.StepDone("Opened Maps")),
            listOf(Move.Search("Swiggy", "biryani"), Move.StepDone("")),
        ),
    ) {
        pilot.onHeard(petrolTe, final = true)
        until("done") { goals.isNotEmpty() }
        until("said") { "మొత్తం 2 స్టెప్‌లు పూర్తయ్యాయి." in spoken }
        told().forEach(::assertTelugu)
        steps.forEach { (_, detail) -> assertTrue(detail, detail in names || Telugu.has(detail)) }
        assertTrue(statuses.any { it.progress?.label == "2 లో స్టెప్ 1" })
        assertEquals("దీన్ని 2 స్టెప్‌లలో చేస్తాను. ముందుగా, Maps తెరవడం.", spoken.first())
    }

    @Test fun aShortCommandAnswersInTheLanguageOfTheTaskAtHand() = play(
        Phone(), object : Planner {
            override val name = "slow"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) = delay(60_000)
        },
    ) {
        pilot.onHeard(petrolTe, final = true)
        until("thinks") { statuses.any { it.label == "ఆలోచిస్తున్నాను" } }
        pilot.onHeard("wait", final = true)
        assertEquals("అలాగే, మీ కోసం ఎదురుచూస్తాను.", spoken.last())
        pilot.stop()
        until("stopped") { statuses.any { it.label == "ఆపేశాను" } }
        pilot.onHeard("open the pod bay doors for me", final = true)
        until("English again") { statuses.last().label == "Thinking" }
    }

    @Test fun whatWentWrongIsToldInTelugu() {
        val failing = { why: String ->
            object : Planner {
                override val name = "down"
                override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) = throw PlannerException(why)
            }
        }
        for (why in listOf("x: OpenRouter credits are too low", "x: the free limit is used up for now", "x: HTTP 500", "x: DeepSeek credits are too low")) {
            play(Phone(), failing(why)) {
                pilot.onHeard(petrolTe, final = true)
                until("told") { statuses.any { it.phase == Phase.ERROR } }
                val card = statuses.last { it.phase == Phase.ERROR }
                assertTrue(card.label + card.detail, Telugu.has(card.label) && Telugu.has(card.detail) && Telugu.has(spoken.last()))
                assertTrue("the log has the real reason", logs.any { why.substringAfter(": ") in it })
            }
            play(Phone(), failing(why)) {
                pilot.onHeard("Show petrol pumps near me", final = true)
                until("told") { statuses.any { it.phase == Phase.ERROR } }
                val card = statuses.last { it.phase == Phase.ERROR }
                assertEquals("Model problem", card.label)
                assertEquals(why, card.detail)
            }
        }
        play(Phone(), Script(listOf(Move.Launch("PhonePe")))) {
            pilot.onHeard(petrolTe, final = true)
            until("told") { statuses.any { it.phase == Phase.ERROR } }
            told().forEach(::assertTelugu)
            assertTrue(phone.done.isEmpty())
        }
    }

    private val approvals = Risk.values().flatMap { risk -> listOf(null, "Ravi").map { Approval(risk, "hi", it, "WhatsApp", if (risk == Risk.SEND) "hi" else null, lines = TeluguLines) } }

    @Test fun nothingSaidInTeluguSoundsLikeACommand() {
        val l = TeluguLines
        val said = listOf(
            l.done, l.doneAll(3), l.yourTurnAloud("Maps లో ఒకటి ఎంచుకోండి."), l.noAnswerAloud, l.notDoneAloud, l.gaveUpAloud, l.quietNow, l.talkNow,
            l.waitingAloud, l.carryingOn, l.insteadAloud, l.closedAll, l.closed(3), l.couldntClose, l.leftOpenNoAnswer, l.leftOpenAloud, l.closedOne,
            l.willRemember, l.rememberThat, l.forgot, l.nothingKept, l.triedTooOften(12, listOf("Maps తెరిచాను")), l.youLeft, l.notChanging, l.hiddenScreen,
            l.pin, l.circles(l.searchingFor("hi")), l.circles(l.openingAgain("Maps")), l.paymentsYours("PhonePe"), l.somethingWrongAloud, l.phoneRefused,
            l.countdownAloud(approvals.first().shown), l.plan(2, "Maps"),
        ) + listOf(Move.Launch("Maps"), Move.Search("Maps", "petrol pump"), Move.Split("Maps"), hi).mapNotNull(l::note) + approvals.map { it.question }
        for (line in said) {
            assertTelugu(line)
            for (part in line.split(Regex("[.?,:]")).map { it.trim() }.filter { it.isNotEmpty() } + line) {
                assertNull("“$part”", QuickCommand.match(part))
                assertTrue("“$part”", Consent.parse(part) != Consent.Answer.YES)
            }
        }
    }

    @Test fun talkBackAndTheNotificationKnowTheTeluguSteps() {
        fun acting(move: Move) = AgentStatus(Phase.ACTING, TeluguLines.label(move), lines = TeluguLines)
        assertEquals("Maps తెరుస్తున్నాను", StepReader.lineFor(acting(Move.Launch("Maps"))))
        assertEquals("Maps లో వెతుకుతున్నాను", StepReader.lineFor(acting(Move.Search("Maps", "x"))))
        for (quiet in listOf(Move.Tap(1), Move.Type("x"), hi, Move.Scroll(Dir.DOWN), Move.Look, Move.Back, Move.Pause(1))) {
            assertNull(StepReader.lineFor(acting(quiet)))
        }
        val card = approvals.first()
        val notice = SessionNotice.of(AgentStatus(Phase.CONFIRMING, card.title, approval = card, lines = TeluguLines), muted = false)
        assertEquals(listOf(SessionNotice.Button.NO, SessionNotice.Button.STOP), notice.buttons)
        assertTelugu(notice.title)
    }

    @Test fun theStepListKnowsItsHeadingsInBothLanguages() {
        for (name in listOf("Heard", "Typed", "Answered", "Done", "Your turn", "Not done", "Problem", "Refused", "Steps", "Step done", "Remembered", "Forgot", "Carry on")) {
            assertEquals(name, Lines.nameOf(TeluguLines.head(name)))
            assertEquals(name, Lines.nameOf(EnglishLines.head(name)))
        }
    }

    // ---- 3. A brain without credit isn't asked on every step ----

    private class Fake(override val name: String, var error: String? = null, private val move: Move = Move.Home) : Planner {
        var asked = 0
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            asked++
            error?.let { throw PlannerException(it) }
            onMove(move)
        }
    }

    private fun request(stuck: Boolean = false) = PlanRequest("x", false, emptyList(), Screen(1000, 2000, emptyList(), "Home", "launcher", false, null, 1L), stuck = stuck)

    @Test fun aBackupWithoutCreditRestsAfterItsFirstRefusal() = runBlocking {
        var now = 0L
        val told = mutableListOf<String>()
        val lite = Fake("lite", freeLimit(Provider.GEMINI, "lite", null))
        val deepseek = Fake("deepseek")
        val brains = BackedUpPlanner(lite, deepseek, race = false, sharesCredit = false, clock = { now }, onSwitch = { told.add("switch") }, onBack = { told.add("back") })
        // 21:09:46: the free brain is at its limit, so DeepSeek takes over.
        brains.plan(request()) { }
        now += 30_000
        brains.plan(request()) { }
        assertEquals(1 to 2, lite.asked to deepseek.asked)
        assertEquals(listOf("switch"), told)
        // 21:10:19: DeepSeek has no credit left. It was asked first at :19, :26 and :30; now only once.
        deepseek.error = creditProblem("deepseek", "in-flight requests")
        lite.error = null
        repeat(4) { now += 5_000; brains.plan(request()) { } }
        assertEquals(1 + 4 to 3, lite.asked to deepseek.asked)
        assertEquals("each said once", listOf("switch", "back"), told)
        // Stuck: the stronger model goes first, but not while it has no credit.
        brains.plan(request(stuck = true)) { }
        assertEquals(3, deepseek.asked)
        // After ten minutes it gets another chance: credit may have been added.
        now += 11 * 60_000
        deepseek.error = null
        brains.plan(request(stuck = true)) { }
        assertEquals(4, deepseek.asked)
    }

    @Test fun withBothOutTheFreeLimitIsWhatTheUserHears() = runBlocking {
        val lite = Fake("lite", freeLimit(Provider.GEMINI, "lite", null))
        val deepseek = Fake("deepseek", creditProblem("deepseek", ""))
        val told = mutableListOf<String>()
        val brains = BackedUpPlanner(lite, deepseek, race = false, sharesCredit = false, clock = { 0L }, onSwitch = { told.add("switch") })
        val error = runCatching { brains.plan(request()) { } }.exceptionOrNull()
        assertTrue(error?.message.orEmpty(), error?.message.orEmpty().contains("limit is used up"))
        assertTrue("DeepSeek never answered, so nobody is told it took over", told.isEmpty())
    }

    @Test fun theChangeOfBrainIsSaidInTheTasksLanguage() {
        val pick = Brains.Pick(Brains.Brain("gemini-3.5-flash-lite", Provider.GEMINI), Brains.Brain("deepseek/deepseek-v4.1-flash-1214", Provider.OPENROUTER), race = false)
        val flipped = Brains.Pick(pick.backup!!, pick.main, race = false)
        assertEquals("Your DeepSeek has no credit left, so I'm back on the free Google brain.", BrainSwitch.backMessage(pick))
        for (p in listOf(pick, flipped)) for (why in listOf("today's free limit is used up", "limit is used up", creditProblem("x", ""), "HTTP 503")) {
            val said = BrainSwitch.message(p, why, telugu = true)!!
            assertTrue(said, Telugu.has(said) && ("DeepSeek" in said || "Google AI" in said))
            val notice = BrainSwitch.notice(p, why, telugu = true)!!
            assertTrue(Telugu.has(notice.title) && Telugu.has(notice.detail))
            assertFalse(Telugu.has(BrainSwitch.message(p, why)!!))
        }
        assertTrue(Telugu.has(BrainSwitch.backMessage(pick, telugu = true)!!))
        assertNull(QuickCommand.match(BrainSwitch.backMessage(pick, telugu = true)!!))
    }

    // ---- 4. A short limit is a short rest ----

    private fun heard(quota: Boolean = false, today: Boolean = false, slow: Boolean = false) =
        SecondEar(1, listOf("a"), answered = !quota && !slow, ms = 1700, slow = slow, quotaUsedUp = quota, today = today)

    @Test fun afterAMinutesLimitEarlyPlanningComesBack() {
        var now = 0L
        val g = EarlyGate(sharedKey = true, clock = { now })
        assertNotNull(g.heard(heard(quota = true), together = true))
        assertNull("the same limit told by the plan too isn't a second one", g.refused())
        assertNotNull(g.closed())
        now += EarlyGate.LIMIT_REST_MS + 1
        assertNull(g.closed())
        // Again and again: it rests longer each time, so it can't keep getting in the way.
        assertNotNull(g.refused())
        now += EarlyGate.LIMIT_REST_MS + 1
        assertNotNull(g.closed())
        now += EarlyGate.LIMIT_REST_MS
        assertNull(g.closed())
        repeat(20) { g.refused(); now += 1 }
        now += EarlyGate.LONGEST_REST_MS
        assertNull(g.closed())
    }

    @Test fun onlyTheDaysLimitEndsItForTheSession() {
        var now = 0L
        for (end in listOf<(EarlyGate) -> Unit>({ it.heard(heard(quota = true, today = true), together = false) }, { it.refused(today = true) }, { it.lowCredit() })) {
            val g = EarlyGate(sharedKey = true, clock = { now })
            end(g)
            now += 24 * 60 * 60_000L
            assertNotNull(g.closed())
        }
        val slow = EarlyGate(sharedKey = true, clock = { now })
        assertNotNull(slow.heard(heard(slow = true), together = true))
        assertNotNull(slow.closed())
        now += EarlyGate.REST_MS + 1
        assertNull("one slow answer isn't for good either", slow.closed())
    }

    @Test fun theHearingTellsADaysLimitFromAMinutes() {
        val server = MockWebServer()
        fun quota(id: String) = MockResponse().setResponseCode(429).setBody("""{"error":{"message":"You exceeded your current quota","details":[{"violations":[{"quotaId":"$id"}]}]}}""")
        server.enqueue(quota("GenerateRequestsPerMinutePerProjectPerModel-FreeTier"))
        server.enqueue(quota("GenerateRequestsPerDayPerProjectPerModel-FreeTier"))
        server.start()
        try {
            val ear = GeminiEar("k", url = server.url("/hear").toString())
            val results = List(2) { ear.hear(FloatArray(8000), listOf("a"), emptyList(), englishOnly = false) as GeminiEar.Result.Failed }
            assertEquals(listOf(GeminiEar.Trouble.QUOTA, GeminiEar.Trouble.QUOTA), results.map { it.kind })
            assertEquals(listOf(false, true), results.map { it.today })
        } finally {
            server.shutdown()
        }
    }
}
