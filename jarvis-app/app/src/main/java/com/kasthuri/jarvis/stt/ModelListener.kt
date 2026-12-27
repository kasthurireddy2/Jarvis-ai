package com.kasthuri.jarvis.stt

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.kasthuri.jarvis.agent.Echo
import com.kasthuri.jarvis.agent.SecondEar
import com.kasthuri.jarvis.speech.Listening
import com.kasthuri.jarvis.speech.ReaderEcho
import com.kasthuri.jarvis.stt.core.Endpointer
import com.kasthuri.jarvis.stt.core.LanguagePick
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Listens with the downloaded on-device models instead of the phone's recognizer. It finds each
 * sentence by loudness; while you speak, the English model writes down what it has heard so far
 * (about every 0.6 s) so the words show up as you talk, and when you stop the models write the
 * whole sentence. If the models can't open, or keep failing or running slowly, [onGiveUp] hands
 * listening back to the phone's recognizer. Callbacks run on the main thread.
 */
class ModelListener(
    private val context: Context,
    private val language: String,
    private val onPartial: (String) -> Unit,
    /** A finished sentence, the other guesses for it, and what came of Gemini's hearing (null when it wasn't needed). */
    private val onFinal: (String, List<String>, SecondEar?) -> Unit,
    private val onProblem: (String) -> Unit,
    private val onVoice: () -> Unit = {},
    private val onSpeechEnd: () -> Unit = {},
    private val onNote: (String) -> Unit = {},
    private val onBargeIn: () -> Unit = {},
    /** The models can't be used; the reason is in plain words. */
    private val onGiveUp: (String) -> Unit = {},
    /** Gemini, hearing each command's recording with the user's Google key; null when there's no key. */
    private val ear: com.kasthuri.jarvis.stt.core.GeminiEar? = null,
    private val englishOnly: Boolean = false,
    /** Gemini is listening to this sentence: the phone's guesses, and whether the brain may plan on them. */
    private val onWaiting: (Long, List<String>, Boolean) -> Unit = { _, _, _ -> },
    /** What Jarvis is waiting for an answer to, or null. */
    private val question: () -> com.kasthuri.jarvis.agent.Question? = { null },
    /** The sentence that was waiting won't come after all. */
    private val onUnheard: (Long) -> Unit = {},
    /** Whether these words are only the agent's name. */
    private val justMyName: (String) -> Boolean = { false },
    /** Whether a sentence is for Jarvis at all, when it only answers to its name. */
    private val heeds: (List<String>, Boolean) -> Boolean = { _, _ -> true },
    /** A sentence without the name that calls Jarvis. */
    private val unaddressed: (String) -> String = { it },
    /** Whether a sentence without the name takes up the task that has just ended. */
    private val aboutTheTask: (List<String>, Boolean) -> Boolean = { _, _ -> false },
    /** Whether these words lack the name and need it. Then [nameSound] listens for it in the recording. */
    private val missesName: (List<String>) -> Boolean = { false },
    private val nameSound: ((FloatArray) -> Boolean)? = null,
    /** Whether one of these ways of writing a sentence calls the agent by its name. */
    private val callsMe: (List<String>) -> Boolean = { false },
) : Listening {

    /** Names of the apps on the phone, so Gemini can spell them right. */
    @Volatile var apps: List<String> = emptyList()
    override var bias: List<String> = emptyList()

    /**
     * Muted: the mic stays open (closing and reopening it can fail while another app is in front),
     * but its sound is thrown away at once: nothing is kept, written down or sent anywhere.
     */
    @Volatile override var muted: Boolean = false

    private companion object {
        /** How often words are written down while you are still talking. */
        const val PARTIAL_EVERY_MS = 600L
        /** A sentence taking longer than this to write down counts as slow. */
        const val SLOW_MS = 4000L
        const val SLOW_OR_FAILED_LIMIT = 2
        /** The voice detector notices a sentence a little after it begins. */
        const val VOICE_TAIL_MS = 200L
        const val FRESH_MS = 500L
        /** Of a call, the log shows this much. */
        const val CALL_SHOWN = 40
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Jarvis-stt") }
    private val network = Executors.newSingleThreadExecutor { Thread(it, "Jarvis-ear") }
    private val endpointer = SttEngine.sentenceFinder(context)
    private var mic: MicFrames? = null
    @Volatile private var running = false
    @Volatile private var ready = false
    private val partialBusy = AtomicBoolean(false)
    private val troubles = AtomicInteger(0)

    // Audio of the sentence being spoken, for words-so-far; touched only on the mic thread.
    private val soFar = ArrayList<FloatArray>()
    private var lastPartialAt = 0L
    private var partialText = ""

    private val readerEcho = ReaderEcho()

    override fun readOut(text: String) {
        readerEcho.readOut(text, SystemClock.elapsedRealtime())
    }

    private var recentSpeech: String? = null
    private var recentUntil = 0L
    override var speaking: String? = null
        set(value) {
            if (field != null && field != value) {
                recentSpeech = field
                recentUntil = SystemClock.elapsedRealtime() + 1200L
            }
            if (value != null) voiceEndedAt = null
            field = value
            saying = value
        }

    /** For the mic thread: what is being said, and when the sound itself stopped. */
    @Volatile private var saying: String? = null
    @Volatile private var voiceEndedAt: Long? = null
    /** What Jarvis was saying when the sentence being spoken now began. Only on the mic thread. */
    private var startedOver: String? = null
    /** Whether it began after quiet, not in the middle of talk that was too long for one sentence. Only on the mic thread. */
    private var startedFresh = true
    private var cutAt = 0L

    override fun voiceEnded() {
        voiceEndedAt = SystemClock.elapsedRealtime()
    }

    private fun overNow(): String? {
        val text = saying ?: return null
        // [speaking] stays set a moment longer for the echo; a quick answer right after the question isn't over it.
        val ended = voiceEndedAt ?: return text
        return text.takeIf { SystemClock.elapsedRealtime() - ended < VOICE_TAIL_MS }
    }

    /** Whether these words are Jarvis's own voice (or TalkBack's, reading for it). */
    private fun soundsLikeMe(text: String, others: List<String>): Boolean {
        val at = SystemClock.elapsedRealtime()
        val recent = recentSpeech.takeIf { at < recentUntil }
        val now = speaking
        return Echo.anyVersion(text, others) { t ->
            readerEcho.isEcho(t, at) || (recent != null && Echo.isDelayedEcho(t, recent)) || (now != null && Echo.isEcho(t, now))
        }
    }

    /** Ignores Jarvis's own voice; other words while it speaks stop the voice. */
    private fun ownVoice(text: String, others: List<String>): Boolean {
        if (soundsLikeMe(text, others)) return true
        if (speaking == null) return false
        speaking = null
        onBargeIn()
        return false
    }

    /** From a finished sentence to the brain, with Gemini's hearing in between where it helps. */
    private val desk = SentenceDesk(
        hear = ear?.let { e -> { audio, guesses, names, asked -> e.hear(audio, guesses, names, englishOnly, asked?.let { "${it.spoken} (${it.step})" }) } },
        background = { work -> network.execute(work) },
        main = { work -> main.post { if (running) work() } },
        clock = { SystemClock.elapsedRealtime() },
        apps = { apps },
        muted = { muted },
        soundsLikeMe = ::soundsLikeMe,
        ownVoice = ::ownVoice,
        onWaiting = onWaiting,
        onUnheard = onUnheard,
        onFinal = onFinal,
        onNote = onNote,
        question = question,
        justMyName = justMyName,
        heeds = heeds,
        unaddressed = unaddressed,
        aboutTheTask = aboutTheTask,
    )

    override fun dropWaiting() = desk.dropWaiting("you pressed Stop")

    /** Opens the models without the microphone, while the user is still finishing the sentence that called Jarvis. */
    fun warm() {
        if (running) return
        running = true
        SttEngine.hold()
        worker.execute {
            try {
                val started = SystemClock.elapsedRealtime()
                // Open the models before the first sentence, so it isn't slow.
                SttEngine.englishEntry(context)?.let { if (language != "te-IN") SttEngine.get(context, it) }
                SttEngine.teluguEntry(context)?.let { if (language != "en-IN" || SttEngine.englishEntry(context) == null) SttEngine.get(context, it) }
                ready = true
                val ms = SystemClock.elapsedRealtime() - started
                main.post { if (running) onNote("On-device speech models ready in $ms ms (${SttEngine.nativeMb()} MB in use)") }
            } catch (e: Throwable) {
                giveUp("The speech models couldn't open (${e.message})")
            }
        }
    }

    override fun start() {
        if (running && mic != null) return
        warm()
        val frames = MicFrames(onFrame = ::frame, onFailure = { reason -> giveUp("The microphone stopped ($reason)") })
        try {
            frames.start()
            mic = frames
            val finder = if (endpointer is com.kasthuri.jarvis.stt.core.VadEndpointer) "voice detector" else "loudness"
            onNote("Listening with on-device models (${frames.description}, sentences found by $finder)")
        } catch (e: Exception) {
            running = false
            worker.execute { SttEngine.letGo() }
            main.post { onGiveUp("The microphone couldn't open for the models (${e.message})") }
        }
    }

    private fun giveUp(reason: String) {
        main.post {
            if (!running) return@post
            stop()
            onGiveUp(reason)
        }
    }

    // Mic thread.
    private fun frame(audio: FloatArray) {
        if (!running) return
        if (muted) {
            if (soFar.isNotEmpty() || endpointer.speaking) {
                endpointer.reset()
                soFar.clear()
            }
            return
        }
        val event = endpointer.feed(audio)
        if (endpointer.speaking) soFar.add(audio)
        when (event) {
            Endpointer.Event.VoiceStarted -> {
                lastPartialAt = SystemClock.elapsedRealtime()
                partialText = ""
                startedOver = overNow()
                startedFresh = lastPartialAt - cutAt > FRESH_MS
                main.post { if (running && !muted && speaking == null) onVoice() }
            }
            Endpointer.Event.Dropped -> {
                soFar.clear()
                main.post { if (running) onSpeechEnd() }
            }
            is Endpointer.Event.Sentence -> {
                soFar.clear()
                main.post { if (running) onSpeechEnd() }
                val over = startedOver
                val fresh = startedFresh
                if (event.cut) cutAt = SystemClock.elapsedRealtime()
                worker.execute { transcribe(event.audio, over, fresh, event.cut) }
            }
            null -> if (endpointer.speaking) maybePartial()
        }
    }

    /** Writes down the words so far, when the English model is free and not too much time has passed. */
    private fun maybePartial() {
        if (language == "te-IN" || !ready) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPartialAt < PARTIAL_EVERY_MS) return
        if (!partialBusy.compareAndSet(false, true)) return
        lastPartialAt = now
        val audio = FloatArray(soFar.sumOf { it.size })
        var at = 0
        for (f in soFar) {
            f.copyInto(audio, at)
            at += f.size
        }
        worker.execute {
            try {
                val entry = SttEngine.englishEntry(context) ?: return@execute
                val text = Repeats.collapse(SttEngine.with(context, entry) { it.transcribe(audio) })
                if (text.isNotEmpty() && text != partialText) {
                    partialText = text
                    main.post { if (running && !muted && endpointer.speaking && speaking == null) onPartial(text) }
                }
            } catch (_: Throwable) {
            } finally {
                partialBusy.set(false)
            }
        }
    }

    /**
     * The call that started the session, recorded before this listener's own microphone opened. [whole] has
     * the name in it, [command] is what came after it. The phone writes it down first: a call counts when
     * the name is among the words, or when its sound was [sure]. Only then does anything go on from here.
     */
    fun takeCall(whole: FloatArray, command: FloatArray?, sure: Boolean, done: (Boolean) -> Unit) {
        worker.execute {
            if (!running) return@execute
            val heard = runCatching { SttEngine.hear(context, language, whole) }.getOrNull()
            main.post {
                if (!running) return@post
                val lines = listOfNotNull(heard?.text, heard?.other).filter { it.isNotBlank() }
                val named = callsMe(lines)
                onNote("The call as the phone wrote it: " + lines.joinToString(" or ") { "\u201C${it.trim().take(CALL_SHOWN)}\u201D" }.ifEmpty { "no words" })
                done(named || sure)
                if (!running || command == null) return@post
                if (named) desk.sentence(whole, heard!!.text.trim(), heard.other, heard.english?.text, heard.telugu?.text, null, named = true)
                else if (sure) worker.execute { transcribe(command, null, fresh = true) }
            }
        }
    }

    // Worker thread.
    private fun transcribe(audio: FloatArray, over: String?, fresh: Boolean, cut: Boolean = false) {
        if (!running) return
        val started = SystemClock.elapsedRealtime()
        val heard = try {
            SttEngine.hear(context, language, audio)
        } catch (e: Throwable) {
            trouble("The speech model failed (${e.message})")
            main.post { if (running) desk.sentence(audio, "", null, over = over) }
            return
        }
        val ms = SystemClock.elapsedRealtime() - started
        if (ms > SLOW_MS) trouble("The speech models are too slow on this phone (${ms / 1000.0} s for one sentence)") else troubles.set(0)
        val seconds = "%.1f".format(audio.size / 16_000.0)
        main.post {
            if (!running) return@post
            val which = if (heard.picked == LanguagePick.Pick.TELUGU) "Telugu model" else "English model"
            onNote("$which: \u201C${heard.text.trim()}\u201D ($seconds s of speech, written in $ms ms" +
                (heard.english?.let { e -> heard.telugu?.let { t -> "; English ${e.ms} ms, Telugu ${t.ms} ms" } } ?: "") + ")" +
                (heard.other?.let { ", other model heard \u201C$it\u201D" } ?: ""))
            fun finish(named: Boolean) = desk.sentence(audio, heard.text.trim(), heard.other, heard.english?.text, heard.telugu?.text, over, named, whole = fresh && !cut)
            val sound = nameSound?.takeIf { fresh && !muted && missesName(listOfNotNull(heard.text, heard.other)) }
            if (sound == null) finish(false)
            else worker.execute {
                val named = sound(audio)
                main.post { if (running) finish(named) }
            }
        }
    }

    private fun trouble(reason: String) {
        main.post { if (running) onNote(reason) }
        if (troubles.incrementAndGet() >= SLOW_OR_FAILED_LIMIT) giveUp(reason)
    }

    override fun stop() {
        if (!running) return
        desk.dropWaiting("listening stopped")
        running = false
        mic?.close()
        mic = null
        endpointer.reset()
        main.removeCallbacksAndMessages(null)
        network.shutdownNow()
        // Give the memory back once listening ends.
        worker.execute { SttEngine.letGo() }
        worker.shutdown()
    }
}
