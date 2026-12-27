package com.kasthuri.jarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.kasthuri.jarvis.agent.AgentStatus
import com.kasthuri.jarvis.agent.Approval
import com.kasthuri.jarvis.agent.EnglishLines
import com.kasthuri.jarvis.agent.Phase
import com.kasthuri.jarvis.agent.Risk
import com.kasthuri.jarvis.profile.Profile
import com.kasthuri.jarvis.ui.Kit
import com.kasthuri.jarvis.ui.ProfilePage
import com.kasthuri.jarvis.ui.SettingsPage
import com.kasthuri.jarvis.ui.StatusOverlay
import com.kasthuri.jarvis.ui.WakePage
import com.kasthuri.jarvis.wake.Sample
import com.kasthuri.jarvis.wake.Sureness
import com.kasthuri.jarvis.wake.TaughtName
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws Settings, Wake by name, Your profile and the fill-in card with the app's own views, at the
 * size of the approved pictures, and saves them in app/build/screens to lay beside those.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w422dp-h702dp-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NameProfileShotTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val kit = Kit(context, WIDTH)
    private val out = File("build/screens").apply { mkdirs() }
    private val taught = TaughtName("Chintu", List(3) { Sample(listOf(FloatArray(96)), 1f) })

    private val nothing = object : WakePage.Does {
        override fun turn(on: Boolean) = Unit
        override fun rename() = Unit
        override fun teachAgain() = Unit
        override fun pick(sureness: Sureness) = Unit
        override fun typed(name: String) = Unit
        override fun retry() = Unit
    }

    /** Settings from ASSISTANT down, where the two new rows are. */
    private fun settings(new: Boolean): View {
        val page = kit.page("Settings") {}
        fun rows(vararg list: Pair<String, String>, into: LinearLayout) = list.forEach { (a, b) -> SettingsPage.put(kit, into, kit.row(a, b) {}) }
        val assistant = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val help = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        page.body.addView(kit.label("ASSISTANT", 70))
        page.body.addView(assistant, kit.wide())
        page.body.addView(kit.label("HELP", 40))
        page.body.addView(help, kit.wide())
        SettingsPage.nameAndProfile(kit, assistant, SettingsPage.WakeState.Off, new, 0, new, {}, {})
        SettingsPage.put(kit, assistant, SettingsPage.toyRow(kit, on = true, new = new) {})
        rows("Before sending or calling" to "Ask me", "Top bar" to "Pill", "What I remember" to "12 things", into = assistant)
        rows("Session log" to "For bug reports", "Keep Jarvis on" to "If your phone turns it off", into = help)
        return page.root
    }

    @Test fun drawTheScreens() {
        save("n1a-settings", settings(new = true))
        save("n1b-turn-on", FrameLayout(context).apply {
            addView(shifted(settings(new = false)))
            addView(View(context).apply { setBackgroundColor(Color.argb((Kit.SCRIM * 255).toInt(), 0, 0, 0)) })
            addView(WakePage.consent(kit, {}, {}), FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
                setMargins(kit.px(38), kit.px(208), kit.px(38), 0)
            })
        }, inset = 0)
        save("t1-little-pilot", FrameLayout(context).apply {
            addView(shifted(settings(new = false)))
            addView(View(context).apply { setBackgroundColor(Color.argb((Kit.SCRIM * 255).toInt(), 0, 0, 0)) })
            addView(SettingsPage.aboutToy(kit, on = true, {}, {}), FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
                setMargins(kit.px(38), kit.px(208), kit.px(38), 0)
            })
        }, inset = 0)
        val teach = kit.page("Wake by name") {}
        WakePage(kit, nothing).apply {
            teaching(teach.body, true, WakePage.Teaching("Chintu", 2))
            card!!.wave.level = 1f
        }
        save("n2a-teach", teach.root)
        val ready = kit.page("Wake by name") {}
        WakePage(kit, nothing).ready(ready.body, true, taught, heard = true, sureness = Sureness.NORMAL)
        save("n2b-ready", ready.root)
        val waiting = kit.page("Wake by name") {}
        WakePage(kit, nothing).ready(waiting.body, true, taught, heard = false, sureness = Sureness.STRICT)
        save("n2c-waiting", waiting.root)
        val fresh = kit.page("Wake by name") {}
        WakePage(kit, nothing).teaching(fresh.body, true, WakePage.Teaching("", 0, percent = 40))
        save("n2d-getting-ready", fresh.root)
        save("n3a-profile", profile(asha()))
        save("n3c-profile-empty", profile(Profile()))
        save("n3d-edit", FrameLayout(context).apply {
            addView(shifted(profile(asha())))
            addView(View(context).apply { setBackgroundColor(Color.argb((Kit.SCRIM * 255).toInt(), 0, 0, 0)) })
            val field = kit.field("00000 12345", "").apply { layoutParams = kit.wide(28) }
            addView(kit.dialogBox("Phone number", "Leave it empty to remove it.", listOf(field), "Cancel", "Save", {}, {}),
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply { setMargins(kit.px(38), kit.px(208), kit.px(38), 0) })
        }, inset = 0)
        assertTrue(File(out, "n3a-profile.png").exists())
    }

    private fun asha() = Profile().with("call_name", "Asha").with("full_name", "Asha Rao").with("phone", "00000 12345")
        .with("email", "asha@example.com").with("home", "12 Lake Road, Pune")

    private fun profile(profile: Profile): View {
        val page = kit.page("Your profile") {}
        ProfilePage(kit).draw(page.body, profile, {}, {}, {})
        return page.root
    }

    /** The card as the bar itself shows it, over a plain light app. */
    @Test fun drawTheFillCard() {
        val bar = StatusOverlay(context, onStop = {}, onCancel = {})
        bar.show()
        bar.update(AgentStatus(Phase.CONFIRMING, "", "", approval = Approval(
            risk = Risk.FILL, target = "phone number", to = "Parcel pickup form", lines = EnglishLines,
        )))
        val root = StatusOverlay::class.java.getDeclaredField("root").apply { isAccessible = true }.get(bar) as View
        val params = root.layoutParams as android.view.WindowManager.LayoutParams
        context.getSystemService(android.view.WindowManager::class.java).removeViewImmediate(root)
        (root.parent as? ViewGroup)?.removeView(root)
        save("n3b-fill-card", FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#F4F5F9"))
            addView(root, FrameLayout.LayoutParams(params.width, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = params.y })
        }, inset = 0)
    }

    /** Below the phone's status bar. */
    private fun shifted(view: View): View = FrameLayout(context).apply {
        setBackgroundColor(Color.parseColor(Kit.SCREEN))
        addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { topMargin = STATUS_BAR })
    }

    private fun save(name: String, view: View, inset: Int = STATUS_BAR) {
        val shown = if (inset > 0) shifted(view) else view
        shown.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY))
        shown.layout(0, 0, WIDTH, HEIGHT)
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        shown.draw(Canvas(bitmap))
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        /** The inside of the phone drawn in the approved pictures. */
        const val WIDTH = 1056
        const val HEIGHT = 1756
        const val STATUS_BAR = 90
    }
}
