package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PhoneControl
import com.kasthuri.jarvis.phone.PhoneException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The YouTube session of Dec 24, 16:48 to 16:49, where one task kept going for 15 rounds, searched
 * again for a channel it had found, and opened YouTube again after the user closed it. Each test
 * plays the model's moves from that log through the real agent loop.
 */
class LoopFixTest {

    /** A YouTube whose page changes with every move, and a home screen the user can go back to. */
    private class TubePhone : PhoneControl {
        val done = mutableListOf<Move>()
        var pkg = YOUTUBE
        var afterMove: (Int) -> Unit = {}
        /** Typing works but the keyboard has no key to send it, as on the phone at 16:48:25. */
        var noSendKey = false
        private var page = 0

        override suspend fun capture(includeImage: Boolean): Screen {
            if (pkg == HOME) {
                val icons = listOf("YouTube", "Phone", "Messages", "Camera").mapIndexed { i, name ->
                    Element(i + 1, "button", name, "", 0, i * 120, 300, i * 120 + 100, editable = false, toggle = false)
                }
                return Screen(1000, 2000, icons, "Home (launcher)", HOME, keyboard = false, jpeg = null, takenAt = System.nanoTime())
            }
            val els = (1..12).map { i ->
                Element(i, "button", "Video $page-$i", "", 0, i * 120, 1000, i * 120 + 100, editable = false, toggle = false)
            }
            return Screen(1000, 2000, els, "YouTube ($YOUTUBE)", YOUTUBE, keyboard = false, jpeg = null, takenAt = System.nanoTime())
        }

        override suspend fun perform(move: Move, screen: Screen) {
            if (noSendKey && move is Move.Type && move.submit) throw PhoneException("Typed, but this keyboard has no action key to press")
            done.add(move)
            page++
            if (move is Move.Launch) pkg = YOUTUBE
            afterMove(done.size)
        }

        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun homePackage(): String = HOME
        override suspend fun appNames(): List<String> = listOf("YouTube", "Phone", "Messages")
    }

    /** One move per round, picked by how many moves the task has made so far. */
    private class Replay(private val moves: (Int) -> Move) : Planner {
        override val name = "replay"
        var rounds = 0
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            rounds++
            onMove(moves(request.history.size))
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
        repeat(800) {
            if (test()) return
            delay(10)
        }
    }

    @Test fun theSameSearchAThirdTimeInOneTaskStopsAndAsks() {
        val phone = TubePhone()
        val planner = Replay { n ->
            when (n) {
                0 -> Move.Search("YouTube", "nandini channel")
                1 -> Move.Tap(3)
                2 -> Move.Type("Nandini Channel", submit = true)
                3 -> Move.Tap(4)
                4 -> Move.Search("YouTube", "Nandini channel")
                else -> Move.Finish("played")
            }
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("play the recent videos of the nandini channel", final = true)
            waitUntil { logs.any { it.startsWith("Your turn") } }
            assertTrue(logs.toString(), logs.any { it.startsWith("Going in circles: searching for") })
            assertTrue(logs.toString(), logs.any { it.startsWith("Your turn: I was going in circles") })
            // Once more is fine: a tap that went wrong lost the results. After that it's a circle.
            assertEquals(listOf(Move.Search("YouTube", "nandini channel"), Move.Tap(3), Move.Type("Nandini Channel", submit = true), Move.Tap(4)), phone.done)
        }
    }

    @Test fun aSearchThatFailedCanBeTriedAgain() {
        val phone = TubePhone().apply { noSendKey = true }
        val planner = Replay { n ->
            when (n) {
                0 -> Move.Type("ziva", submit = true)
                1 -> Move.Search("YouTube", "Ziva")
                else -> Move.Finish("found")
            }
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("find the ziva video for me", final = true)
            waitUntil { logs.any { it.startsWith("Done") || it.startsWith("Your turn") } }
            assertTrue(logs.toString(), logs.none { it.startsWith("Going in circles") })
            assertEquals(listOf<Move>(Move.Search("YouTube", "Ziva")), phone.done)
        }
    }

    @Test fun openingTheSameAppAgainStopsAndAsks() {
        val phone = TubePhone()
        val planner = Replay { n ->
            when (n) {
                0 -> Move.Tap(4)
                1, 2, 3 -> Move.Launch("YouTube")
                else -> Move.Tap(9)
            }
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("play the newest video on this channel", final = true)
            waitUntil { logs.any { it.startsWith("Your turn") } }
            assertTrue(logs.toString(), logs.any { it.startsWith("Skipped: YouTube was opened just now") })
            assertTrue(logs.toString(), logs.any { it.startsWith("Going in circles: opening YouTube") })
            assertEquals(1, phone.done.count { it is Move.Launch })
        }
    }

    @Test fun closingTheAppYourselfPausesInsteadOfOpeningItAgain() {
        val phone = TubePhone()
        // After the second tap, the user swipes YouTube away and lands on the home screen.
        phone.afterMove = { count -> if (count == 2) phone.pkg = HOME }
        val planner = Replay { n ->
            when (n) {
                0 -> Move.Tap(9)
                1 -> Move.Tap(12)
                else -> Move.Launch("YouTube")
            }
        }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("play the recent videos here", final = true)
            waitUntil { logs.any { it.startsWith("Your turn") } }
            assertTrue(logs.toString(), logs.any { it.startsWith("You left YouTube") })
            assertTrue(logs.toString(), logs.any { it.startsWith("Your turn: You closed the app, so I've paused. Should I stop?") })
            assertEquals(0, phone.done.count { it is Move.Launch })
        }
    }

    @Test fun goingHomeOnPurposeIsNotTheUserLeaving() {
        val phone = TubePhone()
        val planner = Replay { n ->
            when (n) {
                0 -> Move.Tap(2)
                1 -> Move.Home
                else -> Move.Finish("went home")
            }
        }
        // The model's own Home move lands on the home screen: that's the task, not the user.
        phone.afterMove = { count -> if (count == 2) phone.pkg = HOME }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("watch this then take me home", final = true)
            waitUntil { logs.any { it.startsWith("Done") || it.startsWith("Your turn") } }
            assertTrue(logs.toString(), logs.none { it.startsWith("You left") })
        }
    }

    @Test fun twelveRoundsWithNoFinishStopAndSayWhatGotDone() {
        val phone = TubePhone()
        val planner = Replay { n -> Move.Tap(n % 12 + 1) }
        session(phone, planner) { pilot, logs ->
            pilot.onHeard("play the recent videos of this channel", final = true)
            waitUntil { logs.any { it.startsWith("Your turn") || it.startsWith("Gave up") } }
            assertTrue(logs.toString(), logs.any { it.startsWith("No finish after ${Pilot.MAX_ROUNDS} rounds") })
            assertTrue(logs.toString(), logs.any { it.startsWith("Your turn: I tried ${Pilot.MAX_ROUNDS} times without finishing") })
            assertEquals(Pilot.MAX_ROUNDS, planner.rounds)
            assertEquals(Pilot.MAX_ROUNDS, phone.done.size)
        }
    }

    private companion object {
        const val YOUTUBE = "com.google.android.youtube"
        const val HOME = "com.launcher"
    }
}
