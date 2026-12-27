package com.kasthuri.jarvis.agent

/**
 * The name the user gave the agent, as it turns up in what they say during a session. Names are
 * compared by sound, in either script, because a speech model has never seen the user's own choice.
 *
 * The name counts as a call only where a call stands: alone, or at the edge of the sentence and set
 * off from the rest by a mark or by the rest being a whole command. "Message Bob" stays what it is.
 */
class AgentName(private val name: String) {

    private val want = sound(name)
    private val size = tokens(name).size

    /** Nothing was said but the name, with a greeting or a "please" at most. */
    fun alone(line: String): Boolean {
        val all = tokens(line)
        if (all.isEmpty() || all.size > size + 1 + MAX_LEAD + MAX_TAIL || QuickCommand.match(line) != null) return false
        val (_, end) = first(line, all) ?: return false
        val rest = all.drop(end)
        // "Bob, Bob!"
        return rest.size <= MAX_TAIL && rest.all { small(it.value) } || (rest.isNotEmpty() && alone(line.substring(rest.first().range.first)))
    }

    /** The agent is called in [line]: the name comes first, or it stands at the end of a request that is whole without it. */
    fun calls(line: String): Boolean {
        val all = tokens(line)
        return first(line, all) != null || last(line, all) != null
    }

    /** [line] without the call at its start or end: "Bob, open YouTube" is "open YouTube". Any other line comes back as it is. */
    fun without(line: String): String {
        val all = tokens(line)
        first(line, all)?.let { (_, end) ->
            val next = all.getOrNull(end) ?: return line
            val rest = line.substring(next.range.first).trim()
            if (setOff(line, all[end - 1], next) || ownWork(rest)) return rest
        }
        return last(line, all)?.takeIf(::ownWork) ?: line
    }

    /** What comes before the name at the end of [line], when the name only calls: "open YouTube, Bob". */
    private fun last(line: String, all: List<MatchResult>): String? {
        val end = all.indexOfLast { !small(it.value) || same(listOf(it), 0, 1) } + 1
        for (n in sizes()) {
            val from = end - n
            if (from < 1 || !same(all, from, end)) continue
            val before = line.substring(0, all[from - 1].range.last + 1).trim()
            if (setOff(line, all[from - 1], all[from]) || ownWork(before)) return before
        }
        return null
    }

    /** Where the name stands at the start, after nothing but a greeting: from which word to which. */
    private fun first(line: String, all: List<MatchResult>): Pair<Int, Int>? {
        for (start in 0..minOf(MAX_LEAD, all.lastIndex)) {
            if (start > 0 && !small(all[start - 1].value)) return null
            for (n in sizes()) if (start + n <= all.size && same(all, start, start + n)) return start to start + n
        }
        return null
    }

    /** A speech model may write one name as two words, or two as one. */
    private fun sizes() = listOf(size, size + 1, size - 1).filter { it > 0 }

    private fun same(all: List<MatchResult>, from: Int, to: Int): Boolean {
        val said = all.subList(from, to).joinToString("") { it.value }
        if (want.isEmpty()) return false
        val heard = sound(said)
        if (heard == want) return true
        // Telugu letters spell the vowels of a foreign name each time another way.
        return (Telugu.has(said) || Telugu.has(name)) && rough(heard).let { it.length >= MIN_ROUGH && it == rough(want) }
    }

    /** A mark stands between the two words, as after a name that is called out. */
    private fun setOff(line: String, a: MatchResult, b: MatchResult) =
        line.substring(a.range.last + 1, b.range.first).any { it in MARKS }

    /** The rest is something Jarvis does by itself, so it is whole without the name. */
    private fun ownWork(rest: String) =
        QuickCommand.match(rest) != null || FastPath.parse(rest) != null || FastPath.leadApp(rest) != null || StatusQuestion.matches(rest)

    private companion object {
        const val MAX_LEAD = 3
        const val MAX_TAIL = 2
        const val MIN_ROUGH = 2
        const val MARKS = ",.!?;:\u2026\u2013\u2014"

        private val word = Regex("[\\p{L}\\p{M}\\p{N}\u200C\u200D]+")
        private val greetings = setOf("hey", "hi", "hello")

        fun tokens(text: String): List<MatchResult> = word.findAll(text).toList()

        /** A greeting, a filler, or a single sound like "ఏ". */
        fun small(word: String): Boolean {
            val w = word.lowercase()
            if (w in greetings || ShortWords.onlyFiller(w) || QuickCommand.filler(w)) return true
            return Telugu.loose(w).length == 1 || (Telugu.has(w) && greetings.any { g -> Telugu.skeleton(g).let { it.length > 1 && it == Telugu.skeleton(w) } })
        }

        fun sound(text: String): String {
            val latin = Telugu.toLatin(text).lowercase().replace("x", "ks").replace(Regex("c(?!h)"), "k")
            return AppMatch.sound(latin)
        }

        /** Only whether a vowel is a front one (e, i) or not, and no vowel at the end, where Telugu script adds one. */
        fun rough(sound: String): String {
            val out = StringBuilder()
            for (c in sound) {
                val v = when (c) {
                    'a', 'o', 'u' -> 'a'
                    'e', 'i' -> 'i'
                    else -> c
                }
                if (out.isEmpty() || out.last() != v) out.append(v)
            }
            return out.toString().let { if (it.length > MIN_ROUGH) it.removeSuffix("a") else it }
        }
    }
}
