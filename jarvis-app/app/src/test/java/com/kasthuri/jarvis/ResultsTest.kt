package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.Results
import com.kasthuri.jarvis.agent.Telugu
import com.kasthuri.jarvis.model.Brief
import com.kasthuri.jarvis.model.Dir
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.MoveCodec
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.toy.Mood
import com.kasthuri.jarvis.toy.MoodWatch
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
 * A search is done when its results show and nothing else was asked. The sessions are those of
 * Dec 24, 21:10 to 21:11, and 21:51, where Jarvis went on for up to 13 seconds after that.
 */
class ResultsTest {

    private val biryani = listOf("Meghana Biryani · 4.4 · 25 mins", "Paradise Biryani · 4.2 · 30 mins", "Chicken Dum Biryani ₹249", "Offers for you", "Behrouz Biryani · 4.3", "Filters")

    /** Apps with a search that takes [searchMs], and whose results show [lateMs] after it. */
    private class Phone(val results: List<String>, val searchMs: Long = 0, val lateMs: Long = 0, val keyboardStays: Boolean = false) : PhoneControl {
        var front = "Home"
        var opened: String? = null
        val done = mutableListOf<Move>()
        private var searchedAt: Long? = null
        private fun ms() = System.nanoTime() / 1_000_000
        private fun el(id: Int, name: String, editable: Boolean = false) = Element(id, if (editable) "field" else "button", name, "", 0, id * 100, 900, id * 100 + 90, editable, false, front)

        override suspend fun capture(includeImage: Boolean): Screen {
            val showing = searchedAt?.let { ms() - it >= lateMs } == true
            val names = when {
                opened != null -> listOf("Playing $opened", "Pause", "Like", "Share", "Comments")
                showing -> results
                else -> listOf("Tab 1", "Tab 2", "Tab 3", "Tab 4")
            }
            val els = names.mapIndexed { i, n -> el(i + 1, n) } + if (front == "Home") emptyList() else listOf(el(names.size + 1, "Search", editable = true))
            return Screen(1000, 2000, els, front, front, keyboardStays && showing, null, System.nanoTime())
        }

        override suspend fun perform(move: Move, screen: Screen) {
            done.add(move)
            when (move) {
                is Move.Launch -> front = move.app
                is Move.Search -> { delay(searchMs); front = move.app; searchedAt = ms() }
                is Move.Type -> if (move.submit) searchedAt = ms()
                is Move.Tap -> if (searchedAt != null) opened = screen.element(move.id)?.name
                else -> Unit
            }
        }

        override suspend fun fingerprint() = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf("Swiggy", "Maps", "YouTube").map { AppMatch.App(it, it) }
    }

    /** One answer of the brain: after how long, and its moves. */
    private class Says(val ms: Long, vararg val moves: Move)

