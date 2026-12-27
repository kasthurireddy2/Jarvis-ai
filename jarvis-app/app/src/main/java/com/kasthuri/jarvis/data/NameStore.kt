package com.kasthuri.jarvis.data

import android.content.Context
import com.kasthuri.jarvis.wake.TaughtName
import java.io.File

/**
 * The name the user gave the agent and the sound pattern of it, in one file only this app can read,
 * encrypted with its own Keystore key and left out of backups. It holds no recording.
 */
class NameStore private constructor(context: Context) {
    private val file = File(context.noBackupFilesDir, FILE)
    private val sealer = Sealer(ALIAS)
    private var loaded = false
    private var cache: TaughtName? = null

    @get:Synchronized
    val taught: TaughtName?
        get() {
            if (!loaded) {
                cache = if (file.exists()) sealer.open(file.readBytes())?.let(TaughtName::fromBytes) else null
                loaded = true
            }
            return cache
        }

    @Synchronized
    fun save(next: TaughtName) {
        val tmp = File(file.parentFile, "$FILE.tmp")
        tmp.writeBytes(sealer.seal(next.toBytes()))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        cache = next
        loaded = true
    }

    companion object {
        private const val FILE = "name.sealed"
        private const val ALIAS = "jarvis_name"

        @Volatile
        private var shared: NameStore? = null

        fun of(context: Context): NameStore =
            shared ?: synchronized(this) { shared ?: NameStore(context.applicationContext).also { shared = it } }
    }
}
