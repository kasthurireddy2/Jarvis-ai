package com.kasthuri.jarvis.stt

import android.content.Context
import com.kasthuri.jarvis.agent.SpeechLanguage
import com.kasthuri.jarvis.stt.core.ModelCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The on-device speech models as the app's own screens see them: whether they're on the
 * phone, and one download that keeps going when the user leaves the screen. Once the models
 * are on the phone, sessions listen with them; the phone's recognizer is only the fallback.
 */
object SpeechModels {
    sealed interface State {
        data object Idle : State
        data class Downloading(val percent: Int, val what: String) : State
        data class Failed(val reason: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null
    @Volatile private var stop = false

    /** The language the models listen in for the user's [setting]; null when they don't know it. */
    fun languageFor(setting: String): String? =
        SpeechLanguage.forModels(setting, java.util.Locale.getDefault().language)

    /**
     * The models a session in [language] needs: English always, Telugu unless English only was
     * chosen, and none for a language they don't know.
     */
    fun wanted(language: String): List<ModelCatalog.Entry> {
        val listen = languageFor(language) ?: return emptyList()
        return if (listen.startsWith("en")) listOf(ModelCatalog.ENGLISH_BASE) else listOf(ModelCatalog.ENGLISH_BASE, ModelCatalog.TELUGU)
    }

    fun missing(context: Context, language: String): List<ModelCatalog.Entry> {
        val store = ModelStore(context)
        val wanted = wanted(language)
        if (wanted.isEmpty()) return emptyList()
        return (wanted + ModelCatalog.VAD).filter { !store.isReady(it) }
    }

    /** MB still to download, the voice detector included. */
    fun missingMb(context: Context, language: String): Int = missing(context, language).sumOf { it.sizeMb }

    /** Sessions in [language] will listen with the models: they know it, they're on the phone and the switch is on. */
    fun inUse(context: Context, language: String): Boolean =
        languageFor(language) != null && SttPrefs(context).useModels && (SttEngine.englishEntry(context) != null || SttEngine.teluguEntry(context) != null)

    val downloading: Boolean get() = job?.isActive == true

    fun download(context: Context, language: String) {
        if (downloading) return
        val app = context.applicationContext
        stop = false
        job = scope.launch {
            val store = ModelStore(app)
            try {
                for (entry in missing(app, language).filter { it != ModelCatalog.VAD }) {
                    _state.value = State.Downloading(0, entry.label)
                    store.download(entry, cancelled = { stop }) { done, total ->
                        val next = State.Downloading((done * 100 / maxOf(total, 1)).toInt().coerceIn(0, 99), entry.label)
                        // Only whole-percent steps reach the screen.
                        if (_state.value != next) _state.value = next
                    }
                }
                // The voice detector comes with the first model; this catches it if that was already there.
                if (!store.isReady(ModelCatalog.VAD)) store.download(ModelCatalog.VAD, cancelled = { stop }) { _, _ -> }
                SttPrefs(app).useModels = true
                _state.value = State.Idle
            } catch (e: Exception) {
                _state.value = State.Failed(if (stop) "Download stopped" else e.message ?: "Download failed")
            }
        }
    }

    fun cancel() {
        stop = true
    }
}
