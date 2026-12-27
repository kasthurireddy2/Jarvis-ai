package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.AppMatch
import com.kasthuri.jarvis.agent.FastPath
import com.kasthuri.jarvis.stt.core.Ctc
import com.kasthuri.jarvis.stt.core.Endpointer
import com.kasthuri.jarvis.stt.core.Fft
import com.kasthuri.jarvis.stt.core.LanguagePick
import com.kasthuri.jarvis.stt.core.MelFeatures
import com.kasthuri.jarvis.stt.core.ModelCatalog
import com.kasthuri.jarvis.stt.core.TokenText
import com.kasthuri.jarvis.stt.core.Score
import com.kasthuri.jarvis.stt.core.VadEndpointer
import com.kasthuri.jarvis.stt.core.VoiceDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The on-device speech experiment: features, decoding, sentence finding and language choice. */
class SttCoreTest {

    @Test
    fun fftMatchesAPlainFourierSum() {
        val n = 64
        val signal = DoubleArray(n) { sin(2 * PI * 5 * it / n) + 0.3 * cos(2 * PI * 9 * it / n) + it * 0.01 }
        val re = signal.copyOf()
        val im = DoubleArray(n)
        Fft(n).transform(re, im)
        for (k in 0 until n) {
            var sr = 0.0
            var si = 0.0
            for (t in 0 until n) {
                sr += signal[t] * cos(-2 * PI * k * t / n)
                si += signal[t] * sin(-2 * PI * k * t / n)
            }
            assertEquals(sr, re[k], 1e-9)
            assertEquals(si, im[k], 1e-9)
        }
    }

    @Test
    fun slaneyFiltersLookLikeLibrosa() {
        val f = MelFeatures.slaneyFilters(16_000, 512, 80)
        assertEquals(80, f.size)
        assertEquals(257, f[0].size)
        // Each band is one triangle: it rises then falls, never negative.
        for (band in f) {
            assertTrue(band.all { it >= 0f })
            val peak = band.indices.maxBy { band[it] }
            for (i in 1..peak) assertTrue(band[i] >= band[i - 1] - 1e-9f)
            for (i in peak + 1 until band.size) assertTrue(band[i] <= band[i - 1] + 1e-9f)
        }
        // Slaney bands are linear below 1 kHz, so the low bands are equally wide.
        val low = f.take(10).map { b -> b.count { it > 0f } }
        assertTrue(low.max() - low.min() <= 2)
        // Higher bands are wider (log spacing above 1 kHz).
        assertTrue(f[79].count { it > 0f } > f[5].count { it > 0f })
    }

    @Test
    fun featuresAreNormalisedPerBand() {
        val audio = FloatArray(16_000) { (0.3 * sin(2 * PI * 440 * it / 16_000.0) + 0.05 * sin(2 * PI * 3000 * it / 16_000.0) * (it % 400) / 400).toFloat() }
        val mel = MelFeatures()
        val features = mel.compute(audio)
        assertEquals(80, features.size)
        assertEquals(101, features[0].size)
        for (row in features) {
            assertEquals(0.0, row.average(), 1e-3)
        }
    }

    @Test
    fun readsFiltersAndWindowFromJsonInEitherLayout() {
        val bandsFirst = "[" + (0 until 3).joinToString(",") { m -> "[" + (0 until 257).joinToString(",") { "${m}.5" } + "]" } + "]"
        val a = MelFeatures.filtersFromJson(bandsFirst)!!
        assertEquals(3, a.size)
        assertEquals(1.5f, a[1][100], 0f)
        val binsFirst = "{\"mel\": [" + (0 until 257).joinToString(",") { "[1, 2, 3e-1]" } + "]}"
        val b = MelFeatures.filtersFromJson(binsFirst)!!
        assertEquals(3, b.size)
        assertEquals(0.3f, b[2][256], 1e-6f)
        val window = MelFeatures.windowFromJson("[" + (0 until 400).joinToString(",") { "0.25" } + "]")
        assertEquals(400, window!!.size)
        assertNull(MelFeatures.filtersFromJson("{\"not\": \"numbers\"}"))
    }

