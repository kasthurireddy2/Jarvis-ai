package com.kasthuri.jarvis.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import com.kasthuri.jarvis.stt.core.Ort
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.sqrt

/** Turns sound into a row of numbers for every [STEP] samples: alike sounds give alike rows, in any language. */
interface SoundPrinter {
    /** Forgets what came before. */
    fun reset()

    /** The next [STEP] samples. Null until there is enough sound to say anything about. */
    fun feed(audio: FloatArray): FloatArray?

    companion object {
        /** 80 ms at 16 kHz. */
        const val STEP = 1280
        const val STEP_S = 0.08
        /** Each print looks at this much sound, up to its own moment. */
        const val SPAN_S = 0.76
        const val SIZE = 96
    }
}

/**
 * Google's speech embedding model (Apache 2.0) with its spectrogram, as packed by openWakeWord:
 * 2.4 MB in all. It runs only while someone is speaking.
 */
class SoundPrints(spectrogram: File, embedding: File) : SoundPrinter, Closeable {
    private fun open(file: File): OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        Ort.env.createSession(file.absolutePath, options)
    }

    private val mel = open(spectrogram)
    private val embed = open(embedding)
    private val melIn = mel.inputNames.first()
    private val embedIn = embed.inputNames.first()
    /** The last samples of the step before, which the spectrogram's windows reach back into. */
    private val before = FloatArray(BACK)
    private val lines = FloatArray(LINES * BANDS)
    private var have = 0

    override fun reset() {
        before.fill(0f)
        have = 0
    }

    override fun feed(audio: FloatArray): FloatArray? {
        require(audio.size == SoundPrinter.STEP)
        // The model was made for 16-bit sample values.
        val x = FloatArray(BACK + audio.size)
        before.copyInto(x)
        for (i in audio.indices) x[BACK + i] = audio[i] * 32767f
        x.copyInto(before, 0, x.size - BACK)
        val fresh = run(mel, melIn, x, longArrayOf(1, x.size.toLong()))
        val n = fresh.size / BANDS
        val keep = LINES - n
        lines.copyInto(lines, 0, n * BANDS)
        for (i in fresh.indices) lines[keep * BANDS + i] = fresh[i] / 10f + 2f
        have = minOf(have + n, LINES)
        if (have < LINES) return null
        return unit(run(embed, embedIn, lines, longArrayOf(1, LINES.toLong(), BANDS.toLong(), 1)))
    }

    private fun run(session: OrtSession, input: String, data: FloatArray, shape: LongArray): FloatArray =
        OnnxTensor.createTensor(Ort.env, FloatBuffer.wrap(data), shape).use { tensor ->
            session.run(mapOf(input to tensor)).use { out ->
                val buffer = (out.get(0) as OnnxTensor).floatBuffer
                FloatArray(buffer.remaining()).also { buffer.get(it) }
            }
        }

    override fun close() {
        mel.close()
        embed.close()
    }

    companion object {
        private const val BACK = 480
        private const val BANDS = 32
        private const val LINES = 76

        /** The same direction with length 1, so two prints compare by their direction alone. */
        fun unit(v: FloatArray): FloatArray {
            var sum = 0f
            for (a in v) sum += a * a
            val length = sqrt(sum) + 1e-9f
            return FloatArray(v.size) { v[it] / length }
        }
    }
}
