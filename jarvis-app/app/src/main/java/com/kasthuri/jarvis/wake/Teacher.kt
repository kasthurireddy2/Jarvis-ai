package com.kasthuri.jarvis.wake

import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Learns the name from the user saying it. Each sample is measured against [ordinary], prints of
 * everyday speech, to find out how close talk that isn't the name can come. That makes the
 * cut-off fit the name itself: a short or common-sounding one gets a tighter one by itself.
 */
class Teacher(private val printer: SoundPrinter, private val ordinary: List<List<FloatArray>>) {
    sealed interface Result {
        class Good(val sample: Sample) : Result
        /** [why] is what the user reads. */
        class Again(val why: String) : Result
    }

    /** One time the name was said, with a little quiet around it. [soFar] are the samples kept before it. */
    fun hear(audio: FloatArray, soFar: List<Sample>): Result {
        val (begin, end) = spoken(audio) ?: return Result.Again("I didn't hear anything. Try once more")
        val seconds = (end - begin) / RATE
        if (seconds < MIN_S) return Result.Again("That was very short. Say the whole name")
        if (seconds > MAX_S) return Result.Again("Say only the name")
        val prints = prints(audio, begin / RATE, end / RATE)
        if (prints.size < 2) return Result.Again("I didn't catch that. Try once more")
        val first = Sample(prints, 1f)
        val far = ordinary.minOfOrNull { first.distanceTo(it) } ?: return Result.Again("Try once more")
        val sample = Sample(prints, max(far, 0.01f))
        if (soFar.isNotEmpty() && soFar.minOf { minOf(it.distanceTo(prints), sample.distanceTo(it.prints)) } > ALIKE) {
            return Result.Again("That sounded different. Say it the same way")
        }
        return Result.Good(sample)
    }

    /** The prints that end while the name is being said. */
    private fun prints(audio: FloatArray, begin: Double, end: Double): List<FloatArray> {
        printer.reset()
        val lead = RATE.toInt()
        val padded = FloatArray(lead + audio.size + (TAIL_S * RATE).toInt())
        audio.copyInto(padded, lead)
        val out = ArrayList<FloatArray>()
        var at = 0
        while (at + SoundPrinter.STEP <= padded.size) {
            val print = printer.feed(padded.copyOfRange(at, at + SoundPrinter.STEP))
            at += SoundPrinter.STEP
            val moment = (at - lead) / RATE
            if (print != null && moment >= begin + 0.25 && moment <= end + 0.15) out.add(print)
        }
        return out
    }

    /** Where the voice begins and ends in [audio], in samples, by loudness. */
    private fun spoken(audio: FloatArray): Pair<Int, Int>? {
        val frame = 320
        val loud = (0 until audio.size / frame).map { f ->
            var sum = 0.0
            for (i in f * frame until (f + 1) * frame) sum += audio[i] * audio[i]
            sqrt(sum / frame)
        }
        if (loud.isEmpty()) return null
        val line = max(loud.max() * 0.08, loud.sorted()[loud.size / 5] * 2)
        val first = loud.indexOfFirst { it > line }
        if (first < 0 || loud.max() < QUIETEST) return null
        return first * frame to (loud.indexOfLast { it > line } + 1) * frame
    }

    companion object {
        private const val RATE = 16_000.0
        private const val TAIL_S = 0.25
        private const val MIN_S = 0.25
        private const val MAX_S = 2.0
        private const val QUIETEST = 0.002
        /** Samples of one name are nearer to each other than this; ordinary talk is at 1. */
        private const val ALIKE = 1.0f

        /** Reads the prints of everyday speech that come with the app: per clip a count, then one byte for each number. */
        fun ordinary(input: InputStream): List<List<FloatArray>> {
            val b = ByteBuffer.wrap(input.readBytes())
            return List(b.getInt()) {
                List(b.getShort().toInt()) { SoundPrints.unit(FloatArray(SoundPrinter.SIZE) { b.get().toFloat() }) }
            }
        }
    }
}
