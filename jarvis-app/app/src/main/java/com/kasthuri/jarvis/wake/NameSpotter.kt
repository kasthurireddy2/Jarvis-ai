package com.kasthuri.jarvis.wake

import com.kasthuri.jarvis.stt.core.Endpointer
import com.kasthuri.jarvis.stt.core.SentenceFinder

/**
 * Listens for the taught name in 20 ms pieces of sound, and for what is said after it in the same
 * breath ("Chintu, open YouTube"). Everything stays in memory and is forgotten within seconds.
 *
 * Two checks have to pass before it answers: the sound is close enough to one of the taught
 * samples, and a second sample agrees. And it has to stand where a call stands: first, after a moment
 * of quiet. Hours of talk always hold a sound that comes near a short name, and a video or a TV
 * talks on without a stop, so a match in the middle of talk is never a call.
 */
class NameSpotter(
    private val finder: SentenceFinder,
    private val printer: SoundPrinter,
    private val taught: TaughtName,
    /** Someone stopped speaking without the name being recognised: how close the nearest moment came. */
    private val onMissed: (Float) -> Unit = {},
    private val sureness: () -> Sureness,
) {
    sealed interface Event {
        /** The name was called. [closeness] is for the log: the best sample's distance and the next one's. */
        class Called(val closeness: Pair<Float, Float>) : Event
        /** The user has finished speaking. */
        class Finished(
            /** What came after the name; null when nothing did. */
            val command: FloatArray?,
            /** The name and what came after it, as it was said. */
            val whole: FloatArray,
            /** They hadn't finished: the talk went on and on. */
            val endless: Boolean,
        ) : Event
    }

    private val paths = taught.samples.map { Path(it) }
    /** Each sample's best distance in the last moments, newest last. */
    private val recent = paths.map { ArrayDeque<Float>() }
    private val lead = ArrayDeque<FloatArray>()
    private var step = FloatArray(SoundPrinter.STEP)
    private var filled = 0
    private var called = false
    /** The sample that recognised the name, its best distance, and how long to go on looking for the name's end. */
    private var by = 0
    private var closest = 0f
    private var settling = 0
    private var closeness = 0f to 0f
    /** The call has been handed on. */
    private var told = false
    /** The end of a call that was told only a moment ago. */
    private var over: Event? = null
    private val after = ArrayList<FloatArray>()
    /** The nearest anything in this voice came to the name, for [onMissed]. */
    private var nearest = Float.MAX_VALUE
    /** Quiet since the last voice, in frames. A voice that was only cut off leaves none. */
    private var quiet = 0
    /** This voice began after quiet, so a name at its start can be a call. */
    private var fresh = false
    /** This voice from its beginning, for as long as its start is still being looked at. */
    private val whole = ArrayList<FloatArray>()

    fun reset() {
        quiet = 0
        fresh = false
        over = null
        whole.clear()
        finder.reset()
        lead.clear()
        forget()
    }

    private fun forget() {
        printer.reset()
        paths.forEach { it.reset() }
        recent.forEach { it.clear() }
        filled = 0
        called = false
        nearest = Float.MAX_VALUE
        after.clear()
    }

    fun feed(frame: FloatArray): Event? {
        val event = finder.feed(frame)
        over?.let {
            over = null
            return it
        }
        if (event == Endpointer.Event.VoiceStarted) {
            fresh = quiet >= FRESH_FRAMES
            quiet = 0
            forget()
            whole.clear()
            if (!fresh) {
                lead.clear()
                return null
            }
            whole.addAll(lead.takeLast(WHOLE_LEAD_FRAMES))
            whole.add(frame)
            // The sound just before the voice, so the first print already has something to look at.
            var hit: Event? = null
            for (f in lead) take(f)?.let { hit = it }
            lead.clear()
            return take(frame) ?: hit
        }
        val ended = event != null
        if (finder.speaking) quiet = 0 else quiet = if (ended) { if (event.wasCut) 0 else FRESH_FRAMES } else quiet + 1
        if (called) {
            whole.add(frame)
            val told = take(frame)
            if (!ended && finder.speaking) return told
            if (this.told) return finish(event.wasCut)
            // The voice ended while the closest moment was still being looked for: the call first, then its end.
            val call = Event.Called(closeness)
            over = finish(event.wasCut)
            return call
        }
        if (finder.speaking) {
            // Past its start a voice can't become a call any more, and nothing more is worked out about it.
            if (whole.isEmpty()) return null
            whole.add(frame)
            if (whole.size > WHOLE_FRAMES) {
                whole.clear()
                return null
            }
            return take(frame)
        }
        whole.clear()
        if (nearest != Float.MAX_VALUE) {
            onMissed(nearest)
            nearest = Float.MAX_VALUE
        }
        lead.addLast(frame)
        while (lead.size > LEAD_FRAMES) lead.removeFirst()
        return null
    }

    private val Endpointer.Event?.wasCut get() = (this as? Endpointer.Event.Sentence)?.cut == true

    /** Collects sound into steps, and looks for the name after each. */
    private fun take(frame: FloatArray): Event? {
        after.add(frame)
        // The last moment may already hold the first sound of the command.
        while (!called && after.size > MARGIN_FRAMES) after.removeAt(0)
        if (called && settling == 0) return null
        var at = 0
        var hit: Event? = null
        while (at < frame.size) {
            val n = minOf(step.size - filled, frame.size - at)
            frame.copyInto(step, filled, at, at + n)
            filled += n
            at += n
            if (filled == step.size) {
                filled = 0
                val print = printer.feed(step) ?: continue
                hit = (if (called) settle(print) else look(print)) ?: hit
                if (called && settling == 0) return hit
            }
        }
        return hit
    }

    /** The sample nearest to what is being said, its distance and the next one's. */
    private fun measure(print: FloatArray): Triple<Int, Float, Float> {
        paths.forEachIndexed { i, path ->
            recent[i].addLast(path.add(print))
            if (recent[i].size > AGREE_STEPS) recent[i].removeFirst()
        }
        val best = recent.map { it.min() }
        val order = best.indices.sortedBy { best[it] }
        val first = best[order[0]]
        return Triple(order[0], first, best.getOrElse(order.getOrElse(1) { 0 }) { first })
    }

    private fun look(print: FloatArray): Event? {
        val (sample, first, second) = measure(print)
        if (paths[sample].began > OPENING_STEPS) return null
        if (first < nearest) nearest = first
        val want = sureness()
        if (first >= want.first || second >= want.second) return null
        called = true
        by = sample
        closest = first
        closeness = first to second
        told = false
        settling = SETTLE_STEPS
        return tell()
    }

    /**
     * The name is often recognised just before its last sound: its end is where the match is closest, and
     * only there does it show how close that is.
     */
    private fun settle(print: FloatArray): Event? {
        settling--
        val (_, first, second) = measure(print)
        if (NameInSpeech.together(first, second) < NameInSpeech.together(closeness.first, closeness.second)) closeness = first to second
        val now = recent[by].last()
        if (now < closest) {
            closest = now
            while (after.size > MARGIN_FRAMES) after.removeAt(0)
        }
        return tell()
    }

    /** A clear call is told at once, a less clear one when no closer match can come any more. */
    private fun tell(): Event? {
        if (told || (settling > 0 && NameInSpeech.together(closeness.first, closeness.second) >= NameInSpeech.CLEAR)) return null
        told = true
        return Event.Called(closeness)
    }

    private fun finish(cut: Boolean): Event {
        val audio = join(after)
        val all = join(whole)
        whole.clear()
        val spokenFrames = after.size - MARGIN_FRAMES - QUIET_END_FRAMES
        forget()
        return Event.Finished(audio.takeIf { spokenFrames >= MIN_COMMAND_FRAMES }, all, cut)
    }

    private fun join(frames: List<FloatArray>): FloatArray {
        val out = FloatArray(frames.sumOf { it.size })
        var at = 0
        for (f in frames) {
            f.copyInto(out, at)
            at += f.size
        }
        return out
    }

    companion object {
        /** Quiet that ends the sentence, in ms; the finder is made with it. */
        const val END_SILENCE_MS = 600
        private const val FRAME_MS = 20
        /** 1.2 s of sound is kept from before a voice. */
        private const val LEAD_FRAMES = 60
        /** A match that begins this soon after the voice does is someone starting to speak: the lead, then half a second. */
        private const val OPENING_STEPS = 13
        /** Half a second of quiet before the voice makes its start the start of something. */
        private const val FRESH_FRAMES = 25
        /** 0.3 s of quiet stays in front of the name, as the speech models get it with any sentence. */
        private const val WHOLE_LEAD_FRAMES = 15
        /** A name that began at the start has been recognised after this, 3 s. */
        private const val WHOLE_FRAMES = 150
        /** Samples agree when their best moments are this close together. */
        private const val AGREE_STEPS = 5
        /** The name's end is looked for this much longer, 0.4 s. */
        private const val SETTLE_STEPS = 5
        private const val MARGIN_FRAMES = 8
        private const val QUIET_END_FRAMES = END_SILENCE_MS / FRAME_MS
        /** Less than 0.3 s after the name is a breath, not a command. */
        private const val MIN_COMMAND_FRAMES = 15
    }
}
