package com.kasthuri.jarvis.agent

/**
 * One-word and filler utterances. A speech model hears a lone short word with no sentence around
 * it, so it often lands on a near miss ("damn" for "done"); and "uh", "okay" or "hmm" said while
 * the work goes on is not an instruction.
 */
object ShortWords {

    private val fillers = setOf(
        "uh", "um", "umm", "uhm", "hmm", "hm", "ah", "oh", "okay", "ok", "so", "well", "yeah", "right", "alright",
        "wow", "oops", "huh", "mm", "mmm", "er", "erm", "bro", "accha", "acha", "sare", "haa", "ha",
    )

    /**
     * The short commands a lone word is most likely to be, in the state the assistant is in:
     * while it asks, only yes and no; otherwise the words that steer the work.
     */
    fun expected(asking: Boolean, paused: Boolean): List<String> = when {
        asking -> listOf("yes", "no")
        paused -> listOf("done", "stop", "yes", "no")
        else -> listOf("stop", "wait", "done", "next", "back", "home", "yes", "no")
    }

    /**
     * A single word the speech model wrote that means nothing here ("damn" when the user said
     * "done"): the expected short command that sounds the same, by a sound key of its consonants.
     * Null when the word already means something, or no command, or more than one, sounds like it.
     */
    fun soundsLike(heard: String, expected: List<String>, meaningful: (String) -> Boolean): String? {
        val words = Words.of(heard)
        if (words.size != 1) return null
        val word = words[0]
        if (word in expected || meaningful(word)) return null
        val key = soundKey(word)
        val matches = expected.filter { close(soundKey(it), key) }
        return matches.singleOrNull()
    }

    /** Consonants that sound alike share a letter; vowels and soft letters after the first sound drop out. */
    fun soundKey(word: String): String {
        val w = word.lowercase().filter { it in 'a'..'z' }
        if (w.isEmpty()) return ""
        fun group(c: Char): Char? = when (c) {
            'b', 'p' -> 'p'
            'd', 't' -> 't'
            'm', 'n' -> 'n'
            'g', 'k', 'c', 'q' -> 'k'
            's', 'z', 'x' -> 's'
            'f', 'v' -> 'f'
            'l', 'r' -> 'l'
            'j' -> 'j'
            else -> null
        }
        val out = StringBuilder()
        w.forEachIndexed { i, c ->
            val g = group(c) ?: if (i == 0) c else null
            if (g != null && (out.isEmpty() || out.last() != g)) out.append(g)
        }
        return out.toString()
    }

    /**
     * All sounds of a word in Latin letters, vowels too: consonants that differ only in the voice (p, b) are
     * one, and of a vowel only whether it is a front one.
     */
    fun sounds(word: String): String {
        val out = StringBuilder()
        for (c in word.lowercase()) {
            val s = when (c) {
                'a', 'o', 'u' -> 'a'
                'e', 'i', 'y' -> 'i'
                else -> soundKey(c.toString()).firstOrNull() ?: continue
            }
            if (out.isEmpty() || out.last() != s) out.append(s)
        }
        return out.toString()
    }

    /** The same key, or, for longer keys, one sound apart. */
    private fun close(a: String, b: String): Boolean {
        if (a == b) return a.length >= 2
        if (minOf(a.length, b.length) < 3) return false
        return editDistance(a, b) <= 1
    }

    private fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        return d[a.length][b.length]
    }

    /** Nothing but filler sounds: "uh", "okay", "hmm okay". */
    fun onlyFiller(heard: String): Boolean {
        val words = Words.of(heard)
        return words.isNotEmpty() && words.size <= 3 && words.all { it in fillers }
    }

    /** Words that start a stop or a correction: only these pause the work while the sentence is still coming. */
    private val holdStarts = setOf(
        "stop", "wait", "no", "not", "don", "dont", "hold", "pause", "cancel", "never", "wrong", "apu", "agu", "vaddu", "kadu",
    )

    fun startsAHold(partial: String): Boolean = Words.of(partial).firstOrNull() in holdStarts
}
