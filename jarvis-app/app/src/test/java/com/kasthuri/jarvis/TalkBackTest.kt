package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Approval
import com.kasthuri.jarvis.agent.Echo
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.agent.StepProgress
import com.kasthuri.jarvis.service.SessionNotice
import com.kasthuri.jarvis.service.SessionNotice.Button
import com.kasthuri.jarvis.service.StepReader
import com.kasthuri.jarvis.speech.ReaderEcho
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub issue 9: what TalkBack users hear and can press, and that nothing can say yes for them. */
class TalkBackTest {
    private val step = AgentStatus(Phase.ACTING, "Opening Swiggy", progress = StepProgress(1, 4, "Searching for biryani"))
    private val send = Approval(Risk.SEND, target = "Send", to = "Team group", app = "WhatsApp", body = "On my way")

    // ---- the notification ----

    @Test fun noticeShowsTheStepWithStopAndMute() {
        val n = SessionNotice.of(step, muted = false)
        assertEquals("Opening Swiggy", n.title)
        assertEquals("Step 2 of 4 \u00B7 Searching for biryani", n.text)
        assertEquals(listOf(Button.STOP, Button.MUTE), n.buttons)
    }

    @Test fun mutedNoticeOffersUnmute() {
        val n = SessionNotice.of(AgentStatus.listening, muted = true)
        assertEquals("Muted", n.title)
        assertEquals(listOf(Button.STOP, Button.UNMUTE), n.buttons)
    }

    @Test fun askingNoticeHasOnlyNoAndStop() {
        val asking = AgentStatus(Phase.CONFIRMING, send.title, approval = send)
        val n = SessionNotice.of(asking, muted = false)
        assertEquals("Send this message?", n.title)
        assertTrue(n.text.contains("Team group") && n.text.contains("On my way"))
        assertEquals(listOf(Button.NO, Button.STOP), n.buttons)
    }

    @Test fun countdownNoticeHasCancel() {
        val n = SessionNotice.of(AgentStatus(Phase.CONFIRMING, "Confirming", "Send to Team group", countdown = 2), muted = false)
        assertEquals(listOf(Button.CANCEL, Button.STOP), n.buttons)
    }

    @Test fun noNotificationButtonCanEverSayYes() {
        // The only buttons that exist stop, cancel, say no or mute.
        assertEquals(setOf("Stop", "Mute", "Unmute", "No", "Cancel"), Button.values().map { it.label }.toSet())
        val all = listOf(
            step, AgentStatus.listening, AgentStatus(Phase.CONFIRMING, send.title, approval = send),
            AgentStatus(Phase.DONE, "Your turn", "Pick the size", canResume = true),
            AgentStatus(Phase.CONFIRMING, "Confirming", "Send", countdown = 3),
        )
        for (status in all) for (muted in listOf(false, true)) {
            val labels = SessionNotice.of(status, muted).buttons.map { it.label }
            assertFalse(labels.any { it in setOf("Send", "Yes", "Call", "Post", "Carry on", "Pay") })
        }
    }

    // ---- reading steps out ----

    @Test fun eachNewStepIsReadOnce() {
        val r = StepReader()
        assertEquals("Step 2 of 4. Searching for biryani.", r.onStatus(step, speaking = null, justSaid = null))
        assertNull(r.onStatus(step, speaking = null, justSaid = null))
        // A tap inside the same step says nothing new.
        assertNull(r.onStatus(step.copy(label = "Tapping"), speaking = null, justSaid = null))
        val next = AgentStatus(Phase.ACTING, "Typing", progress = StepProgress(2, 4, "Pick the biryani"))
        assertEquals("Step 3 of 4. Pick the biryani.", r.onStatus(next, speaking = null, justSaid = null))
    }

    @Test fun tapsScrollsAndLooksAreNotRead() {
        for (label in listOf("Tapping", "Scrolling", "Looking", "Typing", "Typing and sending", "Going back", "Waiting", "Planning", "Next step")) {
            assertNull(label, StepReader.lineFor(AgentStatus(Phase.ACTING, label, "open youtube")))
        }
        assertEquals("Opening YouTube", StepReader.lineFor(AgentStatus(Phase.ACTING, "Opening YouTube")))
        assertEquals("Searching YouTube", StepReader.lineFor(AgentStatus(Phase.ACTING, "Searching YouTube")))
    }

    /** His build 80 test, 11:23:09 to 11:23:38: build 80 read every one of these moves. */
    @Test fun replayYouTubeTaskReadsOnlyWhereItGoes() {
        val r = StepReader()
        val labels = listOf(
            "Opening YouTube", "Tapping", "Typing and sending", "Looking", "Tapping", "Looking", "Tapping", "Tapping",
            "Tapping", "Tapping", "Tapping",
        )
        val read = labels.mapNotNull { r.onStatus(AgentStatus(Phase.ACTING, it), speaking = null, justSaid = null) }
        assertEquals(listOf("Opening YouTube"), read)
    }

