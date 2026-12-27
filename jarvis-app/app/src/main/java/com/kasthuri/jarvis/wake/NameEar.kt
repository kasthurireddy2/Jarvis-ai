package com.kasthuri.jarvis.wake

/** [NameInSpeech] for one session: its small model opens when it is first needed, and closes with the session. Off the main thread. */
class NameEar(
    private val open: () -> SoundPrints,
    private val taught: () -> TaughtName?,
    private val note: (String) -> Unit,
) {
    private var prints: SoundPrints? = null
    private var failed = false

    /** False when the name isn't in it, and also when it can't be looked for: then the written words decide alone. */
    @Synchronized
    fun heard(audio: FloatArray): Boolean {
        val name = taught() ?: return false
        if (failed) return false
        return try {
            NameInSpeech(prints ?: open().also { prints = it }, name).heard(audio)
        } catch (e: Exception) {
            failed = true
            note("The name can't be recognised by its sound now (${e.message}), only by how it's written")
            false
        }
    }

    @Synchronized
    fun close() {
        prints?.close()
        prints = null
        failed = false
    }
}
