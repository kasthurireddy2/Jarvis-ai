package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.FastPath
import com.kasthuri.jarvis.agent.MissionReport
import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.agent.Replies
import com.kasthuri.jarvis.agent.StatusQuestion
import com.kasthuri.jarvis.agent.Utterance
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.MoveCodec
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure word handling behind the build 6 fixes: app names, quick paths, questions, replies. */
class WordsTest {

    private val apps = listOf(
        AppMatch.App("Vaikunta Darshan", "org.example.darshan"),
        AppMatch.App("YouTube", "com.google.android.youtube"),
        AppMatch.App("YouTube Music", "com.google.android.apps.youtube.music"),
        AppMatch.App("Calculator", "com.example.calc"),
        AppMatch.App("Maps", "com.google.android.apps.maps"),
        AppMatch.App("Ola Cabs", "org.example.cabs"),
        AppMatch.App("Ola Maps", "org.example.olamaps"),
    )

    private fun found(said: String) = (AppMatch.find(said, apps) as? AppMatch.Result.Found)?.app?.label

    @Test fun appNamesThatSpeechGetsWrongStillMatch() {
        assertEquals("Vaikunta Darshan", found("vaikuntha dharshan"))
        assertEquals("Vaikunta Darshan", found("vykunta darshan app"))
        assertEquals("Vaikunta Darshan", found("Vaikunta Darshan application"))
        assertEquals("Vaikunta Darshan", found("vaikuntadarshan map"))
        assertEquals("YouTube", found("you tub"))
        assertEquals("YouTube", found("YouTube"))
        assertEquals("Calculator", found("calculater"))
        assertEquals("Maps", found("map"))
    }

    @Test fun unknownOrUnclearAppNamesAreNotGuessed() {
        assertEquals(AppMatch.Result.None, AppMatch.find("zebra notes", apps))
        val unsure = AppMatch.find("ola", apps)
        assertTrue(unsure is AppMatch.Result.Unsure)
        assertEquals(setOf("Ola Cabs", "Ola Maps"), (unsure as AppMatch.Result.Unsure).choices.map { it.label }.toSet())
    }

    @Test fun theModelIsShownTheNearestApps() {
        val near = AppMatch.nearest("open vykunta darshan please", apps, 3).map { it.label }
        assertEquals("Vaikunta Darshan", near.first())
        assertFalse(near.contains("Calculator"))
    }

    @Test fun plainOpenAndSearchSkipTheModel() {
        assertEquals(FastPath.Ask.Open("YouTube"), FastPath.parse("open YouTube"))
        assertEquals(FastPath.Ask.Open("vaikuntha dharshan"), FastPath.parse("please open vaikuntha dharshan"))
        assertEquals(FastPath.Ask.Search("YouTube", "cooking videos here"), FastPath.parse("open YouTube and search for cooking videos here"))
        assertEquals(FastPath.Ask.Search("Maps", "Coffee near me"), FastPath.parse("search for Coffee near me on Maps"))
        assertEquals(FastPath.Ask.Search("YouTube", "lofi music"), FastPath.parse("play lofi music on YouTube"))
        assertNull(FastPath.parse("open WhatsApp and send hi to the group"))
        assertNull(FastPath.parse("open settings and turn off wifi"))
        assertNull(FastPath.parse("what is the time"))
        assertNull(FastPath.parse("open YouTube then split it with Chrome"))
        assertNull(FastPath.parse("search for the price in this app"))
        assertNull(FastPath.parse("find the search box in this app"))
        assertNull(FastPath.parse("open it"))
    }

    @Test fun politeAndLongerStatusQuestionsAreRecognised() {
        assertTrue(StatusQuestion.matches("could you please tell me what did you search for"))
        assertTrue(StatusQuestion.matches("what are you doing bro"))
        assertFalse(StatusQuestion.matches("can you search for cooking videos"))
        assertFalse(StatusQuestion.matches("could you open YouTube"))
        assertTrue(StatusQuestion.aboutTheAssistant("could you please tell me what exactly did you search for in that app just now"))
        assertFalse(StatusQuestion.aboutTheAssistant("what is the weather today"))
    }

