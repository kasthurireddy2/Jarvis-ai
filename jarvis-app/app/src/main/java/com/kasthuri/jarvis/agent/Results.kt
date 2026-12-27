package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Screen

/**
 * Whether the results of a search are on screen, read from the screen before and after it. When it
 * isn't clear the answer is no, and the brain looks at the screen itself, as always.
 */
object Results {
    /** New things on screen, and how many of them have to name what was searched for. */
    private const val NEW = 4
    private const val FITTING = 2
    private const val MIN_WORD = 3

    fun showing(query: String, before: Screen, now: Screen): Boolean {
        // With the keyboard still up, a list that fits the words is only suggestions.
        if (now.keyboard || now.hiddenNote != null) return false
        val had = before.elements.map { it.name }.toSet()
        val new = now.elements.filter { !it.editable && it.name.isNotBlank() && it.name !in had }.distinctBy { it.name }
        if (new.size < NEW) return false
        return fitting(query, new) >= FITTING
    }

    /** Whether the results of [query] are what is on screen now. */
    fun on(query: String, now: Screen): Boolean = !now.keyboard && now.hiddenNote == null && now.namedCount >= NEW && fitting(query, now) >= FITTING

    /** How many things on screen name what was searched for, the box it was typed into aside. */
    fun fitting(query: String, now: Screen): Int {
        val said = Words.of(query)
        return fitting(query, now.elements.filter { !it.editable && Words.of(it.name) != said }.distinctBy { it.name })
    }

    private fun fitting(query: String, things: List<Element>): Int {
        val all = Words.of(query)
        val wanted = all.filter { it.length >= MIN_WORD }.ifEmpty { all }
        return things.count { names(it.name, wanted) }
    }

    /** One of the words is enough: results for "petrol pump" are called "HP Petrol" too. Either script will do. */
    private fun names(line: String, wanted: List<String>): Boolean {
        val words = Words.of(line)
        return wanted.any { w ->
            words.any { it.startsWith(w) || ((Telugu.has(it) || Telugu.has(w)) && Telugu.skeleton(w).let { k -> k.length >= 2 && Telugu.skeleton(it) == k }) }
        }
    }
}
