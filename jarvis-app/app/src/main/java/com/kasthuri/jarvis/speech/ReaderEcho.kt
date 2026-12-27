package com.kasthuri.jarvis.speech

import com.kasthuri.jarvis.agent.Echo
import com.kasthuri.jarvis.agent.Words

/**
 * What TalkBack just read out for Jarvis. The microphone hears TalkBack like any voice, so for a
 * few seconds words that are mostly what it read are dropped, the same way Jarvis's own voice is.
 * Nothing is ever recorded here while TalkBack is off.
 */
class ReaderEcho(private val windowMs: Long = WINDOW_MS) {
    @Volatile private var text = ""
    @Volatile private var until = 0L

    fun readOut(words: String, now: Long) {
        text = words
        until = now + windowMs
    }

    fun isEcho(heard: String, now: Long): Boolean {
        if (now >= until || text.isEmpty() || Words.of(heard).isEmpty()) return false
        return Echo.isEcho(heard, text)
    }

    companion object {
        const val WINDOW_MS = 5_000L
    }
}
