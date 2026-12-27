package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.profile.Profile
import com.kasthuri.jarvis.profile.Veil
import com.kasthuri.jarvis.profile.VeiledPlanner
import com.kasthuri.jarvis.service.SessionBus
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The profile stays on the phone: what goes to an AI service and into the session log holds only
 * labels, and the phone puts the details in at the last moment, after a yes. All details are made up.
 */
class ProfileTest {
    private val profile = Profile()
        .with("call_name", "Asha").with("full_name", "Asha Rao").with("phone", "00000 12345")
        .with("email", "asha@example.com").with("home", "12 Lake Road, Pune")
        .plus("Flat number", "B-407")!!
    private val veil = Veil(profile)
    private val secrets = listOf("Asha", "Rao", "00000", "12345", "example.com", "Lake Road", "Pune", "407")

    private fun assertNoDetail(where: String, text: String) =
        secrets.forEach { assertFalse("$where gives away \"$it\": $text", text.contains(it, ignoreCase = true)) }

    // ---- The labels ----

    @Test fun aDetailIsFoundHoweverItIsWritten() {
        for (n in listOf("0000012345", "00000 12345", "+91 00000 12345", "+91-00000-12345", "000 001 2345", "(00000) 12345")) {
            assertEquals("Call [phone number] now", veil.hide("Call $n now"))
        }
        assertEquals("[email]", veil.hide("ASHA@Example.com"))
        assertEquals("To [home address].", veil.hide("To 12, lake road  pune."))
        assertEquals("[full name]", veil.hide("ASHA RAO"))
        assertEquals("Flat [flat number]", veil.hide("Flat b 407"))
        assertEquals("a longer number is another number", "900000123456", veil.hide("900000123456"))
    }

    /** "Asha" on a screen is as likely to be a contact, and hiding her would break "message Asha". */
    @Test fun aFirstNameIsHiddenInItsOwnBoxAndInWhatJarvisSaid() {
        assertEquals("Asha Medical", veil.hide("Asha Medical"))
        assertEquals("[my name]", veil.hideInBox("Asha"))
        assertEquals("First name: [my name]", veil.hideInBox("First name: Asha"))
        assertEquals("Asha Medical", veil.hideInBox("Asha Medical"))
        assertEquals("Your name is [my name].", veil.hideOwn("Your name is Asha."))
    }

    @Test fun labelsTurnBackIntoTheDetails() {
        assertEquals("I'm Asha Rao, 00000 12345", veil.reveal("I'm [full name], [Phone number]"))
        assertEquals("[nothing like it]", veil.reveal("[nothing like it]"))
        assertEquals(listOf("work address"), veil.missing("[work address]").map { it.tag })
        assertTrue(veil.missing("[home address]").isEmpty())
    }

    @Test fun theProfileKeepsWhatWasTypedAndForgetsWhatWasCleared() {
        val back = Profile.fromJson(profile.toJson())
        assertEquals(profile.all, back.all)
        assertNull(profile.with("phone", "  ").value("phone"))
        assertNull("a label can't be used twice", profile.plus("email", "x@example.com"))
        assertNull(profile.plus("Flat Number", "9"))
        assertNotNull(profile.plus("Locker", "9"))
        assertTrue(Profile.fromJson("not json").all.isEmpty())
    }

    // ---- With no profile, nothing changes ----

    @Test fun anEmptyProfileChangesNothingThatIsSent() {
        val req = PlanRequest("open maps", false, emptyList(), Screen(1000, 2000, emptyList(), "Home", "home", false, null, 1L))
        assertSame(req, Veil.NONE.hide(req) { _, _, _ -> null })
        assertFalse(Brief.user(req).contains("PROFILE"))
        assertEquals("[phone number]", Veil.NONE.reveal("[phone number]"))
    }

    // ---- A whole task ----

