package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.FastPath
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.StatusQuestion
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.phone.SearchEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fewer trips to the model, finding search boxes, and answering "what did I ask you". */
class SpeedTest {

    private fun view(text: String = "", desc: String = "", hint: String = "", id: String = "", editable: Boolean = false, top: Int = 100) =
        SearchEntry.View(text, desc, hint, id, editable, top, 500, 100)

    @Test fun findsTheSearchBarOnAnAppsHomeScreen() {
        val views = listOf(
            view(text = "Deliver to Home", top = 60),
            view(desc = "Voice search", top = 200),
            view(text = "Search for \u2018Biryani\u2019", top = 200),
            view(text = "Order now", top = 900),
        )
        assertEquals(2, SearchEntry.pick(views, 2000))
    }

    @Test fun aSearchFieldBeatsASearchButton() {
        val views = listOf(view(desc = "Search", top = 100), view(hint = "Search restaurants", editable = true, top = 150))
        assertEquals(1, SearchEntry.pick(views, 2000))
    }

    @Test fun aChatBoxAtTheBottomIsNoSearchBar() {
        assertEquals(-1, SearchEntry.pick(listOf(view(hint = "Message", editable = true, top = 1800)), 2000))
    }

    @Test fun typingFindsTheOnlyFieldOrTheSearchField() {
        assertEquals(0, SearchEntry.field(listOf(view(editable = true), view(text = "Biryani"))))
        assertEquals(1, SearchEntry.field(listOf(view(hint = "Pincode", editable = true), view(hint = "Search dishes", editable = true))))
        assertEquals(-1, SearchEntry.field(listOf(view(hint = "Name", editable = true), view(hint = "Email", editable = true))))
    }

    @Test fun aLongerRequestEndingWithAnAppOpensItFirst() {
        assertEquals("swiggy", FastPath.leadApp("I am hungry right now could you please order me something on swiggy"))
        assertEquals("Spotify", FastPath.leadApp("play some old Telugu songs on Spotify please"))
        assertNull(FastPath.leadApp("share this photo on WhatsApp"))
        assertNull(FastPath.leadApp("what's the weather like today"))
        assertNull(FastPath.leadApp("message Amma on WhatsApp saying I'll be late tonight"))
    }

    @Test fun questionsAboutEarlierRequests() {
        assertTrue(StatusQuestion.aboutMyRequests("What did I ask you, Jessna?"))
        assertTrue(StatusQuestion.aboutMyRequests("What did I ask you earlier?"))
        assertFalse(StatusQuestion.aboutMyRequests("order biryani on Swiggy"))
        assertFalse(StatusQuestion.aboutMyRequests("Why are you taking this much time? Go ahead and search."))
    }

    /** A home screen, and the apps it opens. */
    private class LauncherPhone : PhoneControl {
        var front = "launcher"
        val done = mutableListOf<Move>()
        private var n = 0L
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..12).map { Element(it, "text", "$front item $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            return Screen(1000, 2000, els, front, front, keyboard = false, jpeg = null, takenAt = ++n)
        }
        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            if (move is Move.Launch) front = if (move.app == "Swiggy") "in.swiggy.android" else move.app
        }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(AppMatch.App("Swiggy", "in.swiggy.android"), AppMatch.App("Maps", "maps"))
    }

    private class Scripted(private val script: (PlanRequest) -> List<Move>) : Planner {
        override val name = "script"
        val requests = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            script(request).forEach { onMove(it) }
        }
    }

    private fun session(phone: PhoneControl, planner: Planner, body: suspend (Pilot, List<String>) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = {}, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, speak = {},
        )
        try {
            body(pilot, logs)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun waitUntil(test: () -> Boolean) {
        repeat(400) {
            if (test()) return
            delay(10)
        }
    }

    @Test fun theAppOpensBeforeTheModelIsAsked() {
        val phone = LauncherPhone()
        val planner = Scripted { listOf(Move.Finish("Opened")) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("I am hungry could you order me something on swiggy", final = true)
            waitUntil { logs.any { it.startsWith("Done") } }
            assertEquals(Move.Launch("Swiggy"), phone.done.first())
            assertEquals("the model's first look is already Swiggy", "in.swiggy.android", planner.requests.first().screen.pkg)
        }
    }

    @Test fun whatDidIAskListsEarlierRequestsInOrder() {
        val phone = LauncherPhone()
        val planner = Scripted { req -> if (req.askOnly) listOf(Move.Reply("ok"), Move.Finish("ok")) else listOf(Move.Finish("done")) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("close maps", final = true)
            waitUntil { logs.count { it.startsWith("Done") } >= 1 }
            delay(50)
            pilot.onHeard("What did I ask you earlier?", final = true)
            waitUntil { planner.requests.any { it.askOnly } }
            val ask = planner.requests.first { it.askOnly }
            assertEquals("What did I ask you earlier?", ask.goal)
            assertEquals(1, ask.earlier.size)
            assertTrue(ask.earlier[0], ask.earlier[0].startsWith("1. (just now) the user said \u201Cclose maps\u201D"))
        }
    }
}
