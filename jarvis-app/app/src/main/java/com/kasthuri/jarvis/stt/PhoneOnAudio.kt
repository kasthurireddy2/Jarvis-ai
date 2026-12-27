package com.kasthuri.jarvis.stt

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Gives a recording to the phone's own speech recognizer, so it hears exactly the same audio as
 * the models. Needs Android 13 and a recognizer that accepts supplied audio (Google's does).
 * Main thread only.
 */
class PhoneOnAudio(private val context: Context) {

    class Outcome(val text: String, val msAfterAudio: Long, val problem: String? = null)

    /**
     * [realTime] feeds the recording at speaking speed, for fair timing on the test screen; during
     * a session it goes four times faster, so the answer comes soon after the sentence ends.
     */
    fun run(audio: FloatArray, language: String, realTime: Boolean = true, timeoutMs: Long = 20_000, done: (Outcome) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) {
            done(Outcome("", 0, "needs Android 13 to take a recording"))
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            done(Outcome("", 0, "no speech recognizer on this phone"))
            return
        }
        val main = Handler(Looper.getMainLooper())
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        val ends = ParcelFileDescriptor.createPipe()
        var finished = false
        val audioEndedAt = java.util.concurrent.atomic.AtomicLong(0L)
        fun finish(outcome: Outcome) {
            if (finished) return
            finished = true
            main.removeCallbacksAndMessages(TIMEOUT)
            runCatching { recognizer.destroy() }
            runCatching { ends[0].close() }
            done(outcome)
        }
        main.postAtTime({ finish(Outcome("", 0, "no answer in ${timeoutMs / 1000} seconds")) }, TIMEOUT, SystemClock.uptimeMillis() + timeoutMs)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                val ended = audioEndedAt.get()
                val after = if (ended == 0L) 0 else SystemClock.elapsedRealtime() - ended
                finish(Outcome(text, after.coerceAtLeast(0)))
            }
            override fun onError(error: Int) {
                val why = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "heard nothing it could match"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "heard no speech"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "needs the internet"
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "doesn't have this language"
                    else -> "error $error"
                }
                finish(Outcome("", 0, why))
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, ends[0])
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
        }
        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            finish(Outcome("", 0, "recognizer refused the recording"))
            return
        }
        // Quiet after the words lets the recognizer notice the sentence ended.
        val quiet = if (realTime) 16_000 else 9_600
        val pcm = ByteBuffer.allocate((audio.size + quiet) * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in audio) pcm.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        Thread({
            try {
                FileOutputStream(ends[1].fileDescriptor).use { out ->
                    val bytes = pcm.array()
                    // Feed in real time, as a microphone would, so the result timing is fair.
                    var at = 0
                    val chunk = 640
                    var next = SystemClock.elapsedRealtime()
                    while (at < bytes.size) {
                        val n = minOf(chunk, bytes.size - at)
                        out.write(bytes, at, n)
                        at += n
                        if (at >= audio.size * 2) audioEndedAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                        next += if (realTime) 20 else 5
                        val wait = next - SystemClock.elapsedRealtime()
                        if (wait > 0) Thread.sleep(wait)
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { ends[1].close() }
            }
        }, "Jarvis-phone-feed").start()
    }

    private companion object {
        val TIMEOUT = Any()
    }
}
