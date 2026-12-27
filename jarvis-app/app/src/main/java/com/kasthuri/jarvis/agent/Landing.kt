package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.Screen

/**
 * How a page comes up after a step. Many apps show an empty page at once, only its bars and a spinner,
 * and what was asked for a second or more later. A plan made on the empty page taps the bars.
 */
object Landing {
    /** This many new things, making up a quarter of the page or taking the place of half of it, are a page and not a detail. */
    private const val NEW = 3
    private val digits = Regex("\\d+")

    /** Whether [now] is a page that wasn't there yet on [then]. A clock, a counter or a passing ad isn't. */
    fun arrived(then: Screen, now: Screen): Boolean {
        if (now.contentPrint == then.contentPrint) return false
        val had = things(then)
        val has = things(now)
        val new = has.count { it !in had }
        val gone = had.count { it !in has }
        return new >= NEW && (now.pkg != then.pkg || new * 4 >= has.size || gone * 2 >= had.size)
    }

    /** Only bars at the edges and nothing in between: a page that hasn't been filled yet looks like this, spinner or not. */
    fun hollow(page: Screen): Boolean {
        var end = 0
        var gap = 0
        for (e in page.elements.filter { it.name.isNotBlank() }.sortedBy { it.top }) {
            gap = maxOf(gap, e.top - end)
            end = maxOf(end, e.bottom)
        }
        return maxOf(gap, page.heightPx - end) * 5 >= page.heightPx * 3
    }

    /**
     * Whether [move] is what a plan made on an unfilled page looks like: nothing in the middle of [page],
     * and it goes for one of the bars, or gives up. A tap on something the page does show is never that.
     */
    fun tooSoon(move: Move, page: Screen): Boolean = when (move) {
        is Move.Tap -> page.element(move.id)?.let { atEdge(it, page) } == true && hollow(page)
        is Move.Reply, is Move.YourTurn, Move.Back, is Move.Scroll -> hollow(page)
        else -> false
    }

    /** In the top sixth, where the status bar and an app's own bar are, or down with the tabs. */
    private fun atEdge(e: Element, page: Screen) = e.bottom * 6 <= page.heightPx || e.top * 8 >= page.heightPx * 7

    /** Things on [now] that weren't on [then]. */
    fun new(then: Screen?, now: Screen): Int = things(now).let { has -> if (then == null) has.size else things(then).let { had -> has.count { it !in had } } }

    fun things(screen: Screen): Set<String> =
        screen.elements.filter { it.name.isNotBlank() }.map { "${it.role} ${it.name.replace(digits, "#")}" }.toSet()

    /** Whether a step brings up another page, which then needs time to load. */
    fun opens(move: Move): Boolean = when (move) {
        is Move.Tap, is Move.TapAt, is Move.Launch, is Move.Search, is Move.Split, Move.Back -> true
        is Move.Type -> move.submit
        else -> false
    }

    /** Steps that go by what is on the screen. Opening an app or searching in it does not. */
    fun goesByScreen(move: Move): Boolean = when (move) {
        is Move.Launch, is Move.Search, is Move.Split, Move.Home, is Move.Plan, is Move.Steps, is Move.Pause, Move.Look -> false
        else -> true
    }

    /** The one thing on [now] that is what [move] was to tap on [then], wherever it went. Null when it's gone or there are several. */
    fun moved(move: Move, then: Screen, now: Screen): Move? {
        val old = (move as? Move.Tap)?.let { then.element(it.id) } ?: return null
        if (now.pkg != then.pkg || old.name.isBlank()) return null
        fun same(e: Element) = e.role == old.role && e.name == old.name && e.ref == old.ref
        fun Screen.like() = if (old.within == 0) elements else parts
        if (then.like().count(::same) != 1) return null
        return now.like().filter(::same).singleOrNull()?.let { move.copy(id = it.id) }
    }
}