    @Test fun statusAnswersSayWhatWasSearched() {
        val done = MissionReport("open YouTube and search for cats", false, "Sent cats", "The results are showing", null, typed = "cats", opened = "YouTube")
        assertEquals("I searched for \u201Ccats\u201D.", StatusQuestion.answer(done, "what did you search for"))
        assertEquals("I opened YouTube.", StatusQuestion.answer(done, "which app did you open"))
        assertEquals("The results are showing", StatusQuestion.answer(done, "what are you doing"))
    }

    @Test fun aQuestionEndingInForIsComplete() {
        assertFalse(Utterance.unfinished("what did you search for"))
        assertFalse(Utterance.unfinished("could you please tell me what did you search for"))
        assertTrue(Utterance.unfinished("search for"))
        assertTrue(Utterance.unfinished("I just wanted to open the"))
        assertTrue(Utterance.startsAsQuestion("could you please tell me what"))
        assertFalse(Utterance.startsAsQuestion("open YouTube and"))
    }

    @Test fun interruptionsAndClosingAreQuickCommands() {
        assertEquals(QuickCommand.WAIT, QuickCommand.match("wait a sec"))
        assertEquals(QuickCommand.WAIT, QuickCommand.match("Hold on"))
        assertEquals(QuickCommand.RESUME, QuickCommand.match("go on"))
        assertEquals(QuickCommand.NO, QuickCommand.match("no no"))
        assertEquals(QuickCommand.NO, QuickCommand.match("that's wrong bro"))
        assertEquals(QuickCommand.CLOSE_APP, QuickCommand.match("close it"))
        assertEquals(QuickCommand.CLOSE_APP, QuickCommand.match("close this app"))
        assertNull(QuickCommand.match("not YouTube"))
        assertNull(QuickCommand.match("pause"))
    }

    @Test fun repliesAreShortAndHaveNoDashes() {
        assertEquals("I searched YouTube for cats.", Replies.clean("Done \u2014 I searched YouTube for cats."))
        assertEquals("It's 82%. That's fine.", Replies.clean("It's 82% \u2014 that's fine."))
        val long = Replies.clean("word ".repeat(80))
        assertTrue(long.length <= Replies.MAX_CHARS + 1)
        assertTrue(long.endsWith("\u2026"))
    }

    @Test fun searchMovesRoundTrip() {
        val move = Move.Search("YouTube", "cats")
        assertEquals(move, MoveCodec.decode(MoveCodec.encode(move)))
        assertEquals(move, MoveCodec.decode("""{"do":"search","app":"YouTube","text":"cats"}"""))
        assertNull(MoveCodec.decode("""{"do":"search","app":"YouTube"}"""))
    }

    @Test fun theBriefMarksTheLatestSentenceAppsAndEarlierTasks() {
        val screen = Screen(1000, 2000, emptyList(), "Home (launcher)", "launcher", keyboard = false, jpeg = null, takenAt = 1L)
        val text = Brief.user(
            PlanRequest(
                goal = "open the temple app\nnot YouTube", speaking = false, history = emptyList(), screen = screen,
                apps = listOf("Vaikunta Darshan"), earlier = listOf("1. (2 min ago) the user said \u201Copen YouTube\u201D; you did: Opened YouTube"),
            )
        )
        assertTrue(text.contains("LATEST (corrects anything above): not YouTube"))
        assertTrue(text.contains("APPS: Vaikunta Darshan"))
        assertTrue(text.contains("EARLIER (the user's earlier requests this session, oldest first):\n1. (2 min ago) the user said \u201Copen YouTube\u201D"))
        val one = Brief.user(PlanRequest("open YouTube", false, emptyList(), screen))
        assertFalse(one.contains("LATEST"))
        assertFalse(one.contains("APPS"))
    }
}
