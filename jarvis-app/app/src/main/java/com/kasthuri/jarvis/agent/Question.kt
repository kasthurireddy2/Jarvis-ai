package com.kasthuri.jarvis.agent

/**
 * A step that waits for the user's yes, as whoever makes sense of the answer needs it: what was
 * [spoken], which [step] it is about in plain English, and what the card's two buttons say.
 */
class Question(val spoken: String, val step: String, private val yes: String, private val no: String) {

    /**
     * The answer, when the phone's own words already settle it: a plain yes or no, or what one of
     * the card's buttons says, in whatever language the card is. Null when it takes more than that.
     */
    fun settles(heard: String): Consent.Answer? = Consent.parse(heard) ?: button(heard)

    /**
     * The same for one answer written down by both speech models. Null also when one line says yes
     * and the other no: then only the sound can tell.
     */
    fun settles(lines: List<String>): Consent.Answer? = lines.mapNotNull(::settles).distinct().singleOrNull()

    /** The words on the card said back, also with a friendly word stuck on the end ("పంపబ్రో"). */
    fun button(heard: String): Consent.Answer? = when {
        says(no, heard) -> Consent.Answer.NO
        says(yes, heard) || yesAndButton(heard) -> Consent.Answer.YES
        else -> null
    }

    /**
     * A clear yes, and then one word that sounds like the button's, however it was spelled ("అవును
     * పంబో"). All its consonants have to be there and no others: a "don't" or another word has more.
     */
    private fun yesAndButton(heard: String): Boolean {
        val words = Telugu.words(heard).filter { it !in Consent.fillers }
        if (words.size < 2 || Consent.parse(words.dropLast(1).joinToString(" ")) != Consent.Answer.YES) return false
        val key = ShortWords.soundKey(Telugu.words(yes).singleOrNull() ?: return false)
        return key.length >= MIN_STEM && ShortWords.soundKey(words.last()) == key
    }

    /**
     * Whether a yes that an AI read into these words has anything in them to stand on: the button's own word
     * in any form of it ("పంపమని చెప్పా కదా"), a clear yes, or a plain "do it". Talk from the room can sound
     * willing to an AI ("we can do that"), and it says none of these. Long talk isn't an answer at all.
     */
    fun backsAYes(lines: List<String>): Boolean = lines.any { line ->
        val words = Telugu.words(line).filter { it !in Consent.fillers }
        val root = stem(Telugu.words(yes))
        words.size <= Consent.MAX_WORDS && (
            words.any { (root.length >= MIN_STEM && it.startsWith(root)) || FastPath.isDo(it) } || Consent.hasClearYes(words)
        )
    }

    /**
     * One short word that both speech models wrote badly, when the sound itself can't be asked about: one
     * line has the button's sounds one for one ("Bamboo" for "పంపు"), and the other differs in one of them
     * at most. A refusal adds a sound to the button's word, so it never fits.
     */
    fun soundsLikeYes(lines: List<String>): Boolean {
        val want = ShortWords.sounds(Telugu.words(yes).singleOrNull() ?: return false)
        val said = lines.map { Telugu.words(it) }
        if (want.count { it !in "ai" } < MIN_STEM || said.size < 2 || said.any { it.size != 1 }) return false
        val each = said.map { ShortWords.sounds(it[0]) }
        return each.any { it == want } && each.all { s -> s.length == want.length && s.indices.count { s[it] != want[it] } <= 1 }
    }

    private fun says(label: String, heard: String): Boolean {
        val want = stem(Telugu.words(label))
        if (want.length < MIN_STEM) return false
        val all = Telugu.words(heard).filter { it !in Consent.fillers }
        val words = all.dropLast(1).dropWhile(::leadsIn) + all.takeLast(1)
        if (stem(words) == want) return true
        val last = words.lastOrNull() ?: return false
        return Consent.fillers.any { f -> f.length >= 2 && last.length > f.length && last.endsWith(f) && stem(words.dropLast(1) + last.dropLast(f.length)) == want }
    }

    /** A yes in front of the button's word ("అవును పంపు"), or a lone vowel, the breath of a spoken one ("ఆ పంపు"). */
    private fun leadsIn(word: String) = (word.length == 1 && word[0] in "aeiou") || Consent.parse(word) == Consent.Answer.YES

    /**
     * The words run together, without the last vowel, which speech models often get wrong. All else
     * has to be the same: Telugu makes "don't send" out of "send" by adding to its end.
     */
    private fun stem(words: List<String>) = words.joinToString("").trimEnd('a', 'e', 'i', 'o', 'u')

    private companion object {
        const val MIN_STEM = 3
    }
}
