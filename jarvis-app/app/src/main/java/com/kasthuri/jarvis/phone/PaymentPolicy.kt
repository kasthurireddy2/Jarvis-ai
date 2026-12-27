package com.kasthuri.jarvis.phone

/**
 * Which apps turn Jarvis off as soon as they open. Every app that answers UPI payment links
 * counts ([handlers]), plus the known payment, bank and money apps, plus the user's Excluded apps
 * ([extra]). The one exception is [chatFirst]: WhatsApp answers UPI links on some phones, but its
 * main job is chatting, so it turns Jarvis off only on its payment screens (WhatsApp Pay, the
 * UPI PIN pad), which the service checks on every screen change.
 */
class PaymentPolicy(
    private val handlers: Set<String>,
    private val extra: Set<String> = emptySet(),
    /** The names installed apps show, by package. */
    private val names: Map<String, String> = emptyMap(),
) {
    /** The protected apps' names. Android gives a window its app's name before the app itself answers. */
    private val titles: Map<String, String> =
        names.filterKeys(::protects).entries.filter { it.value.isNotBlank() }.associate { it.value.trim().lowercase() to it.key }

    /** The protected app a window with this title belongs to, or null. Only the app's exact name counts. */
    fun titled(title: CharSequence?): String? = title?.toString()?.trim()?.lowercase()?.let(titles::get)

    fun protects(pkg: String?): Boolean =
        (pkg in handlers && pkg !in chatFirst) || pkg in known || pkg in extra || pkg in FinanceApps.known

    /** The same policy with one more protected app, found while Jarvis runs. */
    fun with(pkg: String) = PaymentPolicy(handlers + pkg, extra, names)

    fun permits(active: String?, windows: List<String?>): Boolean =
        !active.isNullOrBlank() && !protects(active) && windows.isNotEmpty() &&
            windows.all { !it.isNullOrBlank() && !protects(it) }

    companion object {
        /**
         * Chat apps that answer UPI links but aren't payment apps. They stay usable for chatting;
         * their payment screens still turn Jarvis off. Adding one to Excluded apps makes the
         * whole app turn Jarvis off again.
         */
        val chatFirst = setOf("com.whatsapp", "com.whatsapp.w4b")

        private val known = setOf(
            "com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm",
            "in.org.npci.upiapp", "com.dreamplug.androidapp", "com.mobikwik_new",
            "com.freecharge.android", "com.csam.icici.bank.imobile",
            "com.sbi.lotusintouch", "com.snapwork.hdfc", "com.axis.mobile",
        )
    }
}
