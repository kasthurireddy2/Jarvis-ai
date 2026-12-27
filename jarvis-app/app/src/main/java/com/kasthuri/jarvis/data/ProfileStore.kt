package com.kasthuri.jarvis.data

import android.content.Context
import com.kasthuri.jarvis.profile.Profile
import com.kasthuri.jarvis.profile.Veil
import java.io.File

/**
 * The user's profile, in one file that only this app can read, encrypted with its own Keystore key
 * and left out of backups. It is kept apart from what Jarvis remembers, because lines from there
 * go to the AI with a request and nothing from here does.
 */
class ProfileStore private constructor(context: Context) {
    private val file = File(context.noBackupFilesDir, FILE)
    private val sealer = Sealer(ALIAS)
    private var cache: Profile? = null

    @get:Synchronized
    val profile: Profile get() = cache ?: load().also { cache = it }

    private var made: Pair<Profile, Veil>? = null

    /** Always for the profile as it is now, so a detail saved during a session is covered at once. */
    @get:Synchronized
    val veil: Veil get() = profile.let { p -> made?.takeIf { it.first === p }?.second ?: Veil(p).also { made = p to it } }

    private fun load(): Profile {
        if (!file.exists()) return Profile()
        val plain = sealer.open(file.readBytes()) ?: return Profile()
        return Profile.fromJson(plain.toString(Charsets.UTF_8))
    }

    @Synchronized
    fun save(next: Profile) {
        cache = next
        if (next.all.isEmpty()) {
            file.delete()
            return
        }
        val tmp = File(file.parentFile, "$FILE.tmp")
        tmp.writeBytes(sealer.seal(next.toJson().toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        private const val FILE = "profile.sealed"
        private const val ALIAS = "jarvis_profile"

        @Volatile
        private var shared: ProfileStore? = null

        fun of(context: Context): ProfileStore =
            shared ?: synchronized(this) { shared ?: ProfileStore(context.applicationContext).also { shared = it } }
    }
}
