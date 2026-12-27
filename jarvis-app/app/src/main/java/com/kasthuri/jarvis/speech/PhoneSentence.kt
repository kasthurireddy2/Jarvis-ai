package com.kasthuri.jarvis.speech

import com.kasthuri.jarvis.agent.Utterance
import com.kasthuri.jarvis.agent.Words

/**
 * For the phone's own speech recognizer only: when Jarvis ends a sentence itself, and which
 * words the sentence keeps. Phone recognizers often end a sentence with no final words, or with
 * fewer words than they already showed ("open" after showing "open Swiggy"), and some never
 * answer after being asked to finish. The words already heard are kept in all these cases, so a
 * command is never lost. Pure, so it can be tested on a computer. The on-device speech models
 * don't use this.
 */
class PhoneSentence {
    /** The latest words the recognizer showed for this sentence, or empty. */
    var latest: String = ""
        private set

    /** The words so far. Returns how long they may stay the same before Jarvis ends the sentence. */
    fun partial(text: String): Long {
        latest = text.trim()
        // "open…" needs the app's name: give the speaker time to say it instead of cutting them off.
        return if (Utterance.unfinished(latest)) UNFINISHED_GAP_MS else GAP_MS
    }

    /**
     * The sentence's words, given the recognizer's final words (empty when it gave none): its
     * final words when they hold the whole sentence, else the words it showed before.
     */
    fun finalText(result: String): String {
        val done = result.trim()
        if (done.isEmpty()) return latest
        val shown = Words.of(latest)
        val said = Words.of(done)
        val cutShort = said.size < shown.size && shown.subList(0, said.size) == said
        return if (cutShort) latest else done
    }

    fun clear() {
        latest = ""
    }

    companion object {
        /** Words unchanged this long: the sentence is over. */
        const val GAP_MS = 1_500L
        /** The same, when the words stop on one that needs more ("open", "the", "to"). */
        const val UNFINISHED_GAP_MS = 3_000L
        /** After Jarvis asks the recognizer to finish, the longest wait for its answer. */
        const val ANSWER_WAIT_MS = 2_000L
    }
}
