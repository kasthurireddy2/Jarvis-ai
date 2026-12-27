package com.kasthuri.jarvis.agent

/** What Jarvis knows about the latest mission, for answering "did you book it?" without the model. */
data class MissionReport(
    val goal: String,
    val running: Boolean,
    val lastStep: String?,
    val result: String?,
    val problem: String?,
    /** The last text it typed or searched for, if any. */
    val typed: String? = null,
    /** The last app it opened, if any. */
    val opened: String? = null,
)

/**
 * Short questions about Jarvis's own work ("what are you doing", "did you book") are answered
 * from what the agent already did. Sending them to the model made it open apps to look for an
 * answer, such as reading the user's ride history.
 */
object StatusQuestion {
    private val openers = listOf(
        "did you", "have you", "are you", "were you", "what are you", "what did you", "what have you",
        "is it done", "is that done", "are we done", "what happened", "what s happening", "what is happening",
        "where are you", "how is it going", "how s it going", "status", "any update",
    ).map { Words.of(it) }

    private val notAboutStatus = setOf("able", "help")

    /** Polite openings that don't change the question: "could you please tell me what you did". */
    private val polite = listOf(
        "could you please tell me", "can you please tell me", "would you please tell me", "could you tell me",
        "can you tell me", "would you tell me", "please tell me", "tell me", "hey", "bro", "so", "ok", "okay", "and",
    ).map { Words.of(it) }.sortedByDescending { it.size }

    private val searchWords = setOf("search", "searched", "type", "typed", "write", "wrote", "enter", "entered", "look", "looked")
    private val openWords = setOf("open", "opened", "launch", "launched")

    private const val MAX_WORDS = 10

    fun withoutPoliteness(words: List<String>): List<String> {
        var w = words
        var changed = true
        while (changed && w.isNotEmpty()) {
            changed = false
            for (p in polite) {
                if (p.size <= w.size && w.subList(0, p.size) == p) {
                    w = w.drop(p.size)
                    changed = true
                    break
                }
            }
        }
        while (w.isNotEmpty() && (w.last() == "bro" || w.last() == "please")) w = w.dropLast(1)
        return w
    }

    fun matches(utterance: String): Boolean {
        val words = withoutPoliteness(Words.of(utterance))
        if (words.isEmpty() || words.size > MAX_WORDS) return false
        if (words.any { it in notAboutStatus }) return false
        return openers.any { it.size <= words.size && words.subList(0, it.size) == it }
    }

    /** A question about Jarvis's own work, even a long one: it needs an answer, never a move. */
    fun aboutTheAssistant(utterance: String): Boolean {
        val words = withoutPoliteness(Words.of(utterance))
        if (words.size < 2 || words.first() !in Utterance.questionStarts) return false
        return words.take(4).contains("you") && words.none { it in notAboutStatus }
    }

    private val askVerbs = setOf("ask", "asked", "say", "said", "tell", "told", "want", "wanted", "request", "requested")
    private val pastWords = setOf("you", "earlier", "before", "first", "last", "today")

    /** "What did I ask you earlier?": a question about the user's own earlier requests. */
    fun aboutMyRequests(utterance: String): Boolean {
        val words = withoutPoliteness(Words.of(utterance))
        if (words.size < 3 || words.size > 12 || words.first() !in Utterance.questionStarts) return false
        return "i" in words && words.any { it in askVerbs } && words.any { it in pastWords }
    }

    fun answer(report: MissionReport?, question: String = ""): String {
        if (report == null) return "I haven't done anything yet. Tell me what you'd like."
        val asked = Words.of(question)
        if (!report.running) {
            if (asked.any { it in searchWords } && report.typed != null) return "I searched for \u201C${report.typed}\u201D."
            if (asked.any { it in openWords } && report.opened != null) return "I opened ${report.opened}."
        }
        val goal = report.goal.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(80)
        val result = report.result?.takeIf { it.isNotBlank() }?.let { Replies.clean(it) }
        return when {
            report.running -> "I'm still working on it" + (report.lastStep?.let { ". Last step: $it" } ?: "") + "."
            report.problem != null -> "No, I couldn't finish \u201C$goal\u201D: ${report.problem}"
            result != null -> result
            else -> "I finished \u201C$goal\u201D."
        }
    }
}
