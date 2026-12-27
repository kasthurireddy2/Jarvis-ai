package com.kasthuri.jarvis

import com.kasthuri.jarvis.model.ApiKeys
import com.kasthuri.jarvis.model.OpenRouterPlanner
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.PlannerException
import com.kasthuri.jarvis.model.Screen
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Keys pasted from a web page, and the key really reaching the AI service. */
class KeyTest {

    @Test fun pastedKeysAreTidied() {
        assertEquals("sk-or-v1-abc123", ApiKeys.clean("  sk-or-v1-abc123\n"))
        assertEquals("sk-or-v1-abc123", ApiKeys.clean("\"sk-or-v1-abc123\""))
        assertEquals("sk-or-v1-abc123", ApiKeys.clean("Bearer sk-or-v1-abc123"))
        assertEquals("sk-or-v1-abc123", ApiKeys.clean("sk-or-v1-\u200Babc 123"))
        assertEquals("", ApiKeys.clean(" \n "))
    }

    @Test fun keysAreToldApart() {
        assertEquals(ApiKeys.Kind.OPENROUTER, ApiKeys.kind("sk-or-v1-abc"))
        assertEquals(ApiKeys.Kind.GOOGLE, ApiKeys.kind("AIzaSyExample"))
        assertEquals(ApiKeys.Kind.GOOGLE, ApiKeys.kind("AQ.Ab8RN6Example"))
        assertEquals(ApiKeys.Kind.GROQ, ApiKeys.kind("gsk_example"))
        assertEquals(ApiKeys.Kind.UNKNOWN, ApiKeys.kind("hello"))
        assertEquals("none saved", ApiKeys.describe("", ApiKeys.Kind.OPENROUTER))
        assertTrue(ApiKeys.looksWhole("sk-or-v1-" + "a".repeat(64)))
        assertEquals(false, ApiKeys.looksWhole("sk-or-v1-abc"))
        val groq = "gsk_" + "x".repeat(52)
        assertEquals("saved, but it looks like a Groq key, not OpenRouter", ApiKeys.describe(groq, ApiKeys.Kind.OPENROUTER))
        assertEquals("saved", ApiKeys.describe("AQ.Ab8RN6Example", ApiKeys.Kind.GOOGLE))
        // Nothing of the key itself is ever shown or logged.
        assertFalse(ApiKeys.describe(groq, ApiKeys.Kind.OPENROUTER).contains("gsk"))
        assertTrue(ApiKeys.wrongService(groq, ApiKeys.Kind.OPENROUTER))
    }

    private fun request() = PlanRequest(
        goal = "open youtube", speaking = false, history = emptyList(),
        screen = Screen(1000, 2000, emptyList(), "Home (launcher)", "launcher", keyboard = false, jpeg = null, takenAt = 1L),
    )

    @Test fun theKeyIsSentAndARefusalSaysWhatToDo() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Missing Authentication header","code":401}}"""))
        server.start()
        try {
            val planner = OpenRouterPlanner("deepseek/x", " sk-or-v1-test\n", urlOverride = server.url("/chat").toString())
            try {
                runBlocking { planner.plan(request()) { } }
                fail("a 401 must not pass")
            } catch (e: PlannerException) {
                assertTrue(e.message!!, e.message!!.contains("didn't accept the key"))
                assertTrue(e.message!!, e.message!!.contains("Settings"))
            }
            val sent = server.takeRequest()
            assertEquals("Bearer sk-or-v1-test", sent.getHeader("Authorization"))
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
