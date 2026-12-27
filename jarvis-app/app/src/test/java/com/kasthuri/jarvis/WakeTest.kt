package com.kasthuri.jarvis

import com.kasthuri.jarvis.stt.core.Endpointer
import com.kasthuri.jarvis.wake.NameInSpeech
import com.kasthuri.jarvis.wake.NameSpotter
import com.kasthuri.jarvis.wake.Path
import com.kasthuri.jarvis.wake.Sample
import com.kasthuri.jarvis.wake.SoundPrinter
import com.kasthuri.jarvis.wake.SoundPrints
import com.kasthuri.jarvis.wake.Sureness
import com.kasthuri.jarvis.wake.TaughtName
import com.kasthuri.jarvis.wake.Teacher
import com.kasthuri.jarvis.wake.WakeRules
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** Hearing the agent's name, with tones standing in for sounds: the real model isn't in the app or its tests. */
class WakeTest {
    /** Says which of the tones below it hears, as a print. Like the real model, it looks back: its print is of sound two steps old. */
    private class Tones : SoundPrinter {
        private val waiting = ArrayDeque<FloatArray>()
        override fun reset() = waiting.clear()
        override fun feed(audio: FloatArray): FloatArray? {
            waiting.addLast(print(audio))
            return if (waiting.size > 2) waiting.removeFirst() else null
        }

        private fun print(audio: FloatArray): FloatArray {
            val v = FloatArray(SoundPrinter.SIZE)
            v[SoundPrinter.SIZE - 1] = 0.05f
            for ((i, hz) in SOUNDS.withIndex()) {
                var a = 0.0
                var b = 0.0
                for (n in audio.indices) {
                    a += audio[n] * sin(2 * PI * hz * n / RATE)
                    b += audio[n] * kotlin.math.cos(2 * PI * hz * n / RATE)
                }
                v[i] = (kotlin.math.hypot(a, b) / audio.size).toFloat()
            }
            return SoundPrints.unit(v)
        }
    }

    private fun tone(which: Int, seconds: Double) = FloatArray((seconds * RATE).toInt()) { (0.4 * sin(2 * PI * SOUNDS[which] * it / RATE)).toFloat() }
    private fun quiet(seconds: Double) = FloatArray((seconds * RATE).toInt())
    private fun join(vararg parts: FloatArray) = parts.reduce { a, b -> a + b }

    private fun name(pace: Double = 1.0) = join(tone(0, 0.24 * pace), tone(1, 0.24 * pace), tone(2, 0.24 * pace))
    private val talk = join(tone(3, 0.3), tone(1, 0.2), tone(4, 0.4), tone(0, 0.2), tone(5, 0.3))

    private fun everyday() = Tones().let { p ->
        listOf(join(talk, talk).toList().chunked(SoundPrinter.STEP).filter { it.size == SoundPrinter.STEP }.mapNotNull { p.feed(it.toFloatArray()) })
    }

    private fun teach(): TaughtName {
        val teacher = Teacher(Tones(), everyday())
        val samples = ArrayList<Sample>()
        for (pace in listOf(1.0, 1.1, 0.95)) {
            val heard = teacher.hear(join(quiet(0.2), name(pace), quiet(0.2)), samples)
            assertTrue("$heard", heard is Teacher.Result.Good)
            samples.add((heard as Teacher.Result.Good).sample)
        }
        return TaughtName("Chintu", samples)
    }

    private class Heard(var called: Int = 0, var command: FloatArray? = null, var finished: Int = 0, var whole: FloatArray? = null, var endless: Boolean = false)

    private fun play(taught: TaughtName, sureness: Sureness, sound: FloatArray): Heard {
        val spotter = NameSpotter(Endpointer(endSilenceMs = NameSpotter.END_SILENCE_MS), Tones(), taught) { sureness }
        val out = Heard()
        val all = join(quiet(0.6), sound, quiet(1.0))
        for (at in 0..all.size - Endpointer.FRAME step Endpointer.FRAME) when (val e = spotter.feed(all.copyOfRange(at, at + Endpointer.FRAME))) {
            is NameSpotter.Event.Called -> out.called++
            is NameSpotter.Event.Finished -> {
                out.finished++
                out.command = e.command
                out.whole = e.whole
                out.endless = e.endless
            }
            null -> Unit
        }
        return out
    }

