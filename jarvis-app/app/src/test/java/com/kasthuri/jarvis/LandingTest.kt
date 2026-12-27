package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Landing
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.agent.SecondEar
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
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

/**
 * Pages that come up empty and fill later. The sessions are those of Dec 25, 19:39 to 19:41 and 15:50:
 * "play the newest video in a channel" failed five times. Measured on the real video app: after a search,
 * and after opening a channel, only the bars and a spinner are there, and the rest comes 1 to 2.6 s later.
 */
class LandingTest {

    private class Page(val key: String, val now: List<String>, val later: List<String> = emptyList(), val loadMs: Long = 0, val spins: Boolean = true)

    /** A video app whose pages fill as slowly as [slow] says, with the lists of the real one, names changed. */
    private class Tube(val slow: Double = 1.0, val spins: Boolean = true, val searchMs: Long = 0) : PhoneControl {
        val query = "nandini kitchen"
        private val bars = listOf("Home", "Shorts", "Subscriptions", "You")
        private val top = listOf("Navigate up", query, "Clear", "More options")
        private fun ms(real: Long) = (real * slow).toLong()

        private val home = Page("home", listOf("Clock", "Photos", "Messages", "Tube"))
        val results = Page("results", top + bars, listOf("Sponsored - A big sale", "Go to channel · Nandini Kitchen · 1.2 million", "Nandini Kitchen old video - 3 years ago", "Another kitchen - 1 year ago"), ms(1100), spins)
        val typing = Page("typing", listOf("Navigate up", "nandini kitchen recipes", "nandini kitchen songs", "Voice search"))
        val channel = Page("channel", listOf("Navigate up", "Search", "More options") + bars, listOf("Nandini Kitchen, Verified", "Home. HOME", "Videos. VIDEOS", "Shorts. SHORTS", "Welcome to my channel", "About"), ms(2600), spins)
        val videos = Page("videos", listOf("Navigate up", "Nandini Kitchen, Verified", "Home. HOME", "Videos. VIDEOS") + bars, listOf("Lemon rice - 2 hours ago", "Curd rice - 2 days ago", "Upma - 1 week ago"), ms(600), spins)
        val player = Page("player", listOf("Video player", "Minimize"), listOf("Lemon rice", "Like", "Share", "Comments", "Up next: Curd rice"), ms(900), spins)

        var page = home
        private var since = now()
        val visited = mutableListOf("home")
        val done = mutableListOf<Move>()
        private fun now() = System.nanoTime() / 1_000_000
        val loaded get() = now() - since >= page.loadMs

        private fun open(p: Page) {
            page = p
            since = now()
            visited.add(p.key)
        }

        override suspend fun capture(includeImage: Boolean): Screen {
            val names = if (loaded) page.now - bars.toSet() + page.later + page.now.filter { it in bars } else page.now
            val pkg = if (page === home) "launcher" else "tube"
            // The bars are at the edges, and what the page is about fills the middle.
            val els = names.mapIndexed { i, n ->
                val low = bars.indexOf(n)
                val high = if (n in page.now) i else -1
                val top = if (low >= 0) 2250 else if (high >= 0) 90 else 260 + i * 130
                val left = maxOf(low, high, 0) * 200
                Element(i + 1, "button", n, "", left, top, if (low >= 0 || high >= 0) left + 190 else 900, top + 120, false, false, pkg)
            }
            return Screen(1000, 2400, els, if (page === home) "Home screen" else "Tube", pkg, page === typing, null, System.nanoTime(), busy = !loaded && page.spins)
        }

        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            when (move) {
                is Move.Search -> {
                    // The last of it is putting the keyboard away, with the results already there.
                    open(results)
                    delay(searchMs)
                }
                is Move.Type -> open(results)
                is Move.Tap -> {
                    val name = screen.element(move.id)?.name.orEmpty()
                    // What is there now gets the finger, whatever was there when the plan was made.
                    val hit = capture(false).elements.firstOrNull { it.name == name }?.name
                    when {
                        hit == null -> Unit
                        hit == query || hit == "Search" -> open(typing)
                        hit.startsWith("Go to channel") -> open(channel)
                        hit.startsWith("Videos.") -> if (page !== videos) open(videos)
                        "rice" in hit || "video -" in hit -> open(player)
                        else -> Unit
                    }
                }
                else -> Unit
            }
        }

