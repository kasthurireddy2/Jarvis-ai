package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Screen

/**
 * The pages one request has been through, to notice when it opened something and went back from it.
 * A page counts as the same one when at least half of what it shows is, because a list hardly ever
 * comes back exactly as it was.
 */
class Trail {
    private class Stop(val pkg: String, val things: Set<String>, var tapped: String = "")

    private val stops = mutableListOf<Stop>()

    /** The request is on [screen] now. The name of what it had tapped here, when it has been away and come back. */
    fun at(screen: Screen): String? {
        val now = Stop(screen.pkg, Landing.things(screen))
        val before = stops.indexOfLast { same(it, now) }
        val away = before >= 0 && before < stops.lastIndex
        val name = if (away) stops[before].tapped.takeIf { it.isNotBlank() } else null
        stops.add(now)
        return name?.take(NAME)
    }

    /** What was tapped on the page it was on last. */
    fun tapped(name: String) {
        stops.lastOrNull()?.tapped = name
    }

    private fun same(a: Stop, b: Stop): Boolean {
        if (a.pkg != b.pkg || a.things.isEmpty() || b.things.isEmpty()) return false
        return a.things.count { it in b.things } * 2 >= maxOf(a.things.size, b.things.size)
    }

    private companion object {
        const val NAME = 60
    }
}
