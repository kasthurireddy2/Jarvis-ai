package com.kasthuri.jarvis.wake

/**
 * Whether the taught name is in a sentence that was already recorded. The speech models write an
 * unusual name in a different way each time, so its sound is looked for too, next to what they wrote.
 */
class NameInSpeech(private val printer: SoundPrinter, private val taught: TaughtName) {

    fun heard(audio: FloatArray): Boolean = closeness(audio) < OPENING

    /**
     * How close the start of the sentence comes to the name; smaller is closer. Only its start: long talk
     * always has a sound somewhere that comes near a short name.
     */
    fun closeness(audio: FloatArray): Float {
        printer.reset()
        val paths = taught.samples.map { Path(it) }
        val recent = paths.map { ArrayDeque<Float>() }
        var opening = Float.MAX_VALUE
        var at = -LEAD
        val step = FloatArray(SoundPrinter.STEP)
        // Quiet before and after, as there was around the samples when they were taught.
        while (at < audio.size + TAIL) {
            for (i in step.indices) step[i] = audio.getOrElse(at + i) { 0f }
            at += step.size
            val print = printer.feed(step) ?: continue
            paths.forEachIndexed { i, path ->
                recent[i].addLast(path.add(print))
                if (recent[i].size > AGREE_STEPS) recent[i].removeFirst()
            }
            val best = recent.map { it.min() }
            val order = best.indices.sortedBy { best[it] }
            val first = best[order[0]]
            val close = together(first, best.getOrElse(order.getOrElse(1) { 0 }) { first })
            if (close < opening && paths[order[0]].began <= OPENING_STEPS) opening = close
        }
        return opening
    }

    companion object {
        const val OPENING = 0.8f
        /** Nearer than this, talk that isn't the name hardly ever comes, even to a short one. */
        const val CLEAR = 0.65f

        /** Two of the taught samples in one number. The nearest counts for more; the next has to come near as well. */
        fun together(first: Float, second: Float) = first * 0.7f + second * 0.3f

        private const val LEAD = 16_000
        private const val TAIL = 4_000
        private const val AGREE_STEPS = 5
        /** The lead, the recording's own quiet start, and a "hey". */
        private const val OPENING_STEPS = 16
    }
}
