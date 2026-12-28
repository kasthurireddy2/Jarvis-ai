package com.kasthuri.jarvis.ui

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import com.kasthuri.jarvis.wake.Sureness
import com.kasthuri.jarvis.wake.TaughtName

/** What the Wake by name page shows. [WakeActivity] and the screenshot test both draw it from here. */
class WakePage(private val kit: Kit, private val does: Does) {
    interface Does {
        fun turn(on: Boolean)
        fun rename()
        fun teachAgain()
        fun pick(sureness: Sureness)
        fun typed(name: String)
        fun retry()
    }

    /** How the teaching stands. [problem] is why the last try didn't count. */
    data class Teaching(
        val name: String,
        val done: Int,
        val problem: String? = null,
        /** The download that hears the name, while it isn't on the phone yet. */
        val percent: Int? = null,
        val failed: Boolean = false,
        val micAllowed: Boolean = true,
    )

    var card: Kit.TeachCard? = null
        private set
    var field: EditText? = null
        private set

    fun teaching(into: LinearLayout, on: Boolean, t: Teaching) {
        into.addView(kit.switchRow("Wake by name", on, does::turn), kit.wide(FIRST_TOP))
        into.addView(kit.label("YOUR AGENT'S NAME", 50))
        val typing = kit.field(t.name, "Type a name", long = MAX_NAME).apply {
            setSelection(text.length)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) = does.typed(s?.toString().orEmpty().trim())
            })
        }
        field = typing
        into.addView(typing, kit.wide())
        into.addView(kit.note("Your own wake phrase, person to person. Two or three syllables work best, in any language.", 20))
        into.addView(kit.label("TEACH IT", 42))
        val teach = kit.TeachCard("Your phone keeps the sound pattern, not the recording.")
        card = teach
        into.addView(teach.view, kit.wide())
        show(t)
    }

    fun show(t: Teaching) {
        val left = TaughtName.SAMPLES - t.done
        val retry = t.failed || !t.micAllowed
        val (title, sub) = when {
            !t.micAllowed -> "Allow the microphone" to "Tap here. The name is learned from your voice"
            t.failed -> "Couldn't get ready" to "Check the internet, then tap to try again"
            t.percent != null -> "Getting ready… ${t.percent}%" to "A small download, only this once"
            t.name.length < MIN_NAME -> "Type a name first" to "Any name, in any language"
            else -> "Say \u201C${t.name}\u201D" to (t.problem ?: when (left) {
                TaughtName.SAMPLES -> "Three times, one after another"
                1 -> "One more time"
                else -> "Two more times"
            })
        }
        card?.show(title, sub, t.done, TaughtName.SAMPLES, if (retry) does::retry else null)
    }

    fun ready(into: LinearLayout, on: Boolean, taught: TaughtName, heard: Boolean, sureness: Sureness) {
        into.addView(kit.switchRow("Wake by name", on, does::turn), kit.wide(FIRST_TOP))
        into.addView(kit.row("Name", taught.name, Kit.LIME, top = 18, onClick = does::rename))
        into.addView(kit.row("Teach it again", "${taught.samples.size} samples", top = 18, onClick = does::teachAgain))
        into.addView(kit.label("TRY IT", 50))
        val tip = "Try it from across the room too. In daily use, say it all in one go: \u201C${taught.name}, open YouTube.\u201D"
        into.addView(
            when {
                heard -> kit.tryCard(true, "Yes, I'm here", "Heard \u201C${taught.name}\u201D", tip)
                on -> kit.tryCard(false, "Say \u201C${taught.name}\u201D", "I'm listening for it now", tip)
                else -> kit.tryCard(false, "Wake by name is off", "Turn it on to try it", tip)
            },
            kit.wide(),
        )
        into.addView(kit.label("IF IT WAKES BY MISTAKE, OR MISSES YOU", 50))
        into.addView(kit.choices(Sureness.entries.map { it to it.label }, sureness, does::pick), kit.wide())
        into.addView(kit.note("Customized to your voice from your samples, so it may miss other people. It rests during calls and when another app is using the microphone.", 32))
    }

    companion object {
        const val FIRST_TOP = 60
        const val MIN_NAME = 2
        const val MAX_NAME = 24

        /** The question before the setting turns on. */
        fun consent(kit: Kit, onNo: () -> Unit, onYes: () -> Unit): View = kit.dialogBox(
            "Turn on Wake by name?",
            "Call your agent by the name you give it, from any app, without opening Jarvis first.",
            listOf(
                kit.point("The microphone stays on", "Only while the screen is on and unlocked. Android shows its green microphone sign the whole time.", first = true),
                kit.point("Your phone listens for the name itself", "Nothing is saved or sent before it hears the name. After that, or if it wakes by mistake, what it hears goes to your AI like any command.", first = false),
                kit.point("It uses some battery", "Nothing extra while the screen is off.", first = false),
                kit.point("Payment apps still turn Jarvis off", "The name stops working too, until you turn Jarvis's access back on.", first = false),
            ),
            no = "Not now", yes = "Turn on", onNo = onNo, onYes = onYes,
        )
    }
}
