package com.kasthuri.jarvis.model

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class PlannerException(message: String) : Exception(message)

interface Planner {
    val name: String
    suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit)

    /**
     * Plans for a sentence that is still being checked. Nothing it says is acted on yet, so it asks
     * the main model only: no backup, no switching, nothing said out loud.
     */
    suspend fun draft(request: PlanRequest, onMove: suspend (Move) -> Unit) = plan(request, onMove)

    /** Opens the connection ahead of the first request, so that request doesn't wait for it. */
    suspend fun warm() {}

    /** Where the last request's time went, for the session log: waiting for the service, then the model's answer. */
    val lastTiming: String? get() = null
}

object Models {
    const val GEMINI_FLASH = "google/gemini-3.5-flash"
    const val GPT_TERRA = "openai/gpt-6.1-terra"
    const val DEEPSEEK_FLASH = "deepseek/deepseek-v4.1-flash-1214"
    const val CLAUDE_OPUS = "anthropic/claude-opus-5.5"

    const val DEFAULT_MAIN = DEEPSEEK_FLASH

    /** Backup choices that aren't OpenRouter models: the free Google brain (when a Google key is saved), or none. */
    const val BACKUP_FREE = "free"
    const val BACKUP_NONE = "none"

    /** No costly model is anyone's backup by default: the free Google brain is, when a Google key is saved. */
    const val DEFAULT_BACKUP = BACKUP_FREE

    /** DeepSeek V4.1 Flash on DeepSeek's own API, for a key from platform.deepseek.com. */
    const val DEEPSEEK_DIRECT = "deepseek-flash"

    val choices = listOf(DEEPSEEK_FLASH, GPT_TERRA, GEMINI_FLASH, CLAUDE_OPUS)

    /** The free brain's default: Google's Flash-Lite, the free tier with the most requests a day. */
    const val FREE_GEMINI = "gemini-3.5-flash-lite"
}

/** Where a planner's requests go. All of them speak the same OpenAI-style chat API. */
enum class Provider(val label: String, val url: String, val warmUrl: String) {
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "https://openrouter.ai/api/v1/models"),
    /** Google AI Studio's free tier, with the user's own free key. */
    GEMINI(
        "Google AI Studio",
        "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        "https://generativelanguage.googleapis.com/v1beta/openai/models",
    ),
    /** DeepSeek's own API, with the user's own DeepSeek key. */
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/chat/completions", "https://api.deepseek.com/models"),
}

