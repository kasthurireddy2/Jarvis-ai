package com.kasthuri.jarvis.stt.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * AI4Bharat IndicConformer (one language) exported to ONNX with a CTC head: 80 log-mel bands in,
 * per-frame token scores out. Expects the pack's files in [dir]: model.int8.opt.onnx (+ .data),
 * vocab.txt, and optionally mel_filters.json and hanning_window.json.
 */
class ConformerCtc(dir: File, threads: Int = 4) : Recognizer {
    private val session: OrtSession = Ort.session(File(dir, MODEL), threads)
    private val text: TokenText = TokenText.fromLines(File(dir, "vocab.txt").readText())
    private val features: MelFeatures

    init {
        val filters = File(dir, "mel_filters.json").takeIf { it.exists() }?.let { MelFeatures.filtersFromJson(it.readText()) }
        val window = File(dir, "hanning_window.json").takeIf { it.exists() }?.let { MelFeatures.windowFromJson(it.readText()) }
        features = MelFeatures(filters ?: MelFeatures.slaneyFilters(16_000, 512, 80), window ?: MelFeatures.hann(400))
    }

    private val audioInput = session.inputNames.firstOrNull { it.contains("audio") } ?: session.inputNames.first()
    private val lengthInput = session.inputNames.firstOrNull { it != audioInput }

    override fun recognize(audio: FloatArray): Recognizer.Heard {
        if (audio.size < 1600) return Recognizer.Heard("", 0f)
        val mel = features.compute(audio)
        val bands = mel.size
        val frames = mel[0].size
        val flat = FloatArray(bands * frames)
        for (b in 0 until bands) mel[b].copyInto(flat, b * frames)
        val env = Ort.env
        OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), longArrayOf(1, bands.toLong(), frames.toLong())).use { signal ->
            val inputs = HashMap<String, OnnxTensor>()
            inputs[audioInput] = signal
            val length = lengthInput?.let { OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(frames.toLong())), longArrayOf(1)) }
            if (length != null) inputs[lengthInput!!] = length
            try {
                session.run(inputs).use { result ->
                    val out = result.get(0) as OnnxTensor
                    val shape = out.info.shape
                    val steps = shape[1].toInt()
                    val vocab = shape[2].toInt()
                    val scores = FloatArray(steps * vocab)
                    out.floatBuffer.get(scores)
                    return Recognizer.Heard(text.decode(Ctc.greedy(scores, steps, vocab)), Ctc.confidence(scores, steps, vocab))
                }
            } finally {
                length?.close()
            }
        }
    }

    override fun close() = session.close()

    companion object {
        const val MODEL = "model.int8.opt.onnx"
    }
}