    private class Brain(vararg answers: Says) : Planner {
        override val name = "brain"
        val left = ArrayDeque(answers.toList())
        val asked = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            asked.add(request)
            val now = left.removeFirstOrNull() ?: Says(0, Move.Finish("over"))
            delay(now.ms)
            now.moves.forEach { onMove(it) }
        }
    }

    private class Ran(val statuses: List<AgentStatus>, val logs: List<String>, val spoken: List<String>, val ms: Long) {
        val early = logs.any { it.startsWith("The results are showing") }
        /** The whole feeling of the task, as the Ultron orb has it. */
        internal val moods: List<Mood> = MoodWatch().let { w -> statuses.map(w::of) }
    }

    private fun run(goal: String, phone: Phone, brain: Brain): Ran = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val logs = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        val pilot = Pilot(
            phone, brain, scope, onStatus = { statuses.add(it) }, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis",
            clock = { System.nanoTime() / 1_000_000 }, speak = { spoken.add(it) },
        )
        val began = System.nanoTime() / 1_000_000
        pilot.onHeard(goal, final = true)
        while (statuses.none { it.phase == Phase.DONE || it.phase == Phase.ERROR }) {
            if (System.nanoTime() / 1_000_000 - began > 8000) throw AssertionError("never ended\n" + logs.joinToString("\n"))
            delay(2)
        }
        val took = System.nanoTime() / 1_000_000 - began
        delay(20)
        pilot.shutdown()
        scope.cancel()
        Ran(statuses.toList(), logs.toList(), spoken.toList(), took)
    }

    private fun search(app: String, words: String, left: String? = "") = Move.Search(app, words, left)

    // ---- His sessions, ten times as fast ----

    /** A task of the log: what the brain answered, after how many seconds, up to the search and after it. */
    private class Logged(val goal: String, val results: List<String>, val searchTook: Double, val before: List<Pair<Double, Move>>, val after: List<Pair<Double, List<Move>>>)

    private val logged = listOf(
        Logged(
            "స్విగ్గీలో మంచి బిరియానీ చూపించు", biryani, 4.8, listOf(2.4 to Move.Search("Swiggy", "biryani")),
            listOf(6.9 to listOf(Move.Tap(1)), 3.0 to listOf(Move.Tap(5)), 1.7 to listOf(Move.Finish("బిరియానీ చూపించాను."))),
        ),
        Logged(
            "మ్యాప్స్ లో నా దగ్గరగా ఉన్న పెట్రోల్ బంక్ చూపించు", listOf("HP Petrol Pump · 4.1", "Indian Oil petrol pump", "Bharat Petroleum", "Directions", "Share"), 1.1,
            listOf(1.9 to Move.Launch("Maps"), 2.8 to Move.Search("Maps", "petrol pump")), listOf(2.4 to listOf(Move.Reply("పెట్రోల్ బంక్‌లు చూపించాను."), Move.Finish(""))),
        ),
        Logged(
            "Find dosa recipe on YouTube please now for dinner", listOf("Crispy dosa recipe · 1M views", "Dosa batter at home", "Shorts", "Masala dosa", "Filters"), 1.2,
            listOf(1.7 to Move.Search("YouTube", "dosa recipe")),
            listOf(2.6 to listOf(Move.Scroll(Dir.DOWN)), 1.0 to listOf(Move.Tap(3)), 0.6 to listOf(Move.Tap(2)), 2.5 to listOf(Move.Reply("I found a video."), Move.Finish("Found"))),
        ),
    )

    @Test fun hisSessionsEndWhenTheResultsShow() {
        val speed = 10
        fun ms(s: Double) = (s * 1000 / speed).toLong()
        var saved = 0.0
        for (t in logged) {
            fun replay(marked: Boolean): Pair<Ran, Brain> {
                val before = t.before.map { (s, m) -> Says(ms(s), if (marked && m is Move.Search) m.copy(left = "") else m) }
                val brain = Brain(*(before + t.after.map { (s, m) -> Says(ms(s), *m.toTypedArray()) }).toTypedArray())
                return run(t.goal, Phone(t.results, ms(t.searchTook)), brain) to brain
            }
            val (old, _) = replay(marked = false)
            val (new, brain) = replay(marked = true)
            assertFalse(old.early)
            assertTrue(t.goal + "\n" + new.logs.joinToString("\n"), new.early)
            assertEquals("the AI isn't asked again: ${t.goal}", t.before.size, brain.asked.size)
            assertEquals("the Ultron orb cheers", Mood.WON, new.moods.last())
            val gain = (old.ms - new.ms) * speed / 1000.0
            val waits = t.after.sumOf { it.first }
            assertTrue("$gain of about $waits s: ${t.goal}", gain > waits * 0.7)
            saved += gain
            println("SAVED %.1f s of %.1f s: %s".format(gain, old.ms * speed / 1000.0, t.goal))
        }
        assertTrue("$saved", saved > 14)
    }

    @Test fun theExampleTheBrainSeesNeverSaysThatNothingIsLeft() {
        // Small models copy the example: copied, it must cost a look at the screen, not half the task.
        val example = Brief.system(PlanRequest("", false, emptyList(), Screen(0, 0, emptyList(), "", "", false, null, 0))).lines().single { it.startsWith("{\"do\":\"search\"") }
        val move = MoveCodec.decode(example.substringBeforeLast("}") + "}") as Move.Search
        assertNull(move.lastSearch)
        assertTrue(move.left!!.isNotBlank())
    }

    // ---- Never too early ----

    @Test fun aTaskWithMoreToDoGoesOn() {
        for (left in listOf("play the first one", "tell the price", null)) {
            val brain = Brain(Says(5, search("YouTube", "biryani", left)), Says(5, Move.Tap(1)), Says(5, Move.Finish("Playing it")))
            val phone = Phone(biryani)
            val r = run("Search for biryani on YouTube and play the first one", phone, brain)
            assertFalse("$left", r.early)
            assertEquals("Meghana Biryani · 4.4 · 25 mins", phone.opened)
            assertTrue("the brain is told that the results are there", brain.asked[1].searched && Brief.extras(brain.asked[1]).any { it.startsWith("RESULTS") })
            assertFalse("only right after a search", brain.asked[0].searched || brain.asked[2].searched)
        }
    }

    @Test fun aSearchWithMoreMovesAfterItIsNotTheEnd() {
        val phone = Phone(biryani)
        // It says nothing is left, and yet taps on: the tap was planned blind, so the brain looks again.
        val brain = Brain(Says(5, search("YouTube", "biryani"), Move.Tap(2)), Says(5, Move.Tap(2)), Says(5, Move.Finish("Playing")))
        val r = run("Search biryani on YouTube, first one, play it", phone, brain)
        assertFalse(r.early)
        assertEquals("Paradise Biryani · 4.2 · 30 mins", phone.opened)
        // A finish of its own ends it as before.
        val own = Brain(Says(5, search("YouTube", "biryani"), Move.Finish("Here they are")))
        assertEquals("Here they are", run("Find me some good biryani on YouTube", Phone(biryani), own).statuses.last { it.phase == Phase.DONE }.detail)
    }

    @Test fun oneOfSeveralStepsDoesntEndTheTask() {
        val brain = Brain(
            Says(5, Move.Steps(listOf("Find biryani", "Find dosa")), search("Swiggy", "biryani")), Says(5, Move.StepDone("Found biryani")),
            Says(5, search("YouTube", "dosa")), Says(5, Move.Finish("Both")),
        )
        val phone = Phone(biryani + listOf("Masala dosa", "Plain dosa", "Rava dosa"))
        val r = run("Find biryani on Swiggy, then find dosa on YouTube", phone, brain)
        assertEquals("both searches ran", 2, phone.done.count { it is Move.Search })
        assertEquals(Phase.DONE, r.statuses.last { it.phase == Phase.DONE }.phase)
    }

    @Test fun itNeverEndsWhileTheUserIsStillSpeaking() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val statuses = mutableListOf<AgentStatus>()
        val logs = mutableListOf<String>()
        val phone = Phone(biryani)
        val brain = object : Planner {
            override val name = "brain"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                if (phone.done.none { it is Move.Search }) onMove(search("YouTube", "biryani", left = if ("play" in request.goal) "play the first one" else ""))
                else if ("play" in request.goal && phone.opened == null) onMove(Move.Tap(1))
                else if (phone.opened != null) onMove(Move.Finish("Playing"))
            }
        }
        val pilot = Pilot(phone, brain, scope, onStatus = { statuses.add(it) }, log = { logs.add(it) }, selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 })
        pilot.onHeard("Open YouTube and find biryani", final = false)
        delay(300)
        assertTrue("no search before the sentence is over", phone.done.none { it is Move.Search })
        assertTrue(logs.joinToString("\n"), statuses.none { it.phase == Phase.DONE })
        pilot.onHeard("Open YouTube and find biryani and play the first one", final = true)
        var waited = 0
        while (phone.opened == null && waited++ < 600) delay(5)
        assertEquals("Meghana Biryani · 4.4 · 25 mins", phone.opened)
        pilot.shutdown()
        scope.cancel()
    }

    @Test fun withoutResultsOnScreenTheBrainLooks() {
        for (phone in listOf(
            Phone(listOf("No results for biryani", "Try again", "Home", "Back", "Help")), Phone(biryani, keyboardStays = true),
            Phone(listOf("biryani")), Phone(biryani, lateMs = 4000),
        )) {
            val brain = Brain(Says(5, search("Swiggy", "biryani")), Says(5, Move.Reply("Nothing came up."), Move.Finish("")))
            val r = run("Show me some good biryani on Swiggy", phone, brain)
            assertFalse(r.early)
            assertEquals(2, brain.asked.size)
            assertTrue(r.spoken.contains("Nothing came up."))
        }
    }

    @Test fun resultsThatTakeAMomentStillEndIt() {
        val brain = Brain(Says(5, search("Swiggy", "biryani")))
        val r = run("Show me some good biryani on Swiggy", Phone(biryani, lateMs = 400), brain)
        assertTrue(r.early)
        assertEquals(1, brain.asked.size)
        assertEquals("Searched Swiggy for “biryani”", r.statuses.last { it.phase == Phase.DONE }.detail)
    }

    @Test fun aSearchTypedIntoTheAppCountsToo() {
        val phone = Phone(biryani)
        val brain = Brain(Says(5, Move.Launch("Swiggy")), Says(5, Move.Tap(5), Move.Type("biryani", submit = true, left = "")))
        val r = run("స్విగ్గీలో మంచి బిరియానీ చూపించు", phone, brain)
        assertTrue(r.logs.joinToString("\n"), r.early)
        assertTrue("in the user's language", Telugu.has(r.statuses.last { it.phase == Phase.DONE }.detail))
    }

    @Test fun whatCountsAsResults() {
        fun screen(vararg names: String, keyboard: Boolean = false, hidden: String? = null) =
            Screen(1000, 2000, names.mapIndexed { i, n -> Element(i + 1, "text", n, "", 0, i, 9, i + 9, false, false) }, "", "a", keyboard, null, 0, hiddenNote = hidden)
        val before = screen("Home", "Shorts", "Library", "You")
        val list = arrayOf("Dosa recipe", "Masala dosa", "Filters", "Mic", "Cast")
        assertTrue(Results.showing("dosa recipe", before, screen(*list)))
        assertTrue("in the other script", Results.showing("dosa", before, screen("దోస రెసిపీ", "మసాలా దోస", "వడపోత", "మైక్")))
        assertFalse("suggestions", Results.showing("dosa recipe", before, screen(*list, keyboard = true)))
        assertFalse("an app that hides its screen", Results.showing("dosa recipe", before, screen(*list, hidden = "2 views")))
        assertFalse("it was there already", Results.showing("dosa recipe", screen(*list), screen(*list)))
        assertFalse("something else", Results.showing("idli", before, screen(*list)))
    }

    @Test fun whatIsLeftTravelsWithTheSearch() {
        for (m in listOf(search("Swiggy", "biryani"), search("YouTube", "dosa", "play the first one"), search("Maps", "atm", null), Move.Type("dosa", submit = true, left = ""))) {
            assertEquals(m, MoveCodec.decode(MoveCodec.encode(m)))
        }
        assertEquals("biryani", search("Swiggy", "biryani").lastSearch)
        assertNull("not said", (MoveCodec.decode("""{"do":"search","app":"Swiggy","text":"biryani"}""") as Move.Search).lastSearch)
        assertNull(search("YouTube", "dosa", "play the first one").lastSearch)
        assertNull("a message is no search", Move.Type("hi", submit = true, sensitive = true, left = "").lastSearch)
        assertNull("words not sent off yet", Move.Type("dosa", left = "").lastSearch)
    }
}
