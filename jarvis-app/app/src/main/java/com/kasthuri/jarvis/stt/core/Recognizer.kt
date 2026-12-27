package com.kasthuri.jarvis.stt.core

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File

/** A speech model that turns one finished sentence of 16 kHz audio into text. */
interface Recognizer : Closeable {
    /**
     * The words, and how sure the model was: the average log-probability of what it chose
     * (0 is certain, more negative is less sure). The sureness helps tell which language was spoken.
     */
    class Heard(val text: String, val confidence: Float)

    fun recognize(audio: FloatArray): Heard

    fun transcribe(audio: FloatArray): String = recognize(audio).text
}

internal object Ort {
    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    fun session(file: File, threads: Int): OrtSession {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return env.createSession(file.absolutePath, options)
    }
}