class OpenRouterPlanner(
    private val modelId: String,
    apiKey: String,
    private val provider: Provider = Provider.OPENROUTER,
    /** Only for tests: send requests here instead of the provider's address. */
    private val urlOverride: String? = null,
) : Planner {
    private val apiKey = ApiKeys.clean(apiKey)
    override val name: String = modelId.substringAfter('/')

    private var sendsImages = true

    /** Google's own key header, used when its Bearer form of the key is turned down. */
    private var googleHeader = false

    @Volatile
    override var lastTiming: String? = null
        private set

    /** Counts requests, so an early one that was dropped can't write its timing over the next one's. */
    @Volatile
    private var latest = 0

    private class Retryable(message: String) : Exception(message)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
        var produced = false
        val counting: suspend (Move) -> Unit = { produced = true; onMove(it) }
        for (n in 1..3) {
            try {
                attempt(request, counting)
                return
            } catch (e: Retryable) {
                if (produced || n == 3) throw PlannerException(e.message ?: "$name failed")
                delay(400L * n)
            }
        }
    }

    private suspend fun attempt(request: PlanRequest, onMove: suspend (Move) -> Unit) {
        lastTiming = null
        val mine = ++latest
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", Brief.user(request)))
        request.screen.jpeg?.takeIf { sendsImages }?.let {
            val url = "data:image/jpeg;base64," + Base64.encodeToString(it, Base64.NO_WRAP)
            content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)))
        }
        val body = JSONObject()
            .put("model", modelId)
            .put("stream", true)
            .put("max_tokens", 400)
            .put("temperature", 0)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", Brief.system(request)))
                    .put(JSONObject().put("role", "user").put("content", content))
            )
        when (provider) {
            Provider.OPENROUTER -> body
                .put("provider", JSONObject().put("sort", "latency"))
                .put("reasoning", JSONObject().put("effort", "low").put("exclude", true))
            // As little thinking as the model allows: phone steps need speed, not long reasoning.
            Provider.GEMINI -> body.put("reasoning_effort", "minimal")
            // DeepSeek thinks at length by default; a phone step needs the answer, not the thinking.
            Provider.DEEPSEEK -> body.put("thinking", JSONObject().put("type", "disabled"))
        }

        val builder = Request.Builder()
            .url(urlOverride ?: provider.url)
            .header("Accept", "text/event-stream")
        if (googleHeader) builder.header("x-goog-api-key", apiKey) else builder.header("Authorization", "Bearer $apiKey")
        if (provider == Provider.OPENROUTER) {
            builder.header("HTTP-Referer", "https://github.com/kasthurireddy2/Jarvis-ai").header("X-Title", "Jarvis")
        }
        val payload = body.toString()
        val sentAt = System.nanoTime()
        var answeredAt = 0L
        var firstAt = 0L
        val withImage = content.length() > 1
        val call = http.newCall(builder.post(payload.toRequestBody("application/json".toMediaType())).build())
        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        val stream = MoveStream()
        try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    answeredAt = System.nanoTime()
                    if (!response.isSuccessful) {
                        val why = reason(response.body?.string())
                        val code = response.code
                        if (sendsImages && code == 413) {
                            sendsImages = false
                            throw Retryable("$name: request too large, retrying without the screenshot")
                        }
                        if (code == 429 && provider == Provider.GEMINI) {
                            // A free tier's per-minute or daily limit: waiting a second won't help.
                            val wait = response.header("Retry-After")?.toLongOrNull()
                            throw PlannerException(freeLimit(provider, name, wait, why))
                        }
                        if (sendsImages && (code == 400 || code == 404) && why.contains("image", ignoreCase = true)) {
                            sendsImages = false
                            throw Retryable("$name: doesn't accept screenshots, retrying with text only")
                        }
                        if (provider == Provider.GEMINI && !googleHeader && code in listOf(400, 401, 403) &&
                            !why.contains("image", ignoreCase = true)
                        ) {
                            googleHeader = true
                            throw Retryable("$name: trying Google's own key header")
                        }
                        if (code == 402) throw PlannerException(creditProblem(name, why, provider))
                        if (code == 401 || code == 403) throw PlannerException(keyProblem(provider, name, code, why))
                        if (code == 408 || code == 429 || code >= 500) throw Retryable("$name: HTTP $code $why".trim())
                        throw PlannerException("$name: HTTP $code $why".trim())
                    }
                    val source = response.body?.source() ?: throw PlannerException("$name: empty response")
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.substring(5).trim()
                        if (data == "[DONE]") break
                        val event = try {
                            JSONObject(data)
                        } catch (e: Exception) {
                            null
                        } ?: continue
                        event.optJSONObject("error")?.let { throw PlannerException("$name: ${it.optString("message")}") }
                        val delta = event.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                        if (delta.isNull("content")) continue
                        if (firstAt == 0L) firstAt = System.nanoTime()
                        val moves = stream.push(delta.optString("content"))
                        if (moves.isNotEmpty()) withContext(Dispatchers.Main) { moves.forEach { onMove(it) } }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlannerException) {
            throw e
        } catch (e: Retryable) {
            throw e
        } catch (e: IOException) {
            throw Retryable("$name: ${e.message ?: "network error"}")
        } finally {
            cancelHook?.dispose()
            if (answeredAt > 0 && mine == latest) {
                fun ms(from: Long, to: Long) = String.format(java.util.Locale.US, "%.1fs", (to - from) / 1e9)
                lastTiming = "$name: service answered in ${ms(sentAt, answeredAt)}" +
                    (if (firstAt > 0) ", first words ${ms(answeredAt, firstAt)} later" else "") +
                    ", sent ${payload.length / 1000} k characters" + if (withImage) " with a screenshot" else ""
            }
        }
    }

    override suspend fun warm() {
        try {
            withContext(Dispatchers.IO) {
                http.newCall(Request.Builder().url(provider.warmUrl).head().build()).execute().close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only a head start: the first real request connects anyway.
        }
    }

    private fun reason(body: String?): String {
        if (body.isNullOrBlank()) return ""
        return try {
            JSONObject(body).optJSONObject("error")?.optString("message") ?: body.take(120)
        } catch (e: Exception) {
            body.take(120)
        }
    }
}