    @Test fun neverReadsOverJarvissOwnVoice() {
        val r = StepReader()
        assertNull(r.onStatus(step, speaking = "On it.", justSaid = "On it."))
        assertEquals("Step 2 of 4. Searching for biryani.", r.onQuiet(justSaid = "On it."))
        assertNull(r.onQuiet(justSaid = null))
    }

    @Test fun aStepThatEndedWhileJarvisTalkedIsNotReadLate() {
        val r = StepReader()
        assertNull(r.onStatus(step, speaking = "On it.", justSaid = null))
        assertNull(r.onStatus(AgentStatus.listening, speaking = "Done.", justSaid = null))
        assertNull(r.onQuiet(justSaid = "Done."))
    }

    @Test fun skipsWhatJarvisJustSaid() {
        val r = StepReader()
        val plain = AgentStatus(Phase.ACTING, "Opening Swiggy")
        assertNull(r.onStatus(plain, speaking = null, justSaid = "Opening Swiggy."))
    }

    @Test fun questionsAnswersAndListeningAreLeftToJarvissVoice() {
        assertNull(StepReader.lineFor(AgentStatus.listening))
        assertNull(StepReader.lineFor(AgentStatus(Phase.THINKING, "Thinking")))
        assertNull(StepReader.lineFor(AgentStatus(Phase.CONFIRMING, send.title, approval = send)))
        assertNull(StepReader.lineFor(AgentStatus(Phase.ACTING, "Answer", "It's 30 degrees")))
        assertNull(StepReader.lineFor(AgentStatus(Phase.DONE, "Done", "Opened Swiggy")))
    }

    // ---- the mic and TalkBack's voice ----

    @Test fun micDropsWhatTalkBackJustRead() {
        val echo = ReaderEcho(windowMs = 5_000)
        echo.readOut("Opening Swiggy. Step 2 of 4.", now = 1_000)
        assertTrue(echo.isEcho("opening swiggy step 2", now = 2_000))
        assertFalse(echo.isEcho("order chicken biryani", now = 2_000))
        assertFalse(echo.isEcho("opening swiggy step 2", now = 6_500))
    }

    /**
     * His build 80 test, 11:23:11: Jarvis was saying its plan. The Telugu model wrote "అే", the
     * English model "And?". Only the Telugu guess was checked, so Jarvis cut itself off and
     * started the task again with "అే" as a new command.
     */
    @Test fun replayEchoInTheOtherVersionIsJarvissOwnVoice() {
        val saying = "I'll search YouTube for the Nandini channel, open it, and play its latest video."
        val own = { t: String -> Echo.isEcho(t, saying) }
        assertTrue(Echo.anyVersion("అే", listOf("And?"), own))
    }

    @Test fun aStopOrNoIsAlwaysTheUsersEvenIfAnotherVersionSoundsLikeTheEcho() {
        val saying = "Okay, I'll play the video and open YouTube."
        val own = { t: String -> Echo.isEcho(t, saying) }
        assertFalse(Echo.anyVersion("stop", listOf("Open YouTube"), own))
        assertFalse(Echo.anyVersion("no", listOf("Open YouTube"), own))
        assertFalse(Echo.anyVersion("wait wait", listOf("the video"), own))
    }

    @Test fun withNoOtherVersionsTheEchoCheckIsUnchanged() {
        val saying = "Opening Swiggy."
        val own = { t: String -> Echo.isEcho(t, saying) }
        assertTrue(Echo.anyVersion("opening swiggy", emptyList(), own))
        assertFalse(Echo.anyVersion("order biryani", emptyList(), own))
        // A user's own words stay theirs when no version is Jarvis's.
        assertFalse(Echo.anyVersion("order biryani", listOf("ఆర్డర్ బిర్యానీ"), own))
    }

    /** His build 80 test, 11:29:33: a lone "ఆ" crashed the app-name finder (NoSuchElementException). */
    @Test fun replayOneLetterSoundDoesNotCrashTheAppFinder() {
        val apps = listOf(AppMatch.App("YouTube", "yt"), AppMatch.App("Calendar", "cal"))
        assertTrue(AppMatch.nearest("ఆ", apps, 5).isEmpty())
        assertEquals(listOf("YouTube"), AppMatch.nearest("open youtube", apps, 5).map { it.label })
    }

    @Test fun withoutTalkBackNothingIsDropped() {
        val echo = ReaderEcho()
        assertFalse(echo.isEcho("open swiggy", now = 0))
        assertFalse(echo.isEcho("open swiggy", now = 10_000))
    }
}
