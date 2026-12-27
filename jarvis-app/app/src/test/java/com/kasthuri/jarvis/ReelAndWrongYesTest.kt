package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.Consent
import com.kasthuri.jarvis.agent.EnglishLines
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.Question
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.agent.SecondEar
import com.kasthuri.jarvis.agent.TeluguLines
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.wake.NameInSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The log of Dec 25, 13:21 to 13:52, on build 107: talk near the phone was taken for a yes and sent a
 * message, and a reel on the phone woke the agent and went to the AI.
 */
class ReelAndWrongYesTest {
    private val send = Question("మీ సొంత చాట్ కి “హాయ్” అని పంపాలా, వద్దా?", "Send “హాయ్”", TeluguLines.yesLabel(Risk.SEND), TeluguLines.noLabel)
    private val sendEnglish = Question("Should I send “hi” to Latha?", "Send “hi”", EnglishLines.yesLabel(Risk.SEND), EnglishLines.noLabel)

    // ---- 13:22:50: “చేసుకోవచ్చు మనం” ----

    @Test fun talkThatOnlySoundsWillingDoesNotBackAYes() {
        for (said in listOf("చేసుకోవచ్చు మనం", "లా జదుకోవచ్చు మనం", "we can do that later", "okay so what we have here is this", "వెళ్లు", "మనం రేపు వెళ్దాం", "that would be nice", "")) {
            assertFalse(said, send.backsAYes(listOf(said)))
            assertFalse(said, sendEnglish.backsAYes(listOf(said)))
        }
        assertFalse("long talk isn't an answer", sendEnglish.backsAYes(listOf("yes and then we went to the market to send the parcel")))
    }

    @Test fun naturalAnswersStillBackAYes() {
        for (said in listOf("పంపేయ్ రా", "పంపు బ్రో", "పంపమని చెప్పా కదా", "పంపుగ్రో", "ఆ చేసెయ్", "అవును అలాగే చెయ్యి", "sare pampinchey")) {
            assertTrue(said, send.backsAYes(listOf(said)))
        }
        for (said in listOf("go do it right", "yeah man", "just send that", "yes why not", "sending is fine")) assertTrue(said, sendEnglish.backsAYes(listOf(said)))
    }

