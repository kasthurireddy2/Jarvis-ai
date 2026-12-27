package com.kasthuri.jarvis.stt.core

import com.kasthuri.jarvis.agent.LanguageGuess
import com.kasthuri.jarvis.agent.Telugu
import com.kasthuri.jarvis.agent.Words

/**
 * In Auto, both models hear each sentence: the English model and the Telugu one. This picks
 * whose text to use, by two things the benchmark showed work (163 of 168 real and command
 * clips right):
 * - the Telugu model is sure of itself on Telugu speech and unsure on English speech;
 * - English heard by the Telugu model comes out as words ending in consonants ("ఓపెన్", "సెర్చ్"),
 *   while Telugu words end in vowels.
 * A Telugu command verb ("చెయ్యి", "పెట్టు", "పంపు") always means Telugu, so mixed speech like
 * "YouTube open cheyyi" goes to the Telugu model, whose text the quick paths understand.
 */
object LanguagePick {

    enum class Pick { ENGLISH, TELUGU }

    /** Telugu verbs that end spoken commands, loosely in Latin letters (see [Telugu.loose]). */
    private val commandVerbs = setOf(
        "cheyi", "chey", "cheyu", "cheyandi", "cheseyi", "chesey", "cheyali", "petu", "petandi", "pampu", "pampandi",
        "teruvu", "teravu", "terichi", "chupinchu", "chupi", "chudu", "velu", "veli", "velandi", "kotu", "vetuku",
        "apu", "apandi", "agu", "tisey", "tiyi", "teyi", "musey", "musi", "pettu", "chepu", "chepandi",
    )

    /**
     * Share of the Telugu model's words that end in a consonant (with a virama, "్"). English
     * words in Telugu letters mostly do; Telugu words almost always end in a vowel.
     */
    fun consonantEndings(telugu: String): Float {
        val words = Words.of(telugu).filter { Telugu.has(it) }
        if (words.isEmpty()) return 0f
        return words.count { it.trimEnd('\u200C', '\u200D').endsWith('\u0C4D') }.toFloat() / words.size
    }

    fun hasCommandVerb(telugu: String): Boolean = Telugu.words(telugu).any { it in commandVerbs }

    /**
     * [teluguConfidence] is the Telugu model's average log-probability (0 is certain). The English
     * model's sureness didn't help in the benchmark, so it isn't used.
     */
    fun pick(english: String, telugu: String, teluguConfidence: Float): Pick {
        if (telugu.isBlank()) return Pick.ENGLISH
        // An empty English text isn't a sign of Telugu: the English model also hears nothing sometimes.
        if (hasCommandVerb(telugu)) return Pick.TELUGU
        return if (teluguConfidence - consonantEndings(telugu) > THRESHOLD) Pick.TELUGU else Pick.ENGLISH
    }

    /** From the benchmark: between -0.4 and -0.6 all scored best; the middle is kept. */
    const val THRESHOLD = -0.5f
}