    @Test fun theTaughtNameIsHeardAtOtherSpeeds() {
        val taught = teach()
        for (pace in listOf(0.9, 1.0, 1.2)) {
            val heard = play(taught, Sureness.NORMAL, name(pace))
            assertEquals("pace $pace", 1, heard.called)
            assertEquals(1, heard.finished)
            assertNull("only the name was said", heard.command)
        }
    }

    @Test fun otherTalkDoesNotWakeIt() {
        val taught = teach()
        for (s in Sureness.entries) {
            assertEquals("$s", 0, play(taught, s, talk).called)
            // Easy is there for people it misses, and lets near-matches like this one through.
            if (s != Sureness.EASY) assertEquals("$s, the same sounds backwards", 0, play(taught, s, join(tone(2, 0.24), tone(1, 0.24), tone(0, 0.24))).called)
        }
    }

    @Test fun whatFollowsTheNameInOneBreathIsHandedOver() {
        val command = join(tone(4, 0.5), tone(3, 0.5), tone(5, 0.5))
        val heard = play(teach(), Sureness.NORMAL, join(name(), command))
        assertEquals(1, heard.called)
        val seconds = heard.command!!.size / RATE
        // The whole command, a moment before it, and the quiet that ended it.
        assertTrue("$seconds s", seconds in 1.5..2.6)
    }

    @Test fun theNameIsFoundInASentenceAlreadyRecorded() {
        val command = join(tone(4, 0.5), tone(3, 0.5), tone(5, 0.5))
        val ear = NameInSpeech(Tones(), teach())
        assertTrue("first", ear.heard(join(quiet(0.1), name(), command, quiet(0.6))))
        assertFalse("later on: talk always has something like it somewhere", ear.heard(join(quiet(0.3), command, name(), quiet(0.6))))
        assertFalse("not there", ear.heard(join(quiet(0.3), talk, command, quiet(0.6))))
    }

    /** Dec 25, 13:51:25: a reel talked on without a stop, and one sound in it came close enough. */
    @Test fun aNameInTheMiddleOfTalkIsNotACall() {
        val taught = teach()
        assertEquals("said in the middle", 0, play(taught, Sureness.NORMAL, join(talk, name(), talk)).called)
        // Talk that never stops is cut every ten seconds. What follows the cut isn't the start of anything.
        val finder = Cut(at = 100)
        val spotter = NameSpotter(finder, Tones(), taught) { Sureness.NORMAL }
        var called = 0
        val sound = join(quiet(0.6), tone(4, 1.4), name(), tone(4, 1.0))
        for (at in 0..sound.size - Endpointer.FRAME step Endpointer.FRAME) if (spotter.feed(sound.copyOfRange(at, at + Endpointer.FRAME)) is NameSpotter.Event.Called) called++
        assertEquals("right after a cut", 0, called)
        // The same name after a real pause is one.
        assertEquals(1, play(taught, Sureness.NORMAL, join(talk, quiet(0.8), name())).called)
    }

    /** Speaking from 0.6 s on, and cut once after [at] frames, as when talk is too long for one sentence. */
    private class Cut(private val at: Int) : com.kasthuri.jarvis.stt.core.SentenceFinder {
        private var n = 0
        override val speaking get() = n >= 30
        override fun reset() = Unit
        override fun flush(): Endpointer.Event? = null
        override fun feed(frame: FloatArray): Endpointer.Event? {
            n++
            return when (n) {
                30, at + 1 -> Endpointer.Event.VoiceStarted
                at -> Endpointer.Event.Sentence(frame, cut = true)
                else -> null
            }
        }
    }

    @Test fun theWholeCallIsHandedOverWithWhetherItEnded() {
        val command = join(tone(4, 0.5), tone(3, 0.5))
        val heard = play(teach(), Sureness.NORMAL, join(name(), command))
        assertTrue("the name is in it", heard.whole!!.size > heard.command!!.size + 0.4 * RATE)
        assertFalse(heard.endless)
    }

