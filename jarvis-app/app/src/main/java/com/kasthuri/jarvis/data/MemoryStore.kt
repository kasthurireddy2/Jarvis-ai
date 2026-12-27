package com.kasthuri.jarvis.data

import android.content.Context
import com.kasthuri.jarvis.memory.Fact
import com.kasthuri.jarvis.memory.Memory
import com.kasthuri.jarvis.memory.Recall
import java.io.File

/**
 * What Jarvis remembers, kept in one file that only this app can read, encrypted with a
 * Keystore key, and left out of backups. Nothing in it leaves the phone except the few lines a
 * request needs, sent with that request to the chosen AI model.
 */
class MemoryStore private constructor(context: Context) : Recall {
    private val file = File(context.noBackupFilesDir, FILE)
    private val sealer = Sealer(ALIAS)
    private val settings = AppSettings(context)
    private var cache: Memory? = null

    override val learning: Boolean get() = settings.learnFromTasks

    @Synchronized
    private fun memory(): Memory = cache ?: load().also { cache = it }

    private fun load(): Memory {
        if (!file.exists()) return Memory()
        val plain = sealer.open(file.readBytes()) ?: return Memory()
        return Memory.fromJson(plain.toString(Charsets.UTF_8))
    }

    @Synchronized
    private fun save(m: Memory) {
        val tmp = File(file.parentFile, "$FILE.tmp")
        tmp.writeBytes(sealer.seal(m.toJson().toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    val all: List<Fact> get() = memory().all

    override fun relevant(goal: String): List<Fact> = memory().relevant(goal)

    override fun keep(fact: Fact): Boolean {
        val m = memory()
        if (!m.keep(fact)) return false
        save(m)
        return true
    }

    override fun forget(said: String): Int {
        val m = memory()
        val n = m.forget(said)
        if (n > 0) save(m)
        return n
    }

    fun remove(fact: Fact) {
        val m = memory()
        if (m.remove(fact)) save(m)
    }

    @Synchronized
    fun clear() {
        memory().clear()
        file.delete()
    }

    companion object {
        private const val FILE = "memory.sealed"
        private const val ALIAS = "jarvis_memory"

        @Volatile
        private var shared: MemoryStore? = null

        /** One store for the whole app, so the session and the memory screen never overwrite each other. */
        fun of(context: Context): MemoryStore =
            shared ?: synchronized(this) { shared ?: MemoryStore(context.applicationContext).also { shared = it } }
    }
}
