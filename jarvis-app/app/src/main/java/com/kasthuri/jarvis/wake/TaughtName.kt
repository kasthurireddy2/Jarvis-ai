package com.kasthuri.jarvis.wake

import java.nio.ByteBuffer

/** One time the user said the name: its prints in order, and how close ordinary talk comes to it. */
class Sample(val prints: List<FloatArray>, val ordinary: Float) {
    /** How far [other] is from this sample, on this sample's own scale: 1 is as far as ordinary talk. */
    fun distanceTo(other: List<FloatArray>): Float {
        val path = Path(this)
        return (other.minOfOrNull { path.add(it) } ?: Float.MAX_VALUE)
    }
}

/**
 * Follows sound as it comes in and says how well it has just matched [sample], allowing for the
 * name being said faster or slower (dynamic time warping). The match may begin at any moment.
 */
class Path(private val sample: Sample) {
    private val cost = FloatArray(sample.prints.size) { FAR }
    /** For each part of the name, the moment the best match up to it began. */
    private val from = IntArray(sample.prints.size)
    private var at = -1
    /** The moment the match that [add] last measured began, counted in prints. */
    var began = 0
        private set

    fun reset() {
        cost.fill(FAR)
        at = -1
    }

    /** The next moment of sound. Returns the distance of the best match ending here. */
    fun add(print: FloatArray): Float {
        at++
        var before = cost[0]
        var beforeFrom = from[0]
        cost[0] = apart(sample.prints[0], print)
        from[0] = at
        for (i in 1 until cost.size) {
            val stay = cost[i]
            var best = stay
            var start = from[i]
            if (before < best) {
                best = before
                start = beforeFrom
            }
            if (cost[i - 1] < best) {
                best = cost[i - 1]
                start = from[i - 1]
            }
            before = stay
            beforeFrom = from[i]
            cost[i] = best + apart(sample.prints[i], print)
            from[i] = start
        }
        began = from.last()
        return cost.last() / cost.size / sample.ordinary
    }

    private companion object {
        const val FAR = 1e6f
        fun apart(a: FloatArray, b: FloatArray): Float {
            var dot = 0f
            for (i in a.indices) dot += a[i] * b[i]
            return 1f - dot
        }
    }
}

/** How sure the phone has to be: the first sample's distance, and the second one's that has to agree. */
enum class Sureness(val label: String, val first: Float, val second: Float) {
    STRICT("Strict", 0.65f, 1.0f),
    NORMAL("Normal", 0.75f, 1.0f),
    EASY("Easy", 0.85f, 1.1f);

    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: NORMAL
    }
}

/** The name as the user taught it: how it is written, and the sound of it. No recording is kept. */
class TaughtName(val name: String, val samples: List<Sample>) {
    fun toBytes(): ByteArray {
        val text = name.toByteArray(Charsets.UTF_8)
        val size = 8 + text.size + samples.sumOf { 8 + it.prints.size * SoundPrinter.SIZE * 4 }
        val out = ByteBuffer.allocate(size).putInt(text.size).put(text).putInt(samples.size)
        for (s in samples) {
            out.putFloat(s.ordinary).putInt(s.prints.size)
            s.prints.forEach { p -> p.forEach(out::putFloat) }
        }
        return out.array()
    }

    companion object {
        const val SAMPLES = 3

        fun fromBytes(bytes: ByteArray): TaughtName? = try {
            val b = ByteBuffer.wrap(bytes)
            val text = ByteArray(b.getInt()).also { b.get(it) }
            val samples = List(b.getInt()) {
                val ordinary = b.getFloat()
                Sample(List(b.getInt()) { FloatArray(SoundPrinter.SIZE) { b.getFloat() } }, ordinary)
            }
            TaughtName(String(text, Charsets.UTF_8), samples).takeIf { it.samples.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }
}
