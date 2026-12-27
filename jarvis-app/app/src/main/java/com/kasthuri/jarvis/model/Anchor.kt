package com.kasthuri.jarvis.model

import kotlin.math.abs

/**
 * The model plans a batch of taps against one screen, but the screen can change under it:
 * a calculator shows a new number after each key, and every element after it gets a new id.
 * Before each tap after the first, the planned target is looked up again on the fresh screen,
 * by what it is (role, name, resource id) and where it is. If it's still there, the tap goes to
 * its new id. If it moved or vanished, the batch stops and the model looks again.
 */
object Anchor {

    /** The move to make on [now] in place of [move], which was planned on [before]; null if its target is gone. */
    fun follow(move: Move, before: Screen, now: Screen): Move? {
        if (now.pkg != before.pkg) return null
        return when (move) {
            is Move.Tap -> {
                val old = before.element(move.id) ?: return null
                val found = find(old, before, now) ?: return null
                move.copy(id = found.id)
            }
            is Move.TapAt -> {
                val x = before.px(move.gx)
                val y = before.py(move.gy)
                if (same(before.elementAt(x, y), now.elementAt(x, y), now)) move else null
            }
            else -> move
        }
    }

    /** Parts are looked for among the parts, everything else among the rest. */
    private fun Screen.like(old: Element) = if (old.within == 0) elements else parts

    private fun tolerance(screen: Screen) = maxOf(16, screen.widthPx / 50)

    private fun find(old: Element, before: Screen, now: Screen): Element? {
        if (old.name.isEmpty() && old.ref.isEmpty()) {
            return now.like(old).firstOrNull {
                it.role == old.role && it.left == old.left && it.top == old.top && it.right == old.right && it.bottom == old.bottom
            }
        }
        val tol = tolerance(now)
        return now.like(old)
            .filter { it.role == old.role && it.name == old.name && it.ref == old.ref }
            .filter { abs(it.cx - old.cx) <= tol && abs(it.cy - old.cy) <= tol }
            .minByOrNull { abs(it.cx - old.cx) + abs(it.cy - old.cy) }
    }

    private fun same(a: Element?, b: Element?, now: Screen): Boolean {
        if (a == null || b == null) return a == null && b == null
        val tol = tolerance(now)
        return a.role == b.role && a.name == b.name && a.ref == b.ref &&
            abs(a.cx - b.cx) <= tol && abs(a.cy - b.cy) <= tol
    }
}
