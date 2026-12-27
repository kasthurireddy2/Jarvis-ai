package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Hearing
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.agent.RecentsScreen
import com.kasthuri.jarvis.model.BackedUpPlanner
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.PlannerException
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.model.creditProblem
import com.kasthuri.jarvis.phone.PhoneControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Picking the right guess from the recognizer, the quick path's app check, and credit errors. */
class HearingTest {

    private val apps = listOf(
        AppMatch.App("Google Play Store", "com.android.vending"),
        AppMatch.App("YouTube", "com.google.android.youtube"),
        AppMatch.App("Maps", "com.google.android.apps.maps"),
        AppMatch.App("Calculator", "com.example.calc"),
    )

    @Test fun theGuessThatNamesAnInstalledAppWins() {
        assertEquals("open Google Play", Hearing.pick(listOf("open Google pay", "open Google Play"), apps))
        assertEquals("scroll up", Hearing.pick(listOf("scroll update", "scroll up", "scroll up date"), apps))
    }

    @Test fun theFirstGuessStaysWhenNothingIsBetter() {
        assertEquals("tell me a joke", Hearing.pick(listOf("tell me a joke", "tell me a jock"), apps))
        assertEquals("only one", Hearing.pick(listOf("only one"), apps))
        assertEquals("", Hearing.pick(emptyList(), apps))
    }

    @Test fun biasingListsCommandsAndApps() {
        val bias = Hearing.biasing(apps)
        assertTrue(bias.contains("scroll up"))
        assertTrue(bias.contains("Google Play Store"))
        assertEquals(bias.distinct(), bias)
    }

    @Test fun moreClearAllNamesAreFound() {
        fun el(id: Int, name: String) = Element(id, "button", name, "", 0, id * 100, 1000, id * 100 + 80, editable = false, toggle = false)
        val screen = Screen(1000, 2000, listOf(el(1, "Notes"), el(2, "Remove all")), "Launcher", "launcher", keyboard = false, jpeg = null, takenAt = 1L)
        assertEquals(2, RecentsScreen.clearAll(screen)?.id)
        assertEquals("Notes, Remove all", RecentsScreen.describe(screen))
    }

    @Test fun creditErrorsSayWhatToDo() {
        val text = creditProblem("deepseek-v4.1-flash-1214", "This request would exceed your available credits given your current in-flight requests")
        assertTrue(text.contains("OpenRouter credits are too low"))
        assertTrue(text.contains("same OpenRouter account"))
    }

    @Test fun theBackupIsNotAskedWhenCreditsRanOut() = runBlocking {
        var backupAsked = false
        val main = object : Planner {
            override val name = "main"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                throw PlannerException(creditProblem("main", "in-flight"))
            }
        }
        val backup = object : Planner {
            override val name = "backup"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) { backupAsked = true }
        }
        val screen = Screen(1000, 2000, emptyList(), "", "", keyboard = false, jpeg = null, takenAt = 1L)
        val failed = try {
            BackedUpPlanner(main, backup).plan(PlanRequest("x", false, emptyList(), screen)) {}
            false
        } catch (e: PlannerException) {
            true
        }
        assertTrue(failed)
        assertFalse(backupAsked)
    }

    private class OneScreenPhone : PhoneControl {
        val done = mutableListOf<Move>()
        override suspend fun capture(includeImage: Boolean): Screen {
            val els = (1..15).map { Element(it, "button", "Item $it", "", 0, it * 100, 1000, it * 100 + 90, editable = false, toggle = false) }
            return Screen(1000, 2000, els, "Home (launcher)", "launcher", keyboard = false, jpeg = null, takenAt = System.nanoTime() + done.size)
        }
        override suspend fun perform(move: Move, screen: Screen) { done.add(move) }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun appNames(): List<String> = listOf("YouTube", "Calculator")
    }

    @Test fun theQuickPathSkipsPhrasesThatAreNotApps() = runBlocking {
        val phone = OneScreenPhone()
        val requests = mutableListOf<PlanRequest>()
        val planner = object : Planner {
            override val name = "script"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                requests.add(request)
                onMove(Move.Reply("Which channel do you mean?"))
                onMove(Move.Finish("asked"))
            }
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val pilot = Pilot(phone, planner, scope, {}, { logs.add(it) }, "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 })
        try {
            pilot.onHeard("open particular channel", final = true)
            repeat(300) { if (logs.none { it.startsWith("Done") }) delay(10) }
            assertTrue(phone.done.isEmpty())
            assertEquals(1, requests.size)
            assertTrue(requests[0].history.isEmpty())
            assertNotNull(logs.firstOrNull { it.contains("isn't an app on this phone") })
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }
}
