package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.FastPath
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.agent.SpeechLanguage
import com.kasthuri.jarvis.agent.Telugu
import com.kasthuri.jarvis.agent.Words
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Telugu and mixed Telugu-English speech: app names, quick paths, instant commands and replies. */
class TeluguTest {

    private val apps = listOf(
        AppMatch.App("YouTube", "com.google.android.youtube"),
        AppMatch.App("YouTube Music", "com.google.android.apps.youtube.music"),
        AppMatch.App("WhatsApp", "com.whatsapp"),
        AppMatch.App("Calculator", "com.example.calc"),
        AppMatch.App("GPay", "com.google.android.apps.nbu.paisa.user"),
        AppMatch.App("Google Play Store", "com.android.vending"),
        AppMatch.App("Instagram", "com.instagram.android"),
        AppMatch.App("Subway Runner", "com.example.runner"),
        AppMatch.App("Maps", "com.google.android.apps.maps"),
    )

    private fun found(said: String) = (AppMatch.find(said, apps) as? AppMatch.Result.Found)?.app?.label

    @Test fun teluguScriptIsWrittenInLatinLetters() {
        assertEquals("yuutyuub", Telugu.toLatin("యూట్యూబ్"))
        assertEquals("oopen", Telugu.toLatin("ఓపెన్"))
        assertEquals("cheyi", Telugu.loose("చెయ్యి"))
        assertEquals("open youtube", Telugu.toLatin("open youtube"))
        assertEquals(listOf("యూట్యూబ్", "ఓపెన్"), Words.of("యూట్యూబ్ ఓపెన్"))
    }

    @Test fun appNamesSaidInTeluguScriptAreFound() {
        assertEquals("YouTube", found("యూట్యూబ్"))
        assertEquals("WhatsApp", found("వాట్సాప్"))
        assertEquals("Calculator", found("కాలిక్యులేటర్"))
        assertEquals("GPay", found("గూగుల్ పే"))
        assertEquals("Google Play Store", found("ప్లే స్టోర్"))
        assertEquals("Instagram", found("ఇన్‌స్టాగ్రామ్"))
        assertEquals("Subway Runner", found("సబ్‌వే రన్నర్"))
        assertEquals("Maps", found("మ్యాప్స్"))
        assertTrue(AppMatch.find("పుస్తకం", apps) !is AppMatch.Result.Found)
    }

    @Test fun englishNamesStillMatchAsBefore() {
        assertEquals("YouTube", found("youtube"))
        assertEquals("YouTube Music", found("youtube music"))
        assertEquals("GPay", found("google pay"))
    }

    @Test fun teluguOrderOpensAndSearchesWithoutTheModel() {
        assertEquals(FastPath.Ask.Open("యూట్యూబ్"), FastPath.parse("యూట్యూబ్ ఓపెన్ చెయ్యి"))
        assertEquals(FastPath.Ask.Open("YouTube"), FastPath.parse("YouTube open cheyyi"))
        assertEquals(FastPath.Ask.Open("వాట్సాప్"), FastPath.parse("వాట్సాప్ ని ఓపెన్ చెయ్యండి"))
        assertEquals(FastPath.Ask.Open("కాలిక్యులేటర్"), FastPath.parse("కాలిక్యులేటర్ తెరువు"))
        assertEquals(FastPath.Ask.Open("యూట్యూబ్"), FastPath.parse("ఓపెన్ యూట్యూబ్"))
        assertEquals(FastPath.Ask.Search("యూట్యూబ్", "తెలుగు పాటలు"), FastPath.parse("యూట్యూబ్ లో తెలుగు పాటలు సెర్చ్ చెయ్యి"))
        assertEquals(FastPath.Ask.Search("YouTube", "telugu songs"), FastPath.parse("YouTube lo telugu songs play cheyyi"))
        assertEquals(FastPath.Ask.Open("WhatsApp"), FastPath.parse("WhatsApp teruvu"))
        assertEquals(FastPath.Ask.Search("YouTube", "Telugu songs"), FastPath.parse("YouTube lo Telugu songs search cheyyi"))
    }

    @Test fun longerTeluguAsksGoToTheModel() {
        assertNull(FastPath.parse("వాట్సాప్ ఓపెన్ చేసి రవికి మెసేజ్ పంపు"))
        assertNull(FastPath.parse("ఇది ఓపెన్ చెయ్యి"))
        assertNull(FastPath.parse("ఆశాకి కాల్ చెయ్యి"))
        assertNull(FastPath.parse("ఈరోజు వాతావరణం ఎలా ఉంది"))
    }

