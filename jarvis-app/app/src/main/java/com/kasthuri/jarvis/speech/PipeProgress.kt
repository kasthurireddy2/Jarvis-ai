package com.kasthuri.jarvis.speech

/** A write alone only proves that the pipe buffered audio. Compare with unread bytes. */
internal class PipeProgress {
    private var sent = 0L
    private var consumed = 0L
    private var stalled = 0

    fun reset() {
        sent = 0
        consumed = 0
        stalled = 0
    }

    fun update(captured: Int, written: Int, buffered: Int): Boolean {
        sent += written
        val read = sent - buffered
        if (read > consumed) {
            consumed = read
            stalled = 0
        } else {
            stalled += captured
        }
        // Three seconds of 16 kHz mono PCM16 without any reader progress.
        check(stalled < 96_000) { "recognizer did not consume microphone audio" }
        return consumed > 0
    }
}