    @Test
    fun ctcMergesRepeatsAndDropsBlanks() {
        val vocab = 4 // 3 is the blank
        val best = listOf(1, 1, 3, 1, 2, 2, 3, 3, 0)
        val scores = FloatArray(best.size * vocab) { -10f }
        best.forEachIndexed { t, v -> scores[t * vocab + v] = 0f }
        assertEquals(listOf(1, 1, 2, 0), Ctc.greedy(scores, best.size, vocab))
    }

    @Test
    fun tokensBecomeWordsAndBytes() {
        val text = TokenText(mapOf(1 to "<s>", 5 to "\u2581open", 6 to "\u2581You", 7 to "Tube", 8 to "<0xE0>", 9 to "<0xB0>", 10 to "<0x95>"), skip = setOf(1))
        assertEquals("open YouTube", text.decode(listOf(1, 5, 6, 7)))
        assertEquals("openక", text.decode(listOf(5, 8, 9, 10)))
        val lines = TokenText.fromLines("<unk>\n\u2581యూ\nట్యూబ్\n\u2581ఓపెన్\n")
        assertEquals("యూట్యూబ్ ఓపెన్", lines.decode(listOf(1, 2, 3)))
    }

    @Test
    fun readsATokenizerJson() {
        val json = """{"added_tokens":[{"id":0,"content":"<unk>","special":true},{"id":1,"content":"<s>","special": true}],
            |"model":{"type":"BPE","vocab":{"<unk>":0,"<s>":1,"\u2581hi":2,"\"q\"":3,"\u0041":4}}}""".trimMargin()
        val text = TokenText.fromTokenizerJson(json)
        assertEquals("hi\"q\"A", text.decode(listOf(0, 1, 2, 3, 4)))
    }

    private fun tone(ms: Int, level: Float) = FloatArray(16 * ms) { (level * sin(2 * PI * 300 * it / 16_000.0)).toFloat() }

    private fun frames(vararg parts: FloatArray): List<FloatArray> {
        val all = parts.reduce { a, b -> a + b }
        return (0 until all.size / Endpointer.FRAME).map { all.copyOfRange(it * Endpointer.FRAME, (it + 1) * Endpointer.FRAME) }
    }

    @Test
    fun endpointerFindsOneSentenceBetweenQuietParts() {
        val ep = Endpointer(endSilenceMs = 600)
        val events = frames(tone(1000, 0.001f), tone(1200, 0.3f), tone(400, 0.001f), tone(300, 0.3f), tone(1000, 0.001f))
            .mapNotNull { ep.feed(it) }
        assertEquals(Endpointer.Event.VoiceStarted, events[0])
        val sentence = events[1] as Endpointer.Event.Sentence
        // The short pause inside the sentence doesn't end it; the long one does.
        assertEquals(2, events.size)
        val seconds = sentence.audio.size / 16_000.0
        assertTrue("got $seconds s", seconds in 1.9..2.6)
    }

    private fun noise(ms: Int, level: Float): FloatArray {
        val r = java.util.Random(7)
        return FloatArray(16 * ms) { (r.nextGaussian() * level).toFloat() }
    }

    @Test
    fun endpointerEndsSentencesInANoisyRoom() {
        // A fan or traffic at about -40 dB the whole time, and a voice well above it.
        val ep = Endpointer()
        val speech = tone(1200, 0.3f).let { t -> FloatArray(t.size) { t[it] + noise(1200, 0.01f)[it] } }
        val events = frames(noise(1500, 0.01f), speech, noise(1500, 0.01f)).mapNotNull { ep.feed(it) }
        assertEquals(Endpointer.Event.VoiceStarted, events.first())
        val sentence = events.filterIsInstance<Endpointer.Event.Sentence>().single()
        assertTrue(sentence.audio.size / 16_000.0 < 2.5)
    }

    @Test
    fun endpointerIgnoresSteadyNoiseFromTheStart() {
        // The microphone opens in a noisy room: that noise is never a sentence.
        val ep = Endpointer()
        val events = frames(noise(5000, 0.02f)).mapNotNull { ep.feed(it) }
        assertTrue(events.none { it is Endpointer.Event.VoiceStarted })
    }

    @Test
    fun endpointerRecoversWhenTheRoomGetsLouder() {
        // A fan switches on: at worst one short false sentence, not an endless one.
        val ep = Endpointer()
        val events = frames(noise(1000, 0.0005f), noise(8000, 0.02f)).mapNotNull { ep.feed(it) }
        assertTrue(events.count { it == Endpointer.Event.VoiceStarted } <= 1)
        events.filterIsInstance<Endpointer.Event.Sentence>().forEach { assertTrue(it.audio.size / 16_000.0 < 4.0) }
    }

