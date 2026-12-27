package com.kasthuri.jarvis

import com.kasthuri.jarvis.model.Anchor
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnchorTest {
    private fun key(id: Int, name: String, left: Int, top: Int) =
        Element(id, "button", name, "", left, top, left + 200, top + 200, editable = false, toggle = false)

    private fun screen(pkg: String, vararg els: Element) =
        Screen(1000, 2000, els.toList(), "Calc ($pkg)", pkg, keyboard = false, jpeg = null, takenAt = els.size.toLong())

    private val before = screen("calc", key(1, "1", 0, 1200), key(2, "2", 250, 1200), key(3, "+", 750, 1200))

    // After the first key, the calculator shows a number at the top and every key moves down one id.
    private val after = screen(
        "calc",
        Element(1, "text", "1", "", 0, 100, 1000, 300, editable = false, toggle = false),
        key(2, "1", 0, 1200), key(3, "2", 250, 1200), key(4, "+", 750, 1200),
    )

    @Test fun followsAKeyToItsNewId() {
        assertEquals(Move.Tap(3), Anchor.follow(Move.Tap(2), before, after))
        assertEquals(Move.Tap(4, sensitive = true), Anchor.follow(Move.Tap(3, sensitive = true), before, after))
    }

    @Test fun stopsWhenTheTargetMovedOrWentAway() {
        val scrolled = screen("calc", key(1, "1", 0, 600), key(2, "2", 250, 600))
        assertNull(Anchor.follow(Move.Tap(2), before, scrolled))
        assertNull(Anchor.follow(Move.Tap(3), before, scrolled))
        assertNull(Anchor.follow(Move.Tap(1), before, screen("other.app", key(1, "1", 0, 1200))))
    }

    @Test fun aSpotTapStaysWhenTheSameThingIsThere() {
        val spot = Move.TapAt(100, 650)
        assertEquals(spot, Anchor.follow(spot, before, after))
        val changed = screen("calc", key(1, "Delete", 0, 1200))
        assertNull(Anchor.follow(spot, before, changed))
    }
}
