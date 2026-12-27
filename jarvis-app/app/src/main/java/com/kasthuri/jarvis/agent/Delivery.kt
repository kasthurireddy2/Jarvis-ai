package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Screen

/**
 * Whether a chat message really went out, read from the screen before and after its Send was
 * pressed. A button that was pressed is no proof: only the message in the chat is.
 */
class Delivery(private val text: String, private val before: Screen) {

    enum class State {
        /** The message is new in the chat, and its box is empty. */
        SENT,
        /** The message is still in its box. */
        IN_BOX,
        /** The box is empty or gone, and the message can't be read in the chat. */
        UNSEEN,
    }

    private val label = Guard.messageBox(before)?.name?.substringBefore(": ").orEmpty()
    private val wanted = key(text)
    /** How many lines of the chat the last look could read, for the log. */
    var lines = 0
        private set

    fun on(now: Screen): State {
        val box = Guard.messageBox(now) ?: return State.UNSEEN
        return when {
            box.name != label && holds(box.name.removePrefix("$label: ")) -> State.IN_BOX
            appeared(now) -> State.SENT
            else -> State.UNSEEN
        }
    }

    /** The same words may already stand in the chat, so it takes one more of them, or a new last line. */
    private fun appeared(now: Screen): Boolean {
        val was = said(before)
        val are = said(now)
        lines = are.size
        return are.count { it } > was.count { it } || (are.lastOrNull() == true && was.lastOrNull() != true)
    }

    /** For each line of the chat, from the top, whether it holds the message. */
    private fun said(screen: Screen): List<Boolean> {
        val box = Guard.messageBox(screen) ?: return emptyList()
        return screen.elements
            .filter { !it.editable && it.name.isNotBlank() && it.cy > screen.heightPx * Chat.HEADER && it.cy < box.top }
            .sortedBy { it.bottom }.map { holds(it.name) }
    }

    private fun holds(name: String): Boolean {
        if (wanted.isEmpty()) return name.contains(text.trim())
        return Words.containsPhrase(Words.of(name), wanted)
    }

    private companion object {
        /** A screen reading cuts long names short, so the start of a long message has to do. */
        const val ENOUGH = 60

        fun key(text: String): List<String> {
            val t = text.trim()
            val words = Words.of(t.take(ENOUGH))
            // The last word may have been cut in the middle.
            return if (t.length > ENOUGH && words.size > 1) words.dropLast(1) else words
        }
    }
}
