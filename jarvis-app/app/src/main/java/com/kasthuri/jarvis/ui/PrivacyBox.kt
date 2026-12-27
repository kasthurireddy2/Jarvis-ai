package com.kasthuri.jarvis.ui

import android.view.View

/**
 * Everything about privacy in one box, behind the Privacy row in Settings. Each line says what the
 * code does now: change the code and the line together.
 */
object PrivacyBox {
    class Part(val mark: Mark.Kind, val tone: Kit.Tone, val title: String, val points: List<Pair<String, String>>)

    const val SUB = "What Jarvis sends, what it keeps on this phone, and how it treats payments."

    val parts = listOf(
        Part(
            Mark.Kind.OUT, Kit.Tone.OUT, "What can be sent",
            listOf(
                "To the AI you chose" to
                    "While a session runs: your command, the text on the screen, the names of your apps, and sometimes a screenshot. " +
                    "That includes private things on the screen, like an open chat.",
                "To Google, with a Google key" to
                    "The sound of your commands goes to Google too. On its free plan, Google may use what's sent to improve its products, and people may read it.",
                "To your phone's speech service" to
                    "Without the on-device speech download, and in Hindi, Tamil and Kannada, your phone's own recognizer listens. It may do that online.",
                "Other voices too" to
                    "In a session, Jarvis can take a video or someone nearby for a command. Mute or stop it when you don't need it.",
                "Who gets it" to
                    "Google, OpenRouter or DeepSeek, whichever key you use. OpenRouter passes it to the company that runs the model. Their own privacy rules apply.",
            ),
        ),
        Part(
            Mark.Kind.LOCK, Kit.Tone.SAFE, "What stays on this phone",
            listOf(
                "Your profile" to
                    "Encrypted. The AI gets labels, like \u201Cphone number\u201D, though it may read a detail that shows on a screen. A detail goes into an app only after your yes.",
                "What I remember" to
                    "Encrypted. Only the lines a request needs, and up to three of your habits, are sent with it.",
                "Your AI keys" to
                    "Encrypted. Each key goes only to the service it belongs to.",
                "Wake by name" to
                    "The phone listens for the name itself and sends nothing before it hears it. It keeps the sound pattern of the name, not the recording. It checks the words before anything goes to the AI, but can still wake by mistake.",
                "The session log" to
                    "The last 80 lines, until Jarvis closes. Nobody sees it unless you copy and share it.",
            ),
        ),
        Part(
            Mark.Kind.SHIELD, Kit.Tone.CARE, "Payments and banking",
            listOf(
                "Jarvis turns itself off" to
                    "When an excluded app opens, Jarvis turns off its own Accessibility. Payment apps it recognizes are excluded automatically. " +
                    "Payment and UPI PIN screens in other apps turn it off too.",
                "This can be late or miss one" to
                    "Before you pay or open your bank, tap \u201CTurn off Jarvis access before paying\u201D on the home screen.",
                "Only you turn it back on" to
                    "Do it in Accessibility after you leave the app.",
                "Passwords, PINs and cards" to
                    "Type these yourself and don't say them out loud. Jarvis doesn't type into password boxes.",
            ),
        ),
        Part(
            Mark.Kind.EYE, Kit.Tone.PLAIN, "When no session is running",
            listOf(
                "It watches for payment apps" to
                    "While Accessibility is on, it checks which app is open and looks for payment words on the screen. This happens on the phone and nothing is sent.",
                "The microphone is off" to
                    "Unless Wake by name is on. Then it's on while the screen is on and unlocked.",
            ),
        ),
        Part(
            Mark.Kind.TICK, Kit.Tone.PLAIN, "What you control",
            listOf(
                "No account, no tracking" to
                    "Jarvis has no servers, ads or analytics of its own.",
                "Delete what's saved" to
                    "Clear What I remember and Your profile in Settings. Uninstalling Jarvis removes the rest. What was already sent stays with the service that got it.",
            ),
        ),
    )

    fun box(kit: Kit, onClose: () -> Unit): View = kit.dialogBox(
        "Privacy", SUB,
        parts.mapIndexed { i, p -> kit.infoCard(p.mark, p.title, p.points, p.tone).apply { layoutParams = kit.wide(if (i == 0) 32 else 24) } },
        no = null, yes = "Got it", onNo = onClose, onYes = onClose, long = true,
    )
}
