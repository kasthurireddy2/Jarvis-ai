package com.kasthuri.jarvis.stt.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Tells, for each short piece of audio, how likely it is that someone is speaking (0 to 1). */
interface VoiceDetector {
    /** Samples per call. */
    val window: Int
    fun probability(samples: FloatArray): Float
    fun reset()
}

/**
 * Silero VAD (MIT), a 2 MB neural voice detector used by many speech apps: it tells speech from
 * fans, traffic, music and clicks far better than loudness. Takes 512-sample (32 ms) windows of
 * 16 kHz audio, each with the 64 samples before it, and carries its state between calls.
 */
class SileroVad(file: File) : VoiceDetector, Closeable {
    private val session: OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        Ort.env.createSession(file.absolutePath, options)
    }
    override val window = 512
    private val contextSize = 64
    private var context = FloatArray(contextSize)
    private var state = FloatArray(2 * 128)

    private val inputName = session.inputNames.first { it == "input" || it.startsWith("input") }
    private val stateName = session.inputNames.firstOrNull { it.startsWith("state") || it == "h" }
    private val rateName = session.inputNames.firstOrNull { it == "sr" }

    override fun reset() {
        context = FloatArray(contextSize)
        state = FloatArray(2 * 128)
    }

    @Synchronized
    override fun probability(samples: FloatArray): Float {
        require(samples.size == window)
        val x = FloatArray(contextSize + window)
        context.copyInto(x)
        samples.copyInto(x, contextSize)
        val env = Ort.env
        val opened = ArrayList<AutoCloseable>()
        try {
            val inputs = HashMap<String, OnnxTensor>()
            inputs[inputName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, x.size.toLong())).also { opened.add(it) }
            if (stateName != null) {
                inputs[stateName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2, 1, 128)).also { opened.add(it) }
            }
            if (rateName != null) {
                inputs[rateName] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(16_000)), longArrayOf()).also { opened.add(it) }
            }
            session.run(inputs).use { out ->
                val p = (out.get(0) as OnnxTensor).floatBuffer.get(0)
                if (stateName != null && out.size() > 1) {
                    val next = FloatArray(2 * 128)
                    (out.get(1) as OnnxTensor).floatBuffer.get(next)
                    state = next
                }
                context = x.copyOfRange(x.size - contextSize, x.size)
                return p
            }
        } finally {
            opened.forEach { runCatching { it.close() } }
        }
    }

    override fun close() = session.close()
}
