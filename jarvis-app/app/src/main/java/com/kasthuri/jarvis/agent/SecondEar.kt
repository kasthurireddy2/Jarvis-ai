package com.kasthuri.jarvis.agent

/**
 * What came of the second hearing (Gemini) for one sentence, handed on with the sentence itself.
 *
 * [lines] are the phone's own guesses of that sentence, one per speech model, neither better than
 * the other. [answered] is false when Gemini gave no words (no key, too slow, limit used up), so
 * the guesses are all there is. [sameAs] is the number of the guess that Gemini says has the same
 * words, 0 for none.
 */
class SecondEar(
    val sentence: Long,
    val lines: List<String>,
    val answered: Boolean = false,
    val sameAs: Int = 0,
    val ms: Long = 0,
    val slow: Boolean = false,
    val quotaUsedUp: Boolean = false,
    /** The used-up limit is the day's, not the minute's. */
    val today: Boolean = false,
    /** What the sentence means as an answer, when Jarvis was waiting for one and Gemini heard it. */
    val means: Consent.Meaning? = null,
    /** The sentence began while Jarvis was still speaking. */
    val overVoice: Boolean = false,
    /** Gemini heard the sentence as Telugu, whichever letters it then wrote it in. */
    val telugu: Boolean = false,
    /** Said without the agent's name right after a task, and it seems to be about that task. */
    val afterthought: Boolean = false,
)

/**
 * Whether two ways of writing a sentence are the same words. Strict on purpose: when it isn't
 * clear, the answer is no and the brain plans again.
 */
object SameWords {

    /** The guesses in [ear] that say the same as [heard], by index. */
    fun matching(heard: String, ear: SecondEar): Set<Int> = ear.lines.indices.filter { i ->
        val line = ear.lines[i]
        same(heard, line) || (ear.sameAs == i + 1 && soundsSame(heard, line))
    }.toSet()

    /** The same letters, whatever the capitals, spaces and full stops. */
    fun same(a: String, b: String): Boolean {
        val x = AppMatch.squash(a)
        return x.isNotEmpty() && x == AppMatch.squash(b)
    }

    /**
     * The same consonants in the same order and the same numbers, so "YouTube open cheyava" and its
     * Telugu spelling meet, while "Ravi" and "Rani", or 7 and 8, never do. Vowels can still differ
     * ("Ravi", "Reva"), so this counts only together with Gemini's own word that the guess is the same.
     * English writes "message" with a g and Telugu writes the j that is heard, so a letter that
     * English spelling can make soft counts either way.
     */
    fun soundsSame(a: String, b: String): Boolean {
        val x = Telugu.words(a).joinToString("")
        val y = Telugu.words(b).joinToString("")
        if (x.isEmpty() || y.isEmpty()) return false
        if (x.filter { it.isDigit() } != y.filter { it.isDigit() }) return false
        val said = readings(x)
        return readings(y).any { it in said }
    }

    private val soft = mapOf('g' to 'j', 'c' to 's')

    /** The consonants of [letters], for each way its g's and c's before e, i or y can be read. */
    private fun readings(letters: String): Set<String> {
        val spots = letters.indices.filter { letters[it] in soft && letters.getOrNull(it + 1)?.let { n -> n in "eiy" } == true }.take(MAX_SOFT)
        return (0 until (1 shl spots.size)).map { pick ->
            val read = StringBuilder(letters)
            spots.forEachIndexed { i, at -> if (pick shr i and 1 == 1) read[at] = soft.getValue(letters[at]) }
            Telugu.skeleton(read.toString())
        }.toSet()
    }

    private const val MAX_SOFT = 4
}