/** The service turned the key down. Said plainly, with where to fix it. */
fun keyProblem(provider: Provider, model: String, code: Int, why: String): String =
    "$model: ${provider.label} didn't accept the key (HTTP $code${if (why.isNotEmpty()) ", $why" else ""}). " +
        "Paste the key again in Jarvis Settings."

/**
 * A free provider said no because its per-minute or daily allowance is used up. Google names a
 * daily limit with "PerDay" in its answer; then the message says when it comes back.
 */
fun freeLimit(provider: Provider, model: String, retryAfterSeconds: Long?, why: String = ""): String {
    if (why.contains("PerDay", ignoreCase = true) || why.contains("per day", ignoreCase = true)) {
        return "$model: today's free ${provider.label} limit is used up. Google resets it at ${FreeReset.localTime()}"
    }
    return "$model: the free ${provider.label} limit is used up for now" +
        (retryAfterSeconds?.let { " (try again in about $it s)" } ?: " (per minute or per day)")
}

/** Google's free limits reset at midnight Pacific time: when that is on this phone's clock. */
object FreeReset {
    fun at(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now()): java.time.ZonedDateTime {
        val pacific = now.withZoneSameInstant(java.time.ZoneId.of("America/Los_Angeles"))
        return pacific.toLocalDate().plusDays(1).atStartOfDay(pacific.zone).withZoneSameInstant(now.zone)
    }

    fun localTime(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now()): String =
        at(now).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US))
}

/**
 * The paid service's 402: the account's credits can't cover the request. On OpenRouter both
 * OpenRouter models share one account.
 */
fun creditProblem(model: String, why: String, provider: Provider = Provider.OPENROUTER): String {
    if (provider == Provider.DEEPSEEK) {
        return "$model: DeepSeek credits are too low. Top up on platform.deepseek.com."
    }
    val waitAndRetry = why.contains("in-flight", ignoreCase = true)
    return "$model: OpenRouter credits are too low" +
        (if (waitAndRetry) " for this many requests at once" else "") +
        ". Add credits on openrouter.ai (Settings, Credits). Both models use the same OpenRouter account."
}

/** Uses [main]; if it fails before producing any move, asks [backup] instead. */
/**
 * The main model, with a backup that steps in three ways:
 * - the main model fails before its first move: the backup is asked instead;
 * - the main model is slow: past 1.6 times its usual time to the first move, the backup is asked
 *   too and whichever answers first is used (free tiers sometimes hold a 1 s request for 10 s);
 * - the main model hit its rate limit: it rests for a minute and the backup goes first;
 * - the task is stuck ([PlanRequest.stuck]): the backup, usually the stronger model, goes first.
 */
