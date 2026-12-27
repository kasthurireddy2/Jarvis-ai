package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.MissionReport
import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.agent.RecentsScreen
import com.kasthuri.jarvis.agent.StatusQuestion
import com.kasthuri.jarvis.agent.Utterance
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTest {
    @Test fun sentencesCutOffMidWayAreHeld() {
        assertTrue(Utterance.unfinished("I just wanted to open the"))
        assertTrue(Utterance.unfinished("search for"))
        assertTrue(Utterance.unfinished("split the screen and"))
        assertFalse(Utterance.unfinished("open YouTube"))
        assertFalse(Utterance.unfinished("check what is 120 + 60"))
        assertFalse(Utterance.unfinished(""))
        assertEquals("I just wanted to open the YouTube", Utterance.join("I just wanted to open the", " YouTube"))
        assertEquals("YouTube", Utterance.join("", "YouTube"))
    }

    @Test fun questionsAboutTheAgentItself() {
        assertTrue(StatusQuestion.matches("did you book"))
        assertTrue(StatusQuestion.matches("are you doing"))
        assertTrue(StatusQuestion.matches("What are you doing?"))
        assertTrue(StatusQuestion.matches("is it done"))
        assertFalse(StatusQuestion.matches("are you able to open settings"))
        assertFalse(StatusQuestion.matches("open YouTube"))
        assertFalse(StatusQuestion.matches("did you know that the weather in the city is hot today"))
    }

    @Test fun statusAnswersComeFromWhatHappened() {
        assertEquals("I haven't done anything yet. Tell me what you'd like.", StatusQuestion.answer(null))
        val failed = MissionReport("book a taxi to the station", false, "Opened the taxi app", null, "Can't read the screen right now")
        assertEquals("No, I couldn't finish \u201Cbook a taxi to the station\u201D: Can't read the screen right now", StatusQuestion.answer(failed))
        val busy = MissionReport("open YouTube", true, "Opened YouTube", null, null)
        assertEquals("I'm still working on it. Last step: Opened YouTube.", StatusQuestion.answer(busy))
        val done = MissionReport("check what is 120 + 60", false, null, "180", null)
        assertEquals("180", StatusQuestion.answer(done))
        val plain = MissionReport("open YouTube", false, null, null, null)
        assertEquals("I finished \u201Copen YouTube\u201D.", StatusQuestion.answer(plain))
    }

    @Test fun closeEverythingIsAQuickCommand() {
        assertEquals(QuickCommand.CLOSE_ALL, QuickCommand.match("okay close everything"))
        assertEquals(QuickCommand.CLOSE_ALL, QuickCommand.match("Close all apps."))
        assertNull(QuickCommand.match("close the YouTube app"))
    }

    @Test fun findsClearAllOnTheRecentsScreen() {
        fun el(id: Int, name: String) = Element(id, "button", name, "", 0, id * 100, 1000, id * 100 + 80, editable = false, toggle = false)
        fun screen(vararg els: Element) = Screen(1000, 2000, els.toList(), "Launcher", "launcher", keyboard = false, jpeg = null, takenAt = 1L)
        assertEquals(3, RecentsScreen.clearAll(screen(el(1, "YouTube"), el(2, "Screenshot"), el(3, "Clear all")))?.id)
        assertEquals(1, RecentsScreen.clearAll(screen(el(1, "Close all"), el(2, "Calculator")))?.id)
        assertNull(RecentsScreen.clearAll(screen(el(1, "YouTube"), el(2, "Calculator"))))
    }
}
