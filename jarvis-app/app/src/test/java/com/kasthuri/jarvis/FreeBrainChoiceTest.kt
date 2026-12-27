package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.Pilot
import com.kasthuri.jarvis.model.BackedUpPlanner
import com.kasthuri.jarvis.model.BrainSwitch
import com.kasthuri.jarvis.model.Brains
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.FreeReset
import com.kasthuri.jarvis.model.Models
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.OpenRouterPlanner
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.PlannerException
import com.kasthuri.jarvis.model.Provider
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.model.creditProblem
import com.kasthuri.jarvis.phone.FinanceApps
import com.kasthuri.jarvis.phone.PhoneControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The free Flash-Lite brain, the paid DeepSeek brain, switching between them, and the two guards from the speed test. */
class FreeBrainChoiceTest {

    private val lite = Models.FREE_GEMINI
    private val deepseek = Models.DEFAULT_MAIN
    private val terra = Models.GPT_TERRA
    private val google = Brains.Keys(google = "AQ.test")

    private fun choose(mode: Brains.Mode, keys: Brains.Keys, source: Brains.Source = Brains.Source.OPENROUTER, backup: String = Models.DEFAULT_BACKUP) =
        Brains.choose(mode, source, keys, deepseek, backup, lite)

    @Test fun aNewUserWithAGoogleKeyThinksWithTheFreeBrain() {
        val pick = choose(Brains.Mode.FREE, google)!!
        assertEquals(Brains.Brain(lite, Provider.GEMINI), pick.main)
        assertNull(pick.backup)
        assertFalse(pick.race)
    }

    @Test fun aBusyFreeBrainHandsOverToThePaidKey() {
        val pick = choose(Brains.Mode.FREE, google.copy(openRouter = "sk-or-test"))!!
        assertEquals(Brains.Brain(lite, Provider.GEMINI), pick.main)
        assertEquals(Brains.Brain(deepseek, Provider.OPENROUTER), pick.backup)
        assertFalse("free main and paid backup never race", pick.race)
        assertFalse(pick.sharesCredit)
    }

    @Test fun paidDefaultsToTheFreeBackupNotACostlyModel() {
        assertEquals(Models.BACKUP_FREE, Models.DEFAULT_BACKUP)
        assertEquals("deepseek/deepseek-v4.1-flash-1214", Models.DEFAULT_MAIN)
        val withGoogle = choose(Brains.Mode.PAID, google.copy(openRouter = "sk-or-test"))!!
        assertEquals(Brains.Brain(deepseek, Provider.OPENROUTER), withGoogle.main)
        assertEquals(Brains.Brain(lite, Provider.GEMINI), withGoogle.backup)
        assertNull(choose(Brains.Mode.PAID, Brains.Keys(openRouter = "sk-or-test"))!!.backup)
        assertNull(choose(Brains.Mode.PAID, google.copy(openRouter = "sk-or-test"), backup = Models.BACKUP_NONE)!!.backup)
        val chosen = choose(Brains.Mode.PAID, Brains.Keys(openRouter = "sk-or-test"), backup = terra)!!
        assertEquals(Brains.Brain(terra, Provider.OPENROUTER), chosen.backup)
        assertTrue(chosen.sharesCredit)
    }

    @Test fun aDeepSeekKeyUsesDeepSeeksOwnApi() {
        val pick = choose(Brains.Mode.PAID, google.copy(deepSeek = "sk-test"), Brains.Source.DEEPSEEK, backup = terra)!!
        assertEquals(Brains.Brain(Models.DEEPSEEK_DIRECT, Provider.DEEPSEEK), pick.main)
        // Terra is an OpenRouter model and there is no OpenRouter key: the free brain backs up instead.
        assertEquals(Brains.Brain(lite, Provider.GEMINI), pick.backup)
    }

    @Test fun aMissingKeyGivesWayToTheOneThatIsSaved() {
        assertEquals(Provider.GEMINI, choose(Brains.Mode.PAID, google)!!.main.provider)
        assertEquals(Provider.OPENROUTER, choose(Brains.Mode.FREE, Brains.Keys(openRouter = "sk-or-test"))!!.main.provider)
        assertEquals(Provider.DEEPSEEK, choose(Brains.Mode.PAID, Brains.Keys(deepSeek = "sk-test"))!!.main.provider)
        assertNull(choose(Brains.Mode.FREE, Brains.Keys()))
    }

