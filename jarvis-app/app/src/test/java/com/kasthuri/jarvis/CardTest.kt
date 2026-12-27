package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Guard
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.agent.Trail
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.profile.Profile
import com.kasthuri.jarvis.profile.Veil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The food app session of Dec 25, 21:47 to 21:50, with the names changed: a dish whose Add button is drawn inside
 * its card, a request for another restaurant that opened and left five of them, and a "why not?" that
 * got the same line again.
 */
class CardTest {

    /** A menu with dishes as cards. Only a touch on the button itself adds; the middle of a card folds its text open and shut. */
    private class Menu(val showsParts: Boolean, val showsAdded: Boolean = true) : PhoneControl {
        var added = 0
        var folds = 0
        val done = mutableListOf<Move>()

        private fun card(id: Int, name: String, top: Int, open: Boolean) =
            Element(id, "button", "$name · \u20B965 · add button · A delectable treat" + if (open) " of crisp puris" else "", "container", 40, top, 1040, top + 400, false, false, "food")

        override suspend fun capture(includeImage: Boolean): Screen {
            // The third touch on the middle does nothing, as at 21:49:32.
            val els = listOf(
                Element(1, "button", "Go back", "", 0, 100, 100, 200, false, false, "food"),
                Element(2, "field", "Search for dishes", "", 100, 100, 900, 200, true, false, "food"),
                card(3, "Pani puri", 400, folds % 2 == 1), card(4, "Masala puri", 850, false), card(5, "Dahi puri", 1300, false),
            ) + if (added > 0 && showsAdded) listOf(Element(6, "button", "$added item added · View cart", "", 0, 2200, 1080, 2400, false, false, "food")) else emptyList()
            val parts = if (!showsParts) emptyList() else listOf(3 to 400, 4 to 850, 5 to 1300).mapIndexed { i, (id, top) ->
                Element(101 + i, "button", "add button", "", 760, top + 280, 1000, top + 360, false, false, "food", within = id)
            }
            return Screen(1080, 2400, els, "Food", "food", false, if (includeImage) byteArrayOf(1) else null, System.nanoTime(), parts = parts)
        }

        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            val (x, y) = screen.pointOf(move) ?: return
            if (x in 760..1000 && y in 680..760) added++ else if (y in 400..800 && folds < 2) folds++
        }

