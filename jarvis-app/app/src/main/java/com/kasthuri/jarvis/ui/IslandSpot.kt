package com.kasthuri.jarvis.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where Jarvis's island goes on this screen, in pixels. Kept free of Android types so it can be
 * tested: the service passes the camera cutouts and the status bar height in.
 */
object IslandSpot {
    data class Cut(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        val centerX get() = (left + right) / 2
        val centerY get() = (top + bottom) / 2
    }

    enum class Fit { AROUND_CAMERA, BESIDE_CAMERA, NO_CAMERA, BELOW_PHONE_ISLAND }

    /** [gap] is the empty middle that the camera shows through; 0 when the island doesn't wrap it. */
    data class Spot(val centerX: Int, val top: Int, val height: Int, val gap: Int, val fit: Fit)

    const val MIN_HEIGHT_DP = 30f
    const val CAMERA_PAD_DP = 4f
    const val CAMERA_SIDE_DP = 8f
    const val BELOW_GAP_DP = 14f

    /**
     * [phoneIsland] is true while the phone's own island shows a song or a call around the same
     * camera: Jarvis's island then sits just below it instead of on top of it.
     */
    fun place(screenWidth: Int, statusBar: Int, cuts: List<Cut>, density: Float, phoneIsland: Boolean): Spot {
        fun dp(v: Float) = (v * density).roundToInt()
        val minH = dp(MIN_HEIGHT_DP)
        val mid = screenWidth / 2
        // A camera hole or notch along the top edge; side cutouts (landscape) don't count.
        val top = cuts.filter { it.width > 0 && it.height > 0 && it.top <= max(statusBar, minH) && it.width < screenWidth / 2 }
            .minByOrNull { abs(it.centerX - mid) }
        if (phoneIsland) {
            val below = max(statusBar, top?.bottom ?: 0) + dp(BELOW_GAP_DP)
            return Spot(mid, below, minH, 0, Fit.BELOW_PHONE_ISLAND)
        }
        if (top == null) {
            return Spot(mid, max(0, (statusBar - minH) / 2), minH, 0, Fit.NO_CAMERA)
        }
        val h = max(minH, top.height + 2 * dp(CAMERA_PAD_DP))
        val y = max(0, top.centerY - h / 2)
        val centred = abs(top.centerX - mid) <= screenWidth / 10
        return if (centred) {
            Spot(top.centerX, y, h, top.width + 2 * dp(CAMERA_SIDE_DP), Fit.AROUND_CAMERA)
        } else {
            Spot(mid, y, h, 0, Fit.BESIDE_CAMERA)
        }
    }
}