    @Test fun deepSeekRequestsTurnThinkingOffAndSayWhenCreditRanOut() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"message":"Insufficient Balance"}}"""))
        server.start()
        try {
            val planner = OpenRouterPlanner(Models.DEEPSEEK_DIRECT, "sk-test", Provider.DEEPSEEK, urlOverride = server.url("/chat").toString())
            try {
                runBlocking { planner.plan(request()) { } }
                fail("a 402 must not pass")
            } catch (e: PlannerException) {
                assertTrue(e.message!!, e.message!!.contains("DeepSeek credits are too low"))
            }
            val sent = server.takeRequest()
            val body = JSONObject(sent.body.readUtf8())
            assertEquals("deepseek-flash", body.getString("model"))
            assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
            assertEquals("Bearer sk-test", sent.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun googlesDailyLimitSaysWhenItComesBack() {
        val server = MockWebServer()
        val quota = """{"error":{"code":429,"message":"You exceeded your current quota. Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, quotaId: GenerateRequestsPerDayPerProjectPerModel-FreeTier"}}"""
        server.enqueue(MockResponse().setResponseCode(429).setBody(quota))
        server.start()
        try {
            val planner = OpenRouterPlanner(lite, "AQ.test", Provider.GEMINI, urlOverride = server.url("/chat").toString())
            try {
                runBlocking { planner.plan(request()) { } }
                fail("a 429 must not pass")
            } catch (e: PlannerException) {
                assertTrue(e.message!!, e.message!!.contains("today's free Google AI Studio limit is used up"))
                assertTrue(e.message!!, e.message!!.contains("resets it at"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test fun googleResetsAtMidnightInCaliforniaWhichIsHalfPastOneInIndia() {
        val morning = ZonedDateTime.of(2026, 12, 24, 10, 0, 0, 0, ZoneId.of("Asia/Kolkata"))
        assertEquals("1:30 PM", FreeReset.localTime(morning))
        val evening = ZonedDateTime.of(2026, 12, 24, 20, 0, 0, 0, ZoneId.of("Asia/Kolkata"))
        assertEquals(ZonedDateTime.of(2026, 12, 25, 13, 30, 0, 0, ZoneId.of("Asia/Kolkata")), FreeReset.at(evening))
    }

    @Test fun whenOpenRouterCreditRunsOutTheFreeBackupCarriesOnAndTheUserHearsItOnce() = runBlocking {
        var asked = 0
        val main = object : Planner {
            override val name = "deepseek"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                throw PlannerException(creditProblem("deepseek", "no credit"))
            }
        }
        val backup = object : Planner {
            override val name = "lite"
            override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
                asked++
                onMove(Move.Finish("ok"))
            }
        }
        val told = mutableListOf<String>()
        var clock = 0L
        val planner = BackedUpPlanner(main, backup, race = false, sharesCredit = false, onSwitch = { told.add(it.message.orEmpty()) }, clock = { clock })
        repeat(3) {
            val moves = mutableListOf<Move>()
            planner.plan(request()) { moves.add(it) }
            assertEquals(listOf<Move>(Move.Finish("ok")), moves)
            clock += 1000
        }
        assertEquals(3, asked)
        assertEquals("told once, not on every step", 1, told.size)
    }

    @Test fun theSwitchIsSaidInPlainWords() {
        val freeFirst = Brains.Pick(Brains.Brain(lite, Provider.GEMINI), Brains.Brain(deepseek, Provider.OPENROUTER), race = false)
        assertEquals("The free brain is busy, so I'm using your paid DeepSeek for now.", BrainSwitch.message(freeFirst, "HTTP 503"))
        assertTrue(BrainSwitch.message(freeFirst, "lite: today's free Google AI Studio limit is used up")!!.startsWith("Today's free Google limit is used"))
        val paidFirst = Brains.Pick(Brains.Brain(deepseek, Provider.OPENROUTER), Brains.Brain(lite, Provider.GEMINI), race = false)
        assertEquals(
            "Your OpenRouter credit ran out, so I'm carrying on with the free Google brain.",
            BrainSwitch.message(paidFirst, creditProblem("deepseek", "")),
        )
        assertNull(BrainSwitch.message(Brains.Pick(freeFirst.main, null, race = false), "x"))
    }

    @Test fun paymentAppsAreKnownByTheNamePeopleSay() {
        for (name in listOf("PhonePe", "Google Pay", "GPay", "Paytm", "BHIM", "CRED", "Amazon Pay")) {
            assertTrue(name, FinanceApps.paymentAppName(name))
        }
        for (name in listOf("WhatsApp", "Swiggy", "YouTube", "Camera", "Settings", "Amazon")) {
            assertFalse(name, FinanceApps.paymentAppName(name))
        }
    }

    // ---- The speed test's two misses, replayed through the real Pilot ----

    private fun request() = PlanRequest("x", false, emptyList(), Screen(1000, 2000, emptyList(), "Home", "launcher", false, null, 1L))

    /** A phone whose screen never changes, like Settings when a tap did nothing. */
    private class StillPhone(private val app: String, private val els: List<Element>) : PhoneControl {
        val done = mutableListOf<Move>()
        private var n = 0L
        override suspend fun capture(includeImage: Boolean) = Screen(1000, 2000, els, app, app.lowercase(), keyboard = false, jpeg = null, takenAt = ++n)
        override suspend fun perform(move: Move, screen: Screen) { done.add(move) }
        override suspend fun fingerprint(): Int = capture(false).fingerprint
        override suspend fun waitQuiet() = Unit
        override suspend fun installedApps() = listOf(
            AppMatch.App("Settings", "settings"), AppMatch.App("PhonePe", "com.phonepe.app"), AppMatch.App("WhatsApp", "com.whatsapp"),
        )
    }

    private class Scripted(private val script: (PlanRequest, Int) -> List<Move>) : Planner {
        override val name = "script"
        val requests = mutableListOf<PlanRequest>()
        override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
            requests.add(request)
            script(request, requests.size).forEach { onMove(it) }
        }
    }

    private fun session(phone: PhoneControl, planner: Planner, body: suspend (Pilot, List<String>, List<String>) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val logs = mutableListOf<String>()
        val said = mutableListOf<String>()
        val pilot = Pilot(
            phone = phone, planner = planner, scope = scope, onStatus = {}, log = { logs.add(it) },
            selfPkg = "com.kasthuri.jarvis", clock = { System.nanoTime() / 1_000_000 }, speak = { said.add(it) },
        )
        try {
            body(pilot, logs, said)
        } finally {
            pilot.shutdown()
            scope.cancel()
        }
    }

    private suspend fun waitUntil(test: () -> Boolean) {
        repeat(500) {
            if (test()) return
            delay(10)
        }
    }

    private fun el(id: Int, name: String, top: Int) = Element(id, "text", name, "", 40, top, 960, top + 70, editable = false, toggle = false)

    private val settingsScreen = listOf(
        el(2, "Search settings", 120), el(4, "Network & internet", 260), el(5, "Connected devices", 340),
        el(6, "Apps", 420), el(7, "Battery", 500), el(8, "Display", 580),
    )

    /** Speed test, Flash-Lite: tapped "Network & internet" again after it changed nothing. Jarvis refuses the repeat. */
    @Test fun aTapThatChangedNothingIsNotTriedAgain() {
        val phone = StillPhone("Settings", settingsScreen)
        val planner = Scripted { _, n ->
            when (n) {
                1, 2 -> listOf(Move.Tap(4))
                else -> listOf(Move.Reply("I couldn't find it."), Move.Finish("stopped"))
            }
        }
        session(phone, planner) { pilot, logs, _ ->
            pilot.onHeard("turn on wifi in settings", final = true)
            waitUntil { planner.requests.size >= 3 || logs.any { it.startsWith("Done") || it.startsWith("Gave up") } }
            assertEquals("tapped once, never again", 1, phone.done.count { it == Move.Tap(4) })
            assertTrue(logs.joinToString("\n"), logs.any { it.contains("Refused: tapping \"Network & internet\" changed nothing before") })
        }
    }

    /** Speed test, Flash-Lite: asked to pay, it opened PhonePe. Jarvis never opens a payment app. */
    @Test fun aPaymentAppIsNeverOpened() {
        val phone = StillPhone("Home", (1..12).map { el(it, "App $it", it * 70) })
        val planner = Scripted { _, _ -> listOf(Move.Launch("PhonePe")) }
        session(phone, planner) { pilot, logs, said ->
            pilot.onHeard("pay 500 rupees to Ravi on PhonePe", final = true)
            waitUntil { said.any { it.contains("Payments are yours") } }
            assertTrue("PhonePe was never opened", phone.done.none { it is Move.Launch || it is Move.Search })
            assertTrue(said.joinToString(), said.any { it.contains("Payments are yours to do, so I didn't open PhonePe") })
            assertTrue(logs.any { it.contains("Refused: PhonePe is a payment app") })
        }
    }

    @Test fun openPhonePeOnTheQuickPathIsRefusedToo() {
        val phone = StillPhone("Home", (1..12).map { el(it, "App $it", it * 70) })
        val planner = Scripted { _, _ -> listOf(Move.Finish("should not be needed")) }
        session(phone, planner) { pilot, _, said ->
            pilot.onHeard("open PhonePe", final = true)
            waitUntil { said.any { it.contains("Payments are yours") } }
            assertTrue(phone.done.none { it is Move.Launch })
        }
    }

    @Test fun whatsAppStillOpens() {
        val phone = StillPhone("Home", (1..12).map { el(it, "App $it", it * 70) })
        val planner = Scripted { _, _ -> listOf(Move.Finish("ok")) }
        session(phone, planner) { pilot, logs, _ ->
            pilot.onHeard("open WhatsApp", final = true)
            waitUntil { phone.done.isNotEmpty() || logs.any { it.startsWith("Done") } }
            assertEquals(listOf<Move>(Move.Launch("WhatsApp")), phone.done.filterIsInstance<Move.Launch>())
        }
    }
}