        override suspend fun shot() = byteArrayOf(1) to null
        override suspend fun fingerprint() = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("Food", "food"))
    }

    private class Brain(val answer: (PlanRequest, Int) -> List<Move>) : Planner {
        override val name = "brain"
        val asked = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            asked.add(request)
            answer(request, asked.size).forEach { onMove(it) }
        }
    }

    private class Session(val pilot: Pilot, val logs: List<String>, val statuses: List<AgentStatus>, val spoken: List<String>) {
        suspend fun until(what: String, test: () -> Boolean) {
            repeat(3000) {
                if (test()) return
                delay(5)
            }
            throw AssertionError("$what never came:\n" + logs.joinToString("\n"))
        }

        suspend fun say(words: String, ends: Int) {
            pilot.onHeard(words, final = true)
            until("the end of \"$words\"") { statuses.toList().count { it.phase == Phase.DONE || it.phase == Phase.ERROR } >= ends }
        }
    }

    private fun session(phone: PhoneControl, brain: Planner, body: suspend Session.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val statuses = mutableListOf<AgentStatus>()
        val spoken = mutableListOf<String>()
        val pilot = Pilot(
            phone, brain, scope, onStatus = { statuses.add(it) }, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis",
            clock = { System.nanoTime() / 1_000_000 }, speak = { spoken.add(it) },
        )
        try {
            Session(pilot, logs, statuses, spoken).body()
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    // ---- the button inside the card ----

    /** Does what the real brain did: the card, the card, the card, and then the place it sees in the picture. */
    private fun asInTheLog() = Brain { req, n ->
        when {
            req.screen.elements.any { "item added" in it.name } -> listOf(Move.Finish("Added"))
            req.screen.jpeg != null -> listOf(Move.TapAt(815, 300))
            n > 8 -> listOf(Move.YourTurn("I couldn't add it"))
            else -> listOf(Move.Tap(3))
        }
    }

    @Test fun thePlaceSeenInThePictureIsTappedThoughTheCardWasDead() {
        val phone = Menu(showsParts = false)
        session(phone, asInTheLog()) {
            say("Pick one and put it in the cart", 1)
            assertEquals(logs.joinToString("\n"), 1, phone.added)
            assertEquals("Added", statuses.last { it.phase == Phase.DONE }.detail)
        }
    }

    @Test fun aPartHasItsOwnIdAndTheTapGoesThere() {
        val phone = Menu(showsParts = true)
        val brain = Brain { req, _ ->
            val text = Brief.user(req)
            when {
                "item added" in text -> listOf(Move.Finish("Added"))
                else -> listOf(Move.Tap(Regex("(\\d+) button inside 3 \"add button\"").find(text)!!.groupValues[1].toInt()))
            }
        }
        session(phone, brain) {
            say("Pick one and put it in the cart", 1)
            assertEquals(logs.joinToString("\n"), 1, phone.added)
            assertEquals(2, brain.asked.size)
            assertTrue("the brain is told what a part is", Brief.extras(brain.asked[0]).any { "inside 18" in it })
            assertTrue(logs.any { "tapped \u201Cadd button\u201D, a part of a card" in it })
        }
    }

    @Test fun aDishIsNeverAddedTwiceByTappingAgain() {
        // The dish goes into the cart, but its button looks just the same, and the brain keeps wanting it.
        for (shows in listOf(true, false)) {
            val phone = Menu(showsParts = true, showsAdded = shows)
            val brain = Brain { req, n ->
                val last = req.history.lastOrNull()?.second.orEmpty()
                if (last.startsWith("refused") || n > 6) listOf(Move.Finish("Added")) else listOf(Move.Tap(101))
            }
            session(phone, brain) {
                say("Pick one and put it in the cart", 1)
                assertEquals("shows $shows\n" + logs.joinToString("\n"), 1, phone.added)
                if (shows) assertTrue(brain.asked.last().history.last().second, "1 item added" in brain.asked.last().history.last().second)
            }
        }
    }

    @Test fun plainButtonsCanBeTappedTwice() {
        var count = 0
        val phone = object : PhoneControl {
            override suspend fun capture(includeImage: Boolean) = Screen(
                1000, 2000, listOf("More", "Less", "Count $count", "Back").mapIndexed { i, n -> Element(i + 1, "button", n, "", 0, i * 100, 900, i * 100 + 90, false, false) },
                "Counter", "counter", false, null, System.nanoTime(),
            )
            override suspend fun perform(move: Move, screen: Screen) { if (move == Move.Tap(1)) count++ }
            override suspend fun fingerprint() = count
            override suspend fun waitQuiet() = Unit
        }
        session(phone, Brain { _, _ -> listOf(if (count < 3) Move.Tap(1) else Move.Finish("Three")) }) {
            say("Press the more button until it says three", 1)
            assertEquals(3, count)
            assertTrue(logs.none { "Not tapped again" in it })
        }
    }

    // ---- payment and send checks see parts too ----

    @Test fun aPartIsGuardedLikeItsCard() {
        fun page(card: String, part: String, pkg: String = "shop") = Screen(
            1000, 2000, listOf(Element(1, "button", card, "", 0, 0, 1000, 400, false, false, pkg), Element(2, "button", "Home", "", 0, 1900, 1000, 2000, false, false, pkg)),
            "Shop", pkg, false, null, 1, parts = listOf(Element(101, "button", part, "", 700, 300, 900, 380, false, false, pkg, within = 1)),
        )
        val onPart = listOf(Move.Tap(101), Move.TapAt(800, 170))
        for (move in onPart) {
            assertTrue("$move", Guard.paymentAction(move, page("Shoes", "Buy now")))
            assertTrue("the card itself is one: $move", Guard.paymentAction(move, page("Pay now \u20B965", "Details")))
            assertFalse("$move", Guard.paymentAction(move, page("Pani puri \u20B965", "add button")))
            assertEquals(Risk.CALL, Guard.review(move, page("Ravi", "Call"))?.risk)
            assertEquals(Risk.DESTROY, Guard.review(move, page("Delete chat", "icon"))?.risk)
            assertNull(Guard.review(move, page("Pani puri \u20B965", "add button")))
            assertTrue(Guard.forbidden(move, page("Jarvis", "switch", pkg = "com.android.settings"), "com.kasthuri.jarvis") != null)
        }
        assertFalse("a part alone doesn't make a page a payment page", Guard.paymentAction(Move.Tap(2), page("Shoes", "Buy now")))
    }

    @Test fun whatAPartShowsChangesTheScreen() {
        fun page(part: String, end: String) = Screen(
            1000, 2000, listOf(Element(1, "button", "A dish with a name so long that everything after it is far beyond the sixtieth letter · $end", "", 0, 0, 1000, 400, false, false)),
            "Food", "food", false, null, 1, parts = listOf(Element(101, "button", part, "", 700, 300, 900, 380, false, false, within = 1)),
        )
        assertNotEquals(page("add button", "x").contentPrint, page("remove button", "x").contentPrint)
        assertNotEquals("one more of it", page("+", "1").contentPrint, page("+", "2").contentPrint)
    }

    @Test fun aSavedDetailInAPartIsHiddenToo() {
        val veil = Veil(Profile().with("full_name", "Asha Rao"))
        val s = Screen(
            1000, 2000, listOf(Element(1, "button", "Account", "", 0, 0, 1000, 400, false, false)), "App", "app", false, null, 1,
            parts = listOf(Element(101, "button", "Asha Rao", "", 700, 300, 900, 380, false, false, within = 1)),
        )
        val sent = veil.hide(PlanRequest("open it", false, emptyList(), s, turns = listOf(com.kasthuri.jarvis.model.Turn(0, false, "Hello Asha Rao")))) { j, _, _ -> j }
        assertFalse(Brief.user(sent), "Asha" in Brief.user(sent))
    }

    // ---- another restaurant ----

    private fun list(vararg names: String) = Screen(1000, 2000, names.mapIndexed { i, n -> Element(i + 1, "button", n, "", 0, i * 100, 900, i * 100 + 90, false, false) }, "Food", "food", false, null, System.nanoTime())

    /** A list of restaurants and their pages. */
    private class Town : PhoneControl {
        val places = listOf("Sri Lakshmi Chaat", "Kamal Bhavan", "Ganesh Tiffins", "Anand Sweets")
        var at: String? = "Pani puri only"
        val opened = mutableListOf<String>()
        override suspend fun capture(includeImage: Boolean): Screen {
            val names = if (at == null) listOf("Search", "Filter", "Offers") + places else listOf("Go back", "$at, 4.0", "Menu of $at", "Pani puri at $at", "Rated by many at $at")
            return Screen(1000, 2000, names.mapIndexed { i, n -> Element(i + 1, "button", n, "", 0, i * 100, 900, i * 100 + 90, false, false) }, "Food", "food", false, null, System.nanoTime())
        }
        override suspend fun perform(move: Move, screen: Screen) {
            val name = (move as? Move.Tap)?.let { screen.element(it.id)?.name } ?: return
            if (name == "Go back") at = null else if (name in places) { at = name; opened.add(name) }
        }
        override suspend fun fingerprint() = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
    }

    /** Goes back whenever the newest words turn down what it can't tell from the page it is on. */
    private fun literal() = Brain { req, _ ->
        val text = Brief.user(req)
        val history = text.substringAfter("HISTORY:").substringBefore("\nSCREEN:")
        val sinceLatest = history.substringAfter("then the user said LATEST", missingDelimiterValue = "")
        val onAPage = req.screen.elements.any { it.name == "Go back" }
        when {
            !text.contains("LATEST") -> listOf(Move.Finish("Pani puri is open"))
            onAPage && "ok (tapped" in sinceLatest && "Go back" !in sinceLatest.trim().lines().last { "ok (tapped" in it } -> listOf(Move.Finish("Another one is open"))
            onAPage -> listOf(Move.Tap(1))
            else -> listOf(Move.Tap(4 + (req.history.count { "Go back" in it.second } - 1) % 4))
        }
    }

    @Test fun whatWasOpenedAfterTheLastWordsIsNotWhatTheyTurnedDown() {
        val phone = Town()
        val brain = literal()
        session(phone, brain) {
            say("Find a place that has pani puri", 1)
            // 21:47:50 and 21:47:53: two sentences, the second while the first was being worked on.
            pilot.onHeard("ఏండీ ఇది ఒకటే ఉంది వేరే వేరే", final = true)
            delay(5)
            pilot.onHeard("వేరే రెస్టారెంట్ లోన ఇవవా", final = true)
            until("the end") { statuses.toList().count { it.phase == Phase.DONE } >= 2 && !pilot.busy }
            assertEquals(logs.joinToString("\n"), 1, phone.opened.size)
            val goal = brain.asked.last().goal
            assertTrue("all three are in the goal: $goal", listOf("pani puri", "ఇది ఒకటే", "వేరే రెస్టారెంట్").all { it in goal })
            assertTrue(Brief.extras(brain.asked.last()).any { "Moves after it are already your answer" in it })
        }
    }

    @Test fun historyShowsWhoSaidWhatWhere() {
        val req = PlanRequest(
            "find pani puri\nanother one", false, listOf(Move.Tap(1) to "ok (tapped \"A\")", Move.Tap(2) to "ok (tapped \"B\")", Move.Tap(3) to "ok"), list("X"),
            turns = listOf(com.kasthuri.jarvis.model.Turn(1, false, "A is open"), com.kasthuri.jarvis.model.Turn(1, true, "not that"), com.kasthuri.jarvis.model.Turn(2, true, "another one")),
        )
        val history = Brief.user(req).substringAfter("HISTORY:\n").substringBefore("\nSCREEN").lines()
        assertEquals("1.", history[0].take(2))
        assertEquals(listOf("-- you told the user: \"A is open\"", "-- then the user said: \"not that\""), history.subList(1, 3))
        assertEquals("2.", history[3].take(2))
        assertEquals("-- then the user said LATEST", history[4])
        assertTrue(Brief.extras(PlanRequest("open it", false, emptyList(), list("X"))).none { "spoke" in it })
    }

    @Test fun whatWasOpenedAndLeftIsNamed() {
        val t = Trail()
        val home = arrayOf("Search", "Filter", "Offers", "Anand", "Kamal", "Ganesh")
        assertNull(t.at(list(*home)))
        t.tapped("Anand")
        assertNull(t.at(list("Go back", "Anand menu", "Dosa", "Idli")))
        t.tapped("Go back")
        assertEquals("Anand", t.at(list(*home, "A new ad")))
        t.tapped("Kamal")
        assertNull(t.at(list("Go back", "Kamal menu", "Puri", "Vada")))
        t.tapped("Go back")
        assertEquals("Kamal", t.at(list(*home)))
        assertNull("still there", t.at(list(*home)))
        val req = PlanRequest("x", false, emptyList(), list("X"), left = listOf("Anand", "Kamal"))
        assertTrue("CAME BACK FROM: \"Anand\"; \"Kamal\"" in Brief.user(req))
    }

    // ---- why not? ----

    @Test fun whyNotGetsAnAnswerAndNotTheSameLine() {
        val line = "పానీపూరి కార్ట్ లోకి యాడ్ చేయడం కుదరలేదు, మీరే యాడ్ చేయండి."
        val why = "యాడ్ బటన్ నొక్కినా ఏమీ మారలేదు."
        val brain = Brain { req, _ -> listOf(if (req.history.lastOrNull()?.second.orEmpty().startsWith("not said")) Move.Reply(why) else Move.YourTurn(line)) + Move.Finish("") }
        val phone = Menu(showsParts = true)
        session(phone, brain) {
            say("పానీపూరి పిక్ చేసి కార్ట్ లోకి యాడ్ చెయ్", 1)
            say("ఎందుకు కుదరదు", 2)
            assertTrue(spoken.joinToString(), spoken.contains(why))
            assertEquals("said once", 1, spoken.count { "కుదరలేదు" in it })
            val asked = Brief.user(brain.asked[1])
            assertTrue(asked, "-- you told the user: \"$line\"\n-- then the user said LATEST" in asked)
            assertNull("no picture, so no wait for one", brain.asked.last().screen.jpeg)
        }
    }

    @Test fun aBrainThatInsistsIsLetThrough() {
        val brain = Brain { _, _ -> listOf(Move.YourTurn("Please sign in first.")) }
        session(Menu(showsParts = true), brain) {
            say("Show me my old orders on this page", 1)
            say("Please go on with it now", 2)
            assertEquals(logs.joinToString("\n"), 3, brain.asked.size)
        }
    }
}
