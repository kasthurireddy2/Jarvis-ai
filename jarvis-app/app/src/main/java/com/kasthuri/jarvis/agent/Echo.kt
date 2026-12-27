package com.kasthuri.jarvis.agent

/**
 * While Jarvis speaks, the microphone also hears its voice. Words that are mostly what it is
 * saying are its own echo; anything else is the user talking over it, who should be heard.
 */
object Echo {
    private const val SHARE = 0.6

    fun isEcho(heard: String, spoken: String): Boolean {
        val words = Words.of(heard)
        if (words.isEmpty()) return true
        val said = Words.of(spoken).toSet()
        if (said.isEmpty()) return false
        val shared = words.count { it in said }
        return shared >= SHARE * words.size
    }

    /**
     * The two speech models (or the recognizer's guesses) can write the same sound differently: the
     * picked version may be a Telugu guess while another version is plainly Jarvis's own words.
     * So any version that [isOwn] counts, except that a stop, wait, yes or no in the picked version
     * is always the user's.
     */
    fun anyVersion(heard: String, others: List<String>, isOwn: (String) -> Boolean): Boolean {
        if (isOwn(heard)) return true
        if (others.isEmpty() || Words.of(heard).firstOrNull() in kept || Consent.parse(heard) != null) return false
        return others.any { Words.of(it).isNotEmpty() && isOwn(it) }
    }

    /**
     * Whether [heard], from a sentence that began while Jarvis was saying [spoken], could be a
     * badly heard piece of it: every word starts like one of its words. Its question holds the very
     * words of the answer, so this errs on the side of its own voice.
     */
    fun mightBe(heard: String, spoken: String): Boolean {
        val said = Telugu.words(spoken).map { AppMatch.sound(it) }
        val words = Telugu.words(heard).map { AppMatch.sound(it) }.filter { it.isNotEmpty() }
        return words.isNotEmpty() && words.all { w -> said.any { it.commonPrefixWith(w).length >= maxOf(1.0, w.length * SHARE) } }
    }

    /** First words that are always the user speaking, whatever the other versions say. */
    private val kept = setOf("stop", "wait", "cancel", "no", "yes", "hold", "pause", "aagu", "apu", "aapu", "vaddu", "avunu")

    /** A delayed echo needs a phrase match. Keep fresh short commands like "stop" usable. */
    fun isDelayedEcho(heard: String, spoken: String): Boolean {
        val words = Words.of(heard)
        val said = Words.of(spoken)
        return words.isNotEmpty() && (words == said || (words.size >= 3 && Words.containsPhrase(said, words)))
    }

    /** Two replies that say nearly the same thing, so the second needn't be spoken. */
    fun sameMessage(a: String, b: String): Boolean {
        val x = Words.of(a).toSet()
        val y = Words.of(b).toSet()
        if (x.isEmpty() || y.isEmpty()) return false
        val common = x.intersect(y).size
        return common >= 0.7 * minOf(x.size, y.size)
    }
}
