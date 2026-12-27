package com.kasthuri.jarvis.service

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.graphics.Rect
import android.os.Environment
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves what the app in front shows to accessibility, every window and every view, as a text
 * file in Downloads. When an app like Swiggy hides its screen from Jarvis, one of these tells
 * why: the search bar missing, drawn as one picture, or covered by another window. Payment apps
 * are never saved. The file stays on the phone; the user decides whether to share it.
 */
object ScreenDump {

    private const val MAX_NODES = 3000

    class Saved(val name: String, val views: Int, val skipped: List<String>)

    fun save(service: AccessibilityService, protects: (String?) -> Boolean): Saved {
        val text = StringBuilder()
        val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date())
        text.append("Jarvis screen dump, ").append(stamp).append('\n')
        val skipped = mutableListOf<String>()
        var views = 0
        val r = Rect()
        for (w in service.windows) {
            val root = w.root
            val pkg = root?.packageName?.toString()
            w.getBoundsInScreen(r)
            if (pkg != null && protects(pkg)) {
                skipped.add(pkg)
                text.append("\nWINDOW skipped: a payment app\n")
                continue
            }
            text.append("\nWINDOW ").append(kind(w.type)).append(" layer ").append(w.layer)
                .append(if (w.isActive) " active" else "").append(if (w.isFocused) " focused" else "")
                .append(" [").append(r.left).append(',').append(r.top).append(',').append(r.right).append(',').append(r.bottom).append("] ")
                .append(pkg ?: "(no content)").append('\n')
            if (root == null) continue
            views += walk(root, 1, text, MAX_NODES - views)
        }
        val name = "Jarvis screen $stamp.txt"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val resolver = service.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Downloads didn't take the file")
        resolver.openOutputStream(uri)?.use { it.write(text.toString().toByteArray()) }
            ?: throw IllegalStateException("couldn't write the file")
        return Saved(name, views, skipped)
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int, out: StringBuilder, left: Int): Int {
        if (left <= 0) return 0
        val r = Rect()
        node.getBoundsInScreen(r)
        out.append("  ".repeat(depth)).append(node.className?.toString()?.substringAfterLast('.') ?: "?")
        node.viewIdResourceName?.let { out.append(" id=").append(it.substringAfterLast('/')) }
        node.text?.takeIf { it.isNotBlank() }?.let { out.append(" text=\"").append(it.toString().take(80).replace('\n', ' ')).append('"') }
        node.contentDescription?.takeIf { it.isNotBlank() }?.let { out.append(" desc=\"").append(it.toString().take(80).replace('\n', ' ')).append('"') }
        node.hintText?.takeIf { it.isNotBlank() }?.let { out.append(" hint=\"").append(it.toString().take(60)).append('"') }
        out.append(" [").append(r.left).append(',').append(r.top).append(',').append(r.right).append(',').append(r.bottom).append(']')
        if (node.isClickable) out.append(" clickable")
        if (node.isEditable) out.append(" editable")
        if (node.isFocusable) out.append(" focusable")
        if (node.isFocused) out.append(" focused")
        if (!node.isVisibleToUser) out.append(" hidden")
        if (!node.isImportantForAccessibility) out.append(" not-important")
        if (node.isPassword) out.append(" password")
        val actions = node.actionList.mapNotNull { a ->
            when (a.id) {
                AccessibilityNodeInfo.ACTION_CLICK -> "click"
                AccessibilityNodeInfo.ACTION_SET_TEXT -> "set-text"
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> "scroll"
                else -> null
            }
        }
        if (actions.isNotEmpty()) out.append(" actions=").append(actions.joinToString("/"))
        out.append('\n')
        var count = 1
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            count += walk(child, depth + 1, out, left - count)
            if (count >= left) break
        }
        return count
    }

    private fun kind(type: Int) = when (type) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "app"
        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "keyboard"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "overlay"
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "divider"
        else -> "type $type"
    }
}
