package com.kasthuri.jarvis.ui

import android.view.Gravity
import android.widget.LinearLayout
import com.kasthuri.jarvis.profile.Detail
import com.kasthuri.jarvis.profile.Profile

/** What Your profile shows. [ProfileActivity] and the screenshot test both draw it from here. */
class ProfilePage(private val kit: Kit) {
    fun draw(into: LinearLayout, profile: Profile, onEdit: (Detail) -> Unit, onAdd: () -> Unit, onDelete: () -> Unit) {
        into.addView(
            kit.lockCard(
                "Saved only on this phone",
                "Encrypted, left out of backups. The AI gets only labels, like \u201Cphone number\u201D. If a detail shows on a screen, the AI may still read it.",
            ),
            kit.wide(50),
        )
        for (group in Detail.Group.entries) {
            val details = Profile.fields.filter { it.group == group } + profile.all.filter { d -> d.group == group && Profile.fields.none { it.id == d.id } }
            if (details.isEmpty()) continue
            into.addView(kit.label(group.name, 32).apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = kit.px(14) })
            into.addView(kit.group(details.map { d -> Triple(d.label, profile.value(d.id)) { onEdit(d) } }), kit.wide())
        }
        into.addView(kit.button("Add another detail", Kit.LINE, Kit.TEXT, onClick = onAdd), kit.wide(32))
        into.addView(kit.link("Delete everything", Kit.ERROR, 30, 66, onDelete), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = kit.px(15)
        })
        into.addView(kit.note("No passwords, PINs, cards or bank details here.", 5, size = 27))
    }
}
