package com.kasthuri.jarvis.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.kasthuri.jarvis.agent.SpeechLanguage
import com.kasthuri.jarvis.model.ApiKeys
import com.kasthuri.jarvis.model.Models
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small pieces of data with an AES key that never leaves the phone's Android Keystore.
 * Each [alias] is its own key.
 */
class Sealer(private val alias: String) {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    /** The 12-byte IV followed by the sealed bytes. */
    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return cipher.iv + cipher.doFinal(plain)
    }

    /** Null when the data can't be opened, for example after the key was reset. */
    fun open(sealed: ByteArray): ByteArray? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES))
        cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

/** The API keys, each encrypted with a key that never leaves the phone's Android Keystore. */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val sealer = Sealer(ALIAS)

    var openRouterKey: String
        get() = read(OPENROUTER)
        set(value) = write(OPENROUTER, value)

    /** The user's own free Google AI Studio key, for the free brain (experiment). */
    var geminiKey: String
        get() = read(GEMINI)
        set(value) = write(GEMINI, value)

    /** The user's own key from platform.deepseek.com, for the paid brain without OpenRouter. */
    var deepseekKey: String
        get() = read(DEEPSEEK)
        set(value) = write(DEEPSEEK, value)

    private fun read(name: String): String {
        val stored = prefs.getString(name, null) ?: return ""
        val bytes = try {
            Base64.decode(stored, Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            return ""
        }
        return sealer.open(bytes)?.toString(Charsets.UTF_8)?.let { ApiKeys.clean(it) } ?: ""
    }

    private fun write(name: String, value: String) {
        if (ApiKeys.clean(value).isEmpty()) {
            prefs.edit().remove(name).apply()
            return
        }
        val sealed = sealer.seal(ApiKeys.clean(value).toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    companion object {
        private const val ALIAS = "jarvis_secrets"
        private const val OPENROUTER = "openrouter"
        private const val GEMINI = "gemini"
        private const val DEEPSEEK = "deepseek"
    }
}

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var primaryModel: String
        get() = prefs.getString("model_main", Models.DEFAULT_MAIN) ?: Models.DEFAULT_MAIN
        set(value) = prefs.edit().putString("model_main", value.trim()).apply()

    var fallbackModel: String
        get() = prefs.getString("model_backup", Models.DEFAULT_BACKUP) ?: Models.DEFAULT_BACKUP
        set(value) = prefs.edit().putString("model_backup", value.trim()).apply()

    var language: String
        get() = prefs.getString("language", SpeechLanguage.AUTO) ?: SpeechLanguage.AUTO
        set(value) = prefs.edit().putString("language", value.trim()).apply()

    /** Ask for a yes before sending, calling, posting or deleting. Off: a 3-second countdown instead. */
    var askFirst: Boolean
        get() = prefs.getBoolean("ask_first", true)
        set(value) = prefs.edit().putBoolean("ask_first", value).apply()

    /** Let Jarvis offer to remember things it learns during tasks. */
    var learnFromTasks: Boolean
        get() = prefs.getBoolean("learn_from_tasks", true)
        set(value) = prefs.edit().putBoolean("learn_from_tasks", value).apply()

    /** Experiment: plan with the free Google AI Studio tier first (OpenRouter stays the backup). */
    /** The last check of the Google key with Google: "ok:" or "no:" and the key's hash, so Settings can say it works. */
    var googleKeyCheck: String
        get() = prefs.getString("google_key_check", "") ?: ""
        set(value) = prefs.edit().putString("google_key_check", value).apply()

    /** The AI brain row shows "New" until the brain picker has been opened once. */
    var brainSeen: Boolean
        get() = prefs.getBoolean("brain_seen", false)
        set(value) = prefs.edit().putBoolean("brain_seen", value).apply()

    /** The user turned on calling the agent by its name. Off unless they do. */
    var wakeByName: Boolean
        get() = prefs.getBoolean("wake_by_name", false)
        set(value) = prefs.edit().putBoolean("wake_by_name", value).apply()

    /** How sure the phone must be that it heard the name: "strict", "normal" or "easy". */
    var wakeSureness: String
        get() = prefs.getString("wake_sureness", "normal") ?: "normal"
        set(value) = prefs.edit().putString("wake_sureness", value).apply()

    /** These rows show "New" until each has been opened once, like the AI brain row. */
    var wakeSeen: Boolean
        get() = prefs.getBoolean("wake_seen", false)
        set(value) = prefs.edit().putBoolean("wake_seen", value).apply()

    var profileSeen: Boolean
        get() = prefs.getBoolean("profile_seen", false)
        set(value) = prefs.edit().putBoolean("profile_seen", value).apply()

    /** The Jarvis orb that stands on the screen during a session. */
    var toy: Boolean
        get() = prefs.getBoolean("toy", true)
        set(value) = prefs.edit().putBoolean("toy", value).apply()

    /** Where the user put it, as shares of the free space from the left and from the top. */
    var toyX: Float
        get() = prefs.getFloat("toy_x", 0.86f)
        set(value) = prefs.edit().putFloat("toy_x", value).apply()

    var toyY: Float
        get() = prefs.getFloat("toy_y", 0.72f)
        set(value) = prefs.edit().putFloat("toy_y", value).apply()

    var toySeen: Boolean
        get() = prefs.getBoolean("toy_seen", false)
        set(value) = prefs.edit().putBoolean("toy_seen", value).apply()

    var freeBrain: Boolean
        get() = prefs.getBoolean("free_brain", false)
        set(value) = prefs.edit().putBoolean("free_brain", value).apply()

    /** How the bar at the top looks during a session: "full" (default), "pill" or "island". */
    var barStyle: String
        get() = prefs.getString("bar_style", "full") ?: "full"
        set(value) = prefs.edit().putString("bar_style", value).apply()

    /**
     * "free" (Google's free model on the user's Google key) or "paid" (their OpenRouter or DeepSeek
     * key). Someone who never chose keeps what they had: Paid when they already saved a paid key,
     * else Free.
     */
    fun brainMode(secrets: SecretStore): com.kasthuri.jarvis.model.Brains.Mode {
        val chosen = prefs.getString("brain", null)
        val paid = when (chosen) {
            "paid" -> true
            "free" -> false
            else -> secrets.openRouterKey.isNotBlank() || secrets.deepseekKey.isNotBlank()
        }
        return if (paid) com.kasthuri.jarvis.model.Brains.Mode.PAID else com.kasthuri.jarvis.model.Brains.Mode.FREE
    }

    fun setBrainMode(mode: com.kasthuri.jarvis.model.Brains.Mode) =
        prefs.edit().putString("brain", if (mode == com.kasthuri.jarvis.model.Brains.Mode.PAID) "paid" else "free").apply()

    /** Where the paid brain's key comes from: OpenRouter (default) or DeepSeek's own site. */
    var paidSource: com.kasthuri.jarvis.model.Brains.Source
        get() = if (prefs.getString("paid_source", "openrouter") == "deepseek") com.kasthuri.jarvis.model.Brains.Source.DEEPSEEK
        else com.kasthuri.jarvis.model.Brains.Source.OPENROUTER
        set(value) = prefs.edit().putString("paid_source", if (value == com.kasthuri.jarvis.model.Brains.Source.DEEPSEEK) "deepseek" else "openrouter").apply()

    var freeBrainModel: String
        get() = prefs.getString("free_brain_model", Models.FREE_GEMINI) ?: Models.FREE_GEMINI
        set(value) = prefs.edit().putString("free_brain_model", value.trim().ifEmpty { Models.FREE_GEMINI }).apply()
}