    /** A form with a name and a phone box, and a line that shows the user's address. */
    private class Form : PhoneControl {
        var name = ""
        var phone = ""
        var focus = 1
        private var shots = 0L
        override suspend fun capture(includeImage: Boolean): Screen {
            fun box(id: Int, label: String, value: String) =
                Element(id, "field", if (value.isEmpty()) label else "$label: $value", "", 0, id * 200, 1000, id * 200 + 90, true, false, "parcels")
            val els = listOf(
                box(1, "Your name", name), box(2, "Phone number", phone),
                Element(3, "text", "Delivering to 12 Lake Road, Pune", "", 0, 900, 1000, 960, false, false, "parcels"),
                Element(4, "button", "Continue", "", 0, 1200, 1000, 1290, false, false, "parcels"),
            )
            return Screen(1000, 2000, els, "Parcel pickup", "parcels", false, if (includeImage) ByteArray(3) else null, ++shots)
        }
        override suspend fun perform(move: Move, screen: Screen) {
            if (move is Move.Tap) focus = move.id
            if (move is Move.Type) if (focus == 1) name = move.text else phone = move.text
        }
        override suspend fun fingerprint() = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("Parcel pickup", "parcels"))
    }

    /** The AI service: keeps every word it was sent. */
    private class Service(val answer: (PlanRequest) -> List<Move>) : Planner {
        override val name = "service"
        val got = mutableListOf<String>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            got.add(Brief.system(request) + "\n" + Brief.user(request))
            delay(10)
            answer(request).forEach { onMove(it) }
        }
    }

    private class Run(val pilot: Pilot, val phone: Form, val service: Service, val logs: MutableList<String>, val spoken: MutableList<String>, val statuses: MutableList<AgentStatus>)

    private fun run(veil: Veil, askFirst: Boolean = true, askMs: Long = 4000, answer: (PlanRequest) -> List<Move>, body: suspend Run.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        val statuses = mutableListOf<AgentStatus>()
        val service = Service(answer)
        val phone = Form()
        val pilot = Pilot(
            phone, VeiledPlanner(service, { veil }, { _, _, _ -> null }), scope, onStatus = { statuses.add(it) },
            log = { logs.add(veil.hideOwn(it)) }, selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 },
            speak = { spoken.add(it) }, askTimeoutMs = askMs, askFirst = askFirst, veil = { veil },
        )
        try {
            Run(pilot, phone, service, logs, spoken, statuses).body()
        } catch (e: AssertionError) {
            throw AssertionError("${e.message}\n" + logs.joinToString("\n"), e)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun until(what: String, test: () -> Boolean) {
        repeat(1500) {
            if (test()) return
            delay(5)
        }
        throw AssertionError("never happened: $what")
    }

    private val fillsBoth: (PlanRequest) -> List<Move> = { r ->
        val typed = r.history.filter { it.first is Move.Type && it.second.startsWith("ok") }.size
        when (typed) {
            0 -> listOf(Move.Tap(1), Move.Type("[full name]"))
            1 -> listOf(Move.Tap(2), Move.Type("[phone number]"))
            else -> listOf(Move.Reply("I filled in [full name] and [phone number]."), Move.Finish("Filled in"))
        }
    }

    @Test fun detailsAreFilledInAfterAYesAndNeitherTheAiNorTheLogEverGetsThem() = run(veil, answer = fillsBoth) {
        pilot.onTyped("fill in my name and phone number, I'm Asha Rao")
        until("it asks about the name") { pilot.question != null }
        assertEquals("nothing goes in before the yes", "", phone.name)
        val card = statuses.last { it.approval != null }.approval!!
        assertEquals(Risk.FILL, card.risk)
        assertEquals("Fill in your full name?", card.title)
        assertEquals("Parcel pickup", card.where)
        assertEquals("Fill in", card.yesLabel)
        assertNull(card.warning)
        assertEquals("Say \u201Cyes\u201D or \u201Cno\u201D  \u00B7  cancels in 30 s", card.lines.fillHint(muted = false))
        pilot.approve()
        until("the name is in") { phone.name == "Asha Rao" }
        until("it asks about the number") { pilot.question?.spoken?.contains("phone number") == true }
        pilot.onTyped("yes")
        until("the number is in") { phone.phone == "00000 12345" }
        until("it answers") { spoken.any { "I filled in" in it } }
        assertTrue("the user hears the real detail", spoken.any { it == "I filled in Asha Rao and 00000 12345." })
        assertTrue(service.got.size >= 3)
        service.got.forEach { assertNoDetail("a request", it) }
        assertTrue("the AI knows which details there are", "[phone number]" in service.got.first())
        assertTrue("the filled box shows its label", service.got.last().contains("Phone number: [phone number]"))
        assertTrue(service.got.last().contains("Delivering to [home address]"))
        logs.forEach { assertNoDetail("the log", it) }
    }

    @Test fun aNoKeepsTheDetailOut() = run(veil, answer = fillsBoth) {
        pilot.onTyped("fill in my name")
        until("it asks") { pilot.question != null }
        pilot.onTyped("no")
        until("it stopped") { logs.any { it.startsWith("Not done") } }
        assertEquals("", phone.name)
    }

    /** Also for people who chose the 3-second countdown: no answer is a no. */
    @Test fun silenceKeepsTheDetailOutEvenWithTheCountdownChosen() = run(veil, askFirst = false, askMs = 300, answer = fillsBoth) {
        pilot.onTyped("fill in my name")
        until("it gave up") { logs.any { it.startsWith("Not done") } }
        assertEquals("", phone.name)
    }

    @Test fun aDetailThatIsntSavedIsNeverTypedAsItsLabel() = run(
        Veil(Profile().with("full_name", "Asha Rao")),
        answer = { r -> if (r.history.isEmpty()) listOf(Move.Type("[phone number]")) else listOf(Move.Reply("It isn't in Your profile yet."), Move.Finish("Not saved")) },
    ) {
        pilot.onTyped("fill in my phone number")
        until("it says so") { spoken.any { "Your profile" in it } }
        assertEquals("", phone.name + phone.phone)
        assertTrue(service.got.last().contains("isn't saved in Your profile"))
    }

    // ---- The other ways out ----

    @Test fun whatGoesAlongWithARecordingHoldsNoDetail() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"{\"said\":\"yes\"}"}]}}]}"""))
        server.start()
        try {
            GeminiEar("AQ.test", url = server.url("/hear").toString(), hide = { veil.hideOwn(it) })
                .hear(FloatArray(1600), listOf("my number is 0000012345"), listOf("Maps"), true, "Should I send \u201CI'm Asha, 00000 12345\u201D to Latha?")
            assertNoDetail("Gemini's request", server.takeRequest().body.readUtf8().substringBefore("inline_data"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun aScreenshotWithADetailOnItIsCoveredOrLeftOut() {
        val screen = runBlocking { Form().capture(true) }
        val req = PlanRequest("look", false, emptyList(), screen)
        var covered: List<Int> = emptyList()
        val sent = veil.hide(req) { _, parts, _ -> covered = parts.map { it.id }; ByteArray(9) }
        assertEquals(listOf(3), covered)
        assertEquals(9, sent.screen.jpeg!!.size)
        assertNull("no covered picture, no picture", veil.hide(req) { _, _, _ -> null }.screen.jpeg)
    }

    @Test fun theSessionLogSwapsDetailsForLabels() {
        SessionBus.hide = veil::hideOwn
        try {
            SessionBus.add("English model: \u201Cmy number is 00000 12345\u201D, I'm Asha Rao of 12 Lake Road Pune")
            assertNoDetail("the log", SessionBus.log.value.last())
        } finally {
            SessionBus.hide = { it }
        }
    }

    @Test fun passwordsCardsAndBankDetailsAreTurnedAway() {
        for (label in listOf("Password", "UPI PIN", "Card number", "Bank account")) assertNotNull(label, Profile.refusal(label, "x"))
        assertNotNull(Profile.refusal("My number", "4111 1111 1111 1111"))
        assertNull(Profile.refusal("Phone number", "00000 12345"))
        assertNull(Profile.refusal("Office address", "12 Lake Road, Pune"))
    }
}
