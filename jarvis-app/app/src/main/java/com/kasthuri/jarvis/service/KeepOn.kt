package com.kasthuri.jarvis.service

/**
 * How to stop a phone from fully closing Jarvis. Android turns Accessibility off for any app
 * that gets force stopped, and several phone makers force stop apps to save battery. Pure, so the
 * wording can be tested.
 */
object KeepOn {

    const val WHY =
        "When a phone fully closes an app (Force stop, a cleaner, battery saver, or clearing recent apps), Android turns off that app's Accessibility. That's Android's rule, not a Jarvis setting."

    const val NOTE = "Menu names can differ a little between phones."

    private const val BATTERY = "Tap Open settings, then Allow in the background (battery)."
    private const val NO_FORCE_STOP = "Don't use Force stop on Jarvis. Stop a session with the Stop button."

    /**
     * Steps for the phone's maker, from Build.MANUFACTURER (or BRAND). The battery step is left
     * out when battery saving is already off for Jarvis.
     */
    fun steps(maker: String, batteryDone: Boolean = false): List<String> {
        val battery = if (batteryDone) emptyList() else listOf(BATTERY)
        val own = when (family(maker)) {
            Family.XIAOMI -> listOf(
                "Optional: tap Open settings, then Autostart, and turn it on for Jarvis.",
                "In recent apps, press and hold Jarvis and tap the lock, so clearing recent apps skips it.",
                "Ultra battery saver closes Jarvis fully. Turn it back on after using it.",
            )
            Family.VIVO -> listOf(
                "Optional: tap Open settings, then Autostart, and allow Jarvis.",
                "In recent apps, pull Jarvis's card down to lock it, so clearing recent apps skips it.",
            )
            Family.OPPO -> listOf(
                "Optional: tap Open settings, then Autostart, and allow Auto launch for Jarvis.",
                "In recent apps, tap the menu on Jarvis's card and choose Lock, so clearing recent apps skips it.",
            )
            Family.SAMSUNG -> listOf(
                "In Settings > Battery > Background usage limits, take Jarvis out of Sleeping apps and Deep sleeping apps.",
            )
            Family.OTHER -> listOf(
                "If your phone has a cleaner or phone manager app, add Jarvis to its allowed or locked apps.",
            )
        }
        return battery + own + NO_FORCE_STOP
    }

    /** The heading over the steps, like "On your vivo phone". */
    fun phoneHeading(maker: String): String {
        val name = maker.trim()
        return if (family(maker) == Family.OTHER || name.isEmpty()) "On your phone" else "On your $name phone"
    }

    /** The battery line, as the help shows it. */
    fun batteryLine(unrestricted: Boolean): String =
        if (unrestricted) "Unrestricted. Your phone won't close Jarvis to save battery."
        else "Optimized. Your phone may close Jarvis to save battery."

    enum class Family { XIAOMI, VIVO, OPPO, SAMSUNG, OTHER }

    /**
     * The maker's own Autostart screen, tried in order (names change between versions). Opening
     * the wrong one just fails and the next is tried; app info is the last resort.
     */
    fun autostartScreens(family: Family): List<Pair<String, String>> = when (family) {
        Family.XIAOMI -> listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        )
        Family.VIVO -> listOf(
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        )
        Family.OPPO -> listOf(
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
        )
        Family.SAMSUNG, Family.OTHER -> emptyList()
    }

    fun family(maker: String): Family = when (maker.trim().lowercase()) {
        "xiaomi", "redmi", "poco" -> Family.XIAOMI
        "vivo", "iqoo" -> Family.VIVO
        "oppo", "realme", "oneplus" -> Family.OPPO
        "samsung" -> Family.SAMSUNG
        else -> Family.OTHER
    }

    /**
     * A short report a user can paste into a message or a GitHub issue. Holds the app version, the
     * phone model and Android version, and the reason, nothing personal.
     */
    fun report(
        appVersion: String,
        maker: String,
        model: String,
        android: String,
        sdk: Int,
        batteryUnrestricted: Boolean,
        switchOn: Boolean,
        lastOff: String?,
        exits: List<OffReason.Exit>,
        now: Long,
        restricted: String? = null,
        running: Boolean = true,
        servicesOn: List<String>? = null,
    ): String = buildString {
        appendLine("Jarvis $appVersion")
        appendLine("Phone: $maker $model, Android $android (API $sdk)")
        appendLine("Accessibility switch: ${if (!switchOn) "off" else if (running) "on" else "on, but Jarvis isn't running behind it"}")
        if (servicesOn != null) appendLine("Android's list of switches that are on: ${servicesOn.joinToString(", ").ifEmpty { "none" }}")
        appendLine("Battery: ${if (batteryUnrestricted) "unrestricted" else "optimized"}")
        if (restricted != null) appendLine("Restricted settings: $restricted")
        appendLine("Last switch-off: ${lastOff ?: "none recorded"}")
        if (exits.isEmpty()) appendLine("App exits: none recorded")
        exits.sortedByDescending { it.at }.take(5).forEach { e ->
            val minutes = ((now - e.at) / 60_000L).coerceAtLeast(0L)
            appendLine("Exit ${ago(minutes)}: ${OffReason.label(e.reason)}" + (e.description?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""))
        }
    }.trimEnd()

    fun ago(minutes: Long): String = when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}
