package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Approval
import com.kasthuri.jarvis.agent.Chat
import com.kasthuri.jarvis.agent.Consent
import com.kasthuri.jarvis.agent.Delivery
import com.kasthuri.jarvis.agent.EnglishLines
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.Question
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.agent.SameWords
import com.kasthuri.jarvis.agent.SecondEar
import com.kasthuri.jarvis.agent.Telugu
import com.kasthuri.jarvis.agent.TeluguLines
import com.kasthuri.jarvis.agent.Utterance
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.AnswerCheck
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.MoveCodec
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sending a WhatsApp message by voice, from the spoken command to the message going out, on a
 * make-believe WhatsApp. The answers are those of the session of Dec 24, 21:49 to 21:50, where a
 * clear "send it, bro" started a new task, eight times over. The names are made up.
 */
class WhatsAppSendTest {

    /** WhatsApp as Jarvis sees it: a list of chats, its search, and open chats. */
    private class WhatsApp(var page: String = "home", val telugu: Boolean = false) : PhoneControl {
        val sent = mutableListOf<Pair<String, String>>()
        val searched = mutableListOf<String>()
        /** The lines of each chat, oldest first. */
        val chats = mutableMapOf<String, MutableList<String>>()
        /** Words left in the message box. */
        var box = ""
        /** What pressing Send does: the real thing, nothing at all, or a send whose line never shows. */
        var sendWorks = true
        var showsLines = true
        private var shots = 0L
        private fun el(id: Int, role: String, name: String, ref: String, top: Int, left: Int = 0, right: Int = 1000, editable: Boolean = false) =
            Element(id, role, name, ref, left, top, right, top + 90, editable, toggle = false, pkg = if (page == "home") "home" else "com.whatsapp")

        override suspend fun capture(includeImage: Boolean): Screen {
            val els = when (page) {
                "home" -> (1..6).map { el(it, "button", "App $it", "", it * 200) }
                "list" -> listOf(
                    el(1, "button", "Ask or search", "search_bar", 200), el(2, "button", "Latha", "row", 400),
                    el(3, "button", "+91 90000 00001 (You)", "row", 600), el(4, "button", "New chat", "fab", 1900),
                )
                "search" -> listOf(
                    el(1, "field", searched.lastOrNull()?.let { "Search: $it" } ?: "Search", "search_input", 100, editable = true),
                    el(2, "button", "Latha", "row", 400), el(3, "button", "+91 90000 00001 (You)", "row", 600), el(4, "button", "Back", "back", 1900),
                )
                else -> listOf(
                    el(1, "button", "Back", "whatsapp_toolbar_home", 100, right = 100),
                    el(2, "button", page + (if ("(You)" in page) " · Message yourself" else " · online"), "conversation_contact", 100, left = 120, right = 700),
                    el(3, "button", "Video call", "", 100, left = 720, right = 800),
                ) + chats[page].orEmpty().takeLast(8).mapIndexed { i, line -> el(10 + i, "button", "$line · 10:16 AM", "", 400 + i * 150) } + listOf(
                    el(5, "button", "Payment", "pay", 1900, right = 100),
                    el(4, "field", if (box.isEmpty()) "Message" else "Message: $box", "entry", 1900, left = 100, right = 800, editable = true),
                )
            }
            val pkg = if (page == "home") "home" else "com.whatsapp"
            return Screen(1000, 2000, els, if (page == "home") "Home" else "WhatsApp", pkg, keyboard = false, jpeg = null, takenAt = ++shots)
        }

        override suspend fun perform(move: Move, screen: Screen) {
            when (move) {
                is Move.Launch -> page = "list"
                Move.Back -> page = "list"
                is Move.Tap -> page = when {
                    page == "list" && move.id == 1 -> "search"
                    page in setOf("list", "search") && move.id in 2..3 -> screen.element(move.id)!!.name
                    else -> page
                }
                is Move.Type -> if (page == "search") {
                    assertFalse("search needs no Enter", move.submit)
                    searched.add(move.text)
                } else {
                    box = move.text
                    if (move.submit && sendWorks) {
                        sent.add(page to box)
                        if (showsLines) chats.getOrPut(page) { mutableListOf() }.add(box)
                        box = ""
                    }
                }
                else -> Unit
            }
        }

