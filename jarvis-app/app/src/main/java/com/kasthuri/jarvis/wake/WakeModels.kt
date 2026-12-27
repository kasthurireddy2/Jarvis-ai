package com.kasthuri.jarvis.wake

import android.content.Context
import com.kasthuri.jarvis.stt.ModelStore
import com.kasthuri.jarvis.stt.SttEngine
import com.kasthuri.jarvis.stt.core.ModelCatalog
import com.kasthuri.jarvis.stt.core.SentenceFinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The small files that hear the name, about 5 MB, downloaded once when the user turns the setting on. */
object WakeModels {
    sealed interface State {
        data object Idle : State
        data class Downloading(val percent: Int) : State
        data class Failed(val reason: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun ready(context: Context): Boolean =
        ModelStore(context).let { it.isReady(ModelCatalog.SOUND_PRINTS) && it.isReady(ModelCatalog.VAD) }

    fun download(context: Context) {
        if (job?.isActive == true || ready(context)) return
        val store = ModelStore(context.applicationContext)
        _state.value = State.Downloading(0)
        job = scope.launch {
            try {
                val parts = listOf(ModelCatalog.VAD, ModelCatalog.SOUND_PRINTS).filter { !store.isReady(it) }
                parts.forEachIndexed { i, entry ->
                    store.download(entry, cancelled = { false }) { done, total ->
                        val percent = ((i + done.toDouble() / maxOf(total, 1)) * 100 / parts.size).toInt().coerceIn(0, 99)
                        _state.value = State.Downloading(percent)
                    }
                }
                _state.value = State.Idle
            } catch (e: Exception) {
                _state.value = State.Failed(e.message ?: "Download failed")
            }
        }
    }

    /** Opens the sound model; off the main thread. */
    fun printer(context: Context): SoundPrints {
        val (spectrogram, embedding) = checkNotNull(ModelStore(context).soundPrintFiles()) { "The name listener isn't downloaded" }
        return SoundPrints(spectrogram, embedding)
    }

    fun finder(context: Context): SentenceFinder = SttEngine.sentenceFinder(context, NameSpotter.END_SILENCE_MS)

    /** Prints of everyday speech, to measure a new name against. */
    fun everyday(context: Context): List<List<FloatArray>> = context.assets.open("everyday-speech.bin").use(Teacher::ordinary)
}
