package com.kasthuri.jarvis.agent

/**
 * Reads a short spoken or typed answer to "Should I?": yes, no, or neither. Anything longer
 * than a few words is a new instruction, not an answer.
 */
object Consent {
    enum class Answer { YES, NO }

    /**
     * What an answer that isn't a plain yes or no means, worked out from the question and the sound
     * of it rather than from a list of words. Only [YES] lets a step run.
     */
    enum class Meaning {
        YES, NO,
        /** They want it done another way, or something else. */
        CHANGE,
        UNCLEAR;

        companion object {
            /**
             * [adds] is what the answer asks for that the step doesn't do yet ("in English"), as read by
             * whoever judged it. Then it isn't a yes to the step as it stands, whatever the verdict says;
             * and a yes that comes without that reading isn't sure enough.
             */
            fun of(word: String, adds: String?): Meaning {
                val said = values().firstOrNull { it.name.equals(word.trim(), ignoreCase = true) } ?: UNCLEAR
                return when {
                    said != YES -> said
                    adds == null -> UNCLEAR
                    adds.isNotBlank() -> CHANGE
                    else -> YES
                }
            }
        }
    }

    internal const val MAX_WORDS = 5

    /** Said to be friendly or to think: they never change what an answer means. */
    internal val fillers = setOf("please", "hey", "um", "uh", "jarvis", "bro", "ra", "andi", "just")

    private val yes = phrases(
        "yes", "yeah", "yep", "yup", "ya", "yea", "sure", "ok", "okay", "confirm", "confirmed", "correct",
        "do it", "go ahead", "go for it", "yes do it", "send it", "yes send", "yes send it", "ok send it",
        "okay send it", "call them", "yes call", "yes call them", "post it", "yes post", "yes post it",
        "delete it", "yes delete", "yes delete it", "remember it", "yes remember", "of course", "alright", "all right",
        // Telugu, written loosely in Latin letters.
        "avunu", "sare", "ha", "haa", "haan", "ok cheyi", "cheyi", "chey", "pampu", "pampinchu", "pampey",
        "avunu pampu", "sare pampu", "call cheyi", "avunu cheyi", "sare cheyi", "gurtu pettuko",
    )

    private val no = phrases(
        "no", "nope", "nah", "no no", "don't", "dont", "do not", "don't send", "dont send", "don't do it",
        "dont do it", "not now", "no thanks", "no thank you", "cancel", "cancel it", "stop", "never mind",
        "nevermind", "wait no", "not that", "don't call", "dont call", "don't post", "dont post", "forget it",
        // Telugu.
        "vadu", "vaddu", "kadu", "ledu", "apu", "agu", "vadu vadu", "pampaku", "pampakandi", "cheyaku",
    )

    /** Words that answer yes with another yes after them ("yes, please do it"). "Ok" alone is too loose for that. */
    private val leadingYes = phrases("yes", "yeah", "yep", "yup", "sure", "avunu", "sare", "haan")

    /** A clear yes stands among [words], or a whole phrase of two words or more that agrees ("go do it right"). "Ok" alone is too loose here too. */
    internal fun hasClearYes(words: List<String>): Boolean = words.any { it in leadingYes } ||
        (2..words.size).any { n -> (0..words.size - n).any { words.subList(it, it + n).joinToString(" ") in yes } }

    private fun phrases(vararg all: String): Set<String> = all.map { p -> Telugu.words(p).joinToString(" ") }.toSet()

    fun parse(text: String): Answer? {
        val words = Telugu.words(text).filter { it !in fillers }
        if (words.size > MAX_WORDS) return null
        return plain(words)
    }

    /**
     * Only words that are all understood make a plain answer: "yes, in English" and "no, to Ravi" say
     * more than yes or no, and what they add must not get lost.
     */
    private fun plain(words: List<String>): Answer? {
        if (words.isEmpty()) return null
        val said = words.joinToString(" ")
        if (said in no) return Answer.NO
        if (said in yes) return Answer.YES
        val rest = plain(words.drop(1)) ?: return null
        return when (words.first()) {
            in no -> Answer.NO.takeIf { it == rest }
            in leadingYes -> Answer.YES.takeIf { it == rest }
            else -> null
        }
    }
}
