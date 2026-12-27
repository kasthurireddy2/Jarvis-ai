package com.kasthuri.jarvis.stt.core

import ai.onnxruntime.NodeInfo
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.ceil

/**
 * Moonshine (English) exported to ONNX as an encoder and a decoder: raw 16 kHz audio in, text
 * out, decoding one token at a time with a key/value cache. Works with both export layouts:
 * a merged decoder switched by "use_cache_branch", or a first-step decoder plus a
 * "decoder_with_past" one.
 */
class Moonshine(
    encoder: File,
    decoder: File,
    decoderWithPast: File?,
    tokenizer: File,
    threads: Int = 4,
) : Recognizer {
    private val encoderSession = Ort.session(encoder, threads)
    private val first = Ort.session(decoder, threads)
    private val later = decoderWithPast?.let { Ort.session(it, threads) }
    private val text = TokenText.fromTokenizerJson(tokenizer.readText())

    private val merged = first.inputNames.contains("use_cache_branch")

    /** Called with notes on the first decoding step, for checking a new export. */
    var debug: ((String) -> Unit)? = null

    /** The model's inputs and outputs, for checking a new export. */
    fun describe(): String = buildString {
        for ((name, s) in listOfNotNull("encoder" to encoderSession, "decoder" to first, later?.let { "decoder_with_past" to it })) {
            append(name).append(" in: ")
            append(s.inputInfo.entries.joinToString { "${it.key}${(it.value.info as? TensorInfo)?.shape?.contentToString()}" })
            append("\n  out: ")
            append(s.outputInfo.entries.joinToString { "${it.key}${(it.value.info as? TensorInfo)?.shape?.contentToString()}" })
            append('\n')
        }
    }

    override fun recognize(audio: FloatArray): Recognizer.Heard {
        if (audio.size < 1600) return Recognizer.Heard("", 0f)
        val padded = audio.copyOf(((audio.size + 79) / 80) * 80)
        val env = Ort.env
        val opened = ArrayList<AutoCloseable>()
        try {
            val input = OnnxTensor.createTensor(env, FloatBuffer.wrap(padded), longArrayOf(1, padded.size.toLong())).also { opened.add(it) }
            val encoderInputs = HashMap<String, OnnxTensor>()
            for (name in encoderSession.inputNames) {
                encoderInputs[name] = if (name.contains("mask")) ones(padded.size).also { opened.add(it) } else input
            }
            val encoded = encoderSession.run(encoderInputs).also { opened.add(it) }
            val hidden = encoded.get(0) as OnnxTensor
            val hiddenFrames = hidden.info.shape[1].toInt()

            val limit = maxOf(10, ceil(audio.size / 16_000.0 * TOKENS_PER_SECOND).toInt())
            val tokens = ArrayList<Int>()
            var logSum = 0.0
            var cache = HashMap<String, OnnxTensor>()
            var token = BOS
            for (step in 0 until limit) {
                val session = if (step == 0 || merged) first else later!!
                val feeds = HashMap<String, OnnxTensor>()
                for ((name, info) in session.inputInfo) {
                    feeds[name] = when {
                        name == "use_cache_branch" -> OnnxTensor.createTensor(env, booleanArrayOf(step > 0)).also { opened.add(it) }
                        name.contains("input_ids") -> OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(token.toLong())), longArrayOf(1, 1)).also { opened.add(it) }
                        name.contains("encoder_hidden_states") -> hidden
                        name.contains("attention_mask") -> ones(hiddenFrames).also { opened.add(it) }
                        name.startsWith("past") -> cache[name] ?: emptyCache(info).also { opened.add(it) }
                        else -> error("Unexpected decoder input $name")
                    }
                }
                val result = session.run(feeds)
                opened.add(result)
                val logits = result.get(0) as OnnxTensor
                val shape = logits.info.shape
                val vocab = shape[2].toInt()
                val all = logits.floatBuffer
                val base = (shape[1].toInt() - 1) * vocab
                var best = 0
                var bestScore = Float.NEGATIVE_INFINITY
                for (v in 0 until vocab) {
                    val s = all.get(base + v)
                    if (s > bestScore) {
                        bestScore = s
                        best = v
                    }
                }
                if (step < 2) debug?.let { note ->
                    val top = (0 until vocab).sortedByDescending { all.get(base + it) }.take(5)
                    note("step $step: outputs ${result.map { it.key }.take(4)}, logits ${shape.contentToString()}, hidden ${hidden.info.shape.contentToString()}, top ${top.map { "$it=${"%.2f".format(all.get(base + it))}" }}")
                }
                var expSum = 0.0
                for (v in 0 until vocab) expSum += kotlin.math.exp((all.get(base + v) - bestScore).toDouble())
                logSum += -kotlin.math.ln(expSum)
                val next = HashMap<String, OnnxTensor>()
                val inputsForLater = (if (merged) first else later ?: first).inputNames.filter { it.startsWith("past") }
                for (past in inputsForLater) {
                    val present = presentName(past, result)
                    val value = present?.let { result.get(it).orElse(null) as? OnnxTensor }
                    // Some exports return an empty tensor for a cache that didn't change (the encoder's).
                    val keepOld = value == null || value.info.shape.any { it == 0L }
                    next[past] = if (keepOld) cache[past] ?: value ?: continue else value!!
                }
                cache = next
                if (best == EOS) break
                tokens.add(best)
                token = best
            }
            return Recognizer.Heard(text.decode(tokens), (logSum / (tokens.size + 1)).toFloat())
        } finally {
            for (c in opened.asReversed()) runCatching { c.close() }
        }
    }

    /** The decoder output that holds the new value for cache input [past]. */
    private fun presentName(past: String, result: OrtSession.Result): String? {
        val names = result.map { it.key }.toSet()
        val candidates = listOf(
            past.replaceFirst("past_key_values", "present"),
            past.replaceFirst("past", "present"),
            past.replaceFirst("past", "present") + "_orig",
            past.removeSuffix("_orig").replaceFirst("past", "present"),
        )
        return candidates.firstOrNull { it in names }
    }

    private fun ones(n: Int): OnnxTensor =
        OnnxTensor.createTensor(Ort.env, LongBuffer.wrap(LongArray(n) { 1L }), longArrayOf(1, n.toLong()))

    /** A stand-in cache for the first step; the decoder ignores it then. */
    private fun emptyCache(info: NodeInfo): OnnxTensor {
        val tensor = info.info as TensorInfo
        val shape = tensor.shape.mapIndexed { i, d -> if (d > 0) d else if (i == 2) 1L else 1L }.toLongArray()
        val count = shape.fold(1L) { a, b -> a * b }.toInt()
        require(tensor.type == OnnxJavaType.FLOAT) { "Unexpected cache type ${tensor.type}" }
        return OnnxTensor.createTensor(Ort.env, FloatBuffer.allocate(count), shape)
    }

    override fun close() {
        encoderSession.close()
        first.close()
        later?.close()
    }

    @Suppress("unused")
    private fun OnnxValue.describe(): String = info.toString()

    companion object {
        const val BOS = 1
        const val EOS = 2
        /** Moonshine's own guide: about 6.5 tokens per second of speech at most. */
        const val TOKENS_PER_SECOND = 6.5
    }
}
