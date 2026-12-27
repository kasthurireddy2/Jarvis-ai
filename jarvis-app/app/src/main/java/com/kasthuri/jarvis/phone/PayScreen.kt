package com.kasthuri.jarvis.phone

import com.kasthuri.jarvis.agent.Words

/**
 * Spots a payment, wallet, bank or UPI PIN screen inside an app that isn't a payment app as a
 * whole (WhatsApp Pay inside WhatsApp, Amazon Pay inside Amazon), so Jarvis turns its own access
 * off there and nowhere sooner. A button that only leads to payments (WhatsApp's rupee button in a
 * chat, Amazon's pay tiles on its home page) is not a payment screen, so chatting and shopping
 * keep working. Pure, so it can be tested on a computer.
 */
object PayScreen {

    /** Why a screen counts as a payment screen: the kind, and the exact thing that showed it. */
    data class Hit(val kind: String, val evidence: String)

    /** One piece of text on screen, as the user can see it. */
    data class Item(
        val text: String,
        /** Where its top edge is, from 0 (top of the screen) to 1 (bottom). */
        val top: Float,
        /** The text, or the row or tile holding it, can be tapped. */
        val tappable: Boolean,
        val editable: Boolean,
    )

    /**
     * The screen's own class name, from Android's screen-change event. NPCI's UPI PIN pad, which
     * most UPI apps share, always counts. Otherwise only a whole screen (an Activity) named for
     * payments counts, never a small part of one.
     */
    fun byClass(className: String?): Hit? {
        val name = className?.trim().orEmpty()
        if (name.isEmpty()) return null
        if (name.startsWith("org.npci.") || name.contains(".npci.")) return Hit("UPI PIN screen", short(name))
        if (name.startsWith("android.") || name.startsWith("androidx.")) return null
        val simple = name.substringAfterLast('.')
        if (!simple.endsWith("Activity")) return null
        val words = Words.of(simple)
        val payWords = words.any { it == "upi" || it == "payment" || it == "payments" || it == "wallet" } ||
            ("pin" in words && words.any { it == "pay" || it == "transaction" || it == "mpin" })
        return if (payWords) Hit("payment screen", short(name)) else null
    }

    /** Phrases that mean a UPI PIN, a card's CVV or a wallet's secret is being asked for. */
    private val secretPhrases = listOf(
        "upi pin", "enter upi pin", "set upi pin", "mpin", "enter mpin", "transaction pin", "atm pin",
        "card pin", "enter pin to pay", "payment pin", "wallet pin", "trading pin", "enter cvv",
        "seed phrase", "recovery phrase", "secret recovery phrase", "private key",
        "యూపీఐ పిన్", "UPI పిన్", "యూపీఐ PIN",
    ).map { Words.of(it) }

    /** Screen titles of payment, wallet and bank screens. A title starting with one counts. */
    private val payTitles = listOf(
        "payments", "payment", "payment methods", "payment options", "payment settings",
        "select payment method", "choose payment method", "upi", "upi lite", "upi id", "upi payments",
        "bank account", "bank accounts", "amazon pay", "pay balance", "wallet", "my wallet",
        "add money", "send money", "send payment", "request money", "scan and pay", "scan any qr",
        "scan payment qr code", "pay later", "transaction history", "payment history",
        "buy crypto", "sell crypto", "p2p trading", "spot trading",
        "చెల్లింపులు", "చెల్లింపు పద్ధతి", "డబ్బు పంపండి",
    ).map { Words.of(it) }

    /**
     * Labels of payment screens, two words or more so a lone "Payments" in a menu doesn't count.
     * Several of them together, filling a good part of the screen, make a payment screen.
     */
    private val payLabels = payTitles.filter { it.size >= 2 } + listOf(
        "upi payment", "pay via upi", "pay using upi", "pay to contacts", "pay phone number",
        "bank transfer", "to bank account", "check balance", "check bank balance", "wallet balance",
        "amazon pay balance", "receive money", "confirm payment", "complete payment", "amount payable",
        "card number",
    ).map { Words.of(it) }

    /** A text longer than this is a message or an article, not a label or a title. */
    const val LABEL_MAX = 48
    private const val TITLE_MAX = 40
    /** The title bar sits in the top part of the screen. */
    private const val TITLE_TOP = 0.18f
    /** A payment screen shows at least this many different payment labels… */
    private const val MIN_LABELS = 3
    /** …and they make up at least this share of its short texts. */
    private const val MIN_SHARE = 0.2f

    /**
     * Whether the visible screen is a payment screen. [windowTitle] and [paneTitles] are what the
     * app tells Android the screen is called. [items] are the texts the user can see.
     */
    fun byScreen(windowTitle: String?, paneTitles: List<String>, items: List<Item>): Hit? {
        // A UPI PIN or another payment secret is asked for: always.
        for (item in items) {
            val words = Words.of(item.text)
            if (secretPhrases.any { Words.containsPhrase(words, it) }) return Hit("UPI PIN or payment secret screen", short(item.text))
        }
        // The screen is called a payment screen.
        val titles = listOfNotNull(windowTitle) + paneTitles + listOfNotNull(titleBar(items))
        for (title in titles) {
            if (isPayTitle(title)) return Hit("payment screen", short(title))
        }
        // Many payment labels make up a good part of the screen.
        val texts = items.map { it.text.trim() }.filter { it.isNotEmpty() && it.length <= LABEL_MAX }
        if (texts.isEmpty()) return null
        val found = LinkedHashSet<String>()
        var matching = 0
        for (text in texts) {
            val words = Words.of(text)
            val label = payLabels.firstOrNull { Words.containsPhrase(words, it) } ?: continue
            matching++
            found.add(label.joinToString(" "))
        }
        if (found.size >= MIN_LABELS && matching.toFloat() / texts.size >= MIN_SHARE) {
            return Hit("payment screen", found.take(MIN_LABELS).joinToString(", "))
        }
        return null
    }

    /** The screen's title bar text: the highest text near the top that isn't a button, a tab or a box. */
    fun titleBar(items: List<Item>): String? = items
        .filter { !it.tappable && !it.editable && it.top < TITLE_TOP && it.text.isNotBlank() && it.text.trim().length <= TITLE_MAX }
        .minByOrNull { it.top }
        ?.text?.trim()

    private fun isPayTitle(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty() || t.length > TITLE_MAX) return false
        val words = Words.of(t)
        return payTitles.any { phrase -> words.size >= phrase.size && words.subList(0, phrase.size) == phrase }
    }

    private fun short(text: String): String = text.trim().let { if (it.length > 60) it.take(57) + "…" else it }
}
