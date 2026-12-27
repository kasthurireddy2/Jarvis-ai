package com.kasthuri.jarvis

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Screen
import com.kasthuri.jarvis.profile.Cover
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** A saved detail that shows on the screen is painted over in the picture the AI gets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverTest {
    private val box = Element(1, "text", "x", "", left = 200, top = 400, right = 600, bottom = 480, editable = false, toggle = false)

    @Test fun thePlaceOfADetailIsPaintedOver() {
        val white = Bitmap.createBitmap(500, 1000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val jpeg = ByteArrayOutputStream().also { white.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val out = Cover.paint(jpeg, listOf(box), screen())!!
        val seen = BitmapFactory.decodeByteArray(out, 0, out.size)
        // The picture is half the screen's size, so the box sits at half its place.
        assertTrue(Color.red(seen.getPixel(200, 220)) < 110)
        assertTrue(Color.red(seen.getPixel(50, 220)) > 240)
        assertTrue(Color.red(seen.getPixel(200, 300)) > 240)
    }

    @Test fun aPictureThatCannotBeCoveredIsNotSent() {
        assertNull(Cover.paint(byteArrayOf(1, 2, 3), listOf(box), screen()))
    }

    private fun screen() = Screen(1000, 2000, listOf(box), "Parcel pickup", "parcels", false, null, 1L)
}
