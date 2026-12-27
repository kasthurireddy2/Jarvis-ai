package com.kasthuri.jarvis.ui

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.kasthuri.jarvis.R
import com.kasthuri.jarvis.data.AppSettings
import com.kasthuri.jarvis.data.MemoryStore
import com.kasthuri.jarvis.memory.Fact
import com.kasthuri.jarvis.model.FactKind

/** Everything Jarvis remembers, in plain words, with a way to remove each line or all of it. */
class MemoryActivity : AppCompatActivity() {

    private lateinit var store: MemoryStore
    private lateinit var settings: AppSettings
    private lateinit var rows: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_memory)
        store = MemoryStore.of(this)
        settings = AppSettings(this)
        rows = findViewById(R.id.memory_rows)
        findViewById<ImageButton>(R.id.back).setOnClickListener { finish() }
        findViewById<View>(R.id.clear_memory).setOnClickListener { confirmClear() }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun render() {
        rows.removeAllViews()
        rows.addView(learnRow())
        val facts = store.all
        if (facts.isEmpty()) {
            rows.addView(TextView(this).apply {
                text = "Nothing yet. Say \u201Cremember that Amma is Mom on WhatsApp\u201D, or say yes when I offer to remember something."
                setTextColor(ContextCompat.getColor(this@MemoryActivity, R.color.text_muted))
                textSize = 14f
                setPadding(dp(8), dp(20), dp(8), dp(4))
            })
            return
        }
        val groups = listOf(FactKind.PERSON to "PEOPLE", FactKind.APP to "APPS", FactKind.HABIT to "HOW YOU LIKE IT")
        for ((kind, title) in groups) {
            val inGroup = facts.filter { it.kind == kind }
            if (inGroup.isEmpty()) continue
            rows.addView(TextView(this).apply {
                text = title
                setTextAppearance(R.style.Label)
                setPadding(dp(8), dp(22), dp(8), dp(10))
            })
            inGroup.forEach { rows.addView(factRow(it)) }
        }
    }

    private fun learnRow(): View = row(
        title = "Learn from my tasks",
        value = if (settings.learnFromTasks) "On \u00B7 asks before saving" else "Off",
    ) {
        settings.learnFromTasks = !settings.learnFromTasks
        render()
    }

    private fun factRow(fact: Fact): View {
        val (title, value) = when (fact.kind) {
            FactKind.PERSON -> fact.said to ("\u201C${fact.means}\u201D" + (fact.app?.let { " in $it" } ?: ""))
            FactKind.APP -> fact.said to fact.means
            FactKind.HABIT -> fact.said to fact.means
        }
        val row = baseRow()
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MemoryActivity).apply {
                text = title
                setTextAppearance(R.style.RowTitle)
            })
            addView(TextView(this@MemoryActivity).apply {
                text = value
                setTextAppearance(R.style.RowValue)
            })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = "\u00D7"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@MemoryActivity, R.color.text_muted))
            contentDescription = "Forget ${fact.said}"
            setOnClickListener {
                store.remove(fact)
                render()
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        return row
    }

    private fun row(title: String, value: String, onClick: () -> Unit): View = baseRow().apply {
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        addView(TextView(this@MemoryActivity).apply {
            text = title
            setTextAppearance(R.style.RowTitle)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(this@MemoryActivity).apply {
            text = value
            setTextAppearance(R.style.RowValue)
        })
    }

    private fun baseRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ContextCompat.getDrawable(this@MemoryActivity, R.drawable.bg_row)
        minimumHeight = dp(58)
        setPadding(dp(16), dp(10), dp(8), dp(10))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(8) }
    }

    private fun confirmClear() {
        if (store.all.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear everything?")
            .setMessage("Jarvis forgets every line on this screen. This can't be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                store.clear()
                render()
            }
            .show()
    }
}
