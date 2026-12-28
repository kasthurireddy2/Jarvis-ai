package com.kasthuri.jarvis.service

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.kasthuri.jarvis.agent.SpeechLanguage
import com.kasthuri.jarvis.agent.Telugu
import java.util.Locale

/**
 * Says Jarvis's answers and short progress notes out loud with the phone's own text to speech.
 * While it speaks, [onSpeaking] tells the listener to ignore what the microphone hears, so
 * Jarvis doesn't take its own voice for the user's.
 */
class Speaker(
    context: Context,
    private val language: String,
    /** What is being said now, or null once it has finished. */
    private val onSpeaking: (String?) -> Unit,
    /** Called once the voices are known: whether the phone can speak Telugu. */
    private val onVoices: (teluguVoice: Boolean) -> Unit = {},
    /** The sound has just stopped; [onSpeaking] with null follows once its echo is gone. */
    private val onEnded: () -> Unit = {},
) {
    private var english: Locale = Locale.getDefault()
    private var telugu: Locale? = null
    private var spokenIn: Locale? = null
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var pending: String? = null
    private var count = 0
    private var active = 0
    private var current = ""

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        main.post {
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                val wanted = Locale.forLanguageTag(SpeechLanguage.englishVoice(language))
                english = if (tts.isLanguageAvailable(wanted) >= TextToSpeech.LANG_AVAILABLE) wanted else Locale.getDefault()
                val te = Locale.forLanguageTag(SpeechLanguage.TELUGU)
                telugu = te.takeIf { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
                onVoices(telugu != null)
                tts.setSpeechRate(1.1f)
                pending?.let { say(it) }
            }
            pending = null
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                main.post {
                    active++
                    onSpeaking(current)
                }
            }

            override fun onDone(utteranceId: String?) = finished()

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished()

            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished()
        })
    }

    private fun finished() {
        main.post {
            if (active > 0 && --active == 0) {
                onEnded()
                // The microphone can still catch the end of the sound for a moment.
                main.postDelayed({ if (active == 0) onSpeaking(null) }, ECHO_TAIL_MS)
            }
        }
    }

    /** Speaks [text], replacing anything still being said. */
    fun say(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!ready) {
            pending = clean
            return
        }
        current = clean
        // Native script is read with that language voice when the phone has one.
        val tag = SpeechLanguage.scriptOf(clean, language)
        val native = tag?.let { Locale.forLanguageTag(it) }?.takeIf { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
        val locale = native ?: telugu?.takeIf { Telugu.has(clean) } ?: english
        if (locale != spokenIn) {
            tts.language = locale
            spokenIn = locale
        }
        tts.speak(clean, TextToSpeech.QUEUE_FLUSH, Bundle(), "sj-${count++}")
    }

    fun quiet() {
        if (ready) tts.stop()
    }

    fun shutdown() {
        main.removeCallbacksAndMessages(null)
        tts.stop()
        tts.shutdown()
        onSpeaking(null)
    }

    private companion object {
        const val ECHO_TAIL_MS = 350L
    }
}
