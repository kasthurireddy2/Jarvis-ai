package com.kasthuri.jarvis.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Screen
import java.io.ByteArrayOutputStream

/** Paints over the places on a screenshot where a saved detail shows. */
object Cover {
    private const val QUALITY = 70

    /** Null when the picture can't be opened: then none is sent. */
    fun paint(jpeg: ByteArray, parts: List<Element>, screen: Screen): ByteArray? = try {
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true })
        val x = bitmap.width / screen.widthPx.toFloat()
        val y = bitmap.height / screen.heightPx.toFloat()
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { color = Color.DKGRAY }
        for (e in parts) canvas.drawRect(e.left * x, e.top * y, e.right * x, e.bottom * y, paint)
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
    } catch (e: Exception) {
        null
    }
}
