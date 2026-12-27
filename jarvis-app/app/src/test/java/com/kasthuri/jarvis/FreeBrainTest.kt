package com.kasthuri.jarvis

import com.kasthuri.jarvis.model.Models
import com.kasthuri.jarvis.model.Provider
import com.kasthuri.jarvis.model.freeLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The free Google AI Studio brain (experiment). */
class FreeBrainTest {
    @Test
    fun freeLimitSaysWhatHappenedAndWhenToRetry() {
        assertEquals(
            "gemini-3.5-flash-lite: the free Google AI Studio limit is used up for now (try again in about 30 s)",
            freeLimit(Provider.GEMINI, "gemini-3.5-flash-lite", 30),
        )
        assertTrue(freeLimit(Provider.GEMINI, "m", null).endsWith("(per minute or per day)"))
        // Not the OpenRouter credits message, so the backup model is still tried.
        assertTrue(!freeLimit(Provider.GEMINI, "m", null).contains("credits are too low"))
    }

    @Test
    fun freeProviderUsesGooglesOpenAiStyleAddress() {
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", Provider.GEMINI.url)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", Provider.OPENROUTER.url)
        // The paid main model is unchanged; no costly model is anyone's backup by default.
        assertEquals("deepseek/deepseek-v4.1-flash-1214", Models.DEFAULT_MAIN)
        assertEquals(Models.BACKUP_FREE, Models.DEFAULT_BACKUP)
    }
}
