package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PaymentPolicy

/**
 * Whose chat is open, read from the screen and not taken from the brain's word: a message goes to
 * whoever the open chat belongs to, whatever name the plan gives.
 */
class Chat(
    val title: String,
    /** The user's own chat: WhatsApp marks it so at the top. */
    val own: Boolean,
    /** The app is in a language whose mark for the user's own chat is known, so no mark means someone else's. */
    val marksKnown: Boolean,
) {

    companion object {
        /** WhatsApp's names for the line at the top of a chat. */
        private val titleIds = listOf("conversation_contact_name", "conversation_contact")

        /** How WhatsApp marks the user's own chat, in English and Telugu. */
        private val ownMarks = listOf("(you)", "message yourself", "(మీరు)")

        /** The part of the screen, from the top, that holds a chat's title line. */
        internal const val HEADER = 0.11

        /** The title line is the widest thing up there; the arrow, the calls and the menu are narrow. */
        private const val TITLE_WIDTH = 0.25

        /** The chat whose message box is on [screen]. Null when no chat is open, or its title can't be read. */
        fun of(screen: Screen): Chat? {
            if (screen.pkg !in PaymentPolicy.chatFirst || Guard.messageBox(screen) == null) return null
            val header = screen.elements.filter { !it.editable && it.name.isNotBlank() && it.cy < screen.heightPx * HEADER }
            val line = titleIds.firstNotNullOfOrNull { id -> header.firstOrNull { it.ref == id } }
                ?: header.filter { it.right - it.left > screen.widthPx * TITLE_WIDTH }.maxByOrNull { it.right - it.left }
                ?: return null
            val own = header.any { e -> ownMarks.any { it in e.name.lowercase() } }
            return Chat(name(line), own, Guard.namesItsBox(screen))
        }

        /** "Ravi · online" and "Ravi. last seen today" are both Ravi. */
        private fun name(e: Element) = e.name.substringBefore(" · ").substringBefore(". ").trim().take(40)

        /** What the top of the screen holds, by its views' own ids, for the log when the title can't be read. */
        fun describeHeader(screen: Screen): String =
            screen.elements.filter { it.cy < screen.heightPx * HEADER }.joinToString(", ") { "${it.role} ${it.ref.ifEmpty { "no id" }}" }

        /**
         * Whether [said] holds a word of the chat's [title], by its sound, so "రవికి" names Ravi. A
         * phone number counts when its last digits were said.
         */
        fun named(title: String, said: String): Boolean {
            val words = Words.of(Telugu.toLatin(said))
            val digits = title.filter { it.isDigit() }
            if (digits.length >= 6 && title.none { it.isLetter() }) return said.filter { it.isDigit() }.takeLast(4).let { it.length == 4 && digits.endsWith(it) }
            return Words.of(Telugu.toLatin(title)).filter { w -> w.count { it.isLetter() } >= 2 }.any { name ->
                val key = Telugu.skeleton(name)
                words.any { w ->
                    AppMatch.sound(w) == AppMatch.sound(name) ||
                        // Telugu joins its endings to the name ("Ravi-ki", "Ravi-tho").
                        (key.length >= 2 && Telugu.skeleton(w).let { it.startsWith(key) && it.length - key.length <= 2 })
                }
            }
        }

        /** The chat app's own search box is what typing goes into: words in it reach nobody. */
        fun searching(screen: Screen): Boolean {
            if (screen.pkgs.any { it != screen.pkg } || !Guard.isChatApp(screen.pkg)) return false
            val box = screen.elements.filter { it.editable }.singleOrNull() ?: return false
            if (Guard.messageBox(screen) != null) return false
            return "search" in Words.of(box.ref) || "search" in Words.of(box.name.substringBefore(": "))
        }
    }
}
