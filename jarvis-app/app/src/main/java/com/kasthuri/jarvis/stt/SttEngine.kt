package com.kasthuri.jarvis.stt

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import com.kasthuri.jarvis.stt.core.LanguagePick
import com.kasthuri.jarvis.stt.core.ModelCatalog
import com.kasthuri.jarvis.stt.core.Recognizer

/**
 * Keeps the on-device speech models open once loaded, so each sentence costs only the
 * transcription. Shared by the test screen and voice sessions. Not thread-safe: use it from one
 * worker thread at a time.
 */
object SttEngine {

    class Timed(val text: String, val ms: Long, val confidence: Float = 0f)

    class Heard(
        val text: String,
        val other: String?,
        val english: Timed?,
        val telugu: Timed?,
        val picked: LanguagePick.Pick?,
    )

    private val open = HashMap<String, Recognizer>()
    private val use = ModelUse()
    /** Runs the Telugu model beside the English one in Auto. */
    private val beside = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "Jarvis-stt-te").apply { isDaemon = true } }
    /** How long each model took to open, in ms. */
    val loadMs = HashMap<String, Long>()

    private fun threads() = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    @Synchronized
    fun get(context: Context, entry: ModelCatalog.Entry): Recognizer {
        open[entry.id]?.let { return it }
        val store = ModelStore(context)
        check(store.isReady(entry)) { "${entry.label} isn't downloaded" }
        val started = SystemClock.elapsedRealtime()
        val r = ModelCatalog.open(entry, store.dir(entry), threads())
        loadMs[entry.id] = SystemClock.elapsedRealtime() - started
        open[entry.id] = r
        return r
    }

    /** Runs [work] with a model that can't be closed meanwhile. */
    fun <T> with(context: Context, entry: ModelCatalog.Entry, work: (Recognizer) -> T): T =
        use.using { work(get(context, entry)) }

    fun close(id: String) = use.alone {
        synchronized(this) {
            open.remove(id)?.close()
            loadMs.remove(id)
        }
    }

    fun closeAll() = use.alone {
        synchronized(this) {
            open.values.forEach { runCatching { it.close() } }
            open.clear()
            loadMs.clear()
        }
    }

    /** A session needs the models from now on, until it calls [letGo]. */
    fun hold() = use.hold()

    /** A session is done. Gives the memory back, unless a newer session already needs the models. */
    fun letGo() {
        if (use.letGo()) closeAll()
    }

    /**
     * Finds sentences with the voice detector when it's downloaded, otherwise by loudness. Each
     * call gives a new finder with its own detector state.
     */
    @Synchronized
    fun sentenceFinder(context: Context, endSilenceMs: Int = 600): com.kasthuri.jarvis.stt.core.SentenceFinder {
        val file = ModelStore(context).vadFile()
        if (file != null) {
            try {
                return com.kasthuri.jarvis.stt.core.VadEndpointer(com.kasthuri.jarvis.stt.core.SileroVad(file), endSilenceMs)
            } catch (_: Throwable) {
            }
        }
        return com.kasthuri.jarvis.stt.core.Endpointer(endSilenceMs = endSilenceMs)
    }

    /** Native memory in use now (the models live there), in MB. */
    fun nativeMb(): Long = Debug.getNativeHeapAllocatedSize() / (1024 * 1024)

    fun timed(context: Context, entry: ModelCatalog.Entry, audio: FloatArray): Timed = with(context, entry) { r ->
        val started = SystemClock.elapsedRealtime()
        val heard = r.recognize(audio)
        Timed(heard.text, SystemClock.elapsedRealtime() - started, heard.confidence)
    }

    /** The English model the user chose, if it's downloaded. */
    fun englishEntry(context: Context): ModelCatalog.Entry? {
        val store = ModelStore(context)
        val chosen = ModelCatalog.byId(SttPrefs(context).englishModel) ?: ModelCatalog.ENGLISH_BASE
        return chosen.takeIf { store.isReady(it) }
            ?: ModelCatalog.english.firstOrNull { store.isReady(it) }
    }

    fun teluguEntry(context: Context): ModelCatalog.Entry? =
        ModelCatalog.TELUGU.takeIf { ModelStore(context).isReady(it) }

    /**
     * Hears one sentence for a session's [language] setting ("auto", "te-IN", or an English
     * one). In Auto, both models run side by side and [LanguagePick] chooses.
     */
    fun hear(context: Context, language: String, audio: FloatArray): Heard {
        val en = englishEntry(context)
        val te = teluguEntry(context)
        fun englishOnly(entry: ModelCatalog.Entry): Heard {
            val e = timed(context, entry, audio)
            return Heard(e.text, null, e, null, LanguagePick.Pick.ENGLISH)
        }
        fun teluguOnly(entry: ModelCatalog.Entry): Heard {
            val t = timed(context, entry, audio)
            return Heard(t.text, null, null, t, LanguagePick.Pick.TELUGU)
        }
        when (language) {
            "te-IN" -> return te?.let(::teluguOnly) ?: en?.let(::englishOnly) ?: error("No speech model downloaded")
            "auto" -> if (en == null || te == null) {
                return en?.let(::englishOnly) ?: te?.let(::teluguOnly) ?: error("No speech model downloaded")
            }
            else -> return en?.let(::englishOnly) ?: te?.let(::teluguOnly) ?: error("No speech model downloaded")
        }
        // Auto with both: run them at the same time.
        val english = en!!
        val teluguModel = te!!
        get(context, teluguModel)
        val later = beside.submit<Timed> { timed(context, teluguModel, audio) }
        val e = timed(context, english, audio)
        val t = try {
            later.get()
        } catch (failure: java.util.concurrent.ExecutionException) {
            throw failure.cause ?: failure
        }
        val pick = LanguagePick.pick(e.text, t.text, t.confidence)
        val (main, other) = if (pick == LanguagePick.Pick.TELUGU) t.text to e.text else e.text to t.text
        return Heard(main, other.ifBlank { null }, e, t, pick)
    }
}

/** Settings for the speech test, kept apart from the app's own settings. */
class SttPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("stt_test", Context.MODE_PRIVATE)

    /** Sessions listen with the downloaded models instead of the phone's recognizer (the default once they're on the phone). */
    var useModels: Boolean
        get() = prefs.getBoolean("use_models", true)
        set(value) = prefs.edit().putBoolean("use_models", value).apply()

    var englishModel: String
        get() = prefs.getString("english_model", ModelCatalog.ENGLISH_BASE.id) ?: ModelCatalog.ENGLISH_BASE.id
        set(value) = prefs.edit().putString("english_model", value).apply()

    /** "auto", "en-IN" or "te-IN" for the test screen. */
    /** The user was offered the speech download once, so Talk doesn't ask again. */
    var offered: Boolean
        get() = prefs.getBoolean("download_offered", false)
        set(value) = prefs.edit().putBoolean("download_offered", value).apply()

    var testLanguage: String
        get() = prefs.getString("test_language", "auto") ?: "auto"
        set(value) = prefs.edit().putString("test_language", value).apply()
}
