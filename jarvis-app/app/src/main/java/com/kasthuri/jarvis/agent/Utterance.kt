package com.kasthuri.jarvis.agent

/**
 * Speech recognizers often end a sentence at the first short pause, so "open the" can arrive
 * as a finished sentence. A sentence that ends on a word that needs something after it is
 * treated as unfinished: Jarvis waits a moment for the rest before acting on it.
 */
object Utterance {
    private val needsMore = setOf(
        // articles and possessives
        "a", "an", "the", "my", "your", "his", "her", "our", "their", "this", "that", "these", "those", "some",
        // prepositions
        "to", "for", "in", "into", "on", "onto", "at", "of", "with", "from", "about", "by", "near", "like",
        // joining words
        "and", "or", "but", "then", "so", "also", "plus", "minus", "times",
        // actions that need a target
        "open", "launch", "start", "search", "find", "play", "show", "call", "message", "text", "send",
        "type", "write", "book", "check", "set", "add", "split", "go", "put", "turn", "switch", "tell", "what",
        "is", "are",
    )

    val prepositions = setOf("to", "for", "in", "into", "on", "onto", "at", "of", "with", "from", "about", "by", "near", "like")

    /** Words that start a question. A question can end on "for" or "about" and still be complete. */
    val questionStarts = setOf(
        "what", "who", "whom", "whose", "where", "when", "which", "why", "how",
        "did", "do", "does", "is", "are", "was", "were", "have", "has", "had", "can", "could", "would", "will",
    )

    fun unfinished(text: String): Boolean {
        val words = Words.of(text)
        if (words.isEmpty()) return false
        val last = words.last()
        if (last !in needsMore) return false
        // "So you know what my name is?" ends on "is", but the question mark says it's whole.
        if (words.size >= 4 && text.trimEnd().endsWith("?")) return false
        if (words.size >= 3 && words.first() in questionStarts && last in prepositions) return false
        return true
    }

    /** True when the start of a sentence looks like a question, so it shouldn't start any moves early. */
    fun startsAsQuestion(text: String): Boolean {
        val words = StatusQuestion.withoutPoliteness(Words.of(text))
        val first = words.firstOrNull() ?: return false
        return first in questionStarts || first == "tell"
    }

    /** The held start of a sentence followed by what came after it. */
    fun join(lead: String, rest: String): String = listOf(lead.trim(), rest.trim()).filter { it.isNotEmpty() }.joinToString(" ")
}
