package com.kasthuri.jarvis.stt

import android.content.Context
import com.kasthuri.jarvis.stt.core.ModelCatalog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Downloads speech models into the app's own storage, and deletes them again. */
class ModelStore(context: Context) {
    private val root = File(context.filesDir, "stt")
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun dir(entry: ModelCatalog.Entry) = File(root, entry.id)

    fun isReady(entry: ModelCatalog.Entry): Boolean {
        val d = dir(entry)
        return File(d, DONE).exists() && entry.files.all { File(d, entry.local(it.first)).exists() }
    }

    /** MB the model takes on the phone now. */
    fun sizeOnPhoneMb(entry: ModelCatalog.Entry): Long =
        (dir(entry).listFiles()?.sumOf { it.length() } ?: 0L) / (1024 * 1024)

    fun delete(entry: ModelCatalog.Entry) {
        dir(entry).deleteRecursively()
        // The voice detector goes when the last model that listens through it does.
        if (entry != ModelCatalog.VAD && (ModelCatalog.all + ModelCatalog.SOUND_PRINTS).none { isReady(it) }) dir(ModelCatalog.VAD).deleteRecursively()
    }

    /** The model that compares sounds for the agent's name: its spectrogram and its embedding, when both are on the phone. */
    fun soundPrintFiles(): Pair<File, File>? = dir(ModelCatalog.SOUND_PRINTS).takeIf { isReady(ModelCatalog.SOUND_PRINTS) }
        ?.let { File(it, "melspectrogram.onnx") to File(it, "embedding_model.onnx") }

    /** The voice detector, when it's on the phone. */
    fun vadFile(): File? = File(dir(ModelCatalog.VAD), "silero_vad.onnx").takeIf { isReady(ModelCatalog.VAD) }

    /**
     * Downloads every file of [entry]; call it off the main thread. [progress] gets bytes done
     * and bytes expected. A half-finished download is thrown away and started again next time.
     */
    fun download(entry: ModelCatalog.Entry, cancelled: () -> Boolean, progress: (Long, Long) -> Unit) {
        // Every speech model needs the small voice detector too.
        if (entry != ModelCatalog.VAD && !isReady(ModelCatalog.VAD)) download(ModelCatalog.VAD, cancelled) { _, _ -> }
        val d = dir(entry)
        d.deleteRecursively()
        check(d.mkdirs()) { "Can't make a folder for the model" }
        val expected = entry.files.sumOf { it.second.toLong().coerceAtLeast(1) * 1024 * 1024 }
        var done = 0L
        try {
            for ((name, _) in entry.files) {
                val request = Request.Builder().url(entry.url(name)).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Download failed for $name (${response.code})")
                    val body = response.body ?: throw IOException("Empty download for $name")
                    val part = File(d, entry.local(name) + ".part")
                    body.byteStream().use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(256 * 1024)
                            while (true) {
                                if (cancelled()) throw IOException("Download cancelled")
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                done += n
                                progress(done, maxOf(expected, done))
                            }
                        }
                    }
                    entry.sha256[entry.local(name)]?.let { want ->
                        if (sha256(part) != want) throw IOException("${entry.local(name)} didn't match its checksum; try again")
                    }
                    check(part.renameTo(File(d, entry.local(name)))) { "Couldn't save $name" }
                }
            }
            File(d, DONE).writeText("ok")
        } catch (e: Exception) {
            d.deleteRecursively()
            throw e
        }
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val DONE = ".complete"
    }
}
