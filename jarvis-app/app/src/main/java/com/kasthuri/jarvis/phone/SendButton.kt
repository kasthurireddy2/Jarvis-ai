package com.kasthuri.jarvis.phone

import com.kasthuri.jarvis.agent.Words

/**
 * Finds a chat's own Send button once a message is in its box. In most chat apps the keyboard's
 * action key only starts a new line, so the message goes out by this button.
 */
object SendButton {
    private val names = listOf("send", "send message", "పంపు", "పంపించు", "పంపండి").map { Words.of(it) }

    private fun says(v: SearchEntry.View): Boolean {
        val label = v.desc.ifBlank { v.text }
        // Its label decides when it has one: "Send payment" is never this button, whatever its id is.
        return if (label.isNotBlank()) Words.of(label) in names else v.id.substringAfterLast('/') == "send"
    }

    /** The Send button beside the message box [field], or -1 when it isn't there or isn't the only one. */
    fun beside(field: Int, views: List<SearchEntry.View>): Int {
        val box = views.getOrNull(field) ?: return -1
        val found = views.indices.filter { i ->
            val v = views[i]
            i != field && !v.editable && v.width > 0 && v.height > 0 && says(v) &&
                v.top + v.height > box.top && v.top < box.top + box.height
        }
        return found.singleOrNull() ?: -1
    }
}
