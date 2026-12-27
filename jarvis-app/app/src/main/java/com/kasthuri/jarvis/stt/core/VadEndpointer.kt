package com.kasthuri.jarvis.stt.core

/**
 * Finds sentences with a voice detector (Silero VAD) instead of loudness, using the usual
 * Silero rules: speech starts when the voice chance passes 0.5, and ends once it has stayed
 * under 0.35 for [endSilenceMs]. Feed it 20 ms frames; it gives the same events as [Endpointer].
 */
class VadEndpointer(
    private val vad: VoiceDetector,
    private val endSilenceMs: Int = 600,
    private val maxSentenceMs: Int = 10_000,
    private val minSpeechMs: Int = 250,
) : SentenceFinder {
    companion object {
        const val START = 0.5f
        const val STOP = 0.35f
        private const val PRE_ROLL_MS = 300
    }

    private val window = vad.window
    private val windowMs = window * 1000 / Endpointer.RATE
    private val pending = FloatArray(window)
    private var pendingCount = 0
    private var inSpeech = false
    private var quietMs = 0
    private var speechMs = 0
    private val preRoll = ArrayDeque<FloatArray>()
    private val sentence = ArrayList<FloatArray>()
    private var sentenceSamples = 0
    /** The voice chance of the last window, for the log and the test screen. */
    @Volatile var lastProbability = 0f
        private set

    override val speaking: Boolean get() = inSpeech

    @Synchronized
    override fun reset() {
        inSpeech = false
        quietMs = 0
        speechMs = 0
        pendingCount = 0
        sentenceSamples = 0
        preRoll.clear()
        sentence.clear()
        vad.reset()
    }

    @Synchronized
    override fun feed(frame: FloatArray): Endpointer.Event? {
        if (inSpeech) {
            sentence.add(frame)
            sentenceSamples += frame.size
        } else {
            preRoll.addLast(frame)
            while (preRoll.sumOf { it.size } > PRE_ROLL_MS * 16 + frame.size) preRoll.removeFirst()
        }
        var event: Endpointer.Event? = null
        var at = 0
        while (at < frame.size) {
            val n = minOf(window - pendingCount, frame.size - at)
            frame.copyInto(pending, pendingCount, at, at + n)
            pendingCount += n
            at += n
            if (pendingCount == window) {
                pendingCount = 0
                val e = judge(vad.probability(pending.copyOf()))
                if (e != null) event = e
            }
        }
        if (event == null && inSpeech && sentenceSamples / 16 >= maxSentenceMs) event = finish(cut = true)
        return event
    }

    private fun judge(p: Float): Endpointer.Event? {
        lastProbability = p
        if (!inSpeech) {
            if (p >= START) {
                inSpeech = true
                quietMs = 0
                speechMs = windowMs
                sentence.clear()
                sentence.addAll(preRoll)
                sentenceSamples = sentence.sumOf { it.size }
                preRoll.clear()
                return Endpointer.Event.VoiceStarted
            }
            return null
        }
        if (p < STOP) quietMs += windowMs else {
            quietMs = 0
            if (p >= START) speechMs += windowMs
        }
        return if (quietMs >= endSilenceMs) finish(cut = false) else null
    }

    private fun finish(cut: Boolean): Endpointer.Event {
        val enough = speechMs >= minSpeechMs
        // Keep 0.2 s of the quiet after the words; drop the rest.
        val dropSamples = if (cut) 0 else ((quietMs - 200).coerceAtLeast(0)) * 16
        val keep = (sentenceSamples - dropSamples).coerceAtLeast(1)
        val audio = FloatArray(keep)
        var at = 0
        for (f in sentence) {
            if (at >= keep) break
            val n = minOf(f.size, keep - at)
            f.copyInto(audio, at, 0, n)
            at += n
        }
        inSpeech = false
        quietMs = 0
        speechMs = 0
        sentence.clear()
        sentenceSamples = 0
        return if (enough) Endpointer.Event.Sentence(audio, cut) else Endpointer.Event.Dropped
    }

    @Synchronized
    override fun flush(): Endpointer.Event? = if (inSpeech) finish(cut = true) else null
}

/** Something that finds where sentences start and end in a stream of 20 ms frames. */
interface SentenceFinder {
    val speaking: Boolean
    fun feed(frame: FloatArray): Endpointer.Event?
    fun flush(): Endpointer.Event?
    fun reset()
}
