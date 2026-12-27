package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.Echo
import com.kasthuri.jarvis.speech.PipeProgress
import org.junit.Assert.*
import org.junit.Test

class NativeEchoTest {
    @Test fun bufferingDoesNotCountAsRecognition() {
        val progress = PipeProgress()
        assertFalse(progress.update(640, 640, 640))
        assertTrue(progress.update(640, 640, 640))
        progress.reset()
        assertFalse(progress.update(640, 640, 640))
    }

    @Test fun unsupportedRecognizerOrStuckReaderTriggersFallback() {
        val progress = PipeProgress()
        progress.update(640, 640, 0)
        repeat(149) { progress.update(640, 0, 0) }
        assertThrows(IllegalStateException::class.java) { progress.update(640, 0, 0) }
    }

    @Test fun healthyReaderSurvivesLongCommands() {
        val progress = PipeProgress()
        repeat(2000) { assertTrue(progress.update(640, 640, 0)) }
    }

    @Test fun delayedReplyDoesNotBlockNewInstructions() {
        val previous = "I can stop the video for you."
        assertTrue(Echo.isDelayedEcho("stop the video for you", previous))
        assertFalse(Echo.isDelayedEcho("stop", previous))
        assertFalse(Echo.isDelayedEcho("scroll down", previous))
        assertFalse(Echo.isDelayedEcho("pause the video", previous))
        assertTrue(Echo.isDelayedEcho("వీడియో ఓపెన్ చేశాను", "వీడియో ఓపెన్ చేశాను."))
    }
}
