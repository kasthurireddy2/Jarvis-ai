package com.kasthuri.jarvis.agent

import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.phone.PaymentPolicy

/**
 * Decides, without the model, when a move needs the countdown before it runs: anything that
 * spends money, sends something to other people, or destroys data.
 */
object Guard {
    private val money = listOf(
        "pay", "pay now", "buy", "buy now", "purchase", "checkout", "check out", "place order", "confirm order",
        "transfer", "send money", "donate", "subscribe", "recharge", "proceed to pay", "book now",
        "confirm booking", "upgrade", "add money",
    ).map { Words.of(it) }

    private val outgoing = listOf(
        "send", "post", "publish", "tweet", "reply", "comment", "submit", "upload", "share post",
    ).map { Words.of(it) }

    /** Starting a call reaches another person, like sending a message. */
    private val calling = listOf(
        "call", "voice call", "video call", "audio call", "dial", "start call", "call now",
    ).map { Words.of(it) }

    private val destructive = listOf(
        "delete", "remove", "uninstall", "erase", "clear all", "clear data", "reset", "block",
        "unfollow", "sign out", "log out", "logout", "deactivate", "discard",
    ).map { Words.of(it) }

    private val chatApps = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.instagram.android",
        "com.google.android.apps.messaging", "com.google.android.gm", "com.twitter.android",
        "com.facebook.orca", "com.facebook.katana", "com.linkedin.android", "com.discord",
        "com.snapchat.android", "com.microsoft.teams", "com.Slack",
    )

    private val moneyApps = setOf(
        "com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "net.one97.paytm",
        "in.org.npci.upiapp", "in.amazon.mShop.android.shopping", "com.flipkart.android",
        "com.application.zomato", "in.swiggy.android", "com.myntra.android", "com.bigbasket.mobileapp",
    )

    private val moneyAppConfirm = listOf("proceed", "continue", "confirm", "next", "done").map { Words.of(it) }

    private const val LONGEST_BUTTON_NAME = 8

    private val pinScreens = listOf("upi pin", "mpin", "enter pin", "enter your pin", "atm pin", "transaction pin", "card pin")
        .map { Words.of(it) }

    /** A screen where the user must take over, such as a UPI or card PIN entry. */
    fun handBack(screen: Screen): Boolean {
        val all = screen.elements.flatMap { Words.of(it.name) + listOf("|") }
        return pinScreens.any { Words.containsPhrase(all, it) }
    }

    private val paymentScreens = listOf(
        "upi pin", "upi id", "upi payment", "pay via upi", "pay using upi", "enter cvv",
        "card number", "payment method", "select payment", "pay now", "confirm payment",
        "proceed to pay", "amount payable", "complete payment", "place order", "checkout",
        "యూపీఐ పిన్", "UPI పిన్", "యూపీఐ PIN", "ఇప్పుడే చెల్లించండి",
        "చెల్లింపు పద్ధతి", "చెల్లింపును నిర్ధారించండి", "కార్డ్ నంబర్",
    ).map { Words.of(it) }

    private val paymentTargets = money + listOf(
        "upi", "payment", "payments", "gpay", "google pay", "phonepe", "phone pe", "paytm",
        "bhim", "paynow", "send cash", "scan and pay",
        "చెల్లించండి", "చెల్లింపు", "డబ్బు పంపండి", "డబ్బులు పంపండి", "యూపీఐ",
        "గూగుల్ పే", "ఫోన్‌పే", "పేటీఎం",
    ).map { Words.of(it) }

    fun isChatApp(pkg: String): Boolean = pkg in chatApps

    private fun labels(e: Element) = Words.of(e.name) + listOf("|") + Words.of(e.ref)

    fun paymentScreen(elements: List<Element>): Boolean = elements.any { e ->
        val words = labels(e)
        pinScreens.any { Words.containsPhrase(words, it) } ||
            paymentScreens.any { Words.containsPhrase(words, it) }
    }

    private fun paymentTarget(e: Element): Boolean {
        val words = labels(e)
        return paymentTargets.any { Words.containsPhrase(words, it) }
    }

    /** WhatsApp's own name for the box a chat message is written in. */
    private const val WHATSAPP_BOX = "entry"

    /** What other chat apps call that box, word for word: "Add a message" next to an amount isn't it. */
    private val messageBoxNames = listOf("message", "type a message", "text message", "సందేశం", "మెసేజ్").map { Words.of(it) }

    /**
     * The box of an open chat, when that is surely what typing goes into: the only text box on
     * screen, in a chat app, and it says it is the message box. Null when any of that is unclear,
     * as on WhatsApp's payment screens, whose boxes are for an amount and a note.
     */
    fun messageBox(screen: Screen): Element? {
        if (screen.pkg !in chatApps || screen.pkgs.any { it != screen.pkg }) return null
        val box = screen.elements.filter { it.editable }.singleOrNull() ?: return null
        if (box.pkg.isNotEmpty() && box.pkg != screen.pkg) return null
        if (screen.pkg in PaymentPolicy.chatFirst) return box.takeIf { it.ref == WHATSAPP_BOX }
        // A box known only by its words: a payment button beside it leaves it unclear.
        if (Words.of(box.name.substringBefore(": ")) !in messageBoxNames) return null
        if (screen.elements.any { it !== box && it.role != "text" && paymentTarget(it) }) return null
        return box
    }

    /** The message box is named in a language this app knows. */
    fun namesItsBox(screen: Screen): Boolean =
        messageBox(screen)?.let { Words.of(it.name.substringBefore(": ")) in messageBoxNames } == true

    fun paymentAction(move: Move, screen: Screen): Boolean {
        if (paymentScreen(screen.elements)) return true
        // A chat message goes only into the message box and out by the chat's Send. WhatsApp keeps a
        // payment button beside that box, and a chat can mention money: neither makes it a payment.
        if (move is Move.Type && messageBox(screen) != null) return false
        val candidates = when (move) {
            is Move.Tap -> listOfNotNull(screen.element(move.id)).flatMap { listOfNotNull(it, screen.around(it)) }
            is Move.TapAt -> (screen.elements + screen.parts).filter { it.contains(screen.px(move.gx), screen.py(move.gy)) }
            is Move.Type -> if (move.submit) screen.elements else screen.elements.filter { it.editable }
            else -> emptyList()
        }
        return candidates.any(::paymentTarget)
    }

    /** Moves Jarvis never makes: changing itself, or turning off its own Accessibility access. */
    fun forbidden(move: Move, screen: Screen, selfPkg: String): String? {
        val touches = move is Move.Tap || move is Move.TapAt || move is Move.Type
        if (!touches) return null
        val target = screen.targetOf(move)
        if (screen.pkg == selfPkg || target?.pkg == selfPkg) return "Jarvis doesn't change its own settings"
        if (screen.pkg.contains("settings") || target?.pkg?.contains("settings") == true) {
            if (target != null && listOfNotNull(target, screen.around(target)).any { "jarvis" in it.name.lowercase().filter { c -> c.isLetter() } }) {
                return "Jarvis doesn't change its own Accessibility access"
            }
        }
        return null
    }

    /** The short line for a step that needs the user's yes, or null when it can just run. */
    fun check(move: Move, screen: Screen): String? = review(move, screen)?.summary

    /**
     * Whether [move] needs the user's yes before it runs, and how to ask. [typed] is the text typed
     * a moment ago in the same app, shown as the message when a Send button is tapped.
     */
    fun review(move: Move, screen: Screen, typed: String? = null): Approval? {
        val app = screen.appLabel.substringBefore(" (").trim().ifEmpty { null }
        val to = move.recipient
        return when (move) {
            is Move.Type -> {
                if (!move.submit && !move.markedSensitive) return null
                // Words in a chat app's search box find a chat; they aren't sent to anyone.
                if (Chat.searching(screen)) return null
                if (!move.markedSensitive && !sendsOnSubmit(screen)) return null
                Approval(Risk.SEND, move.text, to, app, move.text)
            }
            is Move.Tap, is Move.TapAt -> {
                val hit = screen.targetOf(move)
                // A part of a control is as risky as the control it is in.
                val target = hit?.let { h -> listOfNotNull(h, screen.around(h)).firstOrNull { tapRisk(it, screen) != null } } ?: hit
                val risk = target?.let { tapRisk(it, screen) } ?: if (move.markedSensitive) Risk.SENSITIVE else return null
                val name = target?.let { it.name.ifEmpty { it.ref } }?.take(40)?.ifEmpty { null } ?: "this"
                val body = if (risk == Risk.SEND || risk == Risk.POST) typed?.take(MAX_BODY) else null
                Approval(risk, name, to, app, body)
            }
            else -> null
        }
    }

    private const val MAX_BODY = 300

    private val posting = listOf("post", "publish", "tweet", "upload", "share post", "comment").map { Words.of(it) }

    private fun tapRisk(target: Element, screen: Screen): Risk? {
        if (target.editable || target.toggle) return null
        val nameWords = Words.of(target.name).takeIf { it.size <= LONGEST_BUTTON_NAME } ?: emptyList()
        val refWords = Words.of(target.ref)
        fun hits(group: List<List<String>>) = group.any { Words.containsPhrase(nameWords, it) || Words.containsPhrase(refWords, it) }
        return when {
            hits(money) -> Risk.MONEY
            hits(calling) -> Risk.CALL
            hits(posting) -> Risk.POST
            hits(outgoing) -> Risk.SEND
            hits(destructive) -> Risk.DESTROY
            (screen.pkg in moneyApps || target.pkg in moneyApps) && moneyAppConfirm.any { Words.containsPhrase(nameWords, it) } -> Risk.MONEY
            else -> null
        }
    }

    private fun sendsOnSubmit(screen: Screen): Boolean {
        if (screen.pkg in chatApps || screen.pkgs.any { it in chatApps }) return true
        return screen.elements.any { e ->
            val w = Words.of(e.name) + Words.of(e.ref)
            outgoing.any { Words.containsPhrase(w, it) } || money.any { Words.containsPhrase(w, it) }
        }
    }
}
