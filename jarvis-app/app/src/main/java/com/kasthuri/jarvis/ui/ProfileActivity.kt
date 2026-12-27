package com.kasthuri.jarvis.ui

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import android.widget.LinearLayout
import android.widget.Toast
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.ProfileStore
import com.kasthuri.jarvis.profile.Detail
import com.kasthuri.jarvis.profile.Profile

/** Your profile: the user's own details, kept on this phone, to see, change and delete. */
class ProfileActivity : Activity() {
    private lateinit var kit: Kit
    private lateinit var store: ProfileStore
    private var dialog: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        kit = Kit(this)
        store = ProfileStore.of(this)
        AppSettings(this).profileSeen = true
        render()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        super.onDestroy()
    }

    private var root: Kit.Page? = null

    private fun render() {
        val page = kit.page("Your profile") { finish() }
        ProfilePage(kit).draw(page.body, store.profile, ::edit, ::add, ::askDelete)
        val at = root?.root?.scrollY ?: 0
        root = page
        setContentView(page.root)
        if (at > 0) page.root.post { page.root.scrollTo(0, at) }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun save(next: Profile) {
        try {
            store.save(next)
        } catch (e: Exception) {
            toast("Couldn't save this on your phone. Try once more")
        }
        dialog?.dismiss()
        render()
    }

    private fun edit(detail: Detail) {
        val field = kit.field(store.profile.value(detail.id).orEmpty(), hintFor(detail.id), long = Profile.MAX_VALUE).apply {
            inputType = when (detail.id) {
                "phone" -> InputType.TYPE_CLASS_PHONE
                "email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            }
            typeface = Kit.Weight.MEDIUM.face(this@ProfileActivity)
            setSelection(text.length)
        }
        fun done() {
            val value = field.text.toString()
            val refusal = Profile.refusal(detail.label, value)
            if (refusal != null) toast(refusal) else save(store.profile.with(detail.id, value))
        }
        field.setOnEditorActionListener { _, _, _ -> done(); true }
        dialog = kit.show(
            kit.dialogBox(
                detail.label, "Leave it empty to remove it.", listOf(field.apply { layoutParams = kit.wide(28) }),
                no = "Cancel", yes = "Save", onNo = { dialog?.dismiss() }, onYes = ::done,
            ), typing = true,
        )
        field.requestFocus()
    }

    private fun hintFor(id: String) = when (id) {
        Profile.CALL_NAME -> "A short name"
        "phone" -> "Your number"
        "email" -> "Your email"
        "home", "work" -> "Address"
        else -> ""
    }

    private fun add() {
        val label = kit.field("", "What it is, like Pet's name", long = Profile.MAX_LABEL).apply { imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT }
        val value = kit.field("", "The detail", long = Profile.MAX_VALUE)
        fun done() {
            val refusal = Profile.refusal(label.text.toString(), value.text.toString())
            if (refusal != null) {
                toast(refusal)
                return
            }
            val next = store.profile.plus(label.text.toString(), value.text.toString())
            if (next == null) toast("Fill in both boxes, with a name that isn't on the page yet") else save(next)
        }
        value.setOnEditorActionListener { _, _, _ -> done(); true }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = kit.wide(28)
            addView(label, kit.wide())
            addView(value, kit.wide(18))
        }
        dialog = kit.show(
            kit.dialogBox(
                "Add another detail", "The AI sees only what you call it, never the detail.", listOf(fields),
                no = "Cancel", yes = "Save", onNo = { dialog?.dismiss() }, onYes = ::done,
            ), typing = true,
        )
        label.requestFocus()
    }

    private fun askDelete() {
        if (store.profile.all.isEmpty()) {
            toast("Nothing is saved here yet")
            return
        }
        dialog = kit.show(
            kit.dialogBox(
                "Delete everything?", "Every detail on this page is removed from this phone. This can't be undone.", emptyList(),
                no = "Keep", yes = "Delete", onNo = { dialog?.dismiss() }, onYes = { save(Profile()) }, danger = true,
            )
        )
    }
}
