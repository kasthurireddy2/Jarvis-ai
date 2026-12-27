package com.kasthuri.jarvis.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.SecretStore
import com.kasthuri.jarvis.service.JarvisService

object Setup {
    const val TOTAL = 3

    fun accessibilityOn() = JarvisService.instance != null

    fun micAllowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun keySaved(secrets: SecretStore) = secrets.openRouterKey.isNotBlank() || secrets.deepseekKey.isNotBlank()

    /** A free Google key or a paid OpenRouter or DeepSeek key: any of them lets a session start. */
    private fun anyKey(context: Context, secrets: SecretStore) =
        keySaved(secrets) || secrets.geminiKey.isNotBlank()

    fun missing(context: Context, secrets: SecretStore): List<String> = buildList {
        if (!accessibilityOn()) add("turn on Accessibility")
        if (!micAllowed(context)) add("allow the microphone")
        if (!anyKey(context, secrets)) add("add an AI key (free Google, or OpenRouter or DeepSeek)")
    }
}