    /** A phone whose chat holds one message box; [sent] is what went out. */
    private class Chat : PhoneControl {
        val sent = mutableListOf<String>()
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = listOf("Latha", "Message", "Send").mapIndexed { i, n ->
                Element(i + 1, if (n == "Message") "text field" else "button", n, "", 0, i * 100, 1000, i * 100 + 90, editable = n == "Message", toggle = false)
            }
            return Screen(1000, 2000, els, "WhatsApp (com.whatsapp)", "com.whatsapp", keyboard = false, jpeg = null, takenAt = System.nanoTime())
        }
        override suspend fun perform(move: Move, screen: Screen) {
            if (move is Move.Type) sent.add(move.text)
        }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
    }

    private fun asked(body: suspend (Pilot, Chat, List<String>) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val chat = Chat()
        val brain = object : Planner {
            override val name = "brain"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                if (request.answer != null) onMove(Move.Answered(Consent.Meaning.YES))
                else if (chat.sent.isEmpty()) onMove(Move.Type("హాయ్", submit = true, sensitive = true, to = "Latha"))
                else onMove(Move.Finish("sent"))
            }
        }
        val pilot = Pilot(chat, brain, scope, onStatus = {}, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 })
        try {
            pilot.speaksTelugu = true
            pilot.onTyped("WhatsApp లో లతకి మెసేజ్ పంపు హాయ్ అని చెప్పి")
            repeat(300) { if (pilot.question == null) delay(5) }
            assertTrue(logs.toString(), pilot.question != null)
            body(pilot, chat, logs)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun theLogsWrongYesSendsNothingAndTheQuestionStays() = asked { pilot, chat, logs ->
        pilot.onHeard(
            "చేసుకోవచ్చు మనం", final = true, alsoHeard = listOf("లా జదుకోవచ్చు మనం"),
            ear = SecondEar(7, listOf("లా జదుకోవచ్చు మనం"), answered = true, means = Consent.Meaning.YES, telugu = true),
        )
        delay(150)
        assertTrue(chat.sent.isEmpty() && pilot.question != null)
        assertTrue(logs.toString(), logs.any { "nothing in the words says so" in it })
        // Neither when Gemini doesn't answer and the brain reads the lines alone.
        pilot.onHeard("లా జదుకోవచ్చు మనం", final = true, ear = SecondEar(8, listOf("లా జదుకోవచ్చు మనం"), slow = true))
        delay(150)
        assertTrue(chat.sent.isEmpty() && pilot.question != null)
        pilot.onHeard("పంపేయ్ రా", final = true, ear = SecondEar(9, listOf("Bump hey ra", "పంపే రా"), answered = true, means = Consent.Meaning.YES, telugu = true))
        repeat(200) { if (chat.sent.isEmpty()) delay(5) }
        assertEquals(listOf("హాయ్"), chat.sent)
    }

    // ---- 13:22:44: “పంతో” and “Bamboo,” ----

    @Test fun theButtonsWordWrittenBadlyByBothIsHeard() = asked { pilot, chat, _ ->
        pilot.onHeard("పంతో", final = true, alsoHeard = listOf("Bamboo,"), ear = SecondEar(5, listOf("Bamboo,", "పంతో"), slow = true))
        repeat(200) { if (chat.sent.isEmpty()) delay(5) }
        assertEquals(listOf("హాయ్"), chat.sent)
    }

    @Test fun aRefusalOrAnotherWordNeverPassesForTheButton() {
        assertTrue(send.soundsLikeYes(listOf("Bamboo,", "పంతో")))
        for (lines in listOf(
            listOf("Bamboo", "పంపకు"), listOf("Bamboo", "పంపొద్దు"), listOf("Bamboo", "వద్దు"), listOf("Bamboo", "పాప"), listOf("Pumpkin", "పంపకు"),
            listOf("Bamboo"), listOf("Ponder", "పంతో"), listOf("Bamboo tree", "పంతో"), listOf("Come on", "కమాన్"),
        )) assertFalse("$lines", send.soundsLikeYes(lines))
    }

    @Test fun itsOwnVoiceIsNotHeardAsTheButtonsWord() = asked { pilot, chat, _ ->
        pilot.onHeard("పంతో", final = true, alsoHeard = listOf("Bamboo,"), ear = SecondEar(5, listOf("Bamboo,", "పంతో"), slow = true, overVoice = true))
        delay(150)
        assertTrue(chat.sent.isEmpty())
    }

    // ---- 13:51:25: a reel ----

    @Test fun aCallIsConfirmedByTheWordsOnThePhone() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pilot = Pilot(
            Chat(), object : Planner {
                override val name = "brain"
                override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) = error("nothing may be planned")
            }, scope, onStatus = {}, log = {}, selfPkg = "com.kasthuri.jarvis", clock = { 0L }, agentName = { "Bob" },
        )
        val reel = "బిగిస్తే క్రైన్ ఒకటో రెండు అంతస్తులు పెరిగినట్టే అప్పటిదాకా తల మొత్తాన్ని మోసేది ఆ బోను ఒక్కటిే అందుకే డ్రైవర్ కూడా ముందే దిగిపోతాడు"
        assertFalse(pilot.callsMe(listOf(reel, "But when the rain came out, the rain started to rain.")))
        assertTrue(pilot.callsMe(listOf("Bob whatsapplernak message mumbo high njp", "బాబ్ వాట్సాప్లో నాకు మెసేజ్ పంపు హాయ్ అని చెప్పి")))
        assertTrue(pilot.callsMe(listOf("బాగ్", "Bob,")))
        scope.cancel()
        // The sound of 13:51:25 alone was never clear enough to do without the words.
        assertTrue(NameInSpeech.together(0.74f, 0.91f) > NameInSpeech.CLEAR)
    }
}