class BackedUpPlanner(
    private val main: Planner,
    private val backup: Planner?,
    private val note: (String) -> Unit = {},
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Ask the backup too when the main model is slow. Off for paid models, where it doubles the cost. */
    private val race: Boolean = true,
    /** Main and backup use the same paid account, so the backup can't help when its credit ran out. */
    private val sharesCredit: Boolean = true,
    /** Told once, the first time the backup answers because the main model failed, so the user hears it once. */
    private val onSwitch: (Exception) -> Unit = {},
    /** Told once, when that backup has no credit left and the main model carries on alone. */
    private val onBack: () -> Unit = {},
) : Planner {
    override val name: String get() = main.name

    override suspend fun warm() = main.warm()

    @Volatile private var served: Planner = main
    private var toldSwitch = false
    private var toldBack = false
    /** Why the main model failed, until the backup's first answer: only then has the brain really changed. */
    private var switching: Exception? = null
    override val lastTiming: String? get() = served.lastTiming

    /** The main model's recent times to its first move, newest last. */
    private val firstMoveMs = ArrayDeque<Long>()
    /** Until when each model rests, after a limit or a used-up credit. */
    private val restUntil = java.util.concurrent.ConcurrentHashMap<Planner, Long>()

    private fun rests(p: Planner) = clock() < (restUntil[p] ?: 0L)

    /** Which model to ask first. A resting one is passed over; when both rest, the one that is back sooner goes. */
    private fun firstOf(backup: Planner, stuck: Boolean): Planner {
        val (wanted, other) = if (stuck) backup to main else main to backup
        return when {
            !rests(wanted) -> wanted
            !rests(other) -> other
            else -> if ((restUntil[main] ?: 0L) <= (restUntil[backup] ?: 0L)) main else backup
        }
    }

    private fun hedgeAfter(): Long {
        if (firstMoveMs.isEmpty()) return HEDGE_MAX_MS
        val usual = firstMoveMs.sorted()[firstMoveMs.size / 2]
        return (usual * 16 / 10).coerceIn(HEDGE_MIN_MS, HEDGE_MAX_MS)
    }

    override suspend fun draft(request: PlanRequest, onMove: suspend (Move) -> Unit) {
        if (request.stuck || rests(main)) throw PlannerException("${main.name}: the backup goes first right now")
        served = main
        main.draft(request, onMove)
    }

    override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) {
        val backup = backup
        if (backup == null) {
            served = main
            main.plan(request, onMove)
            return
        }
        val first = firstOf(backup, request.stuck)
        if (request.stuck && first === backup) note("Stuck, so asking the stronger model ${backup.name}")
        val second = if (first === main) backup else main
        val winner = java.util.concurrent.atomic.AtomicReference<Planner?>(null)
        val started = clock()
        /** What the main model said was wrong: more use to the user than a backup with no credit. */
        var mainError: Exception? = null
        fun relay(p: Planner): suspend (Move) -> Unit = { move ->
            val won = winner.compareAndSet(null, p)
            if (won && p === main) {
                firstMoveMs.addLast(clock() - started)
                while (firstMoveMs.size > 8) firstMoveMs.removeFirst()
            }
            if (won) {
                served = p
                val error = switching
                if (p === backup && error != null && !toldSwitch) {
                    toldSwitch = true
                    onSwitch(error)
                }
                if (p === main) switching = null
            }
            if (winner.get() === p) onMove(move)
        }
        coroutineScope {
            val done = Channel<Pair<Planner, Exception?>>(2)
            val jobs = HashMap<Planner, Job>()
            fun start(p: Planner) {
                jobs[p] = launch {
                    val error = try {
                        p.plan(request, relay(p))
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e
                    }
                    done.send(p to error)
                }
            }
            start(first)
            val hedge = launch {
                if (!race) return@launch
                delay(hedgeAfter())
                if (winner.get() == null && jobs[second] == null && !rests(second)) {
                    note("${first.name} is slow, asking ${second.name} too")
                    start(second)
                }
            }
            try {
                while (true) {
                    val (p, error) = done.receive()
                    val won = winner.get()
                    if (error == null) {
                        // Finished: the winner, or a model that had nothing to say before anyone else spoke.
                        if (won == null || won === p) {
                            served = p
                            return@coroutineScope
                        }
                        continue
                    }
                    if (won === p) throw error
                    val noCredit = error.message?.contains("credits are too low") == true
                    val other = if (p === first) second else first
                    if (p === main) mainError = error
                    // Either one: asking a model that has just said no again on every step only costs time.
                    if (isLimit(error) || noCredit) {
                        restUntil[p] = clock() + if (noCredit) CREDIT_REST_MS else REST_MS
                        note("${p.name} ${if (noCredit) "has no credit left" else "hit its limit"}, so ${other.name} goes first for a while")
                    }
                    // A backup on the same paid account can't help when its credit ran out.
                    if (noCredit && sharesCredit) throw error
                    when {
                        jobs[other] == null -> {
                            note("${p.name} failed (${error.message?.substringAfter(": ")?.take(80)}), asking ${other.name}")
                            if (p === main) switching = error
                            if (p === backup && noCredit && toldSwitch && !toldBack) {
                                toldBack = true
                                onBack()
                            }
                            start(other)
                        }
                        jobs[other]?.isActive == true -> Unit
                        else -> throw if (p === backup && noCredit) mainError ?: error else error
                    }
                }
            } finally {
                hedge.cancel()
                jobs.values.forEach { it.cancel() }
            }
        }
    }

    private fun isLimit(e: Exception): Boolean {
        val m = e.message.orEmpty()
        return "limit is used up" in m || "429" in m || "rate limit" in m.lowercase() || "503" in m || "overloaded" in m.lowercase()
    }

    private companion object {
        const val HEDGE_MIN_MS = 1400L
        const val HEDGE_MAX_MS = 3500L
        const val REST_MS = 60_000L
        const val CREDIT_REST_MS = 10 * 60_000L
    }
}