        override suspend fun fingerprint() = capture(false).fingerprint
        override suspend fun waitQuiet() = delay(20)
        override suspend fun installedApps() = listOf(AppMatch.App("Tube", "tube"), AppMatch.App("Tube Studio", "studio"))
    }

    /**
     * Goes by what is on the screen, as the real one did in the logs: with the results or the channel's
     * page there it takes the right step, and with only the bars there it goes for the search box.
     */
    private class Brain(val thinks: Long = 250) : Planner {
        override val name = "brain"
        val asked = mutableListOf<PlanRequest>()
        var played = false
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            asked.add(request)
            delay(thinks)
            onMove(next(request.screen))
        }

        private fun next(s: Screen): Move {
            fun at(part: String) = s.elements.firstOrNull { part in it.name }?.let { Move.Tap(it.id) }
            return when {
                s.pkg == "launcher" -> Move.Search("Tube", "nandini kitchen", "play the newest video")
                at("Video player") != null -> Move.Finish("Playing it").also { played = true }
                s.keyboard -> Move.Type("nandini kitchen", submit = true, left = "play the newest video")
                at("hours ago") != null -> at("hours ago")!!
                at("Videos.") != null -> at("Videos.")!!
                at("Go to channel") != null -> at("Go to channel")!!
                at("nandini kitchen") != null -> at("nandini kitchen")!!
                else -> at("Search") ?: Move.Reply("I can't find it")
            }
        }
    }

    private class Ran(val logs: List<String>, val ms: Long, val last: AgentStatus?)

    private fun run(goal: String, phone: PhoneControl, brain: Planner, speak: (String) -> Unit = {}, then: suspend (Pilot, List<String>) -> Unit = { _, _ -> }): Ran = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val statuses = mutableListOf<AgentStatus>()
        val pilot = Pilot(
            phone, brain, scope, onStatus = { statuses.add(it) }, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis",
            clock = { System.nanoTime() / 1_000_000 }, speak = speak,
        )
        val began = System.nanoTime() / 1_000_000
        pilot.onHeard(goal, final = true)
        until { statuses.any { it.phase == Phase.DONE || it.phase == Phase.ERROR } }
        val ms = System.nanoTime() / 1_000_000 - began
        val last = statuses.lastOrNull { it.phase == Phase.DONE || it.phase == Phase.ERROR }
        then(pilot, logs)
        pilot.shutdown()
        scope.cancel()
        Ran(logs.toList(), ms, last)
    }

    private suspend fun until(test: () -> Boolean) {
        repeat(4000) {
            if (test()) return
            delay(5)
        }
    }

    private val goal = "Find the channel Nandini Kitchen on Tube and play its newest video"

    // ---- his sessions ----

    @Test fun theNewestVideoOfAChannelPlaysThoughEveryPageComesUpEmpty() {
        for (spins in listOf(true, false)) {
            // Without a spinner there's nothing to go by but the empty middle, so those pages get 1.5 s to fill.
            val phone = Tube(slow = if (spins) 1.0 else 0.5, spins = spins)
            val brain = Brain()
            val r = run(goal, phone, brain)
            println("LANDED spinner $spins: ${r.ms} ms, ${brain.asked.size} questions, ${phone.visited}")
            assertTrue(r.logs.joinToString("\n"), brain.played)
            assertEquals("no page is opened by mistake", listOf("home", "results", "channel", "videos", "player"), phone.visited)
            // Loading alone takes 5.2 s, or half that, and the brain is asked at least five times.
            assertTrue("${r.ms} ms", r.ms < (if (spins) 5200 else 2600) + 5 * 250 + 1800)
        }
    }

    @Test fun quickPagesAreNotWaitedFor() {
        val phone = Tube(slow = 0.0, searchMs = 600)
        val brain = Brain()
        val r = run(goal, phone, brain)
        println("QUICK ${r.ms} ms, ${brain.asked.size} questions")
        assertTrue(brain.played)
        assertEquals(5, brain.asked.size)
        assertTrue("${r.ms} ms", r.ms < 600 + 5 * 250 + 700)
    }

    @Test fun aPageThatComesWhileTheBrainThinksIsAskedAboutAtOnce() {
        // No spinner, and a brain slower than the page: the second question goes out before the first is answered.
        val phone = Tube(slow = 0.5, spins = false)
        val brain = Brain(thinks = 1500)
        val r = run(goal, phone, brain)
        assertTrue(r.logs.joinToString("\n"), brain.played)
        assertTrue(r.logs.any { "that plan was dropped" in it } && r.logs.any { "planned as the page came up" in it })
        assertEquals(listOf("home", "results", "channel", "videos", "player"), phone.visited)
    }

    @Test fun doneNeedsNoSecondLookWhenTheTapHasOpenedIt() {
        val phone = Tube(slow = 0.4, spins = false)
        val brain = Brain(thinks = 1200)
        val r = run(goal, phone, brain)
        // The player's page filled while the brain was saying "done".
        assertEquals("Playing it", r.last?.detail)
        assertTrue(r.logs.last { it.startsWith("Round") }, "dropped" !in r.logs.last { it.startsWith("Round") })
    }

    // ---- what counts as a page coming up ----

    private fun screen(vararg names: String, pkg: String = "a", busy: Boolean = false) =
        Screen(1000, 2000, names.mapIndexed { i, n -> Element(i + 1, "button", n, "", 0, i * 50, 9, i * 50 + 40, false, false) }, "A", pkg, false, null, 1, busy = busy)

    @Test fun onlyAPageCounts() {
        val bars = arrayOf("Up", "Search", "Home", "You")
        val full = arrayOf(*bars, "One", "Two", "Three", "Four")
        assertTrue(Landing.arrived(screen(*bars), screen(*full)))
        assertFalse("the same page", Landing.arrived(screen(*full), screen(*full)))
        assertFalse("a clock and a counter", Landing.arrived(screen(*full, "0:01 of 3:20", "Likes 10"), screen(*full, "0:02 of 3:20", "Likes 11")))
        assertFalse("one ad gives way to another", Landing.arrived(screen(*full, "Buy shoes"), screen(*full, "Buy hats")))
        assertTrue("a dialog over it", Landing.arrived(screen("One", "Two", "Three", "Four"), screen("Allow Tube?", "Allow", "Don't allow")))
        assertTrue("another app", Landing.arrived(screen(*full), screen("Up", "Search", "Home", "You", "Now", "Then", "Soon", pkg = "b")))
    }

    @Test fun aPageWithNothingInTheMiddleIsHollow() {
        fun page(vararg tops: Int) = Screen(1000, 2000, tops.mapIndexed { i, t -> Element(i + 1, "button", "n$i", "", 0, t, 900, t + 100, false, false) }, "A", "a", false, null, 1)
        assertTrue("bars only", Landing.hollow(page(0, 100, 1900)))
        assertFalse("a dialog", Landing.hollow(page(0, 800, 950, 1100, 1900)))
        assertFalse("a list", Landing.hollow(page(0, 100, 400, 700, 1000, 1300, 1900)))
        // A search that found one chat: its row is what was asked for, and the bars are not.
        val one = page(0, 100, 300, 1900)
        assertFalse(Landing.tooSoon(Move.Tap(3), one))
        assertTrue(Landing.tooSoon(Move.Tap(1), one) && Landing.tooSoon(Move.Tap(4), one) && Landing.tooSoon(Move.Reply("I can't find it"), one))
        // A tall status bar and an app's bar under it end lower than an eighth of the screen.
        val tall = page(60, 230, 1900)
        assertTrue(Landing.tooSoon(Move.Tap(2), tall))
        assertFalse("typing in an empty chat", Landing.tooSoon(Move.Type("hello"), one))
    }

    @Test fun aThingThatMovedIsStillTapped() {
        val then = screen("One", "Two", "Three")
        val now = screen("An ad", "One", "Two", "Three")
        assertEquals(Move.Tap(3), Landing.moved(Move.Tap(2), then, now))
        assertNull("gone", Landing.moved(Move.Tap(2), then, screen("One", "Three")))
        assertNull("there twice", Landing.moved(Move.Tap(2), then, screen("Two", "One", "Two")))
        assertNull("another app", Landing.moved(Move.Tap(2), then, screen("Two", pkg = "b")))
    }

    // ---- searching the same again ----

    /** Loses the results by a wrong tap [wrong] times, then finds them. */
    private class Clumsy(var wrong: Int) : Planner {
        override val name = "clumsy"
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            val s = request.screen
            fun at(part: String) = s.elements.firstOrNull { part in it.name }?.let { Move.Tap(it.id) }
            onMove(
                when {
                    s.pkg == "launcher" -> Move.Search("Tube", "nandini kitchen", "play")
                    s.keyboard -> Move.Search("Tube", "nandini kitchen", "play")
                    at("Video player") != null -> Move.Finish("Playing it")
                    wrong > 0 -> at("nandini kitchen")!!.also { wrong-- }
                    else -> at("old video")!!
                },
            )
        }
    }

    @Test fun oneSearchMoreGetsTheResultsBackAndAThirdIsACircle() {
        val once = Tube(slow = 0.0)
        val ok = run(goal, once, Clumsy(1))
        assertEquals(ok.logs.joinToString("\n"), listOf("home", "results", "typing", "results", "player"), once.visited)
        assertTrue(ok.logs.any { it.startsWith("Not on the results any more, so searching for") })

        val twice = Tube(slow = 0.0)
        val lost = run(goal, twice, Clumsy(9)) { pilot, logs ->
            assertTrue(logs.joinToString("\n"), logs.any { it.startsWith("Going in circles: searching for") } && logs.any { it.startsWith("Your turn: I was going in circles") })
            // "Carry on" really goes on: the same search isn't refused straight away.
            val turns = logs.count { it.startsWith("Your turn") }
            val searches = twice.done.count { it is Move.Search }
            pilot.onHeard("carry on", final = true)
            until { twice.done.count { it is Move.Search } > searches || logs.count { it.startsWith("Your turn") } > turns }
            assertTrue(logs.joinToString("\n"), twice.done.count { it is Move.Search } > searches)
        }
        assertEquals(Phase.DONE, lost.last?.phase)
    }

    @Test fun searchingAgainOnTheResultsThemselvesOnlyLooksAtThem() {
        val phone = Tube(slow = 0.0)
        var n = 0
        val brain = object : Planner {
            override val name = "brain"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) = when (n++) {
                0, 1 -> onMove(Move.Search("Tube", "nandini kitchen", "play"))
                2 -> onMove(Move.Tap(request.screen.elements.first { "old video" in it.name }.id))
                else -> onMove(Move.Finish("Playing it"))
            }
        }
        val r = run(goal, phone, brain)
        assertEquals(r.logs.joinToString("\n"), 1, phone.done.count { it is Move.Search })
        assertEquals("player", phone.visited.last())
    }

    // ---- what the phone heard when Gemini said nothing ----

    private class Notes(val answer: (PlanRequest) -> List<Move>) : Planner {
        override val name = "notes"
        val asked = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            asked.add(request)
            answer(request).forEach { onMove(it) }
        }
    }

    @Test fun nonsenseThatStopsShortDoesntPushOutTheOtherLine() {
        // 19:41:09. The English line ended on "go", so it waited for more and the Telugu line was forgotten.
        val brain = Notes { listOf(Move.HeardAs(2), Move.Finish("ok")) }
        val english = "Let the studio get to go."
        val telugu = "లేటెస్ట్ వీడియో వెతుకు"
        run("నందిని వంటల ఛానల్ చూపించు", Tube(slow = 0.0), Notes { listOf(Move.Tap(1), Move.Finish("ok")) })
        val scopeRun = runBlocking {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val logs = mutableListOf<String>()
            val pilot = Pilot(Tube(slow = 0.0), brain, scope, onStatus = {}, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 })
            pilot.onHeard(english, final = true, alsoHeard = listOf(telugu), ear = SecondEar(1, listOf(english, telugu), slow = true))
            until { logs.any { it.startsWith("Done") } }
            pilot.shutdown()
            scope.cancel()
            logs.toList()
        }
        assertEquals(scopeRun.joinToString("\n"), listOf(english, telugu), brain.asked.first().guesses)
        assertTrue(scopeRun.none { "waiting for the rest" in it })
        assertTrue(scopeRun.any { it.startsWith("Went by \u201C$telugu\u201D") })
    }

    @Test fun carryOnIsKnownInEitherLineAndHalfWritten() {
        // 19:39:35. "Carry on" in Telugu, cut off by one model and nonsense in the other.
        val phone = Tube(slow = 0.0)
        val brain = Notes { req -> if (req.goal.endsWith("Carry on from where you stopped.")) listOf(Move.Finish("on it")) else listOf(Move.YourTurn("Pick one")) }
        run(goal, phone, brain) { pilot, logs ->
            pilot.onHeard("On a sacking ship,", final = true, alsoHeard = listOf("కొనసాగ"), ear = SecondEar(2, listOf("On a sacking ship,", "కొనసాగ"), slow = true))
            until { logs.any { it.startsWith("Done") } }
            assertTrue(logs.joinToString("\n"), logs.any { it == "Command: carry on" })
            assertTrue("the user did their part", brain.asked.last().goal.endsWith("I've done my part. Carry on from where you stopped."))
        }
        assertEquals(QuickCommand.RESUME, QuickCommand.begun("కొనసాగ"))
        assertEquals(QuickCommand.RESUME, QuickCommand.begun("కొనసాగి"))
        for (other in listOf("కొన", "కొత్త వీడియో", "scroll", "go", "yes", "open YouTube", "కొనసాగించు")) assertNull(other, QuickCommand.begun(other))
    }

    // ---- the log ----

    @Test fun theLogSaysWhereItWasAndWhatItTappedButNotWhatThePageSays() {
        val r = run(goal, Tube(), Brain())
        val rounds = r.logs.filter { it.startsWith("Round") }
        println(rounds.joinToString("\n") { "LOG $it" })
        assertTrue(rounds.joinToString("\n"), rounds.any { it.startsWith("Round 2 on Tube (12 things, ") && "tapped \u201CGo to channel" in it && " fit the search" in it })
        assertTrue("nothing else of the page", r.logs.none { "Sponsored" in it || "Upma" in it || "Welcome" in it })
    }

    @Test fun aTapInAChatAppIsLoggedWithoutItsName() {
        val phone = object : PhoneControl {
            override suspend fun capture(includeImage: Boolean) = Screen(
                1000, 2000, listOf("Ravi, see you at 5", "Amma: call me", "New chat", "Search").mapIndexed { i, n -> Element(i + 1, "button", n, "row", 0, i * 50, 9, i * 50 + 40, false, false) },
                "WhatsApp", "com.whatsapp", false, null, System.nanoTime(),
            )
            override suspend fun perform(move: Move, screen: Screen) = Unit
            override suspend fun fingerprint() = 1
            override suspend fun waitQuiet() = Unit
        }
        val r = run("Show me the first chat on this screen please", phone, Notes { req -> listOf(if (req.history.isEmpty()) Move.Tap(1) else Move.Finish("ok")) })
        val first = r.logs.first { it.startsWith("Round 1") }
        assertTrue(first, "tapped a button (row)" in first && "Ravi" !in first)
    }

    @Test fun longNumbersNeverReachTheLog() {
        val phone = object : PhoneControl {
            override suspend fun capture(includeImage: Boolean) = Screen(
                1000, 2000, listOf("Order 90000 00001 details", "Offers", "Orders", "Help").mapIndexed { i, n -> Element(i + 1, "button", n, "", 0, i * 50, 9, i * 50 + 40, false, false) },
                "Shop", "com.shop", false, null, System.nanoTime(),
            )
            override suspend fun perform(move: Move, screen: Screen) = Unit
            override suspend fun fingerprint() = 1
            override suspend fun waitQuiet() = Unit
        }
        val r = run("Press the first button on this screen please", phone, Notes { req -> listOf(if (req.history.isEmpty()) Move.Tap(1) else Move.Finish("ok")) })
        assertTrue(r.logs.joinToString("\n"), r.logs.any { "tapped \u201COrder # details\u201D" in it } && r.logs.none { "00001" in it })
    }
}