    @Test
    fun endpointerDropsAClick() {
        val ep = Endpointer()
        val events = frames(tone(600, 0.001f), tone(80, 0.5f), tone(1200, 0.001f)).mapNotNull { ep.feed(it) }
        assertEquals(listOf(Endpointer.Event.VoiceStarted, Endpointer.Event.Dropped), events)
    }

    @Test
    fun endpointerEndsAVeryLongSentence() {
        val ep = Endpointer(maxSentenceMs = 3000)
        val events = frames(tone(500, 0.001f), tone(5000, 0.3f)).mapNotNull { ep.feed(it) }
        assertTrue(events.any { it is Endpointer.Event.Sentence })
    }

    @Test
    fun endpointerHandsOverWhatIsHeardWhenStopped() {
        val ep = Endpointer()
        frames(tone(500, 0.001f), tone(800, 0.3f)).forEach { ep.feed(it) }
        assertTrue(ep.flush() is Endpointer.Event.Sentence)
        assertNull(ep.flush())
    }

    /** A stand-in voice detector: "speech" wherever the audio is loud, like a perfect Silero. */
    private class LoudIsVoice : VoiceDetector {
        override val window = 512
        override fun probability(samples: FloatArray) = if (samples.maxOf { kotlin.math.abs(it) } > 0.1f) 0.9f else 0.05f
        override fun reset() = Unit
    }

    @Test
    fun voiceDetectorFinderEndsAfterTheQuietAndKeepsTheStart() {
        val ep = VadEndpointer(LoudIsVoice(), endSilenceMs = 600)
        val events = frames(tone(500, 0.001f), tone(1500, 0.3f), tone(300, 0.001f), tone(500, 0.3f), tone(1500, 0.001f))
            .mapNotNull { ep.feed(it) }
        assertEquals(Endpointer.Event.VoiceStarted, events[0])
        assertEquals(2, events.size)
        val seconds = (events[1] as Endpointer.Event.Sentence).audio.size / 16_000.0
        // 2.3 s of words and the pause inside them, plus up to 0.3 s before and 0.2 s after.
        assertTrue("got $seconds s", seconds in 2.3..2.9)
    }

    @Test
    fun voiceDetectorFinderIgnoresNoiseItSaysIsNotVoice() {
        val quiet = object : VoiceDetector {
            override val window = 512
            override fun probability(samples: FloatArray) = 0.1f
            override fun reset() = Unit
        }
        val ep = VadEndpointer(quiet)
        assertTrue(frames(noise(4000, 0.3f)).mapNotNull { ep.feed(it) }.isEmpty())
    }

    @Test
    fun voiceDetectorFinderCutsVeryLongSpeechAndDropsBlips() {
        val long = VadEndpointer(LoudIsVoice(), maxSentenceMs = 3000)
        assertTrue(frames(tone(5000, 0.3f)).mapNotNull { long.feed(it) }.any { it is Endpointer.Event.Sentence })
        val blip = VadEndpointer(LoudIsVoice())
        assertEquals(listOf(Endpointer.Event.VoiceStarted, Endpointer.Event.Dropped),
            frames(tone(300, 0.001f), tone(64, 0.3f), tone(1500, 0.001f)).mapNotNull { blip.feed(it) })
    }

    @Test
    fun wordErrorsCountByWordAndBySound() {
        assertEquals(0.0, Score.wer("Open YouTube.", "open youtube").exact, 1e-9)
        assertEquals(0.5, Score.wer("open youtube", "open you").exact, 1e-9)
        // The Telugu model writes English words in Telugu letters: wrong by word, right by sound.
        val mixed = Score.wer("youtube open", "యూట్యూబ్ ఓపెన్")
        assertEquals(1.0, mixed.exact, 1e-9)
        assertEquals(0.0, mixed.bySound, 1e-9)
        assertEquals(1.0, Score.wer("go back", "").exact, 1e-9)
    }

