package com.kasthuri.jarvis

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kasthuri.jarvis.ui.Kit
import com.kasthuri.jarvis.ui.PrivacyBox
import com.kasthuri.jarvis.ui.RestrictedGuide
import com.kasthuri.jarvis.ui.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the Privacy row and box and the Allow restricted settings steps with the app's own views. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w422dp-h915dp-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivacyShotTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val kit = Kit(context, WIDTH)
    private val out = File("build/screens").apply { mkdirs() }

    private fun settings(blocked: Boolean): View {
        val page = SettingsPage(kit) {}
        fun LinearLayout.put(row: View) = SettingsPage.put(kit, this, row)
        page.setup.put(kit.row("Accessibility", if (blocked) "Turn on" else "On", if (blocked) Kit.AMBER else Kit.SECONDARY, lead = kit.setupMark(!blocked)) {})
        page.setup.put(SettingsPage.restrictedRow(kit, toDo = blocked) {})
        page.setup.put(kit.row("Excluded apps", "Choose apps") {})
        page.setup.put(kit.row("Microphone", "Allowed", lead = kit.setupMark(true)) {})
        page.setup.put(kit.row("AI brain", "Free \u00B7 Google", Kit.LIME, sub = "Key checked \u00B7 works", highlight = true) {})
        page.setup.put(kit.row("On-device speech", "On", lead = kit.setupMark(true)) {})
        page.modelLabel.text = "MODELS"
        page.models.put(kit.row("Google key", "Saved", Kit.LIME) {})
        page.models.put(kit.row("Speech language", "Auto: English and Telugu") {})
        SettingsPage.nameAndProfile(kit, page.assistant, SettingsPage.WakeState.On("Chintu"), false, 4, false, {}, {})
        page.assistant.put(SettingsPage.toyRow(kit, on = true, new = false) {})
        page.assistant.put(kit.row("Before sending or calling", "Ask me") {})
        page.assistant.put(kit.row("Top bar", "Pill") {})
        page.assistant.put(kit.row("What I remember", "12 things") {})
        page.privacy.put(SettingsPage.privacyRow(kit) {})
        page.help.put(kit.row("Session log", "For bug reports") {})
        page.help.put(kit.row("Keep Jarvis on", "If your phone turns it off") {})
        page.help.put(kit.row("Report a problem", "GitHub") {})
        page.version.text = "Jarvis 1.0"
        return page.root
    }

    private fun over(page: View, box: View, height: Int = HEIGHT): View = FrameLayout(context).apply {
        addView(page)
        addView(View(context).apply { setBackgroundColor(Color.argb((Kit.SCRIM * 255).toInt(), 0, 0, 0)) })
        addView(box, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply { setMargins(kit.px(38), kit.px(208), kit.px(38), kit.px(24)) })
        minimumHeight = height
    }

    @Test fun drawTheScreens() {
        save("p1-settings", settings(false), TALL)
        save("p2-privacy-on-the-phone", over(settings(false), PrivacyBox.box(kit) {}), HEIGHT)
        save("p3-privacy-all", PrivacyBox.box(kit) {}, null)
        save("p4-settings-blocked", settings(true), HEIGHT)
        save("p5-steps-1", over(settings(true), RestrictedGuide.box(kit, 1, {}, {}, {})), HEIGHT)
        save("p6-steps-all", RestrictedGuide.box(kit, 2, {}, {}, {}), null)
        save("p7-steps-while-on", over(settings(false), RestrictedGuide.box(kit, 0, {}, {}, {})), HEIGHT)
        assertTrue(File(out, "p3-privacy-all.png").exists())
    }

    @Config(sdk = [34], qualifiers = "w360dp-h640dp-320dpi")
    @Test fun onASmallPhoneTheBoxEndsOnTheScreenAndItsButtonStaysInReach() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (box in listOf<(Kit) -> View>({ PrivacyBox.box(it) {} }, { RestrictedGuide.box(it, 1, {}, {}, {}) })) {
            val small = Kit(activity)
            val shown = box(small)
            val dialog = small.show(shown, long = true)
            val screen = activity.resources.displayMetrics.heightPixels
            val content = shown.parent as View
            content.measure(
                View.MeasureSpec.makeMeasureSpec(activity.resources.displayMetrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screen, View.MeasureSpec.AT_MOST),
            )
            content.layout(0, 0, content.measuredWidth, content.measuredHeight)
            assertTrue("fits under the title", content.measuredHeight + small.px(208) <= screen)
            val scroll = find(shown) { it is ScrollView }!! as ScrollView
            assertTrue("the rest scrolls", scroll.getChildAt(0).height > scroll.height && scroll.height > screen / 3)
            val footer = (shown as ViewGroup).getChildAt(1)
            assertTrue("the button is inside the box", footer.bottom <= shown.height && footer.height >= small.px(90))
            dialog.dismiss()
        }
    }

    @Test fun theStepsOpenTheRightScreens() {
        var accessibility = 0
        var info = 0
        var closed = 0
        val box = RestrictedGuide.box(kit, 1, { accessibility++ }, { info++ }, { closed++ })
        all(box).filterIsInstance<TextView>().filter { it.hasOnClickListeners() }.forEach { it.performClick() }
        assertEquals(listOf(2, 1, 1), listOf(accessibility, info, closed))
    }

    /** What the old paragraph said is still said. */
    @Test fun nothingTheOldParagraphSaidIsLost() {
        val text = all(PrivacyBox.box(kit) {}).filterIsInstance<TextView>().filter { it !is Button }.joinToString("\n") { it.text }
        for (fact in listOf(
            "the text on the screen", "a screenshot", "To the AI you chose", "checks which app is open",
            "When an excluded app opens, Jarvis turns off its own Accessibility", "recognizes are excluded automatically",
            "Only you turn it back on", "late or miss one", "Before you pay or open your bank",
            "Only the lines a request needs", "The AI gets labels", "may read a detail that shows on a screen",
            "sends nothing before it hears it", "The sound of your commands goes to Google", "people may read it",
        )) assertTrue(fact, fact in text)
    }

    /** The box names the button on the home screen by the words that are on it. */
    @Test fun theTurnOffButtonIsNamedAsItReads() {
        val layout = File("src/main/res/layout/activity_main.xml").readText()
        val label = Regex("payment_off\"[\\s\\S]*?android:text=\"([^\"]+)\"").find(layout)!!.groupValues[1]
        assertTrue(PrivacyBox.parts.any { p -> p.points.any { "\u201C$label\u201D" in it.second } })
    }

    private fun all(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    private fun find(view: View, test: (View) -> Boolean): View? = all(view).firstOrNull(test)

    /** [height] null: as tall as the whole thing is. */
    private fun save(name: String, view: View, height: Int?) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
            if (height == null) View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED) else View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        val h = height ?: view.measuredHeight
        view.layout(0, 0, WIDTH, h)
        val bitmap = Bitmap.createBitmap(WIDTH, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor(Kit.SCREEN))
        view.draw(canvas)
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val WIDTH = 1056
        const val HEIGHT = 2288
        const val TALL = 3500
    }
}