    @Test fun aMissedCallLeavesItsDistanceForTheLog() {
        val missed = ArrayList<Float>()
        val spotter = NameSpotter(Endpointer(endSilenceMs = NameSpotter.END_SILENCE_MS), Tones(), teach(), { missed.add(it) }) { Sureness.NORMAL }
        for (sound in listOf(talk, name())) {
            val all = join(quiet(0.6), sound, quiet(0.7))
            for (at in 0..all.size - Endpointer.FRAME step Endpointer.FRAME) spotter.feed(all.copyOfRange(at, at + Endpointer.FRAME))
        }
        assertEquals("the talk, not the call: $missed", 1, missed.size)
        assertTrue("$missed", missed[0] > Sureness.NORMAL.first)
    }

    @Test fun oneSampleAloneIsNotEnough() {
        val taught = teach()
        val far = Sample(listOf(SoundPrints.unit(FloatArray(SoundPrinter.SIZE) { if (it == 40) 1f else 0f })), 0.01f)
        val odd = TaughtName("Chintu", listOf(taught.samples[0], far, far))
        assertEquals(0, play(odd, Sureness.EASY, name()).called)
    }

    @Test fun teachingTurnsAwayWhatCannotBeLearned() {
        val teacher = Teacher(Tones(), everyday())
        fun why(audio: FloatArray, soFar: List<Sample> = emptyList()) = (teacher.hear(audio, soFar) as? Teacher.Result.Again)?.why
        assertNotNull(why(quiet(1.0)))
        assertNotNull(why(join(quiet(0.2), tone(0, 0.1), quiet(0.2))))
        assertNotNull(why(join(quiet(0.2), talk, talk, quiet(0.2))))
        assertNotNull("a different word", why(join(quiet(0.2), tone(5, 0.3), tone(4, 0.4), quiet(0.2)), teach().samples))
    }

    @Test fun theNameSurvivesSaving() {
        val taught = teach()
        val back = TaughtName.fromBytes(TaughtName("చింటు", taught.samples).toBytes())!!
        assertEquals("చింటు", back.name)
        assertEquals(taught.samples.size, back.samples.size)
        assertArrayEquals(taught.samples[1].prints[2], back.samples[1].prints[2], 0f)
        assertEquals(taught.samples[2].ordinary, back.samples[2].ordinary, 0f)
        assertNull(TaughtName.fromBytes(byteArrayOf(1, 2, 3)))
    }

    @Test fun aMatchKnowsWhereItBegan() {
        val taught = teach()
        val path = Path(taught.samples[0])
        val other = SoundPrints.unit(FloatArray(SoundPrinter.SIZE) { if (it == 50) 1f else 0f })
        repeat(7) { path.add(other) }
        var last = 0f
        taught.samples[0].prints.forEach { last = path.add(it) }
        assertEquals(0f, last, 0.001f)
        assertEquals(7, path.began)
    }

    @Test fun everydaySpeechInTheAppCanBeRead() {
        val file = listOf(File("src/main/assets/everyday-speech.bin"), File("app/src/main/assets/everyday-speech.bin")).first { it.exists() }
        val clips = file.inputStream().use(Teacher::ordinary)
        assertEquals(20, clips.size)
        assertTrue(clips.all { it.size > 10 && it.all { p -> p.size == SoundPrinter.SIZE } })
    }

    private val fine = WakeRules(
        on = true, ready = true, micAllowed = true, turningOff = false, inSession = false,
        screenOn = true, locked = false, inCall = false, micTaken = false, beingTaught = false,
    )

    @Test fun itListensOnlyWhenEveryRuleHolds() {
        assertTrue(fine.listen)
        for (one in listOf(
            fine.copy(on = false), fine.copy(ready = false), fine.copy(micAllowed = false), fine.copy(turningOff = true),
            fine.copy(inSession = true), fine.copy(screenOn = false), fine.copy(locked = true), fine.copy(inCall = true),
            fine.copy(micTaken = true), fine.copy(beingTaught = true),
        )) assertFalse("$one", one.listen)
    }

    @Test fun aPaymentAppEndsItLikeEverythingElse() {
        assertFalse(fine.copy(turningOff = true).standingBy)
        assertFalse(fine.copy(turningOff = true).listen)
    }

    private companion object {
        const val RATE = 16_000.0
        val SOUNDS = listOf(300.0, 700.0, 1200.0, 1900.0, 2700.0, 3600.0)
    }
}
