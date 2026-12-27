package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Screen

/** Finds the button that closes every app on the recent apps screen. Phone brands name it differently. */
object RecentsScreen {
    private val names = listOf(
        "clear all", "close all", "close all apps", "clear all apps", "dismiss all", "clear", "close all tabs",
        "remove all", "clear all tasks", "close all tasks", "kill all", "clear recent apps", "clear recents",
        "close all recent apps", "clean up", "clear memory", "x",
    )
        .map { Words.of(it) }

    fun clearAll(screen: Screen): Element? {
        val buttons = screen.elements.filter { !it.editable && !it.toggle }
        for (name in names) {
            buttons.firstOrNull { said(it) == name || Words.of(it.ref) == name }?.let { return it }
        }
        return null
    }

    /** A button's name. Some phones write what it is into it as well: "Clear all , button". */
    private fun said(e: Element): List<String> {
        val words = Words.of(e.name)
        return if (words.size > 1 && words.last() == Words.of(ROLE).single()) words.dropLast(1) else words
    }

    private const val ROLE = "button"

    /** What the recent apps screen showed, for the session log when no button was found. */
    fun describe(screen: Screen): String =
        screen.elements.filter { !it.editable }.map { it.name.ifEmpty { it.ref } }.filter { it.isNotBlank() }
            .take(12).joinToString(", ") { it.take(30) }
}
