package com.kasthuri.jarvis.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.kasthuri.jarvis.agent.LanguageGuess
import com.kasthuri.jarvis.agent.ListenMode
import com.kasthuri.jarvis.agent.SpeechLanguage

/**
 * Listens continuously with Android's own speech recognizer. Each sentence arrives as a stream
 * of partial transcripts, then one final transcript; listening then starts again by itself.
 * While Jarvis itself is speaking ([speaking]), words that are only its own voice are
 * ignored; anything else means the user is talking over it, and [onBargeIn] stops the voice.
 * Must be created and used on the main thread.
 */
class SpeechListener(
    private val context: Context,
    private val language: String,
    private val onPartial: (String) -> Unit,
    /** A finished sentence, and the recognizer's other guesses for it. */
    private val onFinal: (String, List<String>) -> Unit,
    private val onProblem: (String) -> Unit,
    /** The microphone heard a voice start, before any words are known. */
    private val onVoice: () -> Unit = {},
    private val onSpeechEnd: () -> Unit = {},
    /** A recognizer error worth writing to the session log, to tell why something wasn't heard. */
    private val onNote: (String) -> Unit = {},
    /** Picks the best of the recognizer's guesses for a finished sentence. */
    private val choose: (List<String>) -> String = { it.firstOrNull().orEmpty() },
    /** The user started talking while Jarvis was speaking. */
    private val onBargeIn: () -> Unit = {},
) : Listening {
    /** App names and command words the recognizer is asked to expect (Android 13 and newer). */
    override var bias: List<String> = emptyList()

    /** Muted: the recognizer is stopped, so the phone's mic is free; it starts fresh on unmute. */
    override var muted: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                generation++
                handler.removeCallbacksAndMessages(null)
                restartTask = null
                try {
                    recognizer?.cancel()
                } catch (_: Exception) {
                }
                finishInput()
                lastPartial = ""
                sentence.clear()
                firstWordsAt = 0L
                if (heardInSentence) onSpeechEnd()
                heardInSentence = false
            } else {
                restart(RESTART_MS, recreate = true)
            }
        }

    private companion object {
        const val VOICE_EVERY_MS = 700L
        const val RESTART_MS = 50L
    }

    /** When a sentence ends and which words it keeps; see [PhoneSentence]. */
    private val sentence = PhoneSentence()
    /** When this sentence's first words arrived, for the timing note in the log. */
    private var firstWordsAt = 0L

    private val readerEcho = ReaderEcho()

    override fun readOut(text: String) {
        readerEcho.readOut(text, android.os.SystemClock.elapsedRealtime())
    }

    private var recentSpeech: String? = null
    private var recentUntil = 0L
    /** What Jarvis is saying right now, or null when it is quiet. */
    override var speaking: String? = null
        set(value) {
            if (field != null && field != value) {
                recentSpeech = field
                recentUntil = android.os.SystemClock.elapsedRealtime() + 1200L
            }
            field = value
        }

    /** Ignores Jarvis's own voice. Other words while it speaks stop the voice, and are heard. */
    private fun ownVoice(text: String, others: List<String> = emptyList()): Boolean {
        val at = android.os.SystemClock.elapsedRealtime()
        // Recognition results can arrive after TextToSpeech has already finished.
        val recent = recentSpeech.takeIf { at < recentUntil }
        val now = speaking
        val own = com.kasthuri.jarvis.agent.Echo.anyVersion(text, others) { t ->
            readerEcho.isEcho(t, at) ||
                (recent != null && com.kasthuri.jarvis.agent.Echo.isDelayedEcho(t, recent)) ||
                (now != null && com.kasthuri.jarvis.agent.Echo.isEcho(t, now))
        }
        if (own) return true
        if (now == null) return false
        speaking = null
        onBargeIn()
        return false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var generation = 0L
    private var restartTask: Runnable? = null
    private var unreadRounds = 0
    private var nativeInput: NativeEchoInput? = null
    private var fallback = false
    private val watchdog = Runnable {
        if (running && nativeInput != null) fallbackToMic("recognizer response timed out")
    }

    private fun prepareInput(intent: Intent) {
        if (fallback) return
        if (android.os.Build.VERSION.SDK_INT < 33) {
            fallback = true
            onNote("Standard microphone: native echo input requires Android 13")
            return
        }
        try {
            val input = nativeInput ?: NativeEchoInput.open(
                onFailure = { reason ->
                    handler.post { if (running && nativeInput != null) fallbackToMic(reason) }
                },
                onRead = {
                    handler.post {
                        if (running && nativeInput != null) onNote("Native AEC enabled: recognizer reading processed audio")
                    }
                },
            ).also {
                nativeInput = it
                onNote("Native AEC enabled: checking recognizer input")
            }
            input.attach(intent)
            renewWatchdog()
        } catch (e: Exception) {
            useStandardInput(e.message ?: "cannot set up echo filter")
            intent.removeExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE)
            intent.removeExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT)
            intent.removeExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING)
            intent.removeExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE)
        }
    }

    private fun renewWatchdog() {
        if (nativeInput == null) return
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, 30_000)
    }

    private fun useStandardInput(reason: String) {
        fallback = true
        handler.removeCallbacks(watchdog)
        nativeInput?.close()
        nativeInput = null
        onNote("Standard microphone: $reason")
    }

    private fun fallbackToMic(reason: String) {
        generation++
        useStandardInput(reason)
        recognizer?.cancel()
        onSpeechEnd()
        lastPartial = ""
        if (heardInSentence) deliver("", emptyList(), "the microphone changed")
        heardInSentence = false
        restart(250, recreate = true)
    }

    private fun finishInput() {
        handler.removeCallbacks(watchdog)
        nativeInput?.detach()
    }

    // Some providers ignore EXTRA_AUDIO_SOURCE and finish before the pipe stall timeout.
    private fun unreadInput(): Boolean {
        val input = nativeInput ?: return false
        unreadRounds = if (input.consumed) 0 else unreadRounds + 1
        if (unreadRounds < 2) return false
        fallbackToMic("recognizer ignored supplied audio")
        return true
    }

    private var heardInSentence = false
    private var lastVoiceAt = 0L
    private var mode = ListenMode.Mode.ONLINE
    private var offlineSince = 0L
    /** False once the offline recognizer turned out to lack the language. */
    private var offlineUsable = true
    /** Which of the setting's offline packs is being tried. */
    private var offlinePick = 0
    /** In Auto, the language heard last: English to start with. */
    private var autoLanguage = SpeechLanguage.listenAs(language)
    /** The last words heard in this sentence, to notice when the speaker has gone quiet. */
    private var lastPartial = ""

    /** The language to ask for right now. */
    private fun currentLanguage(): String = when {
        mode == ListenMode.Mode.OFFLINE -> SpeechLanguage.offlineChoices(language, autoLanguage).getOrElse(offlinePick) { "" }
        language == SpeechLanguage.AUTO -> autoLanguage
        else -> SpeechLanguage.listenAs(language)
    }

    /** In Auto, listen in the language the last sentence was in. */
    private fun followLanguage(text: String) {
        if (language != SpeechLanguage.AUTO) return
        val next = LanguageGuess.next(autoLanguage, text) ?: return
        autoLanguage = next
        offlinePick = 0
        onNote(if (next == SpeechLanguage.TELUGU) "Heard Telugu, listening in Telugu" else "Heard English, listening in English")
    }

    private fun hasInternet(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Some recognizers keep a sentence open through long pauses. When the words stop changing
     * for a while, ask for the result instead of waiting.
     */
    private val endSentence = Runnable {
        if (running && lastPartial.isNotEmpty()) {
            try {
                recognizer?.stopListening()
                handler.postDelayed(noAnswer, PhoneSentence.ANSWER_WAIT_MS)
            } catch (e: Exception) {
                restart(RESTART_MS, recreate = true)
            }
        }
    }

    /**
     * The recognizer was asked to finish and never answered: the sentence is over, so it goes
     * on with the words already heard, and the recognizer starts fresh for the next one.
     */
    private val noAnswer = Runnable {
        if (!running || !heardInSentence) return@Runnable
        generation++
        recognizer?.cancel()
        finishInput()
        onSpeechEnd()
        lastPartial = ""
        if (speaking == null) deliver("", emptyList(), "the recognizer didn't answer")
        heardInSentence = false
        restart(RESTART_MS, recreate = true)
    }

    /**
     * Hands a finished sentence on: the recognizer's own words, or the words it already showed
     * when it gave fewer or none. [how] says why the sentence ended, for the log.
     */
    private fun deliver(result: String, others: List<String>, how: String) {
        handler.removeCallbacks(noAnswer)
        val text = sentence.finalText(result)
        val started = firstWordsAt
        sentence.clear()
        firstWordsAt = 0L
        if (text.isEmpty()) {
            onFinal("", emptyList())
            return
        }
        if (text != result.trim()) onNote("Phone recognizer: kept the words it showed, \u201C$text\u201D ($how)")
        if (started > 0) {
            val ms = android.os.SystemClock.elapsedRealtime() - started
            onNote("Phone recognizer: sentence took ${"%.1f".format(ms / 1000.0)}s from first words ($how)")
        }
        onFinal(text, others)
    }

    private fun offlineAvailable(): Boolean =
        offlineUsable && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private fun switchTo(next: ListenMode.Mode) {
        if (next == mode) return
        mode = next
        if (next == ListenMode.Mode.OFFLINE) {
            offlineSince = android.os.SystemClock.elapsedRealtime()
            onNote("No internet, so I'm listening with the phone's offline recognizer")
        } else {
            onNote("Listening online again")
        }
    }

    override fun start() {
        if (running) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onProblem("No speech recognizer is available on this phone")
            return
        }
        running = true
        create()
        listen()
    }

    override fun stop() {
        running = false
        generation++
        nativeInput?.close()
        nativeInput = null
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
    }

    private fun create() {
        generation++
        recognizer?.destroy()
        val offline = mode == ListenMode.Mode.OFFLINE && offlineAvailable() &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        recognizer = (if (offline) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context))
            .also { it.setRecognitionListener(listener(generation)) }
    }

    private fun listen() {
        if (!running || muted) return
        if (ListenMode.retryOnline(mode, offlineSince, android.os.SystemClock.elapsedRealtime())) {
            switchTo(ListenMode.Mode.ONLINE)
            create()
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            if (bias.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(bias))
            }
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
            val lang = currentLanguage()
            if (lang.isNotBlank()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        }
        heardInSentence = false
        lastPartial = ""
        sentence.clear()
        firstWordsAt = 0L
        prepareInput(intent)
        try {
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            if (nativeInput != null) fallbackToMic("recognizer rejected audio input")
            else restart(600, recreate = true)
        }
    }

    private fun restart(delayMs: Long, recreate: Boolean) {
        if (!running) return
        finishInput()
        handler.removeCallbacks(endSentence)
        handler.removeCallbacks(noAnswer)
        restartTask?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            if (!running) return@Runnable
            if (recreate) create()
            listen()
        }
        restartTask = task
        handler.postDelayed(task, delayMs)
    }

    private fun voice() {
        if (speaking != null) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastVoiceAt < VOICE_EVERY_MS) return
        lastVoiceAt = now
        onVoice()
    }

    private fun firstResult(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private fun listener(id: Long) = object : RecognitionListener {
        private fun current() = running && id == generation
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() { if (current()) voice() }

        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() { if (current()) onSpeechEnd() }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            if (!current()) return
            renewWatchdog()
            val text = firstResult(partialResults)
            if (text.isNotBlank() && !ownVoice(text)) {
                if (!heardInSentence) firstWordsAt = android.os.SystemClock.elapsedRealtime()
                heardInSentence = true
                onPartial(text)
                if (text != lastPartial) {
                    lastPartial = text
                    val gap = sentence.partial(text)
                    handler.removeCallbacks(endSentence)
                    handler.postDelayed(endSentence, gap)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            if (!current() || unreadInput()) return
            finishInput()
            handler.removeCallbacks(endSentence)
            handler.removeCallbacks(noAnswer)
            lastPartial = ""
            val guesses = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val text = if (guesses.size > 1) choose(guesses) else firstResult(results)
            val echo = text.isNotBlank() && ownVoice(text, guesses.map { it.trim() }.filter { it.isNotEmpty() && it != text })
            if (!echo && guesses.isNotEmpty() && text != guesses[0].trim()) onNote("Heard \u201C${guesses[0]}\u201D, took it as \u201C$text\u201D")
            if (echo) {
                if (text.isNotBlank()) onNote("Ignored while speaking: $text")
            } else if (text.isNotBlank() || heardInSentence) {
                val kept = sentence.finalText(text)
                deliver(text, guesses.map { it.trim() }.filter { it.isNotEmpty() && it != kept }.take(3), "the recognizer finished")
                followLanguage(kept)
            }
            onSpeechEnd()
            heardInSentence = false
            restart(RESTART_MS, recreate = false)
        }

        override fun onError(error: Int) {
            if (!current()) return
            if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                unreadInput()) return
            if (nativeInput != null && (error == SpeechRecognizer.ERROR_AUDIO ||
                    error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)) {
                fallbackToMic("speech recognizer error $error with external input")
                return
            }
            finishInput()
            onSpeechEnd()
            handler.removeCallbacks(endSentence)
            handler.removeCallbacks(noAnswer)
            lastPartial = ""
            if (heardInSentence && speaking == null) deliver("", emptyList(), "the recognizer ended with error $error")
            heardInSentence = false
            if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                onNote("Speech recognizer error $error, listening again")
            }
            if (ListenMode.packMissing(error) && mode == ListenMode.Mode.OFFLINE) {
                val choices = SpeechLanguage.offlineChoices(language, autoLanguage)
                if (offlinePick + 1 < choices.size) {
                    offlinePick++
                    onNote("No offline speech pack for that language, trying ${choices[offlinePick]}")
                    restart(RESTART_MS, recreate = true)
                    return
                }
                offlineUsable = false
                onNote("The phone has no offline speech pack for this language. Without internet I can't hear you")
            }
            ListenMode.afterError(mode, error, offlineAvailable(), hasInternet())?.let { next ->
                switchTo(next)
                restart(RESTART_MS, recreate = true)
                return
            }
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> restart(RESTART_MS, recreate = false)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> restart(400, recreate = true)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    onProblem("Microphone permission is missing")
                    stop()
                }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> {
                    onProblem("Speech recognition needs the network right now")
                    restart(1500, recreate = true)
                }
                else -> restart(500, recreate = true)
            }
        }
    }
}