    @Test fun instantCommandsInTelugu() {
        assertEquals(QuickCommand.WAIT, QuickCommand.match("ఆగు"))
        assertEquals(QuickCommand.STOP, QuickCommand.match("ఆపు"))
        assertEquals(QuickCommand.NO, QuickCommand.match("వద్దు"))
        assertEquals(QuickCommand.BACK, QuickCommand.match("వెనక్కి"))
        assertEquals(QuickCommand.SCROLL_DOWN, QuickCommand.match("స్క్రోల్ డౌన్"))
        assertEquals(QuickCommand.HOME, QuickCommand.match("హోమ్"))
        assertEquals(QuickCommand.WAIT, QuickCommand.match("aagu bro"))
        assertEquals(QuickCommand.STOP, QuickCommand.match("aapu"))
        assertEquals(QuickCommand.NO, QuickCommand.match("vaddu"))
        assertEquals(QuickCommand.BACK, QuickCommand.match("venakki"))
        assertEquals(QuickCommand.SCROLL_DOWN, QuickCommand.match("కిందికి"))
        assertEquals(QuickCommand.SCROLL_UP, QuickCommand.match("scroll up"))
        assertNull(QuickCommand.match("యూట్యూబ్ లో పాటలు పెట్టు"))
        assertNull(QuickCommand.match("tell me a joke"))
    }

    @Test fun autoStartsInEnglish() {
        assertEquals("en-IN", SpeechLanguage.listenAs(SpeechLanguage.AUTO))
        assertEquals("te-IN", SpeechLanguage.listenAs("te-IN"))
        assertEquals(listOf("en-IN", "te-IN"), SpeechLanguage.offlineChoices(SpeechLanguage.AUTO))
        assertEquals(listOf("te-IN", "en-IN"), SpeechLanguage.offlineChoices(SpeechLanguage.AUTO, current = "te-IN"))
        assertEquals(listOf("en-US"), SpeechLanguage.offlineChoices("en-US"))
        assertEquals("en-IN", SpeechLanguage.englishVoice(SpeechLanguage.AUTO))
    }

    @Test fun theBriefSaysWhenRepliesMustBeEnglish() {
        val screen = Screen(1000, 2000, emptyList(), "", "", keyboard = false, jpeg = null, takenAt = 1L)
        assertFalse(Brief.user(PlanRequest("x", false, emptyList(), screen)).contains("VOICE:"))
        assertTrue(Brief.user(PlanRequest("x", false, emptyList(), screen, englishOnly = true)).contains("VOICE: English only"))
    }

    @Test fun aTeluguOpenNeedsNoModel() = runBlocking {
        val phone = ListPhone()
        val requests = mutableListOf<PlanRequest>()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pilot = Pilot(phone, scripted(requests), scope, {}, {}, "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 })
        try {
            pilot.onHeard("యూట్యూబ్ ఓపెన్ చెయ్యి", final = true)
            repeat(300) { if (phone.done.isEmpty()) delay(10) }
            assertTrue(requests.isEmpty())
            assertEquals(Move.Launch("YouTube"), phone.done.first())
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    @Test fun withoutATeluguVoiceItSaysSoOnceAndRepliesInEnglish() = runBlocking {
        val phone = ListPhone()
        val requests = mutableListOf<PlanRequest>()
        val spoken = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val pilot = Pilot(phone, scripted(requests), scope, {}, { logs.add(it) }, "com.kasthuri.jarvis",
            clock = { System.nanoTime() / 1_000_000 }, speak = { spoken.add(it) })
        pilot.speaksTelugu = false
        try {
            pilot.onHeard("ఈరోజు వాతావరణం ఎలా ఉంది", final = true)
            repeat(300) { if (logs.none { it.startsWith("Done") }) delay(10) }
            assertEquals(1, spoken.count { it.contains("no Telugu voice") })
            assertTrue(requests.first().englishOnly)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    private fun scripted(requests: MutableList<PlanRequest>) = object : Planner {
        override val name = "script"
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            onMove(Move.Reply("It's sunny."))
            onMove(Move.Finish("answered"))
        }
    }

    private class ListPhone : PhoneControl {
        val done = mutableListOf<Move>()
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..15).map { Element(it, "text", "Line $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            return Screen(1000, 2000, els, "Notes", "com.example.notes", keyboard = false, jpeg = null, takenAt = System.nanoTime() + done.size)
        }
        override suspend fun perform(move: Move, screen: Screen) { done.add(move) }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun appNames(): List<String> = listOf("YouTube", "Calculator")
    }
}