    @Test
    fun autoPicksTeluguBySurenessAndWordEndings() {
        // A Telugu command verb always means Telugu, even when the rest is English words.
        assertEquals(LanguagePick.Pick.TELUGU, LanguagePick.pick("YouTube open chili", "యూట్యూబ్ ఓపెన్ చేయి", -0.4f))
        assertEquals(LanguagePick.Pick.TELUGU, LanguagePick.pick("Watts are blue", "వాట్సాప్లో రవికి మెసేజ్ పంపు", -0.3f))
        // Telugu words end in vowels and the Telugu model is sure of them.
        assertEquals(LanguagePick.Pick.TELUGU, LanguagePick.pick("Now go look a part", "కొన్ని క్రియలు ఆబ్జెక్టుల మధ్య తేడాను", -0.07f))
        // English heard by the Telugu model: consonant endings, and the model is unsure.
        assertEquals(LanguagePick.Pick.ENGLISH, LanguagePick.pick("Open YouTube and search for songs", "ఓపెన్ యూట్యూబ్ అండ్ సెర్చ్ ఫర్ సాంగ్స్", -0.3f))
        assertEquals(LanguagePick.Pick.ENGLISH, LanguagePick.pick("Yeah I used to play with my family", "ఏయూ సఫ్ట్ ప్లేస్ ప్రబల్ విత్ మై ఫ్యామిలీ", -0.44f))
        // When one model heard nothing, the other one is used.
        assertEquals(LanguagePick.Pick.ENGLISH, LanguagePick.pick("Go back", "", -0.1f))
        assertEquals(LanguagePick.Pick.TELUGU, LanguagePick.pick("", "వెనక్కి వెళ్ళు", -0.1f))
        assertEquals(0.75f, LanguagePick.consonantEndings("ఓపెన్ యూట్యూబ్ అండ్ ది"), 1e-6f)
    }

    @Test
    fun teluguModelOutputStillFindsEnglishAppNames() {
        val apps = listOf(
            AppMatch.App("YouTube", "com.google.android.youtube"),
            AppMatch.App("WhatsApp", "com.whatsapp"),
            AppMatch.App("Calculator", "com.android.calculator2"),
            AppMatch.App("Instagram", "com.instagram.android"),
        )
        fun found(said: String) = (AppMatch.find(said, apps) as? AppMatch.Result.Found)?.app?.label
        assertEquals("YouTube", found("యూట్యూబ్"))
        assertEquals("WhatsApp", found("వాట్సాప్"))
        assertEquals("Calculator", found("కాలిక్యులేటర్"))
        assertEquals("Instagram", found("ఇన్స్టాగ్రామ్"))
    }

    @Test
    fun teluguModelCommandsTakeTheQuickPath() {
        // Exactly as the Telugu model wrote these in the cloud check.
        assertEquals(FastPath.Ask.Open("యూట్యూబ్"), FastPath.parse("యూట్యూబ్ ఓపెన్ చేయి"))
        assertEquals(FastPath.Ask.Open("యూట్యూబ్"), FastPath.parse("ఓపెన్ యూట్యూబ్"))
    }

    @Test
    fun catalogueFilesArePinnedAndSmallEnough() {
        for (e in ModelCatalog.all) {
            assertTrue(e.base, e.base.startsWith("https://huggingface.co/"))
            // A fixed revision (a 40-letter commit), so the files can't change under us.
            assertNotNull(e.base, Regex("/resolve/[0-9a-f]{40}/").find(e.base))
            assertTrue(e.sizeMb in 1..260)
            // Every file has a checksum to check the download against.
            assertEquals(e.id, e.files.map { e.local(it.first) }.toSet(), e.sha256.keys)
        }
        assertEquals("moonshine-tiny-en", ModelCatalog.ENGLISH_TINY.id)
        assertTrue(ModelCatalog.ENGLISH_TINY.sizeMb < ModelCatalog.ENGLISH_BASE.sizeMb)
        assertEquals("encoder_model_quantized.onnx", ModelCatalog.ENGLISH_TINY.local("onnx/encoder_model_quantized.onnx"))
    }

    @Test
    fun hannWindowIsSymmetric() {
        val w = MelFeatures.hann(400)
        assertEquals(0f, w[0], 1e-6f)
        assertEquals(0f, w[399], 1e-6f)
        for (i in 0 until 200) assertTrue(abs(w[i] - w[399 - i]) < 1e-6f)
    }
}