        override suspend fun fingerprint() = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("WhatsApp", "com.whatsapp"), AppMatch.App("Maps", "maps"))
    }

    private val own = "+91 90000 00001 (You)"
    private fun hi(self: Boolean = false, to: String = "Latha") = Move.Type("హాయ్", submit = true, sensitive = true, to = to, self = self)
    private val toLatha = "వాట్సాప్‌లో లతకి హాయ్ మెసేజ్ పంపు"
    private val toMe = "వాట్సాప్‌లో నాకు హాయ్ మెసేజ్ పంపు"

    /** The brain: [plan] makes the moves, [meaning] stands in for its reading of an answer. */
    private class Brain(val ms: Long = 60, val meaning: (List<String>) -> Consent.Meaning? = { null }, val plan: (PlanRequest) -> List<Move>) : Planner {
        override val name = "brain"
        val plans = mutableListOf<PlanRequest>()
        val answers = mutableListOf<List<String>>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            val check = request.answer
            if (check != null) answers.add(check.lines) else plans.add(request)
            delay(ms)
            if (check != null) onMove(Move.Answered(meaning(check.lines) ?: throw PlannerException("no answer")))
            else plan(request).forEach { onMove(it) }
        }
    }

    private class Heard(val said: String?, val ms: Long, val means: Consent.Meaning? = null, val telugu: Boolean = false, val sameAs: Int = 0)

    private inner class Run(val phone: WhatsApp, val brain: Brain, scope: CoroutineScope, askMs: Long) {
        val logs = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        val statuses = mutableListOf<AgentStatus>()
        /** What Gemini makes of each sentence it gets, in order; it runs out of time when there is none. */
        val gemini = ArrayDeque<Heard>()
        var geminiCalls = 0
        private val line = Mutex()
        val pilot = Pilot(
            phone, brain, scope, onStatus = { statuses.add(it) }, onStep = { a, b -> shown.add("$a $b") }, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis",
            clock = { System.nanoTime() / 1_000_000 }, speak = { spoken.add(it) }, askTimeoutMs = askMs,
        )
        private var current: Heard? = null
        val desk = SentenceDesk(
            hear = { _, _, _, asked ->
                val h = current!!
                if (h.said == null) GeminiEar.Result.Failed("no answer within ${h.ms} ms", GeminiEar.Trouble.SLOW)
                else GeminiEar.Result.Heard(h.said, true, h.ms, h.sameAs, h.means.takeIf { asked != null }, h.telugu)
            },
            background = { work ->
                scope.launch {
                    line.withLock {
                        geminiCalls++
                        val h = gemini.removeFirstOrNull() ?: Heard(null, 5000)
                        delay(h.ms)
                        current = h
                        work()
                    }
                }
            },
            main = { it() }, clock = { System.nanoTime() / 1_000_000 }, apps = { emptyList() }, muted = { false },
            soundsLikeMe = { _, _ -> false }, ownVoice = { _, _ -> false },
            onWaiting = { id, lines, may -> pilot.onGuess(id, lines, may) }, onUnheard = { pilot.onUnheard(it) },
            onFinal = { text, others, ear -> pilot.onHeard(text, final = true, alsoHeard = others, ear = ear) },
            onNote = { logs.add(it) }, question = { pilot.question },
        )

        /** What the user reads as the steps, one line each. */
        val shown = mutableListOf<String>()

        /** One spoken sentence, as the phone's two models wrote it: [english] is the line of the one that knows only English. */
        fun hear(english: String, telugu: String, over: String? = null) = desk.sentence(FloatArray(16_000), english, telugu, english, telugu, over)

        /** One spoken sentence, as the phone's two models wrote it. */
        fun say(picked: String, other: String? = null, over: String? = null) = desk.sentence(FloatArray(16_000), picked, other, other, picked, over)
        val asking get() = pilot.question != null
        val asks get() = logs.count { it.startsWith("Asking:") }
    }

    private fun run(brain: Brain, phone: WhatsApp = WhatsApp(), askMs: Long = 8000, body: suspend Run.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val r = Run(phone, brain, scope, askMs)
        try {
            r.body()
        } catch (e: AssertionError) {
            throw AssertionError("${e.message}\n" + r.logs.joinToString("\n"), e)
        } finally {
            r.pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun until(what: String, ms: Long = 7000, test: () -> Boolean) {
        val end = System.nanoTime() / 1_000_000 + ms
        while (System.nanoTime() / 1_000_000 < end) {
            if (test()) return
            delay(5)
        }
        throw AssertionError("never happened: $what")
    }

    /** Opens the chat the user asked for and asks there, as a good brain does. */
    private fun sends(meaning: (List<String>) -> Consent.Meaning? = { null }) = Brain(meaning = meaning) { r ->
        when {
            r.history.any { it.first is Move.Type && it.second.startsWith("ok") } -> listOf(Move.Finish("హాయ్ పంపాను"))
            r.screen.pkg == "home" -> listOf(Move.Launch("WhatsApp"))
            r.screen.elements.none { it.ref == "entry" } -> listOf(Move.Tap(2))
            else -> listOf(hi())
        }
    }

    private suspend fun Run.commandTo(text: String) {
        pilot.onTyped(text)
        until("it asks") { asking }
    }

    // ---- What the card says always works, at once ----

    @Test fun theWordsOnTheCardAndNaturalYesesSendAtOnceWithoutAnyAi() {
        for (yes in listOf("పంపు", "పంపు బ్రో", "పంపబ్రో", "పంపండి", "అవును పంపు", "అవును చెయ్యి", "అవును", "avunu pampu")) run(sends()) {
            commandTo(toLatha)
            val before = System.nanoTime()
            say(yes, "Come to grow.")
            until("$yes sends") { phone.sent.isNotEmpty() }
            val took = (System.nanoTime() - before) / 1_000_000
            assertEquals(listOf("Latha" to "హాయ్"), phone.sent)
            assertEquals("no AI for $yes", 0, brain.answers.size + geminiCalls)
            assertTrue("$yes took $took ms", took < 400)
        }
    }

    @Test fun theOtherModelsLineCountsWhenItIsTheCardsWord() = run(sends()) {
        commandTo(toLatha)
        say("Come to grow.", "పంపబ్రో")
        until("sent") { phone.sent.isNotEmpty() }
        assertEquals(0, brain.answers.size + geminiCalls)
    }

    @Test fun theEnglishCardTakesItsOwnWordToo() = run(sends()) {
        commandTo("Send hi to Latha on WhatsApp")
        assertEquals("Should I send “హాయ్” to Latha?", spoken.last())
        assertEquals("Send", statuses.last().approval!!.yesLabel)
        say("Send bro.")
        until("sent") { phone.sent.isNotEmpty() }
        assertEquals(0, brain.answers.size + geminiCalls)
    }

    @Test fun everyCardUnderstandsItsButtonsInBothLanguages() {
        for (lines in listOf(EnglishLines, TeluguLines)) for (risk in Risk.values()) {
            val a = Approval(risk, "x", "Latha", "WhatsApp", if (risk == Risk.SEND) "x" else null, lines = lines)
            val q = Question(a.question, a.summary, a.yesLabel, lines.noLabel)
            assertEquals("$risk ${a.yesLabel}", Consent.Answer.YES, q.settles(a.yesLabel))
            assertEquals(Consent.Answer.NO, q.settles(lines.noLabel))
            assertNull("the question itself is no answer: ${a.question}", q.settles(a.question))
        }
    }

    @Test fun aRefusalThatSoundsLikeTheButtonIsNeverAYes() {
        val q = Question("", "", TeluguLines.yesLabel(Risk.SEND), TeluguLines.noLabel)
        for (no in listOf("పంపకు", "పంపకు బ్రో", "పంపొద్దు", "పంపవద్దు", "పంపొద్దు బ్రో", "పంపలేదు", "పంపాలా", "వద్దు పంపకు", "పంపు వద్దు", "పంపడం వద్దు", "don't send", "not send", "ఆ పంపకు", "అవును పంపకు", "ఆ వద్దు పంపు")) {
            assertTrue(no, q.settles(no) != Consent.Answer.YES)
        }
    }

    // ---- Answers the phone wrote down badly ----

    private val yesInAnyWords = { lines: List<String> -> if (lines.any { it in setOf("పంపుగ్రో", "వెల్లు", "go do it right") }) Consent.Meaning.YES else Consent.Meaning.UNCLEAR }

    @Test fun aBadlyWrittenYesIsUnderstoodEvenWhenGeminiFails() = run(sends(yesInAnyWords)) {
        commandTo(toLatha)
        gemini.add(Heard(null, 600))
        val before = System.nanoTime()
        say("పంపుగ్రో", "Omko Gro,")
        until("sent") { phone.sent.isNotEmpty() }
        assertTrue("the brain's reading was ready by then", (System.nanoTime() - before) / 1_000_000 < 900)
        assertEquals(1, brain.answers.size)
        assertEquals("one question, no new task", 1, asks)
    }

    @Test fun geminiHearsTheAnswerAsAnAnswer() = run(sends()) {
        commandTo(toLatha)
        gemini.add(Heard("go do it right", 150, Consent.Meaning.YES))
        say("Go to eat right", "గో టు")
        until("sent") { phone.sent.isNotEmpty() }
        assertEquals(1, asks)
    }

    @Test fun nonsenseSendsNothingStartsNothingAndTheQuestionStays() = run(sends { Consent.Meaning.UNCLEAR }) {
        commandTo(toLatha)
        val plans = brain.plans.size
        for ((picked, other) in listOf("Bumble," to "అంత", "ఆలలు" to "Oh la la", "Umbrella" to "వంద")) {
            gemini.add(Heard(null, 200))
            say(picked, other)
            delay(400)
            assertTrue("still asking", asking)
        }
        assertTrue(phone.sent.isEmpty())
        assertEquals("no new task", plans, brain.plans.size)
        assertEquals("asked once", 1, asks)
        assertEquals("told once how to answer", 1, spoken.count { "అర్థం కాలేదు" in it })
        say("పంపు")
        until("sent") { phone.sent.isNotEmpty() }
    }

    @Test fun withNoAiAtAllTheCardStillWorks() = run(sends()) {
        commandTo(toLatha)
        gemini.add(Heard(null, 50))
        say("వెల్లు", "Beloo!")
        until("told") { spoken.any { "అర్థం కాలేదు" in it } }
        assertTrue(phone.sent.isEmpty() && asking)
        pilot.approve()
        until("sent") { phone.sent.isNotEmpty() }
    }

    @Test fun noAndSilenceSendNothing() {
        for (no in listOf("వద్దు", "వదుో", "పంపకు", "no")) run(sends()) {
            commandTo(toLatha)
            say(no, "What do")
            until("dropped") { !asking && !pilot.busy }
            assertTrue(phone.sent.isEmpty())
            assertEquals(0, brain.answers.size + geminiCalls)
        }
        run(sends { Consent.Meaning.NO }) {
            commandTo(toLatha)
            say("పంపొద్దు బ్రో", "Ponder bro")
            until("dropped") { !asking && !pilot.busy }
            assertTrue(phone.sent.isEmpty())
        }
        run(sends(), askMs = 300) {
            commandTo(toLatha)
            until("time runs out") { !asking && !pilot.busy }
            assertTrue(phone.sent.isEmpty())
        }
    }

    @Test fun anAnswerSaidInTimeCountsThoughItsMeaningComesLater() = run(sends(yesInAnyWords), askMs = 500) {
        commandTo(toLatha)
        delay(350)
        gemini.add(Heard("పంపేయ్ రా", 700, Consent.Meaning.YES))
        say("వెల్లు", "Beloo!")
        until("sent") { phone.sent.isNotEmpty() }
    }

    // ---- The right person ----

    /** A brain that got it wrong as in the log: another person's chat is open and it wants to send there. */
    private fun mistaken(self: Boolean) = Brain { r ->
        when {
            r.history.any { it.first is Move.Type && it.second.startsWith("ok") } -> listOf(Move.Finish(""))
            r.history.lastOrNull()?.second?.contains("their own chat") == true -> listOf(Move.Back)
            r.screen.elements.any { it.ref == "row" } -> listOf(Move.Tap(3))
            else -> listOf(hi(self = self || "(You)" in r.screen.elements[1].name))
        }
    }

    @Test fun aMessageToMyselfIsNeverOfferedInAnotherChat() {
        for (self in listOf(true, false)) run(mistaken(self), WhatsApp(page = "Latha")) {
            commandTo(toMe)
            assertEquals("మీ సొంత చాట్ కి “హాయ్” అని పంపాలా, వద్దా?", spoken.last())
            assertEquals("Latha's chat was never offered", 1, asks)
            say("పంపు")
            until("sent") { phone.sent.isNotEmpty() }
            assertEquals(listOf(own to "హాయ్"), phone.sent)
        }
    }

    @Test fun aComplaintCorrectsTheSameTask() {
        val brain = Brain(meaning = { Consent.Meaning.CHANGE }) { r ->
            val toSelf = "నాకు" in r.goal
            when {
                r.history.any { it.first is Move.Type && it.second.startsWith("ok") } -> listOf(Move.Finish(""))
                r.screen.elements.any { it.ref == "row" } -> listOf(Move.Tap(if (toSelf) 3 else 2))
                toSelf && "Latha" in r.screen.elements[1].name -> listOf(Move.Back)
                else -> listOf(hi(self = toSelf))
            }
        }
        run(brain, WhatsApp(page = "Latha")) {
            commandTo(toLatha)
            assertEquals("Latha కి “హాయ్” అని పంపాలా, వద్దా?", spoken.last())
            gemini.add(Heard(null, 300))
            say("ఎవరికి పంపమని చెప్పా నేను నాకు పంపమని చెప్పా", null)
            until("asks for the own chat") { asks == 2 && asking }
            assertEquals("మీ సొంత చాట్ కి “హాయ్” అని పంపాలా, వద్దా?", spoken.last())
            assertTrue("the brain knows it was corrected", this.brain.plans.last().history.any { "corrected" in it.second })
            say("పంపబ్రో")
            until("sent") { phone.sent.isNotEmpty() }
            assertEquals(listOf(own to "హాయ్"), phone.sent)
        }
    }

    @Test fun aNameTheUserDidntSayIsCheckedByNameOnlyWhenTheBrainInsists() = run(
        Brain { r -> if (r.history.any { it.first is Move.Type && it.second.startsWith("ok") }) listOf(Move.Finish("")) else listOf(hi()) }, WhatsApp(page = "Latha"),
    ) {
        commandTo("వాట్సాప్‌లో మా అక్కకి హాయ్ పంపు")
        assertTrue(spoken.last(), "Latha" in spoken.last() && "వినిపించలేదు" in spoken.last())
        assertTrue(brain.plans[1].history.any { "didn't say" in it.second })
    }

    @Test fun namesMatchBySoundInAnyWording() {
        for ((title, said) in listOf("Latha" to toLatha, "Latha" to "message latha", "Ravi Kumar" to "రవికి హాయ్ చెప్పు", "Ravi" to "Ravi tho", "Suresh Anna" to "సురేష్‌తో మాట్లాడాలి")) {
            assertTrue("$title in $said", Chat.named(title, said))
        }
        for ((title, said) in listOf("Latha" to toMe, "Latha" to "send hi to myself", "Ravi" to "send hi to me on whatsapp", "Suresh" to toLatha)) {
            assertFalse("$title in $said", Chat.named(title, said))
        }
    }

    // ---- Search is not sending ----

    @Test fun searchingForAChatIsNotAskedAbout() {
        val brain = Brain { r ->
            when {
                r.history.any { it.second.startsWith("ok") && (it.first as? Move.Type)?.sensitive == true } -> listOf(Move.Finish(""))
                r.screen.elements.any { it.ref == "search_bar" } -> listOf(Move.Tap(1), Move.Type("You", submit = true))
                r.screen.elements.any { it.ref == "search_input" } -> listOf(Move.Tap(3))
                else -> listOf(hi(self = true))
            }
        }
        run(brain, WhatsApp(page = "list")) {
            commandTo(toMe)
            assertEquals(listOf("You"), phone.searched)
            assertEquals("only the message is asked about", 1, asks)
            assertTrue(phone.sent.isEmpty())
        }
    }

    @Test fun wordsForASearchNeverGoOutAsAMessage() = run(Brain { listOf(Move.Type("నాకే", submit = true)) }, WhatsApp(page = "Latha")) {
        pilot.onTyped(toMe)
        until("it stops and says what is missing") { statuses.lastOrNull()?.canResume == true }
        assertEquals(0, asks)
        assertTrue(phone.sent.isEmpty())
        assertTrue(spoken.last(), "ఎవరికో" in spoken.last())
        assertTrue("it doesn't go on by itself", !pilot.busy)
    }

    // ---- No loops ----

    @Test fun theSameQuestionAgainAndAgainEndsWithOneLine() {
        val brain = Brain(meaning = { Consent.Meaning.CHANGE }) { r -> listOf(Move.Type("మాట ${r.goal.lines().size}", submit = true, sensitive = true, to = "Latha")) }
        run(brain, WhatsApp(page = "Latha")) {
            commandTo(toLatha)
            repeat(3) { n ->
                gemini.add(Heard(null, 100))
                say("అది కాదు $n లతకి వేరేది", "Adi")
                until("moves on") { asks == n + 2 || statuses.last().canResume }
            }
            until("stops") { statuses.last().canResume }
            assertEquals(Pilot.MAX_ASKS, asks)
            assertTrue(phone.sent.isEmpty())
            assertTrue(spoken.last(), "ఎవరికో" in spoken.last())
        }
    }

    @Test fun theStepJustCorrectedIsNotAskedAgainAsItWas() = run(Brain(meaning = { Consent.Meaning.CHANGE }) { listOf(hi()) }, WhatsApp(page = "Latha")) {
        commandTo(toLatha)
        gemini.add(Heard(null, 100))
        say("లతకి కాదు బ్రో", "Lata")
        until("stops") { statuses.last().canResume }
        assertEquals(1, asks)
        assertTrue(phone.sent.isEmpty())
    }

    // ---- The session of Dec 25, 09:22 ----

    /** A brain that writes Telugu only when the request tells it to, and goes to the user's own chat. */
    private fun toOwnChat(meaning: (List<String>) -> Consent.Meaning? = { null }, afterNo: (PlanRequest) -> List<Move> = { listOf(hi(self = true)) }) =
        Brain(meaning = meaning) { r ->
            val rules = Brief.extras(r).any { "Telugu script" in it && !it.startsWith("TYPED") } && (Telugu.has(r.goal) || "SPOKEN IN TELUGU" in Brief.user(r))
            val telugu = rules || r.guesses.isNotEmpty()
            val which = if (r.guesses.size > 1) listOf(Move.HeardAs(2)) else emptyList()
            which + when {
                r.history.any { it.first is Move.Type && it.second.startsWith("ok") } -> listOf(Move.Finish(if (telugu) "మీకు హాయ్ పంపాను" else "Sent hi to you"))
                r.history.any { "not done" in it.second } -> afterNo(r)
                r.screen.pkg == "home" -> listOf(Move.Plan(if (telugu) "వాట్సాప్‌లో మీకు హాయ్ పంపుతాను." else "I'll send you hi on WhatsApp."), Move.Launch("WhatsApp"))
                r.screen.elements.none { it.ref == "entry" } -> listOf(Move.Tap(3))
                else -> listOf(hi(self = true))
            }
        }

    private val ownAloud = "మీ సొంత చాట్ కి “హాయ్” అని పంపాలా, వద్దా?"

    @Test fun theMorningSessionGoesInTeluguAndSendsOnTheFirstYes() = run(toOwnChat({ Consent.Meaning.NO })) {
        gemini.add(Heard("WhatsApp lo naku hi message pampu", 300, telugu = true, sameAs = 2))
        hear("Watch a planner, hi message, wombura.", "వాట్సాప్ లో నాకు హాయి మెసేజ్ పంప్")
        until("it asks") { asking }
        assertTrue("the early plan counts: only the letters differ", logs.any { it.startsWith("Early plan used") })
        assertTrue(spoken.toString(), spoken.any { it.startsWith("వాట్సాప్‌లో మీకు") })
        assertEquals(ownAloud, spoken.last())
        assertEquals("పంపు", statuses.last().approval!!.yesLabel)
        hear("Aapam tu.", "ఆ పంపు")
        until("sent") { phone.sent.isNotEmpty() }
        assertEquals("neither AI was needed for the yes", 0, brain.answers.size)
        assertEquals(1, geminiCalls)
        until("done") { statuses.last().phase == Phase.DONE }
        assertEquals("మీకు హాయ్ పంపాను", statuses.last().detail)
        assertTrue("every spoken line is Telugu: $spoken", spoken.all(Telugu::has))
        assertTrue("every step shown is Telugu: $shown", shown.drop(1).all(Telugu::has))
        assertEquals(listOf(own to "హాయ్"), phone.sent)
    }

    @Test fun aNoReadFromTheWrittenLinesWaitsForTheSound() {
        // The card is in English here, so its button doesn't settle "ఆ చేసెయ్", as "ఆ పంపు" wasn't on the 25th.
        run(toOwnChat({ Consent.Meaning.NO })) {
            commandTo("Send me hi on WhatsApp")
            gemini.add(Heard("ఆ చేసెయ్", 700, Consent.Meaning.YES, telugu = true))
            hear("Aa, chase it.", "ఆ చేసయ్")
            delay(500)
            assertTrue("the brain said no by now, and the question is still open", asking && brain.answers.size == 1)
            until("sent") { phone.sent.isNotEmpty() }
            assertEquals(1, asks)
        }
        // And the other way round: a yes read from the lines sends nothing when the sound says no.
        run(toOwnChat({ Consent.Meaning.YES })) {
            commandTo("Send me hi on WhatsApp")
            gemini.add(Heard("ఒద్దులే", 2600, Consent.Meaning.NO, telugu = true))
            hear("Odd duel.", "అద్దులే")
            until("dropped") { !asking && !pilot.busy }
            assertTrue(phone.sent.isEmpty())
        }
        // Without Gemini the lines are all there is.
        run(toOwnChat({ Consent.Meaning.NO })) {
            commandTo("Send me hi on WhatsApp")
            gemini.add(Heard(null, 100))
            hear("Odd duel.", "అద్దులే")
            until("dropped") { !asking && !pilot.busy }
            assertTrue(phone.sent.isEmpty())
        }
    }

    @Test fun whenOneLineSaysYesAndTheOtherNoTheSoundDecides() {
        for ((means, sends) in listOf(Consent.Meaning.YES to true, Consent.Meaning.NO to false)) run(toOwnChat()) {
            commandTo(toMe)
            gemini.add(Heard("ఆ అలాగే", 150, means))
            hear("No,", "పంపు")
            delay(60)
            assertTrue("not settled by either line", asking)
            until("settled") { !asking && !pilot.busy }
            assertEquals(sends, phone.sent.isNotEmpty())
        }
    }

    @Test fun aLoneOddWordThatGeminiCantPlaceIsNotAYes() = run(toOwnChat()) {
        commandTo("Send me hi on WhatsApp")
        gemini.add(Heard("Yash", 50, Consent.Meaning.UNCLEAR))
        hear("Yash", "యాష్")
        until("asked again") { toldAgain(spoken) }
        assertTrue(asking && phone.sent.isEmpty())
    }

    private fun toldAgain(spoken: List<String>) = spoken.any { "catch" in it || "అర్థం కాలేదు" in it }

    @Test fun aRefusedMessageDoesntComeBackByItself() {
        // The brain of the 25th: whatever is said next, it tries the same send again.
        run(toOwnChat()) {
            commandTo(toMe)
            hear("What do", "వద్దు")
            until("dropped") { !asking && !pilot.busy }
            gemini.add(Heard("Hello,", 100))
            hear("Hello,", "హలో")
            until("over") { statuses.last().canResume || (!pilot.busy && logs.any { it == "Heard: Hello," }) }
            assertEquals("never asked again", 1, asks)
            assertTrue(phone.sent.isEmpty())
        }
        // A brain that reads its history answers the hello, and brings the message back when asked to.
        val fair = toOwnChat(afterNo = { r ->
            assertTrue(r.history.any { "no" in it.second && "\"again\":true" in it.second })
            if ("చెప్పా" in (r.goal + r.guesses)) listOf(hi(self = true).copy(again = true)) else listOf(Move.Reply("చెప్పండి"), Move.Finish(""))
        })
        run(fair) {
            commandTo(toMe)
            hear("What do", "వద్దు")
            until("dropped") { !asking && !pilot.busy }
            gemini.add(Heard("Hello,", 100))
            hear("Hello,", "హలో")
            until("answered") { spoken.last() == "చెప్పండి" && !pilot.busy }
            assertEquals(1, asks)
            gemini.add(Heard("పంపమని చెప్పా కదా", 100, telugu = true))
            hear("Bombaman ship, Perra,", "పంపమని చెప్పా కదా")
            until("asks after all") { asks == 2 && asking }
            hear("Aapam tu.", "ఆ పంపు")
            until("sent") { phone.sent.isNotEmpty() }
        }
    }

    // ---- The session of Dec 25, 10:16 ----

    private fun type(text: String, marked: Boolean = true) =
        if (marked) Move.Type(text, submit = true, sensitive = true, to = "You", self = true) else Move.Type(text, submit = true)

    /** The brain of that session: it never adds a finish to a send, and sends once more when asked what is next. */
    private fun stubborn(meaning: (List<String>) -> Consent.Meaning? = { null }) = Brain(meaning = meaning) { r ->
        val latest = (r.goal + "\n" + r.guesses.joinToString("\n")).trim().lines().last()
        val text = when {
            "హలో" in latest -> "Hello"
            "ఇంగ్లీష" in latest -> "Hi"
            else -> "హాయ్"
        }
        val which = if (r.guesses.size > 1) listOf(Move.HeardAs(2)) else emptyList()
        which + when {
            r.screen.elements.any { it.ref == "row" } -> listOf(Move.Tap(3))
            r.screen.pkg == "home" -> listOf(Move.Launch("WhatsApp"))
            // As in the log, a correction comes back without the marks of a message.
            else -> listOf(type(text, marked = r.history.none { it.second.startsWith("ok, sent") }))
        }
    }

    private fun aloud(text: String) = "మీ సొంత చాట్ కి “$text” అని పంపాలా, వద్దా?"

    @Test fun anAnswerThatChangesTheMessageIsNeverAYesAndASentMessageIsKnownToBeSent() = run(stubborn()) {
        commandTo(toMe)
        assertEquals(aloud("హాయ్"), spoken.last())
        // "Send hi in English." Whoever judges it says yes, and names what it adds.
        val means = (geminiJson("""{"said":"ఇంగ్లీషులో హాయ్ అని పంపు","adds":"in English","means":"yes","for_me":true,"telugu":true}""")).means
        gemini.add(Heard("ఇంగ్లీషులో హాయ్ అని పంపు", 150, means, telugu = true))
        hear("English law high in Pampung", "ఇంగ్లీషులో హ అని పంపు")
        until("asks about the new words") { asks == 2 && asking }
        assertTrue("nothing went out on the first question", phone.sent.isEmpty())
        assertEquals(aloud("Hi"), spoken.last())

        val before = brain.answers.size + geminiCalls
        hear("I own a bamboo.", "అవును పంబో")
        until("sent") { phone.sent.isNotEmpty() }
        assertEquals("that yes needed no AI", before, brain.answers.size + geminiCalls)
        until("done") { statuses.last().phase == Phase.DONE }
        assertEquals("మీ సొంత చాట్ కి “Hi” పంపాను.", statuses.last().detail)
        assertEquals("the brain's second and third try went nowhere", listOf(own to "Hi"), phone.sent)
        assertTrue(logs.none { "circles" in it })

        gemini.add(Heard("ఆహా కాదు కాదు హలో అని పంపు", 150, telugu = true))
        hear("Ah, ha, kadigad, ha, lone b", "ఆహా కాదు కాదు హలో అని పంపు")
        until("asks at once, though the brain left the marks out") { asks == 3 && asking }
        assertTrue(logs.none { "doesn't search" in it })
        assertEquals(aloud("Hello"), spoken.last())
        say("అవును", "Oh, no.")
        until("sent") { phone.sent.size == 2 }
        until("done") { statuses.last().phase == Phase.DONE && !pilot.busy }
        assertEquals(listOf(own to "Hi", own to "Hello"), phone.sent)
        assertTrue(spoken.toString(), spoken.none { "circles" in it || "మళ్లీ మళ్లీ" in it })
    }

    private fun geminiJson(json: String) =
        GeminiEar.parse("""{"candidates":[{"content":{"parts":[{"text":${org.json.JSONObject.quote(json)}}]}}]}""", 5, true) as GeminiEar.Result.Heard

    @Test fun aYesThatAsksForMoreIsAChange() {
        fun both(adds: String, means: String): Consent.Meaning? {
            val json = """"adds":$adds,"means":"$means"}"""
            val ear = geminiJson("{\"said\":\"x\",$json").means
            assertEquals("both AIs are read alike", Move.Answered(ear!!), MoveCodec.decode("{\"do\":\"answer\",$json"))
            return ear
        }
        assertEquals(Consent.Meaning.YES, both("\"\"", "yes"))
        assertEquals(Consent.Meaning.CHANGE, both("\"in English\"", "yes"))
        assertEquals("no word on what it adds: not sure enough", Consent.Meaning.UNCLEAR, both("null", "yes"))
        assertEquals(Consent.Meaning.NO, both("\"later\"", "no"))
    }

    @Test fun whenTheOtherAiReadsAChangeItAsksAgainInsteadOfSending() = run(stubborn { Consent.Meaning.CHANGE }) {
        commandTo(toMe)
        gemini.add(Heard("ఇంగ్లీషులో హాయ్ అని పంపు", 300, Consent.Meaning.YES, telugu = true))
        hear("English law high in Pampung", "ఇంగ్లీషులో హ అని పంపు")
        until("asks again") { asks == 2 && asking }
        assertTrue(phone.sent.isEmpty())
        assertEquals(aloud("Hi"), spoken.last())
        // It was a yes after all: the same question may come once more, and then a plain yes sends.
        gemini.add(Heard("మరి పంపమని చెప్పా కదా ఇంగ్లీషులో", 300, Consent.Meaning.YES, telugu = true))
        hear("Marry", "మరి పంపమని చెప్పా కదా ఇంగ్లీషులో")
        until("asks once more") { asks == 3 && asking }
        hear("Come to grow.", "పంపు")
        until("sent") { phone.sent.isNotEmpty() }
        assertEquals(listOf(own to "Hi"), phone.sent)
    }

    @Test fun onlyWordsThatAreAllUnderstoodMakeAPlainAnswer() {
        val te = Question("", "", TeluguLines.yesLabel(Risk.SEND), TeluguLines.noLabel)
        val en = Question("", "", EnglishLines.yesLabel(Risk.SEND), EnglishLines.noLabel)
        for (more in listOf(
            "yes in English", "yes to Ravi", "yes send it to her", "sure, say hello", "no in English", "no to Ravi", "అవును ఇంగ్లీషులో పంపు",
            "అవును హలో అని పంపు", "avunu Ravi ki pampu", "ఇంగ్లీషులో పంపు", "కాదు హలో అని", "కాదు ఇంగ్లీషులో", "అవును పంపకు", "avunu pampoddu",
        )) for (q in listOf(te, en)) assertNull(more, q.settles(more))
        for (yes in listOf("yes", "yes send it", "yes, please do it", "yeah go ahead", "yes yes", "send", "yes send")) assertEquals(yes, Consent.Answer.YES, en.settles(yes))
        for (yes in listOf("అవును పంబో", "అవును పంపు బ్రో", "sare pampu", "అవును")) assertEquals(yes, Consent.Answer.YES, te.settles(yes))
        for (no in listOf("no", "no no", "no don't", "వద్దు పంపకు", "వద్దు బ్రో")) assertEquals(no, Consent.Answer.NO, te.settles(no))
    }

    /** A brain that knows the whole job and says so in one reply. */
    private fun inOneGo(text: String = "హాయ్") = Brain { r ->
        when {
            r.screen.pkg == "home" -> listOf(Move.Launch("WhatsApp"))
            r.screen.elements.none { it.ref == "entry" } -> listOf(Move.Tap(3))
            else -> listOf(type(text), Move.Finish("మీకు పంపాను"))
        }
    }

    @Test fun aSendWithItsFinishIsDoneWithoutAskingTheAiAgain() = run(inOneGo()) {
        phone.chats[own] = mutableListOf("హాయ్", "పాలు కొనాలి", "హాయ్")
        commandTo(toMe)
        val plans = brain.plans.size
        val before = System.nanoTime()
        say("పంపు")
        until("done") { statuses.last().phase == Phase.DONE }
        assertTrue("${(System.nanoTime() - before) / 1_000_000} ms", (System.nanoTime() - before) / 1_000_000 < 500)
        assertEquals("no more AI", plans, brain.plans.size)
        assertEquals("మీకు పంపాను", statuses.last().detail)
        assertEquals(1, phone.sent.size)
        assertTrue(logs.any { it == "Sent: the message is in the chat" })
    }

    @Test fun aMessageThatStaysInItsBoxIsSaidToBeUnsent() = run(inOneGo(), WhatsApp().apply { sendWorks = false }) {
        commandTo(toMe)
        say("పంపు")
        until("told") { statuses.last().canResume }
        assertTrue(spoken.last(), "వెళ్లలేదు" in spoken.last())
        assertTrue("never called done: $spoken", spoken.none { "పంపాను" in it } && logs.none { it.startsWith("Done") })
        assertEquals(1, asks)
    }

    @Test fun aSendThatCantBeSeenIsLookedAtOnceAndNeverRepeated() {
        for (brain in listOf(inOneGo(), stubborn())) run(brain, WhatsApp().apply { showsLines = false }) {
            commandTo(toMe)
            val plans = this.brain.plans.size
            say("పంపు")
            until("over", 9000) { statuses.last().phase == Phase.DONE }
            assertTrue("a finish made before the send doesn't count", this.brain.plans.size > plans)
            assertTrue(this.brain.plans.last().history.any { "Never send it again" in it.second })
            assertEquals(1, phone.sent.size)
            assertEquals(1, asks)
        }
    }

    @Test fun theSameWordsToTwoPeopleAreTwoMessagesAndTwiceToOneTakesTheUsersWord() {
        val two = Brain { r ->
            val gone = r.history.count { it.second.startsWith("ok, sent") }
            val open = r.screen.elements.firstOrNull { it.ref == "conversation_contact" }?.name.orEmpty()
            when {
                gone == 2 -> listOf(Move.Finish("రెండూ పంపాను"))
                r.screen.pkg == "home" -> listOf(Move.Launch("WhatsApp"))
                open.isEmpty() -> listOf(Move.Tap(if (gone == 0) 2 else 3))
                gone == 1 && "Latha" in open -> listOf(Move.Back)
                else -> listOf(Move.Type("హాయ్", submit = true, sensitive = true, to = open.take(5), self = gone == 1))
            }
        }
        run(two) {
            commandTo("వాట్సాప్‌లో లతకి, నాకు కూడా హాయ్ పంపు")
            say("పంపు")
            until("asks for the second") { asks == 2 && asking }
            say("పంపు")
            until("both") { phone.sent.size == 2 }
            assertEquals(listOf("Latha" to "హాయ్", own to "హాయ్"), phone.sent)
        }
        val again = Brain { r ->
            val once = r.goal.lines().size > 1
            val gone = r.history.count { it.second.startsWith("ok, sent") }
            if (gone == (if (once) 2 else 1)) listOf(Move.Finish("పంపాను")) else listOf(type("హాయ్").copy(again = once))
        }
        run(again, WhatsApp(page = own)) {
            commandTo(toMe)
            say("పంపు")
            until("done") { statuses.last().phase == Phase.DONE && !pilot.busy }
            pilot.onTyped("ఇంకోసారి పంపు")
            until("asks, as always") { asks == 2 && asking }
            assertEquals(1, phone.sent.size)
            say("పంపు")
            until("twice, on two yeses") { phone.sent.size == 2 }
        }
    }

    @Test fun whatTheChatShowsDecidesWhetherItWent() {
        fun chat(box: String, vararg lines: String): Screen {
            fun el(id: Int, role: String, name: String, ref: String, top: Int, editable: Boolean = false) = Element(id, role, name, ref, 0, top, 900, top + 90, editable, false, "com.whatsapp")
            val els = listOf(el(1, "button", "Hi Club", "conversation_contact", 60)) + lines.mapIndexed { i, l -> el(2 + i, "button", l, "", 300 + 100 * i) } + el(40, "field", box, "entry", 1900, true)
            return Screen(1000, 2000, els, "WhatsApp", "com.whatsapp", true, null, 0)
        }
        fun state(text: String, before: Screen, after: Screen) = Delivery(text, before).on(after)
        val sent = Delivery.State.SENT
        assertEquals(sent, state("Hi", chat("Message", "Hello · 9:00"), chat("Message", "Hello · 9:00", "Hi · 9:01 · Sent")))
        assertEquals("the same words once more", sent, state("Hi", chat("Message", "Hi · 9:00"), chat("Message", "Hi · 9:00", "Hi · 9:01")))
        assertEquals("an old Hi is no proof", Delivery.State.UNSEEN, state("Hi", chat("Message", "Hi · 9:00"), chat("Message", "Hi · 9:00")))
        assertEquals("nor is the name of the chat, or a word with hi in it", Delivery.State.UNSEEN, state("Hi", chat("Message"), chat("Message", "This · 9:00")))
        assertEquals(Delivery.State.IN_BOX, state("Hi", chat("Message"), chat("Message: Hi")))
        assertEquals(Delivery.State.IN_BOX, state("Message", chat("Message"), chat("Message: Message")))
        assertEquals(sent, state("Message", chat("Message"), chat("Message", "Message · 9:01")))
        assertEquals("tapped Send on words typed before", sent, state("Hi", chat("Message: Hi"), chat("Message", "Hi · 9:01")))
        assertEquals(sent, state("👍", chat("Message"), chat("Message", "👍 · 9:01")))
        val long = "I will be there by six, please keep the keys with the watchman and call me when you leave the office today"
        assertEquals(sent, state(long, chat("Message"), chat("Message", long.take(80))))
        assertEquals("the chat is gone", Delivery.State.UNSEEN, state("Hi", chat("Message"), Screen(1000, 2000, emptyList(), "", "home", false, null, 0)))
    }

    // ---- Telugu at every stage, whatever letters it arrives in ----

    /** One sentence as spoken, as Gemini may write it, next to the English model's nonsense for it. */
    private class Said(val nonsense: String, val line: String, vararg val written: String)

    private val command = Said("Watch a planner, hi message, wombura.", "వాట్సాప్ లో నాకు హాయ్ మెసేజ్ పంప్",
        "వాట్సాప్‌లో నాకు హాయ్ మెసేజ్ పంపు", "WhatsApp lo naku hi message pampu", "WhatsApp లో నాకు hi message పంపు")
    private val correction = Said("Kadu Hello Annie, pump it.", "కాదు హలో అని పంప్",
        "కాదు హలో అని పంపు", "kadu hello ani pampu", "కాదు hello అని పంపు")
    private val yes = Said("Aapam tu.", "ఆ పంపు", "ఆ పంపు", "aa pampu", "ఆ send చెయ్యి")

    @Test fun everyStageIsTeluguInEveryWriting() {
        for (n in 0..2) for (geminiWorks in listOf(true, false)) {
            val brain = Brain(meaning = { Consent.Meaning.CHANGE }) { r ->
                val asked = Brief.user(r)
                val telugu = "Telugu script" in asked && (r.guesses.isNotEmpty() || Telugu.has(r.goal) || "SPOKEN IN TELUGU" in asked)
                val hello = listOf("హలో", "hello").any { it in (r.goal + r.guesses).lowercase() }
                val which = if (r.guesses.size > 1) listOf(Move.HeardAs(2)) else emptyList()
                which + when {
                    r.history.any { it.first is Move.Type && it.second.startsWith("ok") } -> listOf(Move.Finish(if (telugu) "పంపాను" else "Sent"))
                    r.screen.pkg == "home" -> listOf(Move.Plan(if (telugu) "మీకు హాయ్ పంపుతాను." else "I'll send you hi."), Move.Launch("WhatsApp"))
                    r.screen.elements.none { it.ref == "entry" } -> listOf(Move.Tap(3))
                    else -> listOf(Move.Type(if (hello) "హలో" else "హాయ్", submit = true, sensitive = true, to = "You", self = true))
                }
            }
            run(brain) {
                val where = "writing $n, Gemini ${if (geminiWorks) "works" else "fails"}"
                fun ear(s: Said, means: Consent.Meaning? = null) =
                    gemini.add(if (geminiWorks) Heard(s.written[n], 150, means, telugu = true) else Heard(null, 150))
                ear(command)
                hear(command.nonsense, command.line)
                until("$where: it asks") { asking }
                assertEquals(where, ownAloud, spoken.last())
                ear(correction, Consent.Meaning.CHANGE)
                hear(correction.nonsense, correction.line)
                until("$where: asks about the corrected words") { asks == 2 && asking }
                assertEquals(where, "మీ సొంత చాట్ కి “హలో” అని పంపాలా, వద్దా?", spoken.last())
                ear(yes, Consent.Meaning.YES)
                hear(yes.nonsense, yes.line)
                until("$where: sent") { phone.sent.isNotEmpty() }
                assertEquals(where, listOf(own to "హలో"), phone.sent)
                until("$where: done") { statuses.last().phase == Phase.DONE }
                assertEquals(where, "పంపాను", statuses.last().detail)
                assertTrue("$where, all spoken lines: $spoken", spoken.all(Telugu::has))
                assertTrue("$where, every card", statuses.filter { it.phase == Phase.ACTING || it.phase == Phase.CONFIRMING }.all { it.lines.telugu })
            }
        }
    }

    @Test fun everyWritingOfAYesSettlesTheTeluguCardAtOnce() {
        for (answer in listOf("పంపు", "పంప్", "ఆ పంపు", "aa pampu", "pampu bro", "అవును పంపు", "avunu pampu")) run(toOwnChat()) {
            commandTo(toMe)
            hear("Come to grow.", answer)
            until("$answer sends") { phone.sent.isNotEmpty() }
            assertEquals(answer, 0, brain.answers.size + geminiCalls)
        }
    }

    @Test fun teluguTypedInEnglishLettersIsAnsweredInTelugu() {
        val brain = Brain { r ->
            assertTrue(Brief.extras(r).any { it.startsWith("TYPED") && "Telugu script" in it })
            when {
                r.history.any { it.first is Move.Type && it.second.startsWith("ok") } -> listOf(Move.Finish("పంపాను"))
                r.screen.pkg == "home" -> listOf(Move.Plan("వాట్సాప్‌లో మీకు హాయ్ పంపుతాను."), Move.Launch("WhatsApp"))
                r.screen.elements.none { it.ref == "entry" } -> listOf(Move.Tap(3))
                else -> listOf(hi(self = true))
            }
        }
        run(brain) {
            commandTo("whatsapp lo naku hi message pampu")
            assertEquals(ownAloud, spoken.last())
        }
    }

    @Test fun aTeluguPhraseThatEndsLikeAnEnglishOneIsWhole() = run(Brain { listOf(Move.Reply("సరే"), Move.Finish("")) }) {
        gemini.add(Heard("matladali Ravi to", 50, telugu = true))
        hear("Matt, Ravi too.", "మాట్లాడాలి రవితో")
        until("answered at once", 900) { spoken.contains("సరే") }
        assertTrue(logs.none { "waiting for the rest" in it })
    }

    @Test fun englishStaysEnglish() = run(toOwnChat()) {
        gemini.add(Heard("Send me hi on WhatsApp", 200, sameAs = 1))
        hear("Send me hi on WhatsApp.", "సెండ్ మీ హాయ్ ఆన్ వాట్సాప్")
        until("it asks") { asking }
        assertEquals("Should I send “హాయ్” to your own chat?", spoken.last())
        assertTrue(brain.plans.none { it.telugu })
        val r = brain.plans.last()
        assertTrue("no Telugu rules in an English request", "Telugu script" !in Brief.user(r.copy(guesses = emptyList(), history = emptyList())))
        hear("Yes, send it.", "ఎస్ సెండ్ ఇట్")
        until("sent") { phone.sent.isNotEmpty() }
        assertEquals("no AI for the answer", 0, brain.answers.size)
        until("done") { statuses.last().phase == Phase.DONE }
        assertEquals("Sent hi to you", statuses.last().detail)
        assertTrue(spoken.none { it.any { c -> c in "పంచవ" } && "Should" !in it })
    }

    @Test fun theSameWordsInOtherLettersAreTheSameWordsButOtherNamesAndNumbersNever() {
        for ((a, b) in listOf(
            "WhatsApp lo naku hi message pampu" to "వాట్సాప్ లో నాకు హాయి మెసేజ్ పంప్", "Ravi ki message cheyyi" to "రవికి మెసేజ్ చెయ్యి",
            "gallery open cheyyi" to "గ్యాలరీ ఓపెన్ చెయ్యి", "daggarlo petrol bunk ekkada undi" to "దగ్గర్లో పెట్రోల్ బంక్ ఎక్కడ ఉంది",
        )) assertTrue("$a = $b", SameWords.soundsSame(a, b))
        for ((a, b) in listOf(
            "Rani ki message cheyyi" to "రవికి మెసేజ్ చెయ్యి", "7 ki alarm pettu" to "8 కి అలారం పెట్టు",
            "naku message pampaku" to "నాకు మెసేజ్ పంపు", "Ravi ki message pampu" to "నాకు మెసేజ్ పంపు",
        )) assertFalse("$a isn't $b", SameWords.soundsSame(a, b))
        val lines = listOf("Watch a planner", "వాట్సాప్ లో నాకు హాయి మెసేజ్ పంప్")
        assertTrue("Gemini has to say so too", SameWords.matching("WhatsApp lo naku hi message pampu", SecondEar(1, lines, answered = true)).isEmpty())
    }

    @Test fun rulesForAnAppOrAWordReachTheBrainInEitherScript() {
        val home = Screen(1000, 2000, emptyList(), "Home", "home", false, null, 0)
        fun rules(goal: String) = Brief.extras(PlanRequest(goal, false, emptyList(), home)).joinToString("\n")
        for (goal in listOf("whatsapp lo hi pampu", "వాట్సాప్‌లో హాయ్ పంపు", "వాట్సాప్ లో hi పంపు")) assertTrue(goal, "APP NOTES, WhatsApp" in rules(goal))
        for (goal in listOf("idi gurtu pettuko", "ఇది గుర్తు పెట్టుకో")) assertTrue(goal, "MEMORY lists" in rules(goal))
        assertFalse("APP NOTES" in rules("రవికి కాల్ చెయ్యి") || "MEMORY lists" in rules("రవికి కాల్ చెయ్యి"))
        assertTrue(Telugu.mentions("నా ఫోన్‌లో ఏ యాప్స్ ఉన్నాయి", setOf("apps")))
        assertFalse(Telugu.mentions("ఆపు", setOf("app", "apps")))
    }

    @Test fun geminiIsAskedWhichLanguageItHeard() {
        assertTrue("\"telugu\"" in GeminiEar.prompt(listOf("a", "b"), emptyList(), englishOnly = false))
        assertFalse("\"telugu\"" in GeminiEar.prompt(listOf("a"), emptyList(), englishOnly = true))
        fun parse(json: String) = GeminiEar.parse("""{"candidates":[{"content":{"parts":[{"text":${org.json.JSONObject.quote(json)}}]}}]}""", 5) as GeminiEar.Result.Heard
        assertTrue(parse("""{"said":"naku hi pampu","same_as":2,"for_me":true,"telugu":true}""").telugu)
        assertFalse("not said, so not Telugu by that", parse("""{"said":"hi"}""").telugu)
        val again = Move.Type("hi", submit = true, sensitive = true, to = "You", self = true, again = true)
        assertEquals(again, MoveCodec.decode(MoveCodec.encode(again)))
    }

    // ---- Its own voice ----

    @Test fun itsOwnVoiceNeverSends() {
        val question = "Latha కి “హాయ్” అని పంపాలా, వద్దా?"
        run(sends { Consent.Meaning.YES }, askMs = 20_000) {
            commandTo(toLatha)
            assertEquals(question, spoken.last())
            val words = question.split(" ")
            val pieces = words.indices.flatMap { a -> (a + 1..words.size).map { words.subList(a, it).joinToString(" ") } }
            // Every piece of the question, and the ways the speech models could write its end.
            for (piece in pieces + listOf("పంపు", "పంప", "పంపా", "పంపలా", "వద్దు", "వద్ద", "పంపబ్రో")) {
                say(piece, "Come to", over = question)
                assertTrue("“$piece” left the question open", asking)
            }
            assertTrue("none of it counted as an answer", logs.none { it.endsWith("(yes)") || it.endsWith("(no)") })
            // Nonsense over the voice, which the AI takes for a yes: not sure enough.
            gemini.add(Heard("వెళ్లు", 50, Consent.Meaning.YES))
            say("Bumble", "ఆలలు", over = question)
            delay(400)
            assertTrue(phone.sent.isEmpty() && asking)
            // The user, over the voice, with a yes that isn't in the question.
            say("అవును", "Ounu", over = question)
            until("sent") { phone.sent.isNotEmpty() }
        }
    }

    @Test fun onThePhonesOwnRecognizerItsOwnVoiceNeverSendsEither() = run(sends()) {
        commandTo(toLatha)
        pilot.voice(spoken.last())
        pilot.onHeard("పంపు", final = true)
        pilot.voice(null)
        pilot.onHeard("పంపు", final = true)
        delay(100)
        assertTrue(phone.sent.isEmpty() && asking)
        delay(Pilot.VOICE_TAIL_MS)
        pilot.onHeard("పంపు", final = true)
        until("sent") { phone.sent.isNotEmpty() }
    }

    @Test fun everyQuestionIsAskedOutLoudAlsoTheSameOneAgain() = run(sends()) {
        repeat(2) {
            phone.page = "home"
            commandTo(toLatha)
            say("వద్దు")
            until("dropped") { !asking && !pilot.busy }
            pilot.stop()
        }
        assertEquals(2, spoken.count { it == "Latha కి “హాయ్” అని పంపాలా, వద్దా?" })
        assertTrue(spoken.contains("WhatsApp తెరుస్తున్నాను."))
    }

    @Test fun aYesToAnEarlierQuestionDoesntApproveTheNext() {
        val brain = Brain(ms = 40, meaning = { Consent.Meaning.UNCLEAR }) { r ->
            listOf(Move.Type(if (r.goal.lines().size > 1) "రెండు" else "ఒకటి", submit = true, sensitive = true, to = "Latha"))
        }
        run(brain, WhatsApp(page = "Latha")) {
            commandTo(toLatha)
            gemini.add(Heard("పంపేయ్ రా", 900, Consent.Meaning.YES))
            say("వెల్లు", "Beloo!")
            say("వద్దు")
            until("dropped") { !asking && !pilot.busy }
            pilot.onTyped("లతకి వేరేది పంపు")
            until("asks about the new one") { asks == 2 && asking }
            delay(1000)
            assertTrue("still open, nothing sent", asking && phone.sent.isEmpty())
        }
    }

    // ---- Small parts ----

    @Test fun theAnswerIsReadTheSameWayByBothAis() {
        val q = "Latha కి “హాయ్” అని పంపాలా, వద్దా?"
        val heard = GeminiEar.prompt(listOf("Omko Gro,", "పంపుగ్రో"), listOf("Swiggy"), englishOnly = false, question = q)
        assertTrue(q in heard && Brief.ANSWERS in heard && "\"means\"" in heard && "Swiggy" !in heard)
        assertFalse("ordinary commands are asked as before", "means" in GeminiEar.prompt(listOf("a", "b"), listOf("Swiggy"), englishOnly = false))
        val nothing = Screen(0, 0, emptyList(), "", "", false, null, 0)
        val written = Brief.user(PlanRequest("", false, emptyList(), nothing, answer = AnswerCheck(q, "Send “హాయ్”, to Latha", listOf("పంపుగ్రో", "Omko Gro,"))))
        assertTrue(q in written && "పంపుగ్రో" in written && Brief.ANSWERS in written && written.length < 2000)
        fun parse(json: String, answering: Boolean = true) = GeminiEar.parse("""{"candidates":[{"content":{"parts":[{"text":${org.json.JSONObject.quote(json)}}]}}]}""", 5, answering) as GeminiEar.Result.Heard
        assertEquals(Consent.Meaning.YES, parse("""{"said":"పంపబ్రో","adds":"","means":"yes"}""").means)
        assertEquals("anything odd is unclear", Consent.Meaning.UNCLEAR, parse("""{"said":"x","means":"maybe yes"}""").means)
        assertNull(parse("""{"said":"x","means":"yes"}""", answering = false).means)
        assertEquals(Move.Answered(Consent.Meaning.CHANGE), MoveCodec.decode("""{"do":"answer","means":"change"}"""))
        val self = Move.Type("hi", submit = true, sensitive = true, to = "You", self = true)
        assertEquals(self, MoveCodec.decode(MoveCodec.encode(self)))
    }

    @Test fun aQuestionThatEndsOnIsIsWhole() {
        assertFalse(Utterance.unfinished("So you know what my name is?"))
        assertTrue(Utterance.unfinished("tell me what the time is"))
        assertTrue(Utterance.unfinished("open the"))
    }
}
